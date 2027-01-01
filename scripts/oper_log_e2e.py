#!/usr/bin/env python3
"""M89 管理端操作审计留痕回归（第 63 套，接口层 + 独立 SQL 核对）。

覆盖：
  权限       —— 匿名 401 / 会员 403（列表 / 概览 / 动作清单 / 导出）
  改成本价   —— 一条留痕：module=goods、action=sku.cost-price、status=1、
                target=sku#skuNo、摘要含改前改后值、detail 含 costBefore/costAfter、
                operator/role/requestUri/httpMethod/costMs 齐备
  调库存     —— DELTA 成功：detail 含 mode/value/stockBefore/stockAfter、库存真减
  调库存失败 —— 接口报错也留痕（status=0、errorMsg 含「库存不足」、摘要退化为注解名）、
                库存未被改动、detail 为空（异常早于业务写摘要）
  批量调库存 —— 2 行 CSV 只留 1 条（循环外层聚合抑制）、detail 含 adjusted/netChange、
                targetNo 为空（整批不对应单个 SKU）、两个 SKU 各 +1
  优惠券启停 —— module=marketing、action=coupon.status、targetNo=券名、摘要含停用
  手动跑任务 —— module=job、action=job.run-manual、targetNo=任务码、detail 含 tenantCount
  店铺启停   —— module=shop、action=tenant.status、targetNo=店铺编码、detail 含 statusBefore/After
  售后拒绝   —— module=refund、action=refund.reject、targetNo=售后单号、
                摘要含原因、detail 含 quantity/amount
  列表查询   —— 默认按 created_at desc,id desc、module/action/status/keyword/targetNo/operator
                筛选逐条命中、未知值视为不筛选、days 只认 1/7/30/90、分页与越界页
  概览       —— days 回显、total/failed/operators/todayTotal 与 SQL 逐项相等、
                byModule 求和 = total、topOperators 首位与 admin 条数一致
  动作清单   —— 本套 7 个动作码都在、模块按固定序（goods→stock→refund→marketing→shop→job）、
                moduleName 中文非空、count>0、days 非法回落
  租户隔离   —— 子店自己的留痕只自己可见：平台列表查不到子店券名、子店列表只有自己那 1 条
  导出 CSV   —— BOM + 12 列表头 + text/csv + Content-Disposition 含 oper-logs、
                行数与同条件列表 total 一致、status 中文化成「成功/失败」、status=0 过滤生效
  清场       —— 删本套留痕（id > 基线）与造数（券/售后/订单/明细/支付/库存流水）、
                库存与成本价回基线、子店保持启用、断言 sys_oper_log 行数回基线

口径：
  * 留痕只本店可见——平台自营是 tenant 0、子店是它自己的 tenant_id，两边列表互不可见（R1）。
  * 「失败行摘要退化为注解名」是已知边界：异常在业务写 summary 之前抛出，切面只能用注解里的
    name 兜底，所以这里断言的正是「摘要 == 调库存」而不是业务态摘要。
  * 改成本价、调库存、批量调库存都动 pms_sku，清场必须把 stock 与 cost_price 写回基线，
    否则演示库会越跑越偏（M45 那套的教训）。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh rebuild app   # 需含 V65 审计表
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
    export YICHEN_SHOP_CODE=oper89
"""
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
SHOP_CODE = os.environ.get("YICHEN_SHOP_CODE", "oper89")

RESULTS = []
# TAG 必须定长：末 6 位要能拼进 11 位手机号（见 AGENTS「TAG 也必须定长」）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
SHOP = ""
MEMBER = ""
_PHONE_SEQ = 0
Created = {"orders": [], "order_nos": [], "refunds": [], "coupons": [], "coupon_names": []}

MODULE_ORDER = ["goods", "stock", "refund", "finance", "marketing", "shop", "job"]
ACTIONS = {
    "sku.cost-price": "goods",
    "stock.adjust": "stock",
    "stock.import": "stock",
    "coupon.status": "marketing",
    "job.run-manual": "job",
    "tenant.status": "shop",
    "refund.reject": "refund",
}
EMPTY = [None] + [""] * 14
EXPORT_HEADER = ("createdAt,moduleName,actionName,operatorName,role,targetType,targetNo,"
                 "summary,status,errorMsg,requestUri,costMs")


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


def upload(path, filename, content, token):
    """multipart 上传单个 CSV（urllib 没有现成封装，手工拼边界）。"""
    boundary = "----operlog" + TAG
    head = (f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'
            "Content-Type: text/csv\r\n\r\n").encode()
    body = head + content.encode() + f"\r\n--{boundary}--\r\n".encode()
    req = urllib.request.Request(BASE + path, data=body, method="POST")
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.loads(r.read())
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


def text(value):
    return "" if value is None else str(value)


# ---------- 审计接口 ----------
def page(params=None, token=None):
    query = urllib.parse.urlencode(params or {})
    return call("GET", "/api/admin/oper-logs" + ("?" + query if query else ""), None, token or ADMIN)


def summary(days=7, token=None):
    return call("GET", f"/api/admin/oper-logs/summary?days={days}", None, token or ADMIN)


