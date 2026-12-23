#!/usr/bin/env python3
"""M43 店铺数据隔离回归（接口层，覆盖商品 / 买家 / 订单 / 售后 / 运营配置 / 平台面 / 上下文）。

设计意图：M39~M42 把多租户铺开后，25 套 e2e 里只有 4 套碰过子店，容易出现「某接口忘了走
租户上下文 / 某 SQL 手写 tenant 条件」这类沉默越权。本脚本建甲、乙两家临时店，把同一种业务
在每个域里各做一遍，然后**用另一家店的令牌去取**——取到就是越权。

覆盖：
  准备     —— 建甲乙两店、各自 bootstrap、各自管理员登录（令牌 tid 绑本店）
  商品     —— A 建分类与在售商品：A 管理端/公开列表可见，B 与平台均不可见；B 令牌查详情查不到
  买家     —— 同手机号可在两店各注册；令牌租户优先于 X-Tenant-Code（带 B 头仍是 A 的数据）
  购物车   —— A 会员加购后 B 会员购物车为空；游客购物车按店隔离（两种店头各签发一个身份）
  订单     —— A 会员下单并支付：A 管理端可见，B 管理端与平台均不可见；B 令牌查详情查不到
  售后     —— A 单申请售后：只有 A 管理端可见；B 令牌直查 / B 会员跨店申请均被拒
  运营配置 —— 券、满减、运费、签到、评价奖励、售后原因、会员等级：改 A 不影响 B
  平台面   —— 子店访问店铺管理 / 跨店看板 / bootstrap / 别家详情一律 403；平台超管可读
  上下文   —— 令牌 tid 优先、plat 与不传等价、停用店公开接口拒绝
  清理     —— 用例店铺连同主数据、订单、会员一起从库里删掉

前置：
    ./scripts/dev.sh start
    export YICHEN_ADMIN_PASSWORD=...            # 平台超管密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（清理测试数据用，缺 docker 时跳过）
"""
import base64
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（平台超管密码）")

RESULTS = []
TAG = f"{int(time.time()) % 1000000:06d}"
CODE_A = f"iso_a_{TAG}"
CODE_B = f"iso_b_{TAG}"
SUB_ADMIN = "isoboss"
SUB_PWD = "iso123456"
PRICE_A = 88.00
CREATED_IDS = []
CREATED_CODES = [CODE_A, CODE_B]
PLAT = "plat"


def new_phone(suffix):
    """手机号必须可靠唯一：13 + TAG(6) + 三位序号 = 11 位。"""
    return f"13{TAG}{suffix:03d}"


def call(method, path, body=None, token=None, tenant=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if tenant:
        req.add_header("X-Tenant-Code", tenant)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=30) as r:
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


def code_of(pair):
    return (pair[1] or {}).get("code")


def msg_of(pair):
    return (pair[1] or {}).get("msg") or ""


def rows_of(pair):
    """管理端分页接口统一取 records，非分页列表直接返回数组。"""
    data = data_of(pair)
    if isinstance(data, dict):
        return data.get("records") or []
    return data or []


def cart_count(pair):
    """购物车接口返回的是明细数组（早期是 {items: []}，两种都兼容）。"""
    data = data_of(pair)
    if isinstance(data, dict):
        return len(data.get("items") or data.get("records") or [])
    return len(data or [])


def rejected(pair):
    return code_of(pair) not in (0, None)


def jwt_tid(token):
    payload = (token or "").split(".")[1]
    payload += "=" * (-len(payload) % 4)
    return json.loads(base64.urlsafe_b64decode(payload)).get("tid")


def admin_login(code=None, user=None, pwd=None):
    body = {"username": user or ADMIN_USER, "password": pwd or ADMIN_PASSWORD}
    if code is not None:
        body["tenantCode"] = code
    st, r = call("POST", "/api/auth/login", body)
    return code_of((st, r)), r


def token_of(pair):
    return ((data_of(pair)) or {}).get("accessToken") or ""


def create_shop(code, name):
    st, r = call("POST", "/api/admin/tenants", {
        "code": code, "name": name, "contact": "隔离验证",
        "adminUsername": SUB_ADMIN, "adminPassword": SUB_PWD,
    }, token=ADMIN)
    data = data_of((st, r)) or {}
    if isinstance(data.get("id"), int):
        CREATED_IDS.append(data["id"])
    return data.get("id"), (st, r)


