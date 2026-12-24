#!/usr/bin/env python3
"""M31 限时折扣回归（接口层，覆盖公开列表 / 管理端 CRUD / 生效价 / 金额 / 叠加 / 快照 / 重叠）。

覆盖：
  公开   —— 只出进行中的活动、停用/未开始/已结束都不出现、明细含原价与促销价
  权限   —— 管理端四口需 ADMIN，匿名与游客被拒
  维护   —— 新建/编辑/启停、名称与时间窗校验、明细 1~50、促销价边界与重复规格
  状态   —— running / upcoming / ended / disabled 四态筛选与 enabled 过滤
  生效价 —— 列表/详情/价格筛选/排序/购物车/收藏 全走 MIN(促销价, 原价) 同一口径
  金额   —— pay = 商品额（成交价）− 满减 − 券 + 运费，discountAmount 单列展示
  叠加   —— 折扣 + 满减 + 券三层链路，券门槛仍看成交额
  快照   —— 下单后改活动名/改促销价，历史订单金额与活动名不变
  重叠   —— 同一 SKU 同时只允许一条生效活动，报文带活动名与时间段
  清理   —— 结尾停用测试活动、恢复演示活动为停用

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
TAG = f"M31E2E{int(time.time()) % 100000}"  # 每次运行唯一，避免与上次遗留活动重名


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
    client_id = f"flash-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return data_of((200, r))["token"]


def new_member():
    phone = "139%08d" % random.randint(0, 99999999)
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc12345", "nickname": "折扣E2E"})
    return data_of((200, r)).get("accessToken")


def pick_sku(min_stock=20, min_price=500):
    """取一件演示商品（单价不低于 500、库存充足），保证促销价有下调空间。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = None
    for spu in (data_of((200, r)) or {}).get("records") or []:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        skus = (data_of((200, d)) or {}).get("skus") or []
        spu_min = min((money(x.get("price")) for x in skus), default=None)
        for sku in skus:
            available = (sku.get("stock") or 0) - (sku.get("lockedStock") or 0)
            if available < min_stock:
                continue
            price = money(sku.get("price"))
            # 只取该 SPU 的最低规格：列表价 / 筛选 / 排序都以它为口径
            if price < Decimal(str(min_price)) or price != spu_min:
                continue
            demo = 100 <= spu["id"] <= 199
            if picked is None or (demo and not picked[3]) or (demo == picked[3] and price < picked[2]):
                picked = (spu["id"], sku["id"], price, demo)
    if not picked:
        raise SystemExit("找不到库存充足的演示商品，请先 bash scripts/dev.sh demo")
    return picked[0], picked[1], picked[2]


def sale_body(name, items, start=None, end=None, enabled=1, sort_no=10):
    return {
        "name": name,
        "startTime": start or ts(timedelta(minutes=-5)),
        "endTime": end or ts(timedelta(days=7)),
        "enabled": enabled,
        "sortNo": sort_no,
        "items": [{"skuId": sku, "promoPrice": str(price)} for sku, price in items],
    }


def create_sale(admin, body):
    st, r = call("POST", "/api/admin/flash-sales", body, admin)
    return (200, r)


def estimate(token, sku_id, quantity):
    call("DELETE", "/api/cart/clear", token=token)
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    _, r = call("POST", "/api/orders/estimate", {"skuIds": [sku_id]}, token)
    return r


def place_order(token, sku_id, quantity=1):
    call("DELETE", "/api/cart/clear", token=token)
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
    return (200, r)


def stop_all_promotions(admin):
    """停用所有启用中的满减：叠加断言要求全局只有本脚本建的那一条在生效。

    （不依赖演示库起点——历史上跑过别的回归后，「演示满减」可能还开着，命中减免更大的一条。）"""
    _, r = call("GET", "/api/admin/promotions", token=admin)
    for row in data_of((200, r)) or []:
        if row.get("enabled") == 1:
            call("PUT", f"/api/admin/promotions/{row['id']}/status", {"enabled": 0}, admin)


def stop_all(admin):
    """把除演示活动外的所有活动停用，保证起点干净。"""
    _, r = call("GET", "/api/admin/flash-sales", token=admin)
    for row in data_of((200, r)) or []:
        if row.get("enabled") == 1:
            call("PUT", f"/api/admin/flash-sales/{row['id']}/status", {"enabled": 0}, admin)


print("=" * 62)
print("易宸商城 · 限时折扣回归（M31）")
print("=" * 62)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken") if code_of((st, r)) == 0 else None
check("管理员登录成功", bool(ADMIN), str(r)[:140])
if not ADMIN:
    sys.exit(1)

