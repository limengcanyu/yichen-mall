#!/usr/bin/env python3
"""M71 应付账期与付款计划回归（第 47 套，接口层）。

覆盖：
  账期   —— 到货时快照供应商账期：到期日 = 到货日 + 快照账期；改供应商账期不回刷历史单；
           历史单快照为空按 30 天兜底
  应付   —— 一条应付 = 一张到货单，金额 = 入库件数（合格 + 让步）× 下单成本价快照，
           拒收件不进金额、全拒收单（0 元）不进列表
  缺价   —— 一行缺成本价整单金额为空（金额待补，不给部分和），状态 4、不进金额只进 pendingCostCount
  逾期   —— 今天 > 到期日 且未付 > 0 才算逾期；等于到期日当天不算
  账龄   —— 未付金额 5 桶（未到期 / 0-30 / 31-60 / 61-90 / 90+），合计恒等于未付合计
  窗口   —— summary 按到货时间截天数（30/90/180，其余回落 90）；列表不设窗口（旧账要能看见）
  付款   —— 一次冲多张（同一供应商）、金额服务端重算、超额/跨供应商/未指定/待补/重复行/未来时间全拒
  撤销   —— 已付金额随状态过滤自动回落、明细留痕、重复撤销幂等
  只读   —— 应付三端点与付款登记前后库存、库存流水条数不变（付款是纯财务动作）
  清场   —— 付款 / 到货 / 单 / 规则 / 自建供应商全删，SKU 供应商与成本价与库存还原，汇总与基线深度相等

口径：
  本套自建 2 家供应商（甲账期 30 / 乙账期 0），把演示 SKU 临时挂过去，所以每家供应商行本套独享、
  可精确断言；「未指定供应商」组被演示数据占着，一律「与本套基线做差」。
  逾期与历史窗口的到货靠 SQL 把 created_at 前移造出来。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import datetime
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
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

TOTAL_INT_KEYS = [
    "overdueCount", "overdueSuppliers", "pendingCostCount", "receiptCount",
]
SUPPLIER_INT_KEYS = [
    "overdueCount", "receiptCount", "pendingCostCount",
]
AGING_KEYS = ["notDue", "d0to30", "d31to60", "d61to90", "d90plus"]


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    # 金额一律用字符串传（默认 str 转换），BigDecimal 由 Jackson 按字符串精确解析
    data = json.dumps(body, default=str).encode() if body is not None else None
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
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-N", "-B",
             "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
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
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-B",
         "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
        capture_output=True, text=True, timeout=30,
    )


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"应付{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册应付测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 应付 / 付款端点 ----------
def payable_summary(days=None, supplier_id=None, keyword=None, token=None):
    query = {}
    if days is not None:
        query["days"] = days
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if keyword is not None:
        query["keyword"] = keyword
    path = "/api/admin/payables/summary"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def payable_list(status=None, supplier_id=None, keyword=None, page_no=None, page_size=None, token=None):
    query = {}
    if status is not None:
        query["status"] = status
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if keyword is not None:
        query["keyword"] = keyword
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/payables"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def payable_detail(receipt_id, token=None):
    return call("GET", f"/api/admin/payables/{receipt_id}", None,
                token if token is not None else ADMIN)


def payment_list(supplier_id=None, keyword=None, page_no=None, page_size=None, token=None):
    query = {}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if keyword is not None:
        query["keyword"] = keyword
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/payments"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def payment_create(supplier_id, paid_at, method, items, remark=None, token=None):
    body = {"supplierId": supplier_id, "paidAt": paid_at, "method": method, "items": items}
    if remark is not None:
        body["remark"] = remark
    return call("POST", "/api/admin/payments", body, token if token is not None else ADMIN)


def payment_void(payment_id, reason, token=None):
    return call("POST", f"/api/admin/payments/{payment_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


def reconcile_summary(supplier_id, date_from, date_to):
    """M60 供应商对账汇总（同窗口金额对账用）。"""
    query = urllib.parse.urlencode({"from": date_from, "to": date_to, "supplierId": supplier_id})
    return call("GET", "/api/admin/supplier-reconcile/summary?" + query, None, ADMIN)


# ---------- 采购链路（造数） ----------
def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def set_cost(sku_id, cost):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": cost}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_supplier(name, payment_days):
    return call("POST", "/api/admin/suppliers", {"name": name, "paymentDays": payment_days}, ADMIN)


def update_supplier(supplier_id, name, payment_days):
    return call("PUT", f"/api/admin/suppliers/{supplier_id}",
                {"name": name, "paymentDays": payment_days}, ADMIN)


def create_order(sku_ids):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": sku_ids, "salesDays": 30}, ADMIN)


def mark_ordered(order_id, remark=None):
    body = {"remark": remark} if remark else {}
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", body, ADMIN)


def receive(order_id, order_item_id, arrived, qualified, conceded, rejected):
    """需检规则必须传三数（M58：三者之和 = 实到件数）。"""
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts",
                {"items": [{"orderItemId": order_item_id, "arrivedQty": arrived,
                            "qualifiedQty": qualified, "concededQty": conceded,
                            "rejectedQty": rejected}]}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def stock_log_count():
    value = db_scalar("select count(*) from pms_stock_log;")
    return int(value) if value is not None else None


def money(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def ints_of(row, keys):
    row = row or {}
    return {key: int(row.get(key) or 0) for key in keys}


def aging_of(payload):
    aging = (payload or {}).get("aging") or {}
    return {key: money(aging.get(key) or 0) for key in AGING_KEYS}


def row_of(payload, supplier_id):
    for row in (payload or {}).get("suppliers") or []:
        if row.get("supplierId") == supplier_id:
            return row
    return None


def record_of(payload, receipt_id):
    for row in (payload or {}).get("records") or []:
        if row.get("receiptId") == receipt_id:
            return row
    return None


def receipt_id_of(order_id):
    value = db_scalar(f"select id from pms_replenish_receipt where order_id = {order_id} "
                      "order by id desc limit 1;")
    return int(value) if value else None


def shift_receipt_days_ago(order_id, days):
    """把某单的到货与下单时间一起前移，造逾期与窗口外的历史到货。"""
    sql_exec(f"update pms_replenish_receipt set created_at = now() - interval {days} day "
             f"where order_id = {order_id};")
    sql_exec(f"update pms_replenish_receipt_item i join pms_replenish_receipt r "
             f"on r.id = i.receipt_id set i.created_at = now() - interval {days} day "
             f"where r.order_id = {order_id};")
    sql_exec(f"update pms_replenish_order set ordered_at = now() - interval {days} day "
             f"where id = {order_id};")


def stamp(minutes_ago):
    """付款时间以服务端（MySQL 容器，TZ=Asia/Shanghai）时钟为基准。

    CI runner 是 UTC、容器是 +08，用本机 datetime.now() 造的时间在 UTC 00:00~00:30
    （北京 08:00~08:30）与 UTC 16:00 之后（北京次日 00:00~08:00）会与容器差一天，
    付款时间窗口判定随之偏移。统一走 DB 时钟消除 runner 时区差异。
    """
    return db_scalar(f"select date_format(now() - interval {minutes_ago} minute, '%Y-%m-%dT%H:%i:%s');")


def server_today():
    """服务端「今天」：账期 date 断言一律以容器时钟为准（同 stamp 的理由）。"""
    raw = db_scalar("select curdate();")
    return datetime.date.fromisoformat(raw) if raw else datetime.date.today()


def make_order(sku_id, remark):
    """建一张单 SKU 的补货单并标记已下单；返回 (orderId, orderItemId, replenishNo)。"""
    st, r = create_order([sku_id])
    orders = (data_of((st, r)) or {}).get("orders") or []
    if not orders:
        sys.exit(f"生成补货单失败（SKU {sku_id}）：{st} {r}")
    oid = orders[0].get("orderId")
    st, r = mark_ordered(oid, remark)
    if code_of((st, r)) != 0:
        sys.exit(f"标记已下单失败（{oid}）：{st} {r}")
    head = order_detail(oid)
    items = head.get("items") or []
    if not items:
        sys.exit(f"补货单 {oid} 没有明细")
    return oid, items[0].get("id"), (head.get("order") or {}).get("replenishNo") or ""


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()

    # ---------- 0. 六个可挂供应商在售 SKU + 一个未指定 SKU ----------
    with_supplier = db_rows(
        "select id, sku_no, supplier_id, cost_price, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 6;")
    without_supplier = db_rows(
        "select id, sku_no, supplier_id, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is null order by id limit 1;")
    if not with_supplier or len(with_supplier) < 5 or not without_supplier:
        sys.exit("演示数据不足：需要至少 5 个带供应商、1 个未指定供应商的在售 SKU，"
                 "请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    skus = [
        {
            "id": int(row[0]), "no": row[1], "old_supplier": int(row[2]),
            "old_cost": row[3], "old_stock": int(row[4]), "supplier": None,
        }
        for row in with_supplier[:5]
    ]
    sku_u = {
        "id": int(without_supplier[0][0]), "no": without_supplier[0][1],
        "old_cost": None, "old_stock": int(without_supplier[0][3]),
    }
    print(f"场景：SKU {[x['no'] for x in skus]}（分挂 2 家自建供应商）与 "
          f"{sku_u['no']}（未指定供应商），TAG={TAG}")

    # ---------- 1. 基线（未指定组按差量断言） ----------
    st, r = payable_summary(90)
    base = data_of((st, r)) or {}
    check("基线汇总可读且回显区间", st == 200 and base.get("days") == 90
          and base.get("label") == "近 90 天" and bool(base.get("totals")), f"{st} {r}")
    base_unspecified = row_of(base, None)
    base_total = base.get("totals") or {}
    base_aging = aging_of(base)

    created_orders = []
    created_nos = []
    payments = []
    supplier_ids = []
    try:
        # ---------- 2. 两家自建供应商（甲账期 30 / 乙账期 0）+ 需检规则 + 成本价 ----------
        st, r = create_supplier(f"账期e2e甲 {TAG}", 30)
        sup_a = (data_of((st, r)) or {}).get("id")
        st2, r2 = create_supplier(f"账期e2e乙 {TAG}", 0)
        sup_b = (data_of((st2, r2)) or {}).get("id")
        if not sup_a or not sup_b:
            sys.exit(f"自建供应商失败：{st} {r} / {st2} {r2}")
        supplier_ids = [sup_a, sup_b]
        names = {sup_a: f"账期e2e甲 {TAG}", sup_b: f"账期e2e乙 {TAG}"}
        st, r = call("GET", "/api/admin/suppliers?pageSize=100&keyword=" + TAG, None, ADMIN)
        rows = (data_of((st, r)) or {}).get("records") or []
        days_of = {row.get("id"): row.get("paymentDays") for row in rows}
        check("两家自建供应商建出来且账期回显 30 / 0",
              days_of.get(sup_a) == 30 and days_of.get(sup_b) == 0, days_of)

        for index, sku in enumerate(skus):
            owner = sup_a if index < 3 else sup_b
            sku["supplier"] = owner
            out = sql_exec(f"update pms_sku set supplier_id={owner} where id={sku['id']};")
            if out.returncode != 0:
                sys.exit(f"挂供应商失败：{out.stderr[:120]}")
        cost_of = {skus[0]["id"]: "12.50", skus[1]["id"]: "10.00", skus[2]["id"]: "5.00",
                   skus[3]["id"]: "20.00", skus[4]["id"]: None}
        for sku in skus:
            set_cost(sku["id"], cost_of[sku["id"]])
            set_stock(sku["id"], 0)
        set_cost(sku_u["id"], "10.00")
        set_stock(sku_u["id"], 0)
        check("5 个演示 SKU 挂过去（甲 3 / 乙 2）+ 未指定 1 个，库存清零、成本价就位",
              all(sku["supplier"] for sku in skus)
              and db_scalar(f"select cost_price from pms_sku where id={skus[4]['id']};") in (None, "NULL"),
              [sku["supplier"] for sku in skus])
        st, r = save_rules([
            {"skuId": sku["id"], "safetyStock": 120, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"} for sku in skus
        ] + [{"skuId": sku_u["id"], "safetyStock": 120, "coverDays": 1, "minOrderQty": 5,
              "inspectRequired": 1, "remark": f"e2e-{TAG}"}])
        check("批量保存 6 条需检规则", data_of((st, r)) == 6, f"{st} {r}")

        # ---------- 3. 造到货：本期 / 部分拒收逾期 / 窗口外 / 现结 / 缺价 / 未指定 ----------
        sku_a1, sku_a2, sku_a3, sku_b1, sku_b2 = skus
        plan = [
            ("a1", sku_a1, 40, 40, 0, 0, 0),
            ("a2", sku_a2, 10, 8, 0, 2, 75),
            ("a3", sku_a3, 4, 4, 0, 0, 150),
            ("b1", sku_b1, 5, 5, 0, 0, 0),
            ("b2", sku_b2, 3, 3, 0, 0, 0),
            ("u1", sku_u, 2, 2, 0, 0, 0),
        ]
        orders = {}
        for key, sku, arrived, qualified, conceded, rejected, shift in plan:
            oid, item_id, no = make_order(sku["id"], f"应付{key} {TAG}")
            created_orders.append(oid)
            created_nos.append(no)
            st, r = receive(oid, item_id, arrived, qualified, conceded, rejected)
            if code_of((st, r)) != 0:
                sys.exit(f"到货失败（{key}）：{st} {msg_of((st, r))}")
            if shift:
                shift_receipt_days_ago(oid, shift)
            orders[key] = {"orderId": oid, "no": no, "received": qualified + conceded,
                           "rejected": rejected, "arrived": arrived,
                           "receivedAmount": (data_of((st, r)) or {}).get("receivedAmount"),
                           "receiptId": receipt_id_of(oid)}
            orders[key]["receiptNo"] = db_scalar("select receipt_no from pms_replenish_receipt "
                                                 f"where id={orders[key]['receiptId']};")
        check("六张到货单都落库（甲 3 / 乙 2 / 未指定 1）",
              all(orders[k]["receiptId"] for k in orders), orders)
        check("A1 全额入库 40 件、入库金额 = 40 × 12.50 = 500.00",
              money(orders["a1"]["receivedAmount"]) == Decimal("500.00"),
              orders["a1"]["receivedAmount"])
        check("A2 部分拒收：入库 80.00（8 × 10.00），拒收 2 件不进金额",
              money(orders["a2"]["receivedAmount"]) == Decimal("80.00"),
              orders["a2"]["receivedAmount"])
        check("B2 缺成本价：入库金额为空不算 0",
              orders["b2"]["receivedAmount"] is None, orders["b2"]["receivedAmount"])
        sql_exec(f"update pms_replenish_receipt set payment_days = null "
                 f"where id = {orders['a3']['receiptId']};")
        check("A3 账期快照抹成空（验证历史单按 30 天兜底）",
              db_scalar(f"select payment_days from pms_replenish_receipt "
                        f"where id={orders['a3']['receiptId']};") in (None, "NULL"))
        sql_exec(f"update pms_replenish_receipt set payment_days = 30 "
                 f"where id = {orders['a1']['receiptId']};")
        sql_exec(f"update pms_replenish_receipt set payment_days = 30 "
                 f"where id = {orders['a2']['receiptId']};")
        sql_exec(f"update pms_replenish_receipt set payment_days = 0 "
                 f"where id = {orders['b1']['receiptId']};")
        sql_exec(f"update pms_replenish_receipt set payment_days = 30 "
                 f"where id = {orders['u1']['receiptId']};")

        # ---------- 4. 台账：排序 / 到期日 / 逾期 / 状态 / 金额 ----------
        st, r = payable_list(supplier_id=sup_a, page_size=50)
        page = data_of((st, r)) or {}
        records = page.get("records") or []
        check("甲台账三行、按逾期天数倒序（A3 逾期 120 → A2 逾期 45 → A1 未到期）",
              page.get("total") == 3
              and [x.get("replenishNo") for x in records]
              == [orders["a3"]["no"], orders["a2"]["no"], orders["a1"]["no"]],
              [x.get("replenishNo") for x in records])
        a1 = record_of(page, orders["a1"]["receiptId"]) or {}
        a2 = record_of(page, orders["a2"]["receiptId"]) or {}
        a3 = record_of(page, orders["a3"]["receiptId"]) or {}
        check("A1 应付 500.00 / 未付 500.00 / 状态 0 未付 / 未逾期",
              money(a1.get("payableAmount")) == Decimal("500.00")
              and money(a1.get("unpaidAmount")) == Decimal("500.00")
              and a1.get("status") == 0 and a1.get("statusLabel") == "未付"
              and a1.get("overdue") is False and a1.get("overdueDays") is None, a1)
        check("A1 账期 30、到期日 = 到货日 + 30",
              a1.get("paymentDays") == 30
              and str(a1.get("dueDate")) == str(today + datetime.timedelta(days=30)), a1.get("dueDate"))
        check("A2 部分拒收 → 应付 80.00（拒收 2 件不进金额）",
              money(a2.get("payableAmount")) == Decimal("80.00"), a2.get("payableAmount"))
        check("A2 逾期 45 天（到期日 = 到货日 + 30，已过 45 天）",
              a2.get("overdue") is True and a2.get("overdueDays") == 45
              and str(a2.get("dueDate")) == str(today - datetime.timedelta(days=45)),
              (a2.get("overdueDays"), a2.get("dueDate")))
        check("A3 账期快照为空按 30 天兜底、逾期 120 天",
              a3.get("paymentDays") == 30 and a3.get("overdueDays") == 120
              and str(a3.get("dueDate")) == str(today - datetime.timedelta(days=120)),
              (a3.get("paymentDays"), a3.get("overdueDays")))
        st, r = payable_list(supplier_id=sup_b, page_size=50)
        page_b = data_of((st, r)) or {}
        b1 = record_of(page_b, orders["b1"]["receiptId"]) or {}
        b2 = record_of(page_b, orders["b2"]["receiptId"]) or {}
        check("B1 账期 0 现结：到期日 = 到货当天、当天不算逾期（未付 > 0）",
              b1.get("paymentDays") == 0 and str(b1.get("dueDate")) == str(today)
              and b1.get("overdue") is False, (b1.get("paymentDays"), b1.get("dueDate")))
        check("B2 缺成本价 → 状态 4 金额待补、金额与未付为空、missingCostRows = 1",
              b2.get("status") == 4 and b2.get("statusLabel") == "金额待补"
              and b2.get("payableAmount") is None and b2.get("unpaidAmount") is None
              and b2.get("missingCostRows") == 1, b2)
        st, r = payable_list(supplier_id=0, page_size=100)
        unspecified = (data_of((st, r)) or {}).get("records") or []
        mine_u = record_of((data_of((st, r)) or {}), orders["u1"]["receiptId"]) or {}
        check("supplierId=0 只看「未指定供应商」组，能在里面找到本套那张（应付 20.00）",
              bool(mine_u) and money(mine_u.get("payableAmount")) == Decimal("20.00")
              and all(x.get("supplierId") is None for x in unspecified), mine_u)

        # ---------- 5. 台账：筛选 / 关键词 / 分页 / 参数 ----------
        st, r = payable_list(status=0, supplier_id=sup_a, page_size=50)
        check("status=0 未付：甲 3 条（一分没付时 A1 / A2 / A3 都是未付）",
              (data_of((st, r)) or {}).get("total") == 3, data_of((st, r)))
        st, r = payable_list(status=1, supplier_id=sup_a, page_size=50)
        check("status=1 部分已付：还没付过款 → 0 条",
              (data_of((st, r)) or {}).get("total") == 0, data_of((st, r)))
        st, r = payable_list(status=4, supplier_id=sup_b, page_size=50)
        check("status=4 金额待补：乙 1 条（B2）",
              (data_of((st, r)) or {}).get("total") == 1, data_of((st, r)))
        st, r = payable_list(status="abc", supplier_id=sup_a, page_size=50)
        check("status=abc 回落「全部」而不是报错", (data_of((st, r)) or {}).get("total") == 3,
              data_of((st, r)))
        st, r = payable_list(keyword=orders["a2"]["receiptNo"], page_size=50)
        check("keyword 按到货单号精确命中 1 条（列表关键词匹配单号）",
              (data_of((st, r)) or {}).get("total") == 1, data_of((st, r)))
        st, r = payable_list(keyword=TAG, page_size=50)
        check("keyword 按供应商名命中本套 6 条（甲 3 + 乙 2 + 未指定供应商名不含 TAG 不算）",
              (data_of((st, r)) or {}).get("total") == 5, data_of((st, r)))
        st, r = payable_list(supplier_id=sup_a, page_size=2, page_no=1)
        check("分页：甲 pageSize=2 首页 2 条、total 仍 3",
              len((data_of((st, r)) or {}).get("records") or []) == 2
              and (data_of((st, r)) or {}).get("total") == 3, data_of((st, r)))
        st, r = payable_list(supplier_id=sup_a, page_size=2, page_no=2)
        check("分页：第二页 1 条", len((data_of((st, r)) or {}).get("records") or []) == 1,
              data_of((st, r)))
        st, r = payable_list(keyword="x" * 33)
        check("关键词超过 32 字报业务文案", code_of((st, r)) == 1000
              and "关键词最多 32 字" in msg_of((st, r)), f"{st} {r}")

        # ---------- 6. 详情：到货明细行 + 缺价行 + 付款记录 ----------
        st, r = payable_detail(orders["a2"]["receiptId"])
        detail = data_of((st, r)) or {}
        lines = detail.get("lines") or []
        head = detail.get("payable") or {}
        check("A2 详情：明细 1 行（到货 10 / 入库 8 / 拒收 2）",
              len(lines) == 1 and lines[0].get("arrivedQty") == 10
              and lines[0].get("receivedQty") == 8 and lines[0].get("rejectedQty") == 2, lines[:1])
        check("A2 详情：行单价 10.00、行金额 80.00（只算入库件）",
              money(lines[0].get("unitPrice")) == Decimal("10.00")
              and money(lines[0].get("lineAmount")) == Decimal("80.00"), lines[:1])
        check("A2 详情：单据头未付 80.00、付款记录 0 条",
              money(head.get("unpaidAmount")) == Decimal("80.00")
              and (detail.get("payments") or []) == [], head)
        st, r = payable_detail(orders["b2"]["receiptId"])
        detail_b2 = data_of((st, r)) or {}
        line_b2 = (detail_b2.get("lines") or [{}])[0]
        check("B2 详情：缺价行单价与行金额为空（不是 0.00）",
              line_b2.get("unitPrice") is None and line_b2.get("lineAmount") is None, line_b2)
        st, r = payable_detail(999999999)
        check("不存在的到货单报「到货单不存在或已删除」",
              code_of((st, r)) == 1000 and "到货单不存在或已删除" in msg_of((st, r)), f"{st} {r}")

        # ---------- 7. 汇总：KPI / 账龄 5 桶 / 供应商排行 / 窗口 ----------
        st, r = payable_summary(90, sup_a)
        sum_a = data_of((st, r)) or {}
        row_a = row_of(sum_a, sup_a) or {}
        check("甲 90 天汇总：应付 580 / 未付 580 / 逾期 80 / 2 张单（A3 在窗口外）",
              money((sum_a.get("totals") or {}).get("payableAmount")) == Decimal("580.00")
              and money((sum_a.get("totals") or {}).get("unpaidAmount")) == Decimal("580.00")
              and money((sum_a.get("totals") or {}).get("overdueAmount")) == Decimal("80.00")
              and ints_of(sum_a.get("totals"), TOTAL_INT_KEYS).get("receiptCount") == 2,
              sum_a.get("totals"))
        check("甲行：账龄 未到期 500 + 31-60 天 80，五桶合计 = 未付 580",
              aging_of(sum_a).get("notDue") == Decimal("500.00")
              and aging_of(sum_a).get("d31to60") == Decimal("80.00")
              and sum(aging_of(sum_a).values()) == Decimal("580.00"), aging_of(sum_a))
        check("甲行：逾期 1 张、最长逾期 45 天、供应商名带 TAG",
              ints_of(row_a, SUPPLIER_INT_KEYS).get("overdueCount") == 1
              and row_a.get("maxOverdueDays") == 45 and row_a.get("name") == names[sup_a], row_a)
        st, r = payable_summary(180, sup_a)
        sum_a180 = data_of((st, r)) or {}
        check("甲 180 天汇总：3 张单、应付 600、逾期 100（A3 进窗口）",
              ints_of(sum_a180.get("totals"), TOTAL_INT_KEYS).get("receiptCount") == 3
              and money((sum_a180.get("totals") or {}).get("payableAmount")) == Decimal("600.00")
              and money((sum_a180.get("totals") or {}).get("overdueAmount")) == Decimal("100.00"),
              sum_a180.get("totals"))
        check("甲 180 天账龄：未到期 500 + 31-60 天 80 + 90 天以上 20",
              aging_of(sum_a180).get("notDue") == Decimal("500.00")
              and aging_of(sum_a180).get("d31to60") == Decimal("80.00")
              and aging_of(sum_a180).get("d90plus") == Decimal("20.00")
              and sum(aging_of(sum_a180).values()) == Decimal("600.00"), aging_of(sum_a180))
        st, r = payable_summary(90, sup_b)
        sum_b = data_of((st, r)) or {}
        row_b = row_of(sum_b, sup_b) or {}
        check("乙 90 天汇总：应付 100（缺价单不进金额）、待补 1 张、逾期 0",
              money((sum_b.get("totals") or {}).get("payableAmount")) == Decimal("100.00")
              and money((sum_b.get("totals") or {}).get("overdueAmount")) == Decimal("0.00")
              and ints_of(sum_b.get("totals"), TOTAL_INT_KEYS).get("pendingCostCount") == 1
              and ints_of(row_b, SUPPLIER_INT_KEYS).get("receiptCount") == 2, sum_b.get("totals"))
        win_from = str(today - datetime.timedelta(days=89))
        st, r = reconcile_summary(sup_a, win_from, str(today))
        rec_a = (data_of((st, r)) or {}).get("totals") or {}
        check("与 M60 对账同窗口入库金额相等（甲 580.00，金额双源同口径）",
              money(rec_a.get("receivedAmount")) == Decimal("580.00")
              and money(rec_a.get("receivedAmount"))
              == money((sum_a.get("totals") or {}).get("payableAmount")),
              (rec_a.get("receivedAmount"), (sum_a.get("totals") or {}).get("payableAmount")))
        st, r = reconcile_summary(sup_b, win_from, str(today))
        rec_b = (data_of((st, r)) or {}).get("totals") or {}
        check("与 M60 对账同窗口相等（乙 100.00，缺价单两边都不计金额）",
              money(rec_b.get("receivedAmount")) == Decimal("100.00")
              and money(rec_b.get("receivedAmount"))
              == money((sum_b.get("totals") or {}).get("payableAmount")),
              (rec_b.get("receivedAmount"), (sum_b.get("totals") or {}).get("payableAmount")))
        st, r = payable_summary(90)
        sum_all = data_of((st, r)) or {}
        rows = sum_all.get("suppliers") or []
        u_row = row_of(sum_all, None) or {}
        check("未指定供应商恒排最后（行在、且在末位）",
              bool(u_row) and rows[-1].get("supplierId") is None,
              [x.get("supplierId") for x in rows])
        check("未指定组与本套基线做差：单数 +1、组金额至少含本套 20.00"
              "（CI 新库里前面套件留下的缺价单会让整组金额为 null，故不做金额差）",
              ints_of(u_row, SUPPLIER_INT_KEYS).get("receiptCount")
              - ints_of(base_unspecified, SUPPLIER_INT_KEYS).get("receiptCount") == 1
              and (money(u_row.get("payableAmount")) or Decimal("0")) >= Decimal("20.00"),
              (u_row, base_unspecified))
        check("合计口径：五桶合计 = 未付合计、单数 ≥ 各供应商行之和",
              sum(aging_of(sum_all).values()) == money((sum_all.get("totals") or {}).get("unpaidAmount"))
              and ints_of(sum_all.get("totals"), TOTAL_INT_KEYS).get("receiptCount")
              >= sum(ints_of(x, SUPPLIER_INT_KEYS).get("receiptCount") for x in rows),
              (sum_all.get("totals"), aging_of(sum_all)))
        st, r = payable_summary(45)
        check("days=45 回落 90（label 同步）",
              (data_of((st, r)) or {}).get("days") == 90
              and (data_of((st, r)) or {}).get("label") == "近 90 天", data_of((st, r)).get("label"))
        st, r = call("GET", "/api/admin/payables/summary?days=abc", None, ADMIN)
        check("days=abc 回落 90 而不是 code 500 系统繁忙",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("days") == 90, f"{st} {r}")
        st, r = payable_summary(90, keyword=TAG)
        check("summary keyword 按供应商名命中且只留本套 2 家",
              len((data_of((st, r)) or {}).get("suppliers") or []) == 2, data_of((st, r)))

        # ---------- 8. 付款：负向校验 ----------
        a1_id = orders["a1"]["receiptId"]
        a2_id = orders["a2"]["receiptId"]
        b1_id = orders["b1"]["receiptId"]
        b2_id = orders["b2"]["receiptId"]
        u1_id = orders["u1"]["receiptId"]
        st, r = payment_create(sup_a, stamp(1), 1, [{"receiptId": a1_id, "amount": Decimal("500.01")}])
        check("超额登记被拒并给出本次最多可付金额",
              code_of((st, r)) == 1000 and "本次最多可付 500.00 元" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, stamp(1), 1, [{"receiptId": a1_id, "amount": Decimal("0")}])
        check("金额 0 被 DTO 拦住（本次付款金额必须大于 0）",
              code_of((st, r)) == 400 and "本次付款金额必须大于 0" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup_a, stamp(1), 1,
                               [{"receiptId": a1_id, "amount": Decimal("10.001")}])
        check("金额三位小数被拒（金额最多两位小数）",
              code_of((st, r)) == 400 and "金额最多两位小数" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup_a, stamp(1), 4, [{"receiptId": a1_id, "amount": 10}])
        check("付款方式 4 被拒（付款方式只能是 1 / 2 / 3）",
              code_of((st, r)) == 400 and "付款方式只能是 1 / 2 / 3" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup_a, stamp(1), 1, [])
        check("空明细被拒（请至少选择一张应付）",
              code_of((st, r)) == 400 and "请至少选择一张应付" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup_a, stamp(1), 1, [{"receiptId": a1_id, "amount": 10}],
                               remark="备" * 201)
        check("备注超过 200 字被拒",
              code_of((st, r)) == 400 and "备注最多 200 字" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup_a, stamp(1), 1,
                               [{"receiptId": a1_id, "amount": 10},
                                {"receiptId": a1_id, "amount": 10}])
        check("同一张到货单填两次被拒（不静默合并）",
              code_of((st, r)) == 1000 and "同一张到货单只能填一次" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, stamp(1), 1, [{"receiptId": b1_id, "amount": 10}])
        check("跨供应商冲销被拒（不属于供应商「甲」）",
              code_of((st, r)) == 1000 and "不属于供应商" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, stamp(1), 1, [{"receiptId": u1_id, "amount": 10}])
        check("未指定供应商的到货单不能付款",
              code_of((st, r)) == 1000 and "没指定供应商，无法登记付款" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_b, stamp(1), 1, [{"receiptId": b2_id, "amount": 10}])
        check("金额待补的到货单禁止付款并说明缺价行数",
              code_of((st, r)) == 1000 and "1 行缺成本价，金额待补" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, db_scalar(
            "select date_format(now() + interval 1 day, '%Y-%m-%dT%H:%i:%s');"), 1,
                               [{"receiptId": a1_id, "amount": 10}])
        check("付款时间晚于当前时间被拒",
              code_of((st, r)) == 1000 and "付款时间不能晚于当前时间" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_create(999999999, stamp(1), 1, [{"receiptId": a1_id, "amount": 10}])
        check("不存在的供应商被拒（供应商不存在，请刷新后重试）",
              code_of((st, r)) == 1000 and "供应商不存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, stamp(1), 1, [{"receiptId": 999999999, "amount": 10}])
        check("不存在的到货单被拒（到货单不存在或已删除）",
              code_of((st, r)) == 1000 and "到货单不存在或已删除" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("负向用例一条都没落库",
              db_scalar("select count(*) from pms_payment where supplier_id in ("
                        + ",".join(str(x) for x in supplier_ids) + ");") == "0")

        # ---------- 9. 付款：正向登记（甲两次、乙一次） ----------
        st, r = payment_create(sup_a, stamp(3), 1, [{"receiptId": a1_id, "amount": Decimal("300.00")}],
                               remark=f"首付 60% {TAG}")
        p1 = data_of((st, r)) or {}
        check("甲第一笔：冲 A1 300.00，单号 PM 开头、供应商名带 TAG",
              code_of((st, r)) == 0 and money(p1.get("amount")) == Decimal("300.00")
              and str(p1.get("paymentNo")).startswith("PM")
              and p1.get("supplierName") == names[sup_a] and p1.get("itemCount") == 1, p1)
        if p1.get("paymentId"):
            payments.append(p1["paymentId"])
        st, r = payment_create(sup_a, stamp(2), 2, [{"receiptId": a1_id, "amount": Decimal("200.00")}])
        p2 = data_of((st, r)) or {}
        check("甲第二笔：A1 补齐 200.00（方式 2 现金）",
              code_of((st, r)) == 0 and money(p2.get("amount")) == Decimal("200.00"), p2)
        if p2.get("paymentId"):
            payments.append(p2["paymentId"])
        st, r = payment_create(sup_b, stamp(1), 3, [{"receiptId": b1_id, "amount": Decimal("100.00")}])
        p3 = data_of((st, r)) or {}
        check("乙：现结单 B1 一次付清 100.00（方式 3 其它）",
              code_of((st, r)) == 0 and money(p3.get("amount")) == Decimal("100.00"), p3)
        if p3.get("paymentId"):
            payments.append(p3["paymentId"])
        st, r = payable_detail(a1_id)
        head_a1 = (data_of((st, r)) or {}).get("payable") or {}
        check("A1 付清后：已付 500 / 未付 0 / 状态 2 已付清",
              money(head_a1.get("paidAmount")) == Decimal("500.00")
              and money(head_a1.get("unpaidAmount")) == Decimal("0.00")
              and head_a1.get("status") == 2 and head_a1.get("statusLabel") == "已付清", head_a1)
        st, r = payable_list(status=2, supplier_id=sup_a, page_size=50)
        check("status=2 已付清：甲 1 条（A1）",
              (data_of((st, r)) or {}).get("total") == 1, data_of((st, r)))
        st, r = payable_summary(90, sup_a)
        sum_paid = data_of((st, r)) or {}
        check("付款后甲 90 天汇总：已付 500 / 未付 80 / 逾期 80（A2 仍逾期）",
              money((sum_paid.get("totals") or {}).get("paidAmount")) == Decimal("500.00")
              and money((sum_paid.get("totals") or {}).get("unpaidAmount")) == Decimal("80.00")
              and money((sum_paid.get("totals") or {}).get("overdueAmount")) == Decimal("80.00"),
              sum_paid.get("totals"))

        # ---------- 10. 付款记录：列表 / 明细 / 关键词 ----------
        st, r = payment_list(keyword=TAG, page_size=50)
        pay_page = data_of((st, r)) or {}
        pay_rows = pay_page.get("records") or []
        check("付款记录按关键词 TAG 命中本套 3 笔、按付款时间倒序",
              pay_page.get("total") == 3
              and [x.get("paymentNo") for x in pay_rows][0] == p3.get("paymentNo")
              and all(x.get("status") == 0 and x.get("statusLabel") == "有效" for x in pay_rows),
              [(x.get("paymentNo"), x.get("paidAt")) for x in pay_rows])
        row_p1 = next((x for x in pay_rows if x.get("id") == p1.get("paymentId")), {})
        check("P1 行：冲销明细 1 行、方法文案「银行转账」、登记人 admin",
              row_p1.get("itemCount") == 1 and row_p1.get("methodLabel") == "银行转账"
              and row_p1.get("createdBy") == ADMIN_USER
              and (row_p1.get("items") or [{}])[0].get("receiptId") == a1_id, row_p1)
        check("P1 明细金额 300.00、到货单号回显",
              money((row_p1.get("items") or [{}])[0].get("amount")) == Decimal("300.00")
              and (row_p1.get("items") or [{}])[0].get("receiptNo") == orders["a1"]["receiptNo"],
              row_p1.get("items"))
        st, r = payment_list(supplier_id=sup_a, page_size=50)
        check("按供应商过滤：甲 2 笔、乙 1 笔",
              (data_of((st, r)) or {}).get("total") == 2
              and (data_of(payment_list(supplier_id=sup_b, page_size=50)) or {}).get("total") == 1,
              data_of((st, r)).get("total"))

        # ---------- 11. 撤销：负向 + 正向 + 幂等 + 金额回落 ----------
        st, r = payment_void(p2.get("paymentId"), "  ")
        check("空撤销原因被拒（请填写撤销原因）",
              code_of((st, r)) in (400, 1000) and "请填写撤销原因" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_void(p2.get("paymentId"), "错" * 101)
        check("撤销原因超过 100 字被拒",
              code_of((st, r)) in (400, 1000) and "撤销原因最多 100 字" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_void(999999999, "不存在")
        check("不存在的付款单被拒（付款单不存在，请刷新后重试）",
              code_of((st, r)) == 1000 and "付款单不存在，请刷新后重试" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_void(p2.get("paymentId"), f"金额登记错 {TAG}")
        voided = data_of((st, r)) or {}
        check("撤销成功：状态 1 已撤销、撤销原因与时间留痕、明细不删",
              code_of((st, r)) == 0 and voided.get("status") == 1
              and voided.get("statusLabel") == "已撤销"
              and voided.get("voidReason") == f"金额登记错 {TAG}"
              and voided.get("voidedAt") and voided.get("itemCount") == 1, voided)
        st, r = payment_void(p2.get("paymentId"), f"重复撤销 {TAG}")
        again = data_of((st, r)) or {}
        check("重复撤销幂等：仍返回已撤销单、原因保持第一次的",
              code_of((st, r)) == 0 and again.get("status") == 1
              and again.get("voidReason") == f"金额登记错 {TAG}", again)
        st, r = payable_detail(a1_id)
        head_void = (data_of((st, r)) or {}).get("payable") or {}
        refs = (data_of((st, r)) or {}).get("payments") or []
        check("撤销后 A1 金额自动回落：已付 300 / 未付 200 / 状态 1 部分已付",
              money(head_void.get("paidAmount")) == Decimal("300.00")
              and money(head_void.get("unpaidAmount")) == Decimal("200.00")
              and head_void.get("status") == 1 and head_void.get("statusLabel") == "部分已付",
              head_void)
        check("A1 详情付款记录 2 条（1 有效 + 1 已撤销，都留痕）",
              len(refs) == 2
              and sorted(int(x.get("status") or 0) for x in refs) == [0, 1]
              and any(x.get("voidReason") == f"金额登记错 {TAG}" for x in refs), refs)
        st, r = payable_summary(90, sup_a)
        sum_void = data_of((st, r)) or {}
        check("撤销后甲汇总：已付回落到 300、未付回到 280（撤销可逆）",
              money((sum_void.get("totals") or {}).get("paidAmount")) == Decimal("300.00")
              and money((sum_void.get("totals") or {}).get("unpaidAmount")) == Decimal("280.00"),
              sum_void.get("totals"))
        st, r = payment_create(sup_a, stamp(0), 1, [{"receiptId": a1_id, "amount": Decimal("200.00")}])
        p4 = data_of((st, r)) or {}
        check("撤销后剩余额度可重新登记（A1 再付 200 通过）",
              code_of((st, r)) == 0 and money(p4.get("amount")) == Decimal("200.00"), p4)
        if p4.get("paymentId"):
            payments.append(p4["paymentId"])
        st, r = payment_void(p4.get("paymentId"), f"复原留痕 {TAG}")
        check("再把补偿登记撤销掉（A1 回到 300/200，与收口断言一致）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1, f"{st} {r}")

        # ---------- 12. 账期快照：改供应商账期不回刷历史单 ----------
        st, r = update_supplier(sup_a, names[sup_a], 0)
        check("把甲的账期改成 0", code_of((st, r)) == 0, f"{st} {r}")
        st, r = payable_detail(a1_id)
        head_days = (data_of((st, r)) or {}).get("payable") or {}
        check("历史单到期日不动：A1 仍回显 30 天账期、到期日不变",
              head_days.get("paymentDays") == 30
              and str(head_days.get("dueDate")) == str(today + datetime.timedelta(days=30)), head_days)
        st, r = update_supplier(sup_a, names[sup_a], 30)
        check("账期改回 30（供清场与后续断言）", code_of((st, r)) == 0, f"{st} {r}")

        # ---------- 13. 权限 ----------
        st, r = payable_summary(90, token="")
        check("匿名读汇总 401", st == 401, f"{st} {r}")
        st, r = payable_list(token="")
        check("匿名读台账 401", st == 401, f"{st} {r}")
        st, r = payable_detail(a1_id, token="")
        check("匿名读详情 401", st == 401, f"{st} {r}")
        member = new_member("权限")
        st, r = payable_list(token=member)
        check("会员读台账 403", st == 403, f"{st} {r}")
        st, r = payment_list(token=member)
        check("会员读付款记录 403", st == 403, f"{st} {r}")
        st, r = payment_create(sup_a, stamp(1), 1, [{"receiptId": a1_id, "amount": 10}], token=member)
        check("会员登记付款 403", st == 403, f"{st} {r}")
        st, r = payment_void(p1.get("paymentId"), "会员撤销", token=member)
        check("会员撤销付款 403", st == 403, f"{st} {r}")

        # ---------- 14. 只读与「付款不动库存」 ----------
        sku_ids = [x["id"] for x in skus] + [sku_u["id"]]
        stock_before = {sid: stock_of(sid) for sid in sku_ids}
        logs_before = stock_log_count()
        payable_summary(90)
        payable_list()
        payable_detail(a1_id)
        payment_list()
        check("应付三端点 + 付款记录都是纯读：库存不变",
              {sid: stock_of(sid) for sid in sku_ids} == stock_before, stock_before)
        check("应付三端点 + 付款记录都是纯读：库存流水条数不变",
              stock_log_count() == logs_before, (logs_before, stock_log_count()))
        stock_before_pay = {sid: stock_of(sid) for sid in sku_ids}
        st, r = payment_create(sup_a, stamp(0), 1, [{"receiptId": a2_id, "amount": Decimal("10.00")}],
                               remark=f"不动库存 {TAG}")
        extra = data_of((st, r)) or {}
        check("付款成功（A2 付 10.00，为验「付款是纯财务动作」）", code_of((st, r)) == 0, f"{st} {r}")
        if extra.get("paymentId"):
            payments.append(extra["paymentId"])
        check("付款不改库存、不写库存流水",
              {sid: stock_of(sid) for sid in sku_ids} == stock_before_pay
              and stock_log_count() == logs_before, (stock_before_pay, logs_before,
                                                    stock_log_count()))
        st, r = payable_detail(a2_id)
        head_paid = (data_of((st, r)) or {}).get("payable") or {}
        check("A2 付 10.00 后：未付 70 / 状态 1 部分已付",
              money(head_paid.get("paidAmount")) == Decimal("10.00")
              and money(head_paid.get("unpaidAmount")) == Decimal("70.00")
              and head_paid.get("status") == 1, head_paid)

    finally:
        # ---------- 15. 清场（只锁本套的单 / 到货 / 付款 / 规则 / 供应商） ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        pay_ids = ",".join(str(x) for x in payments if x) or "0"
        sup_ids = ",".join(str(x) for x in supplier_ids) or "0"
        # 按「本套供应商」删付款（负向用例若意外成功也不会留下孤儿付款单）
        sql_exec("delete from pms_payment_item where payment_id in "
                 f"(select id from pms_payment where supplier_id in ({sup_ids}));")
        sql_exec(f"delete from pms_payment where supplier_id in ({sup_ids});")
        sql_exec(f"delete from pms_payment_item where payment_id in ({pay_ids});")
        sql_exec(f"delete from pms_payment where id in ({pay_ids});")
        sql_exec("delete from pms_replenish_receipt_item where receipt_id in "
                 f"(select id from pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order where id in ({ids});")
        sql_exec(f"delete from pms_replenish_rule where remark='e2e-{TAG}';")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from pms_stock_log where change_type=8 and order_no in ({nos});")
        for sku in skus:
            sql_exec(f"update pms_sku set supplier_id={sku['old_supplier']} where id={sku['id']};")
            set_cost(sku["id"], None if sku["old_cost"] in (None, "", "NULL") else str(sku["old_cost"]))
            set_stock(sku["id"], sku["old_stock"])
        set_cost(sku_u["id"], None if sku_u["old_cost"] is None else str(sku_u["old_cost"]))
        set_stock(sku_u["id"], sku_u["old_stock"])
        if supplier_ids:
            sql_exec("delete from pms_supplier where id in ("
                     + ",".join(str(x) for x in supplier_ids) + ");")
            check("清场后自建供应商已删除",
                  db_scalar("select count(*) from pms_supplier where id in ("
                            + ",".join(str(x) for x in supplier_ids) + ");") == "0", supplier_ids)
        check("清场后 5 个 SKU 的供应商已还原",
              all(db_scalar(f"select supplier_id from pms_sku where id={sku['id']};")
                  == str(sku["old_supplier"]) for sku in skus), [sku["old_supplier"] for sku in skus])
        check("清场后本套补货单 / 到货 / 付款都没了",
              db_scalar(f"select count(*) from pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({ids});")
              == "0"
              and db_scalar(f"select count(*) from pms_payment where id in ({pay_ids});") == "0"
              and db_scalar(f"select count(*) from pms_payment_item where payment_id in ({pay_ids});")
              == "0", pay_ids)
        check("清场后 e2e 规则没留残余",
              db_scalar(f"select count(*) from pms_replenish_rule where remark='e2e-{TAG}';") == "0", TAG)
        st, r = payable_summary(90)
        restored = data_of((st, r)) or {}
        restored_unspecified = row_of(restored, None)
        check("清场后汇总与本套基线深度相等（清场干净且没误伤别的数据）",
              (restored_unspecified is None) == (base_unspecified is None)
              and ints_of(restored.get("totals"), TOTAL_INT_KEYS) == ints_of(base_total, TOTAL_INT_KEYS)
              and aging_of(restored) == base_aging
              and money((restored.get("totals") or {}).get("payableAmount"))
              == money(base_total.get("payableAmount"))
              and money((restored.get("totals") or {}).get("unpaidAmount"))
              == money(base_total.get("unpaidAmount"))
              and money((restored.get("totals") or {}).get("overdueAmount"))
              == money(base_total.get("overdueAmount"))
              and money((restored.get("totals") or {}).get("paidAmount"))
              == money(base_total.get("paidAmount")),
              (restored.get("totals"), base_total))
        check("清场后本套供应商行全部消失",
              all(row_of(restored, sid) is None for sid in supplier_ids), supplier_ids)

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M71 应付账期与付款计划全链路通过 ✅")


if __name__ == "__main__":
    main()
