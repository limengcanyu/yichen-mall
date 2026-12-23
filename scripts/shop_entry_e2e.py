#!/usr/bin/env python3
"""M40 H5 多店铺入口回归（接口层，覆盖选店头 / 店铺列表 / 商品与购物车隔离 / 子店下单 / 启停联动）。

覆盖：
  公开列表   —— GET /api/mall/tenants 免登录可读、平台自营第一、字段只有 code/name/platform、
                平台标记与编码一致、顺序稳定、停用店不出现
  选店头     —— 无令牌时 X-Tenant-Code 决定租户：子店空商品、编码大小写不敏感、
                plat 与不传等价、不存在/停用店统一 400「店铺不存在或已停用」
  令牌优先   —— 有令牌时 header 一律被忽略（游客令牌 tid=plat 带子店 header 仍读 plat 数据）
  商品隔离   —— 子店自建分类与商品后，两店商品列表/详情互不可见
  购物车隔离 —— 同一 clientId 在两店的游客 userId 相同，但购物车各一份；来回切店互不覆盖
  子店下单   —— 游客在子店下单 + MOCK 支付成功，订单只出现在子店；平台游客看不到该单
  子店会员   —— 带 tenantCode 注册/登录，令牌 tid 绑店铺；同手机号平台可再注册一份；
                同店重复注册被拒；会员订单与游客订单互不可见
  启停联动   —— 停用后选店头立即 400（不等缓存过期）、列表里消失；重新启用立即恢复
  清理       —— 用例新建的店铺连同主数据、商品、订单、会员、账号一起从库里删掉

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis/S3 就绪
    export YICHEN_ADMIN_PASSWORD=...            # 平台超管密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（清理测试店铺用，缺 docker 时跳过）
"""
import base64
import itertools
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
REDIS_CONTAINER = os.environ.get("YICHEN_REDIS_CONTAINER", "yichen-mall-redis-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（平台超管密码）")

RESULTS = []
TAG = f"{int(time.time()) % 1000000:06d}"
PHONE_SEQ = itertools.count(1)
CODE = f"e2e_shop_{TAG}"
SUB_ADMIN = "shopboss"
SUB_PWD = "boss123456"
CREATED_IDS = []
PLAT = "plat"


def new_phone():
    return "13" + TAG + f"{next(PHONE_SEQ):03d}"


def call(method, path, body=None, token=None, tenant=None):
    """tenant：模拟 H5 的选店头（X-Tenant-Code），有令牌时后端会忽略它。"""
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


def jwt_tid(token):
    payload = token.split(".")[1]
    payload += "=" * (-len(payload) % 4)
    return json.loads(base64.urlsafe_b64decode(payload)).get("tid")


def guest(client_id=None, tenant=None):
    body = {"clientId": client_id} if client_id else {}
    st, r = call("POST", "/api/mall/guest", body, tenant=tenant)
    d = data_of((st, r)) or {}
    return d.get("token") or "", d.get("clientId") or "", d.get("userId")


def total_of(pair):
    d = data_of(pair) or {}
    return d.get("total")


def redis_del(pattern):
    """只删本次用例自己的购物车 key（按 userId 精确匹配），不碰别的数据。"""
    try:
        scan = subprocess.run(
            ["docker", "exec", REDIS_CONTAINER, "redis-cli", "--scan", "--pattern", pattern],
            capture_output=True, text=True, timeout=30)
        keys = [k for k in scan.stdout.split() if k]
        for key in keys:
            subprocess.run(["docker", "exec", REDIS_CONTAINER, "redis-cli", "DEL", key],
                           capture_output=True, timeout=10)
        return True
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


def db_exec(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=60)
        return out.returncode == 0
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


# ---------- A. 公开店铺列表 ----------
print("== A. 公开店铺列表 ==")
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = ((data_of((st, r)) or {}).get("accessToken")) or ""
check("平台超管登录成功", code_of((st, r)) == 0 and bool(ADMIN), r)

st, r = call("GET", "/api/mall/tenants")
shops = data_of((st, r)) or []
check("店铺列表免登录可访问", st == 200 and code_of((st, r)) == 0, r)
check("店铺列表非空且含平台自营", isinstance(shops, list) and len(shops) >= 1, shops)
check("平台自营固定在第一位", shops and shops[0].get("code") == PLAT and shops[0].get("platform") is True, shops[:1])
check("店铺项字段只有 code/name/platform",
      all(set(x) == {"code", "name", "platform"} for x in shops), shops[:1])
