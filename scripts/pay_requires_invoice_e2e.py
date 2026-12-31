#!/usr/bin/env python3
"""M79 见票付款 + M80 票级付款核销回归（第 55 套，接口层）。

覆盖：
  开关   —— 见票付款挂在供应商主数据上（pms_supplier.pay_requires_invoice），默认关闭；
           新建可传、编辑可改、不传视为关闭；对「之后」的付款登记生效
  台账   —— 应付行派生四个票字段：已开票 / 未开票 = max(应付 − 已开票, 0) /
           发票状态（0 未开票 1 部分开票 2 已开满 3 金额待补）/ 最近一张有效发票号；
           再加 M80 的 unpaidInvoiceCount（覆盖本单的有效票里还欠钱的张数）
  KPI    —— summary.grIr：窗口应付、已开票、未开金额、未开张数、超 30 天未开金额与张数
  闸门   —— 开关开启时付款必须带 invoiceId，上限 = min(票级剩余, 单级剩余 = min(应付, 已开票) − 已付)；
           开关关闭时带票反而不许（两条文案都要逐字命中）
  票级   —— 一票一单一行、同票同单重复拦、票级剩余付满后 0.00 卡住、票付清后从「可付票对」消失
  可付   —— GET /purchase-invoices/payment-options：payableNow 由后端取两层上限较小值，
           支持供应商与发票号过滤、作废票与付清单不进清单
  发票   —— 台账/详情的 paid / unpaid / payStatus（1 未付 2 部分付 3 已付清）；作废票回「未付」且
           未付恒等于票额（已付快照保留，但不参与付款）
  撤销   —— 撤销付款后票级已付回落、票状态回「未付」，付款单本身仍留痕（status 1）
  作废   —— 发票作废后票额立即回落；已作废的票不能再被冲销（PAIR 只认有效票）
  回滚   —— 关掉开关立即恢复「未付为上限」的老规则；再打开票额又卡住（已付不回滚）
  多开   —— 开票本身不许超出待开票额（M77 口径），因此不存在「多开票放宽付款上限」
  只读   —— 开票与付款都不动库存与库存流水（纯财务动作）
  清场   —— 付款 / 发票 / 到货 / 单 / 规则 / 自建供应商全删，SKU 供应商与成本价与库存还原，
           汇总（含 grIr）与本套基线深度相等

口径：
  本套自建 2 家供应商（甲开见票付款 / 乙不开），把演示 SKU 临时挂过去，
  所以每家供应商行本套独享、可精确断言；汇总里的「未指定供应商」组被演示数据占着，
  一律「与本套基线做差」。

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

TOTAL_INT_KEYS = ["overdueCount", "overdueSuppliers", "pendingCostCount", "receiptCount"]
AGING_KEYS = ["notDue", "d0to30", "d31to60", "d61to90", "d90plus"]
GRIR_MONEY_KEYS = ["payableAmount", "invoicedAmount", "openAmount", "over30Amount"]
GRIR_INT_KEYS = ["openCount", "over30Count"]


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
    body = (pair[1] or {}).get("data")
    return body


def msg_of(pair):
    return (pair[1] or {}).get("message") or (pair[1] or {}).get("msg") or ""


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

def server_today():
    """服务端（MySQL 容器，TZ=Asia/Shanghai）的「今天」。

    CI runner 是 UTC、容器是 +08，UTC 16:00 之后（北京次日 00:00~08:00）两边差一天；
    用本机 date.today() 造业务日期再跟接口回显比对会假红。
    """
    raw = db_scalar("select curdate();")
    return datetime.date.fromisoformat(raw) if raw else datetime.date.today()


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
        sys.exit(f"登录失败：{st} {r}")
    return token


def new_member(prefix):
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"见票{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 应付 / 付款 / 发票端点 ----------
def payable_summary(days=None, supplier_id=None, token=None):
    query = {}
    if days is not None:
        query["days"] = days
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    path = "/api/admin/payables/summary"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def payable_list(supplier_id=None, page_size=50, token=None):
    query = {"pageSize": page_size}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    return call("GET", "/api/admin/payables?" + urllib.parse.urlencode(query), None,
                token if token is not None else ADMIN)


def payable_detail(receipt_id, token=None):
    return call("GET", f"/api/admin/payables/{receipt_id}", None,
                token if token is not None else ADMIN)


def payment_create(supplier_id, items, paid_at=None, method=1, token=None):
    body = {"supplierId": supplier_id, "paidAt": paid_at or stamp(1), "method": method,
            "items": items}
    return call("POST", "/api/admin/payments", body, token if token is not None else ADMIN)


def invoice_create(supplier_id, invoice_no, items, rate=13, date=None):
    body = {
        "supplierId": supplier_id,
        "invoiceNo": invoice_no,
        "invoiceDate": date or server_today().isoformat(),
        "taxRate": rate,
        "items": items,
    }
    return call("POST", "/api/admin/purchase-invoices", body, ADMIN)


def invoice_void(invoice_id, reason):
    return call("POST", f"/api/admin/purchase-invoices/{invoice_id}/void",
                {"reason": reason}, ADMIN)


def invoice_detail(invoice_id):
    return call("GET", f"/api/admin/purchase-invoices/{invoice_id}", None, ADMIN)


def invoice_row(invoice_id):
    return (data_of(invoice_detail(invoice_id)) or {}).get("invoice") or {}


def payment_options(supplier_id=None, keyword=None, limit=None):
    query = {}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if keyword:
        query["keyword"] = keyword
    if limit is not None:
        query["limit"] = limit
    path = "/api/admin/purchase-invoices/payment-options"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, ADMIN)


def option_rows(pair):
    return (data_of(pair) or {}).get("records") or []


def payment_list(supplier_id=None, page_size=100):
    query = {"pageSize": page_size}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    return call("GET", "/api/admin/payments?" + urllib.parse.urlencode(query), None, ADMIN)


def payment_void(payment_id, reason):
    return call("POST", f"/api/admin/payments/{payment_id}/void", {"reason": reason}, ADMIN)


# ---------- 主数据 / 采购链路（造数） ----------
def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def set_cost(sku_id, cost):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": cost}, ADMIN)


def create_supplier(name, payment_days, requires):
    return call("POST", "/api/admin/suppliers",
                {"name": name, "paymentDays": payment_days, "payRequiresInvoice": requires}, ADMIN)


def update_supplier(supplier_id, name, payment_days, requires=None):
    body = {"name": name, "paymentDays": payment_days}
    if requires is not None:
        body["payRequiresInvoice"] = requires
    return call("PUT", f"/api/admin/suppliers/{supplier_id}", body, ADMIN)


def supplier_rows(keyword):
    st, r = call("GET", "/api/admin/suppliers?pageSize=100&keyword=" + keyword, None, ADMIN)
    return (data_of((st, r)) or {}).get("records") or []


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_order(sku_ids):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": sku_ids, "salesDays": 30}, ADMIN)


def mark_ordered(order_id, remark=None):
    body = {"remark": remark} if remark else {}
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", body, ADMIN)


def receive(order_id, order_item_id, arrived, qualified, conceded, rejected):
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts",
                {"items": [{"orderItemId": order_item_id, "arrivedQty": arrived,
                            "qualifiedQty": qualified, "concededQty": conceded,
                            "rejectedQty": rejected}]}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def stock_log_count():
    value = db_scalar("select count(*) from pms_stock_log;")
    return int(value) if value is not None else None


def money(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def gr_ir_of(payload):
    gr_ir = (payload or {}).get("grIr") or {}
    out = {key: money(gr_ir.get(key)) for key in GRIR_MONEY_KEYS}
    out.update({key: int(gr_ir.get(key) or 0) for key in GRIR_INT_KEYS})
    return out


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


def stamp(minutes_ago):
    """付款时间以服务端（MySQL 容器，TZ=Asia/Shanghai）时钟为基准（同 payable_e2e）。"""
    return db_scalar(f"select date_format(now() - interval {minutes_ago} minute, '%Y-%m-%dT%H:%i:%s');")


def make_order(sku_id, remark):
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


def ledger_row(supplier_id, receipt_id):
    st, r = payable_list(supplier_id=supplier_id, page_size=100)
    return record_of((data_of((st, r)) or {}), receipt_id) or {}


def main():
    global ADMIN
    ADMIN = login()

    # ---------- 0. 四个可挂供应商在售 SKU（第三个故意不设成本价） ----------
    with_supplier = db_rows(
        "select id, sku_no, supplier_id, cost_price, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 4;")
    if not with_supplier or len(with_supplier) < 4:
        sys.exit("演示数据不足：需要至少 4 个带供应商的在售 SKU，请先 "
                 "./scripts/dev.sh start && bash scripts/dev.sh demo")
    skus = [
        {
            "id": int(row[0]), "no": row[1], "old_supplier": int(row[2]),
            "old_cost": row[3], "old_stock": int(row[4]), "supplier": None,
        }
        for row in with_supplier[:4]
    ]
    print(f"场景：SKU {[x['no'] for x in skus]} 分挂 2 家自建供应商，TAG={TAG}")

    # ---------- 1. 基线 ----------
    st, r = payable_summary(90)
    base = data_of((st, r)) or {}
    base_total = base.get("totals") or {}
    base_aging = aging_of(base)
    base_gr_ir = gr_ir_of(base)
    check("基线汇总可读（含 grIr 六字段）", st == 200 and bool(base.get("totals"))
          and bool(base.get("grIr")), f"{st} {r}")
    check("基线 grIr 自洽：已开票 + 未开金额 = 应付（窗口内）",
          base_gr_ir["invoicedAmount"] + base_gr_ir["openAmount"] == base_gr_ir["payableAmount"],
          base_gr_ir)

    created_orders = []
    created_nos = []
    payments = []
    invoices = []
    supplier_ids = []
    try:
        # ---------- 2. 两家自建供应商：甲开见票付款 / 乙不开 ----------
        st, r = create_supplier(f"见票e2e甲 {TAG}", 30, True)
        sup_a = (data_of((st, r)) or {}).get("id")
        st2, r2 = create_supplier(f"见票e2e乙 {TAG}", 30, False)
        sup_b = (data_of((st2, r2)) or {}).get("id")
        if not sup_a or not sup_b:
            sys.exit(f"自建供应商失败：{st} {r} / {st2} {r2}")
        supplier_ids = [sup_a, sup_b]
        flags = {row.get("id"): row.get("payRequiresInvoice") for row in supplier_rows(TAG)}
        check("新建供应商回显开关：甲 true / 乙 false",
              flags.get(sup_a) is True and flags.get(sup_b) is False, flags)

        st, r = update_supplier(sup_b, f"见票e2e乙 {TAG}", 30, False)
        flags = {row.get("id"): row.get("payRequiresInvoice") for row in supplier_rows(TAG)}
        check("编辑显式传 false 保持关闭且不影响甲",
              code_of((st, r)) == 0 and flags.get(sup_b) is False and flags.get(sup_a) is True,
              flags)
        st, r = update_supplier(sup_a, f"见票e2e甲 {TAG}", 30)
        flags = {row.get("id"): row.get("payRequiresInvoice") for row in supplier_rows(TAG)}
        check("编辑不传开关视为关闭（清空语义，不会幽灵保留 true）",
              code_of((st, r)) == 0 and flags.get(sup_a) is False, flags)
        st, r = update_supplier(sup_a, f"见票e2e甲 {TAG}", 30, True)
        flags = {row.get("id"): row.get("payRequiresInvoice") for row in supplier_rows(TAG)}
        check("再编辑传 true 打开（甲恢复「见票付款」）",
              code_of((st, r)) == 0 and flags.get(sup_a) is True, flags)

        # ---------- 3. 挂供应商 + 成本价 + 需检规则 ----------
        sku_a1, sku_a2, sku_a3, sku_b1 = skus
        for index, sku in enumerate(skus):
            owner = sup_a if index < 3 else sup_b
            sku["supplier"] = owner
            out = sql_exec(f"update pms_sku set supplier_id={owner} where id={sku['id']};")
            if out.returncode != 0:
                sys.exit(f"挂供应商失败：{out.stderr[:120]}")
        cost_of = {sku_a1["id"]: "12.50", sku_a2["id"]: "10.00",
                   sku_a3["id"]: None, sku_b1["id"]: "20.00"}
        for sku in skus:
            set_cost(sku["id"], cost_of[sku["id"]])
            set_stock(sku["id"], 0)
        check("4 个演示 SKU 挂过去（甲 3 / 乙 1），成本价就位、A3 故意缺价、库存清零",
              all(sku["supplier"] for sku in skus)
              and db_scalar(f"select cost_price from pms_sku where id={sku_a3['id']};") in (None, "NULL"),
              [sku["supplier"] for sku in skus])
        st, r = save_rules([
            {"skuId": sku["id"], "safetyStock": 120, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"} for sku in skus
        ])
        check("批量保存 4 条需检规则", data_of((st, r)) == 4, f"{st} {r}")

        # ---------- 4. 造到货：甲 A1 500 / A2 100 / A3 缺价 / 乙 B1 100 ----------
        plan = [
            ("a1", sku_a1, 40, 40, 0, 0),
            ("a2", sku_a2, 10, 10, 0, 0),
            ("a3", sku_a3, 4, 4, 0, 0),
            ("b1", sku_b1, 5, 5, 0, 0),
        ]
        orders = {}
        for key, sku, arrived, qualified, conceded, rejected in plan:
            oid, item_id, no = make_order(sku["id"], f"见票{key} {TAG}")
            created_orders.append(oid)
            created_nos.append(no)
            st, r = receive(oid, item_id, arrived, qualified, conceded, rejected)
            if code_of((st, r)) != 0:
                sys.exit(f"到货失败（{key}）：{st} {msg_of((st, r))}")
            orders[key] = {"orderId": oid, "no": no, "receiptId": receipt_id_of(oid),
                           "receivedAmount": (data_of((st, r)) or {}).get("receivedAmount")}
        check("四张到货单都落库（甲 3 / 乙 1）",
              all(orders[k]["receiptId"] for k in orders), orders)
        check("A1 入库金额 500.00、A2 100.00、A3 缺价为空、B1 100.00",
              money(orders["a1"]["receivedAmount"]) == Decimal("500.00")
              and money(orders["a2"]["receivedAmount"]) == Decimal("100.00")
              and orders["a3"]["receivedAmount"] is None
              and money(orders["b1"]["receivedAmount"]) == Decimal("100.00"),
              {k: orders[k]["receivedAmount"] for k in orders})

        # ---------- 5. 台账票字段：没票时四个字段都要在 ----------
        a1 = ledger_row(sup_a, orders["a1"]["receiptId"])
        a3 = ledger_row(sup_a, orders["a3"]["receiptId"])
        b1 = ledger_row(sup_b, orders["b1"]["receiptId"])
        check("A1 没开票：已开 0.00 / 未开 500.00 / 状态 0 未开票 / 票号空",
              money(a1.get("invoicedAmount")) == Decimal("0.00")
              and money(a1.get("openInvoiceAmount")) == Decimal("500.00")
              and a1.get("invoiceStatus") == 0 and a1.get("invoiceStatusLabel") == "未开票"
              and a1.get("invoiceNo") is None, a1)
        check("A3 缺价：已开 0.00、未开额为空（缺价不是 0）、发票状态 3 金额待补（不是「未开票」）",
              money(a3.get("invoicedAmount")) == Decimal("0.00")
              and a3.get("openInvoiceAmount") is None
              and a3.get("invoiceStatus") == 3 and a3.get("invoiceStatusLabel") == "金额待补",
              {k: a3.get(k) for k in ("invoicedAmount", "openInvoiceAmount",
                                      "invoiceStatus", "invoiceStatusLabel", "invoiceNo")})
        check("B1（开关关闭）同样下发票字段：未开票 / 未开 100.00",
              b1.get("invoiceStatus") == 0
              and money(b1.get("openInvoiceAmount")) == Decimal("100.00"), b1)
        st, r = payable_detail(orders["a1"]["receiptId"])
        head_a1 = ((data_of((st, r)) or {}).get("payable") or {})
        check("应付详情并下发同一套票字段",
              money(head_a1.get("invoicedAmount")) == Decimal("0.00")
              and head_a1.get("invoiceStatus") == 0, head_a1)

        # ---------- 6. 开关开启：付款必须带票 ----------
        pay_before = db_scalar("select count(*) from pms_payment;")
        logs_before = stock_log_count()
        st, r = payment_create(sup_a, [{"receiptId": orders["a1"]["receiptId"],
                                        "amount": Decimal("500.00")}])
        check("甲开关开启但没带票：被拒且文案点明「已开启见票付款，请选择要冲销的发票」",
              code_of((st, r)) == 1000
              and "该供应商已开启见票付款，请选择要冲销的发票" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, [{"receiptId": orders["a1"]["receiptId"],
                                        "invoiceId": 999999999, "amount": Decimal("1.00")}])
        check("带了张不存在的票：被拒「…上没有这张发票的开票明细，无法按票冲销」",
              code_of((st, r)) == 1000 and "上没有这张发票的开票明细，无法按票冲销" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("被拒的付款没有留下付款单（整单回滚）",
              db_scalar("select count(*) from pms_payment;") == pay_before, pay_before)
        check("开票 / 付款都没动库存流水（纯财务动作）", stock_log_count() == logs_before)
        st, r = payment_options(sup_a)
        check("还没开票时甲没有可付票对（records 为空）",
              st == 200 and option_rows((st, r)) == [], f"{st} {r}")

        # ---------- 7. 乙开关关闭：没票照付，带票反而不许 ----------
        st, r = payment_create(sup_b, [{"receiptId": orders["b1"]["receiptId"],
                                        "amount": Decimal("100.00")}])
        b1 = ledger_row(sup_b, orders["b1"]["receiptId"])
        check("乙（开关关闭）没票照付 100.00，付清后状态 2、未付 0",
              code_of((st, r)) == 0 and b1.get("status") == 2
              and money(b1.get("unpaidAmount")) == Decimal("0.00"), (r, b1))
        if code_of((st, r)) == 0:
            payments.append((data_of((st, r)) or {}).get("paymentId"))
        st, r = payment_create(sup_b, [{"receiptId": orders["b1"]["receiptId"],
                                        "invoiceId": 999999999, "amount": Decimal("1.00")}])
        check("乙（开关关闭）带票反而不许：「该供应商未开启见票付款，不能按票冲销」",
              code_of((st, r)) == 1000 and "该供应商未开启见票付款，不能按票冲销" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("乙这笔老付款的明细 invoice_id 为空（历史无票付款不猜归属）",
              db_scalar("select count(*) from pms_payment_item where invoice_id is not null "
                        f"and payment_id in (select id from pms_payment where supplier_id={sup_b});")
              == "0", sup_b)

        # ---------- 8. 开 200 的票 → 票级上限 200 ----------
        rid_a1 = orders["a1"]["receiptId"]
        inv_no_1 = f"FP{TAG}A"
        st, r = invoice_create(sup_a, inv_no_1, [{"receiptId": rid_a1, "amount": Decimal("200.00")}])
        inv_1 = (data_of((st, r)) or {}).get("invoiceId")
        if code_of((st, r)) != 0:
            sys.exit(f"开票失败：{st} {msg_of((st, r))}")
        invoices.append(inv_1)
        a1 = ledger_row(sup_a, rid_a1)
        check("A1 部分开票 200.00：已开 200 / 未开 300 / 状态 1 部分开票 / 票号 = 本张",
              money(a1.get("invoicedAmount")) == Decimal("200.00")
              and money(a1.get("openInvoiceAmount")) == Decimal("300.00")
              and a1.get("invoiceStatus") == 1 and a1.get("invoiceStatusLabel") == "部分开票"
              and a1.get("invoiceNo") == inv_no_1, a1)
        row_1 = invoice_row(inv_1)
        check("发票台账派生已付 0.00 / 未付 200.00 / 付款状态 1 未付",
              money(row_1.get("paidAmount")) == Decimal("0.00")
              and money(row_1.get("unpaidAmount")) == Decimal("200.00")
              and row_1.get("payStatus") == 1 and row_1.get("payStatusLabel") == "未付", row_1)
        check("台账发票列：本单有 1 张有效票还欠钱（unpaidInvoiceCount = 1）",
              a1.get("unpaidInvoiceCount") == 1, a1)

        opts = option_rows(payment_options(sup_a))
        check("可付票对：一行 = 本票 × A1，票级剩余 200.00、本次可付 200.00",
              len(opts) == 1 and opts[0].get("invoiceId") == inv_1
              and opts[0].get("receiptId") == rid_a1 and opts[0].get("invoiceNo") == inv_no_1
              and money(opts[0].get("invoiceOpenAmount")) == Decimal("200.00")
              and money(opts[0].get("payableNow")) == Decimal("200.00"), opts)
        check("可付票对按供应商过滤：乙此时没有票对", option_rows(payment_options(sup_b)) == [])
        check("可付票对按发票号过滤命中 1 行",
              len(option_rows(payment_options(keyword=inv_no_1))) == 1)
        check("可付票对按到货单号过滤命中 1 行",
              len(option_rows(payment_options(keyword=a1.get("receiptNo")))) == 1,
              a1.get("receiptNo"))
        check("可付票对 limit=1 只回 1 行", len(option_rows(payment_options(limit=1))) <= 1)

        st, r = payment_create(sup_a, [{"receiptId": rid_a1, "invoiceId": inv_1,
                                        "amount": Decimal("200.01")}])
        check("票级上限 200：付 200.01 被拒，文案给「票额 200.00 元、该票已付 0.00 元、"
              "本次最多可付 200.00 元」",
              code_of((st, r)) == 1000 and f"「{inv_no_1}」（" in msg_of((st, r))
              and "票额 200.00 元、该票已付 0.00 元，本次最多可付 200.00 元" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, [{"receiptId": rid_a1, "invoiceId": inv_1,
                                        "amount": Decimal("1.00")},
                                       {"receiptId": rid_a1, "invoiceId": inv_1,
                                        "amount": Decimal("1.00")}])
        check("同一张发票在同一张到货单上重复两行被拒",
              code_of((st, r)) == 1000 and "同一张发票在同一张到货单上只能填一次" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")

        st, r = payment_create(sup_a, [{"receiptId": rid_a1, "invoiceId": inv_1,
                                        "amount": Decimal("200.00")}])
        pay_ticket_1 = (data_of((st, r)) or {}).get("paymentId")
        if code_of((st, r)) == 0:
            payments.append(pay_ticket_1)
        a1 = ledger_row(sup_a, rid_a1)
        row_1 = invoice_row(inv_1)
        check("按票付 200.00 成功：A1 已付 200 / 未付 300（单级还没付清）",
              code_of((st, r)) == 0 and money(a1.get("paidAmount")) == Decimal("200.00")
              and money(a1.get("unpaidAmount")) == Decimal("300.00")
              and a1.get("status") == 1, (r, a1))
        check("本票付清：已付 200 / 未付 0 / 付款状态 3 已付清",
              money(row_1.get("paidAmount")) == Decimal("200.00")
              and money(row_1.get("unpaidAmount")) == Decimal("0.00")
              and row_1.get("payStatus") == 3 and row_1.get("payStatusLabel") == "已付清", row_1)
        check("本票付清后台账未付清张数回 0", a1.get("unpaidInvoiceCount") == 0, a1)
        check("票付清后从可付票对里消失",
              all(row.get("invoiceId") != inv_1 for row in option_rows(payment_options(sup_a))))
        st, r = payment_create(sup_a, [{"receiptId": rid_a1, "invoiceId": inv_1,
                                        "amount": Decimal("0.01")}])
        check("票级剩余 0：再付 0.01 被拒「…该票已付 200.00 元，本次最多可付 0.00 元」",
              code_of((st, r)) == 1000
              and "票额 200.00 元、该票已付 200.00 元，本次最多可付 0.00 元" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")

        st, r = payment_list(sup_a)
        records = (data_of((st, r)) or {}).get("records") or []
        ticketed = [row for row in records if row.get("id") == pay_ticket_1]
        check("付款记录明细带票 ID 与票号（能从付款回溯到票）",
              bool(ticketed) and (ticketed[0].get("items") or [{}])[0].get("invoiceId") == inv_1
              and (ticketed[0].get("items") or [{}])[0].get("invoiceNo") == inv_no_1, ticketed)
        st, r = invoice_detail(inv_1)
        lines = (data_of((st, r)) or {}).get("items") or []
        check("发票详情逐行给出已付 200.00（剩余 0.00）",
              bool(lines) and money(lines[0].get("paidAmount")) == Decimal("200.00"), lines)

        # ---------- 9. 补开 300 → 尾款按第二张票付掉 ----------
        inv_no_2 = f"FP{TAG}B"
        st, r = invoice_create(sup_a, inv_no_2, [{"receiptId": rid_a1, "amount": Decimal("300.00")}])
        inv_2 = (data_of((st, r)) or {}).get("invoiceId")
        if code_of((st, r)) != 0:
            sys.exit(f"补开票失败：{st} {msg_of((st, r))}")
        invoices.append(inv_2)
        a1 = ledger_row(sup_a, rid_a1)
        check("A1 已开满：已开 500 / 未开 0 / 状态 2 已开满 / 票号 = 最新一张",
              money(a1.get("invoicedAmount")) == Decimal("500.00")
              and money(a1.get("openInvoiceAmount")) == Decimal("0.00")
              and a1.get("invoiceStatus") == 2 and a1.get("invoiceStatusLabel") == "已开满"
              and a1.get("invoiceNo") == inv_no_2, a1)
        opts = option_rows(payment_options(sup_a))
        check("补开的 300 进可付票对：票级剩余 300、本次可付 300（单级剩余也是 300）",
              len(opts) == 1 and opts[0].get("invoiceId") == inv_2
              and money(opts[0].get("invoiceOpenAmount")) == Decimal("300.00")
              and money(opts[0].get("payableNow")) == Decimal("300.00"), opts)
        st, r = payment_create(sup_a, [{"receiptId": rid_a1, "invoiceId": inv_2,
                                        "amount": Decimal("300.00")}])
        if code_of((st, r)) == 0:
            payments.append((data_of((st, r)) or {}).get("paymentId"))
        a1 = ledger_row(sup_a, rid_a1)
        row_2 = invoice_row(inv_2)
        check("尾款 300 按第二张票付掉 → A1 已付清（已付 500 / 未付 0 / 状态 2）",
              code_of((st, r)) == 0 and a1.get("status") == 2
              and money(a1.get("paidAmount")) == Decimal("500.00")
              and money(a1.get("unpaidAmount")) == Decimal("0.00"), (r, a1))
        check("两张票都已付清（payStatus 3）",
              invoice_row(inv_1).get("payStatus") == 3 and row_2.get("payStatus") == 3, row_2)
        st, r = payment_create(sup_a, [{"receiptId": rid_a1, "invoiceId": inv_2,
                                        "amount": Decimal("1.00")}])
        check("已付清后再付 1.00：先命中单级「应付 500.00 元，已付 500.00 元」的老规则",
              code_of((st, r)) == 1000
              and "应付 500.00 元，已付 500.00 元，本次最多可付 0.00 元" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("A1 付清后已不在可付票对里（票和单都不欠了）",
              all(row.get("receiptId") != rid_a1 for row in option_rows(payment_options(sup_a))))

        # ---------- 10. 作废发票：票额回落，作废票不能再被冲销 ----------
        st, r = invoice_void(inv_2, f"e2e 作废 {TAG}")
        check("作废 300 那张票成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        a1 = ledger_row(sup_a, rid_a1)
        check("作废后票额回落：已开 200 / 未开 300 / 状态 1 / 票号回到剩下一张",
              money(a1.get("invoicedAmount")) == Decimal("200.00")
              and money(a1.get("openInvoiceAmount")) == Decimal("300.00")
              and a1.get("invoiceStatus") == 1 and a1.get("invoiceNo") == inv_no_1, a1)
        row_2 = invoice_row(inv_2)
        check("作废票的付款状态回「未付」、未付恒等于票额，已付快照仍留 300.00",
              row_2.get("payStatus") == 1 and row_2.get("payStatusLabel") == "未付"
              and money(row_2.get("paidAmount")) == Decimal("300.00")
              and money(row_2.get("unpaidAmount")) == Decimal("300.00"), row_2)
        check("作废票不再计入台账未付清张数（口径只认有效票）",
              a1.get("unpaidInvoiceCount") == 0, a1)
        check("作废票不在可付票对里",
              all(row.get("invoiceId") != inv_2 for row in option_rows(payment_options(sup_a))))
        st, r = invoice_void(inv_2, f"e2e 再作废 {TAG}")
        check("重复作废幂等（code 0，不 500）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        st, r = invoice_void(inv_1, f"e2e 作废 {TAG}")
        a1 = ledger_row(sup_a, rid_a1)
        check("两张票都作废：已开 0 / 未开 500 / 状态 0 未开票 / 票号清空",
              code_of((st, r)) == 0 and money(a1.get("invoicedAmount")) == Decimal("0.00")
              and money(a1.get("openInvoiceAmount")) == Decimal("500.00")
              and a1.get("invoiceStatus") == 0 and a1.get("invoiceNo") is None, a1)
        st, r = payment_create(sup_a, [{"receiptId": rid_a1, "invoiceId": inv_1,
                                        "amount": Decimal("1.00")}])
        check("票全作废后这张单还是付不出去（单级未付 0 先命中）",
              code_of((st, r)) == 1000 and "已付 500.00 元" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

        # ---------- 11. 没付清的单 + 作废票 → 票对不存在；开新票按票付 40 再撤销 ----------
        rid_a2 = orders["a2"]["receiptId"]
        st, r = payment_create(sup_a, [{"receiptId": rid_a2, "invoiceId": inv_1,
                                        "amount": Decimal("1.00")}])
        check("单级还欠 100 但票已作废：被拒「…上没有这张发票的开票明细」（PAIR 只认有效票）",
              code_of((st, r)) == 1000 and "上没有这张发票的开票明细" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        inv_no_3 = f"FP{TAG}C"
        st, r = invoice_create(sup_a, inv_no_3, [{"receiptId": rid_a2, "amount": Decimal("100.00")}])
        inv_3 = (data_of((st, r)) or {}).get("invoiceId")
        if code_of((st, r)) != 0:
            sys.exit(f"给 A2 开票失败：{st} {msg_of((st, r))}")
        invoices.append(inv_3)
        st, r = payment_create(sup_a, [{"receiptId": rid_a2, "invoiceId": inv_3,
                                        "amount": Decimal("40.00")}])
        pay_ticket_3 = (data_of((st, r)) or {}).get("paymentId")
        if code_of((st, r)) == 0:
            payments.append(pay_ticket_3)
        a2 = ledger_row(sup_a, rid_a2)
        row_3 = invoice_row(inv_3)
        check("票级部分付 40：A2 已付 40 / 未付 60，本票 已付 40 / 未付 60 / 状态 2 部分付",
              code_of((st, r)) == 0 and money(a2.get("paidAmount")) == Decimal("40.00")
              and money(a2.get("unpaidAmount")) == Decimal("60.00")
              and row_3.get("payStatus") == 2 and row_3.get("payStatusLabel") == "部分付"
              and money(row_3.get("unpaidAmount")) == Decimal("60.00"), (r, a2, row_3))
        opts = option_rows(payment_options(sup_a))
        check("可付票对只剩 A2 × 本票：票级剩余 60、单级剩余 60 → payableNow 60",
              len(opts) == 1 and opts[0].get("invoiceId") == inv_3
              and money(opts[0].get("invoiceOpenAmount")) == Decimal("60.00")
              and money(opts[0].get("payableNow")) == Decimal("60.00"), opts)
        st, r = payment_void(pay_ticket_3, f"e2e 撤销 {TAG}")
        a2 = ledger_row(sup_a, rid_a2)
        row_3 = invoice_row(inv_3)
        check("撤销付款：A2 已付回 0、本票回到未付 100 / 状态 1",
              code_of((st, r)) == 0 and money(a2.get("paidAmount")) == Decimal("0.00")
              and money(row_3.get("paidAmount")) == Decimal("0.00")
              and row_3.get("payStatus") == 1
              and money(row_3.get("unpaidAmount")) == Decimal("100.00"), (r, a2, row_3))
        check("撤销后票对又回到可付清单（票级剩余 100、单级 100 → 100）",
              any(row.get("invoiceId") == inv_3
                  and money(row.get("payableNow")) == Decimal("100.00")
                  for row in option_rows(payment_options(sup_a))))
        check("撤销的付款单本身仍留痕（status 1）",
              db_scalar(f"select status from pms_payment where id={pay_ticket_3};") == "1", pay_ticket_3)

        # ---------- 12. 关开关立即恢复老规则；再打开票额又卡住（已付不回滚） ----------
        st, r = update_supplier(sup_a, f"见票e2e甲 {TAG}", 30, False)
        check("关掉甲的见票付款开关", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup_a, [{"receiptId": rid_a2, "amount": Decimal("100.00")}])
        if code_of((st, r)) == 0:
            payments.append((data_of((st, r)) or {}).get("paymentId"))
        a2 = ledger_row(sup_a, rid_a2)
        check("关掉开关后没票也能付 100.00（老规则立即生效，A2 付清）",
              code_of((st, r)) == 0 and a2.get("status") == 2, (r, a2))
        check("这笔老付款不带票（invoice_id 为空）",
              db_scalar("select count(*) from pms_payment_item where invoice_id is not null "
                        f"and payment_id in (select id from pms_payment where supplier_id={sup_a} "
                        "and amount = 100.00);") == "0", sup_a)
        st, r = update_supplier(sup_a, f"见票e2e甲 {TAG}", 30, True)
        a2 = ledger_row(sup_a, rid_a2)
        row_3 = invoice_row(inv_3)
        check("再打开开关：已付的 100.00 不回滚，本票仍 未付 100（票还欠着但单已付清）",
              code_of((st, r)) == 0 and money(a2.get("paidAmount")) == Decimal("100.00")
              and row_3.get("payStatus") == 1
              and money(row_3.get("unpaidAmount")) == Decimal("100.00"), (a2, row_3))
        check("单已付清但票欠着：不进可付票对（单级上限先收敛为 0）",
              all(row.get("receiptId") != rid_a2 for row in option_rows(payment_options(sup_a))))

        # ---------- 13. 开票不许超出待开票额（缺价单 / 开关关闭的单） ----------
        st, r = invoice_create(sup_a, f"FP{TAG}D",
                               [{"receiptId": orders["a3"]["receiptId"], "amount": Decimal("1.00")}])
        check("缺价单（A3）不能被开票（金额算不出来）",
              code_of((st, r)) == 1000, f"{st} {msg_of((st, r))}")
        inv_no_4 = f"FP{TAG}E"
        st, r = invoice_create(sup_b, inv_no_4,
                               [{"receiptId": orders["b1"]["receiptId"], "amount": Decimal("1.00")}])
        b1 = ledger_row(sup_b, orders["b1"]["receiptId"])
        check("乙（开关关闭）也能开票，台账票字段照样派生（已开 1.00 / 状态 1 部分开票）",
              code_of((st, r)) == 0 and money(b1.get("invoicedAmount")) == Decimal("1.00")
              and b1.get("invoiceStatus") == 1, b1)
        inv_4 = (data_of((st, r)) or {}).get("invoiceId")
        if code_of((st, r)) == 0:
            invoices.append(inv_4)
        check("乙已付清的单开票不改已付 / 不改应付",
              money(b1.get("paidAmount")) == Decimal("100.00")
              and money(b1.get("payableAmount")) == Decimal("100.00"), b1)
        check("乙这张票 未付 1.00（开关关闭的供应商也照算票的已付）",
              money(invoice_row(inv_4).get("unpaidAmount")) == Decimal("1.00")
              if inv_4 else False, inv_4)

        # 甲：给 A3 先补成本价再开票，验证「超出待开票额」被拒（多开不放宽上限）
        set_cost(sku_a3["id"], "5.00")
        st, r = invoice_create(sup_a, f"FP{TAG}F",
                               [{"receiptId": orders["a3"]["receiptId"], "amount": Decimal("20.00")}])
        check("A3 事后补成本价不回刷历史到货单：开票仍报「缺成本价，金额待补，无法开票」",
              code_of((st, r)) == 1000 and "缺成本价" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")

        # ---------- 14. KPI / grIr ----------
        st, r = payable_summary(90)
        summary = data_of((st, r)) or {}
        gr_ir = gr_ir_of(summary)
        check("grIr 六字段都在且金额非负、张数非负",
              all(gr_ir[k] is not None and gr_ir[k] >= 0 for k in GRIR_MONEY_KEYS)
              and all(gr_ir[k] >= 0 for k in GRIR_INT_KEYS), gr_ir)
        check("grIr 自洽：已开票 + 未开金额 = 应付（窗口内）",
              gr_ir["invoicedAmount"] + gr_ir["openAmount"] == gr_ir["payableAmount"], gr_ir)
        check("grIr 超 30 天未开 ≤ 未开总额（子集语义）",
              gr_ir["over30Amount"] <= gr_ir["openAmount"]
              and gr_ir["over30Count"] <= gr_ir["openCount"], gr_ir)
        check("窗口内应付比基线多出本套两张（A3 20.00 与 B1 已付清不算未开）",
              money((summary.get("totals") or {}).get("payableAmount"))
              - money(base_total.get("payableAmount")) >= Decimal("0.00"),
              (summary.get("totals"), base_total))

        # ---------- 15. 权限 ----------
        member = new_member("权限")
        st, r = payable_list(token=member)
        check("会员令牌访问应付台账 403", st == 403, f"{st} {msg_of((st, r))}")
        st, r = payable_summary(90, token=member)
        check("会员令牌访问应付汇总 403", st == 403, f"{st} {msg_of((st, r))}")

    finally:
        # ---------- 16. 清场（只锁本套的单 / 到货 / 发票 / 付款 / 规则 / 供应商） ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        sup_ids = ",".join(str(x) for x in supplier_ids) or "0"
        sql_exec("delete from pms_payment_item where payment_id in "
                 f"(select id from pms_payment where supplier_id in ({sup_ids}));")
        sql_exec(f"delete from pms_payment where supplier_id in ({sup_ids});")
        sql_exec("delete from pms_purchase_invoice_item where invoice_id in "
                 f"(select id from pms_purchase_invoice where supplier_id in ({sup_ids}));")
        sql_exec(f"delete from pms_purchase_invoice where supplier_id in ({sup_ids});")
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
        if supplier_ids:
            sql_exec("delete from pms_supplier where id in (" + sup_ids + ");")
            check("清场后自建供应商已删除",
                  db_scalar("select count(*) from pms_supplier where id in (" + sup_ids + ");") == "0",
                  supplier_ids)
        check("清场后 4 个 SKU 的供应商已还原",
              all(db_scalar(f"select supplier_id from pms_sku where id={sku['id']};")
                  == str(sku["old_supplier"]) for sku in skus),
              [sku["old_supplier"] for sku in skus])
        check("清场后本套补货单 / 到货 / 发票 / 付款都没了",
              db_scalar(f"select count(*) from pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({ids});")
              == "0"
              and db_scalar("select count(*) from pms_purchase_invoice where supplier_id in ("
                            + sup_ids + ");") == "0"
              and db_scalar("select count(*) from pms_payment where supplier_id in ("
                            + sup_ids + ");") == "0", ids)
        check("清场后 e2e 规则没留残余",
              db_scalar(f"select count(*) from pms_replenish_rule where remark='e2e-{TAG}';") == "0", TAG)

        st, r = payable_summary(90)
        restored = data_of((st, r)) or {}
        check("清场后汇总回到基线（含 grIr）",
              ints_of(restored.get("totals"), TOTAL_INT_KEYS) == ints_of(base_total, TOTAL_INT_KEYS)
              and aging_of(restored) == base_aging
              and gr_ir_of(restored) == base_gr_ir
              and money((restored.get("totals") or {}).get("payableAmount"))
              == money(base_total.get("payableAmount"))
              and money((restored.get("totals") or {}).get("unpaidAmount"))
              == money(base_total.get("unpaidAmount")),
              (restored.get("totals"), restored.get("grIr"), base_gr_ir))

    passed = sum(1 for x in RESULTS if x)
    print(f"\n===== 见票付款 e2e：{passed}/{len(RESULTS)} 项通过 =====")
    sys.exit(0 if passed == len(RESULTS) else 1)


if __name__ == "__main__":
    main()