def seed_shop(code, shop_id, spu_name):
    """bootstrap + 子店管理员登录 + 建 1 个在售商品，返回 (token, spuId, skuId)。"""
    call("POST", f"/api/admin/tenants/{shop_id}/bootstrap", token=ADMIN)
    st, r = call("POST", "/api/auth/login",
                 {"username": SUB_ADMIN, "password": SUB_PWD, "tenantCode": code})
    token = token_of((st, r))
    if not token:
        return "", None, None
    st, r = call("GET", "/api/admin/categories/tree", token=token)
    tree = data_of((st, r)) or []
    cat_id = tree[0]["id"] if tree and tree[0].get("id") else None
    st, r = call("POST", "/api/admin/spus", {
        "name": spu_name, "categoryId": cat_id, "subTitle": "隔离用例",
        "skus": [{"name": "默认规格", "price": PRICE_A, "stock": 30}],
    }, token=token)
    spu_id = data_of((st, r)) if isinstance(data_of((st, r)), int) else None
    sku_id = None
    if spu_id:
        call("PUT", f"/api/admin/spus/{spu_id}/status", {"status": 1}, token=token)
        st, r = call("GET", f"/api/admin/spus/{spu_id}", token=token)
        skus = (data_of((st, r)) or {}).get("skus") or []
        sku_id = skus[0]["id"] if skus else None
    return token, spu_id, sku_id


def db_exec(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=60)
        return out.returncode == 0
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


# ---------- A. 准备 ----------
print("== A. 准备两家店铺 ==")
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = token_of((st, r))
check("平台超管登录成功", code_of((st, r)) == 0 and bool(ADMIN), r)

ID_A, pair_a = create_shop(CODE_A, "隔离甲店")
check("建甲店成功", code_of(pair_a) == 0 and isinstance(ID_A, int), pair_a)
ID_B, pair_b = create_shop(CODE_B, "隔离乙店")
check("建乙店成功", code_of(pair_b) == 0 and isinstance(ID_B, int), pair_b)

TOKEN_A, SPU_A, SKU_A = seed_shop(CODE_A, ID_A, f"甲店隔离商品{TAG}")
check("甲店初始化并建在售商品", bool(TOKEN_A) and isinstance(SPU_A, int) and bool(SKU_A), SPU_A)
check("甲店令牌 tid 绑甲店", jwt_tid(TOKEN_A) == ID_A, jwt_tid(TOKEN_A))
TOKEN_B, SPU_B, SKU_B = seed_shop(CODE_B, ID_B, f"乙店隔离商品{TAG}")
check("乙店初始化并建在售商品", bool(TOKEN_B) and isinstance(SPU_B, int) and bool(SKU_B), SPU_B)
check("乙店令牌 tid 绑乙店", jwt_tid(TOKEN_B) == ID_B, jwt_tid(TOKEN_B))

# ---------- B. 商品隔离 ----------
print("== B. 商品隔离 ==")
st, r = call("GET", "/api/admin/spus?pageNo=1&pageSize=100", token=TOKEN_A)
names_a = {x.get("name") for x in rows_of((st, r))}
check("甲店管理端商品列表含本店商品", f"甲店隔离商品{TAG}" in names_a, sorted(names_a)[:4])
st, r = call("GET", "/api/admin/spus?pageNo=1&pageSize=100", token=TOKEN_B)
names_b = {x.get("name") for x in rows_of((st, r))}
check("乙店管理端商品列表不含甲店商品", f"甲店隔离商品{TAG}" not in names_b, sorted(names_b)[:4])
check("乙店管理端只能看到自己的商品", f"乙店隔离商品{TAG}" in names_b, sorted(names_b)[:4])

st, r = call("GET", "/api/mall/spus?pageSize=100", tenant=CODE_A)
pub_a = {x.get("name") for x in rows_of((st, r))}
check("甲店公开列表含本店商品", f"甲店隔离商品{TAG}" in pub_a, sorted(pub_a)[:4])
check("甲店公开列表不含乙店商品", f"乙店隔离商品{TAG}" not in pub_a, sorted(pub_a)[:4])
st, r = call("GET", "/api/mall/spus?pageSize=100")
pub_plat = {x.get("name") for x in rows_of((st, r))}
check("平台公开列表两家子店商品都不出现",
      f"甲店隔离商品{TAG}" not in pub_plat and f"乙店隔离商品{TAG}" not in pub_plat,
      sorted(pub_plat)[:4])

