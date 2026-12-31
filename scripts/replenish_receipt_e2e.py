#!/usr/bin/env python3
"""M56 采购到货回填回归（第 32 套，接口层，覆盖到货登记 / 超收 / 库存入库 / 到货记录）。

覆盖：
  权限   —— 匿名 401、会员 403（POST 登记与 GET 到货记录各一条）
  门禁   —— 待下单(0) 不能登记、已取消(2) 不能登记、已到货(4) 不能再登记
  校验   —— 空行、超 200 行、明细行重复、件数 0 / 缺 / 超 99999、备注 201 字、
            明细行不属于本单、补货单不存在都被拦
  部分   —— 两行明细只到一行 → 状态 3、单头 arrivedQty 累计、received_at 仍空
  超收   —— 填超剩余被拒且库存/明细/到货单都不变（不做冲销）
  补齐   —— 补齐剩余 → 状态 4、received_at 只写第一次、再登记被拒
  入库   —— 每次登记可用库存 +n 并写「采购入库(8)」流水（stock_after 递增、order_no 是补货单号、
            remark 是到货单号）；一次全到也走同一条链路
  记录   —— 详情带 receipts（倒序、带明细快照 skuNo/arrivedQty）、GET receipts 同源、单号 RR+yyyyMMdd+6 位
  列表   —— status=3 / 4 筛选命中、每行 arrivedQty/remainQty 与明细一致
  边界   —— SKU 停用允许到货、SKU 已删除拒绝（报错后恢复再登记成功）
  清场   —— 补货单/到货单/明细/规则/8 类流水清零、库存还原

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import json
import os
import random
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import date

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


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def code_of(pair):
    return (pair[1] or {}).get("code")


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


def db_scalar(sql):
    rows = db_rows(sql)
    if not rows or not rows[0]:
        return None
    return rows[0][0]


def sql_exec(sql):
    return subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-B", "-e", sql],
        capture_output=True, text=True, timeout=30,
    )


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
                 {"phone": phone, "password": "abc123456", "nickname": f"到货{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册到货测试会员失败：{phone} -> {st} {r}")
    return token


def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_order(sku_ids, sales_days=30, remark=None):
    body = {"skuIds": sku_ids, "salesDays": sales_days}
    if remark:
        body["remark"] = remark
    return call("POST", "/api/admin/replenish/orders", body, ADMIN)


def mark_ordered(order_id, remark=None):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered",
                {"remark": remark} if remark else {}, ADMIN)


def cancel_order(order_id, remark=None):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/cancel",
                {"remark": remark} if remark else {}, ADMIN)


def receive(order_id, items, remark=None):
    body = {"items": items}
    if remark is not None:
        body["remark"] = remark
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts", body, ADMIN)


def detail_of(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def receipts_of(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}/receipts", token=ADMIN)) or []


def stock_of(sku_id):
    value = db_scalar(f"select stock from yichen_mall.pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def stock_logs(sku_id, order_no=None):
    """本套的「采购入库(8)」流水。

    默认带上本套补货单号过滤：`pms_stock_log` 是旁路留痕，同一 SKU 历史上被别的补货单入过库
    也会留在表里（库存后来被 SET 回去，流水不会回写），不限单号时「只写了一条流水」在有任何
    历史的库上必红（本地演示库跑过截图造数就踩到过）。
    """
    extra = f" and order_no='{order_no}'" if order_no else ""
    return db_rows(
        "select change_type, change_qty, stock_after, order_no, operator, remark "
        f"from yichen_mall.pms_stock_log where sku_id={sku_id} and change_type=8{extra} order by id;"
    ) or []


def new_order(sku_ids, expect_items=None):
    """生成补货单 + 标记已下单，返回 (orderId, detail)。"""
    st, r = create_order(sku_ids)
    created = data_of((st, r)) or {}
    oid = created.get("orderId")
    if not oid:
        sys.exit(f"生成补货单失败：{st} {r}")
    mark_ordered(oid)
    detail = detail_of(oid)
    if expect_items is not None and len(detail.get("items") or []) != expect_items:
        sys.exit(f"补货单明细行数不符合预期：{detail.get('items')}")
    return oid, detail


def main():
    global ADMIN
    ADMIN = login()
    # 服务端时钟：CI runner 是 UTC、容器 +08，UTC 16:00 后两边跨日差一天。
    server_today = db_scalar("select date_format(curdate(), '%Y%m%d');")
    today = server_today or date.today().strftime("%Y%m%d")

    # ---------- 0. 造场景：6 个演示 SKU，记原库存 ----------
    rows = db_rows(
        "select id, sku_no, name, stock, status from yichen_mall.pms_sku "
        "where deleted=0 and status=1 order by id limit 6;"
    )
    if not rows or len(rows) < 6:
        sys.exit("演示数据不足：请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    skus = [int(r[0]) for r in rows]
    sku_a, sku_b, sku_c, sku_d, sku_e, sku_f = skus[:6]
    original = {int(r[0]): int(r[3]) for r in rows}
    created_orders = []
    created_nos = []
    created_rules = []

    for sku_id in skus:
        set_stock(sku_id, 0)
    # 安全 40 / 覆盖 1 天 / 起订 5 → 零销量时每行建议 40 件
    st, r = save_rules([
        {"skuId": sku_a, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
        {"skuId": sku_b, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
        {"skuId": sku_c, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
        {"skuId": sku_d, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
        {"skuId": sku_e, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
        {"skuId": sku_f, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
    ])
    check("准备阶段批量保存 6 条规则", data_of((st, r)) == 6, f"{st} {r}")
    created_rules = [sku_a, sku_b, sku_c, sku_d, sku_e, sku_f]

    # A/B 一张单（两行明细，用来验证「只到一行仍是部分到货」）
    order_ab, detail_ab = new_order([sku_a, sku_b], expect_items=2)
    created_orders.append(order_ab)
    created_nos.append(detail_ab["order"]["replenishNo"])
    items_ab = detail_ab.get("items") or []
    item_a, item_b = items_ab[0], items_ab[1]
    suggest_a, suggest_b = item_a["suggestQty"], item_b["suggestQty"]
    check("A/B 混单生成 1 张单 2 行明细、单头 totalQty 是两行之和",
          detail_ab["order"]["itemCount"] == 2
          and detail_ab["order"]["totalQty"] == suggest_a + suggest_b, detail_ab["order"])

    # 状态门禁用的单：留在待下单(0) 再取消（已下单的单按设计不能取消）
    st, r = create_order([sku_c])
    order_cancel = (data_of((st, r)) or {}).get("orderId")
    if not order_cancel:
        sys.exit(f"生成门禁用补货单失败：{st} {r}")
    created_orders.append(order_cancel)
    created_nos.append(db_scalar(f"select replenish_no from yichen_mall.pms_replenish_order where id={order_cancel};"))

    # ---------- 1. 权限 ----------
    st, r = call("POST", f"/api/admin/replenish/orders/{order_ab}/receipts",
                 {"items": [{"orderItemId": item_a["id"], "arrivedQty": 1}]})
    check("匿名登记到货被拒（401）", st == 401, f"{st} {r}")
    st, r = call("GET", f"/api/admin/replenish/orders/{order_ab}/receipts")
    check("匿名读到货记录被拒（401）", st == 401, f"{st} {r}")
    member = new_member("权限")
    st, r = call("POST", f"/api/admin/replenish/orders/{order_ab}/receipts",
                 {"items": [{"orderItemId": item_a["id"], "arrivedQty": 1}]}, member)
    check("会员登记到货 403", st == 403, f"{st} {r}")
    st, r = call("GET", f"/api/admin/replenish/orders/{order_ab}/receipts", token=member)
    check("会员读到货记录 403", st == 403, f"{st} {r}")

    # ---------- 2. 状态门禁 ----------
    st, r = cancel_order(order_cancel, "门禁用例")
    check("门禁用的单已取消（0→2）", (data_of((st, r)) or {}).get("status") == 2, r)
    cancel_item = (db_rows(
        f"select id from yichen_mall.pms_replenish_order_item where order_id={order_cancel} and deleted=0;"
    ) or [["0"]])[0][0]
    st, r = receive(order_cancel, [{"orderItemId": int(cancel_item), "arrivedQty": 1}])
    check("已取消的补货单不能登记到货",
          "只有「已下单」「部分到货」的补货单可以登记到货，当前状态：已取消" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")

    order_pending, detail_pending = new_order([sku_f], expect_items=1)
    created_orders.append(order_pending)
    created_nos.append(detail_of(order_pending)["order"]["replenishNo"])
    pending_item = (detail_pending.get("items") or [])[0]["id"]
    # 人为退回待下单：直接 SQL 把状态改回 0（接口没有「撤销已下单」）
    sql_exec(f"update yichen_mall.pms_replenish_order set status=0, ordered_at=null where id={order_pending};")
    st, r = receive(order_pending, [{"orderItemId": pending_item, "arrivedQty": 1}])
    check("待下单的补货单不能登记到货",
          "只有「已下单」「部分到货」的补货单可以登记到货，当前状态：待下单" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    mark_ordered(order_pending)

    # ---------- 3. 校验 ----------
    st, r = receive(order_ab, [])
    check("空明细行被 400 拦下", code_of((st, r)) == 400 and "请至少填写一行到货" in msg_of((st, r)),
          f"{st} {r}")
    st, r = receive(order_ab, [])
    st, r = call("POST", f"/api/admin/replenish/orders/{order_ab}/receipts", {}, ADMIN)
    check("不传 items 字段也被拦下", code_of((st, r)) == 400, f"{st} {r}")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 1}] * 201)
    check("一次超过 200 行被 400 拦下", code_of((st, r)) == 400 and "一次最多登记 200 行" in msg_of((st, r)),
          f"{st} {r}")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 1},
                               {"orderItemId": item_a["id"], "arrivedQty": 2}])
    check("同一明细行重复登记被拒", "同一补货明细行不能重复登记" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 0}])
    check("到货件数 0 被 400 拦下", code_of((st, r)) == 400 and "到货件数至少 1" in msg_of((st, r)),
          f"{st} {r}")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 100000}])
    check("到货件数超 99999 被 400 拦下", code_of((st, r)) == 400 and "到货件数过大" in msg_of((st, r)),
          f"{st} {r}")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"]}])
    check("缺到货件数被 400 拦下", code_of((st, r)) == 400 and "到货件数不能为空" in msg_of((st, r)),
          f"{st} {r}")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 1}], "x" * 201)
    check("备注超 200 字被 400 拦下", code_of((st, r)) == 400 and "备注最多 200 字" in msg_of((st, r)),
          f"{st} {r}")
    st, r = receive(order_ab, [{"orderItemId": 99999999, "arrivedQty": 1}])
    check("明细行不属于本单被拒", "补货明细行不存在或不属于该补货单" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    st, r = receive(99999999, [{"orderItemId": item_a["id"], "arrivedQty": 1}])
    check("向不存在的补货单登记报错", "补货单不存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # ---------- 4. 部分到货（只到第一行） ----------
    part = max(suggest_a // 2, 1)
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": part}], f"首批 {TAG}")
    first = data_of((st, r)) or {}
    first_order = first.get("order") or {}
    check("部分到货返回 code 0", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
    check("部分到货后状态 3「部分到货」",
          first_order.get("status") == 3 and first_order.get("statusLabel") == "部分到货", first_order)
    check("部分到货后单头 arrivedQty 累计、remainQty 递减",
          first_order.get("arrivedQty") == part
          and first_order.get("remainQty") == suggest_a + suggest_b - part, first_order)
    check("部分到货不写 receivedAt", not first_order.get("receivedAt"), first_order)
    check("到货单号是 RR+yyyyMMdd+6 位",
          re.fullmatch(r"RR%s\d{6}" % today, first.get("receiptNo") or ""), first.get("receiptNo"))
    check("返回值带本次到货件数与明细行",
          first.get("arrivedQty") == part and len(first.get("items") or []) == 2, first)
    check("返回值里第二行仍未到货",
          [x for x in first.get("items") or [] if x["id"] == item_b["id"]][0]["remainQty"] == suggest_b,
          first.get("items"))

    detail_after = detail_of(order_ab)
    check("详情单头同步到货进度",
          detail_after["order"]["arrivedQty"] == part and detail_after["order"]["status"] == 3,
          detail_after["order"])
    detail_item_a = [x for x in detail_after["items"] if x["id"] == item_a["id"]][0]
    detail_item_b = [x for x in detail_after["items"] if x["id"] == item_b["id"]][0]
    check("详情明细行 arrivedQty / remainQty 各自正确",
          detail_item_a["arrivedQty"] == part and detail_item_a["remainQty"] == suggest_a - part
          and detail_item_b["arrivedQty"] == 0 and detail_item_b["remainQty"] == suggest_b,
          (detail_item_a, detail_item_b))
    check("DB 明细 arrived_qty 落库",
          db_scalar(f"select arrived_qty from yichen_mall.pms_replenish_order_item where id={item_a['id']};")
          == str(part), part)
    check("DB 单头 status=3 且 received_at 仍为空",
          db_scalar(f"select concat(status,'|',ifnull(received_at,'')) "
                    f"from yichen_mall.pms_replenish_order where id={order_ab};") == "3|", order_ab)

    check("首次到货后库存 = 到货件数", stock_of(sku_a) == part, stock_of(sku_a))
    logs = stock_logs(sku_a, detail_ab["order"]["replenishNo"])
    check("写了一条「采购入库(8)」流水", len(logs) == 1 and logs[0][0] == "8", logs)
    check("入库流水件数 / 入库后库存 / 补货单号 / 到货单号都对",
          logs and logs[0][1] == str(part) and logs[0][2] == str(part)
          and logs[0][3] == detail_ab["order"]["replenishNo"]
          and logs[0][5] == first.get("receiptNo")
          and logs[0][4] == ADMIN_USER, logs)

    # ---------- 5. 超收一律拒、不做冲销 ----------
    stock_before_over = stock_of(sku_a)
    receipts_before_over = db_scalar(
        f"select count(*) from yichen_mall.pms_replenish_receipt where order_id={order_ab};")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": suggest_a - part + 1}])
    check("超收被拒且报剩余可到件数",
          f"剩余可到 {suggest_a - part} 件，本次填了 {suggest_a - part + 1} 件" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    check("超收被拒后库存不变", stock_of(sku_a) == stock_before_over, stock_of(sku_a))
    check("超收被拒后不新增到货单",
          db_scalar(f"select count(*) from yichen_mall.pms_replenish_receipt where order_id={order_ab};")
          == receipts_before_over, receipts_before_over)
    check("超收被拒后明细 arrived_qty 不变",
          db_scalar(f"select arrived_qty from yichen_mall.pms_replenish_order_item where id={item_a['id']};")
          == str(part), part)

    # 只到第二行剩余 → 仍是部分到货
    st, r = receive(order_ab, [{"orderItemId": item_b["id"], "arrivedQty": suggest_b}])
    mid = (data_of((st, r)) or {}).get("order") or {}
    check("只到另一行时仍是部分到货（3）", mid.get("status") == 3, mid)
    check("单头 arrivedQty 是两行累计", mid.get("arrivedQty") == part + suggest_b, mid)

    # ---------- 6. 补齐 → 已到货 ----------
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": suggest_a - part}],
                    f"补齐 {TAG}")
    done = data_of((st, r)) or {}
    done_order = done.get("order") or {}
    check("补齐后状态 4「已到货」",
          done_order.get("status") == 4 and done_order.get("statusLabel") == "已到货", done_order)
    check("补齐后写 receivedAt", bool(done_order.get("receivedAt")), done_order)
    check("补齐后 remainQty 归零、arrivedQty = 总建议",
          done_order.get("remainQty") == 0
          and done_order.get("arrivedQty") == suggest_a + suggest_b, done_order)
    check("补齐后库存 = 两行到货之和",
          stock_of(sku_a) == suggest_a and stock_of(sku_b) == suggest_b,
          (stock_of(sku_a), stock_of(sku_b)))
    check("SKU A 两次入库流水，stock_after 递增",
          [x[2] for x in stock_logs(sku_a, detail_ab["order"]["replenishNo"])]
          == [str(part), str(suggest_a)], stock_logs(sku_a, detail_ab["order"]["replenishNo"]))
    received_at = db_scalar(
        f"select received_at from yichen_mall.pms_replenish_order where id={order_ab};")
    st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 1}])
    check("已到货的补货单不能再登记",
          "只有「已下单」「部分到货」的补货单可以登记到货，当前状态：已到货" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    check("已到货后再登记不会刷新 received_at",
          db_scalar(f"select received_at from yichen_mall.pms_replenish_order where id={order_ab};")
          == received_at, received_at)

    # ---------- 7. 到货记录 ----------
    records = receipts_of(order_ab)
    check("到货记录返回 3 条（部分 + 另一行 + 补齐）", len(records) == 3, len(records))
    check("到货记录按 id 倒序", [x["arrivedQty"] for x in records] == [suggest_a - part, suggest_b, part],
          [x["arrivedQty"] for x in records])
    check("到货记录带复单号与单号快照",
          all(x.get("replenishNo") == detail_ab["order"]["replenishNo"] and x.get("receiptNo")
              for x in records), records[:1])
    last_receipt = records[0]
    check("到货记录带明细快照（skuNo / arrivedQty）",
          last_receipt["items"] and last_receipt["items"][0]["skuNo"]
          and last_receipt["items"][0]["arrivedQty"] == suggest_a - part, last_receipt["items"])
    check("到货记录带登记人", all(x.get("createdBy") == ADMIN_USER for x in records), records[:1])
    check("详情里的 receipts 与 GET 到货记录同源",
          [x["receiptNo"] for x in detail_of(order_ab).get("receipts") or []]
          == [x["receiptNo"] for x in records], detail_of(order_ab).get("receipts"))
    check("带备注的那次到货把备注留在记录上",
          any((x.get("remark") or "").startswith("首批") for x in records), [x.get("remark") for x in records])

    # ---------- 8. 一次全到（另一张单） ----------
    order_d, detail_d = new_order([sku_d], expect_items=1)
    created_orders.append(order_d)
    created_nos.append(detail_of(order_d)["order"]["replenishNo"])
    item_d = (detail_d.get("items") or [])[0]
    st, r = receive(order_d, [{"orderItemId": item_d["id"], "arrivedQty": item_d["suggestQty"]}],
                    "一次到齐")
    full = data_of((st, r)) or {}
    check("一次全到直接进已到货", (full.get("order") or {}).get("status") == 4, full.get("order"))
    check("一次全到只产生 1 条到货记录", len(receipts_of(order_d)) == 1, len(receipts_of(order_d)))
    check("一次全到库存 = 建议量", stock_of(sku_d) == item_d["suggestQty"], stock_of(sku_d))

    # ---------- 9. 列表筛选 ----------
    st, r = call("GET", "/api/admin/replenish/orders?status=4&pageSize=100", token=ADMIN)
    received_rows = (data_of((st, r)) or {}).get("records") or []
    hit_a = [x for x in received_rows if x["id"] == order_ab]
    check("status=4 筛选能查到已到货的单", bool(hit_a), [x["id"] for x in received_rows][:5])
    check("列表行带 arrivedQty / remainQty / receivedAt",
          hit_a and hit_a[0]["arrivedQty"] == suggest_a + suggest_b and hit_a[0]["remainQty"] == 0
          and hit_a[0]["receivedAt"], hit_a[:1])

    st, r = call("GET", "/api/admin/replenish/orders?status=3&pageSize=100", token=ADMIN)
    partial_rows = (data_of((st, r)) or {}).get("records") or []
    check("status=3 筛选只出部分到货的单",
          all(x["status"] == 3 for x in partial_rows), [x["status"] for x in partial_rows][:5])

    # ---------- 10. 边界：停用 SKU 允许到货 ----------
    order_e, detail_e = new_order([sku_e], expect_items=1)
    created_orders.append(order_e)
    created_nos.append(detail_of(order_e)["order"]["replenishNo"])
    item_e = (detail_e.get("items") or [])[0]
    sql_exec(f"update yichen_mall.pms_sku set status=0 where id={sku_e};")
    try:
        st, r = receive(order_e, [{"orderItemId": item_e["id"], "arrivedQty": item_e["suggestQty"]}])
        check("SKU 停用后仍允许登记到货", code_of((st, r)) == 0
              and (data_of((st, r)) or {}).get("order", {}).get("status") == 4,
              f"{st} {msg_of((st, r))}")
    finally:
        sql_exec(f"update yichen_mall.pms_sku set status=1 where id={sku_e};")
    check("停用状态已还原", db_scalar(f"select status from yichen_mall.pms_sku where id={sku_e};") == "1",
          sku_e)

    # ---------- 11. 边界：SKU 已删除拒绝 ----------
    order_f, detail_f = new_order([sku_f], expect_items=1)
    created_orders.append(order_f)
    created_nos.append(detail_of(order_f)["order"]["replenishNo"])
    item_f = (detail_f.get("items") or [])[0]
    sql_exec(f"update yichen_mall.pms_sku set deleted=1 where id={sku_f};")
    try:
        st, r = receive(order_f, [{"orderItemId": item_f["id"], "arrivedQty": 1}])
        check("SKU 已删除时登记被拒且提示走批量调库存",
              "已删除，无法登记到货（错数请走批量调库存）" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("被拒后没有留下到货单",
              db_scalar(f"select count(*) from yichen_mall.pms_replenish_receipt where order_id={order_f};")
              == "0", order_f)
        check("被拒后明细 arrived_qty 仍是 0",
              db_scalar(f"select arrived_qty from yichen_mall.pms_replenish_order_item where id={item_f['id']};")
              == "0", item_f["id"])
    finally:
        sql_exec(f"update yichen_mall.pms_sku set deleted=0 where id={sku_f};")
    st, r = receive(order_f, [{"orderItemId": item_f["id"], "arrivedQty": item_f["suggestQty"]}])
    check("SKU 恢复后同一张单可以正常登记", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

    # 待下单那张单始终没登记到货，确认它没被脏写
    pending_detail = detail_of(order_pending)
    check("待下单 / 已下单的单没被门禁用例写出脏数据",
          (pending_detail.get("items") or [{}])[0].get("arrivedQty") == 0,
          pending_detail.get("items"))

    # ---------- 12. 清场 ----------
    ids = ",".join(str(x) for x in created_orders if x)
    sql_exec("delete from yichen_mall.pms_replenish_receipt_item where receipt_id in "
             f"(select id from yichen_mall.pms_replenish_receipt where order_id in ({ids}));")
    sql_exec(f"delete from yichen_mall.pms_replenish_receipt where order_id in ({ids});")
    sql_exec(f"delete from yichen_mall.pms_replenish_order_item where order_id in ({ids});")
    sql_exec(f"delete from yichen_mall.pms_replenish_order where id in ({ids});")
    sql_exec("delete from yichen_mall.pms_replenish_rule "
             f"where sku_id in ({','.join(str(x) for x in created_rules)}) and remark='e2e-{TAG}';")
    nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
    if nos:
        sql_exec(f"delete from yichen_mall.pms_stock_log where change_type=8 and order_no in ({nos});")
    for sku_id, stock in original.items():
        set_stock(sku_id, stock)

    check("清场后本次补货单与到货单都没了",
          db_scalar(f"select count(*) from yichen_mall.pms_replenish_order where id in ({ids});") == "0"
          and db_scalar(f"select count(*) from yichen_mall.pms_replenish_receipt where order_id in ({ids});") == "0",
          ids)
    # 断言只锁本套自己的单号范围：全局 count 会把别的套（或人工演示）留下的采购入库算进来，
    # v0.54.0 收口时这条全局断言在 CI 上偶发报 1 条、本地按 27→30→31→32 顺序复跑为 0，
    # 所以改成「本套范围必须 0」，全局残留只打印供排查、不判失败
    scope_sql = nos if nos else "''"
    left_own = db_scalar("select count(*) from yichen_mall.pms_stock_log where change_type=8 "
                         f"and order_no in ({scope_sql});")
    left_all = db_scalar("select count(*) from yichen_mall.pms_stock_log where change_type=8;")
    check("清场后本套 8 类流水没留残余", left_own == "0", left_own)
    if left_all not in (None, "0"):
        print(f"       （提示：库里另有 {left_all} 条采购入库流水不属于本套，未清理）")
    check("清场后库存已还原", all(stock_of(s) == original[s] for s in skus), original)

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M56 采购到货回填全链路通过 ✅")


if __name__ == "__main__":
    main()
