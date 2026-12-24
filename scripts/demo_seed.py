#!/usr/bin/env python3
"""演示态播种（作品集/面试演示用）：一条命令把库变成「可讲解的样子」。

与 ``./scripts/dev.sh demo``（只复位商品种子 SQL）的区别：
本脚本**走真实接口**造业务数据——下单、支付、发货、确认收货、售后申请与审核、
积分与成长值、优惠券、子店，全部由服务端算价与状态机推进，不直插表。
因此库存锁定、流水、订单号/售后单号、积分余额都自洽，演示时点开任何一条都对得上。

造出来的演示态（按状态补齐，可重复执行）：

    订单 status=1 待发货  …… 4 张
    订单 status=2 已发货  …… 3 张（其中 1 张挂「退货退款 · 待买家退货」售后）
    订单 status=3 已完成  …… 1 张
    订单 status=4 已取消  …… 1 张
    订单 status=5 退款中  …… 1 张（售后待审核）
    订单 status=6 已退款  …… 1 张（售后已退款）
    售后三态：待审核 / 已退款 / 待买家退货
    会员 4 位（主会员 13900008888 + 3 位陪衬）、主会员默认收货地址、购物车 2 行
    子店「云栖生活馆」code=yunqi（已存在则跳过）
    满减活动与限时折扣确保有启用项

幂等口径：**按订单状态补齐差额**，已有多少补多少；重复执行不会把订单越堆越多。

前置：
    ./scripts/dev.sh start                       # 或 docker compose up -d
    ./scripts/demo-seed.sh                       # 推荐入口（会先确保商品种子存在、跑完重启 app 补商品编码）

单独运行：
    export YICHEN_ADMIN_PASSWORD=yichen123       # 演示默认密码，正式环境请改
    python3 scripts/demo_seed.py
可选：
    export YICHEN_API=http://localhost:8081
"""
import json
import os
import sys
import urllib.error
import urllib.request

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD", "yichen123")

MAIN_PHONE = "13900008888"
MAIN_NICK = "易宸"
SUPPORT_MEMBERS = [
    ("13900001111", "林晓"),
    ("13800002222", "周栖"),
    ("13700003333", "陶然"),
]
DEFAULT_ADDRESS = {
    "receiverName": "易宸", "receiverPhone": MAIN_PHONE,
    "province": "河南省", "city": "南阳市", "district": "宛城区",
    "detail": "仲景路 88 号 3 单元 1102", "isDefault": True,
}
SHOP = {"code": "yunqi", "name": "云栖生活馆", "contact": "云栖店长", "phone": "13900002222",
        "remark": "演示子店（demo-seed 创建）"}
# 目标：状态 -> 张数
TARGETS = [(1, 4), (2, 3), (3, 1), (4, 1), (5, 1), (6, 1)]

CREATED = {"orders": 0, "refunds": 0, "members": 0}


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    payload = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, payload, timeout=30) as r:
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


def code(r):
    return r.get("code") if isinstance(r, dict) else None


def data(r):
    return (r.get("data") if isinstance(r, dict) else None) or {}


def msg(r):
    return (r.get("msg") if isinstance(r, dict) else "") or ""


def as_list(payload):
    """接口有的返回数组、有的返回 {records,total} 分页对象，统一取数组。"""
    if isinstance(payload, list):
        return payload
    if isinstance(payload, dict):
        for key in ("records", "items", "list"):
            if isinstance(payload.get(key), list):
                return payload[key]
    return []


def fail(what, r):
    sys.exit(f"[FAIL] {what}：{str(r)[:300]}")


def ensure_member(phone, nickname, password="yichen123"):
    """注册或登录，返回 (token, 是否新建)。"""
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": password, "nickname": nickname})
    if code(r) == 0:
        CREATED["members"] += 1
        return data(r).get("accessToken"), True
    st, r = call("POST", "/api/member/auth/login", {"phone": phone, "password": password})
    if code(r) != 0 or not data(r).get("accessToken"):
        fail(f"会员 {phone} 注册与登录都失败", r)
    # 昵称可能被 e2e 改过，登录后不影响演示
    return data(r).get("accessToken"), False


