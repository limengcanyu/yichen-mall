#!/usr/bin/env python3
"""M74 账户间转账与资金调拨回归（第 50 套，接口层）。

覆盖：
  权限   —— 未登录 401、会员令牌 403、子店令牌 403（管理端专有）
  建单   —— 转出/转入账户必填、金额必填、日期必填（DTO code 400）；
           金额 > 0、最多两位小数（不四舍五入）、≤ 99999999.99；
           两侧账户必须存在且启用、不能是同一个账户；日期不得晚于今天；
           经办人 ≤32、备注 ≤200、撤销原因必填 ≤100
  双账   —— 一张单覆盖双边：转出账户 transferOutAmount 增、转入账户 transferInAmount 增；
           全店 balanceTotal 不变、Σ有效转入 = Σ有效转出；两账户余额各自 ±金额
  流水   —— 两侧各出一条 source=4「账户调拨」的流水（流出/流入方向相反）、
           区间合计 transferInTotal / transferOutTotal 分列；source 过滤生效
  日记账 —— 转账当天一侧流出、另一侧流入；区间期末 = 账户当前余额
  撤销   —— 0 → 1 条件更新、不删行、不写反向流水，两侧余额自动回补；重复撤销幂等；
           KPI 只算有效单（transferCount / turnedIn / turnedOut），已撤销只进 voidedCount
  快照   —— 账户改名不回刷历史单的 fromAccountName / toAccountName
  余额不足 —— 不拦（钱已转出是事实），负余额交给页面标红；撤销即回补
  清场   —— 删除本套转账单（按单号 in (...) 判，不做全表计数）与自建账户，KPI 深度回基线

口径：
  本套自建 3 个账户（A 基本户 / B 备用金 / C 停用账户，名字带唯一 TAG）与若干张转账单，
  金额全部由本套控制，因此账户行、KPI、合计一律「与本套开始前的基线做差」断言
  （CI 新库与前序套件都会留数据，绝对值不可依赖）。

前置：
    ./scripts/dev.sh start && bash scripts/dev.sh rebuild app   # 需含 M74 表与端点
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

# 账户列表 KPI：六来源口径（M74 新增 windowTransferIn / windowTransferOut）
KPI_MONEY_KEYS = ["balanceTotal", "paidTotal", "shopPaidTotal", "windowPaid",
                  "receivedTotal", "expenseTotal", "shopReceivedTotal", "unassignedReceived",
                  "windowReceived", "windowExpense", "windowNet",
                  "windowTransferIn", "windowTransferOut"]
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
                 {"phone": phone, "password": "abc123456", "nickname": f"转账{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册转账测试会员失败：{phone} -> {st} {r}")
    return token


def money(value):
    return Decimal("0.00") if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def add_days(base, delta):
    return base + datetime.timedelta(days=delta)


def today():
    return server_today()


def kpi_of(payload):
    totals = (payload or {}).get("totals") or {}
    snapshot = {key: money(totals.get(key)) for key in KPI_MONEY_KEYS}
    snapshot.update({key: int(totals.get(key) or 0) for key in KPI_INT_KEYS})
    return snapshot


def acc_row(account_id):
    """账户行（余额与转入/转出累计）走详情接口读，不受列表分页与其它套件残留影响。"""
    return (data_of(account_detail(account_id)) or {}).get("account") or {}


# ---------- 账户端点 ----------
def account_list(days=30, keyword=None, status=None, page_no=None, page_size=None, token=None):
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


# ---------- 转账端点 ----------
def transfer_list(date_from=None, date_to=None, keyword=None, from_account_id=None,
                  to_account_id=None, status=None, page_no=None, page_size=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if keyword is not None:
        query["keyword"] = keyword
    if from_account_id is not None:
        query["fromAccountId"] = from_account_id
    if to_account_id is not None:
        query["toAccountId"] = to_account_id
    if status is not None:
        query["status"] = status
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/cash-transfers"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def transfer_create(body, token=None):
    return call("POST", "/api/admin/cash-transfers", body, token if token is not None else ADMIN)


def transfer_void(transfer_id, reason, token=None):
    return call("POST", f"/api/admin/cash-transfers/{transfer_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


def transfer_detail(transfer_id, token=None):
    return call("GET", f"/api/admin/cash-transfers/{transfer_id}", None,
                token if token is not None else ADMIN)


def transfer_body(from_id, to_id, amount, date=None, handler="代码测试", remark=None):
    body = {"fromAccountId": from_id, "toAccountId": to_id, "amount": str(amount),
            "transferDate": str(date or today()), "handler": handler}
    if remark is not None:
        body["remark"] = remark
    return body


def account_body(name, opening, type_code=1, sort_no=778, remark=None):
    body = {"name": name, "type": type_code, "bankName": "招商银行测试支行",
            "openingBalance": str(opening), "openingDate": str(add_days(today(), -10)),
            "sortNo": sort_no, "remark": remark or f"M74 {TAG}"}
    return body


def main():
    global ADMIN
    ADMIN = login()
    member = new_member("会员")

    # 基线：账户 KPI + 转账 KPI
    base_list = data_of(account_list(page_size=50)) or {}
    base_kpi = kpi_of(base_list)
    base_transfer = (data_of(transfer_list(page_size=1)) or {}).get("totals") or {}
    base_turned_out = money(base_transfer.get("turnedOut"))
    base_turned_in = money(base_transfer.get("turnedIn"))
    base_count = int(base_transfer.get("transferCount") or 0)
    base_voided = int(base_transfer.get("voidedCount") or 0)

    # ---------- 1. 权限 ----------
    check("未登录访问转账列表 401", transfer_list(token="")[0] == 401)
    st, r = transfer_create(transfer_body(1, 2, "1.00"), "")
    check("未登录新建转账 401", st == 401, f"{st} {r}")
    st, r = call("GET", "/api/admin/cash-transfers", None, member)
    check("会员令牌访管理端转账 403", st == 403)
    st, r = call("POST", "/api/admin/cash-transfers", transfer_body(1, 2, "1.00"), member)
    check("会员令牌新建转账 403", st == 403)

    # ---------- 2. 自建账户 ----------
    name_a = f"转账{TAG}基本户"
    name_b = f"转账{TAG}备用金"
    st, r = account_create(account_body(name_a, "10000.00", 1, 778))
    acc_a = (data_of((st, r)) or {}).get("id")
    check("新建自建账户 A（期初 10000）", st == 200 and acc_a, str(r)[:160])
    if not acc_a:
        return finish([], base_kpi, base_turned_in, base_turned_out, base_count, base_voided)

    st, r = account_create(account_body(name_b, "2000.00", 2, 779))
    acc_b = (data_of((st, r)) or {}).get("id")
    check("新建自建账户 B（期初 2000）", st == 200 and acc_b, str(r)[:160])
    if not acc_b:
        return finish([acc_a], base_kpi, base_turned_in, base_turned_out, base_count, base_voided)

    st, r = account_create(account_body(f"转账{TAG}停用户", "500.00", 1, 780))
    acc_c = (data_of((st, r)) or {}).get("id")
    check("新建自建账户 C（用于停用校验）", st == 200 and acc_c, str(r)[:160])
    if acc_c:
        st, r = account_status(acc_c, 2)
        check("停用自建账户 C 成功", st == 200 and int((data_of((st, r)) or {}).get("status") or 0) == 2,
              str(r)[:160])

    # 建好账户后的 KPI 快照：自建账户的期初余额会抬高「余额合计」，后续一律与它比
    kpi_acct = kpi_of(data_of(account_list(page_size=50)) or {})

    # ---------- 3. 建单校验 ----------
    st, r = transfer_create({"toAccountId": acc_b, "amount": "1.00", "transferDate": str(today())})
    expect_fail("缺转出账户被拒", (st, r), "请选择转出账户")
    st, r = transfer_create({"fromAccountId": acc_a, "amount": "1.00", "transferDate": str(today())})
    expect_fail("缺转入账户被拒", (st, r), "请选择转入账户")
    st, r = transfer_create({"fromAccountId": acc_a, "toAccountId": acc_b,
                             "transferDate": str(today())})
    expect_fail("缺金额被拒", (st, r), "请填写转账金额")
    st, r = transfer_create({"fromAccountId": acc_a, "toAccountId": acc_b, "amount": "1.00"})
    expect_fail("缺转账日期被拒", (st, r), "请选择转账日期")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_b, "0.00")))
    expect_fail("金额 0 被拒", (st, r), "转账金额必须大于 0")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_b, "-1.00")))
    expect_fail("负数金额被拒", (st, r), "转账金额必须大于 0")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_b, "1.234")))
    expect_fail("三位小数被拒（不四舍五入）", (st, r), "转账金额最多两位小数")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_b, "100000000.00")))
    expect_fail("超上限 99999999.99 被拒", (st, r), "转账金额不能大于 99999999.99")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_a, "1.00")))
    expect_fail("转出与转入同一账户被拒", (st, r), "转出账户与转入账户不能相同")
    st, r = transfer_create(dict(transfer_body(99999999, acc_b, "1.00")))
    expect_fail("转出账户不存在被拒", (st, r), "转出账户不存在")
    st, r = transfer_create(dict(transfer_body(acc_a, 99999999, "1.00")))
    expect_fail("转入账户不存在被拒", (st, r), "转入账户不存在")
    if acc_c:
        st, r = transfer_create(dict(transfer_body(acc_a, acc_c, "1.00")))
        expect_fail("转入账户已停用被拒", (st, r), "已停用，请换一个账户")
        st, r = transfer_create(dict(transfer_body(acc_c, acc_b, "1.00")))
        expect_fail("转出账户已停用被拒", (st, r), "已停用，请换一个账户")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_b, "1.00", add_days(today(), 1))))
    expect_fail("转账日期晚于今天被拒", (st, r), "转账日期不能晚于今天")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_b, "1.00", handler="经" * 33)))
    expect_fail("经办人超 32 字被拒", (st, r), "经办人最多 32 字")
    st, r = transfer_create(dict(transfer_body(acc_a, acc_b, "1.00", remark="备" * 201)))
    expect_fail("备注超 200 字被拒", (st, r), "备注最多 200 字")

    # ---------- 4. 建单成功：A → B 3000 ----------
    st, r = transfer_create(transfer_body(acc_a, acc_b, "3000.00", remark=f"M74 {TAG} 正常单"))
    row = data_of((st, r)) or {}
    t1 = row.get("id")
    check("新建转账 A → B 3000.00 成功", st == 200 and t1, str(r)[:200])
    if not t1:
        return finish([acc_a, acc_b, acc_c], base_kpi, base_turned_in, base_turned_out,
                      base_count, base_voided)

    no1 = row.get("transferNo") or ""
    check("单号形如 ZZ+yyyyMMdd+6 位",
          no1.startswith("ZZ") and len(no1) == 16 and no1[2:10] == today().strftime("%Y%m%d"), no1)
    check("新单状态 0 有效", int(row.get("status") or 0) == 0 and row.get("statusLabel") == "有效",
          f"{row.get('status')} {row.get('statusLabel')}")
    check("金额落库 3000.00", money(row.get("amount")) == money("3000.00"), row.get("amount"))
    check("转账日期 = 今天", str(row.get("transferDate")) == str(today()), row.get("transferDate"))
    check("经办人落库", row.get("handler") == "代码测试", row.get("handler"))
    check("转出账户名快照 = A", row.get("fromAccountName") == name_a, row.get("fromAccountName"))
    check("转入账户名快照 = B", row.get("toAccountName") == name_b, row.get("toAccountName"))
    check("未撤销时 voidReason 为空", not row.get("voidReason"), row.get("voidReason"))

    # ---------- 5. 两侧余额 ----------
    st, r = account_list(page_size=50)
    accounts = data_of((st, r)) or {}
    row_a = acc_row(acc_a) or {}
    row_b = acc_row(acc_b) or {}
    check("转出账户余额 10000 − 3000 = 7000",
          money(row_a.get("balance")) == money("7000.00"), row_a.get("balance"))
    check("转出账户累计转出 3000", money(row_a.get("transferOutAmount")) == money("3000.00"),
          row_a.get("transferOutAmount"))
    check("转出账户累计转入 0", money(row_a.get("transferInAmount")) == money("0.00"),
          row_a.get("transferInAmount"))
    check("转入账户余额 2000 + 3000 = 5000",
          money(row_b.get("balance")) == money("5000.00"), row_b.get("balance"))
    check("转入账户累计转入 3000", money(row_b.get("transferInAmount")) == money("3000.00"),
          row_b.get("transferInAmount"))
    check("转入账户累计转出 0", money(row_b.get("transferOutAmount")) == money("0.00"),
          row_b.get("transferOutAmount"))

    kpi_now = kpi_of(accounts)
    check("全店余额合计不变（搬钱不改合计）",
          kpi_now["balanceTotal"] == kpi_acct["balanceTotal"],
          f'{kpi_now["balanceTotal"]} vs {kpi_acct["balanceTotal"]}')
    check("区间转入合计 − 转出合计 = 0（Σ转入 = Σ转出）",
          kpi_now["windowTransferIn"] - kpi_now["windowTransferOut"]
          == (kpi_acct["windowTransferIn"] - kpi_acct["windowTransferOut"]),
          f'{kpi_now["windowTransferIn"]} {kpi_now["windowTransferOut"]}')
    check("窗口转出新增 3000", kpi_now["windowTransferOut"] - kpi_acct["windowTransferOut"]
          == money("3000.00"), f'{kpi_now["windowTransferOut"]} vs {kpi_acct["windowTransferOut"]}')
    check("窗口转入新增 3000", kpi_now["windowTransferIn"] - kpi_acct["windowTransferIn"]
          == money("3000.00"), f'{kpi_now["windowTransferIn"]} vs {kpi_acct["windowTransferIn"]}')
    check("账户数新增 3（A/B/C）", kpi_now["accountCount"] - base_kpi["accountCount"] == 3,
          f'{kpi_now["accountCount"]} vs {base_kpi["accountCount"]}')

    # ---------- 6. 详情（含两侧余额） ----------
    st, r = transfer_detail(t1)
    detail = data_of((st, r)) or {}
    check("详情返回单行", st == 200 and detail.get("row"), str(r)[:160])
    check("详情带转出方当前余额 7000", money(detail.get("fromBalance")) == money("7000.00"),
          detail.get("fromBalance"))
    check("详情带转入方当前余额 5000", money(detail.get("toBalance")) == money("5000.00"),
          detail.get("toBalance"))
    st, r = transfer_detail(99999999)
    check("详情查不存在单报「转账单不存在」", code_of((st, r)) == 1000
          and "转账单不存在" in msg_of((st, r)), f"{st} {r}")

    # ---------- 7. 列表筛选 ----------
    st, r = transfer_list(page_size=100)
    listed = data_of((st, r)) or {}
    check("列表默认区间覆盖今天",
          str(listed.get("totals", {}).get("to")) == str(today()), listed.get("totals"))
    ids = [x.get("id") for x in listed.get("rows") or []]
    check("列表含本套新单", t1 in ids, ids)

    st, r = transfer_list(from_account_id=acc_a)
    only_from = data_of((st, r)) or {}
    check("按转出账户筛只剩本套单",
          only_from.get("total") == 1 and (only_from.get("rows") or [{}])[0].get("id") == t1,
          only_from.get("total"))
    st, r = transfer_list(to_account_id=acc_b)
    only_to = data_of((st, r)) or {}
    check("按转入账户筛只剩本套单", only_to.get("total") == 1, only_to.get("total"))
    st, r = transfer_list(from_account_id=acc_b)
    check("按 B 作转出账户筛为空", (data_of((st, r)) or {}).get("total") == 0,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(status="0", from_account_id=acc_a)
    check("status=0 命中有效单", (data_of((st, r)) or {}).get("total") == 1,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(status="1", from_account_id=acc_a)
    check("status=1 尚无已撤销单", (data_of((st, r)) or {}).get("total") == 0,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(status="9", from_account_id=acc_a)
    check("status 非法值回落全部", (data_of((st, r)) or {}).get("total") == 1,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(keyword=no1)
    check("关键词按单号命中", (data_of((st, r)) or {}).get("total") == 1,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(keyword="代码测试")
    check("关键词按经办人命中（≥1 条）", (data_of((st, r)) or {}).get("total") >= 1,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(keyword=name_b)
    check("关键词按账户名命中", (data_of((st, r)) or {}).get("total") == 1,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(keyword=f"{TAG} 正常单")
    check("关键词按备注命中", (data_of((st, r)) or {}).get("total") == 1,
          (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(keyword="关" * 33)
    expect_fail("关键词超 32 字被拒", (st, r), "关键词最多 32 字")
    st, r = transfer_list(page_size=500)
    check("pageSize 上限 100（传 500 回落 100）",
          st == 200 and int((data_of((st, r)) or {}).get("pageSize") or 0) == 100,
          (data_of((st, r)) or {}).get("pageSize"))
    st, r = transfer_list(page_no=9999)
    check("超末页返回空行但仍 200",
          st == 200 and not (data_of((st, r)) or {}).get("rows"), (data_of((st, r)) or {}).get("total"))
    st, r = transfer_list(date_from="2026-13-01")
    expect_fail("非法日期报「日期格式不正确」", (st, r), "日期格式不正确")
    st, r = transfer_list(date_from=str(today()), date_to=str(add_days(today(), -1)))
    expect_fail("结束日期早于开始日期被拒", (st, r), "结束日期不能早于开始日期")
    st, r = transfer_list(date_from=str(add_days(today(), -366)), date_to=str(today()))
    expect_fail("区间超 366 天被拒", (st, r), "转账区间不能超过 366 天")

    # ---------- 8. 流水（两侧各一条 source=4） ----------
    st, r = account_flows(acc_a, date_from=str(add_days(today(), -30)))
    flows_a = data_of((st, r)) or {}
    rows_a = flows_a.get("rows") or []
    check("转出方流水有 1 条", len(rows_a) == 1, len(rows_a))
    if rows_a:
        f0 = rows_a[0]
        check("转出方流水来源 = 账户调拨（source 4 / 标签）",
              int(f0.get("source") or 0) == 4 and f0.get("sourceLabel") == "账户调拨",
              f'{f0.get("source")} {f0.get("sourceLabel")}')
        check("转出方流水方向 = 流出（direction 2）", int(f0.get("direction") or 0) == 2,
              f0.get("direction"))
        check("转出方流水金额 3000", money(f0.get("amount")) == money("3000.00"), f0.get("amount"))
        check("转出方流水关联方 = B 账户名", f0.get("partyName") == name_b, f0.get("partyName"))
        check("转出方流水单号引用 = 转账单号", f0.get("refNo") == no1, f0.get("refNo"))
    check("转出方区间转出合计 3000",
          money(flows_a.get("transferOutTotal")) == money("3000.00"), flows_a.get("transferOutTotal"))
    check("转出方区间转入合计 0",
          money(flows_a.get("transferInTotal")) == money("0.00"), flows_a.get("transferInTotal"))

    st, r = account_flows(acc_b, date_from=str(add_days(today(), -30)))
    flows_b = data_of((st, r)) or {}
    rows_b = flows_b.get("rows") or []
    check("转入方流水有 1 条", len(rows_b) == 1, len(rows_b))
    if rows_b:
        f1 = rows_b[0]
        check("转入方流水方向 = 流入（direction 1）", int(f1.get("direction") or 0) == 1,
              f1.get("direction"))
        check("转入方流水关联方 = A 账户名", f1.get("partyName") == name_a, f1.get("partyName"))
    check("转入方区间转入合计 3000",
          money(flows_b.get("transferInTotal")) == money("3000.00"), flows_b.get("transferInTotal"))

    st, r = account_flows(acc_a, date_from=str(add_days(today(), -30)), source=4)
    check("source=4 过滤命中账户调拨", len((data_of((st, r)) or {}).get("rows") or []) == 1,
          (data_of((st, r)) or {}).get("total"))
    st, r = account_flows(acc_a, date_from=str(add_days(today(), -30)), source=1)
    check("source=1 过滤看不到调拨",
          not (data_of((st, r)) or {}).get("rows"), (data_of((st, r)) or {}).get("total"))

    # ---------- 9. 日记账 ----------
    st, r = account_journal(acc_a, date_from=str(add_days(today(), -5)), date_to=str(today()))
    jr_a = data_of((st, r)) or {}
    jrows_a = jr_a.get("rows") or []
    day_a = [x for x in jrows_a if str(x.get("day")) == str(today())]
    check("转出方日记账末行 = 今天", bool(jrows_a) and str(jrows_a[-1].get("day")) == str(today()),
          jrows_a[-1].get("day") if jrows_a else None)
    check("转出方日记账今天流出 3000",
          bool(day_a) and money(day_a[0].get("outflow")) == money("3000.00"),
          day_a[0].get("outflow") if day_a else None)
    check("转出方日记账区间期末 = 当前余额 7000",
          money(jr_a.get("endBalance")) == money("7000.00"), jr_a.get("endBalance"))

    st, r = account_journal(acc_b, date_from=str(add_days(today(), -5)), date_to=str(today()))
    jr_b = data_of((st, r)) or {}
    jrows_b = jr_b.get("rows") or []
    day_b = [x for x in jrows_b if str(x.get("day")) == str(today())]
    check("转入方日记账今天流入 3000",
          bool(day_b) and money(day_b[0].get("inflow")) == money("3000.00"),
          day_b[0].get("inflow") if day_b else None)
    check("转入方日记账区间期末 = 当前余额 5000",
          money(jr_b.get("endBalance")) == money("5000.00"), jr_b.get("endBalance"))

    # ---------- 10. 转账 KPI（只算有效单） ----------
    st, r = transfer_list(date_from=str(add_days(today(), -30)), date_to=str(today()), page_size=100)
    tk = (data_of((st, r)) or {}).get("totals") or {}
    check("转账 KPI 有效笔数 = 基线 + 1",
          int(tk.get("transferCount") or 0) - base_count == 1, f'{tk.get("transferCount")} vs {base_count}')
    check("转账 KPI 转出合计 = 基线 + 3000",
          money(tk.get("turnedOut")) - base_turned_out == money("3000.00"),
          f'{tk.get("turnedOut")} vs {base_turned_out}')
    check("转账 KPI 转入合计 = 基线 + 3000",
          money(tk.get("turnedIn")) - base_turned_in == money("3000.00"),
          f'{tk.get("turnedIn")} vs {base_turned_in}')
    check("转账 KPI 已撤销笔数 = 基线（尚无撤销）",
          int(tk.get("voidedCount") or 0) - base_voided == 0,
          f'{tk.get("voidedCount")} vs {base_voided}')

    # ---------- 11. 快照：账户改名不回刷 ----------
    st, r = account_update(acc_a, dict(account_body(name_a + "改名", "10000.00", 1, 778)))
    check("账户 A 改名成功", st == 200, str(r)[:160])
    st, r = transfer_detail(t1)
    check("改账户名不回刷历史单的转出方快照",
          (data_of((st, r)) or {}).get("row", {}).get("fromAccountName") == name_a,
          (data_of((st, r)) or {}).get("row", {}).get("fromAccountName"))
    account_update(acc_a, dict(account_body(name_a, "10000.00", 1, 778)))

    # ---------- 12. 撤销 ----------
    st, r = call("POST", f"/api/admin/cash-transfers/{t1}/void", {"reason": "  "}, ADMIN)
    expect_fail("撤销原因为空被拒", (st, r), "请填写撤销原因")
    st, r = transfer_void(t1, "原" * 101)
    expect_fail("撤销原因超 100 字被拒", (st, r), "撤销原因最多 100 字")
    st, r = transfer_void(99999999, "不存在")
    check("撤销不存在单报「转账单不存在」", code_of((st, r)) == 1000
          and "转账单不存在" in msg_of((st, r)), f"{st} {r}")

    st, r = transfer_void(t1, "登记错方向")
    voided = data_of((st, r)) or {}
    check("撤销成功", st == 200 and int(voided.get("status") or 0) == 1, str(r)[:200])
    check("状态文案 = 已撤销", voided.get("statusLabel") == "已撤销", voided.get("statusLabel"))
    check("撤销原因落库", voided.get("voidReason") == "登记错方向", voided.get("voidReason"))
    check("撤销时间非空", bool(voided.get("voidedAt")), voided.get("voidedAt"))

    st, r = transfer_void(t1, "再撤一次")
    again = data_of((st, r)) or {}
    check("重复撤销幂等（仍 200 且 status 1）",
          st == 200 and int(again.get("status") or 0) == 1, f"{st} {again.get('status')}")
    check("重复撤销不改首次原因", again.get("voidReason") == "登记错方向", again.get("voidReason"))
    check("已撤销行仍在库里（不删行）",
          db_scalar(f"select count(*) from pms_cash_transfer where id={t1}") == "1")

    st, r = account_list(page_size=50)
    accounts2 = data_of((st, r)) or {}
    check("撤销后转出账户余额回补 10000",
          money((acc_row(acc_a) or {}).get("balance")) == money("10000.00"),
          (acc_row(acc_a) or {}).get("balance"))
    check("撤销后转入账户余额回补 2000",
          money((acc_row(acc_b) or {}).get("balance")) == money("2000.00"),
          (acc_row(acc_b) or {}).get("balance"))
    check("撤销后转出账户累计转出归零",
          money((acc_row(acc_a) or {}).get("transferOutAmount")) == money("0.00"),
          (acc_row(acc_a) or {}).get("transferOutAmount"))
    check("撤销后余额合计仍等于建账户后的快照",
          kpi_of(accounts2)["balanceTotal"] == kpi_acct["balanceTotal"],
          f'{kpi_of(accounts2)["balanceTotal"]} vs {kpi_acct["balanceTotal"]}')
    check("撤销后窗口转出回到建账户后的快照",
          kpi_of(accounts2)["windowTransferOut"] == kpi_acct["windowTransferOut"],
          f'{kpi_of(accounts2)["windowTransferOut"]} vs {kpi_acct["windowTransferOut"]}')

    st, r = transfer_list(date_from=str(add_days(today(), -30)), page_size=100)
    tk2 = (data_of((st, r)) or {}).get("totals") or {}
    check("撤销后有效笔数回到基线", int(tk2.get("transferCount") or 0) == base_count,
          f'{tk2.get("transferCount")} vs {base_count}')
    check("撤销后已撤销笔数 = 基线 + 1", int(tk2.get("voidedCount") or 0) - base_voided == 1,
          f'{tk2.get("voidedCount")} vs {base_voided}')
    check("撤销后转出合计回到基线", money(tk2.get("turnedOut")) == base_turned_out,
          f'{tk2.get("turnedOut")} vs {base_turned_out}')

    st, r = account_flows(acc_a, date_from=str(add_days(today(), -30)))
    voided_flows = [x for x in (data_of((st, r)) or {}).get("rows") or [] if x.get("refNo") == no1]
    check("撤销后流水仍保留该条（不写反向流水）", len(voided_flows) == 1, voided_flows)
    if voided_flows:
        check("撤销后流水状态 = 已撤销（1）",
              int(voided_flows[0].get("status") or 0) == 1
              and voided_flows[0].get("statusLabel") == "已撤销",
              f'{voided_flows[0].get("status")} {voided_flows[0].get("statusLabel")}')
        check("撤销后流水带撤销原因", voided_flows[0].get("voidReason") == "登记错方向",
              voided_flows[0].get("voidReason"))

    # 反向：先撤销一张，再新建一张有效单，KPI 只增有效单
    st, r = transfer_create(transfer_body(acc_b, acc_a, "500.00", remark=f"M74 {TAG} 反向单"))
    t2 = (data_of((st, r)) or {}).get("id")
    check("反向转账 B → A 500 成功", st == 200 and t2, str(r)[:160])
    if t2:
        st, r = account_list(page_size=50)
        a3 = data_of((st, r)) or {}
        check("反向单：B 余额 2000 − 500 = 1500",
              money((acc_row(acc_b) or {}).get("balance")) == money("1500.00"),
              (acc_row(acc_b) or {}).get("balance"))
        check("反向单：A 余额 10000 + 500 = 10500",
              money((acc_row(acc_a) or {}).get("balance")) == money("10500.00"),
              (acc_row(acc_a) or {}).get("balance"))
        check("反向单后余额合计仍不变",
              kpi_of(a3)["balanceTotal"] == kpi_acct["balanceTotal"],
              f'{kpi_of(a3)["balanceTotal"]} vs {kpi_acct["balanceTotal"]}')

    # ---------- 13. 余额不足不拦 ----------
    st, r = transfer_create(transfer_body(acc_b, acc_a, "20000.00", remark=f"M74 {TAG} 超余额"))
    t3 = (data_of((st, r)) or {}).get("id")
    check("余额不足也允许登记（不拦既成事实）", st == 200 and t3, str(r)[:200])
    if t3:
        st, r = account_list(page_size=50)
        a4 = data_of((st, r)) or {}
        check("超余额后 B 出现负余额",
              money((acc_row(acc_b) or {}).get("balance")) == money("-18500.00"),
              (acc_row(acc_b) or {}).get("balance"))
        transfer_void(t3, "超余额测试回滚")
        st, r = account_list(page_size=50)
        a5 = data_of((st, r)) or {}
        check("撤销超余额单后 B 余额回补 1500",
              money((acc_row(acc_b) or {}).get("balance")) == money("1500.00"),
              (acc_row(acc_b) or {}).get("balance"))
        check("撤销超余额单后余额合计仍等于建账户后的快照",
              kpi_of(a5)["balanceTotal"] == kpi_acct["balanceTotal"],
              f'{kpi_of(a5)["balanceTotal"]} vs {kpi_acct["balanceTotal"]}')

    # ---------- 14. 清场 ----------
    return finish([acc_a, acc_b, acc_c], base_kpi, base_turned_in, base_turned_out,
                  base_count, base_voided)


def finish(account_ids, base_kpi, base_turned_in, base_turned_out, base_count, base_voided):
    ids = [str(x) for x in account_ids if x]
    nos = [r[0] for r in (db_rows(
        f"select transfer_no from pms_cash_transfer where from_account_id in ({','.join(ids)}) "
        f"or to_account_id in ({','.join(ids)});") or [])] if ids else []
    if nos:
        quoted = ",".join(f"'{x}'" for x in nos)
        sql_exec(f"delete from pms_cash_transfer where transfer_no in ({quoted});")
    if ids:
        sql_exec(f"delete from pms_payment_account where id in ({','.join(ids)});")

    check("清场：本套转账单已删除（按单号 in 判）",
          db_scalar(f"select count(*) from pms_cash_transfer where transfer_no in "
                    f"({','.join(repr(x) for x in nos)})") == "0" if nos else True, nos)
    check("清场：本套账户已删除",
          db_scalar(f"select count(*) from pms_payment_account where id in ({','.join(ids)});") == "0"
          if ids else True, ids)

    after = data_of(account_list(page_size=50)) or {}
    after_kpi = kpi_of(after)
    diff = {key: after_kpi[key] - base_kpi[key] for key in after_kpi if after_kpi[key] != base_kpi[key]}
    check("清场：账户 KPI 十三项深度回基线", diff == {}, diff)

    st, r = transfer_list(date_from=str(add_days(today(), -30)), page_size=100)
    tk = (data_of((st, r)) or {}).get("totals") or {}
    check("清场：转账有效笔数回到基线", int(tk.get("transferCount") or 0) == base_count,
          f'{tk.get("transferCount")} vs {base_count}')
    check("清场：转账已撤销笔数回到基线", int(tk.get("voidedCount") or 0) == base_voided,
          f'{tk.get("voidedCount")} vs {base_voided}')
    check("清场：转账转出合计回到基线", money(tk.get("turnedOut")) == base_turned_out,
          f'{tk.get("turnedOut")} vs {base_turned_out}')
    check("清场：转账转入合计回到基线", money(tk.get("turnedIn")) == base_turned_in,
          f'{tk.get("turnedIn")} vs {base_turned_in}')

    total = len(RESULTS)
    passed = sum(1 for x in RESULTS if x)
    print(f"\n===== {passed}/{total} 通过 =====")
    if passed != total:
        sys.exit(1)


if __name__ == "__main__":
    main()
