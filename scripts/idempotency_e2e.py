#!/usr/bin/env python3
"""M90 写接口幂等键回归（第 64 套，接口层 + 独立 SQL 核对）。

覆盖：
  向后兼容 —— 不带 Idempotency-Key 连下两单仍是两张单（老客户端行为完全不变）
  同键下单 —— 同单号、第二次带 Idempotent-Replayed: true、响应体与第一次逐字节相同、
              库里 1 行且 status=1/http_status=200/response_body 含单号、库存只锁一份、锁定流水只 1 组
  键复用   —— 同键不同请求体 409 + 「不同的请求」且不新增订单
  并发     —— 两线程同键下单：最终只有 1 张单，另一个是 409 或回放
  失败不占键 —— 参数不过（skuIds 为空）后同键改体可成功，失败那次的行已被物理删
  领券     —— 同键两次只有 1 张券，回放同一个 userCouponId
  支付     —— 同键两次只有 1 条支付单，回放同一个 payNo
  售后     —— 同键两次只有 1 张售后单，回放同一个售后单号
  作用域   —— 跨用户同键各自成功（key_hash 含 userId）、跨接口同键互不影响（含归一化路径）
  头校验   —— 15 位 / 65 位 / 含非法字符一律 400，且不落表
  未必覆盖 —— GET 带键不触发幂等、不落表
  过期与悬挂 —— 过期行可被同键重新占用（物理删旧插新，id 变化）；
                未过期的 status=0 悬挂行返回 409 + Idempotent-In-Flight
  清场     —— 删本套幂等行与造数、库存回基线，断言 sys_idempotency 行数回基线

口径：
  * 幂等键作用域 = 租户 + 用户 + 归一化路径 + 键；跨店不串由 key_hash 含 tenantId 保证（单测覆盖）。
  * 只有「HTTP 2xx 且 code=0」才固化回放体，业务失败释放占位（用户改完能用同一个键重试）。
  * 回放只写响应体，不重新执行——库存、券、支付单、售后单都只产生一次副作用。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh rebuild app   # 需含 V66 幂等表
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import json
import os
import random
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
# TAG 必须定长：末 6 位要能拼进 11 位手机号（见 AGENTS「TAG 也必须定长」）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
_PHONE_SEQ = 0
Created = {"orders": [], "order_nos": [], "refunds": [], "coupon_user_ids": [], "keys": []}
SKUS = []


# ---------- HTTP ----------
def call(method, path, body=None, token=None, key=None):
    """返回 (status, json, headers)；headers 键统一小写，便于断言回放头。"""
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if key is not None:
        req.add_header("Idempotency-Key", key)
    data = json.dumps(body, default=str).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=60) as r:
            raw = r.read()
            headers = {k.lower(): v for k, v in r.headers.items()}
            try:
                return r.status, json.loads(raw), headers
            except Exception:
                return r.status, {"raw": raw.decode()[:300]}, headers
    except urllib.error.HTTPError as e:
        raw = e.read()
        headers = {k.lower(): v for k, v in (e.headers or {}).items()}
        try:
            return e.code, json.loads(raw), headers
        except Exception:
            return e.code, {"raw": raw.decode()[:300]}, headers
    except Exception as e:  # 连接层失败也返回三元组，避免断言处解包报错
        return 0, {"error": str(e)[:200]}, {}


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:280]}"))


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


# ---------- 造数 ----------
def new_key():
    return str(uuid.uuid4())


def track_key(key):
    Created["keys"].append(key)
    return key


def new_member(prefix):
    """手机号 = TAG 末 6 位 + 2 位自增序号，同脚本内不会撞号。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r, _ = call("POST", "/api/member/auth/register",
                    {"phone": phone, "password": "abc123456", "nickname": f"幂等{prefix}"})
    data = data_of((st, r)) or {}
    return phone, data.get("accessToken"), (data.get("member") or {}).get("id")