def actions(days=7, token=None):
    return call("GET", f"/api/admin/oper-logs/actions?days={days}", None, token or ADMIN)


def export_csv(params, token=None):
    return call_csv("/api/admin/oper-logs/export?" + urllib.parse.urlencode(params), token or ADMIN)


def records_of(params=None, token=None):
    return (data_of(page(params, token)) or {}).get("records") or []


def total_of(params=None, token=None):
    return num((data_of(page(params, token)) or {}).get("total"))


def new_logs():
    """基线之后本套产生的留痕（裸 SQL 不带租户条件，用于看全租户）。"""
    return db_rows(
        "SELECT id, tenant_id, module, action, COALESCE(action_name, ''), "
        "COALESCE(operator_name, ''), COALESCE(role, ''), COALESCE(target_type, ''), "
        f"COALESCE(target_no, ''), COALESCE(summary, ''), COALESCE(detail, ''), status, "
        f"COALESCE(error_msg, ''), COALESCE(request_uri, ''), COALESCE(http_method, '') "
        f"FROM sys_oper_log WHERE id > {BASE_ID} ORDER BY id") or []


def logs_of(action=None, module=None):
    out = []
    for row in new_logs():
        if action is not None and row[3] != action:
            continue
        if module is not None and row[2] != module:
            continue
        out.append(row)
    return out


def log_count():
    return num(db_scalar("SELECT COUNT(*) FROM sys_oper_log"))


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
    """本套自备子店：干净库里没有现成子店，幂等建/复用并保证启用。"""
    st, r = call("GET", "/api/admin/tenants", None, ADMIN)
    rows = data_of((st, r)) or []
    if isinstance(rows, dict):
        rows = rows.get("records") or []
    hit = next((row for row in rows if (row.get("code") or "").lower() == code), None)
    if hit:
        if num(hit.get("status")) != 1:
            st, r = call("PUT", f"/api/admin/tenants/{hit.get('id')}/status", {"status": 1}, ADMIN)
            if code_of((st, r)) != 0:
                sys.exit(f"启用审计回归子店失败：{st} {r}")
        return hit
    st, r = call("POST", "/api/admin/tenants",
                 {"code": code, "name": f"审计回归店{TAG[-4:]}", "contact": "e2e",
                  "adminUsername": ADMIN_USER, "adminPassword": ADMIN_PASSWORD}, ADMIN)
    if code_of((st, r)) != 0:
        sys.exit(f"新建审计回归子店失败：{st} {r}")
    return data_of((st, r)) or {}


def new_member():
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"审计{TAG[-4:]}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册审计测试会员失败：{phone} -> {st} {r}")
    return token


def sku_rows(limit=2):
    rows = db_rows("SELECT id, sku_no, stock, COALESCE(cost_price, ''), COALESCE(locked_stock, 0) "
                   "FROM pms_sku WHERE status = 1 AND deleted = 0 AND stock >= 10 "
                   f"AND tenant_id = 0 ORDER BY id LIMIT {limit}") or []
    if len(rows) < limit:
        sys.exit("演示数据里库存 ≥ 10 的在售 SKU 不足，请先 ./scripts/dev.sh demo")
    return [{"id": int(row[0]), "sku_no": row[1], "stock": int(row[2]),
             "cost": None if row[3] in ("", "NULL") else float(row[3])} for row in rows]


