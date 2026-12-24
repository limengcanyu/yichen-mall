#!/usr/bin/env python3
"""M23 订单中心增强全链路验证（接口层，模拟买家 H5 的订单列表、详情与再来一单）。

覆盖：
  倒计时 —— 待支付订单列表/详情带 payDeadline 与 payRemainSeconds、payDeadline = createdAt + timeoutMinutes、
            支付后不再返回倒计时、timeoutMinutes 口径透出
  搜索   —— 订单号精确/后缀命中、商品名命中、叠加 status 过滤、超长关键词被拒（≤32）、关键词 trim
  再来一单 —— 正常加入并累加、库存置 0 跳过且原因正确、SKU 下架跳过、他人订单被拒、已取消订单也能加
  超时关单 —— SQL 前移 created_at 31 分钟后等 OrderTimeoutTask 关单，订单转已取消且不再返回倒计时

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis 就绪
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（超时关单与下架用例查库校验用，缺 docker 时跳过该组）
"""
import csv
import io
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
TAG = "OC%d" % random.randint(1000, 9999)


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


def raw_get(path, token=None):
    """取原始响应（导出接口看响应头与二进制正文，不能走 call 的 JSON 解包）。"""
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def code(r):
    return r.get("code") if isinstance(r, dict) else None


def data(r):
    return r.get("data") if isinstance(r, dict) else None


def msg(r):
    return (r.get("msg") if isinstance(r, dict) else "") or ""


def dec(v):
    return Decimal(str(v)) if v is not None else Decimal("0")


def db_query(sql):
    """执行 SQL 并返回首行（制表符分隔），连不上容器返回 None。"""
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


def pick_sku(min_price=Decimal("300")):
    """挑演示 SPU（100–199）里库存充足、价格 ≥ min_price 的 SKU。"""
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
                picked = (spu["id"], sku["id"], price, demo, sku.get("name"), sku.get("stock"))
    if not picked:
        raise SystemExit("找不到价格 ≥ ¥%s 且库存充足的演示商品，请先 ./scripts/dev.sh demo" % min_price)
    return picked


def member(nick):
    phone = "139%08d" % random.randint(0, 99999999)
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc12345", "nickname": nick})
    return (data(r) or {}).get("accessToken")


def new_order(token, sku_id, quantity=1):
    """下单：先清空购物车，保证数量可控（下单失败会回滚移除购物项）。"""
    call("DELETE", "/api/cart/clear", token=token)
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
    return r


def cart_quantity(token, sku_id):
    _, r = call("GET", "/api/cart", None, token)
    for line in data(r) or []:
        if line.get("skuId") == sku_id:
            return int(line.get("quantity") or 0)
    return 0


def find_order(token, order_id, status=None, keyword=None):
    params = "pageNo=1&pageSize=50"
    if status is not None:
        params += f"&status={status}"
    if keyword:
        from urllib.parse import quote
        params += "&keyword=" + quote(keyword)
    _, r = call("GET", f"/api/orders?{params}", None, token)
    for row in (data(r) or {}).get("records") or []:
        if row.get("id") == order_id:
            return row
    return None


def parse_time(value):
    return datetime.fromisoformat(value) if value else None


print("=" * 56)
print("易宸商城 · M23 订单中心增强验证（%s）" % TAG)
print("=" * 56)

# ---------- 准备 ----------
_, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data(r) or {}).get("accessToken")
check("管理员登录成功", bool(ADMIN), str(r)[:140])
if not ADMIN:
    sys.exit(1)

SPU_ID, SKU_ID, SKU_PRICE, _, SKU_NAME, SKU_STOCK = pick_sku()
print(f"    演示商品：SPU {SPU_ID} / SKU {SKU_ID} / ¥{SKU_PRICE} / 库存 {SKU_STOCK} / {SKU_NAME}")

A = member("订单中心A")
B = member("订单中心B")
check("会员 A 注册成功", bool(A))
check("会员 B 注册成功", bool(B))