def pick_skus(count):
    """挑有货的 SKU：多跑几次会把前面的商品买空，不能固定第一条。"""
    _, r, _ = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = []
    for spu in (r.get("data") or {}).get("records", []):
        _, d, _ = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (d.get("data") or {}).get("skus", []):
            if sku.get("stock", 0) >= 8:
                picked.append(sku)
                break
        if len(picked) >= count:
            return picked[:count]
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def order_body(token, sku_id, quantity=1, receiver="幂等回归"):
    """把购物车该 SKU 数量定死再拼下单体：残留数量会让库存锁定量漂移。"""
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    call("PUT", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    return {"skuIds": [sku_id], "receiverName": receiver, "receiverPhone": "13900000000",
            "receiverAddress": "浙江省杭州市余杭区幂等路 64 号"}


def create_order(token, sku_id, key=None, quantity=1):
    return call("POST", "/api/orders", order_body(token, sku_id, quantity), token, key)


def order_count(token):
    st, r, _ = call("GET", "/api/orders?pageNo=1&pageSize=100", token=token)
    return num((data_of((st, r)) or {}).get("total")), data_of((st, r)) or {}


def stock_of(sku_id):
    rows = db_rows(f"SELECT stock, locked_stock FROM pms_sku WHERE id = {sku_id}")
    if not rows:
        return 0, 0
    first = rows[0]
    return num(first[0]), num(first[1] if len(first) > 1 else 0)


def idem_row(key):
    """按原始键回查幂等行（idem_key 原文保留就是为排障用的）。"""
    rows = db_rows("SELECT id, tenant_id, key_hash, LENGTH(key_hash), user_id, role, method, path, "
                   "request_hash, status, http_status, IFNULL(response_body,''), truncated, is_expired "
                   "FROM (SELECT id, tenant_id, key_hash, user_id, role, method, path, request_hash, status, "
                   "http_status, response_body, truncated, (expire_at <= NOW()) AS is_expired "
                   f"FROM sys_idempotency WHERE idem_key = '{key}') t")
    return rows[0] if rows else None


print("=" * 64)
print("易宸商城 · 写接口幂等键回归（M90，第 64 套）")
print("=" * 64)

# ---------- 0. 身份与基线 ----------
st, r, _ = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, r)) or {}).get("accessToken")
check("管理员登录成功", bool(ADMIN), str(r)[:160])

PHONE_A, MEM_A, ID_A = new_member("A")
PHONE_B, MEM_B, ID_B = new_member("B")
check("两个测试会员注册成功", bool(MEM_A) and bool(MEM_B) and ID_A and ID_B)

SKUS = pick_skus(2)
SKU1, SKU2 = SKUS[0], SKUS[1]
BASE_STOCK = {SKU1["id"]: stock_of(SKU1["id"]), SKU2["id"]: stock_of(SKU2["id"])}
BASE_IDEM = num(db_scalar("SELECT COUNT(*) FROM sys_idempotency"))
BASE_IDEM_MAX = num(db_scalar("SELECT IFNULL(MAX(id),0) FROM sys_idempotency"))
BASE_ORDERS_A = order_count(MEM_A)[0]
print(f"    商品：SKU {SKU1['id']}={SKU1['price']}（库存 {BASE_STOCK[SKU1['id']][0]}） / "
      f"SKU {SKU2['id']}={SKU2['price']}")
print(f"    基线：幂等行 {BASE_IDEM} 条（≤{BASE_IDEM_MAX}）、会员 A 已有订单 {BASE_ORDERS_A} 张")

# ---------- 1. 向后兼容：不带键仍是两次真实下单 ----------
st1, r1, _ = create_order(MEM_A, SKU1["id"])
st2, r2, _ = create_order(MEM_A, SKU1["id"])
o1 = (data_of((st1, r1)) or {}).get("orderId")
o2 = (data_of((st2, r2)) or {}).get("orderId")
if o1:
    Created["orders"].append(o1)
if o2:
    Created["orders"].append(o2)
check("不带幂等键：两单都成功且单号不同", code_of((st1, r1)) == 0 and code_of((st2, r2)) == 0
      and o1 and o2 and o1 != o2, str(r1)[:160])
check("不带幂等键：会员订单数 +2", order_count(MEM_A)[0] == BASE_ORDERS_A + 2,
      order_count(MEM_A)[0])
check("不带幂等键：不写幂等表", num(db_scalar("SELECT COUNT(*) FROM sys_idempotency")) == BASE_IDEM,
      num(db_scalar("SELECT COUNT(*) FROM sys_idempotency")))

# ---------- 2. 同键下单：只成一单，第二次原样回放 ----------
KEY_ORDER = track_key(new_key())
lock_before = stock_of(SKU1["id"])[1]
st1, r1, h1 = create_order(MEM_A, SKU1["id"], KEY_ORDER)
order_a = (data_of((st1, r1)) or {}).get("orderId")
if order_a:
    Created["orders"].append(order_a)
order_no_a = (data_of((st1, r1)) or {}).get("orderNo")
if order_no_a:
    Created["order_nos"].append(order_no_a)