def paid_order(qty=1):
    call("DELETE", "/api/cart/clear", None, MEMBER)
    st, r = call("POST", "/api/cart/items", {"skuId": SKU1["id"], "quantity": qty}, MEMBER)
    if code_of((st, r)) != 0:
        sys.exit(f"加入购物车失败：{st} {r}")
    st, r = call("POST", "/api/orders", {"skuIds": [SKU1["id"]]}, MEMBER)
    order_id = (data_of((st, r)) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{st} {r}")
    call("PUT", f"/api/orders/{order_id}/pay", token=MEMBER)
    Created["orders"].append(order_id)
    Created["order_nos"].append(db_scalar(f"SELECT order_no FROM oms_order WHERE id = {order_id}"))
    return order_id


def order_item_id(order_id):
    return num(db_scalar(f"SELECT id FROM oms_order_item WHERE order_id = {order_id} ORDER BY id LIMIT 1"))


def new_coupon(token, prefix):
    name = f"{prefix}审计券{TAG[-4:]}"
    st, r = call("POST", "/api/admin/coupons",
                 {"name": name, "type": 1, "thresholdAmount": 100, "discountAmount": 10,
                  "totalCount": 10, "startTime": "2026-01-01T00:00:00",
                  "endTime": "2029-12-31T23:59:59"}, token)
    coupon_id = data_of((st, r))
    if not coupon_id:
        sys.exit(f"新建优惠券失败：{st} {r}")
    Created["coupons"].append(coupon_id)
    Created["coupon_names"].append(name)
    return coupon_id, name


# ---------- 0. 前置 ----------
ADMIN = login(ADMIN_USER, ADMIN_PASSWORD)
shop = ensure_shop(SHOP_CODE)
SHOP_TENANT = num(db_scalar(f"SELECT id FROM sys_tenant WHERE code = '{SHOP_CODE}'"))
SHOP = login(ADMIN_USER, ADMIN_PASSWORD, SHOP_CODE)
MEMBER = new_member()
SKUS = sku_rows(2)
SKU1, SKU2 = SKUS[0], SKUS[1]
BASE_ID = num(db_scalar("SELECT COALESCE(MAX(id), 0) FROM sys_oper_log"))
BASE_COUNT = log_count()
BASE_STOCK_LOG = num(db_scalar("SELECT COUNT(*) FROM pms_stock_log"))
BASE_STOCK_LOG_ID = num(db_scalar("SELECT COALESCE(MAX(id), 0) FROM pms_stock_log"))
TODAY_SQL = "created_at >= curdate()"

print(f"[info] TAG={TAG} SKU={SKU1['id']}/{SKU2['id']} 库存基线={SKU1['stock']}/{SKU2['stock']} "
      f"成本基线={SKU1['cost']} 留痕基线 id>{BASE_ID} 共 {BASE_COUNT} 行 子店租户={SHOP_TENANT}")

check("平台管理员登录成功", bool(ADMIN))
check("子店管理员登录成功", bool(SHOP))
check("子店租户 id 为正数（非平台自营）", SHOP_TENANT > 0, SHOP_TENANT)

# ---------- 1. 权限 ----------
anon_list = call("GET", "/api/admin/oper-logs?days=7")
anon_sum = call("GET", "/api/admin/oper-logs/summary?days=7")
check("匿名查列表 401/403", anon_list[0] in (401, 403), anon_list[0])
check("匿名查概览 401/403", anon_sum[0] in (401, 403), anon_sum[0])
check("会员查列表 403", page({}, MEMBER)[0] == 403, page({}, MEMBER)[0])
check("会员查概览 403", summary(7, MEMBER)[0] == 403, summary(7, MEMBER)[0])
check("会员查动作清单 403", actions(7, MEMBER)[0] == 403, actions(7, MEMBER)[0])
check("会员导出 403", export_csv({"days": 7}, MEMBER)[0] == 403, export_csv({"days": 7}, MEMBER)[0])

# ---------- 2. 改成本价 ----------
st, r = call("PUT", f"/api/admin/skus/{SKU1['id']}/cost-price", {"costPrice": 12.34}, ADMIN)
check("改成本价成功", code_of((st, r)) == 0, f"{st} {r}")
rows = logs_of("sku.cost-price")
check("改成本价留痕恰好 1 条", len(rows) == 1, len(rows))
row = rows[0] if rows else EMPTY
check("改成本价 module=goods", text(row[2]) == "goods" if row else False, row[2] if row else "")
check("改成本价 action_name=改成本价", "成本价" in text(row[4]) if row else False, row[4] if row else "")
check("改成本价 status=1", num(row[11]) == 1 if row else False, row[11] if row else "")
check("改成本价 target=sku#skuNo",
      text(row[7]) == "sku" and text(row[8]) == SKU1["sku_no"], f"{row[7] if row else ''} {row[8] if row else ''}")
check("改成本价摘要含改前改后值",
      "12.34" in text(row[9]) and ("未维护" in text(row[9]) if SKU1["cost"] is None else True),
      row[9] if row else "")
check("改成本价 detail 含 costBefore/costAfter",
      "costAfter=12.34" in text(row[10]) and "costBefore=" in text(row[10]), row[10] if row else "")
check("改成本价 operator/role 已快照",
      text(row[5]) == ADMIN_USER and text(row[6]) == "ADMIN", f"{row[5] if row else ''} {row[6] if row else ''}")
check("改成本价 requestUri/httpMethod 已记",
      text(row[13]) == f"/api/admin/skus/{SKU1['id']}/cost-price" and text(row[14]) == "PUT",
      f"{row[13] if row else ''} {row[14] if row else ''}")
check("改成本价 costMs 非负",
      int(text(db_scalar(f"SELECT cost_ms FROM sys_oper_log WHERE id = {row[0]}")) or -1) >= 0 if row else False)
check("改成本价落库生效",
      str(db_scalar(f"SELECT cost_price FROM pms_sku WHERE id = {SKU1['id']}")) in ("12.34", "12.34000000"),
      db_scalar(f"SELECT cost_price FROM pms_sku WHERE id = {SKU1['id']}"))

# ---------- 3. 调库存（成功） ----------
st, r = call("PUT", f"/api/admin/skus/{SKU1['id']}/stock", {"mode": "DELTA", "value": -5}, ADMIN)
check("调库存 DELTA -5 成功", code_of((st, r)) == 0, f"{st} {r}")
rows = logs_of("stock.adjust")
ok_rows = [x for x in rows if num(x[11]) == 1]
check("调库存成功留痕 1 条", len(ok_rows) == 1, len(ok_rows))
row = ok_rows[0] if ok_rows else EMPTY
check("调库存 detail 含 mode/value/前后值",
      all(seg in text(row[10]) for seg in ("mode=DELTA", "value=-5", "stockBefore=", "stockAfter=")),
      row[10] if row else "")
check("调库存摘要含前后值",
      f"从 {SKU1['stock']} 调成 {SKU1['stock'] - 5}" in text(row[9]), row[9] if row else "")
check("调库存 target=sku#skuNo", text(row[8]) == SKU1["sku_no"], row[8] if row else "")
check("调库存后库存真减 5",
      num(db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU1['id']}")) == SKU1["stock"] - 5,
      db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU1['id']}"))

# ---------- 4. 调库存（失败也留痕） ----------
st, r = call("PUT", f"/api/admin/skus/{SKU1['id']}/stock", {"mode": "DELTA", "value": -999999}, ADMIN)
check("调库存 DELTA 超量被拒（非 0 响应）", code_of((st, r)) != 0, f"{st} {r}")
check("失败响应含「库存不足」", "库存不足" in msg_of((st, r)), msg_of((st, r)))
rows = logs_of("stock.adjust")
fail_rows = [x for x in rows if num(x[11]) == 0]
check("失败也留痕 1 条（status=0）", len(fail_rows) == 1, len(fail_rows))
row = fail_rows[0] if fail_rows else EMPTY
check("失败行 errorMsg 含「库存不足」", "库存不足" in text(row[12]), row[12] if row else "")
check("失败行摘要退化为注解名「调库存」", text(row[9]) == "调库存", row[9] if row else "")
check("失败行 detail 为空（异常早于业务写摘要）", text(row[10]) == "", row[10] if row else "")
check("失败未改动库存",
      num(db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU1['id']}")) == SKU1["stock"] - 5,
      db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU1['id']}"))

# ---------- 5. 批量调库存（整批只 1 条） ----------
csv_text = ("skuNo,mode,value\n"
            f"{SKU1['sku_no']},DELTA,1\n"
            f"{SKU2['sku_no']},DELTA,1\n")
st, r = upload("/api/admin/skus/stock/import", f"stock-{TAG}.csv", csv_text, ADMIN)
check("批量调库存 2 行执行成功", code_of((st, r)) == 0, f"{st} {r}")
body = data_of((st, r)) or {}
check("批量调库存 adjusted=2", num(body.get("adjusted")) == 2, body)
check("批量调库存净变化=2", num(body.get("netChange")) == 2, body)
rows = logs_of("stock.import")
check("批量调库存整批只留 1 条", len(rows) == 1, len(rows))
row = rows[0] if rows else EMPTY
check("批量调库存 module=stock", text(row[2]) == "stock" if row else False, row[2] if row else "")
check("批量调库存 detail 含 adjusted/netChange",
      "adjusted=2" in text(row[10]) and "netChange=" in text(row[10]), row[10] if row else "")
check("批量调库存 targetNo 为空（整批不对应单个 SKU）", text(row[8]) == "", row[8] if row else "")
check("批量调库存未逐行各记一条（不出现 stock.adjust 新增）",
      len([x for x in logs_of("stock.adjust") if num(x[11]) == 1]) == 1,
      len([x for x in logs_of("stock.adjust") if num(x[11]) == 1]))
check("两个 SKU 各 +1 落库",
      num(db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU2['id']}")) == SKU2["stock"] + 1,
      db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU2['id']}"))

# ---------- 6. 优惠券启停 ----------
COUPON_ID, COUPON_NAME = new_coupon(ADMIN, "平台")
st, r = call("PUT", f"/api/admin/coupons/{COUPON_ID}/status", {"status": 0}, ADMIN)
check("平台停用优惠券成功", code_of((st, r)) == 0, f"{st} {r}")
rows = logs_of("coupon.status")
platform_coupon = [x for x in rows if num(x[1]) == 0]
check("优惠券启停留痕 1 条（平台租户）", len(platform_coupon) == 1, len(platform_coupon))
row = platform_coupon[0] if platform_coupon else EMPTY
check("优惠券启停 module=marketing", text(row[2]) == "marketing" if row else False, row[2] if row else "")
check("优惠券启停 targetNo=券名", text(row[8]) == COUPON_NAME, f"{row[8] if row else ''} / {COUPON_NAME}")
check("优惠券启停摘要含「停用」", "停用" in text(row[9]), row[9] if row else "")
check("优惠券启停 detail 含 statusAfter",
      "statusAfter=停用" in text(row[10]), row[10] if row else "")

# ---------- 7. 手动跑任务 ----------
st, r = call("POST", "/api/admin/job-runs/ORDER_TIMEOUT/run", None, ADMIN)
check("手动执行 ORDER_TIMEOUT 成功", code_of((st, r)) == 0, f"{st} {r}")
rows = logs_of("job.run-manual")
check("手动执行任务留痕 1 条", len(rows) == 1, len(rows))
row = rows[0] if rows else EMPTY
check("手动执行任务 module=job", text(row[2]) == "job" if row else False, row[2] if row else "")
check("手动执行任务 targetNo=任务码", text(row[8]) == "ORDER_TIMEOUT", row[8] if row else "")
check("手动执行任务 detail 含 tenantCount",
      "tenantCount=" in text(row[10]), row[10] if row else "")

# ---------- 8. 店铺启停 ----------
st, r = call("PUT", f"/api/admin/tenants/{shop.get('id')}/status", {"status": 0}, ADMIN)
check("平台停用子店成功", code_of((st, r)) == 0, f"{st} {r}")
rows = logs_of("tenant.status")
check("店铺启停留痕 1 条", len(rows) == 1, len(rows))
row = rows[0] if rows else EMPTY
check("店铺启停 module=shop", text(row[2]) == "shop" if row else False, row[2] if row else "")
check("店铺启停 targetNo=店铺编码", text(row[8]) == SHOP_CODE, f"{row[8] if row else ''} / {SHOP_CODE}")
check("店铺启停 detail 含 statusBefore/statusAfter",
      "statusBefore=1" in text(row[10]) and "statusAfter=0" in text(row[10]), row[10] if row else "")
st, r = call("PUT", f"/api/admin/tenants/{shop.get('id')}/status", {"status": 1}, ADMIN)
check("恢复启用子店成功", code_of((st, r)) == 0, f"{st} {r}")
check("店铺启停两次共 2 条留痕", len(logs_of("tenant.status")) == 2, len(logs_of("tenant.status")))

# ---------- 9. 售后拒绝 ----------
ORDER_ID = paid_order(1)
ITEM_ID = order_item_id(ORDER_ID)
st, r = call("POST", f"/api/orders/{ORDER_ID}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_ID, "quantity": 1}], "reason": "不想要了"}, MEMBER)
refund_body = data_of((st, r)) or {}
REFUND_ID = refund_body.get("id")
if not REFUND_ID:
    sys.exit(f"申请售后失败：{st} {r}")
Created["refunds"].append(REFUND_ID)
REFUND_NO = db_scalar(f"SELECT refund_no FROM oms_refund WHERE id = {REFUND_ID}")
st, r = call("POST", f"/api/admin/refunds/{REFUND_ID}/reject",
             {"rejectReason": "已超过售后范围"}, ADMIN)
check("拒绝售后成功", code_of((st, r)) == 0, f"{st} {r}")
rows = logs_of("refund.reject")
check("售后拒绝留痕 1 条", len(rows) == 1, len(rows))
row = rows[0] if rows else EMPTY
check("售后拒绝 module=refund", text(row[2]) == "refund" if row else False, row[2] if row else "")
check("售后拒绝 targetNo=售后单号", text(row[8]) == REFUND_NO, f"{row[8] if row else ''} / {REFUND_NO}")
check("售后拒绝摘要含拒绝原因", "已超过售后范围" in text(row[9]), row[9] if row else "")
check("售后拒绝 detail 含 quantity/amount",
      "quantity=1" in text(row[10]) and "amount=" in text(row[10]), row[10] if row else "")
check("售后拒绝未改动售后单状态为已拒绝",
      num(db_scalar(f"SELECT status FROM oms_refund WHERE id = {REFUND_ID}")) == 2,
      db_scalar(f"SELECT status FROM oms_refund WHERE id = {REFUND_ID}"))

# ---------- 10. 子店自己造一条（租户隔离） ----------
SHOP_COUPON_ID, SHOP_COUPON_NAME = new_coupon(SHOP, "子店")
st, r = call("PUT", f"/api/admin/coupons/{SHOP_COUPON_ID}/status", {"status": 0}, SHOP)
check("子店停用自己优惠券成功", code_of((st, r)) == 0, f"{st} {r}")
shop_rows = [x for x in logs_of("coupon.status") if num(x[1]) == SHOP_TENANT]
check("子店留痕落在子店租户", len(shop_rows) == 1, len(shop_rows))

mine = total_of({"days": 1}, ADMIN)
shop_total = total_of({"days": 1}, SHOP)
check("子店列表只看到自己那 1 条", shop_total == 1, shop_total)
check("平台列表看不到子店留痕（keyword=子店券名 0 条）",
      total_of({"days": 1, "keyword": SHOP_COUPON_NAME}, ADMIN) == 0,
      total_of({"days": 1, "keyword": SHOP_COUPON_NAME}, ADMIN))
check("子店列表看不到平台留痕（keyword=平台券名 0 条）",
      total_of({"days": 1, "keyword": COUPON_NAME}, SHOP) == 0,
      total_of({"days": 1, "keyword": COUPON_NAME}, SHOP))
check("平台列表 keyword=平台券名命中 1 条",
      total_of({"days": 1, "keyword": COUPON_NAME}, ADMIN) == 1,
      total_of({"days": 1, "keyword": COUPON_NAME}, ADMIN))

# ---------- 11. 列表查询 ----------
mine_rows = records_of({"days": 1, "pageSize": 100}, ADMIN)
# 全量回归时库里已有前面套件留下的留痕（total 可能远大于一页），故只断言「返回条数 = min(pageSize, total)」
check("列表返回条数 = min(pageSize, total)", len(mine_rows) == min(100, mine), f"{len(mine_rows)} / {mine}")
check("列表默认按时间倒序（首行 id 最大）",
      mine_rows and num(mine_rows[0]["id"]) == max(num(x["id"]) for x in mine_rows),
      mine_rows[0]["id"] if mine_rows else "")
check("列表行带 moduleName 中文名",
      all(x.get("moduleName") for x in mine_rows), [x.get("moduleName") for x in mine_rows][:5])
check("列表行 status 只有 0/1", all(num(x["status"]) in (0, 1) for x in mine_rows),
      sorted({num(x["status"]) for x in mine_rows}))
check("module=goods 只返回 goods",
      all(x["module"] == "goods" for x in records_of({"days": 1, "module": "goods"}, ADMIN)),
      [x["module"] for x in records_of({"days": 1, "module": "goods"}, ADMIN)])
check("action=stock.adjust 只返回该动作",
      all(x["action"] == "stock.adjust" for x in records_of({"days": 1, "action": "stock.adjust"}, ADMIN)),
      [x["action"] for x in records_of({"days": 1, "action": "stock.adjust"}, ADMIN)])
bad = records_of({"days": 1, "status": 0}, ADMIN)
check("status=0 只返回失败行", bad and all(num(x["status"]) == 0 for x in bad), len(bad))
check("status=9 视为不筛选", total_of({"days": 1, "status": 9}, ADMIN) == mine,
      f"{total_of({'days': 1, 'status': 9}, ADMIN)} / {mine}")
check("keyword 命中摘要（调库存）≥2 条",
      total_of({"days": 1, "keyword": "调库存"}, ADMIN) >= 2,
      total_of({"days": 1, "keyword": "调库存"}, ADMIN))
check("keyword 命中对象编码（SKU 号）≥2 条",
      total_of({"days": 1, "keyword": SKU1["sku_no"]}, ADMIN) >= 2,
      total_of({"days": 1, "keyword": SKU1["sku_no"]}, ADMIN))
# 同一 SKU 在其它套件里也被调过库存，故「精确筛选」只断言全命中该编码 + 本套「成功那条」在结果里，
# 不断言总条数（干净库单跑时才是 2 条，全量回归会更多）
tn_rows = records_of({"days": 1, "targetNo": SKU1["sku_no"], "pageSize": 100}, ADMIN)
own_ok_ids = {num(r[0]) for r in new_logs() if r[3] == "stock.adjust" and num(r[11]) == 1}
own_fail_targets = [r[8] for r in new_logs() if r[3] == "stock.adjust" and num(r[11]) == 0]
check("targetNo 精确筛选全命中该 SKU",
      bool(tn_rows) and all(x.get("targetNo") == SKU1["sku_no"] for x in tn_rows),
      [x.get("targetNo") for x in tn_rows][:5])
check("targetNo 精确筛选覆盖本套成功那条 sku.adjust",
      bool(own_ok_ids) and own_ok_ids <= {num(x["id"]) for x in tn_rows},
      f"{len(own_ok_ids)} / {len(tn_rows)}")
# 失败行 target_no 为空：异常在业务写上下文之前抛出（与「失败行摘要退化为注解名」同源）
check("失败行 targetNo 为空（异常早于业务写对象）",
      bool(own_fail_targets) and all(t == "" for t in own_fail_targets), own_fail_targets)
check("operator=admin 命中全部本套行",
      total_of({"days": 1, "operator": ADMIN_USER}, ADMIN) == mine,
      f"{total_of({'days': 1, 'operator': ADMIN_USER}, ADMIN)} / {mine}")
check("未知 module 不报错返回 0 条",
      page({"days": 1, "module": "nope"}, ADMIN)[0] == 200 and total_of({"days": 1, "module": "nope"}, ADMIN) == 0,
      total_of({"days": 1, "module": "nope"}, ADMIN))
check("days=5 回落 7（与 days=7 的 total 相同）",
      total_of({"days": 5}, ADMIN) == total_of({"days": 7}, ADMIN),
      f"{total_of({'days': 5}, ADMIN)} / {total_of({'days': 7}, ADMIN)}")
p1 = records_of({"days": 1, "pageNo": 1, "pageSize": 2}, ADMIN)
p2 = records_of({"days": 1, "pageNo": 2, "pageSize": 2}, ADMIN)
check("分页第一页 2 条", len(p1) == 2, len(p1))
check("分页第二页与第一页不重叠",
      not ({x["id"] for x in p1} & {x["id"] for x in p2}), [x["id"] for x in p1 + p2])
check("翻页 total 不变",
      total_of({"days": 1, "pageNo": 2, "pageSize": 2}, ADMIN) == mine,
      total_of({"days": 1, "pageNo": 2, "pageSize": 2}, ADMIN))
check("越界页返回空 records 但 total 不变",
      records_of({"days": 1, "pageNo": 999, "pageSize": 20}, ADMIN) == []
      and total_of({"days": 1, "pageNo": 999, "pageSize": 20}, ADMIN) == mine)

# ---------- 12. 概览 ----------
st, r = summary(1, ADMIN)
head = data_of((st, r)) or {}
check("概览 days 回显 1", num(head.get("days")) == 1, head.get("days"))
check("概览 total = 平台列表 total", num(head.get("total")) == mine, f"{head.get('total')} / {mine}")
sql_total = num(db_scalar(f"SELECT COUNT(*) FROM sys_oper_log WHERE tenant_id = 0 AND {TODAY_SQL}"))
check("概览 total 与 SQL 当日条数一致", num(head.get("total")) == sql_total, f"{head.get('total')} / {sql_total}")
sql_failed = num(db_scalar(
    f"SELECT COUNT(*) FROM sys_oper_log WHERE tenant_id = 0 AND status = 0 AND {TODAY_SQL}"))
check("概览 failed 与 SQL 当日失败数一致", num(head.get("failed")) == sql_failed,
      f"{head.get('failed')} / {sql_failed}")
sql_ops = num(db_scalar(
    f"SELECT COUNT(DISTINCT operator_name) FROM sys_oper_log WHERE tenant_id = 0 AND {TODAY_SQL}"))
check("概览 operators 与 SQL 当日操作人数一致", num(head.get("operators")) == sql_ops,
      f"{head.get('operators')} / {sql_ops}")
sql_today = num(db_scalar(f"SELECT COUNT(*) FROM sys_oper_log WHERE tenant_id = 0 AND {TODAY_SQL}"))
check("概览 todayTotal 与 SQL 今日一致", num(head.get("todayTotal")) == sql_today,
      f"{head.get('todayTotal')} / {sql_today}")
by_module = head.get("byModule") or []
check("概览 byModule 求和 = total",
      sum(num(x.get("count")) for x in by_module) == num(head.get("total")),
      f"{sum(num(x.get('count')) for x in by_module)} / {head.get('total')}")
check("概览 byModule 每项有中文名与失败数",
      all(x.get("moduleName") and num(x.get("failed")) >= 0 for x in by_module), by_module[:3])
check("概览 byModule 覆盖本套 6 个模块",
      {x.get("module") for x in by_module} >= {"goods", "stock", "refund", "marketing", "shop", "job"},
      sorted(x.get("module") for x in by_module))
top = head.get("topOperators") or []
check("概览操作人排行首位是 admin 且 count = 其条数",
      top and top[0].get("operatorName") == ADMIN_USER
      and num(top[0].get("count")) == num(db_scalar(
          f"SELECT COUNT(*) FROM sys_oper_log WHERE tenant_id = 0 AND operator_name = '{ADMIN_USER}' "
          f"AND {TODAY_SQL}")),
      top[:2])
check("概览 byModule 按 count 降序",
      all(num(by_module[i].get("count")) >= num(by_module[i + 1].get("count"))
          for i in range(len(by_module) - 1)),
      [num(x.get("count")) for x in by_module])

# ---------- 13. 动作清单 ----------
st, r = actions(1, ADMIN)
acts = data_of((st, r)) or []
codes = {x.get("action") for x in acts}
check("动作清单含本套 7 个动作码", codes >= set(ACTIONS), sorted(codes))
check("动作清单每项 moduleName 中文非空",
      all(x.get("moduleName") for x in acts), [x.get("moduleName") for x in acts][:5])
check("动作清单每项 count > 0", all(num(x.get("count")) > 0 for x in acts),
      [(x.get("action"), x.get("count")) for x in acts])
check("动作清单模块按固定序（goods→stock→refund→finance→marketing→shop→job）",
      [MODULE_ORDER.index(x["module"]) for x in acts] == sorted(
          MODULE_ORDER.index(x["module"]) for x in acts),
      [x.get("module") for x in acts])
check("动作清单 actionName 与打点注解一致（sku.cost-price=改成本价）",
      any(x.get("action") == "sku.cost-price" and x.get("actionName") == "改成本价" for x in acts),
      [x.get("actionName") for x in acts if x.get("action") == "sku.cost-price"])
check("动作清单 days 非法回落不报错", actions(5, ADMIN)[0] == 200, actions(5, ADMIN)[0])
sku_act = next((x for x in acts if x.get("action") == "sku.cost-price"), {})
check("动作清单 count 与列表筛选 total 一致",
      num(sku_act.get("count")) == total_of({"days": 1, "action": "sku.cost-price"}, ADMIN),
      f"{sku_act.get('count')} / {total_of({'days': 1, 'action': 'sku.cost-price'}, ADMIN)}")

# ---------- 14. 导出 ----------
st, ctype, disp, csv_text_out = export_csv({"days": 1, "keyword": COUPON_NAME})
check("导出 HTTP 200", st == 200, st)
check("导出带 UTF-8 BOM", csv_text_out.startswith("\ufeff"), csv_text_out[:6])
lines = [line for line in csv_text_out.lstrip("\ufeff").splitlines() if line.strip()]
check("导出表头 12 列且顺序固定", lines and lines[0] == EXPORT_HEADER, lines[0] if lines else "")
check("导出 Content-Type 是 CSV", "text/csv" in ctype, ctype)
check("导出 Content-Disposition 含 oper-logs", "oper-logs" in disp, disp)
check("导出数据行数 = 同条件列表 total（1 行）", len(lines) - 1 == 1, len(lines) - 1)
st, ctype, disp, csv_all = export_csv({"days": 1})
all_lines = [line for line in csv_all.lstrip("\ufeff").splitlines() if line.strip()]
check("全量导出行数 = 列表 total", len(all_lines) - 1 == mine, f"{len(all_lines) - 1} / {mine}")
check("导出 status 中文化", any('"成功"' in line for line in all_lines[1:]),
      [line for line in all_lines[1:] if "成功" in line][:1])
st, ctype, disp, csv_fail = export_csv({"days": 1, "status": 0})
fail_lines = [line for line in csv_fail.lstrip("\ufeff").splitlines() if line.strip()]
check("导出 status=0 行数 = 失败列表 total", len(fail_lines) - 1 == sql_failed,
      f"{len(fail_lines) - 1} / {sql_failed}")
check("导出失败行是「失败」", all('"失败"' in line for line in fail_lines[1:]),
      [line for line in fail_lines[1:] if "失败" not in line][:1])
check("导出行含对象编码与操作人", any(SKU1["sku_no"] in line and ADMIN_USER in line
                                     for line in all_lines[1:]), all_lines[1][:80] if len(all_lines) > 1 else "")

# ---------- 15. 清场 ----------
# 先写回库存与成本价（绕过接口，避免再造留痕），再删审计，最后断言回基线
sql_exec(f"UPDATE pms_sku SET stock = {SKU1['stock']}, cost_price = "
         f"{'NULL' if SKU1['cost'] is None else SKU1['cost']} WHERE id = {SKU1['id']}")
sql_exec(f"UPDATE pms_sku SET stock = {SKU2['stock']} WHERE id = {SKU2['id']}")
coupon_ids = sorted(set(Created["coupons"]))
refund_ids = sorted(set(Created["refunds"]))
order_ids = sorted(set(Created["orders"]))
if refund_ids:
    sql_exec("DELETE FROM oms_refund_item WHERE refund_id IN (%s);" % ",".join(map(str, refund_ids)))
    sql_exec("DELETE FROM oms_refund WHERE id IN (%s);" % ",".join(map(str, refund_ids)))
if order_ids:
    sql_exec("DELETE FROM pms_stock_log WHERE order_no IN (%s);"
             % ",".join("'%s'" % no for no in Created["order_nos"]))
    sql_exec("DELETE FROM oms_order_item WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
    sql_exec("DELETE FROM oms_order WHERE id IN (%s);" % ",".join(map(str, order_ids)))
    sql_exec("DELETE FROM oms_pay_record WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
# 调库存/批量调库存写的是 type=4 人工调整流水（没有 order_no），必须按基线 id 兜底删净
sql_exec(f"DELETE FROM pms_stock_log WHERE id > {BASE_STOCK_LOG_ID}")
if coupon_ids:
    sql_exec("DELETE FROM mkt_user_coupon WHERE coupon_id IN (%s);" % ",".join(map(str, coupon_ids)))
    sql_exec("DELETE FROM mkt_coupon WHERE id IN (%s);" % ",".join(map(str, coupon_ids)))
sql_exec(f"DELETE FROM sys_oper_log WHERE id > {BASE_ID}")

check("清场：本套留痕已删（行数回基线）", log_count() == BASE_COUNT, f"{log_count()} / {BASE_COUNT}")
check("清场：SKU1 库存与成本价回基线",
      num(db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU1['id']}")) == SKU1["stock"],
      db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU1['id']}"))
check("清场：SKU2 库存回基线",
      num(db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU2['id']}")) == SKU2["stock"],
      db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU2['id']}"))
check("清场：本套订单已删",
      (not order_ids) or num(db_scalar(
          "SELECT COUNT(*) FROM oms_order WHERE id IN (%s)" % ",".join(map(str, order_ids)))) == 0)
check("清场：本套售后单已删",
      (not refund_ids) or num(db_scalar(
          "SELECT COUNT(*) FROM oms_refund WHERE id IN (%s)" % ",".join(map(str, refund_ids)))) == 0)
check("清场：本套优惠券已删",
      num(db_scalar("SELECT COUNT(*) FROM mkt_coupon WHERE name LIKE '%%审计券%s%%'" % TAG[-4:])) == 0,
      db_scalar("SELECT COUNT(*) FROM mkt_coupon WHERE name LIKE '%%审计券%s%%'" % TAG[-4:]))
check("清场：库存流水总数回到基线",
      num(db_scalar("SELECT COUNT(*) FROM pms_stock_log")) == BASE_STOCK_LOG,
      f"{db_scalar('SELECT COUNT(*) FROM pms_stock_log')} / {BASE_STOCK_LOG}")
check("清场：子店保持启用",
      num(db_scalar(f"SELECT status FROM sys_tenant WHERE code = '{SHOP_CODE}'")) == 1,
      db_scalar(f"SELECT status FROM sys_tenant WHERE code = '{SHOP_CODE}'"))

passed = sum(1 for ok in RESULTS if ok)
total = len(RESULTS)
print("-" * 60)
print(f"{passed}/{total} 项通过")
if passed != total:
    print("[FAIL] 第 63 套管理端操作审计留痕回归存在失败项")
    sys.exit(1)
print("第 63 套管理端操作审计留痕回归全部通过")