# 待支付单（order1）与已支付单（order2），各 2 件
r = new_order(A, SKU_ID, 2)
ORDER1 = (data(r) or {}).get("orderId")
ORDER1_NO = (data(r) or {}).get("orderNo")
check("下单成功（待支付）", code(r) == 0 and bool(ORDER1), str(r)[:160])
r = new_order(A, SKU_ID, 2)
ORDER2 = (data(r) or {}).get("orderId")
ORDER2_NO = (data(r) or {}).get("orderNo")
check("第二单下单成功", code(r) == 0 and bool(ORDER2), str(r)[:160])
_, r = call("PUT", f"/api/orders/{ORDER2}/pay", None, A)
check("第二单支付成功（转待发货）", code(r) == 0, str(r)[:160])

# ---------- 1. 待付款倒计时 ----------
row = find_order(A, ORDER1)
check("待支付订单在列表里带 payDeadline", bool(row and row.get("payDeadline")), str(row)[:180])
check("待支付订单 payRemainSeconds 在 (0, 1800]",
      bool(row) and 0 < int(row.get("payRemainSeconds") or -1) <= 1800,
      f"remain={row.get('payRemainSeconds') if row else None}")
if row and row.get("payDeadline") and row.get("createdAt"):
    expect = parse_time(row["createdAt"]) + timedelta(minutes=30)
    check("payDeadline = createdAt + 30 分钟（与 timeout-minutes 一致）",
          parse_time(row["payDeadline"]) == expect,
          f"{row['payDeadline']} vs {expect.isoformat()}")

_, r = call("GET", f"/api/orders/{ORDER1}", None, A)
d1 = data(r) or {}
check("详情返回 timeoutMinutes=30", d1.get("timeoutMinutes") == 30, str(d1.get("timeoutMinutes")))
check("详情返回 payDeadline 与 payRemainSeconds",
      bool(d1.get("payDeadline")) and 0 < int(d1.get("payRemainSeconds") or -1) <= 1800,
      f"{d1.get('payDeadline')} / {d1.get('payRemainSeconds')}")

row2 = find_order(A, ORDER2, status=1)
check("已支付订单不再返回倒计时（列表）",
      bool(row2) and row2.get("payDeadline") is None and row2.get("payRemainSeconds") is None,
      str(row2)[:160])
_, r = call("GET", f"/api/orders/{ORDER2}", None, A)
d2 = data(r) or {}
check("已支付订单不再返回倒计时（详情）",
      d2.get("payDeadline") is None and d2.get("payRemainSeconds") is None,
      f"{d2.get('payDeadline')} / {d2.get('payRemainSeconds')}")

# ---------- 2. 订单搜索 ----------
_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&keyword={ORDER1_NO}", None, A)
records = (data(r) or {}).get("records") or []
check("按完整订单号搜索命中唯一订单",
      code(r) == 0 and len(records) == 1 and records[0]["id"] == ORDER1, str(r)[:160])

_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&keyword={ORDER1_NO[-6:]}", None, A)
ids = [x["id"] for x in (data(r) or {}).get("records") or []]
check("按订单号后 6 位搜索命中", ORDER1 in ids, str(ids)[:120])

fragment = SKU_NAME[:2]
from urllib.parse import quote
_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&keyword={quote(fragment)}", None, A)
ids = [x["id"] for x in (data(r) or {}).get("records") or []]
check(f"按商品名片段「{fragment}」搜索命中两单", ORDER1 in ids and ORDER2 in ids, str(ids)[:120])

_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&status=1&keyword={ORDER1_NO}", None, A)
check("关键词与 status 叠加：待支付单号 + status=1 无结果",
      code(r) == 0 and ((data(r) or {}).get("total") or 0) == 0, str(r)[:160])

_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&status=1&keyword={ORDER2_NO}", None, A)
check("关键词与 status 叠加：已支付单号 + status=1 命中 1 条",
      code(r) == 0 and ((data(r) or {}).get("total") or 0) == 1, str(r)[:160])