def ensure_address(token):
    st, r = call("GET", "/api/member/addresses", token=token)
    addrs = as_list(data(r))
    if addrs:
        return addrs[0]
    st, r = call("POST", "/api/member/addresses", DEFAULT_ADDRESS, token)
    if code(r) != 0:
        fail("新增收货地址失败", r)
    return data(r)


def pick_skus(count=4):
    """取若干上架商品的第一个 SKU（按列表顺序，保证每次选同一批）。"""
    st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30&sort=newest")
    if code(r) != 0:
        fail("商品列表读取失败（是否还没播种商品？跑 ./scripts/dev.sh demo）", r)
    spus = data(r).get("records") or []
    skus = []
    # 买家侧详情不下发 SKU 的 status/lockedStock（内部字段），能出现在详情里即上架，
    # 只按 stock 挑有货的（演示要造十几件，回归跑过的商品可能被买空）。
    for spu in spus:
        st, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data(d).get("skus") or []):
            if sku.get("stock", 0) >= 20:
                skus.append({"spuId": spu["id"], "skuId": sku["id"],
                             "name": f"{spu['name']} / {sku.get('name', '')}".strip(" /")})
                break
        if len(skus) >= count:
            break
    if len(skus) < count:
        fail(f"上架商品不足（只取到 {len(skus)} 个 SKU）", spus)
    return skus


def cart_add(token, sku_id, qty=1):
    st, r = call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": qty}, token)
    if code(r) != 0:
        fail(f"加入购物车失败 sku={sku_id}", r)


def place_and_pay(token, sku_qtys):
    """sku_qtys: [(skuId, qty)] → 走购物车下单并支付，返回 orderId。"""
    for sku_id, qty in sku_qtys:
        cart_add(token, sku_id, qty)
    sku_ids = sorted({s for s, _ in sku_qtys})
    st, r = call("POST", "/api/orders", {"skuIds": sku_ids}, token)
    if code(r) != 0:
        fail("下单失败", r)
    order_id = data(r).get("orderId")
    st, r = call("PUT", f"/api/orders/{order_id}/pay", {"channel": "MOCK"}, token)
    if code(r) != 0:
        fail(f"支付订单 {order_id} 失败", r)
    CREATED["orders"] += 1
    return order_id


def ship(admin, order_id, tracking_no):
    st, r = call("PUT", f"/api/admin/orders/{order_id}/ship",
                 {"company": "顺丰速运", "trackingNo": tracking_no}, admin)
    if code(r) != 0:
        fail(f"订单 {order_id} 发货失败", r)


def order_items(token, order_id):
    st, r = call("GET", f"/api/orders/{order_id}", token=token)
    if code(r) != 0:
        fail(f"订单 {order_id} 详情读取失败", r)
    return data(r).get("items") or []


def apply_refund(token, order_id, rtype, item_id, qty, reason_code):
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": rtype, "items": [{"orderItemId": item_id, "quantity": qty}],
                  "reasonCode": reason_code}, token)
    if code(r) != 0:
        fail(f"订单 {order_id} 售后申请失败", r)
    CREATED["refunds"] += 1
    return data(r).get("id")


def approve(admin, refund_id):
    st, r = call("POST", f"/api/admin/refunds/{refund_id}/approve", token=admin)
    if code(r) != 0:
        fail(f"售后 {refund_id} 审核通过失败", r)


def order_count(token, status):
    st, r = call("GET", f"/api/orders?page=1&size=1&status={status}", token=token)
    if code(r) != 0:
        fail(f"订单列表读取失败 status={status}", r)
    return int(data(r).get("total") or 0)


def ensure_shop(admin):
    st, r = call("POST", "/api/admin/tenants", SHOP, token=admin)
    if code(r) == 0:
        shop_id = data(r).get("id")
        print(f"  · 新建子店 {SHOP['code']}（id={shop_id}）并播种主数据")
        st, r = call("POST", f"/api/admin/tenants/{shop_id}/bootstrap", token=admin)
        if code(r) != 0:
            print(f"  ! 子店 bootstrap 失败（不影响演示）：{msg(r)}")
        return "created"
    if "店铺编码已存在" in msg(r):
        print(f"  · 子店 {SHOP['code']} 已存在，跳过")
        return "exists"
    print(f"  ! 子店创建失败（不影响演示主体）：{msg(r)}")
    return "skipped"


