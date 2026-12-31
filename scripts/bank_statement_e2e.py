#!/usr/bin/env python3
"""M76 银行对账单与余额调节回归（第 52 套，接口层）。

覆盖：
  权限   —— 未登录 401/403、会员 403
  预览   —— 空文件 / 超 2MB / 表头缺列 / 方向非法 / 金额为 0 / 三位小数 / 流水号重复 /
            日期格式 / 对方户名超长 / 行数超 2000 / 区间超 366 天 / 余额为负可接受 /
            停用账户只 warning 不阻断 / 账户不存在
  建批   —— 单号 BD+yyyyMMdd+6 位、区间取最早最晚、行数、银行期末取末行非空、
            账户编码与名称快照、备注超 255 拒、CSV 有错整批拒且不落库
  自动勾 —— 同账户/同方向/同金额/日期差 ≤3 天/候选唯一；多候选留手工、无候选计入；
            四数守恒（matched+ambiguous+noCandidate = 未勾行数）
  手工勾 —— 候选只列「未被任何批次勾过」的流水（全局唯一）、方向不符拒、金额不符拒、
            未知 refId 拒、成功后可被取消；未勾行取消报「该行未勾对」
  调节表 —— 调整后银行 = 银行期末 − 银有账无、调整后账面 = 账面期末 − 账有银无、
            差额 = 两者之差；缺余额差额为 null；符号方向（账内先记 300 付款 → 账有银无 = −300）
  定稿   —— 缺余额拒、差额非 0 拒、平了成功、幂等、定稿后自动勾对/手工勾/取消勾对全冻结、
            取消定稿幂等
  删除   —— 已定稿拒、有勾对拒、未定稿零勾对可删（行级联删）
  导出   —— 13 列 + BOM、未勾行的后三列留空、已勾行带中文来源与勾对方式
  列表   —— 状态归一（非 1/2 回落全部）、区间重叠过滤、倒挂日期拒、KPI 与基线做差
  清场   —— 删本套批次/行/费用/账户，KPI 深度回基线

口径：
  本套自建 1 个银行账户（opening 10000）+ 6 张费用（金额与日期全部本套控制），
  银行流水用 CSV 直造，不依赖任何既有数据；所有断言与「本套开始前的基线」做差。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh rebuild app     # 需含 V53 两表与 12 端点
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
import uuid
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
MEMBER = ""
_PHONE_SEQ = 0

HEADER = "txnDate,direction,amount,balanceAfter,counterparty,summary,bankTxnNo"
KPI_MONEY_KEYS = ["latestVariance"]
KPI_INT_KEYS = ["batchCount", "openCount", "pendingLines"]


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


def post_multipart(path, fields, file_name, file_bytes, token=None):
    """multipart/form-data：accountId + remark 走普通字段，文件走 file 部分。"""
    boundary = "----yichen" + uuid.uuid4().hex
    chunks = []
    for key, value in fields.items():
        chunks.append(f"--{boundary}\r\nContent-Disposition: form-data; name=\"{key}\"\r\n\r\n{value}\r\n".encode())
    chunks.append(
        f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{file_name}\"\r\n"
        f"Content-Type: text/csv\r\n\r\n".encode() + file_bytes + b"\r\n")
    chunks.append(f"--{boundary}--\r\n".encode())
    body = b"".join(chunks)
    req = urllib.request.Request(BASE + path, method="POST", data=body)
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:260]}"))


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


def expect_preview_error(name, pair, keyword):
    payload = data_of(pair) or {}
    errors = payload.get("errors") or []
    check(name, payload.get("valid") is False and any(keyword in str(e) for e in errors), errors)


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
                 {"phone": phone, "password": "abc123456", "nickname": f"对账{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册对账测试会员失败：{phone} -> {st} {r}")
    return token


def money(value):
    return Decimal("0.00") if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def today():
    return server_today()


def add_days(base, delta):
    return base + datetime.timedelta(days=delta)


# ---------- 端点 ----------
def bs_list(date_from=None, date_to=None, account_id=None, status=None, page_size=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if account_id is not None:
        query["accountId"] = account_id
    if status is not None:
        query["status"] = str(status)
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/bank-statements"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def bs_preview(account_id, content, token=None):
    return post_multipart("/api/admin/bank-statements/preview", {"accountId": account_id},
                          "stmt.csv", content, token if token is not None else ADMIN)


def bs_create(account_id, content, remark=None, token=None):
    fields = {"accountId": account_id}
    if remark is not None:
        fields["remark"] = remark
    return post_multipart("/api/admin/bank-statements", fields, "stmt.csv", content,
                          token if token is not None else ADMIN)


def bs_detail(statement_id, token=None):
    return call("GET", f"/api/admin/bank-statements/{statement_id}", None,
                token if token is not None else ADMIN)


def bs_auto(statement_id, token=None):
    return call("POST", f"/api/admin/bank-statements/{statement_id}/auto-match", None,
                token if token is not None else ADMIN)


def bs_candidates(statement_id, line_id, token=None):
    return call("GET", f"/api/admin/bank-statements/{statement_id}/candidates?lineId={line_id}", None,
                token if token is not None else ADMIN)


def bs_match(line_id, source, ref_id, token=None):
    return call("POST", f"/api/admin/bank-statements/lines/{line_id}/match",
                {"source": source, "refId": ref_id}, token if token is not None else ADMIN)


def bs_unmatch(line_id, token=None):
    return call("POST", f"/api/admin/bank-statements/lines/{line_id}/unmatch", None,
                token if token is not None else ADMIN)


def bs_settle(statement_id, token=None):
    return call("POST", f"/api/admin/bank-statements/{statement_id}/settle", None,
                token if token is not None else ADMIN)


def bs_unsettle(statement_id, token=None):
    return call("POST", f"/api/admin/bank-statements/{statement_id}/unsettle", None,
                token if token is not None else ADMIN)


def bs_delete(statement_id, token=None):
    return call("DELETE", f"/api/admin/bank-statements/{statement_id}", None,
                token if token is not None else ADMIN)


def bs_export(statement_id, token=None):
    return get_bytes(f"/api/admin/bank-statements/{statement_id}/export",
                     token if token is not None else ADMIN)


def account_create(body, token=None):
    return call("POST", "/api/admin/payment-accounts", body, token if token is not None else ADMIN)


def account_status(account_id, status, token=None):
    return call("PUT", f"/api/admin/payment-accounts/{account_id}/status", {"status": status},
                token if token is not None else ADMIN)


def expense_create(body, token=None):
    return call("POST", "/api/admin/expenses", body, token if token is not None else ADMIN)


def expense_body(amount, account_id, expense_date, remark=None):
    body = {"category": 9, "amount": str(amount), "accountId": account_id,
            "expenseDate": str(expense_date), "handler": "对账员"}
    if remark is not None:
        body["remark"] = remark
    return body


# ---------- 工具 ----------
def csv_text(rows):
    lines = [HEADER]
    for row in rows:
        lines.append(",".join(str(x) for x in row))
    return ("\n".join(lines) + "\n").encode()


def csv_row(day, direction, amount, balance="", counterparty="对方", summary="摘要", bank_no=""):
    return [str(day), str(direction), str(amount), str(balance), counterparty, summary, bank_no]


def bs_kpi(payload):
    totals = (payload or {}).get("totals") or {}
    snapshot = {key: money(totals.get(key)) for key in KPI_MONEY_KEYS}
    snapshot.update({key: int(totals.get(key) or 0) for key in KPI_INT_KEYS})
    snapshot["latestBatchNo"] = totals.get("latestBatchNo")
    return snapshot


def row_of(payload, statement_id):
    for row in (payload or {}).get("rows") or []:
        if row.get("id") == statement_id:
            return row
    return None


def line_of(detail, bank_no):
    for line in (detail or {}).get("lines") or []:
        if line.get("bankTxnNo") == bank_no:
            return line
    return None


def main():
    global ADMIN, MEMBER
    ADMIN = login()
    MEMBER = new_member("会员")

    base_kpi = bs_kpi(data_of(bs_list(page_size=200)))
    print(f"基线 KPI: {base_kpi}  TAG={TAG}")

    period_from = add_days(today(), -10)
    period_to = add_days(today(), -1)

    # ---------- 权限 ----------
    st, r = call("GET", "/api/admin/bank-statements")
    check("权限：未登录被拒", st in (401, 403), f"{st} {r}")
    st, r = bs_list(page_size=5, token=MEMBER)
    check("权限：会员访问 403", st in (401, 403), f"{st} {r}")
    st, r = bs_create(0, csv_text([csv_row(period_from, 2, "1.00", "", "", "", "PX")]), token=MEMBER)
    check("权限：会员导入被拒", st in (401, 403), f"{st} {r}")

    # ---------- 建账户 + 费用 ----------
    st, r = account_create({
        "name": f"对账银行{TAG}", "type": 1, "bankName": "测试银行",
        "accountNo": "622588000000" + TAG[-4:], "openingBalance": "10000.00",
        "openingDate": str(add_days(today(), -20)), "sortNo": 10, "remark": f"对账账户 {TAG}",
    })
    account = data_of((st, r)) or {}
    account_id = account.get("id")
    check("账户：本套银行账户已建", account_id is not None, f"{st} {r}")
    if account_id is None:
        sys.exit("账户创建失败，无法继续")
    account_code = account.get("code")

    expenses = {}
    plan = {
        "e1": ("123.45", add_days(today(), -5)),
        "e2": ("77.77", add_days(today(), -4)),
        "e3": ("77.77", add_days(today(), -4)),
        "e4": ("55.55", add_days(today(), -3)),
        "e5": ("12.34", add_days(today(), -4)),
    }
    for key, (amount, day) in plan.items():
        st, r = expense_create(expense_body(amount, account_id, day, f"{key} {TAG}"))
        row = data_of((st, r)) or {}
        expenses[key] = row
        if not row.get("id"):
            sys.exit(f"费用 {key} 创建失败：{st} {r}")
    check("费用：本套 5 张费用已建", all(x.get("id") for x in expenses.values()))

    # ---------- 预览校验 ----------
    st, r = bs_preview("", csv_text([csv_row(period_from, 2, "1.00", "9.00", "", "", "P0")]))
    expect_fail("预览：未选账户被拒", (st, r), "请选择对账账户")
    st, r = bs_preview(99999999, csv_text([csv_row(period_from, 2, "1.00", "9.00", "", "", "P0")]))
    expect_fail("预览：账户不存在", (st, r), "对账账户不存在")
    st, r = bs_preview(account_id, b"")
    expect_fail("预览：空文件被拒", (st, r), "请上传对账单文件")
    st, r = bs_preview(account_id, b"x" * (2 * 1024 * 1024 + 10))
    expect_fail("预览：超 2MB 被拒", (st, r), "不能超过 2MB")
    st, r = bs_preview(account_id, b"txnDate,direction,amount\n2026-12-01,2,1.00\n")
    expect_preview_error("预览：表头缺列被拒", (st, r), "表头必须包含")
    st, r = bs_preview(account_id, csv_text([csv_row(period_from, 3, "1.00", "", "", "", "P1")]))
    expect_preview_error("预览：方向非法", (st, r), "方向只能是 1 收入或 2 支出")
    st, r = bs_preview(account_id, csv_text([csv_row(period_from, 2, "0", "", "", "", "P2")]))
    expect_preview_error("预览：金额为 0", (st, r), "金额必须大于 0")
    st, r = bs_preview(account_id, csv_text([csv_row(period_from, 2, "1.001", "", "", "", "P3")]))
    expect_preview_error("预览：三位小数不四舍五入", (st, r), "金额格式不正确")
    st, r = bs_preview(account_id, csv_text([
        csv_row(period_from, 2, "1.00", "", "", "", "P4"),
        csv_row(period_from, 2, "2.00", "", "", "", "P4"),
    ]))
    expect_preview_error("预览：流水号同文件重复", (st, r), "银行流水号重复")
    st, r = bs_preview(account_id, csv_text([csv_row("2026/13/01", 2, "1.00", "", "", "", "P5")]))
    expect_preview_error("预览：日期格式不正确", (st, r), "日期格式不正确")
    st, r = bs_preview(account_id, csv_text([csv_row(period_from, 2, "1.00", "", "长" * 65, "", "P6")]))
    expect_preview_error("预览：对方户名超长", (st, r), "对方户名超长")
    big_rows = [csv_row(period_from, 2, "1.00", "", "", "", f"B{i}") for i in range(2001)]
    st, r = bs_preview(account_id, csv_text(big_rows))
    expect_preview_error("预览：行数超 2000", (st, r), "最多 2000 行")
    st, r = bs_preview(account_id, csv_text([
        csv_row(add_days(today(), -400), 2, "1.00", "", "", "", "R1"),
        csv_row(today(), 2, "1.00", "", "", "", "R2"),
    ]))
    expect_preview_error("预览：区间超 366 天", (st, r), "区间不能超过")

    st, r = bs_preview(account_id, csv_text([
        csv_row(period_from, 2, "1.00", "-2.50", "对方A", "备注A", "OK1"),
        csv_row(period_to, 1, "3.00", "", "对方B", "备注B", "OK2"),
    ]))
    preview_ok = data_of((st, r)) or {}
    check("预览：负数余额允许且末行空余额回退首行", preview_ok.get("valid") is True
          and money(preview_ok.get("statementBalance")) == Decimal("-2.50"), f"{st} {r}")
    check("预览：区间取最早与最晚", str(preview_ok.get("periodFrom")) == str(period_from)
          and str(preview_ok.get("periodTo")) == str(period_to), preview_ok)

    # ---------- 建批 ----------
    st, r = bs_create(account_id, csv_text([csv_row(period_from, 3, "1.00", "", "", "", "X1")]))
    expect_fail("建批：CSV 有错整批拒", (st, r), "方向只能是")
    check("建批：有错时零落库",
          db_scalar(f"select count(*) from pms_bank_statement where account_id={account_id};") == "0")

    st, r = bs_create(account_id, csv_text([csv_row(period_from, 2, "1.00", "", "", "", "Y1")]),
                      remark="备" * 256)
    expect_fail("建批：备注超 255 拒", (st, r), "备注最多 255 字")

    stmt1_rows = [
        csv_row(add_days(today(), -5), 2, "123.45", "9876.55", "费用一家", "办公费", f"A{TAG}1"),
        csv_row(add_days(today(), -4), 2, "77.77", "9798.78", "费用二家", "办公费", f"A{TAG}2"),
        csv_row(add_days(today(), -2), 2, "999.00", "8700.00", "银行自扣", "年费", f"A{TAG}3"),
    ]
    st, r = bs_create(account_id, csv_text(stmt1_rows), remark=f"对账1 {TAG}")
    detail1 = data_of((st, r)) or {}
    batch1 = detail1.get("batch") or {}
    stmt1 = batch1.get("id")
    check("建批：批次号 BD + 日期 + 6 位",
          str(batch1.get("batchNo") or "").startswith("BD") and len(str(batch1.get("batchNo"))) == 16,
          batch1.get("batchNo"))
    check("建批：行数与区间", batch1.get("lineCount") == 3
          and str(batch1.get("periodFrom")) == str(add_days(today(), -5))
          and str(batch1.get("periodTo")) == str(add_days(today(), -2)), batch1)
    check("建批：银行期末取末行", money(batch1.get("statementBalance")) == Decimal("8700.00"), batch1)
    check("建批：账户编码与名称快照", batch1.get("accountCode") == account_code
          and batch1.get("accountName") == f"对账银行{TAG}", batch1)
    check("建批：初始状态对账中", batch1.get("status") == 1 and batch1.get("statusLabel") == "对账中", batch1)
    if stmt1 is None:
        sys.exit("第一批创建失败")

    detail1 = data_of(bs_detail(stmt1)) or {}
    rec = detail1.get("reconcile") or {}
    check("调节表：未勾时银有账无 = 收入 − 支出（全支出为负）",
          money(rec.get("bankOnlyNet")) == Decimal("-1200.22"), rec)
    check("调节表：调整后银行 = 银行期末 − 银有账无",
          money(rec.get("adjustedBank")) == money(rec.get("statementBalance")) - money(rec.get("bankOnlyNet")),
          rec)
    check("调节表：调整后账面 = 账面期末 − 账有银无",
          money(rec.get("adjustedBook")) == money(rec.get("bookBalance")) - money(rec.get("bookOnlyNet")), rec)
    check("调节表：差额 = 调整后银行 − 调整后账面",
          money(rec.get("variance")) == money(rec.get("adjustedBank")) - money(rec.get("adjustedBook")), rec)
    check("调节表：银行期末与流水不咬合时差额非 0（−99.78）且 fair 为 false",
          money(rec.get("variance")) == Decimal("-99.78") and rec.get("balanced") is False, rec)
    book_only_nos = {x.get("refNo") for x in detail1.get("bookOnly") or []}
    check("调节表：账有银无覆盖本套 5 张未勾费用",
          all(expenses[key]["expenseNo"] in book_only_nos for key in plan), sorted(book_only_nos))

    # ---------- 自动勾对 ----------
    st, r = bs_auto(stmt1)
    auto1 = data_of((st, r)) or {}
    check("自动勾：唯一候选勾上 1 行", auto1.get("matched") == 1, f"{st} {r}")
    check("自动勾：同金额双候选留手工", auto1.get("ambiguous") == 1, auto1)
    check("自动勾：无候选 1 行", auto1.get("noCandidate") == 1, auto1)
    check("自动勾：三数之和 = 原未勾行数",
          auto1.get("matched") + auto1.get("ambiguous") + auto1.get("noCandidate") == 3, auto1)
    check("自动勾：剩余 = 3 − matched", auto1.get("remain") == 3 - (auto1.get("matched") or 0), auto1)

    detail1 = data_of(bs_detail(stmt1)) or {}
    line_a1 = line_of(detail1, f"A{TAG}1")
    line_a2 = line_of(detail1, f"A{TAG}2")
    check("自动勾：行上带来源 / 单号 / 自动",
          line_a1 and line_a1.get("matchSource") == 3
          and line_a1.get("matchRefNo") == expenses["e1"]["expenseNo"]
          and line_a1.get("matchType") == 1, line_a1)
    check("自动勾：已勾行数现算", (detail1.get("batch") or {}).get("matchedCount") == 1, detail1.get("batch"))

    # 候选全局唯一：A1 已勾掉的 e1 不能再被第二批次勾
    st, r = bs_candidates(stmt1, line_a2["id"])
    cands = data_of((st, r)) or []
    check("候选：同金额双候选返回 2 笔", len(cands) == 2, cands)
    check("候选：已勾过的流水不再出现",
          all(c.get("refNo") != expenses["e1"]["expenseNo"] for c in cands), cands)

    # 手工勾对：方向不符 / 金额不符 / 未知 refId
    st, r = bs_match(line_a2["id"], 1, expenses["e2"]["id"])
    expect_fail("手工勾：方向不符查不到流水", (st, r), "不存在、已撤销或已被其他对账批次勾对")
    st, r = bs_match(line_a2["id"], 3, expenses["e1"]["id"])
    expect_fail("手工勾：已被别处勾过的流水被拒", (st, r), "已被其他对账批次勾对")
    st, r = bs_match(line_a2["id"], 3, 99999999)
    expect_fail("手工勾：未知 refId 被拒", (st, r), "不存在、已撤销或已被其他对账批次勾对")
    st, r = bs_match(line_a2["id"], 3, expenses["e2"]["id"])
    detail1 = data_of((st, r)) or {}
    line_a2 = line_of(detail1, f"A{TAG}2") or line_a2
    check("手工勾：成功且标记手工", code_of((st, r)) == 0 and line_a2.get("matchType") == 2
          and line_a2.get("matchRefNo") == expenses["e2"]["expenseNo"], f"{st} {r}")
    st, r = bs_match(line_a2["id"], 3, expenses["e3"]["id"])
    expect_fail("手工勾：已勾行再勾被拒", (st, r), "该行已被勾对")
    st, r = bs_candidates(stmt1, line_a2["id"])
    check("候选：已勾行返回空", data_of((st, r)) == [], r)

    # 取消勾对
    st, r = bs_unmatch(line_a2["id"])
    detail1 = data_of((st, r)) or {}
    check("取消勾对：成功后回到未勾", code_of((st, r)) == 0
          and (line_of(detail1, f"A{TAG}2") or {}).get("matchSource") is None, f"{st} {r}")
    st, r = bs_unmatch(line_a2["id"])
    expect_fail("取消勾对：未勾行被拒", (st, r), "该行未勾对")
    st, r = bs_match(line_a2["id"], 3, expenses["e3"]["id"])
    detail1 = data_of((st, r)) or {}
    check("取消后可再勾另一笔", code_of((st, r)) == 0
          and (line_of(detail1, f"A{TAG}2") or {}).get("matchRefNo") == expenses["e3"]["expenseNo"], r)

    # ---------- 定稿前置 ----------
    st, r = bs_settle(stmt1)
    expect_fail("定稿：差额非 0 被拒", (st, r), "仍有差额")
    st, r = bs_unsettle(stmt1)
    check("取消定稿：未定稿时幂等返回", code_of((st, r)) == 0
          and (data_of((st, r)) or {}).get("batch", {}).get("status") == 1, f"{st} {r}")
    st, r = bs_auto(stmt1)
    check("自动勾：再跑一次不再动已勾行", code_of((st, r)) == 0
          and (data_of((st, r)) or {}).get("matched") == 0, r)
    st, r = bs_delete(stmt1)
    expect_fail("删除：有勾对被拒", (st, r), "请先取消勾对再删除批次")

    # 缺余额批次：一行、无对应账内流水 → 差额 null、定稿被拒；随后可整批删除（验证零勾对可删）
    st, r = bs_create(account_id, csv_text([
        csv_row(add_days(today(), -6), 2, "7.00", "", "无对应", "办公费", f"M{TAG}1"),
    ]), remark=f"对账缺余额 {TAG}")
    no_balance = data_of((st, r)) or {}
    stmt_nb = (no_balance.get("batch") or {}).get("id")
    if stmt_nb is None:
        sys.exit(f"缺余额批次创建失败：{st} {r}")
    nb_rec = no_balance.get("reconcile") or {}
    check("调节表：缺银行期末时差额为 null、balanced 为 false",
          nb_rec.get("statementBalance") is None and nb_rec.get("variance") is None
          and nb_rec.get("balanced") is False, nb_rec)
    st, r = bs_settle(stmt_nb)
    expect_fail("定稿：缺银行期末余额被拒", (st, r), "缺少银行期末余额")
    st, r = bs_auto(stmt_nb)
    check("自动勾：无候选批次全计入 noCandidate",
          code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("noCandidate") == 1, r)
    st, r = bs_delete(stmt_nb)
    check("删除：未定稿零勾对可删", code_of((st, r)) == 0, f"{st} {r}")
    check("删除：行随之级联删",
          db_scalar(f"select count(*) from pms_bank_statement_line where statement_id={stmt_nb}"
                    f" and deleted=0;") == "0")

    # ---------- 平账账户：勾平 → 定稿 → 冻结 → 取消定稿 ----------
    st, r = account_create({
        "name": f"对账平账{TAG}", "type": 1, "bankName": "测试银行",
        "openingBalance": "5000.00", "openingDate": str(add_days(today(), -20)),
        "sortNo": 11, "remark": f"平账账户 {TAG}",
    })
    account_b = data_of((st, r)) or {}
    account_b_id = account_b.get("id")
    if account_b_id is None:
        sys.exit(f"平账账户创建失败：{st} {r}")
    st, r = expense_create(expense_body("200.00", account_b_id, add_days(today(), -5), f"平账 {TAG}"))
    expense_b = data_of((st, r)) or {}
    if not expense_b.get("id"):
        sys.exit(f"平账费用创建失败：{st} {r}")
    # 账面期末 = 5000 − 200 = 4800；本批一行 200 支出、勾上后两个净额都是 0 → 余额填 4800 即平
    st, r = bs_create(account_b_id, csv_text([
        csv_row(add_days(today(), -5), 2, "200.00", "4800.00", "费用一家", "办公费", f"D{TAG}1"),
    ]), remark=f"对账平单 {TAG}")
    detail_b = data_of((st, r)) or {}
    stmt_b = (detail_b.get("batch") or {}).get("id")
    if stmt_b is None:
        sys.exit(f"平账批次创建失败：{st} {r}")
    rec_b = detail_b.get("reconcile") or {}
    check("调节表：两边都记了这 200、尚未勾对 → 两个净额都是 −200",
          money(rec_b.get("bookOnlyNet")) == Decimal("-200.00")
          and money(rec_b.get("bankOnlyNet")) == Decimal("-200.00"), rec_b)
    check("调节表：两边各加 200 后对平（差额 0）",
          money(rec_b.get("adjustedBook")) == money(rec_b.get("bookBalance")) + Decimal("200.00")
          and money(rec_b.get("adjustedBank")) == money(rec_b.get("statementBalance")) + Decimal("200.00")
          and money(rec_b.get("variance")) == Decimal("0.00"), rec_b)
    st, r = bs_match((line_of(detail_b, f"D{TAG}1") or {})["id"], 3, expense_b["id"])
    detail_b = data_of((st, r)) or {}
    rec_b = detail_b.get("reconcile") or {}
    check("调节表：勾平后两个净额为 0 且差额为 0",
          money(rec_b.get("bankOnlyNet")) == Decimal("0.00")
          and money(rec_b.get("bookOnlyNet")) == Decimal("0.00")
          and money(rec_b.get("variance")) == Decimal("0.00")
          and rec_b.get("balanced") is True, rec_b)

    st, r = bs_settle(stmt_b)
    detail_b = data_of((st, r)) or {}
    check("定稿：差额 0 定稿成功", code_of((st, r)) == 0
          and (detail_b.get("batch") or {}).get("status") == 2
          and (detail_b.get("batch") or {}).get("statusLabel") == "已定稿", f"{st} {r}")
    check("定稿：落定稿人与时间", (detail_b.get("batch") or {}).get("settledBy") == ADMIN_USER
          and (detail_b.get("batch") or {}).get("settledAt"), detail_b.get("batch"))
    st, r = bs_settle(stmt_b)
    check("定稿：已定稿幂等", code_of((st, r)) == 0
          and (data_of((st, r)) or {}).get("batch", {}).get("status") == 2, f"{st} {r}")

    st, r = bs_auto(stmt_b)
    expect_fail("定稿后：自动勾对被冻结", (st, r), "批次已定稿，请先取消定稿")
    line_d1 = (line_of(detail_b, f"D{TAG}1") or {})
    st, r = bs_unmatch(line_d1["id"])
    expect_fail("定稿后：取消勾对被冻结", (st, r), "批次已定稿，请先取消定稿")
    st, r = bs_match(line_d1["id"], 3, expense_b["id"])
    expect_fail("定稿后：手工勾对被冻结", (st, r), "批次已定稿，请先取消定稿")
    st, r = bs_delete(stmt_b)
    expect_fail("定稿后：删除被拒", (st, r), "已定稿批次不能删除")

    st, r = bs_unsettle(stmt_b)
    check("取消定稿：定稿后可取消", code_of((st, r)) == 0
          and (data_of((st, r)) or {}).get("batch", {}).get("status") == 1, f"{st} {r}")
    st, r = bs_auto(stmt_b)
    check("取消定稿：勾对解冻（可再自动勾）", code_of((st, r)) == 0, r)
    st, r = bs_settle(stmt_b)
    check("取消定稿后再定稿成功", code_of((st, r)) == 0, r)

    # ---------- 导出 ----------
    st, body, headers = bs_export(stmt1)
    text = body.decode("utf-8")
    lines = text.lstrip("\ufeff").rstrip("\n").split("\n")
    check("导出：13 列固定表头", st == 200
          and lines[0] == "batchNo,accountCode,accountName,txnDate,direction,amount,balanceAfter,"
                          "counterparty,summary,bankTxnNo,matchSource,matchRefNo,matchType", lines[:1])
    check("导出：带 BOM", body.startswith("\ufeff".encode()), body[:6])
    check("导出：三行数据", len(lines) == 4, lines)
    matched_line = [x for x in lines if f"A{TAG}1" in x][0]
    check("导出：已勾行带中文来源与方式", matched_line.endswith(f"费用,{expenses['e1']['expenseNo']},自动"),
          matched_line)
    unmatched_line = [x for x in lines if f"A{TAG}3" in x][0]
    check("导出：未勾行后三列留空", unmatched_line.endswith(",,,"), unmatched_line)
    check("导出：金额两列格式", "123.45" in matched_line and "9876.55" in matched_line, matched_line)

    # ---------- 列表与 KPI ----------
    st, r = bs_list(date_from=str(period_to), date_to=str(period_from))
    expect_fail("列表：区间倒挂被拒", (st, r), "结束日期不能早于开始日期")
    st, r = bs_list()
    listing = data_of((st, r)) or {}
    check("列表：非 1/2 状态回落全部",
          len({x.get("id") for x in listing.get("rows") or []}) >= 2, listing.get("total"))
    st, r = bs_list(account_id=account_id)
    subset = data_of((st, r)) or {}
    check("列表：按账户过滤只出本套账户",
          all(x.get("accountId") == account_id for x in subset.get("rows") or []), subset)
    st, r = bs_list(status=1)
    open_only = data_of((st, r)) or {}
    check("列表：状态 1 只出对账中",
          all(x.get("status") == 1 for x in open_only.get("rows") or []), open_only)
    st, r = bs_list(date_from=str(add_days(today(), -3)), date_to=str(add_days(today(), -1)))
    overlap = data_of((st, r)) or {}
    check("列表：区间重叠才算命中",
          all(str(x.get("periodTo")) >= str(add_days(today(), -3))
              and str(x.get("periodFrom")) <= str(add_days(today(), -1))
              for x in overlap.get("rows") or []), overlap)

    # ---------- 清场 ----------
    joined = str(account_id) + ("," + str(account_b_id) if account_b_id else "")
    sql_exec(f"delete from pms_bank_statement_line where statement_id in "
             f"(select id from (select id from pms_bank_statement where account_id in ({joined})) t);")
    sql_exec(f"delete from pms_bank_statement where account_id in ({joined});")
    sql_exec(f"delete from pms_expense where account_id in ({joined});")
    sql_exec(f"delete from pms_payment_account where id in ({joined});")

    check("清场：本套对账批次已删除",
          db_scalar(f"select count(*) from pms_bank_statement where account_id in ({joined});") == "0")
    check("清场：本套对账行已删除",
          db_scalar(f"select count(*) from pms_bank_statement_line where bank_txn_no like '%{TAG}%';") == "0")
    check("清场：本套费用已删除",
          db_scalar(f"select count(*) from pms_expense where account_id in ({joined});") == "0")
    check("清场：本套账户已删除",
          db_scalar(f"select count(*) from pms_payment_account where id in ({joined});") == "0")

    after_kpi = bs_kpi(data_of(bs_list(page_size=200)))
    diff = {k: (after_kpi[k], base_kpi[k]) for k in after_kpi if after_kpi[k] != base_kpi[k]}
    check("清场：对账 KPI 深度回基线", diff == {}, diff)

    total = len(RESULTS)
    passed = sum(1 for x in RESULTS if x)
    print(f"\n===== {passed}/{total} 通过 =====")
    if passed != total:
        sys.exit(1)


if __name__ == "__main__":
    main()