_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&keyword={quote('  ' + ORDER1_NO + '  ')}", None, A)
check("关键词自动 trim 前后空格",
      code(r) == 0 and ((data(r) or {}).get("total") or 0) == 1, str(r)[:160])

_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&keyword={'x' * 33}", None, A)
check("33 字关键词被拒（≤32 字）", code(r) != 0 and "32" in msg(r), str(r)[:160])

_, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&keyword={quote('不存在的商品ZQ')}", None, A)
check("无关关键词返回 0 条", code(r) == 0 and ((data(r) or {}).get("total") or 0) == 0, str(r)[:160])

# ---------- 2.5 列表下发商品明细（M47-0） ----------
row2 = find_order(A, ORDER2, status=1)
items2 = (row2 or {}).get("items") or []
check("列表下发商品明细：1 行且名称取下单快照",
      len(items2) == 1 and items2[0].get("skuName") == SKU_NAME, str(row2)[:220])
check("明细字段齐全（skuId / spuId / mainImage / quantity / skuPrice）",
      bool(items2) and all(k in items2[0] for k in
                           ("skuId", "spuId", "mainImage", "quantity", "skuPrice")),
      str(items2)[:200])
check("明细 skuId 与下单 SKU 一致",
      bool(items2) and items2[0].get("skuId") == SKU_ID, str(items2)[:160])
check("itemCount 为件数之和（2）、lineCount 为明细行数（1）",
      (row2 or {}).get("itemCount") == 2 and (row2 or {}).get("lineCount") == 1,
      str(row2)[:200])
check("明细条数不超过下发上限 3", len(items2) <= 3, str(len(items2)))
_, r = call("GET", f"/api/orders/{ORDER2}", None, A)
detail2 = (data(r) or {}).get("items") or []
check("列表明细与详情明细条数一致",
      len(items2) == len(detail2) == 1, f"list={len(items2)} detail={len(detail2)}")

# ---------- 2.6 管理端列表同样下发商品明细（M47-1） ----------
_, r = call("GET", f"/api/admin/orders?pageNo=1&pageSize=50&orderNo={ORDER2_NO}", None, ADMIN)
admin_rows = (data(r) or {}).get("records") or []
admin_row = next((x for x in admin_rows if x.get("orderNo") == ORDER2_NO), None) or {}
admin_items = admin_row.get("items") or []
check("管理端列表下发商品明细且名称对齐详情",
      len(admin_items) == 1 and admin_items[0].get("skuName") == SKU_NAME, str(admin_row)[:220])
check("管理端 itemCount / lineCount 与买家列表同口径",
      admin_row.get("itemCount") == (row2 or {}).get("itemCount") == 2
      and admin_row.get("lineCount") == (row2 or {}).get("lineCount") == 1,
      str(admin_row)[:200])
check("管理端包裹进度字段未被子明细改写",
      admin_row.get("packageCount") is not None and "shippedItemCount" in admin_row
      and "allShipped" in admin_row,
      str(admin_row)[:200])

# ---------- 3. 再来一单 ----------
call("DELETE", "/api/cart/clear", token=A)
_, r = call("POST", f"/api/orders/{ORDER2}/reorder", None, A)
res = data(r) or {}
check("再来一单（已支付单）加入 1 个 SKU / 2 件",
      code(r) == 0 and res.get("added") == 1 and res.get("addedQty") == 2 and not res.get("skipped"),
      str(r)[:180])
check("购物车里数量为 2", cart_quantity(A, SKU_ID) == 2, str(cart_quantity(A, SKU_ID)))

_, r = call("POST", f"/api/orders/{ORDER2}/reorder", None, A)
check("重复再来一单按件累加（4 件）", code(r) == 0 and cart_quantity(A, SKU_ID) == 4,
      str(cart_quantity(A, SKU_ID)))

