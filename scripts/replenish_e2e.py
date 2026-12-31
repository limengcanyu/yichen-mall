#!/usr/bin/env python3
"""M55 库存预警与补货建议回归（第 31 套，接口层，覆盖规则 upsert / 建议算法 / 生成补货单 / 状态流转 / 导出）。

覆盖：
  权限   —— 匿名 401、会员 403
  校验   —— 空批次、超 50 条、同 SKU 重复、负安全库存、覆盖天数越界、起订量越界都被拦
  规则   —— upsert 不新增行、单条改参生效、备注可清空、停用后不出建议、启停非法值被拒
  算法   —— 目标 = ceil(日均 × 覆盖) + 安全，缺口按起订量向上取整；零销量兜底为安全库存；
            coverDays 覆盖值只影响本次试算；salesDays/coverDays 越界报中文错误
  护栏   —— 停用 SKU 不出建议；预览不落库；生成补货单不改 stock、不写 stock_log
  生成   —— 缺货才进单、四类跳过原因（不存在/无规则/已有待下单/库存充足）、全跳过不落单、
            单号 RP+yyyyMMdd+6 位、salesDays 与 createdBy 落库
  流转   —— 0→1 标记已下单（带人/时间）、0→2 取消、重复操作被拒、取消后同 SKU 可再生成
  列表   —— 状态筛选、日期区间含当天、倒挂报错、详情按 skuId 升序、pageSize 夹到 100
  导出   —— 10 列 + BOM、行数 = 1 + 明细数、日均两位小数

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import json
import math
import re
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import date
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
_PHONE_SEQ = 0


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=60) as r:
            raw = r.read()
            try:
                return r.status, json.loads(raw)
            except Exception:
                return r.status, {"raw": raw.decode()[:200]}
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode()[:200]}


def raw_get(path, token=None):
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def code_of(pair):
    return (pair[1] or {}).get("code")


def db_scalar(sql):
    rows = db_rows(sql)
    if not rows or not rows[0]:
        return None
    return rows[0][0]


def db_rows(sql):
    if not MYSQL_CONTAINER:
        return None
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-N", "-B", "-e", sql],
            capture_output=True, text=True, timeout=30,
        )
        if out.returncode != 0:
            return None
        return [line.split("\t") for line in out.stdout.strip().splitlines() if line.strip()]
    except Exception:
        return None


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    """自注册独享会员（手机号用 TAG 末 6 位 + 2 位序号拼满 11 位，TAG 必须定长 7 位）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"补货{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册补货测试会员失败：{phone} -> {st} {r}")
    return token


def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def preview(**params):
    query = "&".join(f"{k}={v}" for k, v in params.items())
    return call("GET", f"/api/admin/replenish/preview{('?' + query) if query else ''}", token=ADMIN)


def preview_row(rows, sku_id):
    for row in rows or []:
        if row.get("skuId") == sku_id:
            return row
    return None


def expect_qty(daily, cover, safety, available, moq):
    """与后端 ReplenishService.suggestQty 同口径的期望值（日均已 2 位小数）。"""
    target = math.ceil(float(daily) * cover) + safety
    raw = target - available
    if raw <= 0:
        return 0
    return math.ceil(raw / moq) * moq


def create_order(sku_ids, sales_days=30, remark=None):
    body = {"skuIds": sku_ids, "salesDays": sales_days}
    if remark:
        body["remark"] = remark
    return call("POST", "/api/admin/replenish/orders", body, ADMIN)


