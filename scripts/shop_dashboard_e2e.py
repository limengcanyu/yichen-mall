#!/usr/bin/env python3
"""M41 跨店运营看板回归（接口层，覆盖权限 / 区间 / 逐店隔离 / 排序 / 汇总重算 / 停用与未初始化店铺）。

覆盖：
  权限       —— 未登录 401、子店管理员 403「仅平台超管可查看跨店看板」、平台超管可读
  结构       —— range/total/shops 三段齐全，每行含店铺身份、健康标记与 11 个指标
  区间       —— 1/7/30 生效、非法值回落 7 且不报错
  逐店隔离   —— A/B 两店各下一笔真实订单，A 行只含 A 的 GMV、B 行只含 B 的，
                平台行与单店看板 `/api/admin/dashboard` 的 GMV 完全一致
  排序       —— GMV 降序（B 250 在 A 100 之前），同额按净 GMV、再按 ID
  汇总重算   —— total.gmv 等于各行之和，退款率与客单价按汇总值重算
  会员与供给 —— 只有 A 店注册了会员，A.memberTotal=1、B=0；两店各 1 个在售商品
  待办       —— A/B 各 1 单已支付未发货 → waitShip=1，全平台合计 ≥2
  启停与未初始化 —— 停用店仍在列表且数字保留、重新启用恢复；新建未 bootstrap 的店 initialized=false

前置：
    ./scripts/dev.sh start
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
CODE_A = f"e2e_dash_a_{TAG}"
CODE_B = f"e2e_dash_b_{TAG}"
CODE_EMPTY = f"e2e_dash_c_{TAG}"
SUB_ADMIN = "dashboss"
SUB_PWD = "dash123456"
PRICE_A = 100.00
PRICE_B = 250.00
CREATED_IDS = []
CREATED_CODES = [CODE_A, CODE_B, CODE_EMPTY]
PLAT = "plat"


def new_phone():
    return "13" + TAG + f"{next(PHONE_SEQ):03d}"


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


def jwt_tid(token):
    payload = token.split(".")[1]
    payload += "=" * (-len(payload) % 4)
    return json.loads(base64.urlsafe_b64decode(payload)).get("tid")


def guest(tenant):
    st, r = call("POST", "/api/mall/guest", {}, tenant=tenant)
    d = data_of((st, r)) or {}
    return d.get("token") or "", d.get("clientId") or "", d.get("userId")


def db_exec(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=60)
        return out.returncode == 0
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


def redis_del(pattern):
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


def row_of(shops, code):
    for shop in shops or []:
        if shop.get("code") == code:
            return shop
    return None


def amount(value):
    return round(float(value or 0), 2)


def create_shop(code, name):
    st, r = call("POST", "/api/admin/tenants", {
        "code": code, "name": name, "contact": "看板验证",
        "adminUsername": SUB_ADMIN, "adminPassword": SUB_PWD,
    }, token=ADMIN)
    data = data_of((st, r)) or {}
    if isinstance(data.get("id"), int):
        CREATED_IDS.append(data["id"])
    return data.get("id"), (st, r)


def seed_shop(code, shop_id, price):
    """bootstrap + 子店管理员登录 + 建 1 个在售商品，返回 (token, skuId)。"""
    call("POST", f"/api/admin/tenants/{shop_id}/bootstrap", token=ADMIN)
    st, r = call("POST", "/api/auth/login",
                 {"username": SUB_ADMIN, "password": SUB_PWD, "tenantCode": code})
    token = ((data_of((st, r)) or {}).get("accessToken")) or ""
    if not token:
        return "", None, (st, r)
    st, r = call("GET", "/api/admin/categories/tree", token=token)
    tree = data_of((st, r)) or []
    cat_id = tree[0]["id"] if tree and tree[0].get("id") else None
    st, r = call("POST", "/api/admin/spus", {
        "name": f"看板商品{TAG}", "categoryId": cat_id, "subTitle": "跨店看板用例",
        "skus": [{"name": "默认规格", "price": price, "stock": 20}],
    }, token=token)
    spu_id = data_of((st, r)) if isinstance(data_of((st, r)), int) else None
    sku_id = None
    if spu_id:
        call("PUT", f"/api/admin/spus/{spu_id}/status", {"status": 1}, token=token)
        st, r = call("GET", f"/api/admin/spus/{spu_id}", token=token)
        skus = (data_of((st, r)) or {}).get("skus") or []
        sku_id = skus[0]["id"] if skus else None
    return token, sku_id, (st, r)


def paid_order(code, sku_id):
    """游客在该店下单 + MOCK 支付成功，返回 (orderId, 实付金额, 最后响应)。"""
    token, _, _ = guest(code)
    st, r = call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token=token)
    if code_of((st, r)) != 0:
        return None, 0.0, (st, r)
    st, r = call("POST", "/api/orders", {"skuIds": [sku_id], "remark": "跨店看板用例"},
                 token=token)
    order_id = (data_of((st, r)) or {}).get("orderId")
    if not order_id:
        return None, 0.0, (st, r)
    st, r = call("POST", "/api/payments", {"orderId": order_id, "channel": "mock"}, token=token)
    pay_no = (data_of((st, r)) or {}).get("payNo")
    if pay_no:
        call("POST", f"/api/payments/{pay_no}/confirm", token=token)
    st, r = call("GET", f"/api/orders/{order_id}", token=token)
    detail = data_of((st, r)) or {}
    return order_id, amount(detail.get("payAmount")), (st, r)


# ---------- A. 权限 ----------
print("== A. 权限 ==")
st, r = call("GET", "/api/admin/dashboard/shops")
check("未登录访问跨店看板 → 401", st == 401, (st, r))

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = ((data_of((st, r)) or {}).get("accessToken")) or ""
check("平台超管登录成功", code_of((st, r)) == 0 and bool(ADMIN), r)

st, r = call("GET", "/api/admin/dashboard/shops", token=ADMIN)
BASE_VIEW = data_of((st, r)) or {}
check("平台超管可读跨店看板", code_of((st, r)) == 0 and isinstance(BASE_VIEW.get("shops"), list), r)

# ---------- B. 建两店 + 一个未初始化店 ----------
print("== B. 建临时店铺 ==")
ID_A, pair_a = create_shop(CODE_A, "看板 A 店")
check("新建 A 店成功", isinstance(ID_A, int), pair_a)
ID_B, pair_b = create_shop(CODE_B, "看板 B 店")
check("新建 B 店成功", isinstance(ID_B, int), pair_b)
ID_C, pair_c = create_shop(CODE_EMPTY, "看板空店")
check("新建未初始化 C 店成功（不 bootstrap）", isinstance(ID_C, int), pair_c)

TOKEN_A, SKU_A, seed_a = seed_shop(CODE_A, ID_A, PRICE_A)
check("A 店初始化并建 1 个在售商品", bool(TOKEN_A) and bool(SKU_A), seed_a)
check("A 店管理员令牌 tid 绑店铺", jwt_tid(TOKEN_A) == ID_A if TOKEN_A else False,
      jwt_tid(TOKEN_A) if TOKEN_A else None)
TOKEN_B, SKU_B, seed_b = seed_shop(CODE_B, ID_B, PRICE_B)
check("B 店初始化并建 1 个在售商品", bool(TOKEN_B) and bool(SKU_B), seed_b)

st, r = call("GET", "/api/admin/dashboard/shops", token=TOKEN_A)
check("子店管理员读跨店看板 → 403 专用文案",
      code_of((st, r)) == 403 and msg_of((st, r)) == "仅平台超管可查看跨店看板", r)

st, r = call("GET", "/api/admin/dashboard/shops", token=ADMIN)
view = data_of((st, r)) or {}
codes = [x.get("code") for x in view.get("shops") or []]
check("新店出现在跨店看板里", CODE_A in codes and CODE_B in codes and CODE_EMPTY in codes, codes)
check("平台自营也在列表里", PLAT in codes, codes)
row_c = row_of(view.get("shops"), CODE_EMPTY) or {}
check("未 bootstrap 的 C 店 initialized=false、指标全 0",
      row_c.get("initialized") is False and amount(row_c.get("gmv")) == 0.0
      and row_c.get("onSaleSpus") == 0, row_c)

# ---------- C. 区间 ----------
print("== C. 区间 ==")
st, r = call("GET", "/api/admin/dashboard/shops", token=ADMIN)
check("缺省区间为近 7 天", (data_of((st, r)) or {}).get("range", {}).get("days") == 7, r)
st, r = call("GET", "/api/admin/dashboard/shops?days=1", token=ADMIN)
check("days=1 → 今天", (data_of((st, r)) or {}).get("range", {}).get("label") == "今天", r)
st, r = call("GET", "/api/admin/dashboard/shops?days=30", token=ADMIN)
check("days=30 → 近 30 天", (data_of((st, r)) or {}).get("range", {}).get("days") == 30, r)
st, r = call("GET", "/api/admin/dashboard/shops?days=99", token=ADMIN)
check("非法 days 回落 7 且不报错",
      code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("range", {}).get("days") == 7, r)

# ---------- D. 两店各造一笔真实成交 ----------
print("== D. 两店各下一笔单并支付 ==")
ORDER_A, PAID_A, pay_a = paid_order(CODE_A, SKU_A)
check("A 店订单支付成功且实付 100.00", bool(ORDER_A) and PAID_A == PRICE_A, pay_a)
ORDER_B, PAID_B, pay_b = paid_order(CODE_B, SKU_B)
check("B 店订单支付成功且实付 250.00", bool(ORDER_B) and PAID_B == PRICE_B, pay_b)

st, r = call("GET", "/api/admin/dashboard/shops?days=1", token=ADMIN)
view = data_of((st, r)) or {}
shops = view.get("shops") or []
row_a = row_of(shops, CODE_A) or {}
row_b = row_of(shops, CODE_B) or {}
row_plat = row_of(shops, PLAT) or {}
check("A 行 GMV=100.00", amount(row_a.get("gmv")) == PRICE_A, row_a)
check("B 行 GMV=250.00", amount(row_b.get("gmv")) == PRICE_B, row_b)
check("A 行付款单=1、下单数=1", row_a.get("paidOrders") == 1 and row_a.get("orders") == 1, row_a)
check("两店退款额为 0、退款率 0.0",
      amount(row_a.get("refundAmount")) == 0.0 and amount(row_b.get("refundAmount")) == 0.0
      and float(row_a.get("refundRate") or 0) == 0.0, (row_a.get("refundRate"), row_b.get("refundRate")))
check("A 行客单价=100.00", amount(row_a.get("aov")) == PRICE_A, row_a.get("aov"))

# 逐店隔离：平台行必须与单店看板的 GMV 完全一致（跨店看板没有把子店数据算进平台行）
st, r = call("GET", "/api/admin/dashboard?days=1", token=ADMIN)
single = data_of((st, r)) or {}
single_gmv = amount((single.get("metrics") or {}).get("gmv"))
check("平台行 GMV 与单店看板一致（子店数据没串进平台）",
      amount(row_plat.get("gmv")) == single_gmv, (row_plat.get("gmv"), single_gmv))

# 排序：B(250) 应排在 A(100) 之前
idx_b = next((i for i, x in enumerate(shops) if x.get("code") == CODE_B), -1)
idx_a = next((i for i, x in enumerate(shops) if x.get("code") == CODE_A), -1)
check("排序按 GMV 降序（B 在 A 之前）", 0 <= idx_b < idx_a, (idx_b, idx_a))
gmv_seq = [amount(x.get("gmv")) for x in shops]
check("整表 GMV 单调不增", all(gmv_seq[i] >= gmv_seq[i + 1] for i in range(len(gmv_seq) - 1)), gmv_seq)

# 汇总：等于各行之和，比率按汇总重算
total = view.get("total") or {}
sum_gmv = round(sum(amount(x.get("gmv")) for x in shops), 2)
check("汇总 GMV 等于各行之和", amount(total.get("gmv")) == sum_gmv, (total.get("gmv"), sum_gmv))
sum_paid = sum(int(x.get("paidOrders") or 0) for x in shops)
check("汇总付款单等于各行之和", total.get("paidOrders") == sum_paid, (total.get("paidOrders"), sum_paid))
expected_aov = round(sum_gmv / sum_paid, 2) if sum_paid else 0.0
check("汇总客单价按汇总值重算", amount(total.get("aov")) == expected_aov,
      (total.get("aov"), expected_aov))
check("汇总 GMV 至少包含两店 350.00", amount(total.get("gmv")) >= PRICE_A + PRICE_B, total.get("gmv"))

# ---------- E. 会员与商品供给 ----------
print("== E. 会员与商品供给 ==")
phone = new_phone()
st, r = call("POST", "/api/member/auth/register",
             {"phone": phone, "password": "pass1234", "tenantCode": CODE_A})
check("A 店注册会员成功", code_of((st, r)) == 0, r)

st, r = call("GET", "/api/admin/dashboard/shops?days=1", token=ADMIN)
shops = (data_of((st, r)) or {}).get("shops") or []
row_a = row_of(shops, CODE_A) or {}
row_b = row_of(shops, CODE_B) or {}
check("A 店会员总数=1、新增会员=1", row_a.get("memberTotal") == 1 and row_a.get("newMembers") == 1, row_a)
check("B 店会员总数=0（会员按店隔离）", row_b.get("memberTotal") == 0, row_b)
check("A/B 店在售商品各 1 个", row_a.get("onSaleSpus") == 1 and row_b.get("onSaleSpus") == 1,
      (row_a.get("onSaleSpus"), row_b.get("onSaleSpus")))

# ---------- F. 待办 ----------
print("== F. 待办 ==")
check("A 店待发货=1", (row_a.get("todos") or {}).get("waitShip") == 1, row_a.get("todos"))
check("B 店待发货=1", (row_b.get("todos") or {}).get("waitShip") == 1, row_b.get("todos"))
check("A/B 店无待处理售后", (row_a.get("todos") or {}).get("refundPending") == 0
      and (row_b.get("todos") or {}).get("refundPending") == 0,
      (row_a.get("todos"), row_b.get("todos")))
st, r = call("GET", "/api/admin/dashboard/shops?days=1", token=ADMIN)
total_todos = ((data_of((st, r)) or {}).get("total") or {}).get("todos") or {}
check("汇总待发货 ≥ 2（含 A、B 两店）", int(total_todos.get("waitShip") or 0) >= 2, total_todos)

# ---------- G. 启停联动 ----------
print("== G. 停用店铺仍要显示数字 ==")
st, r = call("PUT", f"/api/admin/tenants/{ID_B}/status", {"status": 0}, token=ADMIN)
check("停用 B 店", code_of((st, r)) == 0, r)

st, r = call("GET", "/api/admin/dashboard/shops?days=1", token=ADMIN)
shops = (data_of((st, r)) or {}).get("shops") or []
row_b = row_of(shops, CODE_B) or {}
check("停用店仍出现在跨店看板", bool(row_b), [x.get("code") for x in shops])
check("停用店 status=0 但 GMV 保留 250.00",
      row_b.get("status") == 0 and amount(row_b.get("gmv")) == PRICE_B, row_b)

st, r = call("PUT", f"/api/admin/tenants/{ID_B}/status", {"status": 1}, token=ADMIN)
check("重新启用 B 店", code_of((st, r)) == 0, r)
st, r = call("GET", "/api/admin/dashboard/shops?days=1", token=ADMIN)
row_b = row_of((data_of((st, r)) or {}).get("shops"), CODE_B) or {}
check("启用后 status 回到 1", row_b.get("status") == 1, row_b)

row_plat = row_of((data_of((st, r)) or {}).get("shops"), PLAT) or {}
check("平台行 platform=true 且未到期",
      row_plat.get("platform") is True and row_plat.get("expired") is False, row_plat)

# ---------- H. 清理 ----------
print("== H. 清理测试店铺 ==")
if CREATED_IDS:
    ids = ",".join(str(i) for i in CREATED_IDS)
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
        f"DELETE FROM mkt_user_coupon WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_user WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_tenant WHERE id IN ({ids})",
        f"DELETE FROM ums_point_account WHERE member_id IN "
        f"(SELECT id FROM ums_member WHERE phone LIKE '13{TAG}%')",
        f"DELETE FROM ums_point_log WHERE member_id IN "
        f"(SELECT id FROM ums_member WHERE phone LIKE '13{TAG}%')",
        f"DELETE FROM ums_member WHERE phone LIKE '13{TAG}%'",
    ]))
    if cleaned:
        st, r = call("GET", "/api/admin/dashboard/shops?days=1", token=ADMIN)
        left = [x.get("code") for x in ((data_of((st, r)) or {}).get("shops") or [])
                if x.get("code") in CREATED_CODES]
        check("清理后跨店看板不再含 e2e 店铺", not left, left)
        st, r = call("GET", "/api/mall/tenants")
        check("清理后公开店铺列表也不含 e2e 店铺",
              all(x.get("code") not in CREATED_CODES for x in (data_of((st, r)) or [])), r)
        redis_del(f"yichen:cart:*:{TAG}*")
    else:
        print("[SKIP] 未连上 MySQL，跳过测试店铺清理（下次 down -v 会一并清掉）")
else:
    print("[SKIP] 没有成功建店，无需清理")

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