st, r = call("GET", f"/api/admin/spus/{SPU_A}", token=TOKEN_B)
check("乙店令牌查甲店商品详情查不到", rejected((st, r)), str(r)[:140])
st, r = call("GET", f"/api/mall/spus/{SPU_A}", tenant=CODE_B)
check("乙店选店头查甲店商品详情查不到", rejected((st, r)), str(r)[:140])
st, r = call("GET", f"/api/mall/spus/{SPU_A}", tenant=CODE_A)
check("甲店选店头查本店商品详情可见",
      code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("id") == SPU_A, str(r)[:140])

# ---------- C. 买家与购物车隔离 ----------
print("== C. 买家与购物车隔离 ==")
PHONE_A = new_phone(1)
PHONE_B = new_phone(2)
st, r = call("POST", "/api/member/auth/register",
             {"phone": PHONE_A, "password": "iso12345", "tenantCode": CODE_A})
check("甲店注册会员成功", code_of((st, r)) == 0, str(r)[:140])
st, r = call("POST", "/api/member/auth/register",
             {"phone": PHONE_A, "password": "iso12345", "tenantCode": CODE_B})
check("同一手机号可在乙店再注册一次（会员按店唯一）", code_of((st, r)) == 0, str(r)[:140])
st, r = call("POST", "/api/member/auth/register",
             {"phone": PHONE_B, "password": "iso12345", "tenantCode": CODE_A})
check("甲店第二个会员注册成功", code_of((st, r)) == 0, str(r)[:140])

st, r = call("POST", "/api/member/auth/login",
             {"phone": PHONE_A, "password": "iso12345", "tenantCode": CODE_A})
MEM_A = token_of((st, r))
check("甲店会员登录成功且 tid 绑甲店", code_of((st, r)) == 0 and jwt_tid(MEM_A) == ID_A, r)
st, r = call("POST", "/api/member/auth/login",
             {"phone": PHONE_B, "password": "iso12345", "tenantCode": CODE_A})
MEM_A2 = token_of((st, r))
check("甲店第二会员登录成功", code_of((st, r)) == 0 and bool(MEM_A2), r)
st, r = call("POST", "/api/member/auth/login",
             {"phone": PHONE_A, "password": "iso12345", "tenantCode": CODE_B})
MEM_B = token_of((st, r))
check("乙店同手机号会员登录成功且 tid 绑乙店", code_of((st, r)) == 0 and jwt_tid(MEM_B) == ID_B, r)

st, r = call("GET", "/api/member/profile", token=MEM_A, tenant=CODE_B)
body = data_of((st, r)) or {}
masked_a = PHONE_A[:3] + "****" + PHONE_A[-4:]
check("令牌 tid 优先于 X-Tenant-Code（带乙店头仍取甲店会员）",
      code_of((st, r)) == 0 and body.get("phone") == masked_a, (body, masked_a))

st, r = call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 1}, token=MEM_A)
check("甲店会员把甲店商品加入购物车", code_of((st, r)) == 0, str(r)[:140])
st, r = call("GET", "/api/cart", token=MEM_A)
count_a = cart_count((st, r))
st, r = call("GET", "/api/cart", token=MEM_B)
count_b = cart_count((st, r))
check("甲店会员购物车有 1 件商品", count_a == 1, data_of((st, r)))
check("乙店会员（同手机号）购物车为空，未串店", count_b == 0, data_of((st, r)))
st, r = call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 1}, token=MEM_B)
check("乙店会员不能把甲店商品加进购物车", rejected((st, r)), str(r)[:140])