check("platform 标记与编码一致（只有 plat 是平台自营）",
      all((x.get("code") == PLAT) == bool(x.get("platform")) for x in shops), shops)
check("店铺名与编码都非空",
      all((x.get("name") or "").strip() and (x.get("code") or "").strip() for x in shops), shops)
st2, r2 = call("GET", "/api/mall/tenants")
check("连续两次请求顺序稳定", data_of((st, r2)) == shops, [x.get("code") for x in (data_of((st, r2)) or [])])

# ---------- B. 建临时店铺（供后续隔离用例使用） ----------
print("== B. 新建临时店铺 ==")
st, r = call("POST", "/api/admin/tenants", {
    "code": CODE, "name": "E2E 选店店铺", "contact": "选店验证",
    "adminUsername": SUB_ADMIN, "adminPassword": SUB_PWD,
}, token=ADMIN)
shop = data_of((st, r)) or {}
SHOP_ID = shop.get("id")
if SHOP_ID:
    CREATED_IDS.append(SHOP_ID)
check("新建临时店铺成功", code_of((st, r)) == 0 and isinstance(SHOP_ID, int), r)

st, r = call("POST", f"/api/admin/tenants/{SHOP_ID}/bootstrap", token=ADMIN)
boot = data_of((st, r)) or {}
check("临时店铺初始化主数据", code_of((st, r)) == 0 and (boot.get("created") or {}).get("categories") == 3, r)

st, r = call("GET", "/api/mall/tenants")
check("新店出现在公开列表且非平台自营",
      any(x.get("code") == CODE and x.get("platform") is False for x in (data_of((st, r)) or [])), r)

st, r = call("POST", "/api/auth/login",
             {"username": SUB_ADMIN, "password": SUB_PWD, "tenantCode": CODE})
SUB_TOKEN = ((data_of((st, r)) or {}).get("accessToken")) or ""
check("子店管理员登录成功", code_of((st, r)) == 0 and bool(SUB_TOKEN), r)
check("子店管理员令牌 tid 绑定店铺", jwt_tid(SUB_TOKEN) == SHOP_ID, jwt_tid(SUB_TOKEN) if SUB_TOKEN else None)

# ---------- C. 选店头决定租户 ----------
print("== C. 选店头决定租户 ==")
st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1")
plat_total = total_of((st, r))
check("不带头读到平台自营商品", code_of((st, r)) == 0 and (plat_total or 0) > 0, plat_total)

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", tenant=PLAT)
check("带头 plat 与不带头等价", total_of((st, r)) == plat_total, total_of((st, r)))

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", tenant=CODE)
check("带头切到子店（还没有商品 → 总数 0）", code_of((st, r)) == 0 and total_of((st, r)) == 0, r)

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", tenant=CODE.upper())
check("选店头编码大小写不敏感", code_of((st, r)) == 0 and total_of((st, r)) == 0, r)

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", tenant=f"ghost_{TAG}")
check("选店头指向不存在的店 → 400 统一文案",
      st == 200 and code_of((st, r)) == 400 and "店铺不存在或已停用" in msg_of((st, r)), r)

st, r = call("GET", "/api/mall/categories", tenant=CODE)
sub_cats = data_of((st, r)) or []
check("子店分类树是初始化播种的 3 个", len(sub_cats) == 3, [c.get("name") for c in sub_cats])

# 令牌优先：游客令牌签在 plat，带子店 header 仍读 plat 数据
PLAT_GUEST, PLAT_CLIENT, PLAT_USER = guest(f"shop-{TAG}-plat")
check("平台游客令牌签发成功", bool(PLAT_GUEST), PLAT_USER)
st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", token=PLAT_GUEST, tenant=CODE)
check("有令牌时选店头被忽略（仍读平台自营）", total_of((st, r)) == plat_total, total_of((st, r)))
check("平台游客令牌 tid=0", jwt_tid(PLAT_GUEST) == 0, jwt_tid(PLAT_GUEST))