def main():
    global ADMIN
    ADMIN = login()
    # 服务端时钟：CI runner 是 UTC、容器 +08，UTC 16:00 后两边跨日差一天。
    server_today = db_scalar("select curdate();")
    today = server_today or date.today().isoformat()

    # ---------- 0. 造场景：拿几个演示 SKU，记下原库存与状态 ----------
    rows = db_rows(
        "select id, sku_no, name, stock, status from yichen_mall.pms_sku "
        "where deleted=0 and status=1 order by id limit 6;"
    )
    if not rows or len(rows) < 4:
        sys.exit("演示数据不足：请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    base_sku, second_sku, rich_sku, no_rule_sku = (
        int(rows[0][0]),
        int(rows[1][0]),
        int(rows[2][0]),
        int(rows[3][0]),
    )
    original = {int(r[0]): int(r[3]) for r in rows}
    created_orders = []

    # 「零销量兜底」必须用一个近 30 天真没卖过的 SKU：全量回归里前面的套件会买走演示 SKU
    # （日均 > 0），拿 base 当零销量样本必然算错。这里按「窗口内无已付款明细」现挑一个，
    # 并把库存纳入快照以便清场还原。
    others = ",".join(str(x) for x in (base_sku, second_sku, rich_sku, no_rule_sku))
    zero_rows = db_rows(
        "select s.id, s.stock from yichen_mall.pms_sku s "
        "where s.deleted = 0 and s.status = 1 and s.id not in (" + others + ") "
        "  and not exists (select 1 from yichen_mall.oms_order_item i "
        "                  join yichen_mall.oms_order o on o.id = i.order_id "
        "                  where i.sku_id = s.id and i.deleted = 0 "
        "                    and o.pay_time is not null "
        "                    and o.pay_time >= now() - interval 30 day) "
        "order by s.id limit 1;"
    )
    if not zero_rows:
        sys.exit("找不到近 30 天零销量的在售 SKU，无法验证零销量兜底（演示数据不足？）")
    zero_sku = int(zero_rows[0][0])
    original[zero_sku] = int(zero_rows[0][1])

    # ---------- 1. 权限 ----------
    st, r = call("GET", "/api/admin/replenish/preview")
    check("匿名访问补货建议被拒（401）", st == 401, f"{st} {r}")
    member = new_member("权限")
    st, r = call("GET", "/api/admin/replenish/preview", token=member)
    check("会员访问管理端补货接口 403", st == 403, f"{st} {r}")
    st, r = call("GET", "/api/admin/replenish/orders", token=member)
    check("会员访问补货单列表 403", st == 403, f"{st} {r}")

    # ---------- 2. 规则校验 ----------
    st, r = save_rules([])
    check("空规则批次被 400 拦下", code_of((st, r)) == 400 and "至少要有一条" in msg_of((st, r)), f"{st} {r}")
    too_many = [{"skuId": 900000 + i, "safetyStock": 5} for i in range(51)]
    st, r = save_rules(too_many)
    check("一次超过 50 条被 400 拦下", code_of((st, r)) == 400 and "最多保存 50 条" in msg_of((st, r)), f"{st} {r}")
    st, r = save_rules([{"skuId": base_sku}, {"skuId": base_sku}])
    check("同一 SKU 重复提交被拒", "同一 SKU 重复提交" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = save_rules([{"skuId": base_sku, "safetyStock": -1}])
    check("安全库存负数被 400 拦下", code_of((st, r)) == 400 and "安全库存不能为负数" in msg_of((st, r)), f"{st} {r}")
    st, r = save_rules([{"skuId": base_sku, "coverDays": 0}])
    check("覆盖天数 0 被 400 拦下", code_of((st, r)) == 400 and "覆盖天数至少 1 天" in msg_of((st, r)), f"{st} {r}")
    st, r = save_rules([{"skuId": base_sku, "coverDays": 91}])
    check("覆盖天数 91 被 400 拦下", code_of((st, r)) == 400 and "覆盖天数最多 90 天" in msg_of((st, r)), f"{st} {r}")
    st, r = save_rules([{"skuId": base_sku, "minOrderQty": 0}])
    check("起订量 0 被 400 拦下", code_of((st, r)) == 400 and "起订量至少 1" in msg_of((st, r)), f"{st} {r}")
    st, r = save_rules([{"skuId": 987654321, "safetyStock": 5}])
    check("不存在的 SKU 保存被拒", "不存在或已停用" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # ---------- 3. 规则 upsert ----------
    st, r = save_rules([
        {"skuId": base_sku, "safetyStock": 30, "coverDays": 15, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
        {"skuId": second_sku, "safetyStock": 7, "coverDays": 7, "minOrderQty": 1},
        {"skuId": rich_sku, "safetyStock": 0, "coverDays": 1, "minOrderQty": 1},
    ])
    check("批量保存 3 条规则返回 3", data_of((st, r)) == 3, f"{st} {r}")

    sku_no = rows[0][1]
    st, r = call("GET", f"/api/admin/replenish/rules?keyword={sku_no}&pageSize=100", token=ADMIN)
    page = data_of((st, r)) or {}
    hit = (page.get("records") or [None])[0] or {}
    check("按 SKU 编码检索命中规则", page.get("total") == 1, page.get("total"))
    check("规则行带 SKU 编码与可售", hit.get("skuNo") == sku_no and hit.get("availableStock") is not None, hit)
    check("规则行的商品名与 SKU 名是两个字段（列名不能重）",
          hit.get("skuName") and hit.get("spuName") and hit.get("skuName") != hit.get("spuName"), hit)
    rule_id = hit.get("id")

    st, r = save_rules([{"skuId": base_sku, "safetyStock": 40}])
    check("再次保存同一 SKU 返回 1（upsert）", data_of((st, r)) == 1, r)
    st, r = call("GET", f"/api/admin/replenish/rules?keyword={sku_no}", token=ADMIN)
    again = (data_of((st, r)) or {}).get("records") or []
    check("upsert 不新增第二行", len(again) == 1, len(again))
    check("upsert 已改安全库存、未传的字段保持原值",
          again and again[0].get("safetyStock") == 40 and again[0].get("coverDays") == 15, again[0] if again else {})

    st, r = call("PUT", f"/api/admin/replenish/rules/{rule_id}", {"coverDays": 45}, ADMIN)
    check("单条改覆盖天数生效", (data_of((st, r)) or {}).get("coverDays") == 45, r)
    st, r = call("PUT", f"/api/admin/replenish/rules/{rule_id}", {"remark": ""}, ADMIN)
    check("备注可清空", (data_of((st, r)) or {}).get("remark") in (None, ""), r)
    st, r = call("PUT", "/api/admin/replenish/rules/99999999", {"coverDays": 10}, ADMIN)
    check("改不存在的规则报错", "不存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = call("PUT", f"/api/admin/replenish/rules/{rule_id}/status", {"enabled": 3}, ADMIN)
    check("启停非法值被 400 拦下", code_of((st, r)) == 400 and "启停只能是 0 或 1" in msg_of((st, r)), f"{st} {r}")

    # ---------- 4. 建议算法 ----------
    # 零销量 SKU：安全 40 / 起订 5，库存清零 → 目标 = 0 + 40，按 5 取整仍是 40
    save_rules([{"skuId": zero_sku, "safetyStock": 40, "coverDays": 15, "minOrderQty": 5}])
    set_stock(base_sku, 0)
    set_stock(second_sku, 0)
    set_stock(rich_sku, 5000)
    set_stock(zero_sku, 0)
    st, r = preview(salesDays=30)
    rows_now = (data_of((st, r)) or {}).get("rows") or []
    base_row = preview_row(rows_now, base_sku)
    check("库存清零后可售为 0", base_row and base_row.get("availableStock") == 0, base_row)
    check("建议量 = ceil(日均×覆盖)+安全−可售，按起订量取整",
          base_row and base_row.get("suggestQty") == expect_qty(
              base_row.get("dailySales"), 45, 40, 0, 5), base_row)
    check("建议量是起订量的整数倍",
          base_row and base_row.get("suggestQty") % 5 == 0, base_row)
    zero_row = preview_row(rows_now, zero_sku)
    check("零销量兜底为安全库存（日均 0 / 安全 40 / moq 5 → 40）",
          zero_row and float(zero_row.get("dailySales")) == 0 and zero_row.get("suggestQty") == 40,
          zero_row)
    rich_row = preview_row(rows_now, rich_sku)
    check("库存充足的行建议量为 0", rich_row and rich_row.get("suggestQty") == 0, rich_row)

    st, r = preview(salesDays=30, coverDays=90)
    over_row = preview_row((data_of((st, r)) or {}).get("rows") or [], base_sku)
    check("coverDays 覆盖值写入行且不影响其它 SKU 的规则值",
          over_row and over_row.get("coverDays") == 90, over_row)

    st, r = preview(salesDays=30, onlyLow=True)
    only_rows = (data_of((st, r)) or {}).get("rows") or []
    check("onlyLow 只返回建议量 > 0 的行",
          only_rows and all(x.get("suggestQty") > 0 for x in only_rows), [x.get("skuId") for x in only_rows])

    st, r = preview(salesDays=0)
    check("销售窗口 0 天被拒", "销售窗口" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = preview(salesDays=91)
    check("销售窗口 91 天被拒", "销售窗口" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = preview(coverDays=0)
    check("覆盖天数 0 被拒", "覆盖天数" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # 未配置规则的低库存：noRuleLowCount 应比配置前多 1
    before_low = (data_of(preview()) or {}).get("noRuleLowCount")
    set_stock(no_rule_sku, 0)
    after_low = (data_of(preview()) or {}).get("noRuleLowCount")
    check("未配规则的零库存 SKU 计入 noRuleLowCount",
          before_low is not None and after_low == before_low + 1, f"{before_low} -> {after_low}")
    check("未配规则的 SKU 不进预览行",
          preview_row((data_of(preview()) or {}).get("rows") or [], no_rule_sku) is None, no_rule_sku)

    orders_before = db_scalar("select count(*) from yichen_mall.pms_replenish_order where deleted=0;")
    preview(salesDays=30)
    orders_after = db_scalar("select count(*) from yichen_mall.pms_replenish_order where deleted=0;")
    check("预览不落库（补货单行数不变）", orders_before == orders_after, f"{orders_before} -> {orders_after}")

    # 停用 SKU 不出建议（直接改 status，验完恢复）
    db_rows(f"update yichen_mall.pms_sku set status=0 where id={second_sku};")
    check("停用 SKU 后不再出现该行",
          preview_row((data_of(preview()) or {}).get("rows") or [], second_sku) is None, second_sku)
    db_rows(f"update yichen_mall.pms_sku set status=1 where id={second_sku};")
    check("恢复上架后该行重新出现",
          preview_row((data_of(preview()) or {}).get("rows") or [], second_sku) is not None, second_sku)

    # 停用规则后不出建议
    st, r = call("GET", f"/api/admin/replenish/rules?keyword={sku_no}", token=ADMIN)
    rule_id = ((data_of((st, r)) or {}).get("records") or [{}])[0].get("id")
    call("PUT", f"/api/admin/replenish/rules/{rule_id}/status", {"enabled": 0}, ADMIN)
    check("停用规则后该 SKU 不进建议",
          preview_row((data_of(preview()) or {}).get("rows") or [], base_sku) is None, base_sku)
    call("PUT", f"/api/admin/replenish/rules/{rule_id}/status", {"enabled": 1}, ADMIN)
    check("重新启用后回到建议里",
          preview_row((data_of(preview()) or {}).get("rows") or [], base_sku) is not None, base_sku)

    # ---------- 5. 生成补货单 ----------
    stock_snapshot = db_scalar(f"select stock from yichen_mall.pms_sku where id={base_sku};")
    log_before = db_scalar("select count(*) from yichen_mall.pms_stock_log;")

    st, r = create_order([])
    check("空 skuIds 被 400 拦下", code_of((st, r)) == 400 and "至少选择一个 SKU" in msg_of((st, r)), f"{st} {r}")
    st, r = create_order(list(range(900000, 900201)))
    check("一次超过 200 个 SKU 被 400 拦下", code_of((st, r)) == 400 and "最多选择 200 个" in msg_of((st, r)), f"{st} {r}")

    st, r = create_order([base_sku, second_sku, rich_sku, no_rule_sku, 987654321], sales_days=30, remark="e2e 补货")
    result = data_of((st, r)) or {}
    order_id = result.get("orderId")
    created_orders.append(order_id)
    check("缺货 SKU 生成补货单成功", bool(order_id), result)
    check("单号格式 RP + yyyyMMdd + 6 位",
          (result.get("replenishNo") or "")[:10] == "RP" + today.replace("-", "")
          and len(result.get("replenishNo") or "") == 16, result.get("replenishNo"))
    check("created = 2（base 与 second 缺货）", result.get("created") == 2, result)
    db_sum = db_scalar(f"select coalesce(sum(suggest_qty),0) from yichen_mall.pms_replenish_order_item "
                       f"where order_id={order_id} and deleted=0;")
    check("总量等于明细建议量之和",
          result.get("totalQty") is not None and str(result.get("totalQty")) == str(db_sum),
          f"{result.get('totalQty')} vs {db_sum}")
    check("库存充足进 skipped",
          any(x.get("skuId") == rich_sku and "库存充足" in x.get("reason", "") for x in result.get("skipped") or []),
          result.get("skipped"))
    check("无规则进 skipped",
          any(x.get("skuId") == no_rule_sku and "未配置补货参数" in x.get("reason", "")
              for x in result.get("skipped") or []), result.get("skipped"))
    check("不存在的 SKU 进 skipped",
          any(x.get("skuId") == 987654321 and "不存在" in x.get("reason", "")
              for x in result.get("skipped") or []), result.get("skipped"))

    item_count = db_scalar(f"select count(*) from yichen_mall.pms_replenish_order_item where order_id={order_id} and deleted=0;")
    check("明细落库 2 行", item_count == "2", item_count)
    check("单头 salesDays 快照落库",
          db_scalar(f"select sales_days from yichen_mall.pms_replenish_order where id={order_id};") == "30")
    check("单头 createdBy 记到操作人",
          db_scalar(f"select created_by from yichen_mall.pms_replenish_order where id={order_id};") == ADMIN_USER)
    check("生成补货单不改 stock",
          db_scalar(f"select stock from yichen_mall.pms_sku where id={base_sku};") == stock_snapshot,
          f"{stock_snapshot} -> {db_scalar(f'select stock from yichen_mall.pms_sku where id={base_sku};')}")
    check("生成补货单不写 pms_stock_log",
          db_scalar("select count(*) from yichen_mall.pms_stock_log;") == log_before)

    orders_before = int(db_scalar("select count(*) from yichen_mall.pms_replenish_order where deleted=0;") or 0)
    st, r = create_order([base_sku, second_sku])
    dup = data_of((st, r)) or {}
    check("已有待下单的单子再勾选被跳过",
          dup.get("orderId") is None
          and all("已有待下单" in x.get("reason", "") for x in dup.get("skipped") or []), dup)
    check("全部被跳过时不落单",
          int(db_scalar("select count(*) from yichen_mall.pms_replenish_order where deleted=0;") or 0) == orders_before)

    # ---------- 6. 详情 / 列表 ----------
    st, r = call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)
    detail = data_of((st, r)) or {}
    head = detail.get("order") or {}
    items = detail.get("items") or []
    check("详情返回单头与 2 行明细", head.get("id") == order_id and len(items) == 2, head)
    check("详情明细按 skuId 升序", [x.get("skuId") for x in items] == sorted(x.get("skuId") for x in items), items)
    check("明细带快照字段（可售/日均/覆盖/安全/起订/建议）",
          all(x.get("availableStock") is not None and x.get("dailySales") is not None
              and x.get("coverDays") and x.get("safetyStock") is not None
              and x.get("minOrderQty") and x.get("suggestQty") for x in items), items)
    check("单头状态为待下单", head.get("status") == 0 and head.get("statusLabel") == "待下单", head)

    st, r = call("GET", "/api/admin/replenish/orders?status=0&pageSize=100", token=ADMIN)
    page = data_of((st, r)) or {}
    check("按状态筛选只返回待下单",
          page.get("records") and all(x.get("status") == 0 for x in page["records"]), page.get("total"))
    st, r = call("GET", f"/api/admin/replenish/orders?from={today}&to={today}&pageSize=100", token=ADMIN)
    check("日期区间含当天能命中本次单",
          any(x.get("id") == order_id for x in (data_of((st, r)) or {}).get("records") or []), r)
    st, r = call("GET", "/api/admin/replenish/orders?from=2026-12-25&to=2026-12-24", token=ADMIN)
    check("日期倒挂报中文错误", "开始日期不能晚于结束日期" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = call("GET", "/api/admin/replenish/orders?pageSize=500", token=ADMIN)
    check("pageSize 夹到 100",
          len((data_of((st, r)) or {}).get("records") or []) <= 100, r)
    st, r = call("GET", "/api/admin/replenish/orders/99999999", token=ADMIN)
    check("不存在的补货单详情报错", "不存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # ---------- 7. 导出 ----------
    st, headers, body = raw_get(f"/api/admin/replenish/orders/{order_id}/export", ADMIN)
    text = body.decode("utf-8-sig")
    lines = text.strip().splitlines()
    check("导出 200 且带 UTF-8 BOM", st == 200 and body.startswith(b"\xef\xbb\xbf"), st)
    check("导出表头 10 列",
          lines[0] == "replenishNo,skuNo,skuName,spuName,availableStock,dailySales,"
                      "coverDays,safetyStock,minOrderQty,suggestQty", lines[0])
    check("导出行数 = 1 + 明细数", len(lines) == 3, len(lines))
    check("导出文件名带单号",
          (headers.get("Content-Disposition") or "").find(result.get("replenishNo") or "x") >= 0,
          headers.get("Content-Disposition"))
    check("日均导出为两位小数",
          all(re.fullmatch(r"\d+\.\d{2}", line.split(",")[5]) for line in lines[1:]), lines[1:])
    st, headers, body = raw_get("/api/admin/replenish/orders/99999999/export", ADMIN)
    check("不存在的单导出报错",
          body.lstrip().startswith(b"{") and "不存在" in body.decode("utf-8", "ignore"), body[:120])

    # ---------- 8. 状态流转 ----------
    st, r = call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered",
                 {"remark": f"采购单 {TAG}"}, ADMIN)
    marked = data_of((st, r)) or {}
    check("标记已下单 0→1", marked.get("status") == 1 and marked.get("statusLabel") == "已下单", marked)
    check("标记已下单记操作人与时间", marked.get("orderedBy") == ADMIN_USER and marked.get("orderedAt"), marked)
    check("标记已下单可顺带改备注", "采购单" in (marked.get("remark") or ""), marked)
    st, r = call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", {}, ADMIN)
    check("重复标记已下单被拒", "只有待下单的补货单可以标记已下单" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    st, r = call("PUT", f"/api/admin/replenish/orders/{order_id}/cancel", {}, ADMIN)
    check("已下单的单子不能取消", "只有待下单的补货单可以取消" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")

    st, r = create_order([base_sku], sales_days=30)
    second_order = (data_of((st, r)) or {}).get("orderId")
    created_orders.append(second_order)
    check("已下单不占 pending 名额，可再生成新单", bool(second_order), r)
    st, r = call("PUT", f"/api/admin/replenish/orders/{second_order}/cancel", {"remark": "计划变更"}, ADMIN)
    cancelled = data_of((st, r)) or {}
    check("取消 0→2", cancelled.get("status") == 2 and cancelled.get("statusLabel") == "已取消", cancelled)
    st, r = call("PUT", f"/api/admin/replenish/orders/{second_order}/cancel", {}, ADMIN)
    check("重复取消被拒", "只有待下单的补货单可以取消" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = call("PUT", "/api/admin/replenish/orders/99999999/markOrdered", {}, ADMIN)
    check("操作不存在的补货单报错", "不存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    st, r = create_order([base_sku], sales_days=30)
    third_order = (data_of((st, r)) or {}).get("orderId")
    created_orders.append(third_order)
    check("取消后同 SKU 可再生成（pending 已释放）", bool(third_order), r)

    # ---------- 9. 清理：撤掉本次仍待下单的单，恢复库存 ----------
    for oid in [x for x in created_orders if x]:
        call("PUT", f"/api/admin/replenish/orders/{oid}/cancel", {"remark": "e2e 清场"}, ADMIN)
    leftover = db_scalar("select count(*) from yichen_mall.pms_replenish_order where status=0 and deleted=0;")
    check("清场后没有残留的待下单补货单", leftover == "0", leftover)

    for sku_id, stock in original.items():
        set_stock(sku_id, stock)
    restored = all(
        db_scalar(f"select stock from yichen_mall.pms_sku where id={sku_id};") == str(stock)
        for sku_id, stock in original.items()
    )
    check("库存已恢复到跑之前的值", restored, original)

    # 规则留着不影响其它套件（建议是只读），但把停用的恢复启用
    st, r = call("GET", "/api/admin/replenish/rules?pageSize=100", token=ADMIN)
    for item in (data_of((st, r)) or {}).get("records") or []:
        if item.get("enabled") != 1:
            call("PUT", f"/api/admin/replenish/rules/{item['id']}/status", {"enabled": 1}, ADMIN)
    st, r = call("GET", "/api/admin/replenish/rules?pageSize=100", token=ADMIN)
    check("清场后所有规则都是启用态",
          all(x.get("enabled") == 1 for x in (data_of((st, r)) or {}).get("records") or []), r)

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M55 库存预警与补货建议全链路通过 ✅")


if __name__ == "__main__":
    main()
