#!/usr/bin/env python3
"""M22 优惠券全链路验证（接口层，模拟买家 H5、领券中心与管理后台的真实调用）。

覆盖：
  管理端 —— 满减/折扣/无门槛模板新建、非法参数被拒、关键字分页、编辑（总量不小于已领）、上下架
  领券   —— 领券中心公开可看、游客领取被拒、会员领取成功、重复领取被拒、每人 1 张、领完后他人领取被拒
  结算   —— 可用券列表按门槛给出 usable/reason/discount、门槛不足不可选、折扣券封顶
  下单   —— couponAmount/payAmount 正确、券转已使用、同券重复使用被拒、最低实付 0.01 收敛
  退券   —— 取消未支付订单退券、整单退款完成退券
  数据   —— 券库存 issued_count 自增、已领数不再回退

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis 就绪
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库校验用，缺 docker 时自动跳过该组校验）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
TAG = "E2E%d" % random.randint(1000, 9999)


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def code(r):
    return r.get("code") if isinstance(r, dict) else None


def data(r):
    d = r.get("data") if isinstance(r, dict) else None
    return d


def dec(v):
    return Decimal(str(v)) if v is not None else Decimal("0")


def db_query(sql):
    if not MYSQL_CONTAINER:
        return None
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-N", "-B", "-e", sql],
            capture_output=True, text=True, timeout=20)
        if out.returncode != 0:
            return None
        return out.stdout.strip()
    except Exception:
        return None


def quiet_promotions(admin):
    """开跑前停用所有进行中的满减与限时折扣。

    演示态（`scripts/demo-seed.sh`）会主动启用种子满减与限时折扣，运营手里也可能有活动；
    它们会改成交价，让「实付 = 商品总额 − 券额」这类断言失真。本套只看券，所以先清场。
    """
    turned = 0
    for path, admin_path in (("/api/mall/promotions", "/api/admin/promotions"),
                             ("/api/mall/flash-sales", "/api/admin/flash-sales")):
        st, r = call("GET", path)
        rows = data(r) if code(r) == 0 else None
        if not isinstance(rows, list):
            continue
        for row in rows:
            if not row.get("id"):
                continue
            st, resp = call("PUT", f"{admin_path}/{row['id']}/status", {"enabled": 0}, admin)
            if code(resp) == 0:
                turned += 1
    print(f"    已停用进行中的促销活动 {turned} 条（避免成交价被活动改动）")
    return turned


def pick_sku(min_price=Decimal("300")):
    """挑一个库存充足、价格不低于 min_price 的演示 SKU，返回 (spuId, skuId, price)。

    优先演示 SPU（id 100–199），避免回归留下的测试商品把金额口径带偏。
    """
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=100")
    spus = (data(r) or {}).get("records") or []
    picked = None
    for spu in spus:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data(d) or {}).get("skus") or []:
            if (sku.get("stock") or 0) < 5:
                continue
            price = dec(sku.get("price"))
            if price < min_price:
                continue
            demo = 100 <= spu["id"] <= 199
            if picked is None or (demo and not picked[3]) or (demo == picked[3] and price < picked[2]):
                picked = (spu["id"], sku["id"], price, demo)
    if not picked:
        raise SystemExit("找不到价格 ≥ ¥%s 且库存充足的演示商品，请先 ./scripts/dev.sh demo" % min_price)
    return picked[0], picked[1], picked[2]


def member():
    phone = "139%08d" % random.randint(0, 99999999)
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc12345", "nickname": "券%E2E"})
    return (data(r) or {}).get("accessToken")


def new_order(token, sku_id, user_coupon_id=None, quantity=1):
    # 下单失败会回滚「移除购物项」，先清空购物车保证每次结算的数量可控
    call("DELETE", "/api/cart/clear", token=token)
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    body = {"skuIds": [sku_id]}
    if user_coupon_id:
        body["userCouponId"] = user_coupon_id
    _, r = call("POST", "/api/orders", body, token)
    return r


def find_user_coupon(token, coupon_id):
    _, r = call("GET", "/api/coupons/mine", None, token)
    for uc in data(r) or []:
        if uc.get("couponId") == coupon_id:
            return uc
    return None


def find_usable(token, coupon_id, amount):
    _, r = call("GET", f"/api/coupons/usable?amount={amount}", None, token)
    for uc in data(r) or []:
        if uc.get("couponId") == coupon_id:
            return uc
    return None


def coupon_body(name, ctype=1, threshold="0", amount="5", rate=None, cap=None,
                total=10, start=None, end=None):
    now = datetime.now()
    body = {
        "name": name,
        "type": ctype,
        "thresholdAmount": threshold,
        "totalCount": total,
        "startTime": (start or (now - timedelta(minutes=5))).strftime("%Y-%m-%dT%H:%M:%S"),
        "endTime": (end or (now + timedelta(days=30))).strftime("%Y-%m-%dT%H:%M:%S"),
    }
    if ctype == 1:
        body["discountAmount"] = amount
    else:
        body["discountRate"] = str(rate)
        if cap is not None:
            body["discountCap"] = str(cap)
    return body


def create_coupon(admin, body):
    _, r = call("POST", "/api/admin/coupons", body, admin)
    return data(r)


def disable(admin, coupon_id):
    call("PUT", f"/api/admin/coupons/{coupon_id}/status", {"status": 0}, admin)


print("=" * 56)
print("易宸商城 · M22 优惠券全链路验证（%s）" % TAG)
print("=" * 56)

# ---------- 准备 ----------
_, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data(r) or {}).get("accessToken")
check("管理员登录成功", bool(ADMIN), str(r)[:140])
if not ADMIN:
    sys.exit(1)

quiet_promotions(ADMIN)
SPU_ID, SKU_ID, SKU_PRICE = pick_sku()
print(f"    演示商品：SPU {SPU_ID} / SKU {SKU_ID} / ¥{SKU_PRICE}")
created = []

# ---------- 1. 管理端模板 ----------
st, r = call("POST", "/api/admin/coupons", coupon_body(f"{TAG} 满100减10", threshold="100", amount="10", total=5), ADMIN)
C_AMOUNT = data(r)
created.append(C_AMOUNT)
check("新建满减券（满 100 减 10，总量 5）", code(r) == 0 and bool(C_AMOUNT), str(r)[:160])

st, r = call("POST", "/api/admin/coupons", coupon_body(f"{TAG} 8折封顶50", ctype=2, rate="0.8", cap="50", total=5), ADMIN)
C_RATE = data(r)
created.append(C_RATE)
check("新建折扣券（8 折封顶 ¥50）", code(r) == 0 and bool(C_RATE), str(r)[:160])

st, r = call("POST", "/api/admin/coupons", coupon_body(f"{TAG} 限量1张", amount="5", total=1), ADMIN)
C_ONE = data(r)
created.append(C_ONE)
check("新建无门槛券（总量 1）", code(r) == 0 and bool(C_ONE), str(r)[:160])

st, r = call("POST", "/api/admin/coupons", coupon_body(f"{TAG} 大额券", amount="9999", total=5), ADMIN)
C_BIG = data(r)
created.append(C_BIG)
check("新建大额无门槛券（用于验证最低实付）", code(r) == 0 and bool(C_BIG), str(r)[:160])

st, r = call("POST", "/api/admin/coupons", coupon_body(f"{TAG} 非法", total=0), ADMIN)
check("发放总量 0 被拒", code(r) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/admin/coupons", coupon_body(f"{TAG} 超额", threshold="50", amount="60"), ADMIN)
check("满减金额高于门槛被拒", code(r) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/admin/coupons", coupon_body(f"{TAG} 折率", ctype=2, rate="1"), ADMIN)
check("折扣率 1.0 被拒", code(r) not in (0, None), str(r)[:140])
now = datetime.now()
st, r = call("POST", "/api/admin/coupons",
             coupon_body(f"{TAG} 倒挂", start=now + timedelta(days=1), end=now), ADMIN)
check("结束时间早于开始被拒", code(r) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/admin/coupons", coupon_body("", total=5), ADMIN)
check("券名称为空被拒", code(r) not in (0, None), str(r)[:140])

st, r = call("GET", f"/api/admin/coupons?keyword={TAG}&pageNo=1&pageSize=20", token=ADMIN)
page = data(r) or {}
check("管理端按名称关键字分页命中", code(r) == 0 and page.get("total") == 4,
      f"total={page.get('total')}")
check("列表带券面文案与发放进度",
      all(row.get("faceText") and row.get("issuedCount") == 0 for row in page.get("records") or []),
      str((page.get("records") or [{}])[0])[:170])

st, r = call("PUT", f"/api/admin/coupons/{C_AMOUNT}", coupon_body(f"{TAG} 满100减10改", threshold="100", amount="12", total=5), ADMIN)
check("编辑满减额与名称成功", code(r) == 0, str(r)[:140])
_, r = call("GET", f"/api/admin/coupons?keyword={TAG}&pageNo=1&pageSize=20", token=ADMIN)
row = next((x for x in (data(r) or {}).get("records") or [] if x["id"] == C_AMOUNT), {})
check("编辑后满减额生效", dec(row.get("discountAmount")) == Decimal("12"), str(row)[:170])
st, r = call("PUT", f"/api/admin/coupons/{C_AMOUNT}",
             coupon_body(f"{TAG} 满100减10改", threshold="100", amount="12", total=0), ADMIN)
check("编辑发放总量 0 被拒", code(r) not in (0, None), str(r)[:140])

st, r = call("PUT", f"/api/admin/coupons/{C_ONE}/status", {"status": 9}, ADMIN)
check("上下架状态非法被拒", code(r) not in (0, None), str(r)[:140])

# ---------- 2. 领券中心 ----------
st, r = call("GET", "/api/mall/coupons")
ids = [c["id"] for c in data(r) or []]
check("未登录也能看领券中心", code(r) == 0 and C_AMOUNT in ids, str(ids)[:160])
mine_row = next((c for c in data(r) or [] if c["id"] == C_AMOUNT), {})
check("领券中心带券面/规则/余量文案",
      bool(mine_row.get("faceText")) and bool(mine_row.get("ruleText")) and mine_row.get("remaining") == 5,
      str(mine_row)[:170])
check("未登录 claimed 恒为 false", mine_row.get("claimed") is False, str(mine_row.get("claimed")))

GUEST = data(call("POST", "/api/mall/guest", {"clientId": f"coupon-{TAG}"})[1])["token"]
st, r = call("POST", f"/api/coupons/{C_AMOUNT}/claim", token=GUEST)
check("游客领取被拒（提示先登录会员）", code(r) not in (0, None), str(r)[:140])
st, r = call("POST", f"/api/coupons/{C_AMOUNT}/claim")
check("未登录领取被拒", st in (401, 403) or code(r) not in (0, None), f"{st} {str(r)[:120]}")

A = member()
B = member()
check("注册会员 A/B 成功", bool(A) and bool(B))

st, r = call("POST", f"/api/coupons/{C_AMOUNT}/claim", token=A)
uc_a = data(r) or {}
check("会员 A 领取满减券成功", code(r) == 0 and bool(uc_a.get("userCouponId")), str(r)[:160])
check("领取返回固化到期时间", bool(uc_a.get("expireAt")), str(uc_a)[:170])

st, r = call("POST", f"/api/coupons/{C_AMOUNT}/claim", token=A)
check("重复领取被拒", code(r) not in (0, None), str(r)[:140])

st, r = call("GET", "/api/mall/coupons", None, A)
row = next((c for c in data(r) or [] if c["id"] == C_AMOUNT), {})
check("会员看领券中心 claimed=true", row.get("claimed") is True, str(row)[:170])
check("领取后余量递减", row.get("remaining") == 4, str(row.get("remaining")))

st, r = call("GET", "/api/coupons/mine?status=0", None, A)
mine = data(r) or []
check("我的券-未使用含该券", any(x["couponId"] == C_AMOUNT for x in mine), str(mine)[:170])
check("我的券用户状态为未使用(0)",
      all(x["userStatus"] == 0 for x in mine if x["couponId"] == C_AMOUNT), str(mine)[:170])

st, r = call("POST", f"/api/coupons/{C_ONE}/claim", token=B)
check("会员 B 领走最后 1 张", code(r) == 0, str(r)[:140])
st, r = call("POST", f"/api/coupons/{C_ONE}/claim", token=A)
check("领完后他人领取被拒", code(r) not in (0, None) and "领完" in json.dumps(r, ensure_ascii=False),
      str(r)[:140])

_, r = call("GET", "/api/admin/coupons?keyword=%s&pageNo=1&pageSize=20" % TAG, token=ADMIN)
issued = {x["id"]: x["issuedCount"] for x in (data(r) or {}).get("records") or []}
check("券库存 issued_count 随领取自增", issued.get(C_AMOUNT) == 1 and issued.get(C_ONE) == 1, str(issued))
st, r = call("PUT", f"/api/admin/coupons/{C_ONE}",
             coupon_body(f"{TAG} 限量1张", amount="5", total=0), ADMIN)
check("总量不能小于已领取数", code(r) not in (0, None) and "已领取" in json.dumps(r, ensure_ascii=False),
      str(r)[:140])

# ---------- 3. 可用券与门槛 ----------
low = find_usable(A, C_AMOUNT, "50")
check("订单额低于门槛：券不可用并给出原因",
      low is not None and low.get("usable") is False and "满" in (low.get("reason") or ""), str(low)[:170])
high = find_usable(A, C_AMOUNT, str(SKU_PRICE))
check("订单额达标：券可用且试算优惠 ¥12",
      high is not None and high.get("usable") is True and dec(high.get("discount")) == Decimal("12"),
      str(high)[:170])

# ---------- 4. 用券下单 ----------
st, r = call("POST", f"/api/coupons/{C_RATE}/claim", token=A)
check("会员 A 领取折扣券", code(r) == 0, str(r)[:140])

r = new_order(A, SKU_ID, uc_a.get("userCouponId"))
order1 = data(r) or {}
check("用券下单成功", code(r) == 0 and bool(order1.get("orderId")), str(r)[:170])
check("优惠额落库为券面减免",
      dec(order1.get("couponAmount")) == Decimal("12"), str(order1)[:170])
check("实付 = 商品总额 − 优惠",
      dec(order1.get("payAmount")) == SKU_PRICE - Decimal("12"), str(order1)[:170])

uc_after = find_user_coupon(A, C_AMOUNT)
check("下单后券转已使用(1)", uc_after and uc_after.get("userStatus") == 1, str(uc_after)[:170])
check("券绑定订单号", uc_after and uc_after.get("orderId") == order1.get("orderId"), str(uc_after)[:170])
check("已用券不再出现在可用列表", find_usable(A, C_AMOUNT, str(SKU_PRICE)) is None)

r = new_order(A, SKU_ID, uc_a.get("userCouponId"))
check("同一张券再次下单被拒", code(r) not in (0, None), str(r)[:170])

_, r = call("GET", f"/api/orders/{order1['orderId']}", None, A)
detail = data(r) or {}
check("订单详情带券名与优惠额",
      bool(detail.get("couponName")) and dec(detail.get("couponAmount")) == Decimal("12"), str(detail)[:200])

# 折扣券封顶
uc_rate = find_user_coupon(A, C_RATE)
r = new_order(A, SKU_ID, uc_rate.get("userCouponId") if uc_rate else None)
order2 = data(r) or {}
check("折扣券优惠按封顶收敛（8 折后减 20% 但要 ≤ ¥50）",
      code(r) == 0 and dec(order2.get("couponAmount")) == Decimal("50.00"), str(order2)[:170])

# 最低实付 0.01
st, r = call("POST", f"/api/coupons/{C_BIG}/claim", token=A)
uc_big = data(r) or {}
r = new_order(A, SKU_ID, uc_big.get("userCouponId"))
order3 = data(r) or {}
check("大额券把实付收敛到 0.01",
      code(r) == 0 and dec(order3.get("payAmount")) == Decimal("0.01"), str(order3)[:170])
check("大额券优惠额 = 商品总额 − 0.01",
      dec(order3.get("couponAmount")) == SKU_PRICE - Decimal("0.01"), str(order3)[:170])

# ---------- 5. 取消订单退券 ----------
st, r = call("PUT", f"/api/orders/{order1['orderId']}/cancel", token=A)
check("取消未支付订单成功", code(r) == 0, str(r)[:140])
uc_back = find_user_coupon(A, C_AMOUNT)
check("取消后券退回未使用(0)", uc_back and uc_back.get("userStatus") == 0, str(uc_back)[:170])
check("退券后订单号解绑", uc_back and uc_back.get("orderId") in (None, 0), str(uc_back)[:170])
check("退券后重新出现在可用列表", find_usable(A, C_AMOUNT, str(SKU_PRICE)) is not None)

# ---------- 6. 整单退款退券 ----------
r = new_order(A, SKU_ID, uc_back.get("userCouponId"))
order4 = data(r) or {}
check("退券后可再次用券下单", code(r) == 0 and bool(order4.get("orderId")), str(r)[:170])
st, r = call("PUT", f"/api/orders/{order4['orderId']}/pay", token=A)
check("订单支付成功", code(r) == 0, str(r)[:140])

st, r = call("POST", f"/api/orders/{order4['orderId']}/refund", {"reason": "e2e 退券验证"}, A)
refund = data(r) or {}
check("已支付订单可申请整单退款", code(r) == 0 and bool(refund.get("id")), str(r)[:170])
check("退款金额取券后实付",
      dec(refund.get("amount")) == SKU_PRICE - Decimal("12"), str(refund)[:170])
uc_used = find_user_coupon(A, C_AMOUNT)
check("申请退款期间券仍为已使用", uc_used and uc_used.get("userStatus") == 1, str(uc_used)[:170])

st, r = call("POST", f"/api/admin/refunds/{refund['id']}/approve", token=ADMIN)
check("管理端同意退款", code(r) == 0, str(r)[:140])
_, r = call("GET", f"/api/orders/{order4['orderId']}", None, A)
check("订单转已退款(6)", (data(r) or {}).get("status") == 6, str(data(r))[:140])
uc_refunded = find_user_coupon(A, C_AMOUNT)
check("整单退款完成后退券", uc_refunded and uc_refunded.get("userStatus") == 0, str(uc_refunded)[:170])

# ---------- 7. 上下架 ----------
st, r = call("POST", f"/api/coupons/{C_RATE}/claim", token=B)
check("会员 B 也领到折扣券（停用前）", code(r) == 0, str(r)[:140])
st, r = call("PUT", f"/api/admin/coupons/{C_RATE}/status", {"status": 0}, ADMIN)
check("停用模板成功", code(r) == 0, str(r)[:140])
_, r = call("GET", "/api/mall/coupons")
ids = [c["id"] for c in data(r) or []]
check("停用后不出现在领券中心", C_RATE not in ids, str(ids)[:160])
check("已领的券停用后仍可用", find_usable(B, C_RATE, str(SKU_PRICE)) is not None)
st, r = call("POST", f"/api/coupons/{C_RATE}/claim", token=B)
check("停用后不可再领取", code(r) not in (0, None) and "停止发放" in json.dumps(r, ensure_ascii=False),
      str(r)[:140])

st, r = call("PUT", f"/api/admin/coupons/{C_RATE}/status", {"status": 1}, ADMIN)
check("重新启用模板成功", code(r) == 0, str(r)[:140])
_, r = call("GET", "/api/mall/coupons")
ids = [c["id"] for c in data(r) or []]
check("启用后重新出现在领券中心", C_RATE in ids, str(ids)[:160])

st, r = call("POST", f"/api/admin/coupons", coupon_body(f"{TAG} 未来券", amount="3",
             start=datetime.now() + timedelta(days=2), end=datetime.now() + timedelta(days=9)), ADMIN)
C_FUTURE = data(r)
created.append(C_FUTURE)
check("新建未开始券成功", code(r) == 0 and bool(C_FUTURE), str(r)[:140])
_, r = call("GET", "/api/mall/coupons")
check("未开始的券不出现在领券中心", C_FUTURE not in [c["id"] for c in data(r) or []], str(r)[:140])
st, r = call("POST", f"/api/coupons/{C_FUTURE}/claim", token=B)
check("未开始的券不可领取", code(r) not in (0, None) and "尚未开始" in json.dumps(r, ensure_ascii=False),
      str(r)[:140])

# ---------- 8. 数据侧 ----------
amount_row = db_query(
    f"SELECT coupon_amount, pay_amount FROM yichen_mall.oms_order WHERE id={order3['orderId']};")
if amount_row is not None:
    cols = amount_row.split("\t")
    check("库里订单 coupon_amount / pay_amount 与接口一致",
          len(cols) == 2 and dec(cols[0]) == SKU_PRICE - Decimal("0.01") and dec(cols[1]) == Decimal("0.01"),
          amount_row)
    uc_row = db_query(
        f"SELECT status, order_id FROM yichen_mall.mkt_user_coupon WHERE id={uc_big.get('userCouponId')};")
    check("库里券状态已使用且绑定订单",
          uc_row is not None and uc_row.startswith("1\t%s" % order3["orderId"]), str(uc_row))
else:
    print("[SKIP] 未连上 MySQL 容器，跳过查库校验")

# ---------- 收尾：停用本次创建的模板，避免污染领券中心 ----------
for cid in created:
    if cid:
        disable(ADMIN, cid)

total = len(RESULTS)
passed = sum(RESULTS)
print()
print(f"结果：{passed}/{total} 通过")
if passed != total:
    print("存在失败用例 ❌")
    sys.exit(1)
print("M22 优惠券全链路通过 ✅")