SUB_GUEST, SUB_CLIENT, SUB_USER = guest(PLAT_CLIENT, tenant=CODE)
check("同一 clientId 在子店签到的游客 userId 不变", SUB_USER == PLAT_USER, (PLAT_USER, SUB_USER))
check("同一 clientId 设不同的店铺（令牌 tid=子店）",
      jwt_tid(SUB_GUEST) == SHOP_ID if SUB_GUEST else False, jwt_tid(SUB_GUEST) if SUB_GUEST else None)
check("clientId 保持不变（身份不按店铺签发）", SUB_CLIENT == PLAT_CLIENT, (PLAT_CLIENT, SUB_CLIENT))

# ---------- D. 子店建分类与商品 ----------
print("== D. 子店建分类与商品 ==")
st, r = call("GET", "/api/admin/categories/tree", token=SUB_TOKEN)
tree = data_of((st, r)) or []
SUB_CAT_ID = None
for node in tree:
    if node.get("id"):
        SUB_CAT_ID = node["id"]
        break
check("子店管理端能读到本店分类树", code_of((st, r)) == 0 and bool(SUB_CAT_ID), str(tree)[:160])

st, r = call("POST", "/api/admin/spus", {
    "name": f"E2E子店商品{TAG}", "categoryId": SUB_CAT_ID, "subTitle": "选店隔离用例",
    "skus": [{"name": "默认规格", "price": 99.50, "stock": 20}],
}, token=SUB_TOKEN)
SUB_SPU_ID = data_of((st, r)) if isinstance(data_of((st, r)), int) else None
check("子店管理端能建商品", code_of((st, r)) == 0 and bool(SUB_SPU_ID), r)

st, r = call("PUT", f"/api/admin/spus/{SUB_SPU_ID}/status", {"status": 1}, token=SUB_TOKEN)
check("子店商品上架", code_of((st, r)) == 0, r)

st, r = call("GET", f"/api/admin/spus/{SUB_SPU_ID}", token=SUB_TOKEN)
sub_skus = (data_of((st, r)) or {}).get("skus") or []
SUB_SKU_ID = sub_skus[0]["id"] if sub_skus else None
check("子店商品带 SKU 且价格为 99.50",
      bool(SUB_SKU_ID) and round(float(sub_skus[0].get("price") or 0), 2) == 99.50,
      sub_skus[:1])

# ---------- E. 商品隔离 ----------
print("== E. 商品隔离 ==")
st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=50", tenant=CODE)
sub_records = (data_of((st, r)) or {}).get("records") or []
check("子店商品列表只有自己那 1 个且价格对齐",
      len(sub_records) == 1 and sub_records[0].get("id") == SUB_SPU_ID
      and round(float(sub_records[0].get("price") or 0), 2) == 99.50, sub_records[:1])

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=50", tenant=PLAT)
plat_ids = {x.get("id") for x in ((data_of((st, r)) or {}).get("records") or [])}
check("平台商品列表不含子店商品", SUB_SPU_ID not in plat_ids, list(plat_ids)[:5])

st, r = call("GET", f"/api/mall/spus/{SUB_SPU_ID}", tenant=PLAT)
check("平台查子店商品详情取不到（业务错误或空数据）",
      code_of((st, r)) != 0 or not data_of((st, r)), r)

PLAT_SPU_ID = next(iter(plat_ids), None)
if PLAT_SPU_ID:
    st, r = call("GET", f"/api/mall/spus/{PLAT_SPU_ID}", tenant=CODE)
    check("子店查平台商品详情取不到",
          code_of((st, r)) != 0 or not data_of((st, r)), r)
else:
    check("子店查平台商品详情取不到", False, "平台商品列表为空")

# ---------- F. 购物车跨店隔离 ----------
print("== F. 购物车跨店隔离 ==")
st, r = call("GET", f"/api/mall/spus/{PLAT_SPU_ID}")
plat_skus = (data_of((st, r)) or {}).get("skus") or []
PLAT_SKU_ID = plat_skus[0]["id"] if plat_skus else None
check("取到平台 SKU 用于加购", bool(PLAT_SKU_ID), plat_skus[:1])

