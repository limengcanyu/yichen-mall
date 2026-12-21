#!/usr/bin/env python3
"""M29 运费与包邮规则回归（接口层，覆盖试算 / 规则维护 / 金额落库 / 售后运费口径）。

覆盖：
  试算   —— 需会话令牌、未达门槛收运费、达门槛免运费、商品额与购物车小计一致、
            只读（不落库、不锁券、不动库存）、未带上架 SKU 报错、门槛与基础运费均为 0 时免运费
  规则   —— 管理端读写权限（匿名/游客被拒）、字段结构、门槛为 0 时基础运费自动归零、
            enabled 只收 0/1、名称/门槛/运费的四类校验、停用后全店免运费、恢复生效
  金额   —— 下单落 freightAmount 与 payAmount = 商品额 − 券额 + 运费、详情返回 refundedFreight=0、
            列表带运费、支付后实付不变
  售后   —— 售后额度只算商品额（goodsPayable）、部分退款不退运费、覆盖剩余全部件数才进已退款、
            整单退款退运费且幂等、换货不动运费
  清理   —— 结尾恢复规则原值，避免影响其他套件

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis/S3 就绪
    bash scripts/dev.sh demo                    # 演示商品有库存
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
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
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
SUFFIX = f"{int(time.time()) % 100000}"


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


def money(value):
    return Decimal(str(value or 0)).quantize(Decimal("0.01"))


def new_guest():
    client_id = f"freight-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


def pick_sku(min_stock=10):
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in (r.get("data") or {}).get("records") or []:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (d.get("data") or {}).get("skus") or []:
            if sku.get("stock", 0) - sku.get("lockedStock", 0) >= min_stock:
                return spu, sku
    raise RuntimeError("演示商品库存不足，请先 bash scripts/dev.sh demo")


def save_rule(admin, name, threshold, fee, enabled=1):
    return call("PUT", "/api/admin/freight-rule",
                {"name": name, "freeThreshold": threshold, "baseFee": fee, "enabled": enabled}, admin)


def estimate(token, sku_ids, coupon=None):
    body = {"skuIds": sku_ids}
    if coupon:
        body["userCouponId"] = coupon
    return call("POST", "/api/orders/estimate", body, token)


def cart_of(token, sku_id, quantity):
    return call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)


def make_paid_order(token, sku, quantity, admin=None, ship=False):
    """造一笔已支付订单；ship=True 时顺带发货（换货/退货退款要求已发货）。"""
    cart_of(token, sku["id"], quantity)
    _, od = call("POST", "/api/orders", {"skuIds": [sku["id"]]}, token)
    order = data_of((200, od)) or {}
    order_id = order.get("orderId")
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    _, detail = call("GET", f"/api/orders/{order_id}", token=token)
    order = data_of((200, detail)) or {}
    if ship:
        items = [{"orderItemId": it["id"], "quantity": it["quantity"]} for it in order.get("items") or []]
        call("PUT", f"/api/admin/orders/{order_id}/ship",
             {"company": "顺丰速运", "trackingNo": f"E2E{SUFFIX}{random.randint(100, 999)}",
              "items": items}, admin)
        _, detail = call("GET", f"/api/orders/{order_id}", token=token)
        order = data_of((200, detail)) or {}
    return order_id, order


print("=" * 62)
print("易宸商城 · 运费与包邮规则回归（M29）")
print("=" * 62)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken") if code_of((st, r)) == 0 else None
check("管理员登录成功", bool(ADMIN), str(r)[:140])

GUEST = new_guest()
SPU, SKU = pick_sku()
PRICE = money(SKU["price"])

# ---------- A. 管理端规则权限与结构 ----------
st, r = call("GET", "/api/admin/freight-rule")
check("匿名读规则被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/admin/freight-rule", token=GUEST)
check("游客读规则被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])

st, r = call("GET", "/api/admin/freight-rule", token=ADMIN)
origin = data_of((st, r)) or {}
check("管理端读规则成功且字段完整",
      code_of((st, r)) == 0 and {"id", "name", "freeThreshold", "baseFee", "enabled",
                                 "permanentFree", "previewText"} <= set(origin.keys()),
      str(r)[:200])

# 固定成 99/8 便于断言，结尾再恢复原值
st, r = save_rule(ADMIN, "E2E 运费", "99", "8")
saved = data_of((st, r)) or {}
check("保存 99/8 规则成功",
      code_of((st, r)) == 0 and money(saved.get("freeThreshold")) == Decimal("99.00")
      and money(saved.get("baseFee")) == Decimal("8.00"), str(r)[:200])
check("预览文案随规则变化", "99" in (saved.get("previewText") or ""), saved.get("previewText"))
check("有门槛有运费时 permanentFree 为 false", saved.get("permanentFree") is False, saved)

# ---------- B. 公开试算 ----------
st, r = call("POST", "/api/orders/estimate", {"skuIds": [SKU["id"]]})
check("试算需要会话令牌", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])

cart_of(GUEST, SKU["id"], 1)
st, r = estimate(GUEST, [SKU["id"]])
low = data_of((st, r)) or {}
check("未达门槛试算收运费",
      code_of((st, r)) == 0 and money(low.get("freightAmount")) == Decimal("8.00")
      and money(low.get("payAmount")) == PRICE + Decimal("8.00"), str(r)[:200])
check("试算返回商品额与购物车小计一致", money(low.get("totalAmount")) == PRICE, low.get("totalAmount"))
check("试算返回规则快照", (low.get("freightRule") or {}).get("name") == "E2E 运费"
      and money((low.get("freightRule") or {}).get("freeThreshold")) == Decimal("99.00"),
      low.get("freightRule"))
check("试算免邮文案说明门槛与运费",
      "99" in ((low.get("freightRule") or {}).get("freightText") or ""), low.get("freightRule"))
check("未达门槛 freeShipping 为 false", (low.get("freightRule") or {}).get("freeShipping") is False,
      low.get("freightRule"))
check("试算无券时优惠额为 0", money(low.get("couponAmount")) == Decimal("0.00"), low.get("couponAmount"))

# 加量到 3 件（≥ 99）验证免运费
call("PUT", "/api/cart/items", {"skuId": SKU["id"], "quantity": 3}, GUEST)
_, r = estimate(GUEST, [SKU["id"]])
high = data_of((200, r)) or {}
check("达门槛试算免运费",
      money(high.get("freightAmount")) == Decimal("0.00")
      and money(high.get("payAmount")) == money(high.get("totalAmount")), str(r)[:200])
check("达门槛 freeShipping 为 true", (high.get("freightRule") or {}).get("freeShipping") is True,
      high.get("freightRule"))
check("达门槛商品额按 3 件累计",
      money(high.get("totalAmount")) == (PRICE * 3).quantize(Decimal("0.01")), high.get("totalAmount"))

# 只读：试算不落订单、不动库存
_, before = call("GET", "/api/orders", token=GUEST)
before_count = (data_of((200, before)) or {}).get("total", 0)
_, spu_after = call("GET", f"/api/mall/spus/{SPU['id']}")
sku_after = next((k for k in (data_of((200, spu_after)) or {}).get("skus") or []
                  if k["id"] == SKU["id"]), {})
estimate(GUEST, [SKU["id"]])
_, after = call("GET", "/api/orders", token=GUEST)
check("试算不产生订单", (data_of((200, after)) or {}).get("total", 0) == before_count,
      [(data_of((200, after)) or {}).get("total"), before_count])
check("试算不锁定库存",
      sku_after.get("lockedStock") == SKU.get("lockedStock"), [sku_after.get("lockedStock"), SKU.get("lockedStock")])

# 下架 SKU 试算被拒
st, r = estimate(GUEST, [9_999_999])
check("不存在或已下架的 SKU 试算被拒", code_of((st, r)) not in (0, None), str(r)[:140])

# ---------- C. 下单金额落库（2 件，留出部分退款空间） ----------
FRESH = new_guest()
cart_of(FRESH, SKU["id"], 2)
_, od = call("POST", "/api/orders", {"skuIds": [SKU["id"]], "receiverName": "张三",
                                     "receiverPhone": "13800001111",
                                     "receiverAddress": "河南省南阳市卧龙区 E2E 路 1 号"}, FRESH)
created = data_of((200, od)) or {}
order_id = created.get("orderId")
goods2 = (PRICE * 2).quantize(Decimal("0.01"))
check("下单返回运费 8 与实付 = 商品额 + 运费",
      money(created.get("freightAmount")) == Decimal("8.00")
      and money(created.get("payAmount")) == goods2 + Decimal("8.00"), str(od)[:200])

_, detail = call("GET", f"/api/orders/{order_id}", token=FRESH)
order = data_of((200, detail)) or {}
check("订单详情带运费且初始未退", money(order.get("freightAmount")) == Decimal("8.00")
      and money(order.get("refundedFreight")) == Decimal("0.00"), str(detail)[:200])

_, listing = call("GET", "/api/orders?pageNo=1&pageSize=5", token=FRESH)
rows = (data_of((200, listing)) or {}).get("records") or []
check("订单列表带运费字段", bool(rows) and money(rows[0].get("freightAmount")) == Decimal("8.00"),
      str(rows[:1])[:160])

_, pay = call("PUT", f"/api/orders/{order_id}/pay", token=FRESH)
_, paid_detail = call("GET", f"/api/orders/{order_id}", token=FRESH)
paid = data_of((200, paid_detail)) or {}
check("支付后实付与运费不变", code_of((200, pay)) == 0
      and money(paid.get("payAmount")) == goods2 + Decimal("8.00")
      and money(paid.get("freightAmount")) == Decimal("8.00"), str(paid)[:200])

# ---------- D. 部分退款：只退商品单件价、不退运费 ----------
items = paid.get("items") or []
st, r = call("POST", f"/api/orders/{order_id}/refunds",
             {"type": 1, "reasonCode": "OTHER",
              "items": [{"orderItemId": items[0]["id"], "quantity": 1}]}, FRESH)
refund = data_of((st, r)) or {}
check("退款金额按商品单件价计算、不含运费",
      code_of((st, r)) == 0 and money(refund.get("amount")) == PRICE, str(r)[:200])
call("POST", f"/api/admin/refunds/{refund.get('id')}/approve", {}, ADMIN)
_, after_part = call("GET", f"/api/orders/{order_id}", token=FRESH)
part = data_of((200, after_part)) or {}
check("部分退款后订单仍在已付款、运费未退",
      part.get("status") == 1 and money(part.get("refundedFreight")) == Decimal("0.00"),
      [part.get("status"), part.get("refundedFreight")])

# ---------- E. 覆盖剩余全部件数：进已退款并退运费 ----------
st, r = call("POST", f"/api/orders/{order_id}/refunds",
             {"type": 1, "reasonCode": "OTHER",
              "items": [{"orderItemId": items[0]["id"], "quantity": 1}]}, FRESH)
last = data_of((st, r)) or {}
check("第二笔退款仍只按商品单件价（不摊运费）",
      code_of((st, r)) == 0 and money(last.get("amount")) == PRICE, str(r)[:200])
call("POST", f"/api/admin/refunds/{last.get('id')}/approve", {}, ADMIN)
_, f_after = call("GET", f"/api/orders/{order_id}", token=FRESH)
f_now = data_of((200, f_after)) or {}
check("全部件数退完后订单进已退款", f_now.get("status") == 6, f_now.get("status"))
check("整单退款后运费标记已退", money(f_now.get("refundedFreight")) == Decimal("8.00"),
      f_now.get("refundedFreight"))
_, f_again = call("GET", f"/api/orders/{order_id}", token=FRESH)
check("运费已退幂等（重复查询不回涨）",
      money((data_of((200, f_again)) or {}).get("refundedFreight")) == Decimal("8.00"),
      (data_of((200, f_again)) or {}).get("refundedFreight"))
check("已退款订单不可重复申请售后",
      code_of(call("POST", f"/api/orders/{order_id}/refunds",
                   {"type": 1, "reasonCode": "OTHER",
                    "items": [{"orderItemId": items[0]["id"], "quantity": 1}]}, FRESH)) != 0)

# ---------- F. 换货不动运费 ----------
XG = new_guest()
x_order_id, x_order = make_paid_order(XG, SKU, 1, admin=ADMIN, ship=True)
x_items = x_order.get("items") or []
st, r = call("POST", f"/api/orders/{x_order_id}/refunds",
             {"type": 3, "reasonCode": "OTHER",
              "items": [{"orderItemId": x_items[0]["id"], "quantity": 1}]}, XG)
x_refund = data_of((st, r)) or {}
check("换货申请金额恒 0", code_of((st, r)) == 0 and money(x_refund.get("amount")) == Decimal("0.00"),
      str(r)[:200])
call("POST", f"/api/admin/refunds/{x_refund.get('id')}/approve", {}, ADMIN)
call("POST", f"/api/refunds/{x_refund.get('id')}/return",
     {"returnCompany": "顺丰速运", "returnTrackingNo": f"E2E{SUFFIX}RF"}, XG)
call("POST", f"/api/admin/refunds/{x_refund.get('id')}/receive", {}, ADMIN)
_, x_after = call("GET", f"/api/orders/{x_order_id}", token=XG)
x_now = data_of((200, x_after)) or {}
check("换货收货后运费未退、订单状态不变",
      money(x_now.get("refundedFreight")) == Decimal("0.00") and x_now.get("status") == 2,
      [x_now.get("status"), x_now.get("refundedFreight")])

# ---------- G. 规则边界 ----------
st, r = save_rule(ADMIN, "E2E 门槛零", "0", "8")
zero = data_of((st, r)) or {}
check("门槛为 0 时基础运费自动归零",
      code_of((st, r)) == 0 and money(zero.get("baseFee")) == Decimal("0.00")
      and zero.get("permanentFree") is True, str(r)[:200])
_, r = estimate(GUEST, [SKU["id"]])
check("门槛为 0 时试算免运费", money((data_of((200, r)) or {}).get("freightAmount")) == Decimal("0.00"),
      str(r)[:200])

st, r = save_rule(ADMIN, "E2E 运费零", "99", "0")
zero_fee = data_of((st, r)) or {}
check("基础运费为 0 时同样永久免邮",
      code_of((st, r)) == 0 and zero_fee.get("permanentFree") is True
      and zero_fee.get("previewText") == "全店免运费", str(r)[:240])

st, r = save_rule(ADMIN, "E2E 停用", "99", "8", enabled=0)
check("停用规则成功", code_of((st, r)) == 0, str(r)[:160])
_, r = estimate(GUEST, [SKU["id"]])
off = data_of((200, r)) or {}
check("停用后试算全店免运费",
      money(off.get("freightAmount")) == Decimal("0.00")
      and (off.get("freightRule") is None or (off.get("freightRule") or {}).get("freeShipping") is True),
      str(r)[:200])

st, r = save_rule(ADMIN, "E2E 非法开关", "99", "8", enabled=2)
check("enabled 非 0/1 被拒", code_of((st, r)) != 0, str(r)[:160])
st, r = save_rule(ADMIN, "", "99", "8")
check("名称为空被拒", code_of((st, r)) != 0, str(r)[:160])
st, r = save_rule(ADMIN, "E" * 33, "99", "8")
check("名称超 32 字被拒", code_of((st, r)) != 0, str(r)[:160])
st, r = save_rule(ADMIN, "E2E 负数", "-1", "8")
check("门槛为负数被拒", code_of((st, r)) != 0, str(r)[:160])
st, r = save_rule(ADMIN, "E2E 超限", "100000", "8")
check("门槛超出上限被拒", code_of((st, r)) != 0, str(r)[:160])

# ---------- H. 恢复原值 ----------
st, r = save_rule(ADMIN, origin.get("name") or "默认运费",
                  origin.get("freeThreshold") or 0, origin.get("baseFee") or 0,
                  origin.get("enabled", 1))
_, back = call("GET", "/api/admin/freight-rule", token=ADMIN)
restored = data_of((200, back)) or {}
check("恢复规则原值", code_of((st, r)) == 0
      and money(restored.get("freeThreshold")) == money(origin.get("freeThreshold"))
      and money(restored.get("baseFee")) == money(origin.get("baseFee")), str(back)[:200])
_, r = estimate(GUEST, [SKU["id"]])
back_est = data_of((200, r)) or {}
origin_total = money(back_est.get("totalAmount"))
origin_expected = Decimal("0.00")
if money(origin.get("freeThreshold")) > 0 and money(origin.get("baseFee")) > 0 \
        and origin_total < money(origin.get("freeThreshold")):
    origin_expected = money(origin.get("baseFee"))
check("恢复后试算按原规则出运费",
      code_of((200, r)) == 0 and money(back_est.get("freightAmount")) == origin_expected,
      [str(r)[:160], origin_expected])

print("-" * 62)
passed = sum(1 for ok in RESULTS if ok)
print(f"结果：{passed}/{len(RESULTS)} 通过")
sys.exit(0 if passed == len(RESULTS) else 1)