st2, r2, h2 = create_order(MEM_A, SKU1["id"], KEY_ORDER)
order_a2 = (data_of((st2, r2)) or {}).get("orderId")

check("同键首次下单成功", code_of((st1, r1)) == 0 and bool(order_a), str(r1)[:200])
check("同键第二次回放同一单号", order_a2 == order_a, f"{order_a2} vs {order_a}")
check("同键第二次带 Idempotent-Replayed: true", h2.get("idempotent-replayed") == "true", h2)
check("同键第一次不带回放头", h1.get("idempotent-replayed") != "true", h1)
check("同键第二次响应体与第一次逐字节相同",
      json.dumps(r2, ensure_ascii=False) == json.dumps(r1, ensure_ascii=False),
      f"{str(r1)[:120]} / {str(r2)[:120]}")
check("同键只产生 1 张订单", order_count(MEM_A)[0] == BASE_ORDERS_A + 3, order_count(MEM_A)[0])
check("同键只锁 1 件库存", stock_of(SKU1["id"])[1] == lock_before + 1,
      f"{lock_before} -> {stock_of(SKU1['id'])[1]}")
check("同键只写 1 组锁定流水",
      num(db_scalar(f"SELECT COUNT(*) FROM pms_stock_log WHERE order_no = '{order_no_a}'")) == 1
      if order_no_a else False)

row = idem_row(KEY_ORDER)
if row:
    check("幂等行：status=1", row[9] == "1", row[9])
    check("幂等行：http_status=200", row[10] == "200", row[10])
    check("幂等行：路径归一化为 /api/orders", row[7] == "/api/orders", row[7])
    check("幂等行：角色快照 MEMBER", row[5] == "MEMBER", row[5])
    check("幂等行：key_hash 是 64 位十六进制", num(row[3]) == 64 and len(row[2]) == 64, row[:4])
    check("幂等行：回放体含单号", bool(order_no_a) and order_no_a in row[11], row[11][:120])
    check("幂等行：未过期", row[13] == "0", row[13])
    check("幂等行：truncated=0", row[12] == "0", row[12])
else:
    check("幂等行存在", False, "sys_idempotency 查不到该键")

# ---------- 3. 键复用：同键不同请求体 ----------
KEY_REUSE = track_key(new_key())
create_order(MEM_A, SKU1["id"], KEY_REUSE, quantity=1)
orders_before = order_count(MEM_A)[0]
st, r, h = create_order(MEM_A, SKU2["id"], KEY_REUSE, quantity=1)
check("同键不同体被拒 409", st == 409 and code_of((st, r)) == 409, f"{st} {str(r)[:160]}")
check("键复用文案可读", "不同的请求" in msg_of((st, r)), msg_of((st, r)))
check("键复用不新增订单", order_count(MEM_A)[0] == orders_before, order_count(MEM_A)[0])

# ---------- 4. 并发同键：最终仍只有一单 ----------
KEY_RACE = track_key(new_key())
race = {}


def race_call(slot):
    body = order_body(MEM_A, SKU2["id"])
    race[slot] = call("POST", "/api/orders", body, MEM_A, KEY_RACE)


ta = threading.Thread(target=race_call, args=(1,))
tb = threading.Thread(target=race_call, args=(2,))
before_race = order_count(MEM_A)[0]
ta.start()
tb.start()
ta.join()
tb.join()
races = list(race.values())
race_ids = {(data_of((s, body)) or {}).get("orderId") for s, body, _ in races}
race_ids = {oid for oid in race_ids if oid}
for oid in race_ids:
    Created["orders"].append(oid)
race_status = sorted(s for s, _, _ in races)
check("并发同键：恰好多 1 张订单", order_count(MEM_A)[0] == before_race + 1,
      f"{before_race} -> {order_count(MEM_A)[0]}")
check("并发同键：至多一个成功单号", len(race_ids) <= 1, race_ids)
check("并发同键：另一个是 409 或回放",
      any(s == 200 for s in race_status) and (409 in race_status or
      any(h.get("idempotent-replayed") == "true" for s, _, h in races if s == 200)), race_status)

# ---------- 5. 业务失败不占键 ----------
KEY_FAIL = track_key(new_key())
st_bad, r_bad, _ = call("POST", "/api/orders", {"skuIds": []}, MEM_A, KEY_FAIL)
check("同键首次业务失败（参数不过）", code_of((st_bad, r_bad)) not in (0, None),
      str(r_bad)[:160])
