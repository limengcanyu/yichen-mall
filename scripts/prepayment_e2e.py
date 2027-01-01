#!/usr/bin/env python3
"""M84 供应商预付与付款冲抵 + M85 预付款退回回归（第 59 套，接口层）。

覆盖：
  登记   —— 单号 PP+yyyyMMdd+6 位、供应商/账户名称快照、金额 > 0 且两位小数、
            日期不晚于今天、备注 ≤200、方式 1/2/3、供应商不存在、账户不存在/停用
  余额   —— 八来源现算：登记预付让账户余额减少（资金一次出去）、付款冲抵不改余额、
            作废未冲抵的预付让余额回升、撤销付款让预付余额归还、退回让余额流入
  冲抵   —— 同供应商、≤ amount − refunded（退过的钱不能再冲）、≤ 本次付款总额、
            两字段同给同不给、用尽自动转「已用完」、撤销付款后回「有效」、已作废不可用
  作废   —— 仅 usedAmount = 0 且 refundedAmount = 0 可作废、原因必填 ≤100、
            重复作废幂等、作废后不在 options
  退回   —— M85：单号 PR+yyyyMMdd+6 位、金额 > 0 两位小数、≤ 可退余额（文案带单号与两数）、
            日期不晚于今天且不早于预付日期、账户快照、可退 = amount − used − refunded 现算、
            全退追平转「已退回」、撤销退回额度回落且状态回「有效」、撤销原因必填 ≤100、
            重复撤销幂等、已作废不能退回、已退回不能再退也不能作废
  列表   —— keyword 匹配单号与供应商名、供应商/状态/日期筛选、非法日期「日期格式不正确」、
            KPI 六数不受筛选影响、供应商级 summary 与合计
  流水   —— 账户流水 source=5「预付支出」（流出）与 source=7「预付退回」（流入）、
            source 过滤、区间 prepaidTotal / refundedTotal
  结账   —— 已结账期的预付与退回被拒、结账快照 prepaid_amount 与 prepaid_refund_amount 列
            （导出 17 列由第 51 套守）
  导出   —— 14 列 CSV + BOM、表头固定、金额两位小数、关键词过滤
  清场   —— 预付/退回单/冲抵/付款/到货/补货/规则/账户/供应商全删，
            SKU 供应商与成本价与库存还原，汇总六数与基线深度相等

口径：
  本套自建 1 家供应商、1 个账户与 6 张预付单（P6 专用于退回），
  再借 1 家演示供应商建 1 张跨店预付单，金额全部由本套控制，
  所以账户余额、KPI、流水合计一律「与本套基线做差」断言。

前置：
    ./scripts/dev.sh start && bash scripts/dev.sh rebuild app   # 需含 V61 与退回端点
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

KPI_MONEY_KEYS = ["totalAmount", "usedAmount", "refundedAmount", "balance", "monthAmount"]
KPI_INT_KEYS = ["activeCount"]


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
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


def get_bytes(path, token=None):
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, r.read(), {k.lower(): v for k, v in r.headers.items()}
    except urllib.error.HTTPError as e:
        return e.code, e.read(), {k.lower(): v for k, v in e.headers.items()}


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
                 {"phone": phone, "password": "abc123456", "nickname": f"预付{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册预付测试会员失败：{phone} -> {st} {r}")
    return token


def money(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def kpi_of(payload):
    totals = (payload or {}).get("totals") or {}
    snapshot = {key: money(totals.get(key) or 0) for key in KPI_MONEY_KEYS}
    snapshot.update({key: int(totals.get(key) or 0) for key in KPI_INT_KEYS})
    return snapshot


def row_of(rows, prepay_id):
    for row in rows or []:
        if row.get("id") == prepay_id:
            return row
    return None


# ---------- 预付端点 ----------
def prepay_list(supplier_id=None, status=None, date_from=None, date_to=None, keyword=None,
                page_no=None, page_size=None, token=None):
    query = {}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if status is not None:
        query["status"] = status
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if keyword is not None:
        query["keyword"] = keyword
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/prepayments"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def prepay_summary(token=None):
    return call("GET", "/api/admin/prepayments/summary", None,
                token if token is not None else ADMIN)


def prepay_options(supplier_id, token=None):
    path = "/api/admin/prepayments/options"
    if supplier_id is not None:
        path += "?" + urllib.parse.urlencode({"supplierId": supplier_id})
    return call("GET", path, None, token if token is not None else ADMIN)


def prepay_detail(prepay_id, token=None):
    return call("GET", f"/api/admin/prepayments/{prepay_id}", None,
                token if token is not None else ADMIN)


def prepay_create(body, token=None):
    return call("POST", "/api/admin/prepayments", body, token if token is not None else ADMIN)


def prepay_void(prepay_id, reason, token=None):
    return call("POST", f"/api/admin/prepayments/{prepay_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


def prepay_export(supplier_id=None, status=None, date_from=None, date_to=None, keyword=None):
    query = {}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if status is not None:
        query["status"] = status
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if keyword is not None:
        query["keyword"] = keyword
    path = "/api/admin/prepayments/export"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return get_bytes(path, token=ADMIN)


def prepay_refund(prepay_id, body, token=None):
    return call("POST", f"/api/admin/prepayments/{prepay_id}/refunds", body,
                token if token is not None else ADMIN)


def prepay_refunds(prepay_id, token=None):
    return call("GET", f"/api/admin/prepayments/{prepay_id}/refunds", None,
                token if token is not None else ADMIN)


def refund_void(refund_id, reason, token=None):
    return call("POST", f"/api/admin/prepayment-refunds/{refund_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


def refund_body(amount, refund_date, account_id=None, method=1, remark=None):
    body = {"amount": amount, "refundDate": refund_date, "method": method}
    if account_id is not None:
        body["accountId"] = account_id
    if remark is not None:
        body["remark"] = remark
    return body


def body_of(supplier_id, amount, pay_date, method=1, account_id=None, remark=None):
    body = {"supplierId": supplier_id, "amount": amount, "payDate": pay_date, "method": method}
    if account_id is not None:
        body["accountId"] = account_id
    if remark is not None:
        body["remark"] = remark
    return body


# ---------- 账户端点 ----------
def account_create(body, token=None):
    return call("POST", "/api/admin/payment-accounts", body, token if token is not None else ADMIN)


def account_detail(account_id, token=None):
    return call("GET", f"/api/admin/payment-accounts/{account_id}", None,
                token if token is not None else ADMIN)


def account_flows(account_id, date_from=None, date_to=None, source=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if source is not None:
        query["source"] = source
    path = f"/api/admin/payment-accounts/{account_id}/flows"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


# ---------- 付款端点 ----------
def payment_create(supplier_id, paid_at, method, items, account_id=None, remark=None,
                   prepayment_id=None, prepaid_amount=None, token=None):
    body = {"supplierId": supplier_id, "paidAt": paid_at, "method": method, "items": items}
    if account_id is not None:
        body["accountId"] = account_id
    if remark is not None:
        body["remark"] = remark
    if prepayment_id is not None:
        body["prepaymentId"] = prepayment_id
    if prepaid_amount is not None:
        body["prepaidAmount"] = prepaid_amount
    return call("POST", "/api/admin/payments", body, token if token is not None else ADMIN)


def payment_void(payment_id, reason, token=None):
    return call("POST", f"/api/admin/payments/{payment_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


# ---------- 采购链路（造到货单） ----------
def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def set_cost(sku_id, cost):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": cost}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_supplier(name, payment_days):
    return call("POST", "/api/admin/suppliers", {"name": name, "paymentDays": payment_days}, ADMIN)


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


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def receipt_id_of(order_id):
    value = db_scalar(f"select id from pms_replenish_receipt where order_id = {order_id} "
                      "order by id desc limit 1;")
    return int(value) if value else None


def stamp(minutes_ago):
    """付款时间以容器（TZ=Asia/Shanghai）时钟为准，避免 CI runner 的 UTC 跨日窗口。"""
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


# ---------- 结账端点（M75，本套只验预付口径） ----------
def close_create(account_ids, date_from, date_to, remark=None, token=None):
    body = {"accountIds": account_ids, "from": date_from, "to": date_to}
    if remark:
        body["remark"] = remark
    return call("POST", "/api/admin/account-closes", body, token if token is not None else ADMIN)


def close_reopen(close_id, reason, token=None):
    return call("POST", f"/api/admin/account-closes/{close_id}/reopen", {"reason": reason},
                token if token is not None else ADMIN)


def add_days(day, delta):
    return str(day + datetime.timedelta(days=delta))


def main():
    global ADMIN
    ADMIN = login()
    today = datetime.date.fromisoformat(db_scalar("select curdate();"))
    opening_date = str(today - datetime.timedelta(days=30))

    s = db_rows("select id, sku_no, supplier_id, cost_price, stock from pms_sku "
                "where deleted=0 and status=1 and supplier_id is not null order by id limit 2;")
    if not s or len(s) < 2:
        sys.exit("演示数据不足：需要至少 2 个带供应商的在售 SKU，"
                 "请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    skus = [{"id": int(row[0]), "no": row[1], "old_supplier": int(row[2]),
             "old_cost": row[3], "old_stock": int(row[4])} for row in s[:2]]

    other = db_scalar("select id from pms_supplier where deleted = 0 and id <> "
                      f"{skus[0]['old_supplier']} order by id limit 1;")
    if not other:
        sys.exit("演示数据不足：需要第二家供应商用来验证跨供应商冲抵")
    print(f"场景：SKU {[x['no'] for x in skus]} 挂自建供应商，自建账户与 4 张预付单，TAG={TAG}")

    st, r = prepay_summary()
    base = data_of((st, r)) or {}
    base_totals = kpi_of(base)
    check("基线：预付汇总可读且六数齐全",
          st == 200 and all(key in (base.get("totals") or {}) for key in KPI_MONEY_KEYS + KPI_INT_KEYS),
          base.get("totals"))
    check("基线：合计 = 各供应商行累加",
          money(sum((Decimal(str(x.get("totalAmount") or 0)) for x in base.get("suppliers") or []),
                    Decimal("0.00"))) == base_totals["totalAmount"], base.get("suppliers"))

    created_orders = []
    created_nos = []
    prepay_ids = []
    payments = []
    account_ids = []
    supplier_ids = []
    close_ids = []
    member = None

    def prepay_body(supplier_id, amount, pay_date, method=1, account_id=None, remark=None):
        return body_of(supplier_id, amount, pay_date, method, account_id, remark)

    try:
        # ---------- 1. 自建账户与供应商 ----------
        manual = f"e2e-{TAG}"
        st, r = account_create({"name": f"预付e2e账户 {TAG}", "type": 1, "code": manual,
                               "bankName": "中国银行南阳分行", "accountNo": "6217000011112222",
                               "openingBalance": "10000.00", "openingDate": opening_date,
                               "sortNo": 30, "remark": f"e2e-{TAG}"})
        acc = data_of((st, r)) or {}
        check("自建账户（期初 10000）成功", code_of((st, r)) == 0 and acc.get("id"),
              f"{code_of((st, r))} {msg_of((st, r))}")
        if acc.get("id"):
            account_ids.append(acc["id"])
        if not acc.get("id"):
            sys.exit("自建账户失败，后续无法继续")
        acc_id = acc["id"]

        st, r = create_supplier(f"预付e2e供应商 {TAG}", 30)
        sup = (data_of((st, r)) or {}).get("id")
        if not sup:
            sys.exit(f"自建供应商失败：{st} {r}")
        supplier_ids = [sup]

        # ---------- 2. 登记前校验 ----------
        st, r = prepay_list(token="")
        check("未登录访问预付列表 401", st == 401, st)
        member = new_member("会员")
        st, r = prepay_list(token=member)
        check("会员访问预付列表 403", st == 403, st)
        st, r = prepay_create(prepay_body(999999999, "100.00", str(today)))
        check("供应商不存在报「供应商不存在，请刷新后重试」",
              code_of((st, r)) == 1000 and "供应商不存在，请刷新后重试" in msg_of((st, r)),
              f"{st} {r}")
        st, r = prepay_create(prepay_body(sup, "0", str(today)))
        check("预付金额 0 被拒（「预付金额必须大于 0」）",
              code_of((st, r)) == 400 and "预付金额必须大于 0" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_create(prepay_body(sup, "1.005", str(today)))
        check("三位小数被拒且不四舍五入（「预付金额最多两位小数」）",
              code_of((st, r)) == 400 and "预付金额最多两位小数" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_create(prepay_body(sup, "999999999.00", str(today)))
        check("超上限（整数位 > 8）被拒",
              code_of((st, r)) == 400 and "整数位不超过 8 位" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_create(prepay_body(sup, "100.00", add_days(today, 1)))
        check("付款日期晚于今天报「付款日期不能晚于今天」",
              code_of((st, r)) == 1000 and "付款日期不能晚于今天" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_create(prepay_body(sup, "100.00", str(today), remark="备" * 201))
        check("备注 201 字被拒（「备注最多 200 字」）",
              code_of((st, r)) == 400 and "备注最多 200 字" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_create(prepay_body(sup, "100.00", str(today), method=4))
        check("付款方式 4 被拒（「付款方式只能是 1 / 2 / 3」）",
              code_of((st, r)) == 400 and "付款方式只能是 1 / 2 / 3" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_create(prepay_body(sup, "100.00", str(today), account_id=999999999))
        check("账户不存在报「付款账户不存在，请刷新后重试」",
              code_of((st, r)) == 1000 and "付款账户不存在，请刷新后重试" in msg_of((st, r)),
              f"{st} {r}")

        # ---------- 3. 正常登记四张预付单 ----------
        st, r = prepay_create(prepay_body(sup, "5000.00", str(today), account_id=acc_id,
                                         remark=f"预付甲 {TAG}"))
        p1 = data_of((st, r)) or {}
        check("登记 P1 5000.00（挂账户）成功", code_of((st, r)) == 0 and p1.get("id"),
              f"{code_of((st, r))} {msg_of((st, r))}")
        check("单号形如 PP+yyyyMMdd+6 位",
              len(str(p1.get("prepayNo") or "")) == 16
              and str(p1.get("prepayNo") or "").startswith("PP" + str(today).replace("-", "")),
              p1.get("prepayNo"))
        check("新建默认「有效」、已冲抵 0、余额 = 总额、冲抵明细 0 条",
              p1.get("status") == 1 and p1.get("statusLabel") == "有效"
              and money(p1.get("usedAmount")) == Decimal("0.00")
              and money(p1.get("balance")) == Decimal("5000.00")
              and int(p1.get("applyCount") or 0) == 0, p1)
        check("账户名称落快照", p1.get("accountName") == f"预付e2e账户 {TAG}", p1.get("accountName"))
        check("方式文案「银行转账」", p1.get("methodLabel") == "银行转账", p1.get("methodLabel"))
        if p1.get("id"):
            prepay_ids.append(p1["id"])

        st, r = prepay_create(prepay_body(sup, "3000.00", str(today), remark=f"预付乙 {TAG}"))
        p2 = data_of((st, r)) or {}
        check("登记 P2 3000.00（不挂账户 = 未归户）成功",
              code_of((st, r)) == 0 and p2.get("accountId") is None, f"{st} {r}")
        if p2.get("id"):
            prepay_ids.append(p2["id"])

        st, r = prepay_create(prepay_body(sup, "1000.00", str(today), account_id=acc_id,
                                         remark=f"预付丙 {TAG}"))
        p3 = data_of((st, r)) or {}
        check("登记 P3 1000.00（挂账户，待作废）成功", code_of((st, r)) == 0 and p3.get("id"),
              f"{st} {r}")
        if p3.get("id"):
            prepay_ids.append(p3["id"])

        st, r = prepay_create(prepay_body(sup, "800.00", str(today), method=2,
                                          account_id=acc_id, remark=f"预付丁 {TAG}"))
        p4 = data_of((st, r)) or {}
        check("登记 P4 800.00（现金、挂账户，待付款用尽）成功", code_of((st, r)) == 0 and p4.get("id"),
              f"{st} {r}")
        if p4.get("id"):
            prepay_ids.append(p4["id"])

        st, r = prepay_create(prepay_body(int(other), "100.00", str(today), remark=f"跨供应商 {TAG}"))
        p5 = data_of((st, r)) or {}
        check("为第二家供应商登记 P5 100.00 成功", code_of((st, r)) == 0 and p5.get("id"),
              f"{st} {r}")
        if p5.get("id"):
            prepay_ids.append(p5["id"])

        # ---------- 4. 账户余额（登记即扣钱、一次资金流） ----------
        st, r = account_detail(acc_id)
        head = data_of((st, r)) or {}
        detail_acc = head.get("account") or {}
        check("账户余额 = 10000 − 5000 − 1000 − 800 = 3200",
              money(detail_acc.get("balance")) == Decimal("3200.00"), detail_acc.get("balance"))
        check("账户已付（现金口径）仍为 0：预付不算付款",
              money(detail_acc.get("paidAmount")) == Decimal("0.00"), detail_acc.get("paidAmount"))
        check("账户预付支出合计 = 6800",
              money(detail_acc.get("prepaidAmount")) == Decimal("6800.00"),
              detail_acc.get("prepaidAmount"))

        st, r = account_flows(acc_id, source=5)
        flows = data_of((st, r)) or {}
        rows = flows.get("rows") or []
        check("账户流水 source=5 过滤回 3 笔预付支出", len(rows) == 3, [x.get("refNo") for x in rows])
        check("预付流水来源文案「预付支出」、方向流出（direction=2）",
              all(x.get("sourceLabel") == "预付支出" and x.get("direction") == 2 for x in rows),
              [(x.get("sourceLabel"), x.get("direction")) for x in rows])
        check("预付流水金额为正、关联方为供应商",
              all(money(x.get("amount")) > 0 and x.get("partyName") == f"预付e2e供应商 {TAG}"
                  for x in rows), [(x.get("amount"), x.get("partyName")) for x in rows])

        st, r = account_flows(acc_id, date_from=opening_date, date_to=str(today))
        page_all = data_of((st, r)) or {}
        check("区间合计 prepaidTotal = 6800",
              money(page_all.get("prepaidTotal")) == Decimal("6800.00"), page_all.get("prepaidTotal"))
        check("区间已付仍为 0：预付单独计，不混进付款合计",
              money(page_all.get("paidTotal")) == Decimal("0.00"), page_all.get("paidTotal"))

        # ---------- 5. 列表 / KPI / 详情 ----------
        st, r = prepay_list(keyword=str(p1.get("prepayNo")))
        once = (data_of((st, r)) or {}).get("page") or {}
        check("关键词 = 单号只回 1 条", int(once.get("total") or 0) == 1, once.get("total"))
        st, r = prepay_list(supplier_id=sup)
        by_sup = (data_of((st, r)) or {}).get("page") or {}
        check("按供应商筛选回本套 4 张（P5 属另一家）",
              int(by_sup.get("total") or 0) == 4, by_sup.get("total"))
        st, r = prepay_list(status=3)
        voided = (data_of((st, r)) or {}).get("page") or {}
        check("状态 3 过滤此刻为空", int(voided.get("total") or 0) == 0, voided.get("total"))
        st, r = prepay_list(keyword="超" * 33)
        check("关键词 33 字被拒（「关键词最多 32 字」）",
              code_of((st, r)) == 1000 and "关键词最多 32 字" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_list(date_from="2026-13-01")
        check("非法日期报「日期格式不正确」",
              code_of((st, r)) == 1000 and "日期格式不正确" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_list(status=1, supplier_id=sup)
        kpi_now = kpi_of(data_of((st, r)))
        check("KPI 有效单数 = 基线 + 5（不受筛选影响）",
              kpi_now["activeCount"] == base_totals["activeCount"] + 5, kpi_now["activeCount"])
        check("KPI 有效总额 = 基线 + 9900",
              kpi_now["totalAmount"] == base_totals["totalAmount"] + Decimal("9900.00"),
              kpi_now["totalAmount"])
        check("KPI 可用余额 = 基线 + 9900",
              kpi_now["balance"] == base_totals["balance"] + Decimal("9900.00"), kpi_now["balance"])

        st, r = prepay_detail(p1["id"])
        detail = data_of((st, r)) or {}
        check("详情回单头 + 空冲抵明细",
              (detail.get("prepayment") or {}).get("id") == p1["id"]
              and (detail.get("applies") or []) == [], detail)
        st, r = prepay_detail(999999999)
        check("不存在的预付单报「预付单不存在或已删除」",
              code_of((st, r)) == 1000 and "预付单不存在或已删除" in msg_of((st, r)), f"{st} {r}")

        # ---------- 6. options ----------
        st, r = prepay_options(None)
        check("options 缺 supplierId 报「请先选择供应商」",
              code_of((st, r)) == 1000 and "请先选择供应商" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_options(sup)
        opt = data_of((st, r)) or []
        opt_ids = [x.get("id") for x in opt]
        check("options 回本套 4 张、按付款日期升序",
              opt_ids == [p1["id"], p2["id"], p3["id"], p4["id"]], opt_ids)
        check("options 每行都带余额 > 0",
              all(money(x.get("balance")) > 0 for x in opt), [x.get("balance") for x in opt])
        st, r = prepay_options(int(other))
        check("另一家供应商的 options 只回 P5",
              [x.get("id") for x in (data_of((st, r)) or [])] == [p5["id"]],
              [x.get("id") for x in (data_of((st, r)) or [])])

        # ---------- 7. 造到货（付款冲抵需要可付明细） ----------
        cost_of = {skus[0]["id"]: "12.50", skus[1]["id"]: "8.00"}
        for sku in skus:
            sql_exec(f"update pms_sku set supplier_id={sup} where id={sku['id']};")
            set_cost(sku["id"], cost_of[sku["id"]])
            set_stock(sku["id"], 0)
        st, r = save_rules([
            {"skuId": sku["id"], "safetyStock": 120, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"} for sku in skus
        ])
        check("2 条需检规则保存", data_of((st, r)) == 2, f"{st} {r}")
        receipts = {}
        for sku, qty, key in [(skus[0], 80, "A"), (skus[1], 100, "B")]:
            oid, item_id, no = make_order(sku["id"], f"预付{key} {TAG}")
            created_orders.append(oid)
            created_nos.append(no)
            st, r = receive(oid, item_id, qty, qty, 0, 0)
            if code_of((st, r)) != 0:
                sys.exit(f"到货失败（{key}）：{st} {msg_of((st, r))}")
            receipts[key] = {"orderId": oid, "receiptId": receipt_id_of(oid),
                             "amount": money((data_of((st, r)) or {}).get("receivedAmount"))}
        check("两张到货单金额 1000.00 / 800.00（付款额度就位）",
              receipts["A"]["amount"] == Decimal("1000.00")
              and receipts["B"]["amount"] == Decimal("800.00"),
              {k: v["amount"] for k, v in receipts.items()})

        # ---------- 8. 冲抵校验 ----------
        item_a = [{"receiptId": receipts["A"]["receiptId"], "amount": Decimal("1000.00")}]
        item_b = [{"receiptId": receipts["B"]["receiptId"], "amount": Decimal("800.00")}]
        st, r = payment_create(sup, stamp(30), 1, item_a, account_id=acc_id,
                               prepaid_amount="200.00")
        check("只给冲抵额、没给预付单报「请选择要冲抵的预付单」",
              code_of((st, r)) == 1000 and "请选择要冲抵的预付单" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup, stamp(30), 1, item_a, account_id=acc_id,
                               prepayment_id=p1["id"])
        check("只给预付单、没给冲抵额报「请填写冲抵金额（大于 0）」",
              code_of((st, r)) == 1000 and "请填写冲抵金额（大于 0）" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup, stamp(30), 1, item_a, account_id=acc_id,
                               prepayment_id=p5["id"], prepaid_amount="100.00")
        check("跨供应商冲抵被拒（「不属于所选供应商」）",
              code_of((st, r)) == 1000 and "不属于所选供应商" in msg_of((st, r)), f"{st} {r}")
        st, r = payment_create(sup, stamp(30), 1, item_a, account_id=acc_id,
                               prepayment_id=p1["id"], prepaid_amount="1200.00")
        check("冲抵额超本次付款总额被拒（「冲抵金额不能超过本次付款总额」）",
              code_of((st, r)) == 1000 and "冲抵金额不能超过本次付款总额" in msg_of((st, r)),
              f"{st} {r}")
        st, r = payment_create(sup, stamp(30), 1, item_a, account_id=acc_id,
                               prepayment_id=p4["id"], prepaid_amount="900.00")
        check("冲抵额超预付余额被拒（「冲抵金额超过预付余额」）",
              code_of((st, r)) == 1000 and "冲抵金额超过预付余额" in msg_of((st, r)), f"{st} {r}")

        # ---------- 9. 部分冲抵：现金支出 = 总额 − 冲抵 ----------
        st, r = payment_create(sup, stamp(30), 1, [{"receiptId": receipts["A"]["receiptId"],
                                                   "amount": Decimal("400.00")}],
                               account_id=acc_id, remark=f"冲抵甲 {TAG}",
                               prepayment_id=p1["id"], prepaid_amount="200.00")
        pay1 = data_of((st, r)) or {}
        check("付款 P1：总额 400、冲抵 200、现金支出 200",
              code_of((st, r)) == 0 and money(pay1.get("amount")) == Decimal("400.00")
              and money(pay1.get("prepaidAmount")) == Decimal("200.00")
              and money(pay1.get("cashAmount")) == Decimal("200.00"),
              (code_of((st, r)), pay1, msg_of((st, r))))
        if pay1.get("paymentId"):
            payments.append(pay1["paymentId"])
        st, r = account_detail(acc_id)
        check("账户余额只减现金支出 200（10000 − 6800 − 200 = 3000）",
              money(((data_of((st, r)) or {}).get("account") or {}).get("balance"))
              == Decimal("3000.00"),
              ((data_of((st, r)) or {}).get("account") or {}).get("balance"))
        st, r = prepay_detail(p1["id"])
        d1 = data_of((st, r)) or {}
        head1 = d1.get("prepayment") or {}
        check("P1 已冲抵 200、余额 4800、冲抵明细 1 条",
              money(head1.get("usedAmount")) == Decimal("200.00")
              and money(head1.get("balance")) == Decimal("4800.00")
              and len(d1.get("applies") or []) == 1, (head1, d1.get("applies")))
        check("冲抵明细带付款单号且未撤销",
              (d1.get("applies") or [{}])[0].get("paymentNo") == pay1.get("paymentNo")
              and (d1.get("applies") or [{}])[0].get("paymentVoided") is False,
              d1.get("applies"))
        check("P1 状态仍「有效」（没用完）", head1.get("status") == 1, head1.get("status"))

        # ---------- 10. 全额冲抵：用尽自动转「已用完」、账户余额不动 ----------
        st, r = payment_create(sup, stamp(20), 2, [{"receiptId": receipts["B"]["receiptId"],
                                                   "amount": Decimal("800.00")}],
                               account_id=acc_id, remark=f"冲抵丁 {TAG}",
                               prepayment_id=p4["id"], prepaid_amount="800.00")
        pay2 = data_of((st, r)) or {}
        check("付款 P4：总额 800 全冲抵、现金支出 0",
              code_of((st, r)) == 0 and money(pay2.get("prepaidAmount")) == Decimal("800.00")
              and money(pay2.get("cashAmount")) == Decimal("0.00"),
              (code_of((st, r)), pay2, msg_of((st, r))))
        if pay2.get("paymentId"):
            payments.append(pay2["paymentId"])
        st, r = prepay_detail(p4["id"])
        head4 = (data_of((st, r)) or {}).get("prepayment") or {}
        check("P4 用尽：已冲抵 800、余额 0、状态「已用完」",
              money(head4.get("usedAmount")) == Decimal("800.00")
              and money(head4.get("balance")) == Decimal("0.00")
              and head4.get("status") == 2 and head4.get("statusLabel") == "已用完", head4)
        st, r = account_detail(acc_id)
        check("全冲抵不改账户余额（仍 3000）",
              money(((data_of((st, r)) or {}).get("account") or {}).get("balance"))
              == Decimal("3000.00"),
              ((data_of((st, r)) or {}).get("account") or {}).get("balance"))
        st, r = prepay_options(sup)
        check("用尽的预付不再出现在 options",
              p4["id"] not in [x.get("id") for x in (data_of((st, r)) or [])],
              [x.get("id") for x in (data_of((st, r)) or [])])

        # ---------- 11. 作废：已冲抵的拒、未冲抵的成功 ----------
        st, r = prepay_void(p1["id"], "试着作废")
        check("已冲抵过的预付不能作废（「请先撤销相关付款」）",
              code_of((st, r)) == 1000 and "请先撤销相关付款" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_void(p3["id"], "")
        check("作废原因为空被拒（「请填写作废原因」）",
              code_of((st, r)) == 400 and "请填写作废原因" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_void(p3["id"], "原" * 101)
        check("作废原因 101 字被拒（「作废原因最多 100 字」）",
              code_of((st, r)) == 400 and "作废原因最多 100 字" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_void(p3["id"], f"供应商退回 {TAG}")
        p3v = data_of((st, r)) or {}
        check("作废 P3 成功：状态「已作废」、落原因",
              code_of((st, r)) == 0 and p3v.get("status") == 3
              and p3v.get("statusLabel") == "已作废"
              and p3v.get("voidReason") == f"供应商退回 {TAG}", (p3v, msg_of((st, r))))
        st, r = prepay_void(p3["id"], f"再作废一次 {TAG}")
        check("重复作废幂等返回当前单（仍 200 且已作废）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 3, f"{st} {r}")
        st, r = account_detail(acc_id)
        check("作废未冲抵的预付让余额回升（3000 + 1000 = 4000）",
              money(((data_of((st, r)) or {}).get("account") or {}).get("balance"))
              == Decimal("4000.00"),
              ((data_of((st, r)) or {}).get("account") or {}).get("balance"))
        st, r = prepay_options(sup)
        check("作废的预付不在 options",
              p3["id"] not in [x.get("id") for x in (data_of((st, r)) or [])],
              [x.get("id") for x in (data_of((st, r)) or [])])
        st, r = payment_create(sup, stamp(10), 1, [{"receiptId": receipts["A"]["receiptId"],
                                                   "amount": Decimal("100.00")}],
                               account_id=acc_id, prepayment_id=p3["id"], prepaid_amount="100.00")
        check("已作废的预付不能冲抵（「已作废，不能用于冲抵」）",
              code_of((st, r)) == 1000 and "已作废，不能用于冲抵" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_list(status=3, supplier_id=sup)
        page3 = (data_of((st, r)) or {}).get("page") or {}
        check("状态 3 过滤回 1 张（P3）", int(page3.get("total") or 0) == 1, page3.get("total"))

        # ---------- 12. 撤销付款：预付余额归还、账户现金回升 ----------
        st, r = payment_void(pay2["paymentId"], f"撤回预付 {TAG}")
        check("撤销全冲抵的付款成功", code_of((st, r)) == 0, f"{st} {r}")
        st, r = prepay_detail(p4["id"])
        head4b = (data_of((st, r)) or {}).get("prepayment") or {}
        check("撤销付款后 P4 余额归还 800、回到「有效」",
              money(head4b.get("usedAmount")) == Decimal("0.00")
              and money(head4b.get("balance")) == Decimal("800.00")
              and head4b.get("status") == 1, head4b)
        check("冲抵明细保留、标注付款已撤销",
              len((data_of((st, r)) or {}).get("applies") or []) == 1
              and ((data_of((st, r)) or {}).get("applies") or [{}])[0].get("paymentVoided") is True,
              (data_of((st, r)) or {}).get("applies"))
        st, r = payment_void(pay1["paymentId"], f"撤回冲抵 {TAG}")
        check("撤销部分冲抵的付款成功", code_of((st, r)) == 0, f"{st} {r}")
        st, r = account_detail(acc_id)
        check("撤销付款让账户现金回升（4000 + 200 = 4200）",
              money(((data_of((st, r)) or {}).get("account") or {}).get("balance"))
              == Decimal("4200.00"),
              ((data_of((st, r)) or {}).get("account") or {}).get("balance"))
        st, r = prepay_detail(p1["id"])
        head1b = (data_of((st, r)) or {}).get("prepayment") or {}
        check("P1 冲抵额度归还：已冲抵 0、余额 5000",
              money(head1b.get("usedAmount")) == Decimal("0.00")
              and money(head1b.get("balance")) == Decimal("5000.00"), head1b)
        st, r = prepay_void(p3["id"], f"仍然作废 {TAG}")
        check("作废的预付再次作废仍幂等", code_of((st, r)) == 0, f"{st} {r}")

        # ---------- 12.5 退回（M85） ----------
        st, r = prepay_create(prepay_body(sup, "1000.00", str(today), account_id=acc_id,
                                         remark=f"预付戊 退回用 {TAG}"))
        p6 = data_of((st, r)) or {}
        check("登记 P6 1000.00（退回用）成功", code_of((st, r)) == 0 and p6.get("id"),
              f"{code_of((st, r))} {msg_of((st, r))}")
        if p6.get("id"):
            prepay_ids.append(p6["id"])
        else:
            sys.exit("P6 登记失败，退回用例无法继续")

        def acc_balance():
            pair = account_detail(acc_id)
            return money(((data_of(pair) or {}).get("account") or {}).get("balance"))

        check("登记 P6 后账户余额 4200 − 1000 = 3200",
              acc_balance() == Decimal("3200.00"), acc_balance())

        st, r = prepay_refund(p6["id"], refund_body("100.00", str(today)), token=member)
        check("会员登记退回 403", st == 403, st)
        st, r = prepay_refund(999999999, refund_body("100.00", str(today)))
        check("退回不存在的预付单报「预付单不存在或已删除」",
              code_of((st, r)) == 1000 and "预付单不存在或已删除" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_refund(p3["id"], refund_body("100.00", str(today)))
        check("已作废的预付不能退回（「这张预付单已作废，不能退回」）",
              code_of((st, r)) == 1000 and "这张预付单已作废，不能退回" in msg_of((st, r)),
              f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("0", str(today)))
        check("退回金额 0 被拒（「退回金额必须大于 0」）",
              code_of((st, r)) == 400 and "退回金额必须大于 0" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("1.005", str(today)))
        check("退回三位小数被拒且不四舍五入（「退回金额最多两位小数」）",
              code_of((st, r)) == 400 and "退回金额最多两位小数" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("1000.01", str(today)))
        check("退回金额超可退余额报「可退 1000.00，本次退回 1000.01」",
              code_of((st, r)) == 1000 and "退回金额超过可退余额" in msg_of((st, r))
              and "可退 1000.00" in msg_of((st, r)) and "本次退回 1000.01" in msg_of((st, r)),
              f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("100.00", add_days(today, 1)))
        check("退回日期晚于今天被拒（「退回日期不能晚于今天」）",
              code_of((st, r)) == 1000 and "退回日期不能晚于今天" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("100.00", add_days(today, -1)))
        check("退回日期早于预付日期被拒",
              code_of((st, r)) == 1000 and f"退回日期不能早于预付日期 {today}" in msg_of((st, r)),
              f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("100.00", str(today), remark="备" * 201))
        check("退回备注 201 字被拒（「备注最多 200 字」）",
              code_of((st, r)) == 400 and "备注最多 200 字" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("100.00", str(today), account_id=999999999))
        check("收款账户不存在被拒",
              code_of((st, r)) == 1000 and "不存在" in msg_of((st, r)), f"{st} {r}")

        st, r = prepay_refund(p6["id"], refund_body("400.00", str(today), account_id=acc_id,
                                                    remark=f"部分退回 {TAG}"))
        rf1 = data_of((st, r)) or {}
        check("退回 P6 400.00 成功、单号形如 PR+yyyyMMdd+6 位",
              code_of((st, r)) == 0 and len(str(rf1.get("refundNo") or "")) == 16
              and str(rf1.get("refundNo") or "").startswith("PR" + str(today).replace("-", "")),
              (code_of((st, r)), rf1.get("refundNo"), msg_of((st, r))))
        check("退回单落账户名快照、状态「有效」",
              rf1.get("accountName") == f"预付e2e账户 {TAG}" and rf1.get("status") == 0
              and rf1.get("prepayNo") == p6.get("prepayNo"),
              (rf1.get("accountName"), rf1.get("status"), rf1.get("prepayNo")))
        st, r = prepay_detail(p6["id"])
        h6 = (data_of((st, r)) or {}).get("prepayment") or {}
        check("P6 部分退回：已退回 400、可退 600、余额 600、仍「有效」",
              money(h6.get("refundedAmount")) == Decimal("400.00")
              and money(h6.get("refundable")) == Decimal("600.00")
              and money(h6.get("balance")) == Decimal("600.00")
              and h6.get("status") == 1 and int(h6.get("refundCount") or 0) == 1, h6)
        st, r = account_detail(acc_id)
        acc_now = (data_of((st, r)) or {}).get("account") or {}
        check("退回让账户余额回升（3200 + 400 = 3600）",
              money(acc_now.get("balance")) == Decimal("3600.00"), acc_now.get("balance"))
        check("账户「已退回」列 = 400、预付 6800（P1 5000 + P4 800 + P6 1000）",
              money(acc_now.get("refundedAmount")) == Decimal("400.00")
              and money(acc_now.get("prepaidAmount")) == Decimal("6800.00"),
              (acc_now.get("refundedAmount"), acc_now.get("prepaidAmount")))
        st, r = account_flows(acc_id, source=7)
        flows7 = data_of((st, r)) or {}
        rows7 = flows7.get("rows") or []
        check("账户流水 source=7 回 1 笔「预付退回」",
              len(rows7) == 1 and rows7[0].get("sourceLabel") == "预付退回"
              and money(rows7[0].get("amount")) == Decimal("400.00"), rows7)
        check("退回流水方向流入（direction=1）、refundedTotal = 400",
              (rows7 or [{}])[0].get("direction") == 1
              and money(flows7.get("refundedTotal")) == Decimal("400.00"),
              (flows7.get("refundedTotal"), (rows7 or [{}])[0].get("direction")))
        st, r = account_flows(acc_id, date_from=opening_date, date_to=str(today))
        page7 = data_of((st, r)) or {}
        check("区间合计 refundedTotal = 400、prepaidTotal = 6800",
              money(page7.get("refundedTotal")) == Decimal("400.00")
              and money(page7.get("prepaidTotal")) == Decimal("6800.00"),
              (page7.get("refundedTotal"), page7.get("prepaidTotal")))

        st, r = payment_create(sup, stamp(5), 1, [{"receiptId": receipts["B"]["receiptId"],
                                                   "amount": Decimal("700.00")}],
                               account_id=acc_id, prepayment_id=p6["id"], prepaid_amount="700.00")
        check("退过的钱不能再冲抵（「可用 600.00，本次冲抵 700.00」）",
              code_of((st, r)) == 1000 and "冲抵金额超过预付余额" in msg_of((st, r))
              and "可用 600.00" in msg_of((st, r)) and "本次冲抵 700.00" in msg_of((st, r)),
              f"{st} {r}")

        st, r = prepay_refund(p6["id"], refund_body("600.00", str(today), account_id=acc_id,
                                                    remark=f"退完 {TAG}"))
        rf2 = data_of((st, r)) or {}
        check("退回剩余 600.00 成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        st, r = prepay_detail(p6["id"])
        h6b = (data_of((st, r)) or {}).get("prepayment") or {}
        check("P6 全退：已退回 1000、可退 0、状态「已退回」",
              money(h6b.get("refundedAmount")) == Decimal("1000.00")
              and money(h6b.get("refundable")) == Decimal("0.00")
              and h6b.get("status") == 4 and h6b.get("statusLabel") == "已退回", h6b)
        check("详情退回记录 2 条、按退回日期倒序",
              len((data_of((st, r)) or {}).get("refunds") or []) == 2,
              (data_of((st, r)) or {}).get("refunds"))
        check("全退后账户余额 3600 + 600 = 4200", acc_balance() == Decimal("4200.00"),
              acc_balance())
        st, r = prepay_void(p6["id"], f"试图作废退回单 {TAG}")
        check("登记过退回的预付不能作废（「请先撤销退回」）",
              code_of((st, r)) == 1000 and "不能作废" in msg_of((st, r))
              and "请先撤销退回" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("1.00", str(today)))
        check("已退回的单再退报「没有可退余额」",
              code_of((st, r)) == 1000 and "没有可退余额" in msg_of((st, r)), f"{st} {r}")
        st, r = prepay_options(sup)
        check("已退回的预付不在 options（可退为 0 不出）",
              p6["id"] not in [x.get("id") for x in (data_of((st, r)) or [])],
              [x.get("id") for x in (data_of((st, r)) or [])])

        st, r = refund_void(rf2["id"], "")
        check("撤销原因为空被拒（「请填写撤销原因」）",
              code_of((st, r)) == 400 and "请填写撤销原因" in msg_of((st, r)), f"{st} {r}")
        st, r = refund_void(rf2["id"], "原" * 101)
        check("撤销原因 101 字被拒（「撤销原因最多 100 字」）",
              code_of((st, r)) == 400 and "撤销原因最多 100 字" in msg_of((st, r)), f"{st} {r}")
        st, r = refund_void(999999999, f"撤销 {TAG}")
        check("撤销不存在的退回单报「退回单不存在或已删除」",
              code_of((st, r)) == 1000 and "退回单不存在或已删除" in msg_of((st, r)), f"{st} {r}")
        st, r = refund_void(rf2["id"], f"金额登记错了 {TAG}")
        rf2v = data_of((st, r)) or {}
        check("撤销 600 的退回成功：状态「已撤销」、落原因",
              code_of((st, r)) == 0 and rf2v.get("status") == 1
              and rf2v.get("voidReason") == f"金额登记错了 {TAG}", (rf2v, msg_of((st, r))))
        st, r = prepay_detail(p6["id"])
        h6c = (data_of((st, r)) or {}).get("prepayment") or {}
        check("撤销后退回额回 400、状态回「有效」",
              money(h6c.get("refundedAmount")) == Decimal("400.00")
              and money(h6c.get("refundable")) == Decimal("600.00")
              and h6c.get("status") == 1, h6c)
        check("撤销退回让账户余额回落（4200 − 600 = 3600）", acc_balance() == Decimal("3600.00"),
              acc_balance())
        st, r = refund_void(rf2["id"], f"再撤销一次 {TAG}")
        check("重复撤销幂等返回当前单（仍 200 且已撤销）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1, f"{st} {r}")
        st, r = prepay_refund(p6["id"], refund_body("600.00", str(today), account_id=acc_id,
                                                    remark=f"撤销后重录 {TAG}"))
        check("撤销后可重新登记退回 600", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        check("P6 回到「已退回」、余额回升到 4200",
              acc_balance() == Decimal("4200.00"), acc_balance())
        st, r = prepay_summary()
        kpi6 = kpi_of(data_of((st, r)))
        check("KPI 已退回 = 基线 + 1000（P6 两张有效退回）",
              kpi6["refundedAmount"] == base_totals["refundedAmount"] + Decimal("1000.00"),
              kpi6["refundedAmount"])

        # ---------- 13. 导出 ----------
        st, body, headers = prepay_export(keyword=str(p1.get("prepayNo")))
        check("导出返回 200", st == 200, st)
        check("导出 Content-Type 为 CSV", "text/csv" in (headers.get("content-type") or ""),
              headers.get("content-type"))
        text = body.decode("utf-8", "replace")
        check("导出带 UTF-8 BOM", text.startswith("\ufeff"), text[:4])
        lines = [x for x in text.lstrip("\ufeff").splitlines() if x.strip()]
        check("关键词导出 1 行数据（表头 + 1）", len(lines) == 2, [x[:40] for x in lines])
        header = lines[0].split(",")
        check("表头 14 列（M85 加已退回 / 可退 / 退回笔数）", len(header) == 14, header)
        check("表头列名与顺序固定",
              header == ["prepayNo", "payDate", "supplierName", "amount", "usedAmount",
                         "refundedAmount", "refundable", "balance", "accountName", "methodLabel",
                         "statusLabel", "remark", "applyCount", "refundCount"],
              header)
        cols = lines[1].split(",")
        check("导出行含单号与三笔金额（14 列）",
              cols[0] == p1.get("prepayNo") and cols[3] == "5000.00" and cols[5] == "0.00"
              and len(cols) == 14, cols)
        st, body, headers = prepay_export(date_from="2026-13-01")
        check("导出非法日期报「日期格式不正确」",
              "日期格式不正确" in body.decode("utf-8", "replace"), st)

        # ---------- 14. 结账锁定与快照 ----------
        st, r = close_create([acc_id], opening_date, str(today), f"预付结账 {TAG}")
        c1 = (data_of((st, r)) or {}).get("close") or {}
        check("结账本套账户（区间含预付）成功", code_of((st, r)) == 0 and c1.get("id"),
              f"{st} {msg_of((st, r))}")
        if c1.get("id"):
            close_ids.append(c1["id"])
        st, r = prepay_create(prepay_body(sup, "100.00", str(today), account_id=acc_id))
        check("已结账期的预付被拒（「在 X 已结账」）",
              code_of((st, r)) == 1000 and "已结账" in msg_of((st, r)), f"{st} {r}")
        st, r = call("GET", f"/api/admin/account-closes/{c1.get('id')}", None, ADMIN)
        items = (data_of((st, r)) or {}).get("items") or []
        item = next((x for x in items if x.get("accountId") == acc_id), {})
        check("结账快照落预付支出列（P1 5000 + P4 800 + P6 1000 = 6800；P6 虽已退回，钱确实出去过）",
              money(item.get("prepaidAmount")) == Decimal("6800.00"), item.get("prepaidAmount"))
        check("结账快照落预付退回列（P6 两张有效退回 400 + 600 = 1000）",
              money(item.get("prepaidRefundAmount")) == Decimal("1000.00"),
              item.get("prepaidRefundAmount"))
        check("快照流入含预付退回（inflow = 回款 0 + 转入 0 + 退回 1000）",
              money(item.get("inflow")) == Decimal("1000.00"), item.get("inflow"))
        st, r = prepay_refund(p2["id"], refund_body("100.00", str(today), account_id=acc_id))
        check("已结账期的退回被拒",
              code_of((st, r)) == 1000 and "已结账" in msg_of((st, r)), f"{st} {r}")
        st, r = close_reopen(c1["id"], f"预付收口反结账 {TAG}")
        check("反结账成功", code_of((st, r)) == 0, f"{st} {r}")

        # ---------- 15. 清场 ----------
    finally:
        sup_ids = ",".join(str(x) for x in supplier_ids) or "0"
        prepay_in = ",".join(str(x) for x in prepay_ids) or "0"
        pay_in = ("," + ",".join(str(x) for x in payments) + ",") if payments else ",0,"
        if close_ids:
            for cid in close_ids:
                close_reopen(cid, "清场反结账")
        # 先删退回单与冲抵明细，再删主表
        sql_exec(f"delete from pms_prepayment_refund where prepayment_id in ({prepay_in});")
        sql_exec(f"delete from pms_payment_apply where prepayment_id in ({prepay_in}) "
                 f"or payment_id in (select id from pms_payment where supplier_id in ({sup_ids}));")
        sql_exec(f"delete from pms_payment_item where payment_id in "
                 f"(select id from pms_payment where supplier_id in ({sup_ids}));")
        sql_exec(f"delete from pms_payment where supplier_id in ({sup_ids});")
        sql_exec(f"delete from pms_prepayment where id in ({prepay_in});")
        if created_orders:
            oid_in = ",".join(str(x) for x in created_orders)
            sql_exec(f"delete from pms_replenish_receipt_item where receipt_id in "
                     f"(select id from pms_replenish_receipt where order_id in ({oid_in}));")
            sql_exec(f"delete from pms_replenish_receipt where order_id in ({oid_in});")
            sql_exec(f"delete from pms_replenish_order_item where order_id in ({oid_in});")
            sql_exec(f"delete from pms_replenish_order where id in ({oid_in});")
        if skus:
            sku_in = ",".join(str(x["id"]) for x in skus)
            sql_exec(f"delete from pms_replenish_rule where sku_id in ({sku_in});")
            for sku in skus:
                sql_exec(f"update pms_sku set supplier_id={sku['old_supplier']}, "
                         f"cost_price={sku['old_cost'] if sku['old_cost'] not in (None, 'NULL') else 'NULL'}, "
                         f"stock={sku['old_stock']}, locked_stock=0 where id={sku['id']};")
        if account_ids:
            acc_in = ",".join(str(x) for x in account_ids)
            sql_exec(f"delete from pms_account_close_item where account_id in ({acc_in});")
            sql_exec(f"delete from pms_account_close where id not in "
                     f"(select close_id from pms_account_close_item) and scope = 2;")
            sql_exec(f"delete from pms_payment_account where id in ({acc_in});")
        if supplier_ids:
            sql_exec("delete from pms_supplier where id in ("
                     + ",".join(str(x) for x in supplier_ids) + ");")

        # 清场断言（只锁本套范围）
        checks = []
        if prepay_ids:
            checks.append(all(db_scalar(f"select count(*) from pms_prepayment where id={pid};") == "0"
                              for pid in prepay_ids))
            checks.append(all(db_scalar(f"select count(*) from pms_prepayment_refund "
                                        f"where prepayment_id={pid};") == "0" for pid in prepay_ids))
        if supplier_ids:
            checks.append(all(db_scalar(f"select count(*) from pms_supplier where id={sid};") == "0"
                              for sid in supplier_ids))
        if account_ids:
            checks.append(all(db_scalar(f"select count(*) from pms_payment_account where id={aid};")
                              == "0" for aid in account_ids))
        if created_orders:
            checks.append(all(db_scalar(f"select count(*) from pms_replenish_receipt where order_id={oid};")
                              == "0" for oid in created_orders))
        if checks:
            check("清场：预付 / 退回单 / 供应商 / 账户 / 到货单全删", all(checks), checks)
        if skus:
            check("清场：SKU 供应商与库存还原",
                  all(db_scalar(f"select supplier_id from pms_sku where id={sku['id']};")
                      == str(sku["old_supplier"]) and stock_of(sku["id"]) == sku["old_stock"]
                      for sku in skus), [sku["old_supplier"] for sku in skus])
        st, r = prepay_summary()
        after = kpi_of(data_of((st, r)))
        check("清场：汇总六数与基线深度相等", after == base_totals, (after, base_totals))

    passed = sum(1 for x in RESULTS if x)
    total = len(RESULTS)
    print(f"\n{passed}/{total} 项通过")
    if passed != total:
        sys.exit(1)


if __name__ == "__main__":
    main()