st, r = call("POST", "/api/mall/guest", {"clientId": f"iso-{TAG}-same"}, tenant=CODE_A)
GUEST_A = ((data_of((st, r)) or {}).get("token")) or ""
st, r = call("POST", "/api/mall/guest", {"clientId": f"iso-{TAG}-same"}, tenant=CODE_B)
GUEST_B = ((data_of((st, r)) or {}).get("token")) or ""
check("同一 clientId 可在两店各签发游客身份", bool(GUEST_A) and bool(GUEST_B), (GUEST_A, GUEST_B))
call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 2}, token=GUEST_A)
st, r = call("GET", "/api/cart", token=GUEST_A)
guest_cart_a = cart_count((st, r))
st, r = call("GET", "/api/cart", token=GUEST_B)
guest_cart_b = cart_count((st, r))
check("游客购物车按店隔离（甲店有 1 件）", guest_cart_a == 1, data_of((st, r)))
check("游客购物车按店隔离（乙店为空）", guest_cart_b == 0, data_of((st, r)))

# ---------- D. 订单隔离 ----------
print("== D. 订单隔离 ==")
st, r = call("POST", "/api/orders", {"skuIds": [SKU_A], "remark": "隔离用例"}, token=MEM_A)
ORDER_A = (data_of((st, r)) or {}).get("orderId")
check("甲店会员下单成功", code_of((st, r)) == 0 and bool(ORDER_A), str(r)[:140])
st, r = call("POST", "/api/payments", {"orderId": ORDER_A, "channel": "mock"}, token=MEM_A)
PAY_NO = (data_of((st, r)) or {}).get("payNo")
check("甲店订单创建支付单", code_of((st, r)) == 0 and bool(PAY_NO), str(r)[:140])
if PAY_NO:
    call("POST", f"/api/payments/{PAY_NO}/confirm", token=MEM_A)
st, r = call("GET", f"/api/orders/{ORDER_A}", token=MEM_A)
ORDER_NO = (data_of((st, r)) or {}).get("orderNo")
check("甲店订单支付成功（状态 1）", (data_of((st, r)) or {}).get("status") == 1, str(r)[:160])

st, r = call("GET", "/api/admin/orders?pageNo=1&pageSize=20", token=TOKEN_A)
orders_a = rows_of((st, r))
check("甲店管理端订单列表含本店订单", any(x.get("orderNo") == ORDER_NO for x in orders_a),
      [x.get("orderNo") for x in orders_a][:3])
st, r = call("GET", "/api/admin/orders?pageNo=1&pageSize=20", token=TOKEN_B)
orders_b = rows_of((st, r))
check("乙店管理端订单列表不含甲店订单", all(x.get("orderNo") != ORDER_NO for x in orders_b),
      [x.get("orderNo") for x in orders_b][:3])
st, r = call("GET", "/api/admin/orders?pageNo=1&pageSize=20", token=ADMIN)
orders_plat = rows_of((st, r))
check("平台管理端订单列表不含子店订单", all(x.get("orderNo") != ORDER_NO for x in orders_plat),
      [x.get("orderNo") for x in orders_plat][:3])
st, r = call("GET", f"/api/admin/orders/{ORDER_A}", token=TOKEN_B)
check("乙店令牌直查甲店订单详情被拒", rejected((st, r)), str(r)[:140])
st, r = call("GET", "/api/orders", token=MEM_B)
check("乙店会员订单列表为空", not rows_of((st, r)), data_of((st, r)))
st, r = call("GET", "/api/orders", token=MEM_A)
check("甲店会员订单列表含本单", any(x.get("orderNo") == ORDER_NO for x in rows_of((st, r))),
      [x.get("orderNo") for x in rows_of((st, r))][:3])

# ---------- E. 售后隔离 ----------
print("== E. 售后隔离 ==")
st, r = call("GET", f"/api/orders/{ORDER_A}", token=MEM_A)
items = (data_of((st, r)) or {}).get("items") or []
ITEM_A = items[0].get("id") if items else None
check("甲店订单能取到明细行", bool(ITEM_A), items[:1])
st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A, "quantity": 1}], "reason": "隔离用例"}, token=MEM_A)
REFUND_A = (data_of((st, r)) or {}).get("id")
check("甲店订单申请仅退款成功", code_of((st, r)) == 0 and bool(REFUND_A), str(r)[:140])
st, r = call("GET", "/api/admin/refunds?pageNo=1&pageSize=20", token=TOKEN_A)
check("甲店管理端售后列表含本店售后单", any(x.get("id") == REFUND_A for x in rows_of((st, r))),
      [x.get("id") for x in rows_of((st, r))][:3])