st, r = call("POST", "/api/cart/items", {"skuId": PLAT_SKU_ID, "quantity": 2}, token=PLAT_GUEST)
check("平台游客加购成功", code_of((st, r)) == 0, r)
st, r = call("GET", "/api/cart", token=PLAT_GUEST)
plat_cart = data_of((st, r)) or []
check("平台购物车 1 行", len(plat_cart) == 1 and plat_cart[0].get("skuId") == PLAT_SKU_ID, plat_cart[:1])

st, r = call("GET", "/api/cart", token=SUB_GUEST)
check("子店购物车为空（同一游客不串店）", len(data_of((st, r)) or []) == 0, data_of((st, r)))

st, r = call("POST", "/api/cart/items", {"skuId": SUB_SKU_ID, "quantity": 1}, token=SUB_GUEST)
check("子店游客加购子店商品成功", code_of((st, r)) == 0, r)
st, r = call("GET", "/api/cart", token=SUB_GUEST)
sub_cart = data_of((st, r)) or []
check("子店购物车只有子店商品", len(sub_cart) == 1 and sub_cart[0].get("skuId") == SUB_SKU_ID, sub_cart[:1])

st, r = call("GET", "/api/cart", token=PLAT_GUEST)
check("切回平台购物车仍只有平台商品", len(data_of((st, r)) or []) == 1, data_of((st, r)))

# ---------- G. 子店下单与支付 ----------
print("== G. 子店下单与支付 ==")
st, r = call("POST", "/api/orders", {"skuIds": [SUB_SKU_ID], "remark": "选店验证"}, token=SUB_GUEST)
order = data_of((st, r)) or {}
SUB_ORDER_ID = order.get("orderId")
check("子店游客下单成功", code_of((st, r)) == 0 and bool(SUB_ORDER_ID), r)

st, r = call("GET", "/api/orders?pageNo=1&pageSize=10", token=SUB_GUEST)
sub_orders = (data_of((st, r)) or {}).get("records") or []
check("子店订单列表含该单", any(x.get("id") == SUB_ORDER_ID for x in sub_orders), sub_orders[:1])

st, r = call("GET", "/api/orders?pageNo=1&pageSize=10", token=PLAT_GUEST)
plat_orders = (data_of((st, r)) or {}).get("records") or []
check("平台游客看不到子店订单", all(x.get("id") != SUB_ORDER_ID for x in plat_orders), plat_orders[:1])

if SUB_ORDER_ID:
    st, r = call("POST", "/api/payments", {"orderId": SUB_ORDER_ID, "channel": "mock"}, token=SUB_GUEST)
    pay_no = (data_of((st, r)) or {}).get("payNo")
    check("子店订单创建支付单", code_of((st, r)) == 0 and bool(pay_no), r)
    if pay_no:
        st, r = call("POST", f"/api/payments/{pay_no}/confirm", token=SUB_GUEST)
        check("子店订单 MOCK 支付成功", code_of((st, r)) == 0, r)
    st, r = call("GET", f"/api/orders/{SUB_ORDER_ID}", token=SUB_GUEST)
    detail = data_of((st, r)) or {}
    check("子店订单详情状态为已支付", detail.get("status") == 1, detail.get("status"))
    check("子店订单实付等于商品价 99.50", round(float(detail.get("payAmount") or 0), 2) == 99.50,
          detail.get("payAmount"))

# ---------- H. 子店会员 ----------
print("== H. 子店会员 ==")
phone = new_phone()
st, r = call("POST", "/api/member/auth/register",
             {"phone": phone, "password": "pass1234", "tenantCode": CODE})
check("子店注册会员成功", code_of((st, r)) == 0, r)

st, r = call("POST", "/api/member/auth/login",
             {"phone": phone, "password": "pass1234", "tenantCode": CODE})
SUB_MEMBER = ((data_of((st, r)) or {}).get("accessToken")) or ""
check("子店会员登录成功", code_of((st, r)) == 0 and bool(SUB_MEMBER), r)
check("子店会员令牌 tid 绑店铺", jwt_tid(SUB_MEMBER) == SHOP_ID if SUB_MEMBER else False,
      jwt_tid(SUB_MEMBER) if SUB_MEMBER else None)

st, r = call("POST", "/api/member/auth/register", {"phone": phone, "password": "pass1234", "tenantCode": CODE})
check("同店重复注册被拒", code_of((st, r)) != 0 and "已注册" in msg_of((st, r)), r)