def ensure_promotions(admin):
    """确保演示时首页/详情能看到活动：有启用中的满减与折扣就跳过。"""
    st, r = call("GET", "/api/mall/promotions")
    active = as_list(data(r))
    if active:
        print(f"  · 进行中的满减活动 {len(active)} 条，跳过")
    else:
        st, r = call("GET", "/api/admin/promotions?page=1&size=20", token=admin)
        rows = as_list(data(r))
        target = next((x for x in rows if x.get("id")), None)
        if target:
            st, r = call("PUT", f"/api/admin/promotions/{target['id']}/status",
                         {"enabled": 1}, admin)
            print(f"  · 启用满减活动「{target.get('name')}」" if code(r) == 0
                  else f"  ! 启用满减失败：{msg(r)}")
        else:
            print("  ! 没有可用的满减活动（管理端手动建一条即可）")

    st, r = call("GET", "/api/mall/flash-sales")
    active = as_list(data(r))
    if active:
        print(f"  · 进行中的限时折扣 {len(active)} 条，跳过")
    else:
        st, r = call("GET", "/api/admin/flash-sales?page=1&size=20", token=admin)
        rows = as_list(data(r))
        target = next((x for x in rows if x.get("id")), None)
        if target:
            st, r = call("PUT", f"/api/admin/flash-sales/{target['id']}/status",
                         {"enabled": 1}, admin)
            print(f"  · 启用限时折扣「{target.get('name')}」" if code(r) == 0
                  else f"  ! 启用限时折扣失败（可能时间窗已过，管理端改时间即可）：{msg(r)}")
        else:
            print("  ! 没有可用的限时折扣（管理端手动建一条即可）")


def build_one(status, token, admin, skus, seq):
    """按目标状态造一张订单，返回 orderId。"""
    a, b = skus[seq % len(skus)], skus[(seq + 1) % len(skus)]
    if status == 1:                                     # 待发货
        return place_and_pay(token, [(a["skuId"], 1)])
    if status == 4:                                     # 已取消（待支付直接取消）
        cart_add(token, a["skuId"], 1)
        st, r = call("POST", "/api/orders", {"skuIds": [a["skuId"]]}, token)
        if code(r) != 0:
            fail("取消用例下单失败", r)
        order_id = data(r).get("orderId")
        CREATED["orders"] += 1
        st, r = call("PUT", f"/api/orders/{order_id}/cancel", token=token)
        if code(r) != 0:
            fail(f"订单 {order_id} 取消失败", r)
        return order_id
    if status == 2:                                     # 已发货（第一张下 2 件，供退货退款售后用）
        qty = 2 if seq == 0 else 1
        order_id = place_and_pay(token, [(a["skuId"], qty)])
        ship(admin, order_id, f"SF{900000000 + order_id}")
        return order_id
    if status == 3:                                     # 已完成（下 2 个不同商品，供 2 条评价）
        order_id = place_and_pay(token, [(a["skuId"], 1), (b["skuId"], 1)])
        ship(admin, order_id, f"SF{900000000 + order_id}")
        st, r = call("PUT", f"/api/orders/{order_id}/confirm", token=token)
        if code(r) != 0:
            fail(f"订单 {order_id} 确认收货失败", r)
        return order_id
    if status == 5:                                     # 退款中（售后待审核）
        order_id = place_and_pay(token, [(a["skuId"], 1)])
        item = order_items(token, order_id)[0]
        rid = apply_refund(token, order_id, 1, item["id"], 1, "NO_LONGER_NEEDED")
        print(f"    订单 {order_id} 挂售后 {rid}（仅退款 · 待审核）")
        return order_id
    if status == 6:                                     # 已退款
        order_id = place_and_pay(token, [(b["skuId"], 1)])
        item = order_items(token, order_id)[0]
        rid = apply_refund(token, order_id, 1, item["id"], 1, "OUT_OF_STOCK")
        approve(admin, rid)
        print(f"    订单 {order_id} 挂售后 {rid}（仅退款 · 已退款）")
        return order_id
    raise RuntimeError(f"未知状态 {status}")


