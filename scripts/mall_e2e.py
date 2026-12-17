#!/usr/bin/env python3
"""买家前台 H5 全链路接口验证（模拟前端调用路径）。

覆盖：游客会话 → 公开浏览 → 加购 → 改数量 → 下单 → 支付单+确认 → 订单查询/确认收货
外加：游客令牌访问管理端被 403 拒绝、未登录访问需鉴权接口被 401 拒绝。
"""
import json
import os
import subprocess
import urllib.error
import urllib.request
from decimal import Decimal

BASE = "http://localhost:8081"
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
results = []
TOKEN = None
paid_order_no = None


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
    results.append(cond)
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def ok(pair):
    return pair[1].get("code") == 0


# 1. 游客会话
st, r = call("POST", "/api/mall/guest", {})
TOKEN = r.get("data", {}).get("token") if isinstance(r, dict) else None
CLIENT_ID = r.get("data", {}).get("clientId") if isinstance(r, dict) else None
check("游客会话签发 GUEST 令牌", st == 200 and ok((st, r)) and bool(TOKEN))
check("游客标识带服务端签名", isinstance(CLIENT_ID, str) and "." in CLIENT_ID, CLIENT_ID)

st2, r2 = call("POST", "/api/mall/guest", {"clientId": CLIENT_ID})
same_user = isinstance(r2, dict) and r2.get("data", {}).get("userId") == (r.get("data", {}).get("userId") if isinstance(r, dict) else None)
check("同一 clientId 映射稳定 userId", st2 == 200 and same_user)

# 2. 公开浏览（免登录）
st, r = call("GET", "/api/mall/categories")
check("公开分类树免登录可访问", st == 200 and ok((st, r)))

st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=5")
records = r.get("data", {}).get("records", []) if isinstance(r, dict) else []
check("公开商品列表免登录可访问", st == 200 and ok((st, r)))
check("商品列表只含上架商品", all(x.get("status") == 1 for x in records) if records else True, str(records[:1]))
check("商品列表带最低价字段", all("price" in x for x in records) if records else True)

if records:
    spu_id = records[0]["id"]
    st, r = call("GET", f"/api/mall/spus/{spu_id}")
    detail = r.get("data", {}) if isinstance(r, dict) else {}
    sold_before = detail.get("soldCount", 0)
    skus = detail.get("skus", [])
    check("公开商品详情含 SKU 列表", st == 200 and ok((st, r)) and len(skus) > 0)
else:
    skus = []
    check("公开商品详情含 SKU 列表", False, "无商品数据，无法测试详情")

# 3. 未登录访问购物车 → 401
st, r = call("GET", "/api/cart")
check("未登录访问购物车被 401 拒绝", st == 401)

# 4. 游客令牌访问管理端 → 403
st, r = call("GET", "/api/admin/categories/tree", token=TOKEN)
check("游客令牌访问管理端被 403 拒绝", st == 403)

