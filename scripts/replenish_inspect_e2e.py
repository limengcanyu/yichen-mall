#!/usr/bin/env python3
"""M58 采购到货质检与让步接收回归（第 34 套，接口层）。

覆盖：
  权限   —— 匿名登记到货 / 读到货记录 401、会员登记与写规则 403
  开关   —— 规则三入口都带 inspectRequired（批量保存 / 单条更新 / 列表回读）、缺省 0、
            preview 行与订单明细行都下发该开关
  互斥   —— 免检行带三数被拒、需检行缺三数被拒、三数和 ≠ 本次到货被拒、负数被 DTO 拦
  超收   —— 三数之和超剩余被拒，库存/到货单/明细都不动（不做冲销）
  部分   —— 合格 6 / 让步 1 / 拒收 3 → 只入库 7 件、流水 1 条、结论「部分拒收」、状态 3
  让步   —— 合格 8 / 让步 2 → 结论「含让步」，让步同样入库
  全拒收 —— 全拒收（入库 0）不写流水但件数照样计入到货，整单可进「已到货(4)」
  全合格 —— 需检行三数和 = 到货且拒收 0 → 结论「全合格」；规则改成需检即时生效
  记录   —— 到货明细带三数与 conclusion / conclusionLabel，单头与列表带 receivedQty / rejectedQty
  清场   —— 补货单/到货单/明细/规则/采购入库流水清零、库存还原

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
import subprocess
import sys
import time
import urllib.error
import urllib.request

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
                 {"phone": phone, "password": "abc123456", "nickname": f"质检{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册质检测试会员失败：{phone} -> {st} {r}")
    return token


def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def set_inspect(sku_id, flag):
    """按 SKU 改规则（先批量保存拿 id，再走单条更新接口验证第二条写入口）。"""
    save_rules([{"skuId": sku_id, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
                 "inspectRequired": flag, "remark": f"e2e-{TAG}"}])
    st, r = call("GET", "/api/admin/replenish/rules?pageSize=100", token=ADMIN)
    rule = [x for x in ((data_of((st, r)) or {}).get("records") or []) if x["skuId"] == sku_id]
    if not rule:
        sys.exit(f"规则回读失败：{sku_id} -> {r}")
    return rule[0]


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_order(sku_ids, sales_days=30):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": sku_ids, "salesDays": sales_days}, ADMIN)


def mark_ordered(order_id):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", {}, ADMIN)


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


def stock_logs(sku_id):
    return db_rows(
        "select change_type, change_qty, stock_after, order_no, operator, remark "
        f"from yichen_mall.pms_stock_log where sku_id={sku_id} and change_type=8 order by id;"
    ) or []


def new_order(sku_ids, expect_items=None):
    """生成补货单 + 标记已下单，返回 (orderId, detail)。"""
    created = data_of(create_order(sku_ids)) or {}
    oid = created.get("orderId")
    if not oid:
        sys.exit(f"生成补货单失败：{created}")
    mark_ordered(oid)
    detail = detail_of(oid)
    if expect_items is not None and len(detail.get("items") or []) != expect_items:
        sys.exit(f"补货单明细行数不符合预期：{detail.get('items')}")
    return oid, detail


def main():
    global ADMIN
    ADMIN = login()

    # ---------- 0. 造场景：4 个演示 SKU，a/b 需检、c/d 免检 ----------
    rows = db_rows(
        "select id, sku_no, name, stock from yichen_mall.pms_sku "
        "where deleted=0 and status=1 order by id limit 4;"
    )
    if not rows or len(rows) < 4:
        sys.exit("演示数据不足：请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    skus = [int(r[0]) for r in rows]
    sku_a, sku_b, sku_c, sku_d = skus[:4]
    original = {int(r[0]): int(r[3]) for r in rows}
    created_orders = []
    created_nos = []
    try:
        for sku_id in skus:
            set_stock(sku_id, 0)
        st, r = save_rules([
            {"skuId": sku_a, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"},
            {"skuId": sku_b, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"},
            {"skuId": sku_c, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 0, "remark": f"e2e-{TAG}"},
            {"skuId": sku_d, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 0, "remark": f"e2e-{TAG}"},
        ])
        check("批量保存 4 条规则（带 inspectRequired）", data_of((st, r)) == 4, f"{st} {r}")

        st, r = call("GET", "/api/admin/replenish/rules?pageSize=100", token=ADMIN)
        rules = {x["skuId"]: x for x in ((data_of((st, r)) or {}).get("records") or [])}
        check("规则列表回读 inspectRequired（需检 1 / 免检 0）",
              rules.get(sku_a, {}).get("inspectRequired") == 1
              and rules.get(sku_c, {}).get("inspectRequired") == 0, rules.get(sku_a))
        rule_a = rules.get(sku_a) or {}

        st, r = call("PUT", f"/api/admin/replenish/rules/{rule_a.get('id')}",
                     {"safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
                      "inspectRequired": 0, "remark": f"e2e-{TAG}"}, ADMIN)
        check("单条更新接口能关掉需检开关",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("inspectRequired") == 0,
              f"{st} {msg_of((st, r))}")
        st, r = call("PUT", f"/api/admin/replenish/rules/{rule_a.get('id')}",
                     {"safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
                      "inspectRequired": 1, "remark": f"e2e-{TAG}"}, ADMIN)
        check("单条更新接口能再打开需检开关",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("inspectRequired") == 1,
              f"{st} {msg_of((st, r))}")

        st, r = call("POST", "/api/admin/replenish/rules", {"items": [
            {"skuId": sku_d, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5, "remark": f"e2e-{TAG}"},
        ]}, ADMIN)
        st, r = call("GET", "/api/admin/replenish/rules?pageSize=100", token=ADMIN)
        plain = {x["skuId"]: x for x in ((data_of((st, r)) or {}).get("records") or [])}
        check("不传 inspectRequired 时按 0 落库", plain.get(sku_d, {}).get("inspectRequired") == 0,
              plain.get(sku_d))

        st, r = call("GET", "/api/admin/replenish/preview?salesDays=30", token=ADMIN)
        preview = {x["skuId"]: x for x in ((data_of((st, r)) or {}).get("rows") or [])}
        check("preview 行下发 inspectRequired（a=1 / c=0）",
              preview.get(sku_a, {}).get("inspectRequired") == 1
              and preview.get(sku_c, {}).get("inspectRequired") == 0,
              {k: v.get("inspectRequired") for k, v in preview.items()})
        # 建议量算式吃「近 N 天日销」，全量序列里前面的购买类回归会给这枚 SKU 留销量，
        # 所以只断言自洽口径（不低于安全库存缺口、按起订量取整），不硬编码件数
        row_a = preview.get(sku_a, {})
        check("preview 建议量：零库存下不低于安全库存缺口且按起订量取整",
              (row_a.get("suggestQty") or 0) >= (row_a.get("safetyStock") or 0) - (row_a.get("availableStock") or 0)
              and (row_a.get("suggestQty") or 0) % (row_a.get("minOrderQty") or 1) == 0, row_a)

        # a+b 混单（两行都需检）、c 单（免检）
        order_ab, detail_ab = new_order([sku_a, sku_b], expect_items=2)
        created_orders.append(order_ab)
        created_nos.append(detail_ab["order"]["replenishNo"])
        items_ab = {x["skuId"]: x for x in detail_ab.get("items") or []}
        item_a, item_b = items_ab[sku_a], items_ab[sku_b]
        suggest_a, suggest_b = item_a["suggestQty"], item_b["suggestQty"]
        check("订单明细行下发 inspectRequired（a=1 / b=1）",
              item_a.get("inspectRequired") == 1 and item_b.get("inspectRequired") == 1, items_ab)

        order_c, detail_c = new_order([sku_c], expect_items=1)
        created_orders.append(order_c)
        created_nos.append(detail_c["order"]["replenishNo"])
        item_c = (detail_c.get("items") or [])[0]
        suggest_c = item_c["suggestQty"]
        check("免检单明细行 inspectRequired=0", item_c.get("inspectRequired") == 0, item_c)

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
        st, r = call("POST", "/api/admin/replenish/rules",
                     {"items": [{"skuId": sku_a, "safetyStock": 1, "inspectRequired": 1}]})
        check("匿名写规则 401", st == 401, f"{st} {r}")
        st, r = call("POST", "/api/admin/replenish/rules",
                     {"items": [{"skuId": sku_a, "safetyStock": 1, "inspectRequired": 1}]}, member)
        check("会员写规则 403", st == 403, f"{st} {r}")

        # ---------- 2. 免检行带三数被拒 ----------
        stock_c_before = stock_of(sku_c)
        st, r = receive(order_c, [{"orderItemId": item_c["id"], "arrivedQty": 5,
                                   "qualifiedQty": 5, "concededQty": 0, "rejectedQty": 0}])
        check("免检行带三数被拒",
              "未开启到货质检，请勿填写合格 / 让步 / 拒收件数" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("被拒后免检 SKU 库存不变", stock_of(sku_c) == stock_c_before, stock_of(sku_c))
        check("被拒后没留下到货单",
              db_scalar(f"select count(*) from yichen_mall.pms_replenish_receipt where order_id={order_c};")
              == "0", order_c)

        # ---------- 3. 需检行缺三数被拒 ----------
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 5}])
        check("需检行缺三数被拒",
              "需要到货质检，请填写合格 / 让步 / 拒收件数" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("被拒后需检 SKU 库存不变", stock_of(sku_a) == 0, stock_of(sku_a))
        check("被拒后明细 arrived_qty 仍是 0",
              db_scalar(f"select arrived_qty from yichen_mall.pms_replenish_order_item where id={item_a['id']};")
              == "0", item_a["id"])

        # ---------- 4. 三数和 ≠ 本次到货 ----------
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 10,
                                    "qualifiedQty": 3, "concededQty": 3, "rejectedQty": 3}])
        check("三数和不等于本次到货被拒",
              "合格 + 让步 + 拒收需等于本次到货 10 件，当前合计 9 件" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")

        # ---------- 5. 负数被 DTO 拦 ----------
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 5, "qualifiedQty": -1}])
        check("合格件数为负被 DTO 拦下",
              code_of((st, r)) == 400 and "合格件数不能为负数" in msg_of((st, r)), f"{st} {r}")
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 5, "rejectedQty": -2}])
        check("拒收件数为负被 DTO 拦下",
              code_of((st, r)) == 400 and "拒收件数不能为负数" in msg_of((st, r)), f"{st} {r}")

        # ---------- 6. 本次到货超剩余被拒 ----------
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": suggest_a + 1,
                                    "qualifiedQty": suggest_a + 1, "concededQty": 0, "rejectedQty": 0}])
        check("本次到货超剩余被拒并提示剩余可到",
              f"剩余可到 {suggest_a} 件，本次填了 {suggest_a + 1} 件" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("超收被拒后库存不变", stock_of(sku_a) == 0, stock_of(sku_a))
        check("超收被拒后没留下到货单",
              db_scalar(f"select count(*) from yichen_mall.pms_replenish_receipt where order_id={order_ab};")
              == "0", order_ab)

        # ---------- 7. 部分拒收：合格 6 / 让步 1 / 拒收 3 ----------
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 10,
                                    "qualifiedQty": 6, "concededQty": 1, "rejectedQty": 3}],
                        f"部分拒收 {TAG}")
        first = data_of((st, r)) or {}
        first_order = first.get("order") or {}
        check("部分拒收登记成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        check("返回带 receivedQty / rejectedQty",
              first.get("arrivedQty") == 10 and first.get("receivedQty") == 7
              and first.get("rejectedQty") == 3, first)
        check("单头 status=3 且 receivedQty / rejectedQty 累计",
              first_order.get("status") == 3 and first_order.get("receivedQty") == 7
              and first_order.get("rejectedQty") == 3, first_order)
        check("单头 arrivedQty 按实到累计（= 入库 + 拒收）",
              first_order.get("arrivedQty") == 10, first_order)

        detail_after = detail_of(order_ab)
        row_a = [x for x in detail_after["items"] if x["id"] == item_a["id"]][0]
        row_b = [x for x in detail_after["items"] if x["id"] == item_b["id"]][0]
        check("明细行 arrived / received / rejected 三列各自正确",
              row_a["arrivedQty"] == 10 and row_a["receivedQty"] == 7 and row_a["rejectedQty"] == 3,
              row_a)
        check("未到的那行 receivedQty / rejectedQty 都是 0",
              row_b["receivedQty"] == 0 and row_b["rejectedQty"] == 0, row_b)
        check("剩余可到按实到扣减", row_a["remainQty"] == suggest_a - 10, row_a["remainQty"])
        check("库存只加合格 + 让步（拒收不入库）", stock_of(sku_a) == 7, stock_of(sku_a))
        logs = stock_logs(sku_a)
        check("只写一条入库流水且件数 = 合格 + 让步",
              len(logs) == 1 and logs[0][1] == "7" and logs[0][2] == "7", logs)
        check("DB 单表明细只落入库 / 拒收两列（合格 + 让步合并为入库）",
              db_scalar("select concat(arrived_qty,'|',received_qty,'|',rejected_qty) "
                        f"from yichen_mall.pms_replenish_order_item where id={item_a['id']};") == "10|7|3",
              item_a["id"])
        check("DB 到货记录明细落三数快照",
              db_scalar("select concat(qualified_qty,'|',conceded_qty,'|',rejected_qty,'|',arrived_qty) "
                        "from yichen_mall.pms_replenish_receipt_item "
                        f"where order_item_id={item_a['id']} and deleted=0;") == "6|1|3|10",
              item_a["id"])

        records = receipts_of(order_ab)
        record_a = [x for x in records if any(i["orderItemId"] == item_a["id"] for i in x["items"])][0]
        line_a = [i for i in record_a["items"] if i["orderItemId"] == item_a["id"]][0]
        check("到货明细回三数与结论码（部分拒收 = 3）",
              line_a.get("qualifiedQty") == 6 and line_a.get("concededQty") == 1
              and line_a.get("rejectedQty") == 3 and line_a.get("conclusion") == 3, line_a)
        check("到货明细带结论文案「部分拒收」", line_a.get("conclusionLabel") == "部分拒收", line_a)
        check("到货单头 arrivedQty 是实到件数（含拒收）", record_a.get("arrivedQty") == 10, record_a)

        # ---------- 8. 含让步：合格 8 / 让步 2 ----------
        st, r = receive(order_ab, [{"orderItemId": item_b["id"], "arrivedQty": 10,
                                    "qualifiedQty": 8, "concededQty": 2, "rejectedQty": 0}])
        check("含让步登记成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        check("让步件数也入库", stock_of(sku_b) == 10, stock_of(sku_b))
        record_b = [x for x in receipts_of(order_ab)
                    if any(i["orderItemId"] == item_b["id"] for i in x["items"])][0]
        line_b = [i for i in record_b["items"] if i["orderItemId"] == item_b["id"]][0]
        check("结论码 2 且文案「含让步」",
              line_b.get("conclusion") == 2 and line_b.get("conclusionLabel") == "含让步", line_b)
        after_ab = detail_of(order_ab)["order"]
        check("两行分别入库后单头 receivedQty = 17 / rejectedQty = 3",
              after_ab.get("receivedQty") == 17 and after_ab.get("rejectedQty") == 3, after_ab)

        # ---------- 9. a 行剩余 30 件全合格 ----------
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": suggest_a - 10,
                                    "qualifiedQty": suggest_a - 10, "concededQty": 0, "rejectedQty": 0}])
        check("剩余件全合格登记成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        check("全合格结论码 1 且文案「全合格」",
              [i for i in receipts_of(order_ab)[0]["items"]
               if i["orderItemId"] == item_a["id"]][0].get("conclusionLabel") == "全合格",
              receipts_of(order_ab)[0]["items"])
        check("累计入库 = 7 + 剩余件", stock_of(sku_a) == suggest_a - 3, stock_of(sku_a))
        check("a 行到齐后 remainQty 归零",
              [x for x in detail_of(order_ab)["items"] if x["id"] == item_a["id"]][0]["remainQty"] == 0,
              item_a["id"])

        # ---------- 10. b 行剩余 30 件全拒收：整单照样进已到货 ----------
        logs_b_before = len(stock_logs(sku_b))
        stock_b_before = stock_of(sku_b)
        st, r = receive(order_ab, [{"orderItemId": item_b["id"], "arrivedQty": suggest_b - 10,
                                    "qualifiedQty": 0, "concededQty": 0, "rejectedQty": suggest_b - 10}])
        done = (data_of((st, r)) or {}).get("order") or {}
        check("全拒收登记成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        check("全拒收后整单进「已到货(4)」",
              done.get("status") == 4 and done.get("statusLabel") == "已到货", done)
        # a 行入库 7 + 剩余 suggest_a-10，b 行含让步入库 10
        received_expect = 17 + suggest_a - 10
        check("单头 receivedQty 不变、rejectedQty 累加",
              done.get("receivedQty") == received_expect
              and done.get("rejectedQty") == 3 + suggest_b - 10, done)
        check("全拒收不动库存", stock_of(sku_b) == stock_b_before, stock_of(sku_b))
        check("全拒收不写采购入库流水", len(stock_logs(sku_b)) == logs_b_before, stock_logs(sku_b))
        record_all_reject = [x for x in receipts_of(order_ab)
                             if any(i["orderItemId"] == item_b["id"] for i in x["items"])][0]
        line_all_reject = [i for i in record_all_reject["items"] if i["orderItemId"] == item_b["id"]][0]
        check("全拒收结论码 4 且文案「全拒收」",
              line_all_reject.get("conclusion") == 4
              and line_all_reject.get("conclusionLabel") == "全拒收", line_all_reject)
        check("全拒收的到货单 arrivedQty 仍记实到件数",
              record_all_reject.get("arrivedQty") == suggest_b - 10, record_all_reject)

        # ---------- 11. 已到货的单不能再登记 ----------
        st, r = receive(order_ab, [{"orderItemId": item_a["id"], "arrivedQty": 1,
                                    "qualifiedQty": 1, "concededQty": 0, "rejectedQty": 0}])
        check("已到货的单不能再登记质检到货",
              "只有「已下单」「部分到货」的补货单可以登记到货，当前状态：已到货" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("被拒后到货单数量没变", len(receipts_of(order_ab)) == 4, len(receipts_of(order_ab)))

        # ---------- 12. 规则改成需检即时生效 ----------
        set_inspect(sku_c, 1)
        st, r = receive(order_c, [{"orderItemId": item_c["id"], "arrivedQty": 5}])
        check("规则改成需检后同一张单立刻要求三数",
              "需要到货质检，请填写合格 / 让步 / 拒收件数" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = receive(order_c, [{"orderItemId": item_c["id"], "arrivedQty": 5,
                                   "qualifiedQty": 5, "concededQty": 0, "rejectedQty": 0}])
        check("补三数后登记成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        check("需检全合格入库 5 件", stock_of(sku_c) == 5, stock_of(sku_c))
        line_c = receipts_of(order_c)[0]["items"][0]
        check("需检行的到货记录带三数与「全合格」",
              line_c.get("qualifiedQty") == 5 and line_c.get("conclusion") == 1
              and line_c.get("conclusionLabel") == "全合格", line_c)

        set_inspect(sku_c, 0)
        st, r = receive(order_c, [{"orderItemId": item_c["id"], "arrivedQty": 5}])
        check("规则改回免检后单值到货又能通过", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        no_inspect_rec = [x for x in receipts_of(order_c)
                          if x["items"][0]["qualifiedQty"] == 5
                          and x["items"][0]["rejectedQty"] == 0
                          and x["items"][0]["concededQty"] == 0]
        check("免检登记的到货记录按「全合格」口径落库（合格 = 实到）",
              len(no_inspect_rec) >= 1 and stock_of(sku_c) == 10, stock_of(sku_c))

        # ---------- 13. 列表与详情口径一致 ----------
        st, r = call("GET", "/api/admin/replenish/orders?status=4&pageSize=100", token=ADMIN)
        received_rows = (data_of((st, r)) or {}).get("records") or []
        hit = [x for x in received_rows if x["id"] == order_ab]
        check("status=4 能查到「全拒收也到齐」的单", bool(hit), [x["id"] for x in received_rows][:5])
        check("列表行 receivedQty / rejectedQty 与详情一致",
              bool(hit) and hit[0]["receivedQty"] == received_expect
              and hit[0]["rejectedQty"] == 3 + suggest_b - 10, hit[:1])
        check("列表行 arrivedQty = 入库 + 拒收",
              bool(hit) and hit[0]["arrivedQty"] == received_expect + 3 + suggest_b - 10, hit[:1])

        st, r = call("GET", "/api/admin/replenish/orders?status=3&pageSize=100", token=ADMIN)
        partial_rows = (data_of((st, r)) or {}).get("records") or []
        check("status=3 筛选只出部分到货的单",
              all(x["status"] == 3 for x in partial_rows), [x["status"] for x in partial_rows][:5])

    finally:
        # ---------- 14. 清场 ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        sql_exec("delete from yichen_mall.pms_replenish_receipt_item where receipt_id in "
                 f"(select id from yichen_mall.pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from yichen_mall.pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from yichen_mall.pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from yichen_mall.pms_replenish_order where id in ({ids});")
        sql_exec("delete from yichen_mall.pms_replenish_rule "
                 f"where sku_id in ({','.join(str(x) for x in skus)}) and remark='e2e-{TAG}';")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from yichen_mall.pms_stock_log "
                     f"where change_type=8 and order_no in ({nos});")
        for sku_id, stock in original.items():
            set_stock(sku_id, stock)

        check("清场后本次补货单与到货单都没了",
              db_scalar(f"select count(*) from yichen_mall.pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(
                  f"select count(*) from yichen_mall.pms_replenish_receipt where order_id in ({ids});") == "0",
              ids)
        check("清场后 e2e 规则没留残余",
              db_scalar("select count(*) from yichen_mall.pms_replenish_rule "
                        f"where remark='e2e-{TAG}';") == "0", TAG)
        check("清场后库存已还原", all(stock_of(s) == original[s] for s in skus), original)

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M58 采购到货质检与让步接收全链路通过 ✅")


if __name__ == "__main__":
    main()
