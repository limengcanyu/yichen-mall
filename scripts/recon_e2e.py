#!/usr/bin/env python3
"""M54 支付对账中心回归（第 30 套，接口层，覆盖执行对账 / 三类差异 / 处理与作废 / CSV 导入 / 导出 / 列表筛选）。

覆盖：
  权限   —— 匿名 401、会员 403、渠道为空与账期为空被 400 拦下
  校验   —— 未来账期被拒、未配置账单下载的渠道（wechat）直接报错不假装成功
  平账   —— 不注入时库内与渠道严格一致：笔数金额对齐、diffCount=0、状态 1 已平账、
            详情分型为空、差异列表 0 条、重复对账被拒（同渠道同账期唯一）
  差异   —— 注入 channelOnly/localOnly/amountMismatch 出三类差异、差额方向带符号、
            不变量 matched + diffCount = 并集、按类型筛选各 1 条
  处理   —— 逐条标记已处理/忽略、重复处理被拒、最后一条处理完批次自动推 2 已处理完
  作废   —— 0/1/2 → 9、重复作废被拒、作废后同渠道同账期可重新对账
  导入   —— 与库内一致的 CSV 对出 0 差异且 source=2、缺表头/重复单号/坏金额/空文件/超 5000 行被拒
  导出   —— 11 列 + BOM、行数 = 1 + 差异数、空差异只给表头、不存在批次报错
  列表   —— 状态/渠道/账期筛选、pageSize 上限 100、详情不存在报错
  清理   —— 结尾作废本次产生的批次，避免影响其他套件

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh   # 演示态有已支付订单
    export YICHEN_ADMIN_PASSWORD=...                        # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1       # 查库取账期与支付单明细（缺 docker 时退化为今天）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import date, timedelta
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
BOUNDARY = "----YichenReconE2E"
ADMIN = ""
_PHONE_SEQ = 0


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


def raw_get(path, token=None):
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


def multipart_post(path, fields, filename, content, token=None):
    parts = []
    for key, value in fields.items():
        parts.append(
            f'--{BOUNDARY}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode()
        )
    parts.append(
        (
            f'--{BOUNDARY}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\n'
            "Content-Type: text/csv\r\n\r\n"
        ).encode()
        + content
        + b"\r\n"
    )
    parts.append(f"--{BOUNDARY}--\r\n".encode())
    body = b"".join(parts)
    req = urllib.request.Request(BASE + path, data=body, method="POST")
    req.add_header("Content-Type", f"multipart/form-data; boundary={BOUNDARY}")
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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def db_rows(sql):
    """查库：Docker 不可用或容器不在时返回 None（脚本退化为不依赖库内明细的断言）。"""
    if not MYSQL_CONTAINER:
        return None
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-N", "-B", "-e", sql],
            capture_output=True, text=True, timeout=30,
        )
        if out.returncode != 0:
            return None
        return [line.split("\t") for line in out.stdout.strip().splitlines() if line.strip()]
    except Exception:
        return None


def money(value):
    return Decimal(str(value or 0)).quantize(Decimal("0.01"))


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    """自注册一个独享会员（不复用演示会员）：注册即登录，返回令牌，空则直接退出并带上原因。

    手机号用 TAG 末 6 位 + 2 位自增序号拼满 11 位；TAG 必须定长 7 位，否则 `TAG[-6:]` 取不满、
    手机号变 10 位会被「手机号格式不正确」拒（同 sign_in_e2e / points_e2e 的既有坑）。
    """
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"对账{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册对账测试会员失败：{phone} -> {st} {r}")
    return token


def clear_batches(channel, recon_date):
    """对账有「同渠道同账期唯一」约束：跑之前先把该账期的非作废批次作废，保证可重复执行。"""
    st, r = call(
        "GET",
        f"/api/admin/recon/batches?channel={channel}&from={recon_date}&to={recon_date}&pageSize=100",
        token=ADMIN,
    )
    for batch in (data_of((st, r)) or {}).get("records") or []:
        if batch.get("status") != 9:
            call("POST", f"/api/admin/recon/batches/{batch['id']}/void",
                 {"remark": "e2e 清场"}, ADMIN)


def run_recon(channel, recon_date, inject=None, remark=None):
    body = {"channel": channel, "reconDate": recon_date}
    if inject:
        body["inject"] = inject
    if remark:
        body["remark"] = remark
    return call("POST", "/api/admin/recon/batches", body, ADMIN)


def bill_csv(rows, header="outTradeNo,channelTradeNo,amount,paidAt"):
    lines = [header]
    for pay_no, amount, pay_time in rows:
        lines.append(f"{pay_no},MOCK{pay_no},{amount},{pay_time}")
    return ("\n".join(lines) + "\n").encode()


def main():
    global ADMIN
    ADMIN = login()

    # ---------- 选账期：优先库里支付单最多的最近一天 ----------
    _today_rows = db_rows("SELECT curdate();")   # 服务端时钟，CI runner UTC 与本机不同源
    today = date.fromisoformat(_today_rows[0][0]) if _today_rows else date.today()
    channel = "mock"
    recon_date = today.isoformat()
    local_rows = []
    picked = db_rows(
        "SELECT channel, DATE(pay_time) d, COUNT(*) c FROM yichen_mall.oms_pay_record "
        "WHERE status = 1 AND deleted = 0 GROUP BY channel, d ORDER BY d DESC, c DESC LIMIT 1;"
    )
    if picked:
        channel = picked[0][0]
        recon_date = picked[0][1]
    detail_rows = db_rows(
        "SELECT pay_no, amount, DATE_FORMAT(pay_time, '%Y-%m-%d %H:%i:%s') "
        "FROM yichen_mall.oms_pay_record WHERE status = 1 AND deleted = 0 "
        f"AND channel = '{channel}' AND pay_time >= '{recon_date} 00:00:00' "
        f"AND pay_time < DATE_ADD('{recon_date} 00:00:00', INTERVAL 1 DAY) ORDER BY pay_no;"
    )
    if detail_rows:
        local_rows = detail_rows
    print(f"[info] 账期 {channel} / {recon_date}，库内成功支付单 {len(local_rows)} 笔"
          f"{'' if detail_rows is not None else '（查库不可用，退化为今天）'}")

    # ---------- 1. 权限与入参校验 ----------
    st, r = call("POST", "/api/admin/recon/batches", {"channel": "mock", "reconDate": recon_date})
    check("匿名执行对账被拒（401）", st == 401, f"{st} {r}")
    member = new_member("权限")
    st, r = call("POST", "/api/admin/recon/batches", {"channel": "mock", "reconDate": recon_date}, member)
    check("会员执行对账被拒（403）", st == 403, f"{st} {r}")
    st, r = run_recon("", recon_date)
    check("渠道为空被拦（400）", st == 400 or msg_of((st, r)).strip() != "", f"{st} {r}")
    st, r = call("POST", "/api/admin/recon/batches", {"channel": "mock"}, ADMIN)
    check("账期为空被拦（400）", st == 400 or msg_of((st, r)).strip() != "", f"{st} {r}")
    future = (today + timedelta(days=2)).isoformat()
    st, r = run_recon("mock", future)
    check("未来账期被拒", "不能晚于今天" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = run_recon("wechat", recon_date)
    check("未配置账单下载的渠道直接报错", "未配置" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # ---------- 2. 不注入：严格平账 ----------
    clear_batches(channel, recon_date)
    st, r = run_recon(channel, recon_date, remark=f"e2e 平账 {TAG}")
    flat = data_of((st, r)) or {}
    batch = flat.get("batch") or {}
    check("执行对账成功（码 0）", (r or {}).get("code") == 0, r)
    check("单号前缀 RC", str(batch.get("reconNo", "")).startswith("RC"), batch.get("reconNo"))
    check("账期与渠道落库正确",
          batch.get("channel") == channel and batch.get("reconDate") == recon_date, batch)
    check("库内笔数等于渠道笔数", batch.get("localCount") == batch.get("channelCount"),
          f"{batch.get('localCount')} / {batch.get('channelCount')}")
    check("一致笔数等于总笔数（不注入即全对）",
          batch.get("matchedCount") == batch.get("localCount"), batch)
    if local_rows:
        check("库内笔数与库内支付单一致", batch.get("localCount") == len(local_rows),
              f"{batch.get('localCount')} vs {len(local_rows)}")
        local_sum = sum(money(row[1]) for row in local_rows)
        check("库内金额与支付单合计一致", money(batch.get("localAmount")) == local_sum,
              f"{batch.get('localAmount')} vs {local_sum}")
    check("零差异：diffCount=0 且差额 0",
          batch.get("diffCount") == 0 and money(batch.get("diffAmount")) == Decimal("0.00"), batch)
    check("零差异批次状态为 1 已平账",
          batch.get("status") == 1 and batch.get("statusLabel") == "已平账", batch)
    check("来源为模拟生成（source=1）",
          batch.get("source") == 1 and batch.get("sourceLabel") == "模拟生成", batch)
    check("执行人留痕为管理员", batch.get("operatedBy") == ADMIN_USER, batch.get("operatedBy"))
    check("平账批次详情无差异",
          flat.get("pendingCount") == 0 and flat.get("totalCount") == 0 and not flat.get("byType"), flat)
    batch_id = batch.get("id")
    st, r = call("GET", f"/api/admin/recon/batches/{batch_id}/diffs", token=ADMIN)
    check("平账批次差异列表 0 条", (data_of((st, r)) or {}).get("total") == 0, r)

    st, r = run_recon(channel, recon_date)
    check("同渠道同账期重复对账被拒", "已对账" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # ---------- 3. 注入三类差异 ----------
    clear_batches(channel, recon_date)
    st, r = run_recon(channel, recon_date, inject="channelOnly,localOnly,amountMismatch",
                      remark=f"e2e 注入 {TAG}")
    diff_detail = data_of((st, r)) or {}
    diff_batch = diff_detail.get("batch") or {}
    diff_id = diff_batch.get("id")
    n_local = int(diff_batch.get("localCount") or 0)
    n_channel = int(diff_batch.get("channelCount") or 0)
    n_matched = int(diff_batch.get("matchedCount") or 0)
    n_diff = int(diff_batch.get("diffCount") or 0)
    expected_types = {1}
    if n_local >= 2:
        expected_types |= {2, 3}
    elif n_local == 1:
        expected_types.add(3)
    check("注入后出现预期类型的差异",
          n_diff == len(expected_types), f"diff={n_diff} expected={expected_types}")
    check("注入后批次状态为 0 待处理",
          diff_batch.get("status") == 0 and diff_batch.get("statusLabel") == "待处理", diff_batch)
    check("注入不改变库内笔数（channelOnly 只加渠道行、localOnly 只少渠道行）",
          n_channel == n_local, f"{n_local} / {n_channel}")
    check("待处理笔数等于差异笔数",
          (diff_detail.get("pendingCount") or 0) == n_diff, diff_detail.get("pendingCount"))
    st, r = call("GET", f"/api/admin/recon/batches/{diff_id}/diffs", token=ADMIN)
    rows = (data_of((st, r)) or {}).get("records") or []
    by_type = {}
    for row in rows:
        by_type.setdefault(row.get("diffType"), []).append(row)
    check("差异类型与预期一致", set(by_type.keys()) == expected_types, sorted(by_type.keys()))
    mismatch_count = len(by_type.get(3, []))
    check("不变量：一致 + 差异 = 并集（扣两边都有的单号数）",
          n_matched + n_diff == n_local + n_channel - (n_matched + mismatch_count),
          f"matched={n_matched} diff={n_diff} local={n_local} channel={n_channel}")

    channel_only = (by_type.get(1) or [{}])[0]
    check("渠道独有：库内无单号、库内金额 0",
          channel_only.get("payNo") is None and money(channel_only.get("localAmount")) == Decimal("0.00"),
          channel_only)
    check("渠道独有：差额为正（渠道多记）",
          money(channel_only.get("diffAmount")) > 0
          and money(channel_only.get("diffAmount")) == money(channel_only.get("channelAmount")),
          channel_only)
    if 2 in by_type:
        local_only = (by_type.get(2) or [{}])[0]
        check("库内独有：渠道金额 0、差额为负",
              money(local_only.get("channelAmount")) == Decimal("0.00")
              and money(local_only.get("diffAmount")) < 0, local_only)
        check("库内独有：差额等于库内金额取负",
              money(local_only.get("diffAmount")) == -money(local_only.get("localAmount")), local_only)
    if 3 in by_type:
        mismatch = (by_type.get(3) or [{}])[0]
        gap = money(mismatch.get("channelAmount")) - money(mismatch.get("localAmount"))
        check("金额不符：两边单号都有、差额 = 渠道 − 库内",
              mismatch.get("payNo") and mismatch.get("channelTradeNo")
              and money(mismatch.get("diffAmount")) == gap
              and abs(gap) == Decimal("0.01"), mismatch)
    st, r = call("GET", f"/api/admin/recon/batches/{diff_id}/diffs?diffType=1", token=ADMIN)
    check("按类型筛选只剩该类型",
          all(x.get("diffType") == 1 for x in (data_of((st, r)) or {}).get("records") or []), r)
    st, r = call("GET", f"/api/admin/recon/batches/{diff_id}/diffs?status=1", token=ADMIN)
    check("按处理状态筛选（此时无已处理）", (data_of((st, r)) or {}).get("total") == 0, r)

    # ---------- 4. 处理差异 ----------
    first = rows[0]
    st, r = call("POST", f"/api/admin/recon/diffs/{first['id']}/handle",
                 {"action": 1, "remark": f"e2e 已处理 {TAG}"}, ADMIN)
    handled = data_of((st, r)) or {}
    check("标记已处理成功：状态 1、留痕处理人",
          handled.get("status") == 1 and handled.get("statusLabel") == "已处理"
          and handled.get("handledBy") == ADMIN_USER, handled)
    check("处理备注落库", (handled.get("remark") or "") == f"e2e 已处理 {TAG}",
          handled.get("remark"))
    st, r = call("POST", f"/api/admin/recon/diffs/{first['id']}/handle", {"action": 1}, ADMIN)
    check("重复处理被拒（已是已处理）", "已是" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    if len(rows) > 1:
        st, r = call("POST", f"/api/admin/recon/diffs/{rows[1]['id']}/handle", {"action": 2}, ADMIN)
        ignored = data_of((st, r)) or {}
        check("忽略差异成功：状态 2 已忽略",
              ignored.get("status") == 2 and ignored.get("statusLabel") == "已忽略", ignored)
    st, r = call("GET", f"/api/admin/recon/batches/{diff_id}", token=ADMIN)
    after = data_of((st, r)) or {}
    if len(rows) <= 2:
        check("全部处理完批次自动推 2 已处理完",
              (after.get("batch") or {}).get("status") == 2
              and (after.get("batch") or {}).get("statusLabel") == "已处理完", after.get("batch"))
        check("处理完不改汇总金额",
              (after.get("batch") or {}).get("diffCount") == n_diff, after.get("batch"))
    else:
        check("还有待处理时批次仍为 0 待处理",
              (after.get("batch") or {}).get("status") == 0, after.get("batch"))
        for row in rows[2:]:
            call("POST", f"/api/admin/recon/diffs/{row['id']}/handle", {"action": 1}, ADMIN)
        st, r = call("GET", f"/api/admin/recon/batches/{diff_id}", token=ADMIN)
        after = data_of((st, r)) or {}
        check("全部处理完批次自动推 2 已处理完",
              (after.get("batch") or {}).get("status") == 2, after.get("batch"))

    # ---------- 5. 导出差异 CSV ----------
    st, headers, body = raw_get(f"/api/admin/recon/batches/{diff_id}/export", ADMIN)
    check("导出差异返回 200 且为 CSV",
          st == 200 and "text/csv" in (headers.get("Content-Type") or ""), f"{st} {headers.get('Content-Type')}")
    check("导出带 UTF-8 BOM", body.startswith(b"\xef\xbb\xbf"), body[:8])
    lines = body.decode("utf-8-sig").strip().splitlines()
    check("导出表头 11 列固定",
          lines and lines[0] == "reconNo,channel,reconDate,diffType,diffTypeLabel,payNo,orderNo,"
                               "channelTradeNo,localAmount,channelAmount,diffAmount", lines[:1])
    check("导出行数 = 1 + 差异笔数", len(lines) == 1 + n_diff, f"{len(lines)} vs {n_diff + 1}")

    # ---------- 6. 作废与重对 ----------
    st, r = call("POST", f"/api/admin/recon/batches/{diff_id}/void", {"remark": f"e2e 作废 {TAG}"}, ADMIN)
    voided = data_of((st, r)) or {}
    check("作废批次：状态 9、留痕作废人",
          voided.get("status") == 9 and voided.get("statusLabel") == "已作废"
          and voided.get("voidedBy") == ADMIN_USER, voided)
    st, r = call("POST", f"/api/admin/recon/batches/{diff_id}/void", None, ADMIN)
    check("重复作废被拒", "已作废" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = run_recon(channel, recon_date, remark=f"e2e 重对 {TAG}")
    redo = (data_of((st, r)) or {}).get("batch") or {}
    check("作废后可重新对账（不注入仍平账）",
          (r or {}).get("code") == 0 and redo.get("status") == 1, redo)
    redo_id = redo.get("id")

    # ---------- 7. CSV 导入 ----------
    if local_rows:
        clear_batches(channel, recon_date)
        csv_body = bill_csv([(row[0], row[1], row[2]) for row in local_rows])
        st, r = multipart_post(
            f"/api/admin/recon/batches/import?channel={channel}&reconDate={recon_date}"
            f"&remark=e2e%20%E5%AF%BC%E5%85%A5%20{TAG}",
            {}, f"recon-{TAG}.csv", csv_body, ADMIN,
        )
        imported = (data_of((st, r)) or {}).get("batch") or {}
        check("导入与库内一致的账单：0 差异",
              (r or {}).get("code") == 0 and imported.get("diffCount") == 0, r)
        check("导入来源为 CSV 导入（source=2）",
              imported.get("source") == 2 and imported.get("sourceLabel") == "CSV 导入", imported)
        check("导入后状态 1 已平账", imported.get("status") == 1, imported)

        clear_batches(channel, recon_date)
        extra = csv_body + b"PHANTOM-E2E,MOCKPHANTOM,9.90,2026-01-01 00:00:00\n"
        st, r = multipart_post(
            f"/api/admin/recon/batches/import?channel={channel}&reconDate={recon_date}",
            {}, f"recon-{TAG}-x.csv", extra, ADMIN,
        )
        extra_batch = (data_of((st, r)) or {}).get("batch") or {}
        check("导入多出一笔 → 渠道独有 1 笔待处理",
              extra_batch.get("diffCount") == 1 and extra_batch.get("status") == 0, extra_batch)
        st, r = call("GET", f"/api/admin/recon/batches/{extra_batch.get('id')}/diffs", token=ADMIN)
        extra_rows = (data_of((st, r)) or {}).get("records") or []
        check("导入差异指向多出的渠道流水号（库内无此单号）",
              bool(extra_rows) and extra_rows[0].get("channelTradeNo") == "MOCKPHANTOM"
              and extra_rows[0].get("payNo") is None and extra_rows[0].get("diffType") == 1,
              extra_rows[:1])
        call("POST", f"/api/admin/recon/batches/{extra_batch.get('id')}/void", {"remark": "e2e 清场"}, ADMIN)

    st, r = multipart_post(f"/api/admin/recon/batches/import?channel={channel}&reconDate={recon_date}",
                           {}, "bad-header.csv", b"payNo,amount\nP1,1.00\n", ADMIN)
    check("缺表头列被拒", "表头必须包含" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = multipart_post(f"/api/admin/recon/batches/import?channel={channel}&reconDate={recon_date}",
                           {}, "dup.csv",
                           b"outTradeNo,channelTradeNo,amount,paidAt\nP1,C1,1.00,2026-01-01\nP1,C2,2.00,2026-01-01\n",
                           ADMIN)
    check("文件内单号重复被拒", "重复" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = multipart_post(f"/api/admin/recon/batches/import?channel={channel}&reconDate={recon_date}",
                           {}, "bad-amount.csv",
                           b"outTradeNo,channelTradeNo,amount,paidAt\nP1,C1,abc,2026-01-01\n", ADMIN)
    check("金额格式错误被拒", "金额格式" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = multipart_post(f"/api/admin/recon/batches/import?channel={channel}&reconDate={recon_date}",
                           {}, "empty.csv", b"", ADMIN)
    check("空文件被拒", "文件为空" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = multipart_post(f"/api/admin/recon/batches/import?channel={channel}&reconDate={recon_date}",
                           {}, "too-many.csv",
                           b"outTradeNo,channelTradeNo,amount,paidAt\n"
                           + b"".join(f"P{i},C{i},1.00,2026-01-01\n".encode() for i in range(5001)),
                           ADMIN)
    check("超过 5000 行被拒", "最多 5000 行" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # ---------- 8. 列表与筛选 ----------
    st, r = call("GET", "/api/admin/recon/batches?status=9&pageSize=100", token=ADMIN)
    page = data_of((st, r)) or {}
    check("状态筛选只返回作废批次",
          page.get("records") and all(x.get("status") == 9 for x in page["records"]), page.get("total"))
    st, r = call("GET", "/api/admin/recon/batches?channel=wechat", token=ADMIN)
    check("渠道筛选（wechat 无批次）total=0", (data_of((st, r)) or {}).get("total") == 0, r)
    st, r = call("GET", f"/api/admin/recon/batches?from={recon_date}&to={recon_date}", token=ADMIN)
    check("账期区间过滤命中本次批次",
          any(x.get("reconDate") == recon_date for x in (data_of((st, r)) or {}).get("records") or []), r)
    st, r = call("GET", "/api/admin/recon/batches?pageSize=500", token=ADMIN)
    check("pageSize 上限夹到 100",
          len((data_of((st, r)) or {}).get("records") or []) <= 100, r)
    st, r = call("GET", "/api/admin/recon/batches/99999999", token=ADMIN)
    check("不存在的批次报错", "不存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

    # ---------- 9. 清理 ----------
    clear_batches(channel, recon_date)
    st, headers, body = raw_get(f"/api/admin/recon/batches/{redo_id}/export", ADMIN)
    check("空差异批次导出只给表头",
          st == 200 and len(body.decode("utf-8-sig").strip().splitlines()) == 1,
          f"{st} {len(body)}")

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M54 支付对账中心全链路通过 ✅")


if __name__ == "__main__":
    main()