def ensure_return_refund(token, admin):
    """让「已发货」里至少有一张退货退款售后停在 4 待买家退货。

    幂等判据不是订单状态（退货退款不覆盖全部件数时订单仍是 2），
    而是逐单查售后列表：已有 type=2 且未走完的售后就跳过。
    """
    st, r = call("GET", "/api/orders?pageNo=1&pageSize=50&status=2", token=token)
    if code(r) != 0:
        fail("已发货订单列表读取失败", r)
    candidates = []
    for o in (data(r).get("records") or []):
        st, refs = call("GET", f"/api/orders/{o['id']}/refunds", token=token)
        rows = as_list(refs.get("data") if isinstance(refs, dict) else refs)
        if any(x.get("type") == 2 and x.get("status") in (0, 4, 5) for x in rows):
            print("  · 已存在退货退款售后（待买家退货/待收货），跳过")
            return
        if rows and all(x.get("status") in (0, 4, 5, 6, 8) for x in rows):
            continue          # 该单已有进行中的其它售后，不叠第二张
        items = order_items(token, o["id"])
        if items and items[0].get("quantity", 0) >= 2:
            candidates.append((o["id"], items[0]))
    if not candidates:
        print("  ! 没有 2 件以上的已发货订单，跳过退货退款售后")
        return
    order_id, item = candidates[0]
    rid = apply_refund(token, order_id, 2, item["id"], 1, "QUALITY_ISSUE")
    approve(admin, rid)
    print(f"  · 订单 {order_id} 挂售后 {rid}（退货退款 · 待买家退货）")


def ensure_comments(token):
    """已完成订单的明细各评一次。

    幂等闸门交给服务端：「一条订单明细只能评价一次」，重复提交返回「已评价」。
    评价图故意不造假 URL——上传接口会校验图片必须来自本站 /api/files/upload，
    要看「带图 +20 积分」演示时在 H5 评价页随手拍一张即可（管理端规则卡有文案）。
    """
    st, r = call("GET", "/api/orders?pageNo=1&pageSize=10&status=3", token=token)
    if code(r) != 0:
        fail("已完成订单列表读取失败", r)
    texts = ["包装很用心，物流两天到，质感比图片还好。",
             "第二次回购了，日常用刚好，性价比不错。"]
    created = skipped = 0
    for o in (data(r).get("records") or []):
        for idx, item in enumerate(order_items(token, o["id"])[:2]):
            st, resp = call("POST", "/api/comments",
                            {"orderItemId": item["id"], "score": 5,
                             "content": texts[idx % len(texts)], "anonymous": False}, token)
            if code(resp) == 0:
                created += 1
            elif "已评" in msg(resp):
                skipped += 1
            else:
                print(f"  ! 评价明细 {item['id']} 失败：{msg(resp)}")
        if created or skipped:
            break
    print(f"  · 评价：新建 {created} 条、已存在 {skipped} 条")


def ensure_coupon(token):
    st, r = call("GET", "/api/mall/coupons", token=token)
    rows = as_list(data(r))
    target = next((c for c in rows if not c.get("claimed") and (c.get("remaining") or 0) > 0), None)
    if not target:
        print("  · 没有可领的优惠券，跳过")
        return
    st, r = call("POST", f"/api/coupons/{target['id']}/claim", token=token)
    print(f"  · 领券「{target.get('name')}」成功" if code(r) == 0
          else f"  · 领券「{target.get('name')}」：{msg(r)}")


def ensure_favorites(token, skus):
    for sku in skus[:2]:
        st, r = call("POST", f"/api/favorites/{sku['spuId']}", None, token)
        if code(r) != 0:
            print(f"  ! 收藏商品 {sku['spuId']} 失败：{msg(r)}")
    st, r = call("GET", "/api/favorites", token=token)
    rows = as_list(data(r))
    print(f"  · 收藏 {len(rows)} 个商品")


