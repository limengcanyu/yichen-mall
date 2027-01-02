#!/usr/bin/env python3
"""M88 定时任务运行台账回归（第 62 套，接口层 + 独立 SQL 核对）。

覆盖：
  概览五卡   —— 固定顺序（ORDER_TIMEOUT / AUTO_CONFIRM / REFUND_TIMEOUT / TENANT_EXPIRE / CONSISTENCY_CHECK）、
                中文名、scope（逐店铺 1 / 全局 2）、hasRun、成功率与累计计数自洽、
                days 只认 1/7/30（5 与 0 都回落 7）；前四张由本套自己跑过，第五张（M92 巡检）只断言结构
                ——巡检首次执行由应用启动时的调度决定，干净库上不能假设它已经跑过
  手动触发   —— 逐租户任务只跑当前店铺（tenantCount=1）、返回 triggerType=2 / status=2、
                无论有没有影响都写一条流水、operator=登录用户名、连跑两次都成功（不卡重入）
  有影响关单 —— 造 30 分钟未支付订单 + 前移 created_at，手动跑一次后订单转已取消（4）、
                cancel_time 落库、locked_stock 归 0、流水 affected_count ≥ 1 且摘要含笔数
  自动确认   —— 造已发货 11 天订单 + 前移 ship_time，手动跑一次后订单转已完成（3）、
                finish_time 落库、流水 affected_count ≥ 1
  全局任务   —— 子店手动 TENANT_EXPIRE 403「仅平台超管可手动执行该任务」且不写流水；
                平台超管可跑（tenantCount=1）、流水 trigger_type=2
  参数边界   —— 未知 taskCode（列表 / 手动各一）code 1000「未知的任务编码」、
                列表 status / triggerType 越界不报错（视为不筛选）
  权限       —— 匿名 401 / 会员 403（summary / run / export 各一对）
  导出 CSV   —— 10 列 + BOM + Content-Disposition 含 job-runs、行数与列表 total 一致、
                同条件导出与列表行数相等
  清场       —— 删本套订单（含包裹、明细、支付单、库存流水）、SKU 库存与锁定回基线、
                删本套新增流水（id > 基线）并断言条数回基线

关键口径：
  * 流水表不是全量执行日志：定时空跑不写行，所以「手动跑一次 = 恰好多一行」
    是本套唯一能精确断言的写法；state 的累计计数会被每分钟的定时任务持续改动，
    只断「不减少」，不做精确相等。
  * 关单 / 确认收货都可能被 60s 轮询的定时任务抢先完成，所以断言落在
    「订单最终状态 + 流水里存在 affected_count ≥ 1 的那一条」，不认「谁触发的」。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh demo && docker compose restart app
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import csv
import io
import json
import os
import random
import re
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
SHOP_CODE = os.environ.get("YICHEN_SHOP_CODE", "job88")

RESULTS = []
# TAG 必须定长：末 6 位要能拼进 11 位手机号（见 AGENTS「TAG 也必须定长」）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
SHOP = ""
MEMBER = ""
_PHONE_SEQ = 0
Created = {"orders": [], "order_nos": []}

CODES = ["ORDER_TIMEOUT", "AUTO_CONFIRM", "REFUND_TIMEOUT", "TENANT_EXPIRE", "CONSISTENCY_CHECK"]
NAMES = {
    "ORDER_TIMEOUT": "订单超时关单",
    "AUTO_CONFIRM": "自动确认收货",
    "REFUND_TIMEOUT": "售后超时关闭",
    "TENANT_EXPIRE": "店铺到期停用",
    "CONSISTENCY_CHECK": "一致性巡检",
}
SCOPE = {"ORDER_TIMEOUT": 1, "AUTO_CONFIRM": 1, "REFUND_TIMEOUT": 1, "TENANT_EXPIRE": 2,
         "CONSISTENCY_CHECK": 1}
# 第五张卡（M92 巡检）是否已跑过取决于应用启动时的调度，干净库上不能假设


# ---------- HTTP ----------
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
                return r.status, {"raw": raw.decode()[:300]}
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode()[:300]}


def call_csv(path, token=None):
    """二进制通道：返回 (status, content-type, content-disposition, text)。"""
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            raw = r.read()
            return (
                r.status,
                r.headers.get("Content-Type") or "",
                r.headers.get("Content-Disposition") or "",
                raw.decode("utf-8"),
            )
    except urllib.error.HTTPError as e:
        return e.code, "", "", e.read().decode("utf-8", "ignore")[:300]


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:260]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def code_of(pair):
    return (pair[1] or {}).get("code")


# ---------- DB ----------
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


def num(value):
    return int(value or 0)


# ---------- 台账接口 ----------
def summary(days=7, token=None):
    return call("GET", f"/api/admin/job-runs/summary?days={days}", None, token or ADMIN)


def runs(params=None, token=None):
    query = urllib.parse.urlencode(params or {})
    return call("GET", "/api/admin/job-runs" + ("?" + query if query else ""), None, token or ADMIN)


def run_once(task_code, token=None):
    return call("POST", f"/api/admin/job-runs/{task_code}/run", None, token or ADMIN)


def export_csv(params):
    return call_csv("/api/admin/job-runs/export?" + urllib.parse.urlencode(params), ADMIN)


def card_of(body, task_code):
    for card in (body or {}).get("cards") or []:
        if (card.get("taskCode") or "") == task_code:
            return card
    return {}


def new_run_rows():
    """本套基线之后的流水（全租户，裸 SQL 不带租户条件）。"""
    rows = db_rows(
        "SELECT id, task_code, trigger_type, status, tenant_id, affected_count, "
        "COALESCE(operator, ''), COALESCE(detail, ''), COALESCE(error, '') "
        f"FROM sys_job_run WHERE id > {BASE_RUN_ID} ORDER BY id")
    return rows or []


def new_runs_of(task_code, trigger_type=None):
    out = []
    for row in new_run_rows():
        if row[1] != task_code:
            continue
        if trigger_type is not None and num(row[2]) != trigger_type:
            continue
        out.append(row)
    return out


def run_count():
    return num(db_scalar("SELECT COUNT(*) FROM sys_job_run"))


def order_status(order_id):
    return num(db_scalar(f"SELECT status FROM oms_order WHERE id = {order_id}"))


def wait_status(order_id, expected, timeout=75):
    """等订单流转到目标状态：定时任务可能比手动触发先动手，两边都算通过。"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        if order_status(order_id) == expected:
            return True
        time.sleep(3)
    return order_status(order_id) == expected