st, r = call("GET", "/api/admin/refunds?pageNo=1&pageSize=20", token=TOKEN_B)
check("乙店管理端售后列表不含甲店售后单", all(x.get("id") != REFUND_A for x in rows_of((st, r))),
      [x.get("id") for x in rows_of((st, r))][:3])
st, r = call("GET", f"/api/admin/refunds/{REFUND_A}", token=TOKEN_B)
check("乙店令牌直查甲店售后详情被拒", rejected((st, r)), str(r)[:140])
st, r = call("GET", "/api/admin/refunds?pageNo=1&pageSize=20", token=ADMIN)
check("平台管理端售后列表不含子店售后单", all(x.get("id") != REFUND_A for x in rows_of((st, r))),
      [x.get("id") for x in rows_of((st, r))][:3])
st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A, "quantity": 1}], "reason": "跨店申请"}, token=MEM_B)
check("乙店会员对甲店订单申请售后被拒", rejected((st, r)), str(r)[:140])

# ---------- F. 运营配置隔离 ----------
print("== F. 运营配置隔离 ==")
stamp = "%Y-%m-%dT%H:%M:%S"
now_ts = time.strftime(stamp, time.localtime())
end_ts = time.strftime(stamp, time.localtime(time.time() + 30 * 86400))
st, r = call("POST", "/api/admin/coupons", {
    "name": f"隔离券{TAG}", "type": 1, "thresholdAmount": "50", "discountAmount": "5",
    "totalCount": 5, "startTime": now_ts, "endTime": end_ts,
}, token=TOKEN_A)
COUPON_A = data_of((st, r))
check("甲店建券成功", code_of((st, r)) == 0 and bool(COUPON_A), str(r)[:140])
st, r = call("GET", "/api/admin/coupons", token=TOKEN_A)
check("甲店管理端券列表含本店券",
      any(x.get("name") == f"隔离券{TAG}" for x in rows_of((st, r))), rows_of((st, r))[:2])
st, r = call("GET", "/api/admin/coupons", token=TOKEN_B)
check("乙店管理端券列表不含甲店券",
      all(x.get("name") != f"隔离券{TAG}" for x in rows_of((st, r))), rows_of((st, r))[:2])
st, r = call("GET", "/api/mall/coupons", tenant=CODE_B)
check("乙店公开领券中心不含甲店券",
      all(x.get("name") != f"隔离券{TAG}" for x in rows_of((st, r))), rows_of((st, r))[:2])

st, r = call("POST", "/api/admin/promotions", {
    "name": f"隔离满减{TAG}", "startTime": now_ts, "endTime": end_ts, "enabled": 1, "sortNo": 5,
    "tiers": [{"thresholdAmount": "50", "discountAmount": "5"}],
}, token=TOKEN_A)
PROMO_A = data_of((st, r))
check("甲店建满减成功", code_of((st, r)) == 0 and bool(PROMO_A), str(r)[:140])
st, r = call("GET", "/api/mall/promotions", tenant=CODE_A)
check("甲店公开满减含本店活动",
      any(x.get("name") == f"隔离满减{TAG}" for x in rows_of((st, r))), rows_of((st, r))[:2])
st, r = call("GET", "/api/mall/promotions", tenant=CODE_B)
check("乙店公开满减不含甲店活动",
      all(x.get("name") != f"隔离满减{TAG}" for x in rows_of((st, r))), rows_of((st, r))[:2])

st, r = call("PUT", "/api/admin/freight-rule",
             {"name": "隔离运费", "freeThreshold": "200", "baseFee": "8", "enabled": 1}, token=TOKEN_A)
check("甲店改运费规则成功", code_of((st, r)) == 0, str(r)[:140])
st, r = call("GET", "/api/admin/freight-rule", token=TOKEN_A)
rule_a = data_of((st, r)) or {}
check("甲店运费读到 8 元、200 免邮",
      abs(float(rule_a.get("baseFee") or 0) - 8) < 1e-6
      and abs(float(rule_a.get("freeThreshold") or 0) - 200) < 1e-6, rule_a)