# 库存不足：后台把可售库存置 0，reorder 应跳过并给原因，然后恢复
_, r = call("PUT", f"/api/admin/skus/{SKU_ID}/stock", {"mode": "SET", "value": 0}, ADMIN)
check("后台把可售库存置 0", code(r) == 0, str(r)[:160])
call("DELETE", "/api/cart/clear", token=A)
_, r = call("POST", f"/api/orders/{ORDER2}/reorder", None, A)
res = data(r) or {}
skipped = res.get("skipped") or []
check("库存不足时再来一单跳过并说明原因",
      code(r) == 0 and res.get("added") == 0
      and len(skipped) == 1 and skipped[0].get("reason") == "库存不足",
      str(r)[:180])
check("库存不足时购物车未写入", cart_quantity(A, SKU_ID) == 0, str(cart_quantity(A, SKU_ID)))
_, r = call("PUT", f"/api/admin/skus/{SKU_ID}/stock", {"mode": "SET", "value": SKU_STOCK}, ADMIN)
check("恢复可售库存", code(r) == 0, str(r)[:160])

# SKU 下架：直接改库（管理端只有 SPU 上下架），reorder 应跳过
offline_row = db_query(f"UPDATE yichen_mall.pms_sku SET status=0 WHERE id={SKU_ID};")
if offline_row is None:
    print("[SKIP] 未连上 MySQL 容器，跳过 SKU 下架用例")
else:
    call("DELETE", "/api/cart/clear", token=A)
    _, r = call("POST", f"/api/orders/{ORDER2}/reorder", None, A)
    res = data(r) or {}
    skipped = res.get("skipped") or []
    check("SKU 下架时再来一单跳过并说明「商品已下架」",
          code(r) == 0 and res.get("added") == 0
          and len(skipped) == 1 and skipped[0].get("reason") == "商品已下架",
          str(r)[:180])
    db_query(f"UPDATE yichen_mall.pms_sku SET status=1 WHERE id={SKU_ID};")
    _, r = call("GET", f"/api/mall/spus/{SPU_ID}")
    online = any(s["id"] == SKU_ID for s in (data(r) or {}).get("skus") or [])
    check("恢复 SKU 上下架状态", online, str(r)[:120])

# 他人订单：B 不能对 A 的订单再来一单
_, r = call("POST", f"/api/orders/{ORDER2}/reorder", None, B)
check("他人订单再来一单被拒", code(r) != 0, str(r)[:160])

# 已取消订单也可以再来一单
r = new_order(A, SKU_ID, 1)
ORDER3 = (data(r) or {}).get("orderId")
_, r = call("PUT", f"/api/orders/{ORDER3}/cancel", None, A)
check("第三单创建并取消", code(r) == 0, str(r)[:160])
call("DELETE", "/api/cart/clear", token=A)
_, r = call("POST", f"/api/orders/{ORDER3}/reorder", None, A)
res = data(r) or {}
check("已取消订单也能再来一单", code(r) == 0 and res.get("addedQty") == 1, str(r)[:180])

# ---------- 4. 超时关单 ----------
moved = db_query(f"UPDATE yichen_mall.oms_order SET created_at = NOW() - INTERVAL 31 MINUTE "
                 f"WHERE id={ORDER1} AND status=0;")
if moved is None:
    print("[SKIP] 未连上 MySQL 容器，跳过超时关单用例")
else:
    canceled = False
    for _ in range(80):
        status_row = db_query(f"SELECT status FROM yichen_mall.oms_order WHERE id={ORDER1};")
        if status_row == "4":
            canceled = True
            break
        time.sleep(1)
    check("下单时间前移 31 分钟后 OrderTimeoutTask 自动关单（status=4）", canceled, str(status_row))
    _, r = call("GET", f"/api/orders/{ORDER1}", None, A)
    d = data(r) or {}
    check("超时关闭的订单状态为 4 且不再返回倒计时",
          d.get("status") == 4 and d.get("payRemainSeconds") is None and d.get("payDeadline") is None,
          f"status={d.get('status')} remain={d.get('payRemainSeconds')}")
    _, r = call("GET", f"/api/orders?pageNo=1&pageSize=50&keyword={ORDER1_NO}", None, A)
    records = (data(r) or {}).get("records") or []
    check("关闭后仍可按订单号搜到，且列表无倒计时",
          len(records) == 1 and records[0]["status"] == 4 and records[0].get("payRemainSeconds") is None,
          str(records)[:180])