if skus:
    sku_id = skus[0]["id"]
    # 5. 加购
    st, r = call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 2}, token=TOKEN)
    check("游客加购成功", st == 200 and ok((st, r)))

    st, r = call("GET", "/api/cart", token=TOKEN)
    cart = r.get("data", []) if isinstance(r, dict) else []
    check("游客购物车可见已加购商品", st == 200 and any(x["skuId"] == sku_id for x in cart))

    # 6. 改数量
    st, r = call("PUT", "/api/cart/items", {"skuId": sku_id, "quantity": 3}, token=TOKEN)
    check("游客修改购物车数量", st == 200 and ok((st, r)))

    # 7. 下单
    st, r = call("POST", "/api/orders", {"skuIds": [sku_id], "remark": "H5联调"}, token=TOKEN)
    order = r.get("data", {}) if isinstance(r, dict) else {}
    order_id = order.get("orderId")
    check("游客下单成功并锁定库存", st == 200 and ok((st, r)) and bool(order_id), str(r)[:160])

    # 8. 创建支付单 + 确认
    if order_id:
        st, r = call("POST", "/api/payments", {"orderId": order_id, "channel": "mock"}, token=TOKEN)
        pay = r.get("data", {}) if isinstance(r, dict) else {}
        pay_no = pay.get("payNo")
        check("游客创建支付单", st == 200 and ok((st, r)) and bool(pay_no), str(r)[:160])
        if pay_no:
            st, r = call("POST", f"/api/payments/{pay_no}/confirm", token=TOKEN)
            check("游客确认支付成功", st == 200 and ok((st, r)), str(r)[:160])
            st, r = call("GET", f"/api/orders/{order_id}", token=TOKEN)
            od = r.get("data", {}) if isinstance(r, dict) else {}
            paid_order_no = od.get("orderNo")
            check("支付后订单状态为已支付", st == 200 and od.get("status") == 1, str(od.get("status")))

            st, r = call("GET", f"/api/mall/spus/{spu_id}")
            sold_after = (r.get("data") or {}).get("soldCount") if isinstance(r, dict) else None
            check(
                "支付后商品销量按件数累加",
                st == 200 and sold_after == sold_before + 3,
                f"{sold_before} -> {sold_after}",
            )


            # 9. 订单列表
            st, r = call("GET", "/api/orders?pageNo=1&pageSize=10", token=TOKEN)
            check("游客订单列表可查询", st == 200 and ok((st, r)))

            # 10. 取消另一单（验证库存回补路径）；库存已被扣减时下单应被正确拒绝
            call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token=TOKEN)
            st, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token=TOKEN)
            o2 = (r.get("data") or {}) if isinstance(r, dict) else {}
            if o2.get("orderId"):
                st, r = call("PUT", f"/api/orders/{o2['orderId']}/cancel", token=TOKEN)
                check("游客取消订单成功", st == 200 and ok((st, r)))
                # 再次下单验证取消后库存已回补
                call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token=TOKEN)
                st, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token=TOKEN)
                check("取消订单后库存回补可再下单", st == 200 and ok((st, r)), str(r)[:160])
            else:
                check("库存不足时下单被正确拒绝", r.get("code") == 1000, str(r)[:160])

# 11. 管理端概览：数据库全量聚合（不受列表分页影响）
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD", "yichen123")
st, r = call("POST", "/api/auth/login", {"username": "admin", "password": ADMIN_PASSWORD})
ADMIN_TOKEN = (r.get("data") or {}).get("accessToken") if isinstance(r, dict) else None
check("管理员登录", st == 200 and bool(ADMIN_TOKEN))

# 库存流水按 SKU 可查（锁定 + 支付两条）
st, r = call("GET", f"/api/admin/stock-logs?skuId={sku_id}&pageSize=50", token=ADMIN_TOKEN)
logs = (r.get("data") or {}).get("records", []) if isinstance(r, dict) else []
types = {x.get("changeType") for x in logs}
check("库存流水记录锁定与支付扣减", st == 200 and 1 in types and 2 in types, str(types))
check(
    "支付流水挂单号可回溯",
    any(x.get("changeType") == 2 and x.get("orderNo") == paid_order_no for x in logs),
    str([x.get("orderNo") for x in logs][:3]),
)
check(
    "库存流水按 id 倒序",
    all(logs[i].get("id", 0) > logs[i + 1].get("id", 0) for i in range(len(logs) - 1)),
    str([x.get("id") for x in logs][:3]),
)

st, r = call("GET", "/api/admin/dashboard", token=ADMIN_TOKEN)
data = (r.get("data") or {}) if isinstance(r, dict) else {}
counts = data.get("statusCounts") or {}
sum_counts = sum(int(v) for v in counts.values()) if counts else -1
check("概览状态分布之和等于订单总数",
      st == 200 and ok((st, r)) and sum_counts == int(data.get("orderTotal", -2)),
      str(data)[:160])
trend = data.get("trend") or []
check("概览趋势返回 7 天", len(trend) == 7 and all("date" in d and "count" in d for d in trend),
      str(trend)[:160])

# 修改密码：错误原密码被拒（不改任何状态），游客无权限
st, r = call("PUT", "/api/auth/password",
             {"oldPassword": "definitely-wrong", "newPassword": "newpass123"}, token=ADMIN_TOKEN)
check("改密时原密码错误被拒", r.get("code") == 400 and "原密码" in str(r.get("msg")), str(r)[:140])
st, r = call("PUT", "/api/auth/password",
             {"oldPassword": "x", "newPassword": "newpass123"}, token=TOKEN)
check("游客不能修改管理员密码", st == 403, str(st))


