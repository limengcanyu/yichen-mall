#!/usr/bin/env python3
"""M75 资金日结快照与结账锁定回归（第 51 套，接口层）。

覆盖：
  建单   —— 单号 JS+yyyyMMdd+6 位、区间两端含、不允许未来日期、最长 366 天、
           重叠预检整批拒绝（含部分重叠）、显式账户可含停用但全部停用拒绝、
           账户不存在 / 超 50 个 / 备注超 255 字
  五数   —— 区间首日日初、流入（回款净额 + 转入）、流出（付款 + 费用 + 转出）、
           区间末日日末、五来源分项、区间天数，全部与日记账同一份算式
  锁定   —— 费用新增/编辑/撤销、转账两侧、转账撤销在已结账日期一律被拒，
           文案含账户名 + 日期 + 结账单号；未结账日期照常可记
  快照   —— 快照永不回写：结账后用 SQL 直插一笔区间内费用，closingBalance 不变、
           liveClosing 减少、variance = 快照 − 实时；KPI 最近一期差异同步
  锚点   —— 已结账末日次日的日初 = 快照期末（不随跨期改动漂移），
           因此日记账 endBalance 可以与账户当前余额不等（差额正是差异）
  重开   —— 原因必填 ≤100、只剥最后一期（有更晚批次先拦）、幂等不覆盖原因、
           重开后可再记（费用与转账恢复可写）
  归户   —— 锁不阻断交易：已结账日的回款只 skip 留在「未归户」，不写 account_id
  导出   —— 17 列 CSV + BOM（M85 加 prepaidRefundAmount），一账户一行
  清场   —— 删本套单据/费用/转账/账户、回款归户置空，KPI 深度回基线

口径：
  本套自建 3 个账户（A 银行 / B 现金 / C 停用占位）+ 2 笔真实下单回款 + 4 张费用
  + 2 笔转账，金额全部由本套控制；账户行、KPI、合计一律「与本套开始前的基线做差」
  断言（CI 新库与前序套件都会留数据，绝对值不可依赖）。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh rebuild app     # 需含 V52 两表与端点
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                           # 初始管理员密码（不写入仓库）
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

KPI_MONEY_KEYS = ["latestVariance"]
KPI_INT_KEYS = ["closedCount", "reopenedCount", "latestAccountCount"]


# ---------- 基础 ----------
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
        return e.code, e.read(), {}


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def code_of(pair):
    return (pair[1] or {}).get("code")


def expect_fail(name, pair, keyword):
    st, payload = pair
    ok = code_of(pair) in (400, 1000) and keyword in msg_of(pair)
    check(name, ok, f"{st} {payload}")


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
                 {"phone": phone, "password": "abc123456", "nickname": f"结账{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册结账测试会员失败：{phone} -> {st} {r}")
    return token


def money(value):
    return Decimal("0.00") if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def today():
    return server_today()


def add_days(base, delta):
    return base + datetime.timedelta(days=delta)


def close_kpi(payload):
    totals = (payload or {}).get("totals") or {}
    snapshot = {key: money(totals.get(key)) for key in KPI_MONEY_KEYS}
    snapshot.update({key: int(totals.get(key) or 0) for key in KPI_INT_KEYS})
    snapshot["closedUntil"] = str(totals.get("closedUntil")) if totals.get("closedUntil") else None
    snapshot["latestCloseNo"] = totals.get("latestCloseNo")
    return snapshot


def account_kpi(payload):
    totals = (payload or {}).get("totals") or {}
    keys = ["balanceTotal", "receivedTotal", "unassignedReceived", "shopReceivedTotal",
            "windowReceived", "windowNet", "expenseTotal", "paidTotal"]
    snapshot = {key: money(totals.get(key)) for key in keys}
    snapshot["accountCount"] = int(totals.get("accountCount") or 0)
    return snapshot


def row_of(payload, account_id):
    for row in (payload or {}).get("rows") or []:
        if row.get("id") == account_id:
            return row
    return None


def day_row(journal, target):
    for item in (journal or {}).get("rows") or []:
        if str(item.get("day")) == str(target):
            return item
    return None


# ---------- 结账端点 ----------
def close_list(date_from=None, date_to=None, account_id=None, status=None,
               page_no=None, page_size=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if account_id is not None:
        query["accountId"] = account_id
    if status is not None:
        query["status"] = status
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/account-closes"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def close_create(account_ids, date_from, date_to, remark=None, token=None):
    body = {"accountIds": account_ids, "from": str(date_from), "to": str(date_to)}
    if remark is not None:
        body["remark"] = remark
    return call("POST", "/api/admin/account-closes", body, token if token is not None else ADMIN)


def close_detail(close_id, token=None):
    return call("GET", f"/api/admin/account-closes/{close_id}", None,
                token if token is not None else ADMIN)


def close_reopen(close_id, reason, token=None):
    return call("POST", f"/api/admin/account-closes/{close_id}/reopen", {"reason": reason},
                token if token is not None else ADMIN)


def close_export(close_id, token=None):
    return get_bytes(f"/api/admin/account-closes/{close_id}/export",
                     token if token is not None else ADMIN)


def item_of(detail, account_id):
    for item in (detail or {}).get("items") or []:
        if item.get("accountId") == account_id:
            return item
    return None


# ---------- 账户 / 费用 / 转账端点 ----------
def account_list(days=7, page_size=50, token=None):
    return call("GET", f"/api/admin/payment-accounts?days={days}&pageSize={page_size}", None,
                token if token is not None else ADMIN)


def account_create(body, token=None):
    return call("POST", "/api/admin/payment-accounts", body, token if token is not None else ADMIN)


def account_update(account_id, body, token=None):
    return call("PUT", f"/api/admin/payment-accounts/{account_id}", body,
                token if token is not None else ADMIN)


def account_status(account_id, status, token=None):
    return call("PUT", f"/api/admin/payment-accounts/{account_id}/status", {"status": status},
                token if token is not None else ADMIN)


def account_detail(account_id, token=None):
    return call("GET", f"/api/admin/payment-accounts/{account_id}", None,
                token if token is not None else ADMIN)


def account_journal(account_id, date_from=None, date_to=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    path = f"/api/admin/payment-accounts/{account_id}/journal"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def expense_create(body, token=None):
    return call("POST", "/api/admin/expenses", body, token if token is not None else ADMIN)


def expense_update(expense_id, body, token=None):
    return call("PUT", f"/api/admin/expenses/{expense_id}", body,
                token if token is not None else ADMIN)


def expense_void(expense_id, reason, token=None):
    return call("POST", f"/api/admin/expenses/{expense_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


def expense_body(category, amount, account_id, expense_date, handler="结账员", remark=None):
    body = {"category": category, "amount": str(amount), "accountId": account_id,
            "expenseDate": str(expense_date), "handler": handler}
    if remark is not None:
        body["remark"] = remark
    return body


def transfer_create(from_id, to_id, amount, transfer_date, handler="结账员", remark=None, token=None):
    body = {"fromAccountId": from_id, "toAccountId": to_id, "amount": str(amount),
            "transferDate": str(transfer_date), "handler": handler}
    if remark is not None:
        body["remark"] = remark
    return call("POST", "/api/admin/cash-transfers", body, token if token is not None else ADMIN)


def transfer_void(transfer_id, reason, token=None):
    return call("POST", f"/api/admin/cash-transfers/{transfer_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


# ---------- 回款：真实下单 + mock 支付 ----------
def pick_sku():
    st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=20")
    for spu in (data_of((st, r)) or {}).get("records") or []:
        st, r = call("GET", f"/api/mall/spus/{spu['id']}")
        detail = data_of((st, r)) or {}
        for sku in detail.get("skus") or []:
            if int(sku.get("stock") or 0) >= 2:
                return sku["id"], money(sku.get("price"))
    return None, None


def pay_once(member_token, sku_id):
    st, r = call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, member_token)
    if st != 200:
        sys.exit(f"加购失败：{st} {r}")
    st, r = call("POST", "/api/orders", {"skuIds": [sku_id], "remark": f"结账{TAG}"},
                 token=member_token)
    order_id = (data_of((st, r)) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{st} {r}")
    st, r = call("POST", "/api/payments", {"orderId": order_id, "channel": "mock"},
                 token=member_token)
    pay_no = (data_of((st, r)) or {}).get("payNo")
    if not pay_no:
        sys.exit(f"创建支付单失败：{st} {r}")
    st, r = call("POST", f"/api/payments/{pay_no}/confirm", None, member_token)
    if st != 200:
        sys.exit(f"确认支付失败：{st} {r}")
    st, r = call("GET", f"/api/orders/{order_id}", None, member_token)
    od = data_of((st, r)) or {}
    return {"orderId": order_id, "orderNo": od.get("orderNo"), "payNo": pay_no,
            "amount": money(od.get("payAmount"))}


def clean_leftovers():
    """清掉上一轮中断留下的本套数据（账户名前缀「结账」、备注含 TAG）。

    只按本套自己的命名/标记动手，不碰演示账户与用户数据。
    """
    stale = db_rows(f"select id from pms_payment_account where deleted=0 and name like '结账{TAG}%';") or []
    ids = [row[0] for row in stale if row and row[0]]
    sql_exec(f"delete from pms_account_close_item where close_id in "
             f"(select id from (select id from pms_account_close where remark like '%{TAG}%') t);")
    sql_exec(f"delete from pms_account_close where remark like '%{TAG}%';")
    if ids:
        joined = ",".join(ids)
        sql_exec(f"update oms_pay_record set account_id=null, account_name=null "
                 f"where account_id in ({joined});")
        sql_exec(f"delete from pms_expense where account_id in ({joined});")
        sql_exec(f"delete from pms_cash_transfer where from_account_id in ({joined}) "
                 f"or to_account_id in ({joined});")
        sql_exec(f"delete from pms_payment_account where id in ({joined});")
        print(f"（预清理：上一轮遗留的 {len(ids)} 个本套账户）")
    return ids


def main():
    global ADMIN
    ADMIN = login()
    print(f"== M75 资金日结快照与结账锁定回归（TAG={TAG}）==")
    clean_leftovers()

    opening = add_days(today(), -6)
    last_day = add_days(today(), -1)

    # ---------- 0. 基线 ----------
    base_close, base_kpi = close_list(page_size=50), None
    base_kpi = close_kpi(data_of(base_close))
    base_acc = account_list(days=7, page_size=50)
    base_acc_kpi = account_kpi(data_of(base_acc))
    check("基线：结账列表可读且带 KPI", base_close[0] == 200, str(base_close[1])[:160])
    check("基线：账户列表可读", base_acc[0] == 200 and base_acc_kpi["accountCount"] > 0,
          str(base_acc[1])[:160])

    member = new_member("甲")
    sku_id, _ = pick_sku()
    check("准备：挑到可售 SKU 用于造回款", sku_id is not None, sku_id)

    # ---------- 1. 权限 ----------
    check("未登录访问结账列表 401", close_list(token="")[0] == 401)
    check("未登录新建结账 401",
          call("POST", "/api/admin/account-closes",
               {"from": str(opening), "to": str(last_day)}, None)[0] == 401)
    st, r = call("GET", "/api/admin/account-closes", None, member)
    check("会员令牌访管理端结账 403", st == 403)
    check("未登录访问结账详情 401", close_detail(1, token="")[0] == 401)
    check("未登录导出结账单 401", close_export(1, token="")[0] == 401)

    # ---------- 2. 自建账户 ----------
    body_a = {"name": f"结账{TAG}银行户", "type": 1, "bankName": "招商银行结账支行",
              "openingBalance": "10000.00", "openingDate": str(opening), "sortNo": 881,
              "channelCode": "mock", "remark": f"M75 {TAG}"}
    st, r = account_create(body_a)
    acc_a = (data_of((st, r)) or {}).get("id")
    check("新建账户 A（绑 mock 渠道）", st == 200 and acc_a, str(r)[:160])
    if not acc_a:
        return finish([], None, base_kpi, base_acc_kpi)
    check("A 自动编码形如 AC+4 位", str((data_of((st, r)) or {}).get("code") or "").startswith("AC"),
          (data_of((st, r)) or {}).get("code"))

    body_b = {"name": f"结账{TAG}备用金", "type": 2, "openingBalance": "2000.00",
              "openingDate": str(opening), "sortNo": 882, "remark": f"M75 {TAG}"}
    st, r = account_create(body_b)
    acc_b = (data_of((st, r)) or {}).get("id")
    check("新建账户 B（现金、无渠道）", st == 200 and acc_b, str(r)[:160])

    body_c = {"name": f"结账{TAG}停用户", "type": 2, "openingBalance": "0.00",
              "openingDate": str(opening), "sortNo": 883, "remark": f"M75 {TAG}"}
    st, r = account_create(body_c)
    acc_c = (data_of((st, r)) or {}).get("id")
    check("新建账户 C（用于全部停用校验）", st == 200 and acc_c, str(r)[:160])
    st, r = account_status(acc_c, 2)
    check("停用账户 C", st == 200, str(r)[:160])

    name_a = body_a["name"]
    name_b = body_b["name"]

    # ---------- 3. 造账：回款 / 费用 / 转账（都在结账区间内或今天） ----------
    pay1 = pay_once(member, sku_id)
    p1 = pay1["amount"]
    check("回款 P1：真实下单 + mock 支付成功", p1 > 0, pay1)
    check("回款 P1：归户到 A（今天未结账，应归户）",
          db_scalar(f"select ifnull(account_id, 'null') from oms_pay_record "
                    f"where pay_no='{pay1['payNo']}';") == str(acc_a),
          db_scalar(f"select account_id from oms_pay_record where pay_no='{pay1['payNo']}';"))

    st, r = expense_create(expense_body(1, "1500.00", acc_a, add_days(opening, 3), "李出纳",
                                        f"房租 {TAG}"))
    e1 = data_of((st, r)) or {}
    check("登记费用 E1（区间内 -3 天，1500）", st == 200 and e1.get("id"), str(r)[:160])
    st, r = expense_create(expense_body(2, "300.00", acc_b, add_days(opening, 4), "王出纳",
                                        f"水电 {TAG}"))
    e2 = data_of((st, r)) or {}
    check("登记费用 E2（区间内 -2 天，挂 B，300）", st == 200 and e2.get("id"), str(r)[:160])
    st, r = expense_create(expense_body(5, "100.00", acc_a, today(), "李出纳", f"办公 {TAG}"))
    e3 = data_of((st, r)) or {}
    check("登记费用 E3（今天，挂 A，100）", st == 200 and e3.get("id"), str(r)[:160])

    st, r = transfer_create(acc_a, acc_b, "50.00", add_days(opening, 2), "赵出纳", f"调拨 {TAG}")
    t1 = data_of((st, r)) or {}
    check("登记转账 T1（区间内 -4 天，A→B 50）", st == 200 and t1.get("id"), str(r)[:160])
    check("转账单号 ZZ+8 位日期+6 位",
          str(t1.get("transferNo") or "").startswith("ZZ") and len(str(t1.get("transferNo"))) == 16,
          t1.get("transferNo"))

    st, r = account_detail(acc_a)
    acc_row = ((data_of((st, r)) or {}).get("account")) or {}
    check("A 余额 = 期初 10000 + P1 − 1500 − 50 − 100",
          money(acc_row.get("balance")) == money("8350.00") + p1, acc_row.get("balance"))
    st, r = account_detail(acc_b)
    acc_row_b = ((data_of((st, r)) or {}).get("account")) or {}
    check("B 余额 = 期初 2000 + 50 − 300", money(acc_row_b.get("balance")) == money("1750.00"),
          acc_row_b.get("balance"))
    st, r = account_journal(acc_a, date_from=str(opening), date_to=str(today()))
    pre = data_of((st, r)) or {}
    check("结账前：A 日记账无任何已结账日", st == 200
          and not any(x.get("closed") for x in pre.get("rows") or []), pre.get("closedUntil"))
    check("结账前：A 日记账 closedUntil 为空", pre.get("closedUntil") in (None, ""),
          pre.get("closedUntil"))

    # ---------- 4. 建单校验 ----------
    st, r = close_create([acc_a], today(), add_days(today(), 1))
    expect_fail("结未来的账被拒", (st, r), "不能结未来的账")
    st, r = close_create([acc_a], today(), add_days(today(), -1))
    expect_fail("结账 to 早于 from 被拒", (st, r), "结束日期不能早于开始日期")
    st, r = close_create([acc_a], add_days(today(), -368), add_days(today(), -2))
    expect_fail("结账区间超 366 天被拒", (st, r), "不能超过")
    st, r = call("POST", "/api/admin/account-closes", {"accountIds": [acc_a], "to": str(last_day)},
                 ADMIN)
    expect_fail("缺起始日被拒（DTO）", (st, r), "请选择结账起始日")
    st, r = call("POST", "/api/admin/account-closes", {"accountIds": [acc_a], "from": str(opening)},
                 ADMIN)
    expect_fail("缺截止日被拒（DTO）", (st, r), "请选择结账截止日")
    st, r = close_create([999999], opening, last_day)
    expect_fail("账户不存在被拒", (st, r), "所选账户不存在")
    st, r = close_create([acc_c], opening, last_day)
    expect_fail("所选账户都已停用被拒", (st, r), "所选账户都已停用")
    st, r = close_create(list(range(1, 52)), opening, last_day)
    expect_fail("一次超 50 个账户被拒", (st, r), "一次最多结 50 个账户")
    st, r = close_create([acc_a], opening, last_day, "备" * 256)
    expect_fail("备注超 255 字被拒", (st, r), "备注最多 255 字")

    # ---------- 5. 建批 1（A + B，[opening, 昨天]） ----------
    st, r = close_create([acc_a, acc_b], opening, last_day, f"12 月账 {TAG}")
    close1 = data_of((st, r)) or {}
    c1 = close1.get("close") or {}
    check("创建结账批次 1 成功", st == 200 and c1.get("id"), str(r)[:160])
    if not c1:
        return finish([acc_a, acc_b, acc_c], None, base_kpi, base_acc_kpi)
    check("结账单号 JS+8 位日期+6 位",
          str(c1.get("closeNo") or "").startswith("JS") and len(str(c1.get("closeNo"))) == 16,
          c1.get("closeNo"))
    check("单号日期段 = 今天", str(c1.get("closeNo"))[2:10] == today().strftime("%Y%m%d"),
          c1.get("closeNo"))
    check("区间两端按原样落库", str(c1.get("periodFrom")) == str(opening)
          and str(c1.get("periodTo")) == str(last_day), f"{c1.get('periodFrom')}~{c1.get('periodTo')}")
    check("显式指定账户 → scope 1 指定账户", c1.get("scope") == 1 and c1.get("scopeLabel") == "指定账户",
          f"{c1.get('scope')} / {c1.get('scopeLabel')}")
    check("本批账户数 = 2", c1.get("accountCount") == 2, c1.get("accountCount"))
    check("状态默认已结账", c1.get("status") == 1 and c1.get("statusLabel") == "已结账",
          f"{c1.get('status')} / {c1.get('statusLabel')}")
    check("结账人落登录名", c1.get("createdBy") == ADMIN_USER, c1.get("createdBy"))
    check("结账时间落库", bool(c1.get("createdAt")), c1.get("createdAt"))
    check("备注落库", c1.get("remark") == f"12 月账 {TAG}", c1.get("remark"))
    check("未重开时反结账三列为空",
          c1.get("reopenedBy") in (None, "") and c1.get("reopenReason") in (None, "")
          and c1.get("reopenedAt") in (None, ""), c1)

    # ---------- 6. 五数快照 ----------
    items1 = close1.get("items") or []
    check("批次详情逐账户 2 行", len(items1) == 2, [x.get("accountId") for x in items1])
    item_a = item_of(close1, acc_a) or {}
    item_b = item_of(close1, acc_b) or {}
    check("快照 A：账户编码与名称", str(item_a.get("accountCode") or "").startswith("AC")
          and item_a.get("accountName") == name_a, f"{item_a.get('accountCode')} {item_a.get('accountName')}")
    check("快照 A：区间首日日初 = 10000", money(item_a.get("openingBalance")) == money("10000.00"),
          item_a.get("openingBalance"))
    check("快照 A：区间流入 = 0（回款在区间外）", money(item_a.get("inflow")) == money("0.00"),
          item_a.get("inflow"))
    check("快照 A：区间流出 = 1500 费用 + 50 转出", money(item_a.get("outflow")) == money("1550.00"),
          item_a.get("outflow"))
    check("快照 A：区间末日日末 = 8450", money(item_a.get("closingBalance")) == money("8450.00"),
          item_a.get("closingBalance"))
    check("快照 A：五来源分项（付款 0 / 回款 0 / 费用 1500 / 转入 0 / 转出 50）",
          money(item_a.get("paidAmount")) == money("0.00")
          and money(item_a.get("receivedAmount")) == money("0.00")
          and money(item_a.get("expenseAmount")) == money("1500.00")
          and money(item_a.get("transferIn")) == money("0.00")
          and money(item_a.get("transferOut")) == money("50.00"),
          {k: item_a.get(k) for k in ("paidAmount", "receivedAmount", "expenseAmount",
                                      "transferIn", "transferOut")})
    check("快照 A：区间天数 6（含两端）", item_a.get("dayCount") == 6, item_a.get("dayCount"))
    check("快照 A：快照期末 = 实时期末（无跨期改动）",
          money(item_a.get("liveClosing")) == money("8450.00")
          and money(item_a.get("variance")) == money("0.00"),
          f"{item_a.get('liveClosing')} / {item_a.get('variance')}")
    check("快照 B：日初 2000 / 流入 50 / 流出 300 / 期末 1750",
          money(item_b.get("openingBalance")) == money("2000.00")
          and money(item_b.get("inflow")) == money("50.00")
          and money(item_b.get("outflow")) == money("300.00")
          and money(item_b.get("closingBalance")) == money("1750.00"),
          [item_b.get(k) for k in ("openingBalance", "inflow", "outflow", "closingBalance")])
    check("快照 B：分项（转入 50 / 费用 300）",
          money(item_b.get("transferIn")) == money("50.00")
          and money(item_b.get("expenseAmount")) == money("300.00"), item_b)
    check("快照 B：区间天数 6", item_b.get("dayCount") == 6, item_b.get("dayCount"))

    # ---------- 7. KPI ----------
    st, r = close_list(page_size=50)
    kpi = close_kpi(data_of((st, r)))
    check("KPI 已结账期数 = 基线 + 1", kpi["closedCount"] == base_kpi["closedCount"] + 1, kpi)
    check("KPI 已重开期数不变", kpi["reopenedCount"] == base_kpi["reopenedCount"], kpi)
    check("KPI 已结账覆盖截止日 = 昨天", kpi["closedUntil"] == str(last_day), kpi["closedUntil"])
    check("KPI 最近一期单号 = 批次 1", kpi["latestCloseNo"] == c1.get("closeNo"), kpi)
    check("KPI 最近一期账户数 = 2", kpi["latestAccountCount"] == 2, kpi["latestAccountCount"])
    check("KPI 最近一期差异 = 0", kpi["latestVariance"] == money("0.00"), kpi["latestVariance"])

    st, r = account_list(days=7, page_size=50)
    check("账户列表 A 行带已结账至 = 昨天",
          str((row_of(data_of((st, r)), acc_a) or {}).get("closedUntil")) == str(last_day),
          (row_of(data_of((st, r)), acc_a) or {}).get("closedUntil"))
    check("账户列表 C 行（未结账）已结账至为空",
          (row_of(data_of((st, r)), acc_c) or {}).get("closedUntil") in (None, ""),
          (row_of(data_of((st, r)), acc_c) or {}).get("closedUntil"))

    # ---------- 8. 锁定：手工记账四入口 ----------
    st, r = expense_create(expense_body(1, "10.00", acc_a, add_days(opening, 4)))
    expect_fail("已结账日费用新增被拒（含账户名 + 日期 + 单号）", (st, r),
                f"账户「{name_a}」在 {add_days(opening, 4)} 已结账（结账单 {c1.get('closeNo')}）")
    st, r = expense_create(expense_body(2, "10.00", acc_b, add_days(opening, 4)))
    expect_fail("已结账日费用新增被拒（B 侧同样）", (st, r),
                f"账户「{name_b}」在 {add_days(opening, 4)} 已结账")
    st, r = expense_update(e1["id"], expense_body(1, "1600.00", acc_a, add_days(opening, 3)))
    expect_fail("已结账日费用编辑被拒", (st, r), "已结账")
    st, r = expense_void(e1["id"], "改主意了")
    expect_fail("已结账日费用撤销被拒", (st, r), "已结账")
    st, r = transfer_void(t1["id"], "改主意了")
    expect_fail("已结账日转账撤销被拒", (st, r), "已结账")
    st, r = transfer_create(acc_a, acc_b, "10.00", add_days(opening, 4))
    expect_fail("已结账日转账被拒（转出侧 A）", (st, r), f"账户「{name_a}」在")
    # 同日转账先校验转出侧（两侧同日，转出侧就足以拦下）；转入侧独立覆盖由 AccountLockGuardTest 守
    st, r = transfer_create(acc_b, acc_a, "10.00", add_days(opening, 3))
    expect_fail("已结账日转账被拒（转出侧 B）", (st, r), f"账户「{name_b}」在")
    st, r = transfer_create(acc_a, acc_b, "10.00", today())
    keep = data_of((st, r)) or {}
    check("未结账日期（今天）转账照常可记", st == 200 and keep.get("id"), str(r)[:160])
    if keep.get("id"):
        st, r = transfer_void(keep["id"], "e2e 清场")
        check("未结账日期转账可撤销", st == 200, str(r)[:160])
    st, r = expense_create(expense_body(5, "20.00", acc_a, today()))
    today_exp = data_of((st, r)) or {}
    check("未结账日期（今天）费用照常可记", st == 200 and today_exp.get("id"), str(r)[:160])

    # ---------- 9. 日记账已结账口径 ----------
    st, r = account_journal(acc_a, date_from=str(opening), date_to=str(today()))
    jr = data_of((st, r)) or {}
    rows_j = jr.get("rows") or []
    check("日记账区间 7 行（-6 ~ 今天）", st == 200 and len(rows_j) == 7, len(rows_j))
    check("日记账 closedUntil = 昨天", str(jr.get("closedUntil")) == str(last_day), jr.get("closedUntil"))
    closed_days = [x for x in rows_j if x.get("closed")]
    check("已结账日 6 天全部带 closed 标记", len(closed_days) == 6, len(closed_days))
    d_last = day_row(jr, last_day) or {}
    check("末日（昨天）closed = true", d_last.get("closed") is True, d_last)
    check("末日（昨天）snapshotClosing = 8450",
          money(d_last.get("snapshotClosing")) == money("8450.00"), d_last.get("snapshotClosing"))
    check("末日（昨天）variance = 0", money(d_last.get("variance")) == money("0.00"),
          d_last.get("variance"))
    d_today = day_row(jr, today()) or {}
    check("今天 closed = false（未结今天）", d_today.get("closed") is False, d_today)
    check("今天 snapshotClosing 为空", d_today.get("snapshotClosing") in (None, ""),
          d_today.get("snapshotClosing"))
    check("今天日初 = 已结账末日快照期末（锚点重置）",
          money(d_today.get("opening")) == money("8450.00"), d_today.get("opening"))
    check("区间末（今天）日末 = 8450 + P1 − 100 − 20",
          money(d_today.get("closing")) == money("8330.00") + p1, d_today.get("closing"))
    check("区间期末 = 今天日末（8330 + P1）",
          money(jr.get("endBalance")) == money("8330.00") + p1, jr.get("endBalance"))
    check("区间含已结账末日：快照期末 8450、差异 0（此时尚无跨期改动）",
          money(jr.get("snapshotClosing")) == money("8450.00")
          and money(jr.get("closingVariance")) == money("0.00"),
          f"{jr.get('snapshotClosing')} / {jr.get('closingVariance')}")
    st, r = account_journal(acc_b, date_from=str(opening), date_to=str(last_day))
    jr_b = data_of((st, r)) or {}
    check("B 日记账末日快照 = 1750",
          money((day_row(jr_b, last_day) or {}).get("snapshotClosing")) == money("1750.00"),
          (day_row(jr_b, last_day) or {}).get("snapshotClosing"))

    # ---------- 10. 快照永不回写：直插一笔区间内费用 ----------
    ex_no = f"FXEX{TAG}"
    sql_exec(f"insert into pms_expense (expense_no, category, amount, account_id, account_name, "
             f"expense_date, handler, status, remark, tenant_id, deleted) values "
             f"('{ex_no}', 9, 500.00, {acc_a}, '{name_a}', '{add_days(opening, 4)}', '跨期测试', "
             f"0, 'M75 跨期', 0, 0);")
    check("跨期造数：区间内直插 500 元费用成功",
          db_scalar(f"select count(*) from pms_expense where expense_no='{ex_no}';") == "1")
    st, r = close_detail(c1.get("id"))
    det = data_of((st, r)) or {}
    live_a = item_of(det, acc_a) or {}
    check("快照不回写：closingBalance 仍是 8450",
          money(live_a.get("closingBalance")) == money("8450.00"), live_a.get("closingBalance"))
    check("实时期末重算为 7950（跨期 500 已扣）",
          money(live_a.get("liveClosing")) == money("7950.00"), live_a.get("liveClosing"))
    check("差异 = 快照 − 实时 = +500", money(live_a.get("variance")) == money("500.00"),
          live_a.get("variance"))
    check("B 行差异仍为 0（未跨期改动）",
          money((item_of(det, acc_b) or {}).get("variance")) == money("0.00"),
          (item_of(det, acc_b) or {}).get("variance"))
    st, r = close_list(page_size=50)
    check("KPI 最近一期差异 = +500",
          close_kpi(data_of((st, r)))["latestVariance"] == money("500.00"),
          close_kpi(data_of((st, r)))["latestVariance"])
    st, r = account_journal(acc_a, date_from=str(opening), date_to=str(today()))
    jr2 = data_of((st, r)) or {}
    d_last2 = day_row(jr2, last_day) or {}
    d_today2 = day_row(jr2, today()) or {}
    check("日记账末日快照仍 8450（不回写）",
          money(d_last2.get("snapshotClosing")) == money("8450.00"), d_last2.get("snapshotClosing"))
    check("区间级快照期末与差异同步为 8450 / +500",
          money(jr2.get("snapshotClosing")) == money("8450.00")
          and money(jr2.get("closingVariance")) == money("500.00"),
          f"{jr2.get('snapshotClosing')} / {jr2.get('closingVariance')}")
    check("日记账末日实时日末 7950、差异 +500",
          money(d_last2.get("closing")) == money("7950.00")
          and money(d_last2.get("variance")) == money("500.00"),
          f"{d_last2.get('closing')} / {d_last2.get('variance')}")
    check("日记账今天日初仍 = 快照期末 8450（锚点不受跨期改动影响）",
          money(d_today2.get("opening")) == money("8450.00"), d_today2.get("opening"))
    st, r = account_detail(acc_a)
    acc_live = ((data_of((st, r)) or {}).get("account")) or {}
    check("账户当前余额已扣跨期 500（7850 + P1 − 20）",
          money(acc_live.get("balance")) == money("7830.00") + p1, acc_live.get("balance"))
    check("日记账 endBalance 与账户余额恰好差 500（锚点取舍）",
          money(jr2.get("endBalance")) == money(acc_live.get("balance")) + money("500.00"),
          f"{jr2.get('endBalance')} vs {acc_live.get('balance')}")

    # ---------- 11. 导出 ----------
    st, body, headers = close_export(c1.get("id"))
    check("导出返回 200", st == 200, st)
    check("导出 Content-Type 为 CSV", "text/csv" in (headers.get("content-type") or ""),
          headers.get("content-type"))
    text = body.decode("utf-8", "replace")
    check("导出带 UTF-8 BOM", text.startswith("\ufeff"), text[:4])
    lines = [x for x in text.lstrip("\ufeff").splitlines() if x.strip()]
    check("导出共 3 行（表头 + 2 账户）", len(lines) == 3, [x[:40] for x in lines])
    header = lines[0].split(",")
    check("表头 17 列", len(header) == 17, header)
    check("表头列名与顺序固定（M85 在 prepaidAmount 后加 prepaidRefundAmount）",
          header == ["closeNo", "periodFrom", "periodTo", "accountCode", "accountName",
                     "openingBalance", "inflow", "outflow", "closingBalance",
                     "paidAmount", "receivedAmount", "expenseAmount", "transferIn",
                     "transferOut", "prepaidAmount", "prepaidRefundAmount", "dayCount"], header)
    row_a = next((x for x in lines[1:] if name_a in x), "")
    cols = row_a.split(",")
    check("导出 A 行含单号与区间", cols[:3] == [c1.get("closeNo"), str(opening), str(last_day)], cols[:3])
    check("导出 A 行期末为快照值 8450", len(cols) > 8 and cols[8] == "8450.00", cols)

    # ---------- 12. 重复结账（重叠预检） ----------
    st, r = close_create([acc_a], opening, last_day)
    expect_fail("同区间重复结账被拒（整批）", (st, r), "同一区间不能重复结账")
    st, r = close_create([acc_a], last_day, today())
    expect_fail("部分重叠（末日重叠）同样被拒", (st, r), "同一区间不能重复结账")
    # ---------- 13. 再结今天（批 2，显式含停用账户 C） ----------
    st, r = close_create([acc_a, acc_b, acc_c], today(), today(), f"今日结账 {TAG}")
    close2 = data_of((st, r)) or {}
    c2 = close2.get("close") or {}
    check("创建批次 2（今天，显式含停用账户 C）成功", st == 200 and c2.get("id"), str(r)[:160])
    check("显式账户可含停用（有一个启用就放行）",
          c2.get("accountCount") == 3 and c2.get("scope") == 1, c2)
    check("批次 2 明细 3 行（含停用的 C）", len(close2.get("items") or []) == 3,
          [x.get("accountId") for x in close2.get("items") or []])
    st, r = close_list(page_size=50)
    kpi2 = close_kpi(data_of((st, r)))
    check("KPI 已结账期数 = 基线 + 2", kpi2["closedCount"] == base_kpi["closedCount"] + 2,
          kpi2["closedCount"])
    check("KPI 覆盖截止日推进到今天", kpi2["closedUntil"] == str(today()), kpi2["closedUntil"])
    check("KPI 最近一期差异回到 0（最近一期是今天，无跨期）",
          kpi2["latestVariance"] == money("0.00"), kpi2["latestVariance"])
    check("KPI 最近一期账户数 = 3", kpi2["latestAccountCount"] == 3, kpi2["latestAccountCount"])

    # ---------- 14. 归户 skip：锁不阻断交易 ----------
    pay2 = pay_once(member, sku_id)
    p2 = pay2["amount"]
    check("回款 P2：真实下单 + mock 支付成功", p2 > 0, pay2)
    st, r = transfer_create(acc_a, acc_b, "10.00", today())
    expect_fail("今天已结账后转账被拒（批 2 生效）", (st, r), f"账户「{name_a}」在 {today()} 已结账")
    check("回款 P2：已结账日 → 归户被 skip（account_id 为空）",
          db_scalar(f"select ifnull(account_id, 'null') from oms_pay_record "
                    f"where pay_no='{pay2['payNo']}';") == "null",
          db_scalar(f"select account_id from oms_pay_record where pay_no='{pay2['payNo']}';"))
    st, r = account_list(days=7, page_size=50)
    acc_kpi = account_kpi(data_of((st, r)))
    check("KPI 未归户回款 = 基线 + P2（P1 已归户）",
          acc_kpi["unassignedReceived"] == base_acc_kpi["unassignedReceived"] + p2,
          f"{acc_kpi['unassignedReceived']} vs {base_acc_kpi['unassignedReceived']} + {p2}")
    check("KPI 账户已收 = 基线 + P1（P2 未归户）",
          acc_kpi["receivedTotal"] == base_acc_kpi["receivedTotal"] + p1,
          f"{acc_kpi['receivedTotal']} vs {base_acc_kpi['receivedTotal']} + {p1}")

    # ---------- 15. 反结账 ----------
    st, r = close_reopen(c1.get("id"), "")
    expect_fail("反结账原因必填", (st, r), "请填写反结账原因")
    st, r = close_reopen(c1.get("id"), "原" * 101)
    expect_fail("反结账原因超 100 字被拒", (st, r), "反结账原因最多 100 字")
    st, r = close_reopen(c1.get("id"), "想改一笔")
    expect_fail("有更晚已结账区间时先拦（只剥最后一期）", (st, r), "请先重开更晚的那一期")
    st, r = close_reopen(999999, "不存在")
    expect_fail("反结账不存在的批次报错", (st, r), "结账批次不存在")
    st, r = close_reopen(c2.get("id"), "今天这笔记错了")
    re2 = data_of((st, r)) or {}
    check("重开批次 2 成功", st == 200 and (re2.get("close") or {}).get("status") == 2,
          str(r)[:160])
    check("重开后状态文案 = 已重开", (re2.get("close") or {}).get("statusLabel") == "已重开",
          (re2.get("close") or {}).get("statusLabel"))
    check("重开人落登录名", (re2.get("close") or {}).get("reopenedBy") == ADMIN_USER,
          (re2.get("close") or {}).get("reopenedBy"))
    check("重开时间落库", bool((re2.get("close") or {}).get("reopenedAt")),
          (re2.get("close") or {}).get("reopenedAt"))
    check("重开原因落库", (re2.get("close") or {}).get("reopenReason") == "今天这笔记错了",
          (re2.get("close") or {}).get("reopenReason"))
    check("重开不删明细（快照仍在）", len(re2.get("items") or []) == 3, len(re2.get("items") or []))
    st, r = close_reopen(c2.get("id"), "再点一次")
    check("重复反结账幂等且原因不覆盖",
          st == 200 and (data_of((st, r)) or {}).get("close", {}).get("status") == 2
          and (data_of((st, r)) or {}).get("close", {}).get("reopenReason") == "今天这笔记错了",
          str(r)[:160])

    st, r = close_list(page_size=50)
    kpi3 = close_kpi(data_of((st, r)))
    check("KPI 已重开期数 = 基线 + 1", kpi3["reopenedCount"] == base_kpi["reopenedCount"] + 1, kpi3)
    check("KPI 覆盖截止日回退到昨天（重开今天）", kpi3["closedUntil"] == str(last_day),
          kpi3["closedUntil"])

    st, r = close_reopen(c1.get("id"), "房租金额记错了")
    check("重开批次 1 成功", st == 200
          and (data_of((st, r)) or {}).get("close", {}).get("status") == 2, str(r)[:160])
    st, r = close_list(page_size=50)
    kpi4 = close_kpi(data_of((st, r)))
    check("全部重开后已结账期数回基线", kpi4["closedCount"] == base_kpi["closedCount"], kpi4)
    check("全部重开后覆盖截止日为空", kpi4["closedUntil"] is None, kpi4["closedUntil"])
    check("全部重开后最近一期为空、差异 0",
          kpi4["latestCloseNo"] is None and kpi4["latestVariance"] == money("0.00"), kpi4)

    # ---------- 16. 重开后可再记 ----------
    st, r = expense_create(expense_body(1, "10.00", acc_a, add_days(opening, 4), "李出纳",
                                        f"重开后可记 {TAG}"))
    reopened_exp = data_of((st, r)) or {}
    check("重开后可再记费用（原已结账日）", st == 200 and reopened_exp.get("id"), str(r)[:160])
    st, r = transfer_create(acc_b, acc_a, "10.00", add_days(opening, 3), "赵出纳",
                            f"重开后可转 {TAG}")
    reopened_tf = data_of((st, r)) or {}
    check("重开后可再转账（原已结账日）", st == 200 and reopened_tf.get("id"), str(r)[:160])
    st, r = account_journal(acc_a, date_from=str(opening), date_to=str(today()))
    jr3 = data_of((st, r)) or {}
    check("重开后 A 日记账不再有已结账日",
          not any(x.get("closed") for x in jr3.get("rows") or []), jr3.get("closedUntil"))
    check("重开后 A 日记账 closedUntil 为空", jr3.get("closedUntil") in (None, ""),
          jr3.get("closedUntil"))
    st, r = account_list(days=7, page_size=50)
    check("重开后 A 行已结账至清空",
          (row_of(data_of((st, r)), acc_a) or {}).get("closedUntil") in (None, ""),
          (row_of(data_of((st, r)), acc_a) or {}).get("closedUntil"))

    # ---------- 17. 列表筛选 ----------
    st, r = close_list(status=1, page_size=50)
    mine = {c1.get("closeNo"), c2.get("closeNo")}
    seen = {x.get("closeNo") for x in (data_of((st, r)) or {}).get("rows") or []}
    check("按状态 1 筛不含本套批次（本套全部已重开）", st == 200 and not (mine & seen), seen)
    st, r = close_list(status=2, page_size=50)
    seen2 = {x.get("closeNo") for x in (data_of((st, r)) or {}).get("rows") or []}
    check("按状态 2 筛含本套 2 个批次", st == 200 and mine <= seen2, f"{mine} - {seen2}")
    st, r = close_list(account_id=acc_a, page_size=50)
    check("按账户 A 筛 = 2 行", len((data_of((st, r)) or {}).get("rows") or []) == 2,
          len((data_of((st, r)) or {}).get("rows") or []))
    st, r = close_list(account_id=acc_c, page_size=50)
    check("按停用账户 C 筛 = 1 行（批 2 含它）",
          len((data_of((st, r)) or {}).get("rows") or []) == 1,
          len((data_of((st, r)) or {}).get("rows") or []))
    st, r = close_list(date_from=str(opening), date_to=str(last_day), page_size=50)
    seen3 = {x.get("closeNo") for x in (data_of((st, r)) or {}).get("rows") or []}
    check("按区间筛（与原区间有交集）含本套批 1",
          st == 200 and c1.get("closeNo") in seen3, seen3)
    st, r = close_list(date_from=str(today()), date_to=str(add_days(today(), -1)))
    expect_fail("列表 to 早于 from 被拒", (st, r), "结束日期不能早于开始日期")
    st, r = close_list(date_from="2026-13-01")
    expect_fail("列表非法日期报「日期格式不正确」", (st, r), "日期格式不正确")

    # ---------- 18. 清场 ----------
    return finish([acc_a, acc_b, acc_c],
                  {"pay1": pay1, "pay2": pay2, "exp": [e1, e2, e3, reopened_exp],
                   "transfers": [t1, reopened_tf]},
                  base_kpi, base_acc_kpi)


def finish(account_ids, payload, base_kpi, base_acc_kpi):
    ids = [str(x) for x in account_ids if x]
    joined = ",".join(ids) if ids else "0"

    sql_exec(f"delete from pms_account_close_item where close_id in "
             f"(select id from (select id from pms_account_close where remark like '%{TAG}%') t);")
    sql_exec(f"delete from pms_account_close where remark like '%{TAG}%';")
    sql_exec(f"delete from pms_expense where account_id in ({joined});")
    sql_exec(f"delete from pms_cash_transfer where from_account_id in ({joined}) "
             f"or to_account_id in ({joined});")
    sql_exec(f"update oms_pay_record set account_id=null, account_name=null "
             f"where account_id in ({joined});")
    sql_exec(f"delete from pms_payment_account where id in ({joined});")

    check("清场：本套结账批次已删除",
          db_scalar(f"select count(*) from pms_account_close where remark like '%{TAG}%';") == "0")
    check("清场：本套快照明细已删除",
          db_scalar(f"select count(*) from pms_account_close_item "
                    f"where account_id in ({joined});") == "0")
    check("清场：本套费用行已删除",
          db_scalar(f"select count(*) from pms_expense where account_id in ({joined});") == "0")
    check("清场：本套转账行已删除",
          db_scalar(f"select count(*) from pms_cash_transfer where from_account_id in ({joined}) "
                    f"or to_account_id in ({joined});") == "0")
    check("清场：本套账户已删除",
          db_scalar(f"select count(*) from pms_payment_account where id in ({joined});") == "0")

    if payload:
        for pay in (payload.get("pay1"), payload.get("pay2")):
            if pay:
                check(f"清场：回款 {pay['payNo'][-4:]} 归户已置空",
                      db_scalar(f"select ifnull(account_id, 'null') from oms_pay_record "
                                f"where pay_no='{pay['payNo']}';") == "null", pay)

    after = close_kpi(data_of(close_list(page_size=50)))
    diff = {k: after[k] for k in after if after[k] != base_kpi[k]}
    check("清场：结账 KPI 深度回基线", diff == {}, f"{diff} vs {base_kpi}")

    st, r = account_list(days=7, page_size=50)
    acc_after = account_kpi(data_of((st, r)))
    acc_diff = {k: acc_after[k] - base_acc_kpi[k] for k in acc_after
                if acc_after[k] != base_acc_kpi[k]}
    # 本套造了两笔真实订单回款（订单与支付单不删，钱真实进过账），归户置空后
    # 它们就是「未归户回款」，必然残留这几项各一份；其余各项必须深度回基线。
    amount = Decimal("0.00")
    if payload:
        for pay in (payload.get("pay1"), payload.get("pay2")):
            if pay:
                amount += money(pay["amount"])
    residual = {k: amount for k in ("shopReceivedTotal", "unassignedReceived",
                                    "windowReceived", "windowNet") if amount > 0}
    check("清场：除本套真实回款外账户 KPI 深度回基线", acc_diff == residual,
          f"{acc_diff} vs {residual}")

    total = len(RESULTS)
    passed = sum(1 for x in RESULTS if x)
    print(f"\n===== {passed}/{total} 通过 =====")
    if passed != total:
        sys.exit(1)


if __name__ == "__main__":
    main()