# ---------- 鉴权与造数 ----------
def login(username, password, tenant_code=None):
    body = {"username": username, "password": password}
    if tenant_code:
        body["tenantCode"] = tenant_code
    st, r = call("POST", "/api/auth/login", body)
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"登录失败（{username} / {tenant_code or '平台'}）：{st} {r}")
    return token


def ensure_shop(code):
    """本套自备子店：CI 的干净库里没有 `yunqi`（那是开发库遗留的演示店），
    不能指望别的套件留下一个启用子店。这里幂等地建/复用 `job88`——已有就把它启用，
    没有就新建（建店顺带建店长账号 admin / 管理员密码），清场时保留不删（编码唯一且不可改）。"""
    st, r = call("GET", "/api/admin/tenants", None, ADMIN)
    rows = data_of((st, r)) or []
    if isinstance(rows, dict):
        rows = rows.get("records") or []
    hit = next((row for row in rows if (row.get("code") or "").lower() == code), None)
    if hit:
        if num(hit.get("status")) != 1:
            st, r = call("PUT", f"/api/admin/tenants/{hit.get('id')}/status", {"status": 1}, ADMIN)
            if code_of((st, r)) != 0:
                sys.exit(f"启用台账回归子店失败：{st} {r}")
        return hit
    st, r = call("POST", "/api/admin/tenants",
                 {"code": code, "name": f"台账回归店{TAG[-4:]}", "contact": "e2e",
                  "adminUsername": ADMIN_USER, "adminPassword": ADMIN_PASSWORD}, ADMIN)
    if code_of((st, r)) != 0:
        sys.exit(f"新建台账回归子店失败：{st} {r}")
    return data_of((st, r)) or {}