# 12. 管理端商品编辑与库存调整
st, r = call("GET", "/api/admin/categories/tree", token=ADMIN_TOKEN)
tree = (r.get("data") or []) if isinstance(r, dict) else []


def first_category(nodes):
    for n in nodes:
        if n.get("children"):
            found = first_category(n["children"])
            if found:
                return found
        return n.get("id")
    return None


category_id = first_category(tree)
st, r = call("POST", "/api/admin/spus", {
    "name": "e2e 编辑用例商品",
    "categoryId": category_id,
    "subTitle": "初始副标题",
    "skus": [
        {"name": "保留规格", "price": 100.00, "stock": 20},
        {"name": "待删规格", "price": 120.00, "stock": 5},
    ],
}, token=ADMIN_TOKEN)
edit_spu_id = (r.get("data") if isinstance(r, dict) else None)
check("管理端创建编辑用例商品", st == 200 and ok((st, r)) and bool(edit_spu_id), str(r)[:160])

st, r = call("GET", f"/api/admin/spus/{edit_spu_id}", token=ADMIN_TOKEN)
spu_detail = (r.get("data") or {}) if isinstance(r, dict) else {}
edit_skus = spu_detail.get("skus") or []
keep_sku = next((x for x in edit_skus if x["name"] == "保留规格"), None)
drop_sku = next((x for x in edit_skus if x["name"] == "待删规格"), None)
call("PUT", f"/api/admin/spus/{edit_spu_id}/status", {"status": 1}, token=ADMIN_TOKEN)

st, r = call("PUT", f"/api/admin/spus/{edit_spu_id}", {
    "name": "e2e 改名后的商品",
    "categoryId": category_id,
    "subTitle": "改后副标题",
    "skus": [
        {"id": keep_sku["id"], "name": "保留规格改", "price": 88.00, "status": 1},
    ],
}, token=ADMIN_TOKEN)
check("管理端编辑商品并删除未售出 SKU", st == 200 and ok((st, r)), str(r)[:160])

st, r = call("GET", f"/api/mall/spus/{edit_spu_id}")
mall = (r.get("data") or {}) if isinstance(r, dict) else {}
mall_skus = mall.get("skus") or []
check("编辑后买家看到新名称与新价格",
      mall.get("name") == "e2e 改名后的商品"
      and any(x["name"] == "保留规格改" and float(x["price"]) == 88.0 for x in mall_skus)
      and all(x["id"] != drop_sku["id"] for x in mall_skus),
      str(mall.get("name")) + " " + str(mall_skus)[:120])

st, r = call("PUT", f"/api/admin/skus/{keep_sku['id']}/stock",
             {"mode": "DELTA", "value": 7}, token=ADMIN_TOKEN)
check("调库存增量补货", st == 200 and ok((st, r)) and int((r.get("data") or {}).get("stock", -1)) == 27,
      str(r)[:160])

st, r = call("PUT", f"/api/admin/skus/{keep_sku['id']}/stock",
             {"mode": "DELTA", "value": -100}, token=ADMIN_TOKEN)
check("库存不足的扣减被拒绝", r.get("code") == 400 and "库存不足" in str(r.get("msg")), str(r)[:140])

st, r = call("PUT", f"/api/admin/skus/{keep_sku['id']}/stock",
             {"mode": "SET", "value": 0}, token=ADMIN_TOKEN)
check("调库存绝对覆盖为 0", st == 200 and ok((st, r)) and (r.get("data") or {}).get("stock") == 0,
      str(r)[:160])
call("POST", "/api/cart/items", {"skuId": keep_sku["id"], "quantity": 1}, token=TOKEN)
st, r = call("POST", "/api/orders", {"skuIds": [keep_sku["id"]]}, token=TOKEN)
check("库存为 0 时买家下单被拒绝", r.get("code") == 1000, str(r)[:160])

# 13. 百单量级统计：概览是数据库全量聚合，不能被 100 条截断
BULK_STATUS = {0: 30, 1: 30, 2: 25, 3: 20, 4: 15}
BULK_TOTAL = sum(BULK_STATUS.values())


def mysql_exec(sql):
    out = subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-D", "yichen_mall", "-N", "-e", sql],
        capture_output=True, text=True, timeout=30,
    )
    if out.returncode != 0:
        raise RuntimeError(f"执行 SQL 失败: {out.stderr.strip()[:200]}")
    return out.stdout.strip()


