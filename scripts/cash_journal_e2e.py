#!/usr/bin/env python3
"""M73 资金日记账与收支对账回归（第 49 套，接口层）。

覆盖：
  渠道   —— 只认 mock / wechat / alipay（大小写归一）、同店一渠道一账户、
           清空渠道 = 不接收回款、非法渠道报「收款渠道只能是…」
  归户   —— 支付成功的回款按渠道自动落到启用账户（pay_record.account_id 落库），
           没绑渠道的散在「未归户回款」里、不计入任何账户余额；停用账户不再接收新回款
  费用   —— 单号 FX+yyyyMMdd+6 位、科目只认内置 7 类、金额 >0 且最多两位小数（不四舍五入）、
           账户必须存在且启用、日期不得晚于今天、经办人 ≤32 / 备注 ≤200、
           账户名快照（改账户名不回刷）、已撤销不可编辑、撤销原因必填 ≤100、重复撤销幂等
  余额   —— 四来源现算：balance = 期初 + 回款净额 − 有效付款 − 有效费用；
           撤销费用 / 撤销付款自动回加，账上不存余额列
  流水   —— 三来源合并（1 回款 / 2 付款 / 3 费用）、source 过滤、区间 [from, to+1)、含已撤销行
  日记账 —— 逐日不断档、日初/日末严格累加、区间期初 = 期初日累计、区间期末 = 当前余额、
           区间上限 366 天、to 早于 from 报错、from 早于期初日静默抬到期初日
  清场   —— 撤销并删除本套费用、删自建账户、回款归户置空，KPI 六项与基线深度相等

口径：
  本套自建 2 个账户（含唯一 TAG 名）+ 1 笔真实下单回款 + 2 张费用单，
  金额全部由本套控制，所以账户行、KPI、合计一律「与本套开始前的基线做差」断言
  （CI 新库与前序套件都会留数据，绝对值不可依赖）。

前置：
    ./scripts/dev.sh start && bash scripts/dev.sh rebuild app   # 需含 M73 表与端点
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

KPI_MONEY_KEYS = ["balanceTotal", "paidTotal", "shopPaidTotal", "windowPaid",
                  "receivedTotal", "expenseTotal", "shopReceivedTotal", "unassignedReceived",
                  "windowReceived", "windowExpense", "windowNet"]
KPI_INT_KEYS = ["accountCount", "enabledCount"]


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
                 {"phone": phone, "password": "abc123456", "nickname": f"日记{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册资金日记账测试会员失败：{phone} -> {st} {r}")
    return token


def money(value):
    return Decimal("0.00") if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def day(value):
    return datetime.date.fromisoformat(str(value))


def today():
    """取服务端（MySQL 容器 TZ=Asia/Shanghai）的今天。

    CI runner 是 UTC、容器是 +08，UTC 16:00 之后（北京次日 00:00~08:00）两边差一天，
    用本机 date.today() 造的费用单号日期段会跟接口回显对不上。
    """
    raw = db_scalar("select curdate();")
    return datetime.date.fromisoformat(raw) if raw else datetime.date.today()


def add_days(base, delta):
    return base + datetime.timedelta(days=delta)


def kpi_of(payload):
    totals = (payload or {}).get("totals") or {}
    snapshot = {key: money(totals.get(key)) for key in KPI_MONEY_KEYS}
    snapshot.update({key: int(totals.get(key) or 0) for key in KPI_INT_KEYS})
    return snapshot


def row_of(payload, account_id):
    for row in (payload or {}).get("rows") or []:
        if row.get("id") == account_id:
            return row
    return None


# ---------- 账户端点 ----------
def account_list(days=7, keyword=None, status=None, page_no=None, page_size=None, token=None):
    query = {"days": days}
    if keyword is not None:
        query["keyword"] = keyword
    if status is not None:
        query["status"] = status
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    return call("GET", "/api/admin/payment-accounts?" + urllib.parse.urlencode(query), None,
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


def account_flows(account_id, date_from=None, date_to=None, source=None,
                  page_no=None, page_size=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if source is not None:
        query["source"] = source
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = f"/api/admin/payment-accounts/{account_id}/flows"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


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


# ---------- 费用端点 ----------
def expense_list(date_from=None, date_to=None, keyword=None, category=None, account_id=None,
                 status=None, page_no=None, page_size=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if keyword is not None:
        query["keyword"] = keyword
    if category is not None:
        query["category"] = category
    if account_id is not None:
        query["accountId"] = account_id
    if status is not None:
        query["status"] = status
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/expenses"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def expense_create(body, token=None):
    return call("POST", "/api/admin/expenses", body, token if token is not None else ADMIN)


def expense_update(expense_id, body, token=None):
    return call("PUT", f"/api/admin/expenses/{expense_id}", body, token if token is not None else ADMIN)


def expense_void(expense_id, reason, token=None):
    return call("POST", f"/api/admin/expenses/{expense_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


def expense_detail(expense_id, token=None):
    return call("GET", f"/api/admin/expenses/{expense_id}", None, token if token is not None else ADMIN)


def expense_body(category, amount, account_id, expense_date, handler="张会计", remark=None):
    body = {"category": category, "amount": str(amount), "accountId": account_id,
            "expenseDate": str(expense_date), "handler": handler}
    if remark is not None:
        body["remark"] = remark
    return body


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
    st, r = call("POST", "/api/orders", {"skuIds": [sku_id], "remark": f"日记账{TAG}"},
                 token=member_token)
    order_id = (data_of((st, r)) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{st} {r}")
    st, r = call("POST", "/api/payments", {"orderId": order_id, "channel": "mock"},
                 token=member_token)
    pay = data_of((st, r)) or {}
    pay_no = pay.get("payNo")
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
    """清掉上一轮中断留下的本套账户（命名前缀固定「日记账」）。

    只按本套自己的命名前缀动手，不碰演示账户与用户数据。
    """
    stale = db_rows("select id from pms_payment_account where deleted=0 and name like '日记账%';") or []
    ids = [row[0] for row in stale if row and row[0]]
    if not ids:
        return []
    joined = ",".join(ids)
    sql_exec(f"update oms_pay_record set account_id=null, account_name=null where account_id in ({joined});")
    sql_exec(f"delete from pms_expense where account_id in ({joined});")
    sql_exec(f"delete from pms_payment_account where id in ({joined});")
    print(f"（预清理：上一轮遗留的 {len(ids)} 个本套账户）")
    return ids


def main():
    global ADMIN
    ADMIN = login()
    print(f"== M73 资金日记账与收支对账回归（TAG={TAG}）==")
    clean_leftovers()

    # ---------- 0. 基线基线 ----------
    base_acc = account_list(days=7, page_size=50)
    base_kpi = kpi_of(data_of(base_acc))
    base_exp = (data_of(expense_list(page_size=50)) or {}).get("totals") or {}
    check("基线：账户列表可读", base_acc[0] == 200 and base_kpi["accountCount"] > 0, str(base_acc[1])[:160])
    check("基线：费用列表可读且带区间合计", expense_list()[0] == 200, str(expense_list()[1])[:160])

    member = new_member("甲")
    sku_id, sku_price = pick_sku()
    check("准备：挑到可售 SKU 用于造回款", sku_id is not None, sku_price)

    # ---------- 1. 权限 ----------
    check("未登录访问账户列表 401", account_list(token="")[0] == 401)
    check("未登录访问费用列表 401", expense_list(token="")[0] == 401)
    st, r = call("POST", "/api/admin/expenses", expense_body(1, "1.00", 1, today()), None)
    check("未登录登记费用 401", st == 401)
    st, r = call("GET", "/api/admin/expenses", None, member)
    check("会员令牌访管理端费用 403", st == 403)

    # ---------- 2. 自建账户 + 渠道 ----------
    opening = add_days(today(), -5)
    name_a = f"日记账{TAG}基本户"
    body_a = {"name": name_a, "type": 1, "bankName": "招商银行测试支行",
              "openingBalance": "10000.00", "openingDate": str(opening), "sortNo": 777,
              "remark": f"M73 {TAG}"}
    st, r = account_create(body_a)
    acc_a = (data_of((st, r)) or {}).get("id")
    check("新建自建账户 A（无渠道）", st == 200 and acc_a, str(r)[:160])
    if not acc_a:
        return finish([], None)
    row_a = data_of((st, r)) or {}
    check("新建账户渠道为空 = 不接收回款", row_a.get("channelCode") in (None, ""), row_a.get("channelCode"))
    check("自动编码形如 AC+4 位", str(row_a.get("code") or "").startswith("AC"), row_a.get("code"))

    st, r = account_update(acc_a, dict(body_a, channelCode="MOCK"))
    check("渠道大写 MOCK 归一为 mock", st == 200 and data_of((st, r)).get("channelCode") == "mock",
          str(r)[:160])
    st, r = account_update(acc_a, dict(body_a, channelCode="PAYPAL"))
    expect_fail("非法渠道报错", (st, r), "收款渠道只能是")

    name_b = f"日记账{TAG}备用金"
    body_b = {"name": name_b, "type": 2, "openingBalance": "0.00",
              "openingDate": str(opening), "sortNo": 778, "remark": f"M73 {TAG}"}
    st, r = account_create(dict(body_b, channelCode="mock"))
    expect_fail("同店一渠道一账户：重复绑 mock 被拒", (st, r), "已绑定其它账户")
    st, r = account_create(body_b)
    acc_b = (data_of((st, r)) or {}).get("id")
    check("新建自建账户 B（现金、无渠道）", st == 200 and acc_b, str(r)[:160])

    # 清空渠道再重绑，确认「留空 = 不收回款」
    st, r = account_update(acc_a, dict(body_a, channelCode=""))
    check("清空渠道成功（channelCode 为空）",
          st == 200 and data_of((st, r)).get("channelCode") in (None, ""), str(r)[:160])
    st, r = account_update(acc_b, dict(body_b, channelCode="mock"))
    check("清空后另一账户可绑 mock", st == 200 and data_of((st, r)).get("channelCode") == "mock",
          str(r)[:160])
    st, r = account_update(acc_b, dict(body_b, channelCode=""))
    check("B 解绑回收渠道", st == 200 and data_of((st, r)).get("channelCode") in (None, ""), str(r)[:160])
    st, r = account_update(acc_a, dict(body_a, channelCode="mock"))
    check("A 重新绑定 mock", st == 200 and data_of((st, r)).get("channelCode") == "mock", str(r)[:160])

    # ---------- 3. 回款归户 ----------
    pay = pay_once(member, sku_id)
    amount = pay["amount"]
    check("回款：真实下单 + mock 支付成功", amount > 0, pay)
    check("回款：pay_record.account_id 已归到 A",
          db_scalar(f"select account_id from oms_pay_record where pay_no='{pay['payNo']}';") == str(acc_a),
          db_scalar(f"select account_id,account_name from oms_pay_record where pay_no='{pay['payNo']}';"))
    check("回款：pay_record 落账户名快照",
          db_scalar(f"select account_name from oms_pay_record where pay_no='{pay['payNo']}';") == name_a,
          db_scalar(f"select account_name from oms_pay_record where pay_no='{pay['payNo']}';"))

    detail = data_of(account_detail(acc_a)) or {}
    acc_row = detail.get("account") or {}
    check("账户已收 = 本笔回款净额", money(acc_row.get("receivedAmount")) == amount,
          f"{acc_row.get('receivedAmount')} vs {amount}")
    check("账户余额 = 期初 10000 + 回款", money(acc_row.get("balance")) == money("10000.00") + amount,
          acc_row.get("balance"))

    st, r = account_flows(acc_a, source=1)
    flows_in = (data_of((st, r)) or {}).get("rows") or []
    check("流水 source=1 命中 1 笔回款", st == 200 and len(flows_in) == 1, flows_in)
    if flows_in:
        f0 = flows_in[0]
        check("回款流水：来源 1 回款 / 方向 1 流入", f0.get("source") == 1 and f0.get("direction") == 1, f0)
        check("回款流水：单号 = payNo", f0.get("refNo") == pay["payNo"], f0.get("refNo"))
        check("回款流水：关联方 = 订单号", f0.get("partyName") == pay["orderNo"], f0.get("partyName"))
        check("回款流水：金额 = 实付", money(f0.get("amount")) == amount, f0.get("amount"))
        check("回款流水：分类码为空（渠道在 channel 列）", f0.get("method") in (None, ""), f0.get("method"))
    st, r = account_flows(acc_a, source=2)
    check("流水 source=2 不含回款行", st == 200 and not (data_of((st, r)) or {}).get("rows"),
          data_of((st, r)))
    st, r = account_flows(acc_a, source=3)
    check("流水 source=3 暂不含费用行（尚未登记）", st == 200 and not (data_of((st, r)) or {}).get("rows"),
          data_of((st, r)))

    acc_list = data_of(account_list(days=7, page_size=50)) or {}
    kpi = kpi_of(acc_list)
    check("KPI：账户已收 = 基线 + 本笔", kpi["receivedTotal"] == base_kpi["receivedTotal"] + amount,
          f"{kpi['receivedTotal']} vs {base_kpi['receivedTotal']} + {amount}")
    check("KPI：未归户回款不因归户而变（历史 mock 支付仍散着）",
          kpi["unassignedReceived"] == base_kpi["unassignedReceived"], kpi["unassignedReceived"])
    check("KPI：账户数 = 基线 + 2", kpi["accountCount"] == base_kpi["accountCount"] + 2, kpi["accountCount"])

    # ---------- 4. 费用：登记与校验 ----------
    e1_date = add_days(today(), -1)
    st, r = expense_create(expense_body(1, "1234.56", acc_a, e1_date, "李出纳", "12月房租"))
    e1 = data_of((st, r)) or {}
    check("登记费用 E1 成功", st == 200 and e1.get("id"), str(r)[:160])
    if not e1:
        return finish([acc_a, acc_b], base_kpi)
    check("费用单号 FX+8 位日期+6 位", str(e1.get("expenseNo") or "").startswith("FX")
          and len(str(e1.get("expenseNo"))) == 16, e1.get("expenseNo"))
    check("费用单号日期段 = 今天", str(e1.get("expenseNo"))[2:10] == today().strftime("%Y%m%d"),
          e1.get("expenseNo"))
    check("费用科目文案 = 房租", e1.get("categoryLabel") == "房租", e1.get("categoryLabel"))
    check("费用状态默认有效", e1.get("status") == 0 and e1.get("statusLabel") == "有效", e1.get("status"))
    check("费用落账户名快照", e1.get("accountName") == name_a, e1.get("accountName"))
    check("费用金额两位小数", str(e1.get("amount")) in ("1234.56", "1234.5600"), e1.get("amount"))

    st, r = expense_create(expense_body(2, "2000.00", acc_a, today(), "李出纳", "12月水电"))
    e2 = data_of((st, r)) or {}
    check("登记费用 E2（水电）成功", st == 200 and e2.get("id"), str(r)[:160])

    st, r = expense_create(expense_body(1, "0", acc_a, today()))
    expect_fail("金额 0 被拒（DTO）", (st, r), "支出金额必须大于 0")
    st, r = expense_create(expense_body(1, "-1.00", acc_a, today()))
    expect_fail("金额负数被拒（DTO）", (st, r), "支出金额必须大于 0")
    st, r = expense_create(expense_body(1, "1.234", acc_a, today()))
    expect_fail("金额三位小数被拒（不四舍五入）", (st, r), "最多两位小数")
    st, r = expense_create(expense_body(7, "10.00", acc_a, today()))
    expect_fail("科目 7 被拒（只认内置 7 类）", (st, r), "费用科目只能是")
    st, r = expense_create(expense_body(8, "10.00", acc_a, today()))
    expect_fail("科目 8 被拒", (st, r), "费用科目只能是")
    st, r = expense_create({"amount": "10.00", "accountId": acc_a,
                            "expenseDate": str(today())})
    expect_fail("缺科目被拒（DTO）", (st, r), "请选择费用科目")
    st, r = expense_create(expense_body(1, "10.00", 999999, today()))
    expect_fail("账户不存在被拒", (st, r), "付款账户不存在")
    st, r = expense_create(expense_body(1, "10.00", acc_a, add_days(today(), 1)))
    expect_fail("费用日期晚于今天被拒", (st, r), "不能晚于今天")
    st, r = expense_create(expense_body(1, "10.00", acc_a, today(), "张" * 33))
    expect_fail("经办人超 32 字被拒", (st, r), "经办人最多")
    st, r = expense_create(expense_body(1, "10.00", acc_a, today(), "张会计", "备" * 201))
    expect_fail("备注超 200 字被拒", (st, r), "备注最多")

    # 停用账户不能挂新费用
    st, r = account_status(acc_b, 2)
    check("停用账户 B 成功", st == 200, str(r)[:160])
    st, r = expense_create(expense_body(1, "10.00", acc_b, today()))
    expect_fail("费用不能挂在已停用账户", (st, r), "已停用")
    st, r = account_status(acc_b, 1)
    check("重新启用账户 B", st == 200, str(r)[:160])

    # ---------- 5. 费用：列表 / 筛选 / 合计 ----------
    st, r = expense_list(account_id=acc_a, page_size=50)
    rows = (data_of((st, r)) or {}).get("rows") or []
    check("费用列表按账户筛选 = 2 张", st == 200 and len(rows) == 2, [x.get("expenseNo") for x in rows])
    totals = (data_of((st, r)) or {}).get("totals") or {}
    base_exp_total = money(base_exp.get("expenseTotal"))
    base_exp_count = int(base_exp.get("expenseCount") or 0)
    check("区间合计是全店口径：有效合计 = 基线 + 1234.56 + 2000.00",
          money(totals.get("expenseTotal")) == base_exp_total + money("3234.56"),
          f"{totals.get('expenseTotal')} vs {base_exp_total}")
    check("区间合计是全店口径：有效笔数 = 基线 + 2",
          int(totals.get("expenseCount") or 0) == base_exp_count + 2, totals.get("expenseCount"))

    st, r = expense_list(account_id=acc_a, category=2)
    check("按科目筛选（水电）= 1 张", len((data_of((st, r)) or {}).get("rows") or []) == 1, data_of((st, r)))
    st, r = expense_list(account_id=acc_a, keyword="李出纳")
    check("关键词匹配经办人 = 2 张", len((data_of((st, r)) or {}).get("rows") or []) == 2, data_of((st, r)))
    st, r = expense_list(account_id=acc_a, keyword=str(e1.get("expenseNo")))
    check("关键词匹配费用单号 = 1 张", len((data_of((st, r)) or {}).get("rows") or []) == 1, data_of((st, r)))
    st, r = expense_list(date_from=str(add_days(today(), -400)), date_to=str(today()))
    expect_fail("费用区间超 366 天被拒", (st, r), "不能超过")
    st, r = expense_list(date_from=str(today()), date_to=str(add_days(today(), -1)))
    expect_fail("费用 to 早于 from 被拒", (st, r), "结束日期不能早于开始日期")
    st, r = expense_list(date_from="2026-13-01")
    expect_fail("费用非法日期报「日期格式不正确」", (st, r), "日期格式不正确")

    # ---------- 6. 费用：编辑 / 快照 / 撤销 ----------
    st, r = expense_update(e1["id"], expense_body(6, "1500.00", acc_a, e1_date, "李出纳", "改为营销费"))
    updated = data_of((st, r)) or {}
    check("编辑费用：改科目与金额", st == 200 and updated.get("category") == 6
          and money(updated.get("amount")) == money("1500.00"), str(r)[:160])

    # 改账户名不回刷历史费用（快照）
    st, r = account_update(acc_a, dict(body_a, name=name_a + "改名", channelCode="mock"))
    check("账户改名成功", st == 200, str(r)[:160])
    st, r = expense_detail(e1["id"])
    check("账户改名不回刷费用里的账户名快照",
          (data_of((st, r)) or {}).get("accountName") == name_a,
          (data_of((st, r)) or {}).get("accountName"))
    st, r = account_update(acc_a, dict(body_a, channelCode="mock"))
    check("账户名改回原名", st == 200, str(r)[:160])

    st, r = expense_void(e2["id"], "")
    expect_fail("撤销原因必填", (st, r), "请填写撤销原因")
    st, r = expense_void(e2["id"], "原" * 101)
    expect_fail("撤销原因超 100 字被拒", (st, r), "撤销原因最多")
    st, r = expense_void(e2["id"], "重复登记")
    voided = data_of((st, r)) or {}
    check("撤销费用 E2 成功", st == 200 and voided.get("status") == 1
          and voided.get("statusLabel") == "已撤销", str(r)[:160])
    check("撤销原因落库", voided.get("voidReason") == "重复登记", voided.get("voidReason"))
    check("撤销时间落库", bool(voided.get("voidedAt")), voided.get("voidedAt"))
    st, r = expense_void(e2["id"], "再撤一次")
    check("重复撤销幂等（仍为已撤销、原因不覆盖）",
          st == 200 and (data_of((st, r)) or {}).get("status") == 1
          and (data_of((st, r)) or {}).get("voidReason") == "重复登记", str(r)[:160])
    st, r = expense_update(e2["id"], expense_body(1, "1.00", acc_a, today()))
    expect_fail("已撤销费用不能编辑", (st, r), "已撤销的费用不能编辑")
    st, r = expense_void(999999, "x")
    expect_fail("撤销不存在的费用报错", (st, r), "费用单不存在")

    st, r = expense_list(account_id=acc_a, status=1)
    check("状态筛选已撤销 = 1 张", len((data_of((st, r)) or {}).get("rows") or []) == 1, data_of((st, r)))
    totals = (data_of(expense_list(account_id=acc_a)) or {}).get("totals") or {}
    check("撤销后全店有效合计 = 基线 + 1500（撤销不计入）",
          money(totals.get("expenseTotal")) == base_exp_total + money("1500.00"),
          f"{totals.get('expenseTotal')} vs {base_exp_total}")
    check("撤销后全店计数：有效 +1 / 已撤销 +1（不受账户筛选影响）",
          int(totals.get("expenseCount") or 0) == base_exp_count + 1
          and int(totals.get("voidedCount") or 0) == int(base_exp.get("voidedCount") or 0) + 1,
          totals)

    # ---------- 7. 余额四来源 ----------
    st, r = account_detail(acc_a)
    acc_row = ((data_of((st, r)) or {}).get("account")) or {}
    expect_balance = money("10000.00") + amount - money("1500.00")
    check("余额 = 期初 + 回款 − 付款 0 − 费用 1500", money(acc_row.get("balance")) == expect_balance,
          f"{acc_row.get('balance')} vs {expect_balance}")
    check("账户费用合计 = 1500.00（不含已撤销）", money(acc_row.get("expenseAmount")) == money("1500.00"),
          acc_row.get("expenseAmount"))
    acc_list = data_of(account_list(days=7, page_size=50)) or {}
    check("列表行与详情余额同口径",
          money(row_of(acc_list, acc_a).get("balance")) == expect_balance,
          row_of(acc_list, acc_a).get("balance"))
    kpi = kpi_of(acc_list)
    check("KPI 费用合计 = 基线 + 1500", kpi["expenseTotal"] == base_kpi["expenseTotal"] + money("1500.00"),
          f"{kpi['expenseTotal']} vs {base_kpi['expenseTotal']}")
    check("KPI 余额合计 = 基线 + 10000 + 回款 − 1500",
          kpi["balanceTotal"] == base_kpi["balanceTotal"] + money("10000.00") + amount - money("1500.00"),
          f"{kpi['balanceTotal']} vs {base_kpi['balanceTotal']}")
    check("KPI 已付合计不变（本套无采购付款）", kpi["paidTotal"] == base_kpi["paidTotal"], kpi["paidTotal"])

    # 流水三来源合并
    st, r = account_flows(acc_a, page_size=50)
    flow_list = data_of((st, r)) or {}
    flows = flow_list.get("rows") or []
    check("合并流水共 3 行（回款 + 有效费用 + 已撤销费用）", len(flows) == 3,
          [(x.get("source"), x.get("refNo")) for x in flows])
    check("流水合计：已收 = 回款、费用 = 1500（撤销不算）",
          money(flow_list.get("receivedTotal")) == amount
          and money(flow_list.get("expenseTotal")) == money("1500.00"), flow_list.get("expenseTotal"))
    check("流水余额字段 = 当前余额", money(flow_list.get("balance")) == expect_balance,
          flow_list.get("balance"))
    voided_flow = next((x for x in flows if x.get("refNo") == e2.get("expenseNo")), None)
    check("已撤销费用仍在流水里且带撤销原因",
          voided_flow is not None and voided_flow.get("voidReason") == "重复登记"
          and voided_flow.get("status") == 1, voided_flow)
    check("已撤销费用行状态文案 = 已撤销",
          (voided_flow or {}).get("statusLabel") == "已撤销", (voided_flow or {}).get("statusLabel"))
    st, r = account_flows(acc_a, date_from=str(add_days(opening, 10)), date_to=str(today()))
    check("流水区间左闭右开：起晚于全部发生额 → 0 行",
          st == 200 and not (data_of((st, r)) or {}).get("rows"), data_of((st, r)))
    st, r = account_flows(acc_a, date_from="2026-13-01")
    expect_fail("流水非法日期报「日期格式不正确」", (st, r), "日期格式不正确")

    # ---------- 8. 日记账 ----------
    st, r = account_journal(acc_a)
    journal = data_of((st, r)) or {}
    rows_j = journal.get("rows") or []
    check("日记账默认区间 = 期初日 ~ 今天", st == 200
          and str(journal.get("from")) == str(opening) and str(journal.get("to")) == str(today()),
          f"{journal.get('from')} ~ {journal.get('to')}")
    check("日记账逐日不断档（6 天 6 行）", len(rows_j) == 6, len(rows_j))
    check("日记账区间期初 = 账户期初余额", money(journal.get("openingBalance")) == money("10000.00"),
          journal.get("openingBalance"))
    check("日记账区间期末 = 账户当前余额", money(journal.get("endBalance")) == expect_balance,
          f"{journal.get('endBalance')} vs {expect_balance}")
    check("日记账净变动 = 流入 − 流出",
          money(journal.get("netChange")) == money(journal.get("inflowTotal")) - money(journal.get("outflowTotal")),
          journal.get("netChange"))
    chain_ok = True
    prev_closing = money(journal.get("openingBalance"))
    for item in rows_j:
        if money(item.get("opening")) != prev_closing:
            chain_ok = False
        if money(item.get("closing")) != money(item.get("opening")) + money(item.get("inflow")) - money(item.get("outflow")):
            chain_ok = False
        prev_closing = money(item.get("closing"))
    check("日记账逐日「日末 = 日初 + 流入 − 流出」且跨行衔接", chain_ok, rows_j[:2])
    check("日记账末行日末 = 当前余额", prev_closing == expect_balance, prev_closing)
    idle_days = [x for x in rows_j if money(x.get("inflow")) == 0 and money(x.get("outflow")) == 0]
    check("日记账含无发生额日（灰行）", len(idle_days) >= 4, len(idle_days))
    pay_day_row = next((x for x in rows_j if money(x.get("inflow")) == amount), None)
    check("回款日流入 = 本笔回款", pay_day_row is not None, rows_j)
    void_day_row = next((x for x in rows_j if money(x.get("outflow")) == money("1500.00")), None)
    check("费用日流出 = 1500（只算有效费用）", void_day_row is not None, rows_j)

    st, r = account_journal(acc_a, date_from=str(opening), date_to=str(add_days(opening, 1)))
    tight = data_of((st, r)) or {}
    check("指定 2 天区间只出 2 行", st == 200 and len(tight.get("rows") or []) == 2, len(tight.get("rows") or []))
    check("指定区间期初 = 期初余额（首日之前无发生额）",
          money(tight.get("openingBalance")) == money("10000.00"), tight.get("openingBalance"))

    st, r = account_journal(acc_a, date_from=str(add_days(opening, -30)))
    lifted = data_of((st, r)) or {}
    check("from 早于期初日 → 静默抬到期初日", st == 200 and str(lifted.get("from")) == str(opening),
          lifted.get("from"))
    st, r = account_journal(acc_a, date_from=str(today()), date_to=str(add_days(today(), -1)))
    expect_fail("日记账 to 早于 from 被拒", (st, r), "结束日期不能早于开始日期")
    st, r = account_journal(acc_a, date_from=str(opening), date_to=str(add_days(opening, 366)))
    expect_fail("日记账超 366 天被拒", (st, r), "不能超过")
    st, r = account_journal(acc_a, date_to="2026-13-01")
    expect_fail("日记账非法日期报「日期格式不正确」", (st, r), "日期格式不正确")

    # ---------- 9. 清场 ----------
    return finish([acc_a, acc_b], base_kpi, e1, e2, pay)


def finish(account_ids, base_kpi, e1=None, e2=None, pay=None):
    ids = [str(x) for x in account_ids if x]
    # 撤销未撤销的费用，再物理删除本套费用行
    if e1:
        expense_void(e1["id"], "e2e 清场")
    if ids:
        sql_exec(f"delete from pms_expense where account_id in ({','.join(ids)});")
        sql_exec(f"update oms_pay_record set account_id=null, account_name=null "
                 f"where account_id in ({','.join(ids)});")
        sql_exec(f"delete from pms_payment_account where id in ({','.join(ids)});")

    check("清场：本套费用行已删除",
          ids and db_scalar(f"select count(*) from pms_expense where account_id in ({','.join(ids)});") == "0",
          ids)
    check("清场：本套账户已删除",
          ids and db_scalar(f"select count(*) from pms_payment_account where id in ({','.join(ids)});") == "0",
          ids)
    check("清场：回款归户已置空（回到未归户）",
          pay is not None and db_scalar(
              f"select ifnull(account_id, 'null') from oms_pay_record where pay_no='{pay['payNo']}';") == "null",
          pay and pay.get("payNo"))

    after_list = data_of(account_list(days=7, page_size=50)) or {}
    after_kpi = kpi_of(after_list)
    diff = {key: after_kpi[key] - base_kpi[key] for key in after_kpi if after_kpi[key] != base_kpi[key]}
    # 本套造的是一笔真实订单回款（订单与支付单不删，钱真实进过账），归户置空后它就是
    # 「未归户回款」，必然残留这四项各一份；其余各项必须深度回基线。
    amount = money(pay["amount"]) if pay else Decimal("0.00")
    residual = {key: amount for key in ("shopReceivedTotal", "unassignedReceived",
                                        "windowReceived", "windowNet")}
    check("清场：除本套真实回款外 KPI 深度回基线", diff == residual, f"{diff} vs {residual}")
    st, r = expense_list(account_id=ids[0] if ids else None)
    check("清场：按已删账户筛费用为空",
          st == 200 and not (data_of((st, r)) or {}).get("rows"), data_of((st, r)))

    total = len(RESULTS)
    passed = sum(1 for x in RESULTS if x)
    print(f"\n===== {passed}/{total} 通过 =====")
    if passed != total:
        sys.exit(1)


if __name__ == "__main__":
    main()