def new_member():
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"台账{TAG[-4:]}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册台账测试会员失败：{phone} -> {st} {r}")
    return token


def pick_sku():
    rows = db_rows("SELECT id, stock, locked_stock FROM pms_sku WHERE status = 1 AND deleted = 0 "
                   "AND stock >= 10 ORDER BY id LIMIT 1") or []
    if not rows:
        sys.exit("演示数据里没有库存 ≥ 10 的在售 SKU，请先 ./scripts/dev.sh demo")
    return int(rows[0][0]), int(rows[0][1]), int(rows[0][2])


def place_order(qty=2):
    call("DELETE", "/api/cart/clear", None, MEMBER)
    st, r = call("POST", "/api/cart/items", {"skuId": SKU_ID, "quantity": qty}, MEMBER)
    if code_of((st, r)) != 0:
        sys.exit(f"加入购物车失败：{st} {r}")
    st, r = call("POST", "/api/orders", {"skuIds": [SKU_ID]}, MEMBER)
    order_id = (data_of((st, r)) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{st} {r}")
    Created["orders"].append(order_id)
    Created["order_nos"].append(db_scalar(f"SELECT order_no FROM oms_order WHERE id = {order_id}"))
    return order_id


# ---------- 0. 前置 ----------
ADMIN = login(ADMIN_USER, ADMIN_PASSWORD)
ensure_shop(SHOP_CODE)
SHOP = login(ADMIN_USER, ADMIN_PASSWORD, SHOP_CODE)
MEMBER = new_member()
SKU_ID, STOCK_BASE, LOCK_BASE = pick_sku()
SHOP_TENANT = num(db_scalar(f"SELECT id FROM sys_tenant WHERE code = '{SHOP_CODE}'"))
BASE_RUN_ID = num(db_scalar("SELECT COALESCE(MAX(id), 0) FROM sys_job_run"))
BASE_RUN_COUNT = run_count()
BASE_STOCK_COUNT = num(db_scalar("SELECT COUNT(*) FROM pms_stock_log"))

print(f"[info] TAG={TAG} SKU={SKU_ID} 库存基线={STOCK_BASE}/{LOCK_BASE} "
      f"流水基线 id>{BASE_RUN_ID} 共 {BASE_RUN_COUNT} 行 子店租户={SHOP_TENANT}")

check("平台管理员登录成功", bool(ADMIN))
check("子店管理员登录成功", bool(SHOP))
check("子店租户 id 为正数（非平台自营）", SHOP_TENANT > 0, SHOP_TENANT)

# ---------- 1. 概览五卡 ----------
st, r = summary(7)
body = data_of((st, r)) or {}
check("概览接口可用", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
cards = body.get("cards") or []
check("五张卡固定顺序", [c.get("taskCode") for c in cards] == CODES, [c.get("taskCode") for c in cards])
check("五张卡中文名与 JobCodes 一致",
      [c.get("taskName") for c in cards] == [NAMES[c0] for c0 in CODES],
      [c.get("taskName") for c in cards])
check("五张卡 scope：逐店铺 1 / 全局 2",
      [c.get("scope") for c in cards] == [SCOPE[c0] for c0 in CODES],
      [c.get("scope") for c in cards])
check("前四张卡 hasRun 均为 true（本套跑过）", all(c.get("hasRun") for c in cards[:4]),
      [c.get("hasRun") for c in cards[:4]])
check("第五张卡是巡检且结构完整（不假设已跑过）",
      len(cards) == 5 and cards[4].get("taskCode") == "CONSISTENCY_CHECK"
      and "hasRun" in cards[4], cards[4] if len(cards) == 5 else cards)
check("每张卡 lastStatus ∈ {2,3}", all(c.get("lastStatus") in (2, 3) for c in cards),
      [c.get("lastStatus") for c in cards])
check("每张卡最近执行时间非空", all(c.get("lastStartedAt") for c in cards),
      [c.get("lastStartedAt") for c in cards])
check("成功率与累计计数自洽（90.0 = (100-10)/100）",
      all(
          (c.get("successRate") is None) == (num(c.get("totalRuns")) == 0)
          and (c.get("successRate") is None
               or abs(float(c.get("successRate"))
                      - round((num(c.get("totalRuns")) - num(c.get("failedRuns")))
                              * 100.0 / num(c.get("totalRuns")), 1)) < 0.05)
          for c in cards
      ), [(c.get("totalRuns"), c.get("failedRuns"), c.get("successRate")) for c in cards])
check("stats.days 回显 7 且计数非负",
      num((body.get("stats") or {}).get("days")) == 7
      and num((body.get("stats") or {}).get("runs")) >= 0, body.get("stats"))
check("generatedAt 非空", bool(body.get("generatedAt")), body.get("generatedAt"))
check("days=5 回落 7", num(((data_of(summary(5)) or {}).get("stats") or {}).get("days")) == 7)
check("days=0 回落 7", num(((data_of(summary(0)) or {}).get("stats") or {}).get("days")) == 7)
check("days=30 不被归一", num(((data_of(summary(30)) or {}).get("stats") or {}).get("days")) == 30)
check("全局任务卡 detail 含阈值文案",
      "到期" in (card_of(body, "TENANT_EXPIRE").get("lastDetail") or ""),
      card_of(body, "TENANT_EXPIRE"))

# ---------- 2. 手动触发（逐租户） ----------
total_before = num(card_of(body, "REFUND_TIMEOUT").get("totalRuns"))
manual_before = len(new_runs_of("REFUND_TIMEOUT", 2))
st, r = run_once("REFUND_TIMEOUT")
res = data_of((st, r)) or {}
check("手动跑售后超时关闭成功", code_of((st, r)) == 0 and num(res.get("status")) == 2, f"{st} {r}")
check("手动触发回显 triggerType=2", num(res.get("triggerType")) == 2, res.get("triggerType"))
check("手动触发 taskName 正确", (res.get("taskName") or "") == NAMES["REFUND_TIMEOUT"], res.get("taskName"))
check("手动触发只跑当前店铺（tenantCount=1）", num(res.get("tenantCount")) == 1, res.get("tenantCount"))
check("手动触发 detail 非空且 error 为空",
      bool(res.get("detail")) and not res.get("error"), f"{res.get('detail')} / {res.get('error')}")
check("手动触发耗时非负", num(res.get("durationMs")) >= 0, res.get("durationMs"))
check("手动触发写一条流水（空跑也写）", len(new_runs_of("REFUND_TIMEOUT", 2)) == manual_before + 1,
      len(new_runs_of("REFUND_TIMEOUT", 2)))
rows = new_runs_of("REFUND_TIMEOUT", 2)
check("手动流水 operator=登录用户名", rows and rows[0][6] == ADMIN_USER, rows)
check("手动流水 status=2 且 affected_count=0",
      rows and num(rows[0][3]) == 2 and num(rows[0][5]) == 0, rows)
check("手动流水租户为平台自营 0", rows and num(rows[0][4]) == 0, rows)

st, r = run_once("REFUND_TIMEOUT")
check("连跑两次都成功（上一条没卡住重入锁）",
      code_of((st, r)) == 0 and num((data_of((st, r)) or {}).get("status")) == 2, f"{st} {r}")
check("累计运行次数不减少",
      num(card_of(data_of(summary(7)) or {}, "REFUND_TIMEOUT").get("totalRuns")) >= total_before + 2,
      f"{total_before} -> {card_of(data_of(summary(7)) or {}, 'REFUND_TIMEOUT').get('totalRuns')}")

st, r = run_once("AUTO_CONFIRM")
check("手动跑自动确认收货成功", code_of((st, r)) == 0 and num((data_of((st, r)) or {}).get("status")) == 2,
      f"{st} {r}")

# ---------- 3. 有影响：订单超时关单 ----------
order_timeout = place_order(qty=2)
check("超时单初始状态为待支付 0", order_status(order_timeout) == 0, order_status(order_timeout))
check("超时单锁定库存 2",
      num(db_scalar(f"SELECT locked_stock FROM pms_sku WHERE id = {SKU_ID}")) == LOCK_BASE + 2,
      db_scalar(f"SELECT locked_stock FROM pms_sku WHERE id = {SKU_ID}"))
sql_exec(f"UPDATE oms_order SET created_at = created_at - INTERVAL 45 MINUTE WHERE id = {order_timeout}")
st, r = run_once("ORDER_TIMEOUT")
check("手动跑订单超时关单成功", code_of((st, r)) == 0 and num((data_of((st, r)) or {}).get("status")) == 2,
      f"{st} {r}")
check("超时单被关闭（已取消 4）", wait_status(order_timeout, 4), order_status(order_timeout))
check("关闭时间已落库",
      db_scalar(f"SELECT cancel_time FROM oms_order WHERE id = {order_timeout}") not in (None, "", "NULL"),
      db_scalar(f"SELECT cancel_time FROM oms_order WHERE id = {order_timeout}"))
check("锁定库存回补到基线",
      num(db_scalar(f"SELECT locked_stock FROM pms_sku WHERE id = {SKU_ID}")) == LOCK_BASE,
      db_scalar(f"SELECT locked_stock FROM pms_sku WHERE id = {SKU_ID}"))
affected_order = [row for row in new_runs_of("ORDER_TIMEOUT") if num(row[5]) >= 1]
check("流水里存在 affected_count≥1 的关单记录（谁触发都算）", len(affected_order) >= 1, new_runs_of("ORDER_TIMEOUT"))
check("该流水摘要含「已关闭超时订单」与笔数",
      affected_order and "已关闭超时订单" in affected_order[0][7] and re.search(r"\d+ 笔", affected_order[0][7]),
      affected_order[0][7] if affected_order else "")

# ---------- 4. 有影响：自动确认收货 ----------
auto_order = place_order(qty=1)
st, r = call("PUT", f"/api/orders/{auto_order}/pay", None, MEMBER)
check("第二单支付成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
st, r = call("PUT", f"/api/admin/orders/{auto_order}/ship",
             {"company": "顺丰速运", "trackingNo": f"SF{TAG}0001"}, ADMIN)
check("第二单发货成功（状态 2）", code_of((st, r)) == 0 and order_status(auto_order) == 2,
      f"{st} {msg_of((st, r))} / {order_status(auto_order)}")
sql_exec(f"UPDATE oms_order SET ship_time = ship_time - INTERVAL 11 DAY WHERE id = {auto_order}")
sql_exec(f"UPDATE oms_order SET created_at = created_at - INTERVAL 11 DAY WHERE id = {auto_order}")
st, r = run_once("AUTO_CONFIRM")
check("手动跑自动确认收货成功（第二次）",
      code_of((st, r)) == 0 and num((data_of((st, r)) or {}).get("status")) == 2, f"{st} {r}")
check("发货满 10 天的订单转已完成 3", wait_status(auto_order, 3), order_status(auto_order))
check("确认收货时间已落库",
      db_scalar(f"SELECT finish_time FROM oms_order WHERE id = {auto_order}") not in (None, "", "NULL"),
      db_scalar(f"SELECT finish_time FROM oms_order WHERE id = {auto_order}"))
affected_auto = [row for row in new_runs_of("AUTO_CONFIRM") if num(row[5]) >= 1]
check("流水里存在 affected_count≥1 的确认收货记录", len(affected_auto) >= 1, new_runs_of("AUTO_CONFIRM"))
check("该流水摘要含「已自动确认收货」",
      affected_auto and "已自动确认收货" in affected_auto[0][7],
      affected_auto[0][7] if affected_auto else "")

# ---------- 5. 子店与全局任务 ----------
count_before_403 = run_count()
st, r = run_once("TENANT_EXPIRE", SHOP)
check("子店手动跑全局任务 403", code_of((st, r)) == 403 or st == 403, f"{st} {code_of((st, r))} {msg_of((st, r))}")
check("403 文案为「仅平台超管可手动执行该任务」",
      msg_of((st, r)) == "仅平台超管可手动执行该任务", msg_of((st, r)))
check("403 不写流水", run_count() == count_before_403, f"{count_before_403} -> {run_count()}")

st, r = run_once("REFUND_TIMEOUT", SHOP)
res = data_of((st, r)) or {}
check("子店手动跑逐店铺任务成功", code_of((st, r)) == 0 and num(res.get("status")) == 2, f"{st} {r}")
check("子店手动只跑自己一家（tenantCount=1）", num(res.get("tenantCount")) == 1, res.get("tenantCount"))
shop_rows = [row for row in new_runs_of("REFUND_TIMEOUT", 2) if num(row[4]) == SHOP_TENANT]
check("子店流水落在自己的 tenant_id 上", len(shop_rows) == 1, shop_rows)

st, r = run_once("TENANT_EXPIRE")
res = data_of((st, r)) or {}
check("平台超管可手动跑全局任务", code_of((st, r)) == 0 and num(res.get("status")) == 2, f"{st} {r}")
check("全局任务 tenantCount=1（全局只跑一次，不遍历店铺）",
      num(res.get("tenantCount")) == 1, res.get("tenantCount"))
platform_rows = [row for row in new_runs_of("TENANT_EXPIRE", 2) if num(row[4]) == 0]
check("全局任务手动流水 trigger_type=2 且租户 0", len(platform_rows) == 1, platform_rows)

# ---------- 6. 参数边界 ----------
st, r = run_once("NOPE")
check("未知任务编码手动触发 code 1000", code_of((st, r)) == 1000, f"{st} {r}")
check("未知任务编码文案为「未知的任务编码」", msg_of((st, r)) == "未知的任务编码", msg_of((st, r)))
st, r = runs({"taskCode": "NOPE"})
check("未知任务编码查列表 code 1000", code_of((st, r)) == 1000, f"{st} {r}")
st, r = runs({"status": 9, "triggerType": 9})
check("status / triggerType 越界视为不筛选", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
st, r = runs({"taskCode": "ORDER_TIMEOUT", "status": 2})
check("taskCode + status 组合筛选可用", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

# ---------- 7. 流水列表 ----------
st, r = runs({"taskCode": "REFUND_TIMEOUT", "days": 7})
page = data_of((st, r)) or {}
records = page.get("records") or []
check("按 taskCode 筛选后全是该任务",
      code_of((st, r)) == 0 and records and all((x.get("taskCode") or "") == "REFUND_TIMEOUT" for x in records),
      [x.get("taskCode") for x in records][:5])
check("列表按开始时间倒序",
      len(records) < 2 or str(records[0].get("startedAt")) >= str(records[1].get("startedAt")),
      [str(records[0].get("startedAt")), str(records[1].get("startedAt"))] if len(records) > 1 else "")
check("流水字段齐全（taskName/triggerType/status/tenantCount/operator）",
      records and all(records[0].get(k) is not None
                      for k in ("taskName", "triggerType", "status", "tenantCount", "affectedCount",
                                "durationMs", "startedAt", "finishedAt", "operator")), records[0])
st, r = runs({"triggerType": 2, "days": 7})
check("按 triggerType=2 筛选后全是手动",
      all(num(x.get("triggerType")) == 2 for x in (data_of((st, r)) or {}).get("records") or []),
      [(x.get("taskCode"), x.get("triggerType")) for x in (data_of((st, r)) or {}).get("records") or []][:5])
st, r = runs({"days": 7, "pageNo": 1, "pageSize": 2})
page = data_of((st, r)) or {}
check("pageSize=2 只返回 2 行以内", len(page.get("records") or []) <= 2, len(page.get("records") or []))
check("pageSize=2 时 total 仍为全量", num(page.get("total")) >= 1, page.get("total"))
st, r = runs({"days": 7, "pageNo": 1, "pageSize": 999})
check("pageSize 超 100 被截断", len((data_of((st, r)) or {}).get("records") or []) <= 100,
      len((data_of((st, r)) or {}).get("records") or []))

# ---------- 8. 导出 ----------
st, ctype, disp, text = export_csv({"days": 7})
check("导出 200 且 Content-Type 为 CSV", st == 200 and "text/csv" in ctype, f"{st} {ctype}")
check("导出附件名含 job-runs", "job-runs" in disp, disp)
check("导出带 UTF-8 BOM", text.startswith("\ufeff"), repr(text[:6]))
parsed = list(csv.reader(io.StringIO(text.lstrip("\ufeff"))))
header = parsed[0] if parsed else []
check("表头 10 列且列名固定",
      header == ["startedAt", "taskCode", "taskName", "triggerType", "status", "durationMs",
                 "tenantCount", "affectedCount", "operator", "message"], header)
check("导出数据行数与列表 total 一致",
      len(parsed) - 1 == num((data_of(runs({"days": 7, "pageNo": 1, "pageSize": 1})) or {}).get("total")),
      f"{len(parsed) - 1} / {(data_of(runs({'days': 7, 'pageNo': 1, 'pageSize': 1})) or {}).get('total')}")
rows_text = "\n".join(",".join(cell for cell in line) for line in parsed[1:])
check("导出枚举已中文化（手动 / 成功）", "手动" in rows_text and "成功" in rows_text, rows_text[:120])
check("导出含中文任务名", any(n in rows_text for n in NAMES.values()), rows_text[:120])
st2, _, _, text2 = export_csv({"days": 7, "triggerType": 2})
parsed2 = list(csv.reader(io.StringIO(text2.lstrip("\ufeff"))))
check("同条件导出与列表行数相等（triggerType=2）",
      len(parsed2) - 1 == num((data_of(runs({"days": 7, "triggerType": 2, "pageNo": 1, "pageSize": 1}))
                              or {}).get("total")),
      f"{len(parsed2) - 1}")
st3, _, _, text3 = export_csv({"days": 7, "taskCode": "REFUND_TIMEOUT"})
check("导出可按 taskCode 过滤",
      st3 == 200 and all(line[1] == "REFUND_TIMEOUT"
                         for line in list(csv.reader(io.StringIO(text3.lstrip("\ufeff"))))[1:]),
      text3[:120])

# ---------- 9. 权限 ----------
st, r = call("GET", "/api/admin/job-runs/summary?days=7")
check("匿名调概览 401", st == 401 or code_of((st, r)) == 401, f"{st} {msg_of((st, r))}")
st, r = call("GET", "/api/admin/job-runs/summary?days=7", None, MEMBER)
check("会员调概览 403", st == 403 or code_of((st, r)) == 403, f"{st} {msg_of((st, r))}")
st, r = call("POST", "/api/admin/job-runs/REFUND_TIMEOUT/run")
check("匿名手动触发 401", st == 401 or code_of((st, r)) == 401, f"{st} {msg_of((st, r))}")
st, r = call("POST", "/api/admin/job-runs/REFUND_TIMEOUT/run", None, MEMBER)
check("会员手动触发 403", st == 403 or code_of((st, r)) == 403, f"{st} {msg_of((st, r))}")
st, _, _, _ = call_csv("/api/admin/job-runs/export?days=7")
check("匿名调导出 401", st == 401, st)
st, _, _, _ = call_csv("/api/admin/job-runs/export?days=7", MEMBER)
check("会员调导出 403", st == 403, st)
st, r = runs({"days": 7}, MEMBER)
check("会员查列表 403", st == 403 or code_of((st, r)) == 403, f"{st} {msg_of((st, r))}")

# ---------- 10. 清场 ----------
order_ids = sorted(set(Created["orders"]))
order_nos = [no for no in Created["order_nos"] if no]
ids = ",".join(map(str, order_ids))
pkg_ids = db_scalar(f"SELECT GROUP_CONCAT(id) FROM oms_order_package WHERE order_id IN ({ids})") or ""
sql_exec(f"DELETE FROM oms_order_package_item WHERE package_id IN ({pkg_ids or 0});")
sql_exec(f"DELETE FROM oms_order_package WHERE order_id IN ({ids});")
sql_exec(f"DELETE FROM oms_order_item WHERE order_id IN ({ids});")
sql_exec(f"DELETE FROM oms_pay_record WHERE order_id IN ({ids});")
if order_nos:
    sql_exec("DELETE FROM pms_stock_log WHERE order_no IN (%s);"
             % ",".join("'%s'" % no for no in order_nos))
sql_exec(f"DELETE FROM oms_order WHERE id IN ({ids});")
sql_exec(f"UPDATE pms_sku SET stock = {STOCK_BASE}, locked_stock = {LOCK_BASE} WHERE id = {SKU_ID}")

check("清场：本套订单已删",
      num(db_scalar(f"SELECT COUNT(*) FROM oms_order WHERE id IN ({ids})")) == 0)
check("清场：订单明细与包裹已删",
      num(db_scalar(f"SELECT COUNT(*) FROM oms_order_item WHERE order_id IN ({ids})")) == 0
      and num(db_scalar(f"SELECT COUNT(*) FROM oms_order_package WHERE order_id IN ({ids})")) == 0)
check("清场：SKU 库存与锁定回基线",
      num(db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU_ID}")) == STOCK_BASE
      and num(db_scalar(f"SELECT locked_stock FROM pms_sku WHERE id = {SKU_ID}")) == LOCK_BASE,
      db_scalar(f"SELECT stock, locked_stock FROM pms_sku WHERE id = {SKU_ID}"))
check("清场：本套库存流水已删",
      not order_nos
      or num(db_scalar("SELECT COUNT(*) FROM pms_stock_log WHERE order_no IN (%s)"
                       % ",".join("'%s'" % no for no in order_nos))) == 0)

sql_exec(f"DELETE FROM sys_job_run WHERE id > {BASE_RUN_ID}")
check("清场：本套流水已删（id > 基线）",
      num(db_scalar(f"SELECT COUNT(*) FROM sys_job_run WHERE id > {BASE_RUN_ID}")) == 0)
check("清场：流水条数回基线", run_count() == BASE_RUN_COUNT, f"{run_count()} / {BASE_RUN_COUNT}")
check("清场：库存流水总数回基线",
      num(db_scalar("SELECT COUNT(*) FROM pms_stock_log")) == BASE_STOCK_COUNT,
      f"{db_scalar('SELECT COUNT(*) FROM pms_stock_log')} / {BASE_STOCK_COUNT}")

st, r = summary(7)
check("清场后概览仍可用（五卡不因删流水而丢）",
      code_of((st, r)) == 0 and len((data_of((st, r)) or {}).get("cards") or []) == 5, msg_of((st, r)))

passed = sum(1 for ok in RESULTS if ok)
total = len(RESULTS)
print("-" * 60)
print(f"{passed}/{total} 项通过")
if passed != total:
    print("[FAIL] 第 62 套定时任务运行台账回归存在失败项")
    sys.exit(1)
print("第 62 套定时任务运行台账回归全部通过")
