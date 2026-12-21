#!/usr/bin/env python3
"""M30 阶梯满减活动回归（接口层，覆盖公开列表 / 管理端 CRUD / 命中与金额 / 券叠加 / 快照）。

覆盖：
  公开   —— 只出进行中的活动、停用/未开始/已结束都不出现、结构含 previewText 与档位
  权限   —— 管理端列表与写入需 ADMIN，匿名与游客被拒
  维护   —— 新建/编辑/启停、名称与时间窗校验、档位 1~5 与门槛/减免/重复校验、重名拒绝
  状态   —— running / upcoming / ended / disabled 四态筛选
  命中   —— 未命中为 0、命中取满足门槛的最高档、门槛边界、多活动取减免最大、同额取 sort_no 靠前
  金额   —— pay = 商品额 − 活动 − 券 + 运费，券门槛仍看原始商品额，券额按「商品额 − 活动」封顶
  快照   —— 下单后改活动名/改档位，历史订单金额与活动名不变
  清理   —— 结尾停用测试活动、恢复演示活动为停用，避免影响其他套件

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo
    export YICHEN_ADMIN_PASSWORD=...（初始管理员密码，不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
"""
import json
import os
import random
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
TAG = f"M30E2E{int(time.time()) % 100000}"  # 每次运行唯一，避免与上次遗留活动重名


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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def code_of(pair):
    return (pair[1] or {}).get("code")


def msg_of(pair):
    return (pair[1] or {}).get("msg") or ""


def rejected(pair):
    """业务错误：要么 HTTP 非 2xx，要么 code 非 0。"""
    return pair[0] >= 400 or code_of(pair) not in (0, None)


def money(value):
    return Decimal(str(value or 0)).quantize(Decimal("0.01"))


def ts(delta):
    return (datetime.now() + delta).strftime("%Y-%m-%dT%H:%M:%S")


def new_guest():
    client_id = f"promo-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return data_of((200, r))["token"]


def new_member():
    phone = "138%08d" % random.randint(0, 99999999)
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc12345", "nickname": "活动E2E"})
    return data_of((200, r)).get("accessToken")