# 12.5 购物车失效商品：下架后保留为失效行，清理接口只删失效项
st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=20")
pick_sku = None
for spu in ((r.get("data") or {}).get("records") or []):
    st_, detail = call("GET", f"/api/mall/spus/{spu['id']}")
    for sku in (((detail.get("data") or {}).get("skus")) or []):
        # 详情接口的 sku 不带 status 字段时按在售处理（下架 SPU 不会出现在列表里）
        if sku.get("status", 1) == 1 and int(sku.get("stock") or 0) > 0:
            pick_sku = sku
            break
    if pick_sku:
        break
assert pick_sku is not None, "演示数据里应有可售 SKU"
call("POST", "/api/cart/items", {"skuId": pick_sku["id"], "quantity": 1}, token=TOKEN)
mysql_exec(f"update pms_sku set status=0 where id={pick_sku['id']}")
st, r = call("GET", "/api/cart", token=TOKEN)
cart_now = r.get("data") or []
invalid_line = next((x for x in cart_now if x["skuId"] == pick_sku["id"]), None)
check("下架商品在购物车保留为失效行",
      invalid_line is not None and invalid_line.get("invalid") is True
      and invalid_line.get("invalidReason") == "商品已下架",
      str(invalid_line)[:160])
st, r = call("DELETE", "/api/cart/invalid", token=TOKEN)
removed = r.get("data") if isinstance(r, dict) else None
check("清理失效商品返回清理条数", st == 200 and ok((st, r)) and isinstance(removed, int) and removed >= 1,
      str(r)[:160])
st, r = call("GET", "/api/cart", token=TOKEN)
check("清理后购物车不再有该失效行",
      all(x["skuId"] != pick_sku["id"] for x in (r.get("data") or [])), str(r)[:120])
mysql_exec(f"update pms_sku set status=1 where id={pick_sku['id']}")

# 14. 首页运营位：后台维护、前台可见、下架与删除后立即消失
st, r = call("GET", "/api/mall/banners")
public_banners = r.get("data") or []
check("首页运营位公开列表带演示数据且按顺序返回",
      st == 200 and len(public_banners) >= 3 and public_banners[0].get("title") == "易用的电商底座",
      str(public_banners)[:200])
st, r = call("GET", "/api/admin/banners", token=ADMIN_TOKEN)
admin_sorts = [b.get("sort") for b in (r.get("data") or [])]
check("管理端运营位按排序值升序", st == 200 and admin_sorts == sorted(admin_sorts), str(admin_sorts))

st, r = call("POST", "/api/admin/banners", {
    "title": "e2e 运营位", "subtitle": "临时", "linkType": "NONE", "sort": 99, "status": 1,
}, token=ADMIN_TOKEN)
banner_id = r.get("data") if isinstance(r, dict) else None
check("后台新增运营位返回主键", st == 200 and ok((st, r)) and isinstance(banner_id, int), str(r)[:160])
st, r = call("GET", "/api/mall/banners")
check("新增后前台立即可见",
      any(b.get("id") == banner_id for b in (r.get("data") or [])), str(r)[:160])
st, r = call("PUT", f"/api/admin/banners/{banner_id}", {
    "title": "e2e 运营位", "linkType": "NONE", "sort": 99, "status": 0,
}, token=ADMIN_TOKEN)
st, r = call("GET", "/api/mall/banners")
check("下架后前台不再返回",
      ok((st, r)) and all(b.get("id") != banner_id for b in (r.get("data") or [])), str(r)[:160])
call("DELETE", f"/api/admin/banners/{banner_id}", token=ADMIN_TOKEN)
st, r = call("GET", "/api/admin/banners", token=ADMIN_TOKEN)
check("删除后管理端列表也不再出现",
      ok((st, r)) and all(b.get("id") != banner_id for b in (r.get("data") or [])), str(r)[:160])

# 15. 首页热销推荐：sort=sales 按销量倒序
st, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=5&sort=sales")
hot = (r.get("data") or {}).get("records") or []
hot_sold = [int(x.get("soldCount") or 0) for x in hot]
check("热销排序按销量倒序且首条为演示爆款",
      st == 200 and len(hot) == 5 and hot_sold == sorted(hot_sold, reverse=True)
      and hot_sold[0] >= 300, str(hot_sold))