# ---------- 6. 导出订单流水（M52） ----------
print("\n--- 6. 导出订单流水（M52）---")

st, _, body = raw_get("/api/admin/orders/export")
check("未登录导出被拒（401）", st == 401, st)

st, headers, body = raw_get("/api/admin/orders/export", ADMIN)
ctype = headers.get("Content-Type", "")
disp = headers.get("Content-Disposition", "")
check("导出返回 200 + text/csv", st == 200 and ctype.startswith("text/csv"), f"{st} {ctype}")
check("Content-Disposition 带 orders-*.csv",
      "attachment" in disp and "orders-" in disp and disp.endswith('.csv"'), disp)
check("正文以 UTF-8 BOM 开头", body[:3] == b"\xef\xbb\xbf", body[:6])

lines = body.decode("utf-8-sig").splitlines()
expected_headers = ("orderNo,status,statusLabel,userId,totalAmount,promotionAmount,couponAmount,"
                    "pointsUsed,pointsAmount,freightAmount,payAmount,refundedAmount,"
                    "createdAt,payTime,shipTime,shipCompany,shipNo")
check("表头 17 列与设计一致", lines[0] == expected_headers, lines[0][:120])

db_total = db_query("SELECT COUNT(*) FROM yichen_mall.oms_order WHERE deleted = 0 AND tenant_id = 0;")
check("行数与库内订单数一致", db_total is not None and str(len(lines) - 1) == db_total,
      f"导出 {len(lines) - 1} 行 / 库内 {db_total}")
check("金额列都是两位小数",
      all(len(r.split(",")[10].split(".")[-1]) == 2 for r in lines[1:] if len(r.split(",")) > 11),
      lines[1][:120] if len(lines) > 1 else "空表")

st, _, body = raw_get("/api/admin/orders/export?status=1", ADMIN)
rows = body.decode("utf-8-sig").splitlines()[1:]
check("status=1 过滤后每行都是待发货且 statusLabel 一致",
      bool(rows) and all(r.split(",")[1] == "1" and r.split(",")[2] == "待发货" for r in rows),
      len(rows))

st, _, body = raw_get("/api/admin/orders/export?from=2026-12-31&to=2026-12-01", ADMIN)
check("起止日期倒挂被拒", json.loads(body.decode()).get("msg") == "开始日期不能晚于结束日期",
      body[:100])
st, _, body = raw_get("/api/admin/orders/export?status=9", ADMIN)
check("非法订单状态被拒", "非法订单状态" in json.loads(body.decode()).get("msg", ""), body[:100])

# ---------- 7. 导出订单明细（M53） ----------
print("\n--- 7. 导出订单明细（M53）---")

st, _, body = raw_get("/api/admin/orders/items/export")
check("明细导出未登录被拒（401）", st == 401, st)

st, headers, body = raw_get("/api/admin/orders/items/export", ADMIN)
ctype = headers.get("Content-Type", "")
disp = headers.get("Content-Disposition", "")
check("明细导出返回 200 + text/csv", st == 200 and ctype.startswith("text/csv"), f"{st} {ctype}")
check("Content-Disposition 带 order-items-*.csv",
      "attachment" in disp and "order-items-" in disp and disp.endswith('.csv"'), disp)
check("明细正文以 UTF-8 BOM 开头", body[:3] == b"\xef\xbb\xbf", body[:6])

reader = list(csv.reader(io.StringIO(body.decode("utf-8-sig"))))
header, item_rows = reader[0], reader[1:]
expected_item_headers = ["orderNo", "status", "statusLabel", "userId", "createdAt", "payTime",
                         "skuNo", "spuId", "spuName", "skuId", "skuName", "quantity", "skuPrice",
                         "originPrice", "flashSaleName", "lineAmount", "refundedQuantity",
                         "orderPayAmount", "orderRefundedAmount"]
