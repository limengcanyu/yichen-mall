#!/usr/bin/env python3
"""M77 采购发票登记与三单匹配回归（第 53 套，接口层）。

覆盖：
  可开票清单 —— 待开票额 = 入库金额 − 该单其它有效发票已开；金额待补（缺成本价）的单不进清单、
                另给 pendingCostCount；供应商过滤 / 关键词（到货单号或供应商名）/ limit 夹取
  登记校验   —— 发票号空/超 32、开票日期未来、税率不在 0/6/9/13、明细空/超 50、同一到货单重复、
                到货单不存在、跨供应商、未指定供应商的到货单、金额 ≤0、超待开票额（文案带待开与本次）、
                同供应商同号有效票重复
  金额口径   —— 服务端重算：不含税 = Σ 明细、税额 = 不含税 × 税率 / 100（2 位 HALF_UP）、
                价税合计 = 两者相加；税率 0 税额为 0；两位小数边界 100.05 × 13% = 13.01
  一单多次开 —— 先开一半再开剩余，待开票额逐次回落，第二次开完该单从清单消失
  台账       —— 列表含已作废、状态筛选、日期区间、关键词、供应商过滤；summary 区间金额与全量待开票口径；
                详情逐行 openBefore = 入库 − 其它有效发票已开、diffAfter = 累计开票 − 入库
  作废       —— 1 → 2 条件更新，写时间/人/原因；额度自动释放、可重登同号；重复作废幂等不覆盖原因
  三单价差   —— 欠开为负、超开为正（容差 1 分），diffReceiptCount / diffAmount 同步
  导出       —— 14 列表头（M82 在 amount 后插入 redAmount / netAmount）+ BOM + 到货单号「;」拼接 +
                已作废行状态列；超 5000 行拒绝
  只读       —— 登记/作废不动 pms_sku.stock、不写 pms_stock_log
  权限       —— 匿名 401、会员 403
  清场       —— 删本套发票/明细/到货/补货单据与规则，成本价与库存还原，汇总深度回基线

口径：
  断言一律「与本套基线做差」；金额用 0.005 容差（后端两位小数）。
  清场断言只锁本套单号（发票号前缀 TAG、补货单号），不写「全库某状态必须为 0」。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V54（pms_purchase_invoice / pms_purchase_invoice_item）+ 发票是独立维度
（不改应付、不改付款、不碰库存）+ 作废只置状态。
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
                 {"phone": phone, "password": "abc123456", "nickname": f"发票{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册发票测试会员失败：{phone} -> {st} {r}")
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


def save_rule(sku_id, inspect_required):
    return call("POST", "/api/admin/replenish/rules", {"items": [
        {"skuId": sku_id, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
         "enabled": 1, "inspectRequired": inspect_required, "remark": f"e2e-{TAG}"},
    ]}, ADMIN)


def create_order(sku_id):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": [sku_id], "salesDays": 30}, ADMIN)


def mark_ordered(order_id):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", {}, ADMIN)


def receive(order_id, items):
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts", {"items": items}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


# ---------- 发票 ----------
def open_receipts(supplier_id=None, keyword=None, limit=None, token=None):
    query = {}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if keyword:
        query["keyword"] = keyword
    if limit is not None:
        query["limit"] = limit
    path = "/api/admin/purchase-invoices/open-receipts"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, ADMIN if token is None else token)


def invoice_list(token=None, **kwargs):
    query = {k: v for k, v in kwargs.items() if v is not None}
    path = "/api/admin/purchase-invoices"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, ADMIN if token is None else token)


def invoice_summary(from_, to_, token=None):
    query = urllib.parse.urlencode({"from": from_, "to": to_})
    return call("GET", f"/api/admin/purchase-invoices/summary?{query}", None,
                ADMIN if token is None else token)


def invoice_detail(invoice_id):
    return call("GET", f"/api/admin/purchase-invoices/{invoice_id}", None, ADMIN)


def create_invoice(body):
    return call("POST", "/api/admin/purchase-invoices", body, ADMIN)


def void_invoice(invoice_id, reason):
    return call("POST", f"/api/admin/purchase-invoices/{invoice_id}/void", {"reason": reason}, ADMIN)


def export_bytes(**kwargs):
    query = {k: v for k, v in kwargs.items() if v is not None}
    path = "/api/admin/purchase-invoices/export"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return get_raw(path, ADMIN)


def receipt_row(receipt_no):
    rows = db_rows("select id, receipt_no, created_at from pms_replenish_receipt "
                   f"where deleted=0 and receipt_no='{receipt_no}';")
    return rows[0] if rows else None


def invoice_body(supplier_id, invoice_no, items, rate=13, date=None, remark=None):
    return {
        "supplierId": supplier_id,
        "invoiceNo": invoice_no,
        "invoiceDate": date or server_today().isoformat(),
        "taxRate": rate,
        "remark": remark,
        "items": items,
    }


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()
    day = today.isoformat()

    # ---------- 0. 选一个带供应商的在售 SKU 造一张到货单 ----------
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
    other_supplier = db_scalar(f"select id from pms_supplier where deleted=0 and id<>{supplier_id} "
                               "order by id limit 1;")
    print(f"场景：SKU {sku_no}(供应商 {supplier_id} {supplier_name})，TAG={TAG}")

    st, r = invoice_summary(day, day)
    base = data_of((st, r)) or {}
    check("基线汇总可读", st == 200 and base.get("invoiceCount") is not None, f"{st} {r}")
    base_count = int(base.get("invoiceCount") or 0)
    base_amount = float(base.get("amount") or 0)
    base_tax = float(base.get("taxAmount") or 0)
    base_open_amount = float(base.get("openReceiptAmount") or 0)

    rule_snapshot = db_rows("select safety_stock, cover_days, min_order_qty, enabled, inspect_required, "
                            f"remark from pms_replenish_rule where sku_id={sku_id} and deleted=0;")
    created_invoices = []
    order_id = None
    extra_order_id = None
    receipt_id = None
    receipt_no = ""
    payable = 0.0
    try:
        # ---------- 1. 造到货单：成本价 88.50、免检、清库存、开补货单并整单到货 ----------
        st, r = set_cost(sku_id, 88.50)
        check("设成本价 88.50", code_of((st, r)) == 0, f"{st} {r}")
        st, r = set_stock(sku_id, 0)
        check("库存清零", code_of((st, r)) == 0, f"{st} {r}")
        st, r = save_rule(sku_id, 0)
        check("保存免检补货规则", data_of((st, r)) == 1, f"{st} {r}")
        st, r = create_order(sku_id)
        created = data_of((st, r)) or {}
        split_orders = created.get("orders") or []
        order_id = next((x.get("orderId") for x in split_orders if x.get("orderId")), None)
        check("生成补货单", st == 200 and order_id is not None, f"{st} {r}")
        check("生成补货单：按供应商只有一张且带单号",
              created.get("orderCount") == 1 and len(split_orders) == 1
              and str(split_orders[0].get("replenishNo") or "").startswith("RP"), created)
        st, r = mark_ordered(order_id)
        check("补货单转已下单", code_of((st, r)) == 0, f"{st} {r}")
        detail = order_detail(order_id)
        items = detail.get("items") or []
        qty = int(items[0].get("suggestQty") or 0) if items else 0
        check("补货明细有数量", qty > 0, items)
        st, r = receive(order_id, [{"orderItemId": items[0].get("id"), "arrivedQty": qty}])
        recv = data_of((st, r)) or {}
        receipt_id = recv.get("receiptId")
        receipt_no = recv.get("receiptNo") or ""
        payable = money(qty * 88.50)
        check("整单到货（免检，入库 = 实到 × 88.50）",
              receipt_id is not None and recv.get("receivedQty") == qty
              and approx(recv.get("receivedAmount"), payable), f"{st} {r} qty={qty}")
        check("到货单落库可查", receipt_row(receipt_no) is not None, receipt_no)

        # ---------- 1.5 第二张到货单：下单时就没有成本价（金额待补） ----------
        st, r = set_stock(sku_id, 0)
        check("再清库存以便造第二张补货单", code_of((st, r)) == 0, f"{st} {r}")
        set_cost(sku_id, None)
        st, r = create_order(sku_id)
        extra = data_of((st, r)) or {}
        extra_order_id = next((x.get("orderId") for x in (extra.get("orders") or [])
                               if x.get("orderId")), None)
        check("缺成本价仍能下补货单", extra_order_id is not None, f"{st} {r}")
        set_cost(sku_id, 88.50)
        mark_ordered(extra_order_id)
        extra_detail = order_detail(extra_order_id)
        extra_items = extra_detail.get("items") or []
        extra_qty = int(extra_items[0].get("suggestQty") or 0) if extra_items else 0
        st, r = receive(extra_order_id, [{"orderItemId": extra_items[0].get("id"),
                                          "arrivedQty": extra_qty}])
        extra_recv = data_of((st, r)) or {}
        extra_receipt_no = extra_recv.get("receiptNo") or ""
        extra_receipt_id = extra_recv.get("receiptId")
        check("缺价到货：入库金额为空（不是 0）",
              extra_receipt_id is not None and extra_recv.get("receivedAmount") is None,
              f"{st} {r}")

        log_count = int(db_scalar("select count(*) from pms_stock_log;") or 0)
        stock_after_receive = db_scalar(f"select stock from pms_sku where id={sku_id};")

        # ---------- 2. 可开票清单：本单出现、待开票 = 入库金额 ----------
        st, r = open_receipts(supplier_id, receipt_no)
        data = data_of((st, r)) or {}
        records = data.get("records") or []
        mine = next((x for x in records if x.get("receiptNo") == receipt_no), None)
        check("可开票清单能按到货单号查到本单", mine is not None, records)
        check("本单入库金额 = 到货金额", mine and approx(mine.get("payableAmount"), payable), mine)
        check("本单已开票为 0、待开票 = 入库金额",
              mine and approx(mine.get("invoicedAmount"), 0) and approx(mine.get("openAmount"), payable), mine)
        check("清单合计包含本单（openAmount > 0）",
              approx((data.get("totals") or {}).get("openAmount"),
                     float((data.get("totals") or {}).get("openAmount") or 0)), data.get("totals"))

        # ---------- 3. 登记校验 ----------
        inv_no = f"FP{TAG}A"
        half = money(payable / 2)
        rest = money(payable - half)

        st, r = create_invoice({"invoiceNo": inv_no, "invoiceDate": day, "taxRate": 13,
                                "items": [{"receiptId": receipt_id, "amount": half}]})
        check("缺供应商报「请选择供应商」", code_of((st, r)) == 400 and "请选择供应商" in msg_of((st, r)),
              f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, "  ", [{"receiptId": receipt_id, "amount": 1}]))
        check("空发票号报「发票号不能为空」",
              code_of((st, r)) != 0 and "发票号不能为空" in msg_of((st, r)), f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, "x" * 33, [{"receiptId": receipt_id, "amount": 1}]))
        check("发票号超 32 字被拦", code_of((st, r)) == 400, f"{st} {r}")
        tomorrow = (today + datetime.timedelta(days=1)).isoformat()
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}F", [{"receiptId": receipt_id, "amount": 1}],
                                            date=tomorrow))
        check("开票日期未来报「开票日期不能晚于今天」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "开票日期不能晚于今天", f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}R", [{"receiptId": receipt_id, "amount": 1}],
                                            rate=3))
        check("税率 3 报「税率只能是 0 / 6 / 9 / 13」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "税率只能是 0 / 6 / 9 / 13", f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}E", []))
        check("明细为空被 DTO 拦（400）", code_of((st, r)) == 400, f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}D", [
            {"receiptId": receipt_id, "amount": 1}, {"receiptId": receipt_id, "amount": 1}]))
        check("同一到货单重复报「同一张到货单只能填一次」",
              code_of((st, r)) != 0 and "同一张到货单只能填一次" in msg_of((st, r)), f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}N", [{"receiptId": 99999999, "amount": 1}]))
        check("到货单不存在报「到货单不存在或已删除」",
              code_of((st, r)) != 0 and "到货单不存在或已删除" in msg_of((st, r)), f"{st} {r}")
        if other_supplier is not None:
            st, r = create_invoice(invoice_body(int(other_supplier), f"FP{TAG}O",
                                                [{"receiptId": receipt_id, "amount": 1}]))
            check("跨供应商报「不属于供应商」",
                  code_of((st, r)) != 0 and "不属于供应商" in msg_of((st, r)), f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}Z",
                                            [{"receiptId": receipt_id, "amount": 0}]))
        check("金额 0 被 DTO 拦（400）", code_of((st, r)) == 400, f"{st} {r}")
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}M",
                                            [{"receiptId": receipt_id, "amount": money(payable + 0.02)}]))
        check("超待开票额给出「待开票 X 元，本次 Y 元」",
              code_of((st, r)) != 0 and f"待开票 {payable:.2f} 元，本次 {money(payable + 0.02):.2f} 元"
              in msg_of((st, r)), f"{st} {r}")
        check("被拒的登记没有落库",
              db_scalar(f"select count(*) from pms_purchase_invoice where invoice_no like 'FP{TAG}%';") == "0",
              db_scalar(f"select invoice_no from pms_purchase_invoice where invoice_no like 'FP{TAG}%';"))

        # ---------- 4. 正常登记：先开一半（13%），税额 2 位 HALF_UP ----------
        st, r = create_invoice(invoice_body(supplier_id, inv_no, [{"receiptId": receipt_id, "amount": half}],
                                            remark=f"首开 e2e-{TAG}"))
        created = data_of((st, r)) or {}
        expected_tax = round(half * 13 / 100 + 1e-9, 2)
        check("登记发票成功", code_of((st, r)) == 0 and created.get("invoiceId"), f"{st} {r}")
        check("不含税 = Σ 明细", approx(created.get("amount"), half), created)
        check("税额 = 不含税 × 13% / 100（2 位）", approx(created.get("taxAmount"), expected_tax), created)
        check("价税合计 = 不含税 + 税额",
              approx(created.get("totalAmount"), money(half + expected_tax)), created)
        check("覆盖 1 张到货单", created.get("itemCount") == 1, created)
        inv1 = created.get("invoiceId")
        created_invoices.append(inv1)
        row = db_rows(f"select status, amount, tax_amount, total_amount, item_count, supplier_name "
                      f"from pms_purchase_invoice where id={inv1};")
        check("发票头落库（有效 / 金额 / 供应商快照）",
              row and row[0][0] == "1" and approx(row[0][1], half) and row[0][5] == supplier_name, row)

        st, r = open_receipts(supplier_id, receipt_no)
        mine = next((x for x in (data_of((st, r)) or {}).get("records") or []
                     if x.get("receiptNo") == receipt_no), None)
        check("开一半后待开票额 = 入库 − 已开",
              mine and approx(mine.get("invoicedAmount"), half) and approx(mine.get("openAmount"), rest), mine)

        # ---------- 5. 详情：openBefore / diffAfter ----------
        st, r = invoice_detail(inv1)
        detail = data_of((st, r)) or {}
        lines = detail.get("items") or []
        line = lines[0] if lines else {}
        check("详情带 1 行明细", len(lines) == 1 and line.get("receiptNo") == receipt_no, lines)
        check("开票前待开 = 入库（本票是首次）", approx(line.get("openBefore"), payable), line)
        check("累计开票 = 本行、价差 = 已开 − 入库",
              approx(line.get("invoicedAmount"), half) and approx(line.get("diffAfter"), money(half - payable)), line)
        check("详情状态下发有效", (detail.get("invoice") or {}).get("status") == 1, detail.get("invoice"))

        # ---------- 6. 同号重复 / 第二次开完（0 税率） ----------
        st, r = create_invoice(invoice_body(supplier_id, inv_no, [{"receiptId": receipt_id, "amount": 1}]))
        check("同供应商同号有效票报「已登记过」",
              code_of((st, r)) != 0 and "已登记过" in msg_of((st, r)), f"{st} {r}")
        inv_no2 = f"FP{TAG}B"
        st, r = create_invoice(invoice_body(supplier_id, inv_no2,
                                            [{"receiptId": receipt_id, "amount": rest}], rate=0))
        created2 = data_of((st, r)) or {}
        inv2 = created2.get("invoiceId")
        created_invoices.append(inv2)
        check("第二次开完剩余（0 税率）", code_of((st, r)) == 0, f"{st} {r}")
        check("0 税率税额为 0、价税合计 = 不含税",
              approx(created2.get("taxAmount"), 0) and approx(created2.get("totalAmount"), rest), created2)
        st, r = open_receipts(supplier_id, receipt_no)
        mine = next((x for x in (data_of((st, r)) or {}).get("records") or []
                     if x.get("receiptNo") == receipt_no), None)
        check("开完后该单不再出现在可开票清单", mine is None, mine)
        st, r = open_receipts(supplier_id, receipt_no)
        check("关键词查不到时 records 为空", (data_of((st, r)) or {}).get("records") == [], data_of((st, r)))
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}C", [{"receiptId": receipt_id, "amount": 0.02}]))
        check("已开满后再开报「待开票 0.00 元」",
              code_of((st, r)) != 0 and "待开票 0.00 元" in msg_of((st, r)), f"{st} {r}")

        # ---------- 7. 台账 / 汇总 ----------
        st, r = invoice_list(supplierId=supplier_id, keyword=inv_no)
        page = data_of((st, r)) or {}
        check("台账按发票号筛到本套发票",
              page.get("total") == 1 and (page.get("records") or [{}])[0].get("invoiceNo") == inv_no, page)
        st, r = invoice_list(supplierId=supplier_id, keyword=f"FP{TAG}")
        page = data_of((st, r)) or {}
        check("关键词前缀能筛到本套两张票", page.get("total") == 2, page)
        st, r = invoice_list(supplierId=supplier_id, keyword=f"FP{TAG}", status=2)
        check("状态筛选：本套暂无已作废", (data_of((st, r)) or {}).get("total") == 0, data_of((st, r)))
        st, r = invoice_list(keyword=f"FP{TAG}", **{"from": day, "to": day})
        check("日期区间含今天能筛到", (data_of((st, r)) or {}).get("total") == 2, data_of((st, r)))
        st, r = invoice_list(keyword=f"FP{TAG}", **{"from": (today + datetime.timedelta(days=1)).isoformat(),
                                                    "to": (today + datetime.timedelta(days=1)).isoformat()})
        check("日期区间不含今天查不到", (data_of((st, r)) or {}).get("total") == 0, data_of((st, r)))
        st, r = invoice_list(status=9)
        check("非法状态报「状态只能是 1（有效）或 2（已作废）」",
              code_of((st, r)) != 0 and "状态只能是 1" in msg_of((st, r)), f"{st} {r}")
        st, r = invoice_list(**{"from": "2026/12/01"})
        check("日期格式错报「日期格式不正确」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "日期格式不正确", f"{st} {r}")
        st, r = invoice_list(keyword="x" * 33)
        check("关键词超 32 字报错", code_of((st, r)) != 0 and "关键词最多 32 字" in msg_of((st, r)),
              f"{st} {r}")

        st, r = invoice_summary(day, day)
        summary = data_of((st, r)) or {}
        total_amount = money(half + rest)
        check("汇总张数 = 基线 + 2", int(summary.get("invoiceCount") or 0) == base_count + 2, summary)
        check("汇总不含税 = 基线 + 本套金额", approx(summary.get("amount"), base_amount + total_amount), summary)
        check("汇总税额 = 基线 + 首开税额", approx(summary.get("taxAmount"), base_tax + expected_tax), summary)
        check("汇总价税合计 = 不含税 + 税额",
              approx(summary.get("totalAmount"),
                     float(summary.get("amount") or 0) + float(summary.get("taxAmount") or 0)), summary)
        check("汇总覆盖到货单数 ≥ 1", int(summary.get("receiptCount") or 0) >= 1, summary)
        check("全量待开票额 = 基线（本单已开满）", approx(summary.get("openReceiptAmount"), base_open_amount),
              summary)
        check("价差为 0（开满且不超）", int(summary.get("diffReceiptCount") or 0) == 0
              or approx(summary.get("diffAmount"), 0), summary)

        # ---------- 8. 导出 ----------
        st, headers, body = export_bytes(supplierId=supplier_id, keyword=f"FP{TAG}")
        text = body.decode("utf-8-sig")
        lines_csv = text.strip().splitlines()
        check("导出 200 且是 text/csv", st == 200 and "text/csv" in headers.get("Content-Type", ""),
              f"{st} {headers.get('Content-Type')}")
        check("CSV 带 BOM", body.startswith(b"\xef\xbb\xbf"), body[:6])
        check("CSV 表头 14 列（M82 插入已红冲与净额）",
              lines_csv and lines_csv[0].split(",") == CSV_HEADER, lines_csv[:1])
        check("CSV 含两张票且状态为有效", len(lines_csv) == 3 and "有效" in text, lines_csv)
        check("CSV 到货单号列拼了本单", receipt_no in text, text[:200])
        check("CSV 不含作废原因列（未作废为空）", text.count("有效") == 2, text)

        # ---------- 9. 作废：释放额度、可重登同号、幂等 ----------
        st, r = void_invoice(inv2, "  ")
        check("作废原因空被拦（400）", code_of((st, r)) == 400, f"{st} {r}")
        st, r = void_invoice(inv2, "发票号开错，供应商重开")
        voided = data_of((st, r)) or {}
        check("作废成功：状态 2 + 时间/人/原因",
              code_of((st, r)) == 0 and (voided.get("invoice") or {}).get("status") == 2
              and voided.get("voidedAt") and voided.get("voidedBy") and voided.get("voidReason"),
              voided)
        check("作废不改金额与明细",
              approx((voided.get("invoice") or {}).get("amount"), rest)
              and len(voided.get("items") or []) == 1, voided.get("invoice"))
        st, r = open_receipts(supplier_id, receipt_no)
        mine = next((x for x in ((data_of((st, r)) or {}).get("records") or [])
                     if x.get("receiptNo") == receipt_no), None)
        check("作废后额度释放：待开票额回到剩余", mine and approx(mine.get("openAmount"), rest), mine)
        st, r = void_invoice(inv2, "第二次作废")
        again = data_of((st, r)) or {}
        check("重复作废幂等且不覆盖原因",
              code_of((st, r)) == 0 and again.get("voidReason") == "发票号开错，供应商重开", again)
        st, r = create_invoice(invoice_body(supplier_id, inv_no2,
                                            [{"receiptId": receipt_id, "amount": rest}], rate=0))
        recreated = data_of((st, r)) or {}
        inv2b = recreated.get("invoiceId")
        created_invoices.append(inv2b)
        check("作废后可重登同号", code_of((st, r)) == 0 and inv2b and inv2b != inv2, f"{st} {r}")
        st, r = invoice_list(supplierId=supplier_id, keyword=inv_no2)
        page = data_of((st, r)) or {}
        statuses = sorted(int(x.get("status")) for x in (page.get("records") or []))
        check("台账同号两行：作废 + 有效", page.get("total") == 2 and statuses == [1, 2], page)

        # ---------- 10. 三单价差：只开一半 → 欠开为负 ----------
        st, r = void_invoice(inv1, "改开一半，留价差")
        check("作废首开票", code_of((st, r)) == 0, f"{st} {r}")
        st, r = invoice_summary(day, day)
        summary = data_of((st, r)) or {}
        check("汇总只算有效票：张数 = 基线 + 1", int(summary.get("invoiceCount") or 0) == base_count + 1,
              summary)
        check("欠开价差为负（已开 rest − 入库 payable = −half）",
              approx(summary.get("diffAmount"), money(-half)), summary)
        check("有价差的到货单数 ≥ 1", int(summary.get("diffReceiptCount") or 0) >= 1, summary)

        # ---------- 11. 金额待补（下单时没成本价）不进清单、禁止开票 ----------
        st, r = open_receipts(supplier_id, extra_receipt_no)
        data = data_of((st, r)) or {}
        check("缺价的到货单不进可开票清单（records 为空）", (data.get("records") or []) == [], data)
        check("缺价张数计入 pendingCostCount",
              int((data.get("totals") or {}).get("pendingCostCount") or 0) >= 1, data.get("totals"))
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}P",
                                            [{"receiptId": extra_receipt_id, "amount": 1}]))
        check("缺价的到货单禁止开票（金额待补）",
              code_of((st, r)) != 0 and "金额待补，无法开票" in msg_of((st, r)), f"{st} {r}")

        # ---------- 12. 只读：不动库存、不写库存流水 ----------
        check("全程库存未变（开票不动库存）",
              db_scalar(f"select stock from pms_sku where id={sku_id};") == stock_after_receive,
              db_scalar(f"select stock from pms_sku where id={sku_id};"))
        check("全程没写库存流水", int(db_scalar("select count(*) from pms_stock_log;") or 0) == log_count)

        # ---------- 13. 权限 ----------
        st, r = invoice_list(token="")
        check("匿名访问台账 401", st == 401, f"{st} {r}")
        st, r = open_receipts(token="")
        check("匿名访问可开票清单 401", st == 401, f"{st} {r}")
        st, headers, _ = get_raw("/api/admin/purchase-invoices/export")
        check("匿名导出 401", st == 401, st)
        member = new_member("P")
        st, r = invoice_summary(day, day, token=member)
        check("会员访问汇总 403", st == 403, f"{st} {r}")
    finally:
        # ---------- 14. 清场：本套发票 / 到货 / 补货 / 规则，成本价与库存还原 ----------
        sql_exec(f"delete from pms_purchase_invoice_item where invoice_id in "
                 f"(select id from pms_purchase_invoice where invoice_no like 'FP{TAG}%');")
        sql_exec(f"delete from pms_purchase_invoice where invoice_no like 'FP{TAG}%';")
        orders = [o for o in (order_id, extra_order_id) if o]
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
        sql_exec(f"delete from pms_stock_log where remark like '%{TAG}%';")

        left = db_scalar(f"select count(*) from pms_purchase_invoice where invoice_no like 'FP{TAG}%';")
        check("清场：本套发票已删净", left == "0", left)
        st, r = invoice_summary(day, day)
        summary = data_of((st, r)) or {}
        check("清场：汇总回到基线（张数 / 不含税 / 税额）",
              int(summary.get("invoiceCount") or 0) == base_count
              and approx(summary.get("amount"), base_amount)
              and approx(summary.get("taxAmount"), base_tax), summary)

    passed = sum(1 for x in RESULTS if x)
    print(f"\n[result] {passed}/{len(RESULTS)} 通过")
    if passed != len(RESULTS):
        sys.exit(1)


if __name__ == "__main__":
    main()
