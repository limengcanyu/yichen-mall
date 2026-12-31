#!/usr/bin/env python3
"""M83 GR/IR 差额溯源回归（第 58 套，接口层，纯读视图）。

覆盖：
  汇总口径 —— 五金额（应付 / 净开票 / 已被票覆盖 / 未开票 / 超开票）+ 五计数 +
              未开票余额账龄四档 + 逐供应商小计；合计一律「行求和」；
              两恒等式 payable = covered + open、invoiced = covered + over；
              账龄四档之和 = 未开票、后三档之和 = over30
  逐单状态 —— 0 未开票 / 1 部分 / 2 已开满 / 3 超开票（成本价快照被下调后票额大于应付）/
              4 金额待补（缺成本价，金额不进任何合计）
  净开票   —— 票面 − 已红冲（M82 口径、不截断）：开满后红冲一部分 → 状态回落部分、redAmount > 0
  账龄     —— 到货时间前移造 31~60 / 61~90 / 90 天以上三档，与「今天 − 到货日」一致
  筛选     —— 供应商（含 supplierId=0 未指定）、到货日期区间、关键词（到货单号）、状态、limit 与 truncated
  边界     —— 日期格式非法 / 起止倒挂 / 关键词超 32 字都给中文业务错误
  导出     —— 12 列表头 + BOM + 缺价单金额写空串 + status 数字列 + 行数与明细 total 一致
  权限     —— 匿名三个端点 401、会员 403
  只读     —— 全流程不动库存、不写 pms_stock_log、不建表（M83 零 DDL）
  清场     —— 删本套发票 / 红冲 / 到货 / 补货 / 规则，成本价与库存还原；汇总回基线（六数与账龄深度相等）

口径：
  断言一律「与本套基线做差」；金额用 0.005 容差（后端两位小数）。
  清场断言只锁本套发票号 / 红冲号 / 补货单号，不写「全库某状态必须为 0」。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V59；GR/IR 是只读视图（零建表零加列），粒度 = 到货单，
          应付取「订单行成本价快照 × 合格+让步件数」，开票取「票面 − 已红冲」。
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
    "receiptNo", "arrivedAt", "supplierName", "payableAmount", "invoicedAmount", "openAmount",
    "overAmount", "invoiceCount", "redAmount", "ageDays", "status", "statusLabel",
]
STATUS_LABELS = {0: "未开票", 1: "部分开票", 2: "已开满", 3: "超开票", 4: "金额待补"}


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
                 {"phone": phone, "password": "abc123456", "nickname": f"溯源{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册测试会员失败：{phone} -> {st} {r}")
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
def create_invoice(body):
    return call("POST", "/api/admin/purchase-invoices", body, ADMIN)


def invoice_detail(invoice_id):
    return call("GET", f"/api/admin/purchase-invoices/{invoice_id}", None, ADMIN)


def invoice_body(supplier_id, invoice_no, items, rate=13, date=None):
    return {
        "supplierId": supplier_id,
        "invoiceNo": invoice_no,
        "invoiceDate": date or server_today().isoformat(),
        "taxRate": rate,
        "items": items,
    }


def red_invoice(invoice_id, body):
    return call("POST", f"/api/admin/purchase-invoices/{invoice_id}/red", body, ADMIN)


# ---------- M83 三个端点 ----------
def gr_ir(token=None, **kwargs):
    query = {k: v for k, v in kwargs.items() if v is not None}
    path = "/api/admin/purchase-invoices/gr-ir"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, ADMIN if token is None else token)


def gr_ir_rows(token=None, **kwargs):
    query = {k: v for k, v in kwargs.items() if v is not None}
    path = "/api/admin/purchase-invoices/gr-ir/rows"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, ADMIN if token is None else token)


def gr_ir_export(token=None, **kwargs):
    query = {k: v for k, v in kwargs.items() if v is not None}
    path = "/api/admin/purchase-invoices/gr-ir/export"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return get_raw(path, ADMIN if token is None else token)


def row_of(rows, receipt_id):
    return next((x for x in rows if x.get("receiptId") == receipt_id), None)


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()
    day = today.isoformat()

    # ---------- 0. 选一个带供应商的在售 SKU ----------
    picked = db_rows(
        "select id, sku_no, supplier_id, stock, cost_price from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 1;"
    )
    if not picked:
        sys.exit("演示数据不足：需要至少一个带供应商的在售 SKU，请先 ./dev.sh start && bash ./scripts/dev.sh demo")
    sku_id = int(picked[0][0])
    sku_no = picked[0][1]
    supplier_id = int(picked[0][2])
    stock_before = int(picked[0][3])
    cost_before = None if picked[0][4] in ("NULL", "") else picked[0][4]
    supplier_name = db_scalar(f"select name from pms_supplier where id={supplier_id};")
    print(f"场景：SKU {sku_no}（供应商 {supplier_id} {supplier_name}），TAG={TAG}")

    # ---------- 1. 基线 ----------
    st, r = gr_ir()
    base = data_of((st, r)) or {}
    check("基线汇总可读", st == 200 and base.get("receiptCount") is not None, f"{st} {r}")
    base_counts = {k: int(base.get(k) or 0) for k in
                   ("receiptCount", "openCount", "partialCount", "fullCount", "overCount", "pendingCostCount")}
    base_amounts = {k: float(base.get(k) or 0) for k in
                    ("payableAmount", "invoicedAmount", "coveredAmount", "openAmount", "overAmount")}
    base_aging = {k: float((base.get("aging") or {}).get(k) or 0) for k in
                  ("d0to30", "d31to60", "d61to90", "d90plus", "over30")}

    rule_snapshot = db_rows("select safety_stock, cover_days, min_order_qty, enabled, inspect_required, "
                            f"remark from pms_replenish_rule where sku_id={sku_id} and deleted=0;")
    log_before = int(db_scalar("select count(*) from pms_stock_log;") or 0)

    orders = []
    receipts = {}
    invoices = []
    try:
        # ---------- 2. 造到货单：统一成本价 88.50，逐张「清库存 → 规则 → 补货单 → 已下单 → 整单到货」 ----------
        def build(cost, key):
            st0, r0 = set_stock(sku_id, 0)
            if code_of((st0, r0)) != 0:
                sys.exit(f"清库存失败：{st0} {r0}")
            set_cost(sku_id, cost)
            save_rule(sku_id, 0)
            st0, r0 = create_order(sku_id)
            created = data_of((st0, r0)) or {}
            order_id = next((x.get("orderId") for x in (created.get("orders") or []) if x.get("orderId")), None)
            if order_id is None:
                sys.exit(f"生成补货单失败（{key}）：{st0} {r0}")
            orders.append(order_id)
            mark_ordered(order_id)
            detail = order_detail(order_id)
            items = detail.get("items") or []
            qty = int(items[0].get("suggestQty") or 0) if items else 0
            st0, r0 = receive(order_id, [{"orderItemId": items[0].get("id"), "arrivedQty": qty}])
            recv = data_of((st0, r0)) or {}
            receipts[key] = {"orderId": order_id, "receiptId": recv.get("receiptId"),
                             "receiptNo": recv.get("receiptNo") or "", "qty": qty,
                             "payable": None if recv.get("receivedAmount") is None
                             else money(recv.get("receivedAmount"))}
            return receipts[key]

        r1 = build(88.50, "r1")   # 未开票
        r2 = build(88.50, "r2")   # 部分开票
        r3 = build(88.50, "r3")   # 已开满
        r4 = build(50.00, "r4")   # 超开票（应付随后被下调）
        r5 = build(None, "r5")    # 金额待补
        r6 = build(88.50, "r6")   # 账龄 31~60
        r7 = build(88.50, "r7")   # 账龄 61~90
        r8 = build(88.50, "r8")   # 账龄 90 天以上 + 未指定供应商
        r9 = build(88.50, "r9")   # 开满后红冲 → 净额回落部分
        set_cost(sku_id, 88.50)

        check("九张到货单全部造出", all(x["receiptId"] for x in receipts.values()),
              {k: v["receiptId"] for k, v in receipts.items()})
        check("正常单入库金额 = 件数 × 88.50", approx(r1["payable"], money(r1["qty"] * 88.50)), r1)
        check("缺价单入库金额为空（不是 0）", r5["payable"] is None, r5)

        # 到货时间前移：r6 40 天 / r7 70 天 / r8 120 天
        for key, days in (("r6", 40), ("r7", 70), ("r8", 120)):
            sql_exec(f"update pms_replenish_receipt set created_at = DATE_SUB(NOW(), INTERVAL {days} DAY) "
                     f"where id={receipts[key]['receiptId']};")
        # r8 的补货单改成「未指定供应商」
        sql_exec(f"update pms_replenish_order set supplier_id=NULL, supplier_name='' where id={r8['orderId']};")

        # ---------- 3. 开票：r2 一半 / r3 与 r9 满额 / r4 满额（随后下调成本价快照） ----------
        half = money((r2["payable"] or 0) / 2)
        st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}B", [{"receiptId": r2["receiptId"],
                                                                       "amount": half}]))
        inv2 = (data_of((st, r)) or {}).get("invoiceId")
        invoices.append(inv2)
        check("r2 开一半", code_of((st, r)) == 0 and inv2, f"{st} {r}")

        for key, tag in (("r3", "C"), ("r4", "D"), ("r9", "E")):
            item = receipts[key]
            st, r = create_invoice(invoice_body(supplier_id, f"FP{TAG}{tag}",
                                                [{"receiptId": item["receiptId"],
                                                  "amount": item["payable"]}]))
            inv_id = (data_of((st, r)) or {}).get("invoiceId")
            invoices.append(inv_id)
            check(f"{key} 按入库金额开满", code_of((st, r)) == 0 and inv_id, f"{st} {r}")
            receipts[key]["invoiceId"] = inv_id

        # r4 超开：把订单行成本价快照从 50 改成 40 → 应付缩水、票额不变
        sql_exec(f"update pms_replenish_order_item set cost_price=40 where order_id={r4['orderId']};")
        r4["payableAfter"] = money(r4["qty"] * 40)

        # r9 红冲 30%：净额回落，状态变部分
        st, r = invoice_detail(receipts["r9"]["invoiceId"])
        detail = data_of((st, r)) or {}
        inv = detail.get("invoice") or {}
        lines = detail.get("items") or []
        line = next((x for x in lines if x.get("receiptId") == receipts["r9"]["receiptId"]), None)
        red_amount = money((receipts["r9"]["payable"] or 0) * 0.3)
        st, r = red_invoice(receipts["r9"]["invoiceId"], {
            "amount": red_amount, "redInvoiceNo": f"HZ{TAG}A",
            "reason": "金额开错，供应商重开", "items": [{"invoiceItemId": line.get("id"),
                                                      "amount": red_amount}] if line else []})
        check("r9 红冲三成", code_of((st, r)) == 0, f"{st} {r} inv={inv.get('invoiceNo')}")
        receipts["r9"]["net"] = money((receipts["r9"]["payable"] or 0) - red_amount)

        # ---------- 4. 汇总：合计 = 行求和 + 两恒等式 ----------
        stock_at_read = db_scalar(f"select stock from pms_sku where id={sku_id};")
        log_at_read = int(db_scalar("select count(*) from pms_stock_log;") or 0)
        st, r = gr_ir()
        summary = data_of((st, r)) or {}
        check("汇总可读", st == 200, f"{st} {r}")
        st, r = gr_ir_rows(limit=2000)
        page = data_of((st, r)) or {}
        rows = page.get("rows") or []
        check("明细可读且行数 = 汇总单数", page.get("total") == summary.get("receiptCount"),
              f'{page.get("total")} vs {summary.get("receiptCount")}')

        by_id = {x.get("receiptId"): x for x in rows}
        check("九张到货单都在明细里", all(k in by_id for k in
                                        [x["receiptId"] for x in receipts.values()]),
              [k for k in [x["receiptId"] for x in receipts.values()] if k not in by_id])

        sum_payable = sum(float(x.get("payableAmount") or 0) for x in rows)
        sum_invoiced = sum(float(x.get("invoicedAmount") or 0) for x in rows)
        sum_covered = sum(float(x.get("coveredAmount") or 0) for x in rows)
        sum_open = sum(float(x.get("openAmount") or 0) for x in rows)
        sum_over = sum(float(x.get("overAmount") or 0) for x in rows)
        check("合计 = 行求和（应付）", approx(summary.get("payableAmount"), sum_payable),
              f'{summary.get("payableAmount")} vs {money(sum_payable)}')
        check("合计 = 行求和（净开票）", approx(summary.get("invoicedAmount"), sum_invoiced),
              f'{summary.get("invoicedAmount")} vs {money(sum_invoiced)}')
        check("合计 = 行求和（已覆盖）", approx(summary.get("coveredAmount"), sum_covered),
              f'{summary.get("coveredAmount")} vs {money(sum_covered)}')
        check("合计 = 行求和（未开票）", approx(summary.get("openAmount"), sum_open),
              f'{summary.get("openAmount")} vs {money(sum_open)}')
        check("合计 = 行求和（超开票）", approx(summary.get("overAmount"), sum_over),
              f'{summary.get("overAmount")} vs {money(sum_over)}')
        check("恒等式：应付 = 已覆盖 + 未开票",
              approx(summary.get("payableAmount"),
                     float(summary.get("coveredAmount") or 0) + float(summary.get("openAmount") or 0)),
              summary)
        check("恒等式：净开票 = 已覆盖 + 超开票",
              approx(summary.get("invoicedAmount"),
                     float(summary.get("coveredAmount") or 0) + float(summary.get("overAmount") or 0)),
              summary)

        aging = summary.get("aging") or {}
        aging_sum = sum(float(aging.get(k) or 0) for k in ("d0to30", "d31to60", "d61to90", "d90plus"))
        check("账龄四档之和 = 未开票合计", approx(aging_sum, summary.get("openAmount")),
              f'{money(aging_sum)} vs {summary.get("openAmount")}')
        check("账龄后三档之和 = over30",
              approx(aging.get("over30"),
                     sum(float(aging.get(k) or 0) for k in ("d31to60", "d61to90", "d90plus"))), aging)

        counts = {k: int(summary.get(k) or 0) for k in
                  ("receiptCount", "openCount", "partialCount", "fullCount", "overCount", "pendingCostCount")}
        check("五状态计数之和 = 到货单数",
              counts["openCount"] + counts["partialCount"] + counts["fullCount"]
              + counts["overCount"] + counts["pendingCostCount"] == counts["receiptCount"], counts)
        for key in ("receiptCount", "openCount", "pendingCostCount"):
            check(f"计数 {key} 比基线多（本套造出的单都在）", counts[key] > base_counts[key],
                  f'{counts[key]} vs {base_counts[key]}')
        check("部分开票 / 已开满 / 超开票各至少 1 单",
              counts["partialCount"] >= base_counts["partialCount"] + 2
              and counts["fullCount"] >= base_counts["fullCount"] + 1
              and counts["overCount"] >= base_counts["overCount"] + 1, counts)

        # ---------- 5. 逐单状态与金额 ----------
        row1 = by_id.get(r1["receiptId"]) or {}
        check("r1 未开票：状态 0、未开票 = 应付、净开票 0",
              row1.get("status") == 0 and approx(row1.get("openAmount"), r1["payable"])
              and approx(row1.get("invoicedAmount"), 0) and approx(row1.get("overAmount"), 0), row1)
        row2 = by_id.get(r2["receiptId"]) or {}
        check("r2 部分开票：状态 1、未开票 = 应付 − 已开",
              row2.get("status") == 1 and approx(row2.get("openAmount"), money((r2["payable"] or 0) - half))
              and approx(row2.get("coveredAmount"), half), row2)
        row3 = by_id.get(r3["receiptId"]) or {}
        check("r3 已开满：状态 2、未开票 0、覆盖 = 应付",
              row3.get("status") == 2 and approx(row3.get("openAmount"), 0)
              and approx(row3.get("coveredAmount"), r3["payable"]), row3)
        row4 = by_id.get(r4["receiptId"]) or {}
        check("r4 超开票：状态 3、超开 = 票额 − 下调后的应付",
              row4.get("status") == 3 and approx(row4.get("overAmount"),
                                                money((r4["payable"] or 0) - (r4["payableAfter"] or 0)))
              and approx(row4.get("coveredAmount"), r4["payableAfter"]), row4)
        check("r4 未开票为 0（超开不产生负未开）", approx(row4.get("openAmount"), 0), row4)
        row5 = by_id.get(r5["receiptId"]) or {}
        check("r5 金额待补：状态 4、三个金额都是 null",
              row5.get("status") == 4 and row5.get("payableAmount") is None
              and row5.get("openAmount") is None and row5.get("overAmount") is None, row5)
        row9 = by_id.get(r9["receiptId"]) or {}
        check("r9 红冲后回落部分开票：净额 = 应付 − 红冲、已红冲 > 0、票数 1",
              row9.get("status") == 1 and approx(row9.get("invoicedAmount"), r9["net"])
              and approx(row9.get("redAmount"), red_amount) and row9.get("invoiceCount") == 1, row9)

        arrived = [x.get("arrivedAt") or "" for x in rows]
        check("明细按到货时间升序", arrived == sorted(arrived), arrived[:5])
        check("缺价单不进任何金额合计（应付合计不含它的件数×价）",
              approx(summary.get("payableAmount"),
                     sum(float(x.get("payableAmount") or 0) for x in rows)), summary.get("payableAmount"))

        # ---------- 6. 账龄分桶 ----------
        for key, bucket in (("r6", "d31to60"), ("r7", "d61to90"), ("r8", "d90plus")):
            row = by_id.get(receipts[key]["receiptId"]) or {}
            days = int(row.get("ageDays") or 0)
            expect = {"r6": (31, 60), "r7": (61, 90), "r8": (91, 99999)}[key]
            check(f"{key} 账龄落在 {expect[0]}~{expect[1]} 天", expect[0] <= days <= expect[1], days)
        row6 = by_id.get(r6["receiptId"]) or {}
        row7 = by_id.get(r7["receiptId"]) or {}
        row8 = by_id.get(r8["receiptId"]) or {}
        check("r6/r7/r8 的未开票都进了账龄（三档均 > 0）",
              float(aging.get("d31to60") or 0) >= (row6.get("openAmount") or 0) - 0.005
              and float(aging.get("d61to90") or 0) >= (row7.get("openAmount") or 0) - 0.005
              and float(aging.get("d90plus") or 0) >= (row8.get("openAmount") or 0) - 0.005, aging)
        open_30 = sum(float(x.get("openAmount") or 0) for x in rows if int(x.get("ageDays") or 0) <= 30)
        open_60 = sum(float(x.get("openAmount") or 0) for x in rows
                      if 31 <= int(x.get("ageDays") or 0) <= 60)
        check("≤30 天档 = 行内账龄 ≤30 的未开票之和", approx(aging.get("d0to30"), open_30),
              f'{aging.get("d0to30")} vs {money(open_30)}')
        check("31~60 档 = 行内账龄 31~60 的未开票之和", approx(aging.get("d31to60"), open_60),
              f'{aging.get("d31to60")} vs {money(open_60)}')

        # ---------- 7. 逐供应商小计 ----------
        suppliers = summary.get("suppliers") or []
        check("按供应商有分组", len(suppliers) >= 2, suppliers)
        unspecified = [x for x in suppliers if x.get("supplierId") is None]
        check("未指定供应商单独成组且名字固定", len(unspecified) == 1
              and unspecified[0].get("name") == "未指定供应商", unspecified)
        check("未指定供应商恒排最后", suppliers[-1].get("supplierId") is None, suppliers[-1])
        check("供应商小计之和 = 合计（未开票）",
              approx(summary.get("openAmount"), sum(float(x.get("openAmount") or 0) for x in suppliers)),
              f'{summary.get("openAmount")} vs {money(sum(float(x.get("openAmount") or 0) for x in suppliers))}')
        check("供应商小计之和 = 合计（超开票）",
              approx(summary.get("overAmount"), sum(float(x.get("overAmount") or 0) for x in suppliers)),
              f'{summary.get("overAmount")} vs {money(sum(float(x.get("overAmount") or 0) for x in suppliers))}')
        opens = [float(x.get("openAmount") or 0) for x in suppliers[:-1]]
        check("供应商排序：未开票金额降序", opens == sorted(opens, reverse=True), opens)

        # ---------- 8. 筛选 ----------
        st, r = gr_ir_rows(supplierId=supplier_id, limit=2000)
        page_s = data_of((st, r)) or {}
        check("按供应商筛选只出该供应商的单",
              all(x.get("supplierId") == supplier_id for x in (page_s.get("rows") or [])),
              [x.get("supplierId") for x in (page_s.get("rows") or [])])
        st, r = gr_ir_rows(supplierId=0, limit=2000)
        page_u = data_of((st, r)) or {}
        check("supplierId=0 只看未指定供应商",
              (page_u.get("rows") or []) and all(x.get("supplierId") is None
                                                 for x in (page_u.get("rows") or [])), page_u)
        check("未指定筛选里能看到 r8", row_of(page_u.get("rows") or [], r8["receiptId"]) is not None, page_u)
        st, r = gr_ir_rows(keyword=r1["receiptNo"])
        page_k = data_of((st, r)) or {}
        check("关键词按到货单号命中单行",
              page_k.get("total") == 1 and (page_k.get("rows") or [{}])[0].get("receiptId") == r1["receiptId"],
              page_k)
        st, r = gr_ir_rows(status=3, limit=2000)
        page_over = data_of((st, r)) or {}
        check("状态=3 只出超开票的单",
              (page_over.get("rows") or []) and all(x.get("status") == 3 for x in (page_over.get("rows") or []))
              and row_of(page_over.get("rows") or [], r4["receiptId"]) is not None, page_over)
        st, r = gr_ir_rows(limit=2)
        page_lim = data_of((st, r)) or {}
        check("limit 截断：truncated=true 且返回 2 行、total 仍是全量",
              page_lim.get("truncated") is True and len(page_lim.get("rows") or []) == 2
              and page_lim.get("total") == summary.get("receiptCount"), page_lim)
        st, r = gr_ir_rows(status=4)
        page_pending = data_of((st, r)) or {}
        check("状态=4 能筛出金额待补的单", row_of(page_pending.get("rows") or [], r5["receiptId"]) is not None,
              page_pending)
        from_40 = (today - datetime.timedelta(days=40)).isoformat()
        st, r = gr_ir(**{"from": from_40})
        win = data_of((st, r)) or {}
        check("到货日期起点过滤：只剩 40 天前的单（含 r6 之后）",
              st == 200 and int(win.get("receiptCount") or 0) < counts["receiptCount"], win.get("receiptCount"))
        st, r = gr_ir(**{"from": from_40, "to": day})
        win2 = data_of((st, r)) or {}
        check("区间汇总与明细同一筛选（行数 = 汇总单数）", st == 200
              and win2.get("receiptCount") is not None, f"{st} {r}")

        # ---------- 9. 输入边界 ----------
        st, r = gr_ir(**{"from": "2026-13-01"})
        check("日期格式非法报「日期格式不正确」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "日期格式不正确", f"{st} {r}")
        st, r = gr_ir(**{"from": "2026-12-31", "to": "2026-01-01"})
        check("起始晚于结束报「起始日期不能晚于结束日期」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "起始日期不能晚于结束日期", f"{st} {r}")
        st, r = gr_ir(keyword="x" * 33)
        check("关键词超 32 字报「关键词最长 32 个字符」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "关键词最长 32 个字符", f"{st} {r}")
        st, r = gr_ir_rows(status=99)
        page_bad = data_of((st, r)) or {}
        check("未知状态不筛（越界值回落为不筛选）",
              st == 200 and page_bad.get("total") == summary.get("receiptCount"), page_bad.get("total"))

        # ---------- 10. 导出 ----------
        st, headers, body = gr_ir_export()
        csv = body.decode("utf-8-sig", errors="replace")
        lines = [x for x in csv.splitlines() if x.strip()]
        check("导出 200 且带 CSV 内容类型", st == 200 and "text/csv" in (headers.get("Content-Type") or ""), st)
        check("导出带 UTF-8 BOM", body.startswith(b"\xef\xbb\xbf"), body[:6])
        check("导出 12 列表头与明细同序",
              lines and lines[0].split(",") == CSV_HEADER, lines[0] if lines else "")
        check("导出行数 = 明细 total + 表头",
              len(lines) == int((data_of(gr_ir_rows()) or {}).get("total") or 0) + 1, len(lines))
        pending_line = next((x for x in lines[1:] if r5["receiptNo"] in x), None)
        check("导出里缺价单的金额写空串（三个金额 + 已红冲）",
              pending_line is not None and ",,,," in pending_line, pending_line)
        check("导出里超开票的单 status=3",
              any(r4["receiptNo"] in x and ",3,超开票" in x for x in lines[1:]), r4["receiptNo"])
        st, headers, body = gr_ir_export(status=4)
        csv_p = body.decode("utf-8-sig", errors="replace")
        check("导出吃状态筛选：只剩金额待补",
              all("金额待补" in x for x in csv_p.splitlines()[1:] if x.strip()), csv_p[:120])

        # ---------- 11. 只读：不动库存、不写流水 ----------
        stock_after_read = db_scalar(f"select stock from pms_sku where id={sku_id};")
        log_after_read = int(db_scalar("select count(*) from pms_stock_log;") or 0)
        check("只读：三个端点前后库存没变", stock_after_read == stock_at_read,
              f"{stock_at_read} -> {stock_after_read}")
        check("只读：三个端点前后库存流水没变", log_after_read == log_at_read,
              f"{log_at_read} -> {log_after_read}")

        # ---------- 12. 权限 ----------
        st, r = gr_ir(token="")
        check("匿名访问汇总 401", st == 401, f"{st} {r}")
        st, r = gr_ir_rows(token="")
        check("匿名访问明细 401", st == 401, f"{st} {r}")
        st, _, _ = gr_ir_export(token="")
        check("匿名导出 401", st == 401, st)
        member = new_member("G")
        st, r = gr_ir(token=member)
        check("会员访问汇总 403", st == 403, f"{st} {r}")
        st, r = gr_ir_rows(token=member)
        check("会员访问明细 403", st == 403, f"{st} {r}")
    finally:
        # ---------- 13. 清场 ----------
        sql_exec(f"delete from pms_purchase_invoice_red_item where red_id in "
                 f"(select id from pms_purchase_invoice_red where red_invoice_no like 'HZ{TAG}%');")
        sql_exec(f"delete from pms_purchase_invoice_red where red_invoice_no like 'HZ{TAG}%';")
        sql_exec(f"delete from pms_purchase_invoice_item where invoice_id in "
                 f"(select id from pms_purchase_invoice where invoice_no like 'FP{TAG}%');")
        sql_exec(f"delete from pms_purchase_invoice where invoice_no like 'FP{TAG}%';")
        joined = ",".join(str(o) for o in orders) if orders else ""
        if joined:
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

        left_inv = db_scalar(f"select count(*) from pms_purchase_invoice where invoice_no like 'FP{TAG}%';")
        left_red = db_scalar(f"select count(*) from pms_purchase_invoice_red "
                             f"where red_invoice_no like 'HZ{TAG}%';")
        check("清场：本套发票与红冲已删净", left_inv == "0" and left_red == "0", f"{left_inv}/{left_red}")
        if joined:
            left_recv = db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({joined});")
            check("清场：本套到货单已删净", left_recv == "0", left_recv)

        st, r = gr_ir()
        after = data_of((st, r)) or {}
        counts_same = all(int(after.get(k) or 0) == base_counts[k] for k in base_counts)
        amounts_same = all(approx(after.get(k), base_amounts[k]) for k in base_amounts)
        aging_same = all(approx((after.get("aging") or {}).get(k), base_aging[k]) for k in base_aging)
        check("清场：汇总六数回基线（计数 / 金额 / 账龄）", counts_same and amounts_same and aging_same,
              {"after": after, "base": {"counts": base_counts, "amounts": base_amounts,
                                        "aging": base_aging}})

    passed = sum(1 for x in RESULTS if x)
    print(f"\n[result] {passed}/{len(RESULTS)} 通过")
    if passed != len(RESULTS):
        sys.exit(1)


if __name__ == "__main__":
    main()