def ensure_sign_in(token):
    st, r = call("POST", "/api/member/sign-in", None, token)
    ok_now = code(r) == 0
    st, g = call("GET", "/api/member/sign-in", token=token)
    info = data(g)
    if ok_now or info.get("todaySigned"):
        verb = "今日签到成功" if ok_now else "今天已签到"
        print(f"  · {verb}（+{info.get('todayPoints', '?')} 积分，连续 {info.get('continuousDays', '?')} 天）")
    else:
        print(f"  ! 签到失败：{msg(r)}")


def main():
    print("=" * 64)
    print("易宸商城 · 演示态播种（demo_seed）")
    print("=" * 64)
    print(f"接口：{BASE}")

    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    admin = data(r).get("accessToken")
    if code(r) != 0 or not admin:
        sys.exit(f"[FAIL] 管理员登录失败（YICHEN_ADMIN_PASSWORD 是否正确？）：{str(r)[:200]}")
    print("· 管理员登录成功")

    print("\n[1/6] 商品")
    skus = pick_skus(4)
    for s in skus:
        print(f"  · {s['name']}")

    print("\n[2/6] 会员与地址")
    token, created = ensure_member(MAIN_PHONE, MAIN_NICK)
    print(f"  · 主会员 {MAIN_PHONE} / yichen123（{'新建' if created else '已存在'}）")
    ensure_address(token)
    print("  · 默认收货地址已就绪：河南省南阳市宛城区仲景路 88 号 3 单元 1102")
    for phone, nick in SUPPORT_MEMBERS:
        _, c = ensure_member(phone, nick)
        print(f"  · 陪衬会员 {phone} {nick}（{'新建' if c else '已存在'}）")


    print("\n[3/6] 订单与售后（按状态补齐）")
    for status, target in TARGETS:
        have = order_count(token, status)
        need = max(0, target - have)
        label = {1: "待发货", 2: "已发货", 3: "已完成", 4: "已取消",
                 5: "退款中", 6: "已退款"}[status]
        if need == 0:
            print(f"  · {label}({status})：已有 {have} 张，跳过")
            continue
        print(f"  · {label}({status})：已有 {have} 张，补 {need} 张")
        for i in range(need):
            oid = build_one(status, token, admin, skus, have + i)
            print(f"    订单 {oid} 完成")

    st, r = call("GET", "/api/orders?pageNo=1&pageSize=50&status=2", token=token)
    ensure_return_refund(token, admin)

    print("\n[4/6] 互动数据（评价 / 优惠券 / 收藏 / 签到）")
    ensure_comments(token)
    ensure_coupon(token)
    ensure_favorites(token, skus)
    ensure_sign_in(token)

    print("\n[5/6] 购物车（清空后放 2 行）")
    call("DELETE", "/api/cart/clear", None, token)
    for sku in skus[:2]:
        cart_add(token, sku["skuId"], 1)
    st, r = call("GET", "/api/cart", token=token)
    rows = as_list(data(r))
    print(f"  · 购物车现有 {len(rows)} 行")

    print("\n[6/6] 子店与活动")
    ensure_shop(admin)
    ensure_promotions(admin)

    print("\n" + "=" * 64)
    st, r = call("GET", "/api/member/points", token=token)
    pts = data(r)
    print(f"主会员积分 {pts.get('points', '?')}（可用 {pts.get('availablePoints', '?')}），"
          f"成长值 {pts.get('growth', '?')}，等级 {pts.get('levelName', '?')}，"
          f"距下一档还差 {pts.get('growthGap', '?')}")
    print(f"本次新建：订单 {CREATED['orders']} 张、售后 {CREATED['refunds']} 张、会员 {CREATED['members']} 位")
    print("演示账号：13900008888 / yichen123   管理端 admin / " + ADMIN_PASSWORD)
    print("=" * 64)


if __name__ == "__main__":
    main()