st, r = call("POST", "/api/member/auth/register", {"phone": phone, "password": "pass1234"})
check("同手机号可在平台自营再注册一份（会员按店铺唯一）", code_of((st, r)) == 0, r)

st, r = call("GET", "/api/orders?pageNo=1&pageSize=10", token=SUB_MEMBER)
member_orders = (data_of((st, r)) or {}).get("records") or []
check("新会员看不到该店游客的订单", all(x.get("id") != SUB_ORDER_ID for x in member_orders), member_orders[:1])

st, r = call("GET", "/api/member/points", token=SUB_MEMBER)
check("子店会员能读到自己店铺的积分账户", code_of((st, r)) == 0, r)

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", token=SUB_MEMBER, tenant=PLAT)
check("子店会员令牌 + 平台 header 仍按令牌走子店", total_of((st, r)) == 1, total_of((st, r)))

# ---------- I. 启停联动（缓存立即失效） ----------
print("== I. 启停联动 ==")
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}/status", {"status": 0}, token=ADMIN)
check("平台超管停用子店", code_of((st, r)) == 0, r)

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", tenant=CODE)
check("停用后选店头立即 400（不依赖缓存过期）",
      code_of((st, r)) == 400 and "店铺不存在或已停用" in msg_of((st, r)), r)

st, r = call("GET", "/api/mall/tenants")
check("停用店从公开列表消失", all(x.get("code") != CODE for x in (data_of((st, r)) or [])), r)

sub_admin_login_code, _ = (lambda p: (code_of(p), p))(call(
    "POST", "/api/auth/login", {"username": SUB_ADMIN, "password": SUB_PWD, "tenantCode": CODE}))
check("停用后子店管理员无法登录", sub_admin_login_code != 0, sub_admin_login_code)

st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}/status", {"status": 1}, token=ADMIN)
check("平台超管重新启用子店", code_of((st, r)) == 0, r)

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", tenant=CODE)
check("启用后选店头立即恢复（商品回到 1 个）", code_of((st, r)) == 0 and total_of((st, r)) == 1, r)

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=1", tenant=PLAT)
check("启用/停用不影响平台自营", total_of((st, r)) == plat_total, total_of((st, r)))

# ---------- J. 清理 ----------
print("== J. 清理测试店铺 ==")
if CREATED_IDS:
    ids = ",".join(str(i) for i in CREATED_IDS)
    # 先经 API 停用，让 TenantDirectory 的 60s 本地缓存失效——否则 SQL 删完店铺后
    # 公开列表还会从缓存里把已删的店吐出来（M43 全量回归踩到过，属测试脚手架问题）
    for sid in CREATED_IDS:
        call("PUT", f"/api/admin/tenants/{sid}/status", {"status": 0}, token=ADMIN)
    cleaned = db_exec(";".join([
        f"DELETE FROM oms_pay_record WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_item WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_package_item WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_package WHERE tenant_id IN ({ids})",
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
        f"DELETE FROM sys_user WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_tenant WHERE id IN ({ids})",
        # 平台自营侧本次注册的会员（同手机号那份）
        f"DELETE FROM ums_point_account WHERE member_id IN "
        f"(SELECT id FROM ums_member WHERE phone LIKE '13{TAG}%')",
        f"DELETE FROM ums_point_log WHERE member_id IN "
        f"(SELECT id FROM ums_member WHERE phone LIKE '13{TAG}%')",
        f"DELETE FROM ums_member WHERE phone LIKE '13{TAG}%'",
    ]))
    if cleaned:
        st, r = call("GET", "/api/mall/tenants")
        left = [x for x in (data_of((st, r)) or []) if x.get("code") == CODE]
        check("清理后公开列表不再含 e2e 店铺", not left, left)
        # 同一游客在两店各有一把购物车 key，按 userId 精确清掉
        if redis_del(f"yichen:cart:*:{PLAT_USER}"):
            print("[OK] 已清理本次游客的购物车 key")
        else:
            print("[SKIP] 未连上 Redis，购物车 key 留待 TTL 过期")
    else:
        print("[SKIP] 未连上 MySQL，跳过测试店铺清理（下次 down -v 会一并清掉）")
else:
    print("[SKIP] 没有成功建店，无需清理")

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