GUEST = new_guest()
# 取材前先停掉所有活动（含种子里的「演示限时折扣」）：详情接口的 skus[].price 是**成交价**，
# 若带着已生效的活动取材，PRICE 会取到促销价，后面按「原价」算的断言全部偏移
stop_all(ADMIN)
SPU, SKU, PRICE = pick_sku()
PROMO = money(PRICE * Decimal("0.8"))
print(f"[信息] 取材 SPU={SPU} SKU={SKU} 原价=¥{PRICE} 促销价=¥{PROMO}")

# ---------- A. 公开列表与权限 ----------
st, r = call("GET", "/api/mall/flash-sales")
check("公开活动列表可匿名访问", st == 200 and code_of((st, r)) == 0, str(r)[:140])
check("公开活动列表返回数组", isinstance(data_of((st, r)), list), str(r)[:140])

for path in ("/api/admin/flash-sales",):
    st, r = call("GET", path)
    check("匿名读活动管理列表被拒", rejected((st, r)), str(r)[:140])
    st, r = call("GET", path, token=GUEST)
    check("游客读活动管理列表被拒", rejected((st, r)), str(r)[:140])
st, r = call("POST", "/api/admin/flash-sales", sale_body(f"{TAG} 匿名", [(SKU, PROMO)]))
check("匿名建活动被拒", rejected((st, r)), str(r)[:140])

# 基线：先全清，公开列表应为空
stop_all(ADMIN)
stop_all_promotions(ADMIN)
st, r = call("GET", "/api/mall/flash-sales")
check("停用态下公开列表为空", data_of((st, r)) == [], str(r)[:160])

# ---------- B. 管理端维护与校验 ----------
st, r = create_sale(ADMIN, sale_body(f"{TAG} 主活动", [(SKU, PROMO)]))
F_MAIN = data_of((st, r))
check("新建限时折扣（单规格）", code_of((st, r)) == 0 and bool(F_MAIN), str(r)[:180])