st, r = call("GET", "/api/admin/freight-rule", token=TOKEN_B)
rule_b = data_of((st, r)) or {}
check("乙店运费仍是初始 0 元免邮",
      abs(float(rule_b.get("baseFee") or 0)) < 1e-6 and rule_b.get("permanentFree") is True, rule_b)

st, r = call("PUT", "/api/admin/sign-in-rule",
             {"name": "隔离签到", "basePoints": 9, "cycleDays": 7, "cycleBonus": 30,
              "sortNo": 10, "enabled": 1}, token=TOKEN_A)
check("甲店改签到规则成功", code_of((st, r)) == 0, str(r)[:140])
st, r = call("GET", "/api/mall/sign-in/rule", tenant=CODE_A)
check("甲店签到规则为 9 分", (data_of((st, r)) or {}).get("basePoints") == 9, data_of((st, r)))
st, r = call("GET", "/api/mall/sign-in/rule", tenant=CODE_B)
check("乙店签到规则仍为 5 分", (data_of((st, r)) or {}).get("basePoints") == 5, data_of((st, r)))

st, r = call("PUT", "/api/admin/comment-reward-rule",
             {"name": "隔离评价奖励", "basePoints": 15, "imagePoints": 25,
              "sortNo": 10, "enabled": 1}, token=TOKEN_A)
check("甲店改评价奖励成功", code_of((st, r)) == 0, str(r)[:140])
st, r = call("GET", "/api/mall/comment-reward", tenant=CODE_A)
check("甲店评价奖励为 15 基础分", (data_of((st, r)) or {}).get("basePoints") == 15, data_of((st, r)))
st, r = call("GET", "/api/mall/comment-reward", tenant=CODE_B)
check("乙店评价奖励仍为 10 基础分", (data_of((st, r)) or {}).get("basePoints") == 10, data_of((st, r)))

st, r = call("POST", "/api/admin/refund-reasons",
             {"code": f"ISO_{TAG}", "name": f"隔离原因{TAG}", "typeScope": 1, "sortNo": 6},
             token=TOKEN_A)
check("甲店新增售后原因成功", code_of((st, r)) == 0, str(r)[:140])
st, r = call("GET", "/api/mall/refund-reasons", tenant=CODE_B)
check("乙店公开售后原因不含甲店新增项",
      all(x.get("code") != f"ISO_{TAG}" for x in rows_of((st, r))), rows_of((st, r))[:3])

st, r = call("GET", "/api/admin/member-levels", token=TOKEN_A)
levels_a = rows_of((st, r))
silver_a = next((x for x in levels_a if x.get("code") == "SILVER"), None)
if silver_a:
    call("PUT", f"/api/admin/member-levels/{silver_a.get('id')}",
         {"code": "SILVER", "name": "白银（甲店改）", "growthMin": 1000,
          "pointRate": 1.6, "sortNo": 20, "enabled": 1}, token=TOKEN_A)
st, r = call("GET", "/api/mall/member-levels", tenant=CODE_B)
silver_b = next((x for x in rows_of((st, r)) if x.get("code") == "SILVER"), {})
check("甲店改等级倍率不影响乙店（乙店 SILVER 仍 1.2）",
      abs(float(silver_b.get("pointRate") or 0) - 1.2) < 1e-6, silver_b)

st, r = call("GET", "/api/admin/members?pageNo=1&pageSize=100", token=TOKEN_A)
members_a = rows_of((st, r))
phones_a = {x.get("phone") for x in members_a}
check("甲店会员列表含本店两个会员",
      PHONE_A in phones_a and PHONE_B in phones_a, sorted(phones_a)[:4])
id_a_of_phone_a = next((x.get("id") for x in members_a if x.get("phone") == PHONE_A), None)
st, r = call("GET", "/api/admin/members?pageNo=1&pageSize=100", token=TOKEN_B)
members_b = rows_of((st, r))
phones_b = {x.get("phone") for x in members_b}
check("乙店会员列表只有同手机号那一条（看不到甲店独有的会员）", PHONE_B not in phones_b,
      sorted(phones_b)[:4])
id_b_of_phone_a = next((x.get("id") for x in members_b if x.get("phone") == PHONE_A), None)
check("同一手机号在两店是两条不同会员记录",
      bool(id_a_of_phone_a) and bool(id_b_of_phone_a) and id_a_of_phone_a != id_b_of_phone_a,
      (id_a_of_phone_a, id_b_of_phone_a))