check("失败不固化：幂等行已被释放", idem_row(KEY_FAIL) is None, idem_row(KEY_FAIL))
st_ok, r_ok, h_ok = create_order(MEM_A, SKU1["id"], KEY_FAIL)
order_fail_retry = (data_of((st_ok, r_ok)) or {}).get("orderId")
if order_fail_retry:
    Created["orders"].append(order_fail_retry)
check("失败后同键改体可成功（不被锁死）", code_of((st_ok, r_ok)) == 0 and bool(order_fail_retry),
      str(r_ok)[:160])
check("成功后该键固化", (idem_row(KEY_FAIL) or [None] * 10)[9] == "1", idem_row(KEY_FAIL))

# ---------- 6. 领券同键 ----------
st, r, _ = call("GET", "/api/mall/coupons")
coupon_id = None
coupon_list = data_of((st, r)) or []
for item in coupon_list if isinstance(coupon_list, list) else []:
    if item.get("id") and not item.get("claimed") and num(item.get("remaining")) > 0:
        coupon_id = item["id"]
        break
check("找到可领优惠券", bool(coupon_id), str(r)[:200])
if coupon_id:
    KEY_COUPON = track_key(new_key())
    st1, r1, _ = call("POST", f"/api/coupons/{coupon_id}/claim", None, MEM_A, KEY_COUPON)
    st2, r2, h2 = call("POST", f"/api/coupons/{coupon_id}/claim", None, MEM_A, KEY_COUPON)
    uc1 = (data_of((st1, r1)) or {}).get("userCouponId")
    uc2 = (data_of((st2, r2)) or {}).get("userCouponId")
    if uc1:
        Created["coupon_user_ids"].append(uc1)
    check("同键领券首次成功", code_of((st1, r1)) == 0 and bool(uc1), str(r1)[:160])
    check("同键领券回放同一个 userCouponId", uc1 == uc2, f"{uc1} vs {uc2}")
    check("同键领券带 Idempotent-Replayed", h2.get("idempotent-replayed") == "true", h2)
    check("同键领券只有 1 张券",
          num(db_scalar(f"SELECT COUNT(*) FROM mkt_user_coupon WHERE user_id = {ID_A} "
                        f"AND coupon_id = {coupon_id}")) == 1)

# ---------- 7. 支付同键 ----------
paid_order_id = order_a or order_fail_retry
KEY_PAY = track_key(new_key())
st1, r1, _ = call("POST", "/api/payments", {"orderId": paid_order_id, "channel": "mock"}, MEM_A, KEY_PAY)
pay1 = (data_of((st1, r1)) or {}).get("payNo")
st2, r2, h2 = call("POST", "/api/payments", {"orderId": paid_order_id, "channel": "mock"}, MEM_A, KEY_PAY)
pay2 = (data_of((st2, r2)) or {}).get("payNo")
check("同键发起支付首次成功", code_of((st1, r1)) == 0 and bool(pay1), str(r1)[:160])
check("同键支付回放同一个 payNo", pay1 == pay2, f"{pay1} vs {pay2}")
check("同键支付带 Idempotent-Replayed", h2.get("idempotent-replayed") == "true", h2)
check("同键只产生 1 条支付单",
      num(db_scalar(f"SELECT COUNT(*) FROM oms_pay_record WHERE order_id = {paid_order_id}")) == 1,
      num(db_scalar(f"SELECT COUNT(*) FROM oms_pay_record WHERE order_id = {paid_order_id}")))

# ---------- 8. 售后同键（独立造一张已付款订单，避免与支付用例互相影响） ----------
st_new, r_new, _ = create_order(MEM_A, SKU2["id"])
refund_order_id = (data_of((st_new, r_new)) or {}).get("orderId")
if refund_order_id:
    Created["orders"].append(refund_order_id)
    call("PUT", f"/api/orders/{refund_order_id}/pay", {"channel": "MOCK"}, MEM_A)
_, detail, _ = call("GET", f"/api/orders/{refund_order_id}", token=MEM_A)
items = [{"orderItemId": it["id"], "quantity": it["quantity"]}
         for it in (data_of((0, detail)) or {}).get("items", [])]
KEY_REFUND = track_key(new_key())
st1, r1, _ = call("POST", f"/api/orders/{refund_order_id}/refunds",
                  {"type": 1, "items": items, "reasonCode": "NO_LONGER_NEEDED"}, MEM_A, KEY_REFUND)