check("明细表头 19 列与设计一致", header == expected_item_headers, ",".join(header)[:150])

db_items = db_query("SELECT COUNT(*) FROM yichen_mall.oms_order_item i "
                    "JOIN yichen_mall.oms_order o ON o.id = i.order_id "
                    "WHERE i.deleted = 0 AND o.deleted = 0 AND o.tenant_id = 0;")
check("明细行数与库内明细数一致",
      db_items is not None and str(len(item_rows)) == db_items,
      f"导出 {len(item_rows)} 行 / 库内 {db_items}")

seen, adjacent, prev = set(), True, None
for r in item_rows:
    no = r[0]
    if prev is not None and no != prev:
        if no in seen:
            adjacent = False
            break
        seen.add(prev)
    prev = no
check("同一订单的明细行连续（不交错）",
      adjacent and bool(item_rows),
      f"{len(item_rows)} 行 / {len({r[0] for r in item_rows})} 单")

check("lineAmount = skuPrice × quantity（前 20 行）",
      bool(item_rows) and all(
          abs(float(r[12]) * int(r[11]) - float(r[15])) < 0.005 for r in item_rows[:20]),
      item_rows[0][11:16] if item_rows else "空表")

st, _, body = raw_get("/api/admin/orders/items/export?status=1", ADMIN)
rows1 = list(csv.reader(io.StringIO(body.decode("utf-8-sig"))))[1:]
check("明细 status=1 过滤后每行待发货且 statusLabel 一致",
      bool(rows1) and all(r[1] == "1" and r[2] == "待发货" for r in rows1), len(rows1))

# 退款件数只算已完成（status=1）的售后单：拿库里一条真实退款明细对账
ref_item = db_query("SELECT ri.order_item_id FROM yichen_mall.oms_refund_item ri "
                    "JOIN yichen_mall.oms_refund rf ON rf.id = ri.refund_id "
                    "AND rf.deleted = 0 AND rf.status = 1 "
                    "WHERE ri.deleted = 0 ORDER BY ri.id LIMIT 1;")
if ref_item:
    oi_id = ref_item.split("\t")[0]
    owner = db_query(f"SELECT o.order_no, i.sku_id FROM yichen_mall.oms_order_item i "
                     f"JOIN yichen_mall.oms_order o ON o.id = i.order_id WHERE i.id = {oi_id};")
    qty = db_query(f"SELECT COALESCE(SUM(ri.quantity), 0) FROM yichen_mall.oms_refund_item ri "
                   f"JOIN yichen_mall.oms_refund rf ON rf.id = ri.refund_id "
                   f"AND rf.deleted = 0 AND rf.status = 1 "
                   f"WHERE ri.deleted = 0 AND ri.order_item_id = {oi_id};")
    if owner and qty is not None:
        order_no, sku_id = owner.split("\t", 1)
        hit = [r for r in item_rows if r[0] == order_no and r[9] == sku_id]
        check("退款件数只算已完成售后单（与库内对账）",
              bool(hit) and hit[0][16] == qty,
              f"{order_no}/{sku_id} 导出 {hit[0][16] if hit else '-'} / 库内 {qty}")
    else:
        check("退款件数只算已完成售后单（与库内对账）", False, "查库失败")
else:
    print("  · 跳过退款件数对账（库里没有已完成售后单）")

st, _, body = raw_get("/api/admin/orders/items/export?from=2026-12-31&to=2026-12-01", ADMIN)
check("明细导出起止日期倒挂被拒",
      json.loads(body.decode()).get("msg") == "开始日期不能晚于结束日期", body[:100])
st, _, body = raw_get("/api/admin/orders/items/export?status=9", ADMIN)
check("明细导出非法订单状态被拒",
      "非法订单状态" in json.loads(body.decode()).get("msg", ""), body[:100])

total = len(RESULTS)
passed = sum(RESULTS)
print()
print(f"结果：{passed}/{total} 通过")
if passed != total:
    print("存在失败用例 ❌")
    sys.exit(1)
print("M23 订单中心增强全链路通过 ✅")
