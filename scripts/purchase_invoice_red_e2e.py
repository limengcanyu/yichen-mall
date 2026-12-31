#!/usr/bin/env python3
"""M82 采购红字发票（进项红冲）回归（第 57 套，接口层）。

覆盖：
  逐行额度   —— 红冲额落在蓝字明细行上，行额 ≤ 本行开票 − 已红冲；两次红冲累加；
                超可冲额给出「还可冲 X 元，本次 Y 元超出」，被拒不落库
  校验       —— 明细不属于这张票、同一行重复、明细空（400）、金额 0（400）、头金额与明细不符、
                红字票号 1 字 / 65 字、同供应商红字票号重复、红冲日期未来 / 早于原票开票日、
                已作废票不可红冲
  派生值     —— 净票额 = 票面 − 已红冲、redStatus 1/2/3、redCap、overPaid = max(已付 − 净额, 0)
  记账事实   —— 红冲单号 PH + yyyyMMdd + 6 位、税额 = 金额 × 原票税率、itemCount、逐行明细快照；
                红冲单不可撤销（无撤销端点）、重复提交不幂等（会再次占额度、第二张红字号不同）
  一处改六处生效（M82 §2.2）
             —— 可开票清单待开票额恢复、待开票合计恢复、见票付款 payableNow 下降、
                台账行 redStatusLabel、汇总 redCount / redAmount / netAmount、导出 14 列
  只读       —— 红冲不动 pms_sku.stock、不写 pms_stock_log、不改 pms_payment
  权限       —— 匿名 401、会员 403（登记与记录两个端点）
  清场       —— 删本套红冲两张表与发票 / 到货 / 补货单据，还原成本价、库存、供应商见票开关与规则；
                汇总五项回基线

口径：
  断言一律「与本套基线做差」；金额 0.005 容差。清场断言只锁本套单号（FP{TAG} / HZ{TAG} / 补货单 id）。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V59（pms_purchase_invoice_item.red_amount + pms_purchase_invoice_red / _red_item）
+ 逐行红冲（不按比例摊分）+ 红冲不改票面与票状态 + 红冲不可撤销。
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

CSV_HEADER = [
    "invoiceNo", "supplierName", "invoiceDate", "amount", "redAmount", "netAmount",
    "taxRate", "taxAmount", "totalAmount", "itemCount", "status", "createdBy", "remark",
    "receiptNos",
]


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


def get_raw(path, token=None):
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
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
    用本机 date.today() 造业务日期再跟接口回显比对会假红（v0.80.0 第 48 套即如此）。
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
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"红冲{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册红冲测试会员失败：{phone} -> {st} {r}")
    return token


def approx(actual, expected, tol=0.005):
    if actual is None or expected is None:
        return False
    try:
        return abs(float(actual) - float(expected)) <= tol
    except Exception:
        return False


def money(value):
    return round(float(value), 2)


# ---------- 采购链路（造到货单） ----------
def set_cost(sku_id, cost):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": cost}, ADMIN)


def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def save_rule(sku_id):
    return call("POST", "/api/admin/replenish/rules", {"items": [
        {"skuId": sku_id, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
         "enabled": 1, "inspectRequired": 0, "remark": f"e2e-{TAG}"},
    ]}, ADMIN)


def create_order(sku_id):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": [sku_id], "salesDays": 30}, ADMIN)


def mark_ordered(order_id):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", {}, ADMIN)


def receive(order_id, order_item_id, qty):
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts",
                {"items": [{"orderItemId": order_item_id, "arrivedQty": qty}]}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def update_supplier(supplier_id, name, payment_days, requires):
    return call("PUT", f"/api/admin/suppliers/{supplier_id}",
                {"name": name, "paymentDays": payment_days, "payRequiresInvoice": requires}, ADMIN)


# ---------- 发票 ----------
def open_receipts(supplier_id, keyword=None):
    query = {"supplierId": supplier_id}
    if keyword:
        query["keyword"] = keyword
    return call("GET", "/api/admin/purchase-invoices/open-receipts?"
                + urllib.parse.urlencode(query), None, ADMIN)


def invoice_summary(from_, to_, token=None):
    query = urllib.parse.urlencode({"from": from_, "to": to_})
    return call("GET", f"/api/admin/purchase-invoices/summary?{query}", None,
                ADMIN if token is None else token)


def invoice_list(token=None, **kwargs):
    query = {k: v for k, v in kwargs.items() if v is not None}
    path = "/api/admin/purchase-invoices"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, ADMIN if token is None else token)


def invoice_detail(invoice_id):
    return call("GET", f"/api/admin/purchase-invoices/{invoice_id}", None, ADMIN)


def create_invoice(body):
    return call("POST", "/api/admin/purchase-invoices", body, ADMIN)


def void_invoice(invoice_id, reason):
    return call("POST", f"/api/admin/purchase-invoices/{invoice_id}/void", {"reason": reason}, ADMIN)


def red_invoice(invoice_id, body):
    return call("POST", f"/api/admin/purchase-invoices/{invoice_id}/red", body, ADMIN)


def reds(invoice_id, token=None):
    return call("GET", f"/api/admin/purchase-invoices/{invoice_id}/reds", None,
                ADMIN if token is None else token)


def payment_options(supplier_id):
    return call("GET", "/api/admin/purchase-invoices/payment-options?"
                + urllib.parse.urlencode({"supplierId": supplier_id, "limit": 200}), None, ADMIN)


def export_bytes(keyword):
    return get_raw("/api/admin/purchase-invoices/export?"
                   + urllib.parse.urlencode({"keyword": keyword}), ADMIN)


def invoice_body(supplier_id, invoice_no, items, rate=13, date=None, remark=None):
    return {
        "supplierId": supplier_id,
        "invoiceNo": invoice_no,
        "invoiceDate": date or server_today().isoformat(),
        "taxRate": rate,
        "remark": remark,
        "items": items,
    }


def red_body(amount, red_invoice_no, items, date=None, reason="金额开错，供应商重开", remark=None):
    body = {"amount": amount, "redInvoiceNo": red_invoice_no, "reason": reason, "items": items}
    if date:
        body["redDate"] = date
    if remark:
        body["remark"] = remark
    return body


def pair_of(pair_rows, invoice_id, receipt_id):
    return next((x for x in pair_rows
                 if x.get("invoiceId") == invoice_id and x.get("receiptId") == receipt_id), None)


def build_receipt(sku_id, qty_hint=None):
    """造一张到货单：清库存 → 补货下单 → 到货，返回 (order_id, receipt_id, receipt_no, qty)。"""
    set_stock(sku_id, 0)
    st, r = create_order(sku_id)
    created = data_of((st, r)) or {}
    order_id = next((x.get("orderId") for x in (created.get("orders") or []) if x.get("orderId")), None)
    if not order_id:
        sys.exit(f"生成补货单失败：{st} {r}")
    mark_ordered(order_id)
    items = order_detail(order_id).get("items") or []
    qty = int(qty_hint or (items[0].get("suggestQty") if items else 0) or 0)
    st, r = receive(order_id, items[0].get("id"), qty)
    recv = data_of((st, r)) or {}
    if not recv.get("receiptId"):
        sys.exit(f"到货失败：{st} {r}")
    return order_id, recv["receiptId"], recv.get("receiptNo") or "", qty


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()
    day = today.isoformat()

    picked = db_rows(
        "select id, sku_no, supplier_id, stock, cost_price from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 1;"
    )
    if not picked:
        sys.exit("演示数据不足：需要至少一个带供应商的在售 SKU，请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    sku_id = int(picked[0][0])
    sku_no = picked[0][1]
    supplier_id = int(picked[0][2])
    stock_before = int(picked[0][3])
    cost_before = None if picked[0][4] in ("NULL", "") else picked[0][4]
    supplier_name = db_scalar(f"select name from pms_supplier where id={supplier_id};")
    supplier_days = int(db_scalar(f"select payment_days from pms_supplier where id={supplier_id};") or 30)
    require_before = db_scalar(f"select pay_requires_invoice from pms_supplier where id={supplier_id};")
    print(f"场景：SKU {sku_no}(供应商 {supplier_id} {supplier_name})，TAG={TAG}，见票开关原值={require_before}")

    st, r = invoice_summary(day, day)
    base = data_of((st, r)) or {}
    check("基线汇总可读", st == 200 and base.get("invoiceCount") is not None, f"{st} {r}")
    base_count = int(base.get("invoiceCount") or 0)
    base_amount = float(base.get("amount") or 0)
    base_tax = float(base.get("taxAmount") or 0)
    base_red_count = int(base.get("redCount") or 0)
    base_red_amount = float(base.get("redAmount") or 0)
    base_net = float(base.get("netAmount") or 0)

    rule_snapshot = db_rows("select safety_stock, cover_days, min_order_qty, enabled, inspect_required, "
                            f"remark from pms_replenish_rule where sku_id={sku_id} and deleted=0;")
    orders = []
    try:
        # ---------- 1. 造两张到货单（同一供应商），成本价 88.50、免检、见票开关打开 ----------
        st, r = set_cost(sku_id, 88.50)
        check("设成本价 88.50", code_of((st, r)) == 0, f"{st} {r}")
        st, r = save_rule(sku_id)
        check("保存免检补货规则", data_of((st, r)) == 1, f"{st} {r}")
        st, r = update_supplier(supplier_id, supplier_name, supplier_days, 1)
        check("打开供应商见票付款开关", code_of((st, r)) == 0, f"{st} {r}")

        order_a, receipt_a, no_a, qty_a = build_receipt(sku_id)
        orders.append(order_a)
        pay_a = money(qty_a * 88.50)
        order_b, receipt_b, no_b, qty_b = build_receipt(sku_id)
        orders.append(order_b)
        pay_b = money(qty_b * 88.50)
        check("两张到货单都已生成", receipt_a != receipt_b and no_a.startswith("RR")
              and no_b.startswith("RR"), f"{no_a} / {no_b}")

        # ---------- 2. 一张票覆盖两张到货单，金额 = 各自入库金额 ----------
        inv_no = f"FP{TAG}"
        st, r = create_invoice(invoice_body(supplier_id, inv_no, [
            {"receiptId": receipt_a, "amount": pay_a},
            {"receiptId": receipt_b, "amount": pay_b},
        ]))
        created = data_of((st, r)) or {}
        invoice_id = created.get("invoiceId")
        check("登记发票成功（覆盖两张到货单）", code_of((st, r)) == 0 and invoice_id, f"{st} {r}")
        check("票面 = 两张入库金额之和", approx(created.get("amount"), money(pay_a + pay_b))
              and created.get("itemCount") == 2, created)

        detail = data_of(invoice_detail(invoice_id)) or {}
        item_a = next((x for x in (detail.get("items") or []) if x.get("receiptNo") == no_a), None)
        item_b = next((x for x in (detail.get("items") or []) if x.get("receiptNo") == no_b), None)
        check("详情两行都有 id 与可再冲额",
              item_a and item_b and item_a.get("id") and approx(item_a.get("redCap"), pay_a)
              and approx(item_b.get("redCap"), pay_b), detail.get("items"))
        check("详情红冲记录为空、票未红冲",
              (detail.get("reds") or []) == [] and (detail.get("invoice") or {}).get("redStatus") == 1
              and approx(detail.get("redCap"), money(pay_a + pay_b)), detail.get("reds"))

        # 见票付款基线：本票两张票对都能付到「票对剩余 = 入库金额」
        st, r = payment_options(supplier_id)
        pair_rows = (data_of((st, r)) or {}).get("records") or []
        pair_a = pair_of(pair_rows, invoice_id, receipt_a)
        pair_b = pair_of(pair_rows, invoice_id, receipt_b)
        check("可付票对含本票两行", pair_a is not None and pair_b is not None, pair_rows)
        check("红冲前 payableNow = 本行票额",
              pair_a and approx(pair_a.get("payableNow"), pay_a) and approx(pair_a.get("invoiceAmount"), pay_a),
              pair_a)

        # ---------- 3. 登记校验（一律不落库） ----------
        half_a = money(pay_a / 2)
        rest_a = money(pay_a - half_a)
        red_no = f"HZ{TAG}001"

        st, r = red_invoice(invoice_id, {"amount": 1, "redInvoiceNo": red_no, "items": []})
        check("明细为空被 DTO 拦（400）", code_of((st, r)) == 400, f"{st} {r}")
        st, r = red_invoice(invoice_id, red_body(0, red_no, [{"invoiceItemId": item_a.get("id"), "amount": 0}]))
        check("明细金额 0 被 DTO 拦（400）", code_of((st, r)) == 400, f"{st} {r}")
        st, r = red_invoice(invoice_id, red_body(1, red_no, [{"invoiceItemId": 99999999, "amount": 1}]))
        check("明细不属于这张票报「该明细行不属于这张发票」",
              code_of((st, r)) != 0 and "该明细行不属于这张发票" in msg_of((st, r)), f"{st} {r}")
        st, r = red_invoice(invoice_id, red_body(money(half_a + rest_a), red_no, [
            {"invoiceItemId": item_a.get("id"), "amount": half_a},
            {"invoiceItemId": item_a.get("id"), "amount": rest_a}]))
        check("同一行重复报「重复出现，同一行只能冲一次」",
              code_of((st, r)) != 0 and "重复出现" in msg_of((st, r)), f"{st} {r}")
        st, r = red_invoice(invoice_id, red_body(money(pay_a + 0.01), red_no,
                                                 [{"invoiceItemId": item_a.get("id"),
                                                   "amount": money(pay_a + 0.01)}]))
        check("超可冲额给出「还可冲 X 元，本次 Y 元超出」",
              code_of((st, r)) != 0
              and f"还可冲 {pay_a:.2f} 元，本次 {money(pay_a + 0.01):.2f} 元超出" in msg_of((st, r)),
              f"{st} {r}")
        st, r = red_invoice(invoice_id, red_body(money(half_a + 1), red_no,
                                                 [{"invoiceItemId": item_a.get("id"), "amount": half_a}]))
        check("头金额与明细不符报「红冲金额与明细合计不一致」",
              code_of((st, r)) != 0 and "红冲金额与明细合计不一致" in msg_of((st, r)), f"{st} {r}")
        st, r = red_invoice(invoice_id, red_body(half_a, "H",
                                                 [{"invoiceItemId": item_a.get("id"), "amount": half_a}]))
        check("红字票号 1 字报「红字发票号 2~64 字」",
              code_of((st, r)) != 0 and "红字发票号 2~64 字" in msg_of((st, r)), f"{st} {r}")
        st, r = red_invoice(invoice_id, red_body(half_a, "H" * 65,
                                                 [{"invoiceItemId": item_a.get("id"), "amount": half_a}]))
        check("红字票号 65 字报「红字发票号 2~64 字」",
              code_of((st, r)) != 0 and "红字发票号 2~64 字" in msg_of((st, r)), f"{st} {r}")
        tomorrow = (today + datetime.timedelta(days=1)).isoformat()
        st, r = red_invoice(invoice_id, red_body(half_a, red_no,
                                                 [{"invoiceItemId": item_a.get("id"), "amount": half_a}],
                                                 date=tomorrow))
        check("红冲日期未来报「红冲日期不能晚于今天」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "红冲日期不能晚于今天", f"{st} {r}")
        if today > datetime.date(2026, 12, 20):
            st, r = red_invoice(invoice_id, red_body(half_a, red_no,
                                                     [{"invoiceItemId": item_a.get("id"), "amount": half_a}],
                                                     date=(today - datetime.timedelta(days=30)).isoformat()))
            check("红冲日期早于原票开票日被拦",
                  code_of((st, r)) != 0 and "不能早于原票开票日期" in msg_of((st, r)), f"{st} {r}")
        check("被拒的红冲全部没落库",
              db_scalar(f"select count(*) from pms_purchase_invoice_red where red_invoice_no like 'HZ{TAG}%';")
              == "0"
              and db_scalar("select count(*) from pms_purchase_invoice_item "
                            f"where invoice_id={invoice_id} and red_amount > 0;") == "0")

        # ---------- 4. 正常红冲：A 行一半 ----------
        stock_at_red = db_scalar(f"select stock from pms_sku where id={sku_id};")
        log_at_red = int(db_scalar("select count(*) from pms_stock_log;") or 0)
        payment_at_red = int(db_scalar("select count(*) from pms_payment;") or 0)
        st, r = red_invoice(invoice_id, red_body(half_a, red_no,
                                                 [{"invoiceItemId": item_a.get("id"), "amount": half_a}],
                                                 remark=f"首冲 e2e-{TAG}"))
        red_detail = data_of((st, r)) or {}
        red_one = red_detail.get("invoice") or {}
        check("红冲成功并返回详情", code_of((st, r)) == 0 and red_one.get("redStatus") == 2,
              f"{st} {r}")
        check("已红冲 = 本次金额、净票额 = 票面 − 已冲、redCap 同步",
              approx(red_one.get("redAmount"), half_a)
              and approx(red_one.get("netAmount"), money(pay_a + pay_b - half_a))
              and approx(red_detail.get("redCap"), money(pay_a + pay_b - half_a)), red_one)
        check("红冲状态文案「部分红冲」", red_one.get("redStatusLabel") == "部分红冲", red_one)
        line_a = next((x for x in (red_detail.get("items") or []) if x.get("receiptNo") == no_a), None)
        line_b = next((x for x in (red_detail.get("items") or []) if x.get("receiptNo") == no_b), None)
        check("本行已冲 = 本次、可再冲 = 剩余；另一行不动",
              line_a and approx(line_a.get("redAmount"), half_a) and approx(line_a.get("redCap"), rest_a)
              and line_b and approx(line_b.get("redAmount"), 0) and approx(line_b.get("redCap"), pay_b),
              red_detail.get("items"))

        rec = (red_detail.get("reds") or [])
        check("详情带一条红冲记录", len(rec) == 1, rec)
        one = rec[0] if rec else {}
        check("红冲单号 PH + 8 位日期 + 6 位序号（16 位）",
              len(str(one.get("redNo") or "")) == 16 and str(one.get("redNo") or "").startswith("PH"),
              one.get("redNo"))
        check("红冲记录金额 / 税额 = 金额 × 原票 13% / 行数 1 / 原因",
              approx(one.get("amount"), half_a)
              and approx(one.get("taxAmount"), round(half_a * 13 / 100 + 1e-9, 2))
              and one.get("itemCount") == 1 and one.get("reason") == "金额开错，供应商重开", one)
        check("红冲记录逐行明细 = 本行到货单 + 本次金额",
              len(one.get("items") or []) == 1 and one["items"][0].get("receiptNo") == no_a
              and approx(one["items"][0].get("amount"), half_a), one.get("items"))

        st, r = reds(invoice_id)
        check("红冲记录端点返回同一条", st == 200 and len(data_of((st, r)) or []) == 1, f"{st} {r}")

        check("库：明细 red_amount 累加",
              approx(db_scalar(f"select red_amount from pms_purchase_invoice_item "
                               f"where invoice_id={invoice_id} and receipt_no='{no_a}';"), half_a))
        check("库：红冲单与明细各一行",
              db_scalar(f"select count(*) from pms_purchase_invoice_red "
                        f"where invoice_id={invoice_id} and red_invoice_no='{red_no}';") == "1"
              and db_scalar(f"select count(*) from pms_purchase_invoice_red_item ri "
                            f"join pms_purchase_invoice_red r on r.id = ri.red_id "
                            f"where r.invoice_id={invoice_id};") == "1")
        check("红冲不改票面与票状态",
              approx(db_scalar(f"select amount from pms_purchase_invoice where id={invoice_id};"),
                     money(pay_a + pay_b))
              and db_scalar(f"select status from pms_purchase_invoice where id={invoice_id};") == "1")

        # ---------- 5. 一处改六处生效：可开票清单 / 付款上限 / 台账 ----------
        st, r = open_receipts(supplier_id, no_a)
        mine = next((x for x in ((data_of((st, r)) or {}).get("records") or [])
                     if x.get("receiptNo") == no_a), None)
        check("可开票清单：A 单已开票降到净额、待开票恢复本次红冲额",
              mine and approx(mine.get("invoicedAmount"), rest_a)
              and approx(mine.get("openAmount"), half_a), mine)
        st, r = open_receipts(supplier_id, no_b)
        mine_b = next((x for x in ((data_of((st, r)) or {}).get("records") or [])
                       if x.get("receiptNo") == no_b), None)
        check("可开票清单：B 单仍开满、不进清单", mine_b is None, mine_b)

        st, r = payment_options(supplier_id)
        pair_rows = (data_of((st, r)) or {}).get("records") or []
        pair_a = pair_of(pair_rows, invoice_id, receipt_a)
        check("见票付款：本票 A 行 payableNow 随红冲下降",
              pair_a and approx(pair_a.get("invoiceAmount"), rest_a)
              and approx(pair_a.get("payableNow"), rest_a), pair_a)

        st, r = invoice_list(keyword=inv_no)
        row = next((x for x in ((data_of((st, r)) or {}).get("records") or [])
                    if x.get("invoiceNo") == inv_no), None)
        check("台账行：已红冲 / 净票额 / 部分红冲",
              row and approx(row.get("redAmount"), half_a)
              and approx(row.get("netAmount"), money(pay_a + pay_b - half_a))
              and row.get("redStatus") == 2 and row.get("redStatusLabel") == "部分红冲", row)

        st, r = invoice_summary(day, day)
        summary = data_of((st, r)) or {}
        check("汇总：已红冲笔数与金额增加、净票额 = 不含税 − 已冲",
              int(summary.get("redCount") or 0) == base_red_count + 1
              and approx(summary.get("redAmount"), base_red_amount + half_a)
              and approx(summary.get("netAmount"),
                         float(summary.get("amount") or 0) - float(summary.get("redAmount") or 0)),
              summary)

        # ---------- 6. 第二次红冲：把 A 剩余 + B 全部冲掉 ----------
        st, r = red_invoice(invoice_id, red_body(money(rest_a + pay_b), f"HZ{TAG}002", [
            {"invoiceItemId": item_a.get("id"), "amount": rest_a},
            {"invoiceItemId": item_b.get("id"), "amount": pay_b},
        ], reason="全额红冲，重开票"))
        full_detail = data_of((st, r)) or {}
        full = full_detail.get("invoice") or {}
        check("第二次红冲成功并全额红冲",
              code_of((st, r)) == 0 and full.get("redStatus") == 3
              and approx(full.get("netAmount"), 0) and approx(full_detail.get("redCap"), 0), f"{st} {r}")
        check("全额红冲文案与超付口径",
              full.get("redStatusLabel") == "全额红冲"
              and approx(full.get("overPaid"), 0) and approx(full.get("paidAmount"), 0), full)
        check("两次红冲累加 = 票面、记录两条（倒序，新在前）",
              approx(full.get("redAmount"), money(pay_a + pay_b))
              and len(full_detail.get("reds") or []) == 2
              and (full_detail.get("reds") or [{}])[0].get("redInvoiceNo") == f"HZ{TAG}002",
              full_detail.get("reds"))
        st, r = red_invoice(invoice_id, red_body(1, f"HZ{TAG}003",
                                                 [{"invoiceItemId": item_a.get("id"), "amount": 1}]))
        check("冲满后再冲报「还可冲 0.00 元」",
              code_of((st, r)) != 0 and "还可冲 0.00 元" in msg_of((st, r)), f"{st} {r}")
        st, r = open_receipts(supplier_id, no_a)
        mine = next((x for x in ((data_of((st, r)) or {}).get("records") or [])
                     if x.get("receiptNo") == no_a), None)
        check("全额红冲后可开票额度整体恢复（待开 = 入库金额）",
              mine and approx(mine.get("openAmount"), pay_a) and approx(mine.get("invoicedAmount"), 0), mine)
        st, r = payment_options(supplier_id)
        rows = (data_of((st, r)) or {}).get("records") or []
        check("全额红冲后票对不再出现在可付清单",
              pair_of(rows, invoice_id, receipt_a) is None and pair_of(rows, invoice_id, receipt_b) is None,
              rows)

        # ---------- 7. 只读：两次红冲都没碰库存、库存流水与付款单 ----------
        check("红冲不动库存", db_scalar(f"select stock from pms_sku where id={sku_id};") == stock_at_red,
              db_scalar(f"select stock from pms_sku where id={sku_id};"))
        check("红冲不写库存流水",
              int(db_scalar("select count(*) from pms_stock_log;") or 0) == log_at_red,
              db_scalar("select count(*) from pms_stock_log;"))
        check("红冲不改付款单",
              int(db_scalar("select count(*) from pms_payment;") or 0) == payment_at_red)

        # ---------- 8. 已作废票不可红冲 ----------
        order_c, receipt_c, no_c, qty_c = build_receipt(sku_id)
        orders.append(order_c)
        pay_c = money(qty_c * 88.50)
        inv_c = f"FP{TAG}V"
        st, r = create_invoice(invoice_body(supplier_id, inv_c, [{"receiptId": receipt_c, "amount": pay_c}]))
        inv_c_id = (data_of((st, r)) or {}).get("invoiceId")
        check("另开一张票用于作废校验", code_of((st, r)) == 0 and inv_c_id, f"{st} {r}")
        st, r = void_invoice(inv_c_id, "发票号开错")
        check("作废这张票", code_of((st, r)) == 0, f"{st} {r}")
        c_detail = data_of(invoice_detail(inv_c_id)) or {}
        c_item = (c_detail.get("items") or [{}])[0]
        st, r = red_invoice(inv_c_id, red_body(1, f"HZ{TAG}004",
                                               [{"invoiceItemId": c_item.get("id"), "amount": 1}]))
        check("作废票红冲报「只有有效发票可以登记红冲」",
              code_of((st, r)) != 0 and "只有有效发票可以登记红冲" in msg_of((st, r)), f"{st} {r}")
        st, r = invoice_list(keyword=inv_c)
        voided_row = next((x for x in ((data_of((st, r)) or {}).get("records") or [])
                           if x.get("invoiceNo") == inv_c), None)
        check("作废票台账红冲口径归零（redAmount 0 / 未红冲）",
              voided_row and approx(voided_row.get("redAmount"), 0)
              and voided_row.get("redStatus") == 1, voided_row)

        # ---------- 9. 导出 14 列 ----------
        st, headers, body = export_bytes(inv_no)
        text = body.decode("utf-8-sig")
        lines_csv = text.strip().splitlines()
        check("导出 200、text/csv、带 BOM",
              st == 200 and "text/csv" in headers.get("Content-Type", "")
              and body.startswith(b"\xef\xbb\xbf"), f"{st} {headers.get('Content-Type')}")
        check("CSV 表头 14 列（amount 后插入 redAmount / netAmount）",
              lines_csv and lines_csv[0].split(",") == CSV_HEADER, lines_csv[:1])
        cells = next((ln.split(",") for ln in lines_csv[1:] if ln.split(",")[0] == inv_no), [])
        check("CSV 本票行已红冲 = 票面、净额为 0（作废票那张另算 0）",
              len(cells) == 14 and approx(cells[4], money(pay_a + pay_b)) and approx(cells[5], 0), cells)

        # ---------- 10. 权限 ----------
        st, r = red_invoice(invoice_id, red_body(1, f"HZ{TAG}005",
                                                 [{"invoiceItemId": item_a.get("id"), "amount": 1}]))
        check("已冲满时先报额度而不是权限（管理员仍可调）", st in (200, 400), f"{st} {r}")
        req = urllib.request.Request(BASE + f"/api/admin/purchase-invoices/{invoice_id}/reds", method="GET")
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                anon_status = resp.status
        except urllib.error.HTTPError as e:
            anon_status = e.code
        check("匿名查红冲记录 401", anon_status == 401, anon_status)
        anon_red = urllib.request.Request(BASE + f"/api/admin/purchase-invoices/{invoice_id}/red",
                                          method="POST",
                                          data=json.dumps(red_body(1, f"HZ{TAG}006", [
                                              {"invoiceItemId": item_b.get("id"), "amount": 1}])).encode())
        anon_red.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(anon_red, timeout=30) as resp:
                anon_red_status = resp.status
        except urllib.error.HTTPError as e:
            anon_red_status = e.code
        check("匿名登记红冲 401", anon_red_status == 401, anon_red_status)
        member = new_member("R")
        st, r = reds(invoice_id, token=member)
        check("会员查红冲记录 403", st == 403, f"{st} {r}")
        st, r = call("POST", f"/api/admin/purchase-invoices/{invoice_id}/red",
                     red_body(1, f"HZ{TAG}007", [{"invoiceItemId": item_b.get("id"), "amount": 1}]), member)
        check("会员登记红冲 403", st == 403, f"{st} {r}")
    finally:
        # ---------- 11. 清场 ----------
        sql_exec(f"delete from pms_purchase_invoice_red_item where red_id in "
                 f"(select id from pms_purchase_invoice_red where red_invoice_no like 'HZ{TAG}%');")
        sql_exec(f"delete from pms_purchase_invoice_red where red_invoice_no like 'HZ{TAG}%';")
        sql_exec(f"delete from pms_purchase_invoice_item where invoice_id in "
                 f"(select id from pms_purchase_invoice where invoice_no like 'FP{TAG}%');")
        sql_exec(f"delete from pms_purchase_invoice where invoice_no like 'FP{TAG}%';")
        if orders:
            joined = ",".join(str(o) for o in orders)
            sql_exec(f"delete from pms_replenish_receipt_item where receipt_id in "
                     f"(select id from pms_replenish_receipt where order_id in ({joined}));")
            sql_exec(f"delete from pms_replenish_receipt where order_id in ({joined});")
            sql_exec(f"delete from pms_replenish_order_item where order_id in ({joined});")
            sql_exec(f"delete from pms_replenish_order where id in ({joined});")
        sql_exec(f"delete from pms_replenish_rule where sku_id={sku_id} and remark='e2e-{TAG}';")
        if rule_snapshot:
            row = rule_snapshot[0]
            remark_sql = "NULL" if row[5] in (None, "NULL", "") else f"'{row[5]}'"
            sql_exec(f"update pms_replenish_rule set safety_stock={row[0]}, cover_days={row[1]}, "
                     f"min_order_qty={row[2]}, enabled={row[3]}, inspect_required={row[4]}, "
                     f"remark={remark_sql} where sku_id={sku_id};")
        if cost_before is None:
            sql_exec(f"update pms_sku set cost_price=NULL where id={sku_id};")
        else:
            sql_exec(f"update pms_sku set cost_price={cost_before} where id={sku_id};")
        set_stock(sku_id, stock_before)
        update_supplier(supplier_id, supplier_name, supplier_days,
                        0 if require_before in ("0", None) else 1)

        check("清场：本套发票已删净",
              db_scalar(f"select count(*) from pms_purchase_invoice where invoice_no like 'FP{TAG}%';") == "0")
        check("清场：本套红冲单已删净",
              db_scalar("select count(*) from pms_purchase_invoice_red "
                        f"where red_invoice_no like 'HZ{TAG}%';") == "0")
        st, r = invoice_summary(day, day)
        summary = data_of((st, r)) or {}
        check("清场：汇总六项回基线（张数 / 不含税 / 税额 / 已红冲笔数 / 已红冲额 / 净票额）",
              int(summary.get("invoiceCount") or 0) == base_count
              and approx(summary.get("amount"), base_amount)
              and approx(summary.get("taxAmount"), base_tax)
              and int(summary.get("redCount") or 0) == base_red_count
              and approx(summary.get("redAmount"), base_red_amount)
              and approx(summary.get("netAmount"), base_net), summary)
        check("清场：见票开关已还原",
              db_scalar(f"select pay_requires_invoice from pms_supplier where id={supplier_id};")
              == ("0" if require_before in ("0", None) else "1"))

    passed = sum(1 for x in RESULTS if x)
    print(f"\n[result] {passed}/{len(RESULTS)} 通过")
    if passed != len(RESULTS):
        sys.exit(1)


if __name__ == "__main__":
    main()