ref1 = (data_of((st1, r1)) or {}).get("id")
st2, r2, h2 = call("POST", f"/api/orders/{refund_order_id}/refunds",
                   {"type": 1, "items": items, "reasonCode": "NO_LONGER_NEEDED"}, MEM_A, KEY_REFUND)
ref2 = (data_of((st2, r2)) or {}).get("id")
if ref1:
    Created["refunds"].append(ref1)
check("同键申请售后首次成功", code_of((st1, r1)) == 0 and bool(ref1), str(r1)[:200])
check("同键售后回放同一售后单号", ref1 == ref2, f"{ref1} vs {ref2}")
check("同键售后带 Idempotent-Replayed", h2.get("idempotent-replayed") == "true", h2)
check("同键只有 1 张售后单",
      num(db_scalar(f"SELECT COUNT(*) FROM oms_refund WHERE order_id = {refund_order_id}")) == 1,
      num(db_scalar(f"SELECT COUNT(*) FROM oms_refund WHERE order_id = {refund_order_id}")))
check("售后路径也归一化", (idem_row(KEY_REFUND) or [None] * 8)[7] == "/api/orders/*/refunds",
      (idem_row(KEY_REFUND) or [None] * 8)[7])

# ---------- 9. 作用域：跨用户 / 跨接口 ----------
KEY_SHARED = track_key(new_key())
create_order(MEM_A, SKU1["id"], KEY_SHARED)
st_b, r_b, h_b = create_order(MEM_B, SKU1["id"], KEY_SHARED)
order_b = (data_of((st_b, r_b)) or {}).get("orderId")
if order_b:
    Created["orders"].append(order_b)
check("会员 B 复用会员 A 的键仍能正常下单（作用域含 userId）",
      code_of((st_b, r_b)) == 0 and bool(order_b), f"{st_b} {str(r_b)[:160]}")
check("跨用户同键不带回放头", h_b.get("idempotent-replayed") != "true", h_b)
check("跨用户同键各写一行",
      num(db_scalar(f"SELECT COUNT(*) FROM sys_idempotency WHERE idem_key = '{KEY_SHARED}'")) == 2)

KEY_CROSS = track_key(new_key())
st_o, r_o, _ = create_order(MEM_B, SKU2["id"], KEY_CROSS)
cross_order = (data_of((st_o, r_o)) or {}).get("orderId")
if cross_order:
    Created["orders"].append(cross_order)
st_p, r_p, h_p = call("POST", "/api/payments", {"orderId": cross_order, "channel": "mock"},
                      MEM_B, KEY_CROSS)
check("同一会员同一键用于支付不被看作复用（作用域含接口路径）",
      code_of((st_p, r_p)) == 0, f"{st_p} {str(r_p)[:160]}")
check("跨接口同键：支付不走回放", h_p.get("idempotent-replayed") != "true", h_p)
cross_pay = (data_of((st_p, r_p)) or {}).get("payNo")

# ---------- 10. 头校验 ----------
KEY_SHORT = "0123456789abcde"
st, r, _ = create_order(MEM_A, SKU1["id"], KEY_SHORT)
check("15 位键被拒 400", st == 400 and code_of((st, r)) == 400, f"{st} {str(r)[:160]}")
st, r, _ = create_order(MEM_A, SKU1["id"], "x" * 65)
check("65 位键被拒 400", st == 400, f"{st} {str(r)[:160]}")
st, r, _ = create_order(MEM_A, SKU1["id"], "0123456789abcdef!")
check("含非法字符的键被拒 400", st == 400, f"{st} {str(r)[:160]}")
check("非法键不落表",
      num(db_scalar("SELECT COUNT(*) FROM sys_idempotency WHERE idem_key IN "
                    f"('{KEY_SHORT}', '{'x' * 65}')")) == 0)

# ---------- 11. GET 带键不触发幂等 ----------
idem_before_get = num(db_scalar("SELECT COUNT(*) FROM sys_idempotency"))
st, r, h = call("GET", "/api/orders?pageNo=1&pageSize=1", token=MEM_A, key=new_key())
check("GET 带幂等键照常返回", st == 200 and code_of((st, r)) == 0, f"{st} {str(r)[:160]}")
check("GET 不写幂等表", num(db_scalar("SELECT COUNT(*) FROM sys_idempotency")) == idem_before_get,
      num(db_scalar("SELECT COUNT(*) FROM sys_idempotency")))

