#!/usr/bin/env python3
"""会员体系全链路接口验证：注册/登录、游客资产迁移、地址簿、角色隔离、收货快照。

运行前置：后端 8081 已启动，且已导入演示商品（`./scripts/dev.sh start` 首启自动导入）。
所有断言均为纯接口调用，不依赖浏览器；手机号随机生成可重复运行。
"""
import json
import random
import urllib.error
import urllib.request

BASE = "http://localhost:8081"
results = []


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=15) as r:
            raw = r.read()
            try:
                return r.status, json.loads(raw)
            except Exception:
                return r.status, raw.decode()
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode()[:120]}


def check(name, cond, extra=""):
    results.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def code(r):
    return r.get("code") if isinstance(r, dict) else None


def pick_skus(n=3):
    """从公开接口取 n 个有库存的 SKU。

    演示数据与线上数据的 SKU 自增 ID 都不固定（初始化脚本从 1000 起），
    因此不能写死 skuId=1/2/3。
    """
    picked = []
    st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=8")
    spus = ((r.get("data") or {}).get("records") or []) if isinstance(r, dict) else []
    for spu in spus:
        st2, d = call("GET", f"/api/mall/spus/{spu['id']}")
        skus = ((d.get("data") or {}).get("skus") or []) if isinstance(d, dict) else []
        for sku in skus:
            stock = sku.get("stock")
            if stock is None or stock >= 3:
                picked.append(sku["id"])
        if len(picked) >= n:
            break
    if len(picked) < n:
        raise SystemExit(f"可用 SKU 不足（需要 {n} 个），请先启动服务让初始化数据导入")
    return picked[:n]


SKU_A, SKU_B, SKU_C = pick_skus()

phone = "138%08d" % random.randint(0, 99999999)
cid = "member-e2e-%d" % random.randint(0, 10 ** 9)

# 1. 游客会话 + 加购 + 下单，制造待迁移资产
st, r = call("POST", "/api/mall/guest", {"clientId": cid})
guest = (r.get("data") or {}).get("token")
check("游客令牌签发", st == 200 and code(r) == 0 and bool(guest), r)

st, r = call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 2}, guest)
check(f"游客加购 sku={SKU_A} x2", st == 200 and code(r) == 0, r)
st, r = call("POST", "/api/cart/items", {"skuId": SKU_B, "quantity": 1}, guest)
check(f"游客加购 sku={SKU_B} x1", st == 200 and code(r) == 0, r)
st, r = call("POST", "/api/orders", {"skuIds": [SKU_A], "remark": "游客下单"}, guest)
guest_order = (r.get("data") or {}).get("orderId")
check("游客下单成功", st == 200 and code(r) == 0 and bool(guest_order), r)

# 2. 注册并携带游客令牌 → 资产迁移
st, r = call("POST", "/api/member/auth/register",
             {"phone": phone, "password": "abc12345", "guestToken": guest})
d = r.get("data") or {}
member = d.get("accessToken")
check("手机号注册成功", st == 200 and code(r) == 0 and bool(member), r)
check("游客购物车已迁移", d.get("mergedCartLines", 0) >= 1, r)
check("游客历史订单已迁移", d.get("mergedOrders", 0) >= 1, r)
check("注册返回会员脱敏信息", isinstance(d.get("member"), dict), r)

# 3. 迁移后资产可见
st, r = call("GET", "/api/cart", None, member)
lines = r.get("data") if isinstance(r.get("data"), list) else []
check(f"会员购物车看到迁入商品 sku={SKU_B}", any(l["skuId"] == SKU_B and l["quantity"] == 1 for l in lines), lines)
st, r = call("GET", "/api/orders", None, member)
records = (r.get("data") or {}).get("records") or []
check("会员订单列表看到迁入订单", any(o["id"] == guest_order for o in records), records)

# 4. 会员资料
st, r = call("GET", "/api/member/profile", None, member)
check("会员资料手机号脱敏", st == 200 and r["data"]["phone"].count("*") == 4, r)

# 5. 地址簿 CRUD + 默认地址唯一
st, r = call("POST", "/api/member/addresses", {
    "receiverName": "张三", "receiverPhone": phone, "province": "浙江省",
    "city": "杭州市", "district": "西湖区", "detail": "文三路 100 号", "isDefault": True}, member)
addr1 = (r.get("data") or {}).get("id")
check("新增首条收货地址", st == 200 and bool(addr1), r)
st, r = call("GET", "/api/member/addresses", None, member)
addrs = r.get("data") or []
check("首条地址自动为默认", len(addrs) == 1 and addrs[0]["isDefault"] == 1, addrs)
st, r = call("POST", "/api/member/addresses", {
    "receiverName": "李四", "receiverPhone": phone, "province": "江苏省",
    "city": "南京市", "district": "鼓楼区", "detail": "中山路 1 号", "isDefault": True}, member)
addr2 = (r.get("data") or {}).get("id")
check("新增第二条并设默认", st == 200 and bool(addr2), r)
st, r = call("GET", "/api/member/addresses", None, member)
defaults = [a for a in r["data"] if a.get("isDefault") == 1]
check("默认地址唯一且切换到新地址", len(defaults) == 1 and defaults[0]["id"] == addr2, r.get("data"))
call("DELETE", f"/api/member/addresses/{addr2}", None, member)
st, r = call("GET", "/api/member/addresses", None, member)
addrs = r.get("data") or []
defaults = [a for a in addrs if a.get("isDefault") == 1]
check("删除默认地址后自动补默认", len(addrs) == 1 and len(defaults) == 1, addrs)

# 6. 登录 + 密码校验
st, r = call("POST", "/api/member/auth/login", {"phone": phone, "password": "abc12345"})
check("重新登录成功", st == 200 and code(r) == 0 and bool((r.get("data") or {}).get("accessToken")), r)
st, r = call("POST", "/api/member/auth/login", {"phone": phone, "password": "wrong123"})
check("错误密码被拒", code(r) == 400, r)

# 7. 订单收货信息快照
st, r = call("POST", "/api/cart/items", {"skuId": SKU_C, "quantity": 1}, member)
st, r = call("POST", "/api/orders", {
    "skuIds": [SKU_C], "receiverName": "王五", "receiverPhone": "13900001111",
    "receiverAddress": "浙江省 杭州市 西湖区 文三路 1 号"}, member)
snap_order = (r.get("data") or {}).get("orderId")
check("带收货信息下单成功", st == 200 and bool(snap_order), r)
st, r = call("GET", f"/api/orders/{snap_order}", None, member)
d = r.get("data") or {}
check("订单收货信息快照落库",
      d.get("receiverName") == "王五" and str(d.get("receiverAddress", "")).startswith("浙江省"), d)

# 8. 角色隔离
st, r = call("GET", "/api/member/profile", None, guest)
check("游客访问会员接口被拒(403)", st == 403, r)
st, r = call("GET", "/api/admin/orders", None, member)
check("会员访问管理接口被拒(403)", st == 403, r)
st, r = call("POST", "/api/member/auth/register", {"phone": phone, "password": "abc12345"})
check("重复手机号注册被拒", code(r) == 400, r)
st, r = call("POST", "/api/member/auth/register", {"phone": "12345", "password": "abc12345"})
check("非法手机号被拒", code(r) == 400, r)

passed = sum(results)
print(f"\n===== 会员链路 {passed}/{len(results)} 通过 =====")
raise SystemExit(0 if passed == len(results) else 1)