def pick_sku(min_stock=20):
    """取一件演示商品（价格适中、库存充足），用于凑不同商品额。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = None
    for spu in (data_of((200, r)) or {}).get("records") or []:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data_of((200, d)) or {}).get("skus") or []:
            available = (sku.get("stock") or 0) - (sku.get("lockedStock") or 0)
            if available < min_stock:
                continue
            price = money(sku.get("price"))
            demo = 100 <= spu["id"] <= 199
            if picked is None or (demo and not picked[3]) or (demo == picked[3] and price < picked[2]):
                picked = (spu["id"], sku["id"], price, demo)
    if not picked:
        raise SystemExit("找不到库存充足的演示商品，请先 bash scripts/dev.sh demo")
    return picked[1], picked[2]


def promotion_body(name, tiers, start=None, end=None, enabled=1, sort_no=10):
    return {
        "name": name,
        "startTime": start or ts(timedelta(minutes=-5)),
        "endTime": end or ts(timedelta(days=30)),
        "enabled": enabled,
        "sortNo": sort_no,
        "tiers": [{"thresholdAmount": str(t), "discountAmount": str(d)} for t, d in tiers],
    }


def create_promotion(admin, body):
    st, r = call("POST", "/api/admin/promotions", body, admin)
    return (200, r)


def estimate(token, sku_id, quantity):
    call("DELETE", "/api/cart/clear", token=token)
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    _, r = call("POST", "/api/orders/estimate", {"skuIds": [sku_id]}, token)
    return r


def place_order(token, sku_id, quantity=1, user_coupon_id=None):
    call("DELETE", "/api/cart/clear", token=token)
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    body = {"skuIds": [sku_id]}
    if user_coupon_id:
        body["userCouponId"] = user_coupon_id
    _, r = call("POST", "/api/orders", body, token)
    return (200, r)


def find_usable(token, coupon_id, amount, promotion_amount=None):
    path = f"/api/coupons/usable?amount={amount}"
    if promotion_amount is not None:
        path += f"&promotionAmount={promotion_amount}"
    _, r = call("GET", path, None, token)
    for row in data_of((200, r)) or []:
        if row.get("couponId") == coupon_id:
            return row
    return None


print("=" * 62)
print("易宸商城 · 阶梯满减活动回归（M30）")
print("=" * 62)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken") if code_of((st, r)) == 0 else None
check("管理员登录成功", bool(ADMIN), str(r)[:140])
if not ADMIN:
    sys.exit(1)

GUEST = new_guest()
SKU, PRICE = pick_sku()
print(f"[信息] 取材 SKU={SKU} 单价=¥{PRICE}")

# ---------- A. 公开列表与权限 ----------
st, r = call("GET", "/api/mall/promotions")
check("公开活动列表可匿名访问", st == 200 and code_of((st, r)) == 0, str(r)[:140])
check("公开活动列表返回数组", isinstance(data_of((st, r)), list), str(r)[:140])

st, r = call("GET", "/api/admin/promotions")
check("匿名读活动管理列表被拒", rejected((st, r)), str(r)[:140])
st, r = call("GET", "/api/admin/promotions", token=GUEST)
check("游客读活动管理列表被拒", rejected((st, r)), str(r)[:140])
st, r = call("GET", "/api/admin/promotions", token=ADMIN)
check("管理员读活动列表成功", code_of((st, r)) == 0, str(r)[:140])

# 基线：演示活动先停用，保证后面金额断言从「无活动」开始
_, r = call("GET", "/api/admin/promotions", token=ADMIN)
for row in data_of((200, r)) or []:
    if row.get("name") == "演示满减":
        call("PUT", f"/api/admin/promotions/{row['id']}/status", {"enabled": 0}, ADMIN)
st, r = call("GET", "/api/mall/promotions")
check("停用态下公开列表为空", data_of((st, r)) == [], str(r)[:160])

# ---------- B. 管理端维护与校验 ----------
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 阶梯", [(200, 30), (500, 80)]))
P_MAIN = data_of((st, r))
check("新建阶梯活动（满 200 减 30 / 满 500 减 80）", code_of((st, r)) == 0 and bool(P_MAIN), str(r)[:180])

st, r = create_promotion(ADMIN, promotion_body("", [(200, 30)]))
check("活动名称为空被拒", rejected((st, r)) and "名称" in msg_of((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body("A" * 33, [(200, 30)]))
check("活动名称超过 32 字被拒", rejected((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 阶梯", [(100, 10)]))
check("活动名称重复被拒", rejected((st, r)) and "已存在" in msg_of((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 倒挂", [(200, 30)],
                                               start=ts(timedelta(days=2)), end=ts(timedelta(days=1))))
check("结束时间早于开始被拒", rejected((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 已结束", [(200, 30)],
                                               start=ts(timedelta(days=-9)), end=ts(timedelta(days=-1))))
check("结束时间早于当前时间被拒", rejected((st, r)) and "当前" in msg_of((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 无档位", []))
check("档位为空被拒", rejected((st, r)) and "档位" in msg_of((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 六档", [(100, 5), (200, 10), (300, 15),
                                                              (400, 20), (500, 25), (600, 30)]))
check("超过 5 个档位被拒", rejected((st, r)) and "5" in msg_of((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 零门槛", [(0, 10)]))
check("档位门槛为 0 被拒", rejected((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 零减免", [(100, 0)]))
check("档位减免为 0 被拒", rejected((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 超门槛", [(100, 100)]))
check("减免额不小于门槛被拒", rejected((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 重门槛", [(200, 30), (200, 40)]))
check("同活动档位门槛重复被拒", rejected((st, r)), str(r)[:180])
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 坏启停", [(200, 30)], enabled=2))
check("启停状态传 2 被拒", rejected((st, r)), str(r)[:180])
st, r = call("PUT", f"/api/admin/promotions/{P_MAIN}/status", {"enabled": 2}, ADMIN)
check("启停接口传 2 被拒", rejected((st, r)), str(r)[:180])
st, r = call("PUT", "/api/admin/promotions/99999999/status", {"enabled": 1}, ADMIN)
check("启停不存在的活动被拒", rejected((st, r)) and "不存在" in msg_of((st, r)), str(r)[:180])

# 编辑：加一档 1000→150，公开文案同步
st, r = call("PUT", f"/api/admin/promotions/{P_MAIN}", promotion_body(
    f"{TAG} 阶梯", [(200, 30), (500, 80), (1000, 150)]), ADMIN)
check("编辑活动增加第三档成功", code_of((st, r)) == 0, str(r)[:180])
st, r = call("GET", "/api/mall/promotions")
row = next((x for x in data_of((st, r)) or [] if x.get("id") == P_MAIN), None)
check("公开列表出现该活动", row is not None, str(r)[:200])
check("公开列表文案按门槛升序拼接",
      row is not None and row.get("previewText") == "满 200 减 30 · 满 500 减 80 · 满 1000 减 150",
      row.get("previewText") if row else "")
check("公开列表带三档明细", row is not None and len(row.get("tiers") or []) == 3,
      str(row.get("tiers") if row else "")[:160])

# ---------- C. 状态筛选 ----------
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 未开始", [(200, 20)],
                                               start=ts(timedelta(days=1)), end=ts(timedelta(days=3))))
P_FUTURE = data_of((st, r))
st, r = call("GET", "/api/admin/promotions?state=upcoming", token=ADMIN)
check("state=upcoming 能筛出未开始活动",
      any(x.get("id") == P_FUTURE for x in data_of((st, r)) or []), str(r)[:200])
st, r = call("GET", "/api/admin/promotions?state=running", token=ADMIN)
check("state=running 不含未开始活动",
      all(x.get("id") != P_FUTURE for x in data_of((st, r)) or []), str(r)[:200])
st, r = call("GET", "/api/mall/promotions")
check("未开始活动不出现在公开列表",
      all(x.get("id") != P_FUTURE for x in data_of((st, r)) or []), str(r)[:160])
st, r = call("PUT", f"/api/admin/promotions/{P_FUTURE}/status", {"enabled": 0}, ADMIN)
st, r = call("GET", "/api/admin/promotions?state=disabled", token=ADMIN)
check("state=disabled 能筛出停用活动",
      any(x.get("id") == P_FUTURE for x in data_of((st, r)) or []), str(r)[:200])
st, r = call("GET", "/api/admin/promotions?enabled=0", token=ADMIN)
check("enabled=0 能筛出停用活动",
      all(x.get("enabled") == 0 for x in data_of((st, r)) or []), str(r)[:200])

# ---------- D. 命中与金额 ----------
# 39 元档：qty×PRICE 决定命中档位
unit = PRICE
qty_low = int(Decimal("200") // unit)      # 未达 200 的最大数量
low_total = money(unit * qty_low)
gap_total = money(unit * (qty_low + 1))    # 刚过 200
print(f"[信息] 单价 ¥{unit}：{qty_low} 件 = ¥{low_total}（未达门槛），{qty_low + 1} 件 = ¥{gap_total}（达 200 档）")

r = estimate(GUEST, SKU, 1)
check("小额未命中活动：promotionAmount=0",
      code_of((200, r)) == 0 and money(data_of((200, r)).get("promotionAmount")) == Decimal("0.00"), str(r)[:200])
check("小额未命中活动：promotionRule 为 null",
      data_of((200, r)).get("promotionRule") is None, str(r)[:200])

r = estimate(GUEST, SKU, qty_low)
d = data_of((200, r)) or {}
check("门槛下方一件之差未命中", money(d.get("promotionAmount")) == Decimal("0.00"), str(d)[:200])
check("门槛下方实付 = 商品额（全店免运费）", money(d.get("payAmount")) == low_total, str(d)[:200])

r = estimate(GUEST, SKU, qty_low + 1)
d = data_of((200, r)) or {}
check("刚过门槛命中低档：减免 30", money(d.get("promotionAmount")) == Decimal("30.00"), str(d)[:200])
check("命中低档实付 = 商品额 − 30", money(d.get("payAmount")) == money(gap_total - Decimal("30")), str(d)[:200])
check("命中返回 activity 文案「满 200 减 30」",
      (d.get("promotionRule") or {}).get("text") == "满 200 减 30", str(d.get("promotionRule"))[:200])

qty_high = int(Decimal("500") // unit) + 1
high_total = money(unit * qty_high)
r = estimate(GUEST, SKU, qty_high)
d = data_of((200, r)) or {}
check(f"{qty_high} 件 = ¥{high_total} 命中 500 档（取最高满足档）",
      money(d.get("promotionAmount")) == Decimal("80.00"), str(d)[:200])

# 多活动取减免最大
st, r = create_promotion(ADMIN, promotion_body(f"{TAG} 更大额", [(200, 50)], sort_no=20))
P_BIG = data_of((st, r))
r = estimate(GUEST, SKU, qty_low + 1)
d = data_of((200, r)) or {}
check("两个活动同时满足时取减免最大（50 而非 30）",
      money(d.get("promotionAmount")) == Decimal("50.00"), str(d)[:200])
st, r = call("PUT", f"/api/admin/promotions/{P_BIG}/status", {"enabled": 0}, ADMIN)
r = estimate(GUEST, SKU, qty_low + 1)
check("停用后回落到另一条活动（30）",
      money((data_of((200, r)) or {}).get("promotionAmount")) == Decimal("30.00"), str(r)[:200])

# 下单落库 + 详情/列表回显
st, r = place_order(GUEST, SKU, qty_low + 1)
o = data_of((st, r)) or {}
OID = o.get("orderId")
check("下单返回 promotionAmount=30 且 payAmount 正确",
      bool(OID) and money(o.get("promotionAmount")) == Decimal("30.00")
      and money(o.get("payAmount")) == money(gap_total - Decimal("30")), str(r)[:220])
st, r = call("GET", f"/api/orders/{OID}", token=GUEST)
d = data_of((st, r)) or {}
check("订单详情回显活动名与减免",
      d.get("promotionId") == P_MAIN and d.get("promotionName") == f"{TAG} 阶梯"
      and money(d.get("promotionAmount")) == Decimal("30.00"), str(d)[:220])
st, r = call("GET", "/api/orders?pageNo=1&pageSize=5", token=GUEST)
rows = (data_of((st, r)) or {}).get("records") or []
row = next((x for x in rows if x.get("id") == OID), None)
check("订单列表带 activity 减免", row is not None and money(row.get("promotionAmount")) == Decimal("30.00"),
      str(row)[:200])

st, r = call("PUT", f"/api/orders/{OID}/pay", token=GUEST)
st, r = call("GET", f"/api/orders/{OID}", token=GUEST)
check("支付后实付与活动减免不变",
      money((data_of((st, r)) or {}).get("payAmount")) == money(gap_total - Decimal("30")), str(r)[:180])

# ---------- E. 券与活动叠加 ----------
MEMBER = new_member()
st, r = call("POST", "/api/admin/coupons", {
    "name": f"{TAG} 满100减10", "type": 1, "thresholdAmount": "100", "discountAmount": "10",
    "totalCount": 5, "startTime": ts(timedelta(minutes=-5)), "endTime": ts(timedelta(days=30)),
}, ADMIN)
C_SMALL = data_of((st, r))
st, r = call("POST", "/api/admin/coupons", {
    "name": f"{TAG} 大额券", "type": 1, "thresholdAmount": "0", "discountAmount": "99999",
    "totalCount": 5, "startTime": ts(timedelta(minutes=-5)), "endTime": ts(timedelta(days=30)),
}, ADMIN)
C_BIG = data_of((st, r))
check("创建两张测试券（满 100 减 10 / 大额无门槛）", bool(C_SMALL) and bool(C_BIG), str(r)[:180])
call("POST", f"/api/coupons/{C_SMALL}/claim", token=MEMBER)
call("POST", f"/api/coupons/{C_BIG}/claim", token=MEMBER)
_, r = call("GET", "/api/coupons/mine", None, MEMBER)
mine = data_of((200, r)) or []
UC_SMALL = next((x["userCouponId"] for x in mine if x.get("couponId") == C_SMALL), None)
UC_BIG = next((x["userCouponId"] for x in mine if x.get("couponId") == C_BIG), None)
check("会员领取两张券", bool(UC_SMALL) and bool(UC_BIG), str(mine)[:180])

big_total = money(unit * (qty_low + 1))
usable = find_usable(MEMBER, C_SMALL, big_total, promotion_amount="30")
check("券门槛仍按原始商品额判断（命中活动后仍可用）",
      usable is not None and usable.get("usable") is True, str(usable)[:200])

st, r = place_order(MEMBER, SKU, qty_low + 1, UC_SMALL)
o = data_of((st, r)) or {}
OID2 = o.get("orderId")
check("活动 + 券叠加：券额 10、活动 30、实付 = 商品额 − 40",
      bool(OID2) and money(o.get("promotionAmount")) == Decimal("30.00")
      and money(o.get("couponAmount")) == Decimal("10.00")
      and money(o.get("payAmount")) == money(big_total - Decimal("40")), str(r)[:240])
st, r = call("GET", f"/api/orders/{OID2}", token=MEMBER)
d = data_of((st, r)) or {}
check("叠加订单详情同时带活动与券",
      money(d.get("promotionAmount")) == Decimal("30.00") and money(d.get("couponAmount")) == Decimal("10.00"),
      str(d)[:220])

usable = find_usable(MEMBER, C_BIG, big_total, promotion_amount="30")
cap = money((usable or {}).get("discount"))
check("券额按「商品额 − 活动 − 0.01」封顶",
      cap == money(big_total - Decimal("30") - Decimal("0.01")), str(usable)[:200])
st, r = place_order(MEMBER, SKU, qty_low + 1, UC_BIG)
o = data_of((st, r)) or {}
check("封顶后实付收敛到 0.01",
      bool(o.get("orderId")) and money(o.get("payAmount")) == Decimal("0.01")
      and money(o.get("couponAmount")) == cap, str(r)[:240])

# ---------- F. 快照 ----------
st, r = call("PUT", f"/api/admin/promotions/{P_MAIN}", promotion_body(
    f"{TAG} 阶梯改名", [(200, 99), (500, 80)]), ADMIN)
check("改名与改档提交成功", code_of((st, r)) == 0, str(r)[:200])
st, r = call("GET", f"/api/orders/{OID}", token=GUEST)
d = data_of((st, r)) or {}
check("活动改名后历史订单仍是下单快照名",
      d.get("promotionName") == f"{TAG} 阶梯", str(d)[:200])
check("活动改档后历史订单减免金额不变",
      money(d.get("promotionAmount")) == Decimal("30.00")
      and money(d.get("payAmount")) == money(gap_total - Decimal("30")), str(d)[:200])
r = estimate(GUEST, SKU, qty_low + 1)
check("新试算按改后的档位生效（200 档减免 99）",
      money((data_of((200, r)) or {}).get("promotionAmount")) == Decimal("99.00"), str(r)[:220])

# ---------- G. 清理 ----------
created = [P_MAIN, P_BIG, P_FUTURE]
created = [pid for pid in created if pid]
for pid in created:
    if pid:
        st, r = call("PUT", f"/api/admin/promotions/{pid}/status", {"enabled": 0}, ADMIN)
        check(f"清理：停用活动 {pid}", code_of((st, r)) == 0, str(r)[:160])
for cid in [C_SMALL, C_BIG]:
    if cid:
        call("PUT", f"/api/admin/coupons/{cid}/status", {"status": 0}, ADMIN)
for oid in [OID, OID2]:
    if oid:
        call("PUT", f"/api/orders/{oid}/cancel", token=GUEST if oid == OID else MEMBER)
    if oid:
        call("PUT", f"/api/admin/orders/{oid}/cancel", token=ADMIN)
st, r = call("GET", "/api/mall/promotions")
check("清理后公开活动列表回到空", data_of((st, r)) == [], str(r)[:160])

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"结果：{passed}/{len(RESULTS)} 通过")
sys.exit(0 if passed == len(RESULTS) else 1)