# ---------- G. 平台面守卫 ----------
print("== G. 平台面守卫 ==")
st, r = call("GET", "/api/admin/tenants", token=TOKEN_A)
check("子店管理员读店铺列表 403", code_of((st, r)) == 403, str(r)[:140])
st, r = call("GET", "/api/admin/dashboard/shops?days=7", token=TOKEN_A)
check("子店管理员读跨店看板 403", code_of((st, r)) == 403, str(r)[:140])
st, r = call("POST", f"/api/admin/tenants/{ID_B}/bootstrap", token=TOKEN_A)
check("子店管理员给别家店 bootstrap 403", code_of((st, r)) == 403, str(r)[:140])
st, r = call("PUT", f"/api/admin/tenants/{ID_B}", {"name": "偷改别家"}, token=TOKEN_A)
check("子店管理员改别家店铺资料 403", code_of((st, r)) == 403, str(r)[:140])
st, r = call("GET", "/api/admin/dashboard/shops?days=7", token=ADMIN)
check("平台超管可读跨店看板", code_of((st, r)) == 0, str(r)[:140])

# ---------- H. 上下文与停用 ----------
print("== H. 上下文与停用 ==")
st, r = call("GET", "/api/mall/spus?pageSize=100", token=MEM_A, tenant=CODE_B)
names_ctx = {x.get("name") for x in rows_of((st, r))}
check("带令牌时选店头被忽略（甲店会员看到甲店商品）",
      f"甲店隔离商品{TAG}" in names_ctx, sorted(names_ctx)[:4])
st, r = call("GET", "/api/mall/spus?pageSize=100", tenant=PLAT)
names_plat = {x.get("name") for x in rows_of((st, r))}
check("tenant=plat 与不传等价（都是平台自营商品）",
      f"甲店隔离商品{TAG}" not in names_plat, sorted(names_plat)[:4])
st, r = call("PUT", f"/api/admin/tenants/{ID_B}/status", {"status": 0}, token=ADMIN)
check("停用乙店成功", code_of((st, r)) == 0, str(r)[:140])
st, r = call("GET", "/api/mall/spus?pageSize=10", tenant=CODE_B)
check("停用后按乙店选店被拒（统一文案）",
      rejected((st, r)) and "店铺不存在或已停用" in msg_of((st, r)), str(r)[:160])
st, r = call("PUT", f"/api/admin/tenants/{ID_B}/status", {"status": 1}, token=ADMIN)
check("恢复启用乙店", code_of((st, r)) == 0, str(r)[:140])

# ---------- I. 清理 ----------
print("== I. 清理测试数据 ==")
if CREATED_IDS:
    ids = ",".join(str(i) for i in CREATED_IDS)
    # 先经 API 停用，让 TenantDirectory 的 60s 本地缓存失效，避免 SQL 删完后公开列表
    # 仍从缓存返回已删的店（读到 tenant_id 为空的租户行）
    for sid in CREATED_IDS:
        call("PUT", f"/api/admin/tenants/{sid}/status", {"status": 0}, token=ADMIN)
    cleaned = db_exec(";".join([
        f"DELETE FROM oms_return_trace WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_refund_pay WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_refund_item WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_refund WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_pay_record WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_package_item WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_package WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_item WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_stock_log WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_sku WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_spu WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_category WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_freight_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member_level WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_point_account WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_point_log WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_sign_in_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_comment_reward_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_refund_reason WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_promotion_tier WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_promotion WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_user_coupon WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_coupon WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_user WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_tenant WHERE id IN ({ids})",
    ]))
    if cleaned:
        st, r = call("GET", f"/api/admin/tenants?keyword={TAG}", token=ADMIN)
        left = [x.get("code") for x in rows_of((st, r)) if x.get("code") in CREATED_CODES]
        check("清理后店铺列表不再含用例店", not left, left)
        st, r = call("GET", "/api/mall/tenants")
        check("清理后公开店铺列表也不含用例店",
              all(x.get("code") not in CREATED_CODES for x in rows_of((st, r))), r)
    else:
        print("[SKIP] 未连上 MySQL，跳过清理")
else:
    print("[SKIP] 没有成功建店，无需清理")

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