# ---------- 12. 进行中（悬挂）与过期 ----------
KEY_HANG = track_key(new_key())
call("POST", "/api/orders", order_body(MEM_A, SKU1["id"]), MEM_A, KEY_HANG)
# 造一个未过期的「进行中」悬挂行：模拟进程被 kill 后没来得及收尾
sql_exec(f"UPDATE sys_idempotency SET status = 0, expire_at = NOW() + INTERVAL 2 HOUR "
         f"WHERE idem_key = '{KEY_HANG}'")
st, r, h = create_order(MEM_A, SKU1["id"], KEY_HANG)
check("未过期的进行中占位返回 409", st == 409 and code_of((st, r)) == 409, f"{st} {str(r)[:160]}")
check("进行中带 Idempotent-In-Flight", h.get("idempotent-in-flight") == "true", h)

old_id = (idem_row(KEY_HANG) or [None])[0]
sql_exec(f"UPDATE sys_idempotency SET expire_at = NOW() - INTERVAL 1 MINUTE WHERE idem_key = '{KEY_HANG}'")
st, r, _ = create_order(MEM_A, SKU1["id"], KEY_HANG)
expired_order = (data_of((st, r)) or {}).get("orderId")
if expired_order:
    Created["orders"].append(expired_order)
new_id = (idem_row(KEY_HANG) or [None])[0]
check("过期占位可被同键重新占用", code_of((st, r)) == 0 and bool(expired_order), str(r)[:160])
check("过期行被物理删后插新行（id 变化）", old_id and new_id and old_id != new_id,
      f"{old_id} -> {new_id}")
check("过期后同键只有 1 行",
      num(db_scalar(f"SELECT COUNT(*) FROM sys_idempotency WHERE idem_key = '{KEY_HANG}'")) == 1)

# ---------- 13. 清场 ----------
for sku_id, base in BASE_STOCK.items():
    sql_exec(f"UPDATE pms_sku SET stock = {base[0]}, locked_stock = {base[1]} WHERE id = {sku_id}")
order_ids = sorted({o for o in Created["orders"] if o})
order_nos = sorted({n for n in Created["order_nos"] if n})
refund_ids = sorted({x for x in Created["refunds"] if x})
if refund_ids:
    sql_exec("DELETE FROM oms_refund_item WHERE refund_id IN (%s);" % ",".join(map(str, refund_ids)))
    sql_exec("DELETE FROM oms_refund WHERE id IN (%s);" % ",".join(map(str, refund_ids)))
if order_ids:
    if order_nos:
        sql_exec("DELETE FROM pms_stock_log WHERE order_no IN (%s);"
                 % ",".join("'%s'" % n for n in order_nos))
    sql_exec("DELETE FROM oms_order_item WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
    sql_exec("DELETE FROM oms_order_package_item WHERE order_id IN (%s);"
             % ",".join(map(str, order_ids)))
    sql_exec("DELETE FROM oms_order WHERE id IN (%s);" % ",".join(map(str, order_ids)))
    sql_exec("DELETE FROM oms_pay_record WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
if Created["coupon_user_ids"]:
    sql_exec("DELETE FROM mkt_user_coupon WHERE id IN (%s);"
             % ",".join(map(str, sorted(set(Created["coupon_user_ids"])))))
sql_exec(f"DELETE FROM sys_idempotency WHERE id > {BASE_IDEM_MAX}")

check("清场：幂等行回基线", num(db_scalar("SELECT COUNT(*) FROM sys_idempotency")) == BASE_IDEM,
      num(db_scalar("SELECT COUNT(*) FROM sys_idempotency")))
stock_ok = all(stock_of(sid) == base for sid, base in BASE_STOCK.items())
check("清场：两个 SKU 的库存与锁定量回基线", stock_ok,
      {sid: stock_of(sid) for sid in BASE_STOCK})
check("清场：本套订单已删", not order_ids or
      num(db_scalar("SELECT COUNT(*) FROM oms_order WHERE id IN (%s)"
                    % ",".join(map(str, order_ids)))) == 0)
check("清场：本套售后已删", not refund_ids or
      num(db_scalar("SELECT COUNT(*) FROM oms_refund WHERE id IN (%s)"
                    % ",".join(map(str, refund_ids)))) == 0)

passed = sum(1 for ok in RESULTS if ok)
print("-" * 64)
print(f"合计 {len(RESULTS)} 项，通过 {passed}，失败 {len(RESULTS) - passed}")
sys.exit(0 if passed == len(RESULTS) else 1)