def overview():
    st_, r_ = call("GET", "/api/admin/dashboard", token=ADMIN_TOKEN)
    return st_, ((r_.get("data") or {}) if isinstance(r_, dict) else {})


def trend_map(data):
    return {d.get("date"): int(d.get("count") or 0) for d in (data.get("trend") or [])}


def decimal_of(value):
    return Decimal(str(value if value is not None else 0)).quantize(Decimal("0.01"))


st, base = overview()
base_total = int(base.get("orderTotal") or 0)
base_counts = {k: int(v) for k, v in (base.get("statusCounts") or {}).items()}
base_amount = decimal_of(base.get("salesAmount"))
base_trend = trend_map(base)

# 种子订单：状态 0:30 / 1:30 / 2:25 / 3:20 / 4:15，金额 1.50~9.50 循环，
# created_at 按 i%7 铺到近 7 天的 10:00（避开 MySQL 与 JVM 的零点边界）
values = []
expected_counts = {}
expected_amount = Decimal("0.00")
seed_per_day = {}
i = 0
for status, count in BULK_STATUS.items():
    for _ in range(count):
        amount = (Decimal(i % 9 + 1) + Decimal("0.50")).quantize(Decimal("0.01"))
        day = i % 7
        values.append(
            f"('E2EBULK{i + 1:06d}', {900000 + i}, {amount}, {amount}, 0, 'e2e-bulk', "
            f"DATE_SUB(CURDATE(), INTERVAL {day} DAY) + INTERVAL 10 HOUR, {status})"
        )
        expected_counts[status] = expected_counts.get(status, 0) + 1
        if status in (1, 2, 3):
            expected_amount += amount
        seed_per_day[day] = seed_per_day.get(day, 0) + 1
        i += 1

mysql_exec(
    "INSERT INTO oms_order (order_no, user_id, total_amount, pay_amount, tenant_id, remark, created_at, status) "
    "VALUES " + ", ".join(values)
)
try:
    st, after = overview()
    check(
        "百单量级订单总数全量聚合",
        base_total >= 0 and st == 200 and int(after.get("orderTotal") or 0) == base_total + BULK_TOTAL,
        f"{base_total} -> {after.get('orderTotal')}",
    )

    after_counts = {k: int(v) for k, v in (after.get("statusCounts") or {}).items()}
    check(
        "百单量级状态分布逐项正确",
        st == 200 and all(after_counts.get(str(k), -1) == base_counts.get(str(k), 0) + v
                          for k, v in expected_counts.items()),
        str({k: (base_counts.get(str(k), 0), after_counts.get(str(k))) for k in expected_counts}),
    )

    check(
        "百单量级累计交易额正确",
        st == 200 and decimal_of(after.get("salesAmount")) == base_amount + expected_amount,
        f"{base_amount} + {expected_amount} != {after.get('salesAmount')}",
    )

    # trend 固定返回 7 天（旧→新），day=0 是今天 = dates[-1]，逐个日期核对增量
    dates = sorted(trend_map(after).keys())
    after_trend = trend_map(after)
    trend_ok = len(dates) == 7 and all(
        after_trend.get(dates[-1 - day], -1) == base_trend.get(dates[-1 - day], 0) + cnt
        for day, cnt in seed_per_day.items()
    )
    check(
        "百单量级近 7 天趋势逐日正确",
        st == 200 and trend_ok,
        str({dates[-1 - d]: (base_trend.get(dates[-1 - d], 0), after_trend.get(dates[-1 - d]))
             for d in seed_per_day}),
    )
finally:
    mysql_exec("DELETE FROM oms_order WHERE remark = 'e2e-bulk'")

left = mysql_exec("SELECT COUNT(*) FROM oms_order WHERE remark = 'e2e-bulk'")
st, restored = overview()
check(
    "种子订单清理后概览回到基线",
    left.strip() == "0"
    and st == 200
    and int(restored.get("orderTotal") or 0) == base_total
    and decimal_of(restored.get("salesAmount")) == base_amount,
    f"left={left} total={restored.get('orderTotal')} base={base_total}",
)

print("\n" + "=" * 50)
passed = sum(results)
print(f"结果：{passed}/{len(results)} 通过")
raise SystemExit(0 if passed == len(results) else 1)