st, r = create_sale(ADMIN, sale_body("", [(SKU, PROMO)]))
check("活动名称为空被拒", rejected((st, r)) and "名称" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body("A" * 33, [(SKU, PROMO - 1)]))
check("活动名称超过 32 字被拒", rejected((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 主活动", [(SKU, PROMO - 1)]))
check("活动名称重复被拒", rejected((st, r)) and "已存在" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 倒挂", [(SKU, PROMO)],
                                     start=ts(timedelta(days=2)), end=ts(timedelta(days=1))))
check("结束时间早于开始被拒", rejected((st, r)) and "晚于开始" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 已结束", [(SKU, PROMO)],
                                     start=ts(timedelta(days=-9)), end=ts(timedelta(days=-1))))
check("结束时间早于当前时间被拒", rejected((st, r)) and "当前" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 无明细", []))
check("明细为空被拒", rejected((st, r)) and "规格" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 超 50", [(SKU + i, PROMO) for i in range(51)]))
check("明细超过 50 条被拒", rejected((st, r)) and "50" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 零价", [(SKU, Decimal("0.00"))]))
check("促销价为 0 被拒", rejected((st, r)) and "至少" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 同价", [(SKU, PRICE)]))
check("促销价等于原价被拒（不出同价划线）",
      rejected((st, r)) and "低于原价" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 重复规格", [(SKU, PROMO), (SKU, PROMO - 1)]))
check("同一活动重复选规格被拒", rejected((st, r)) and "重复" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 不存在", [(99999999, PROMO)]))
check("不存在的规格被拒", rejected((st, r)) and "不存在" in msg_of((st, r)), str(r)[:180])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 坏启停", [(SKU, PROMO)], enabled=2))
check("启停状态传 2 被拒", rejected((st, r)), str(r)[:180])
st, r = call("PUT", f"/api/admin/flash-sales/{F_MAIN}/status", {"enabled": 2}, ADMIN)
check("启停接口传 2 被拒", rejected((st, r)), str(r)[:180])
st, r = call("PUT", "/api/admin/flash-sales/99999999/status", {"enabled": 1}, ADMIN)
check("启停不存在的活动被拒", rejected((st, r)) and "不存在" in msg_of((st, r)), str(r)[:180])

# ---------- C. 状态筛选 ----------
st, r = create_sale(ADMIN, sale_body(f"{TAG} 未开始", [(SKU + 1, PROMO)],
                                     start=ts(timedelta(days=1)), end=ts(timedelta(days=3))))
F_FUTURE = data_of((st, r))
st, r = call("GET", "/api/admin/flash-sales?state=upcoming", token=ADMIN)
check("state=upcoming 能筛出未开始活动",
      any(x.get("id") == F_FUTURE for x in data_of((st, r)) or []), str(r)[:200])
st, r = call("GET", "/api/admin/flash-sales?state=running", token=ADMIN)
check("state=running 不含未开始活动",
      all(x.get("id") != F_FUTURE for x in data_of((st, r)) or []), str(r)[:200])
st, r = call("GET", "/api/admin/flash-sales?state=running", token=ADMIN)
check("state=running 含生效活动",
      any(x.get("id") == F_MAIN for x in data_of((st, r)) or []), str(r)[:200])
st, r = call("GET", "/api/mall/flash-sales")
check("未开始活动不出现在公开列表",
      all(x.get("id") != F_FUTURE for x in data_of((st, r)) or []), str(r)[:160])
st, r = call("PUT", f"/api/admin/flash-sales/{F_FUTURE}/status", {"enabled": 0}, ADMIN)
st, r = call("GET", "/api/admin/flash-sales?state=disabled", token=ADMIN)
check("state=disabled 能筛出停用活动",
      any(x.get("id") == F_FUTURE for x in data_of((st, r)) or []), str(r)[:200])
st, r = call("GET", "/api/admin/flash-sales?enabled=0", token=ADMIN)
check("enabled=0 只回停用活动",
      all(x.get("enabled") == 0 for x in data_of((st, r)) or []), str(r)[:200])

# ---------- D. 生效价：列表 / 详情 / 筛选 / 排序 ----------
st, r = call("GET", f"/api/mall/spus/{SPU}")
d = data_of((st, r)) or {}
sku = next((x for x in d.get("skus") or [] if x.get("id") == SKU), None)
check("详情 SKU 带 promoPrice 与活动结束时间",
      sku is not None and money(sku.get("promoPrice")) == PROMO and bool(sku.get("flashSaleEndTime")),
      str(sku)[:200])
check("详情 SKU 原价保持主数据价", sku is not None and money(sku.get("originPrice")) == PRICE, str(sku)[:200])

# M48-2：启用活动走 30 秒本地缓存——连续取价必须完全一致，且新建活动后立刻生效（不等 30 秒）
st1, r1 = call("GET", f"/api/mall/spus/{SPU}")
st2, r2 = call("GET", f"/api/mall/spus/{SPU}")
sku1 = next((x for x in (data_of((st1, r1)) or {}).get("skus") or [] if x.get("id") == SKU), {})
sku2 = next((x for x in (data_of((st2, r2)) or {}).get("skus") or [] if x.get("id") == SKU), {})
check("连续两次取价完全一致（缓存不改价）",
      money(sku1.get("price")) == money(sku2.get("price"))
      and money(sku1.get("promoPrice")) == money(sku2.get("promoPrice")), f"{sku1} / {sku2}"[:220])
check("新建活动后买家侧立即生效（写路径失效缓存，不等 30 秒）",
      money(sku1.get("promoPrice")) == PROMO, str(sku1)[:200])

st, r = call("GET", "/api/mall/flash-sales")
row = next((x for x in data_of((st, r)) or [] if x.get("id") == F_MAIN), None)
item = next((x for x in (row or {}).get("items") or [] if x.get("skuId") == SKU), None)
check("公开列表含活动名与时间窗", row is not None and row.get("name") == f"{TAG} 主活动", str(row)[:200])
check("公开明细带 skuId / 原价 / 促销价",
      item is not None and money(item.get("promoPrice")) == PROMO
      and money(item.get("originPrice")) == PRICE, str(item)[:200])

_, r = call("GET", f"/api/mall/spus?pageNo=1&pageSize=50&keyword=")
before = {x["id"]: x for x in (data_of((200, r)) or {}).get("records") or []}
st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=50")
after = {x["id"]: x for x in (data_of((st, r)) or {}).get("records") or []}
spu_row = after.get(SPU)
check("列表价改为最低成交价", spu_row is not None and money(spu_row.get("price")) <= PROMO, str(spu_row)[:200])
check("列表带 originalPrice 与 promotionActive",
      spu_row is not None and money(spu_row.get("originalPrice")) == PRICE
      and spu_row.get("promotionActive") is True, str(spu_row)[:200])

low = money((spu_row or {}).get("price"))
print(f"[信息] 该商品列表成交价=¥{low}")
st, r = call("GET", f"/api/mall/spus?pageNo=1&pageSize=50&minPrice={low}&maxPrice={low + Decimal('1')}&sort=priceAsc")
rows = (data_of((st, r)) or {}).get("records") or []
check("价格区间按成交价筛选能命中该商品", any(x.get("id") == SPU for x in rows), str(rows)[:200])
st, r = call("GET", f"/api/mall/spus?pageNo=1&pageSize=50&minPrice={PRICE}&maxPrice={PRICE + Decimal('1')}")
rows = (data_of((st, r)) or {}).get("records") or []
st, r = call("GET", f"/api/mall/spus?pageNo=1&pageSize=50&minPrice={PRICE}&maxPrice={PRICE + Decimal('1')}")
rows = (data_of((st, r)) or {}).get("records") or []
check("按原价筛选不再命中（口径统一为成交价）", all(x.get("id") != SPU for x in rows), str(rows)[:200])

# ---------- E. 购物车与金额链路 ----------
call("DELETE", "/api/cart/clear", token=GUEST)
call("POST", "/api/cart/items", {"skuId": SKU, "quantity": 2}, token=GUEST)
st, r = call("GET", "/api/cart", token=GUEST)
cart_rows = data_of((st, r)) or []
line = next((x for x in cart_rows if x.get("skuId") == SKU), None)
check("购物车行带划线原价与活动名",
      line is not None and money(line.get("originPrice")) == PRICE
      and line.get("flashSaleName") == f"{TAG} 主活动", str(line)[:220])

r = estimate(GUEST, SKU, 2)
d = data_of((200, r)) or {}
expected_total = money(PROMO * 2)
check("试算商品额按成交价计", money(d.get("totalAmount")) == expected_total, str(d)[:220])
check("试算 discountAmount = 省额合计 × 件数",
      money(d.get("discountAmount")) == money((PRICE - PROMO) * 2), str(d)[:220])
check("试算实付 = 成交额（全店免运费）",
      money(d.get("payAmount")) == expected_total, str(d)[:220])

st, r = place_order(GUEST, SKU, 2)
o = data_of((st, r)) or {}
OID = o.get("orderId")
check("下单返回 discountAmount 与成交价实付",
      bool(OID) and money(o.get("discountAmount")) == money((PRICE - PROMO) * 2)
      and money(o.get("payAmount")) == expected_total, str(r)[:240])
st, r = call("GET", f"/api/orders/{OID}", token=GUEST)
d = data_of((st, r)) or {}
item = next((x for x in d.get("items") or [] if x.get("skuId") == SKU), None)
check("订单详情商品行落快照：原价 / 成交价 / 活动名",
      item is not None and money(item.get("originPrice")) == PRICE
      and money(item.get("skuPrice")) == PROMO
      and item.get("flashSaleName") == f"{TAG} 主活动", str(item)[:240])
check("订单详情 discountAmount 与列表一致",
      money(d.get("discountAmount")) == money((PRICE - PROMO) * 2), str(d)[:220])

# ---------- F. 折扣 + 满减 + 券三层叠加 ----------
stop_all_promotions(ADMIN)
st, r = call("POST", "/api/admin/promotions", {
    "name": f"{TAG} 满减", "startTime": ts(timedelta(minutes=-5)), "endTime": ts(timedelta(days=7)),
    "enabled": 1, "sortNo": 10, "tiers": [{"thresholdAmount": "100", "discountAmount": "50"}],
}, ADMIN)
P_ID = data_of((st, r))
MEMBER = new_member()
st, r = call("POST", "/api/admin/coupons", {
    "name": f"{TAG} 券", "type": 1, "thresholdAmount": "100", "discountAmount": "10",
    "totalCount": 5, "startTime": ts(timedelta(minutes=-5)), "endTime": ts(timedelta(days=7)),
}, ADMIN)
C_ID = data_of((st, r))
call("POST", f"/api/coupons/{C_ID}/claim", token=MEMBER)
_, r = call("GET", "/api/coupons/mine", None, MEMBER)
UC = next((x["userCouponId"] for x in (data_of((200, r)) or []) if x.get("couponId") == C_ID), None)
check("会员领券用于叠加", bool(P_ID) and bool(UC), str(r)[:180])

call("DELETE", "/api/cart/clear", token=MEMBER)
call("POST", "/api/cart/items", {"skuId": SKU, "quantity": 1}, token=MEMBER)
st, r = call("POST", "/api/orders/estimate", {"skuIds": [SKU], "userCouponId": UC}, MEMBER)
d = data_of((st, r)) or {}
check("三层叠加：商品额按成交价、满减 50、券 10",
      money(d.get("totalAmount")) == PROMO
      and money(d.get("promotionAmount")) == Decimal("50.00")
      and money(d.get("couponAmount")) == Decimal("10.00"), str(d)[:240])
check("三层叠加实付 = 成交价 − 50 − 10",
      money(d.get("payAmount")) == money(PROMO - Decimal("60.00")), str(d)[:240])

# ---------- G. 重叠校验 ----------
st, r = create_sale(ADMIN, sale_body(f"{TAG} 重叠", [(SKU, PROMO - Decimal("50"))]))
check("同一 SKU 时间窗重叠被拒",
      rejected((st, r)) and "时间重叠" in msg_of((st, r)), str(r)[:200])
check("重叠报文带冲突活动名与时间段",
      f"{TAG} 主活动" in msg_of((st, r)), msg_of((st, r))[:200])
st, r = create_sale(ADMIN, sale_body(f"{TAG} 非重叠", [(SKU, PROMO - Decimal("50"))],
                                     start=ts(timedelta(days=8)), end=ts(timedelta(days=10))))
check("同一 SKU 不重叠时间窗可建", code_of((st, r)) == 0, str(r)[:200])
F_LATER = data_of((st, r))

# ---------- H. 快照 ----------
st, r = call("PUT", f"/api/admin/flash-sales/{F_MAIN}",
             sale_body(f"{TAG} 改名", [(SKU, PROMO - Decimal("100"))]), ADMIN)
check("改名与改价提交成功", code_of((st, r)) == 0, str(r)[:200])
st, r = call("GET", f"/api/orders/{OID}", token=GUEST)
d = data_of((st, r)) or {}
item = next((x for x in d.get("items") or [] if x.get("skuId") == SKU), None)
check("活动改名后历史订单仍是下单快照名",
      item is not None and item.get("flashSaleName") == f"{TAG} 主活动", str(item)[:220])
check("活动改价后历史订单成交价不变",
      item is not None and money(item.get("skuPrice")) == PROMO
      and money(d.get("discountAmount")) == money((PRICE - PROMO) * 2), str(d)[:220])

# ---------- I. 停用回落 ----------
st, r = call("PUT", f"/api/admin/flash-sales/{F_MAIN}/status", {"enabled": 0}, ADMIN)
check("停用活动成功", code_of((st, r)) == 0, str(r)[:180])
st, r = call("GET", f"/api/mall/spus/{SPU}")
d = data_of((st, r)) or {}
sku = next((x for x in d.get("skus") or [] if x.get("id") == SKU), None)
check("停用后详情价回落到原价", sku is not None and money(sku.get("price")) == PRICE, str(sku)[:200])
check("停用后不再返回 promoPrice", sku is not None and sku.get("promoPrice") is None, str(sku)[:200])
r = estimate(GUEST, SKU, 1)
check("停用后试算无折扣", money((data_of((200, r)) or {}).get("discountAmount")) == Decimal("0.00"), str(r)[:200])

# 停用 → 停用缓存命中 → 重新启用：写路径必须立即失效，不能等 30 秒（H 段已把促销价改成 PROMO-100）
st, r = call("PUT", f"/api/admin/flash-sales/{F_MAIN}/status", {"enabled": 1}, ADMIN)
check("重新启用活动成功", code_of((st, r)) == 0, str(r)[:180])
st, r = call("GET", f"/api/mall/spus/{SPU}")
d = data_of((st, r)) or {}
sku = next((x for x in d.get("skus") or [] if x.get("id") == SKU), None)
check("重新启用后立即回到促销价（不等 30 秒）",
      sku is not None and money(sku.get("promoPrice")) == PROMO - Decimal("100"), str(sku)[:200])

# ---------- J. 清理 ----------
stop_all(ADMIN)
stop_all_promotions(ADMIN)
_, r = call("GET", "/api/admin/flash-sales", token=ADMIN)
for row in data_of((200, r)) or []:
    if row.get("name") == "演示限时折扣":
        call("PUT", f"/api/admin/flash-sales/{row['id']}/status", {"enabled": 0}, ADMIN)
st, r = call("GET", "/api/mall/flash-sales")
check("清理后公开列表为空（演示活动默认停用）", data_of((st, r)) == [], str(r)[:160])

total = len(RESULTS)
passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"结果：{passed}/{total} 通过")
sys.exit(0 if passed == total else 1)
