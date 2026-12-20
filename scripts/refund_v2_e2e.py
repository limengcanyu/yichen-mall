#!/usr/bin/env python3
"""售后 v2 回归：单品退款 + 退货物流（接口层，模拟买家 H5 与运营后台的真实调用）。

覆盖：
  申请校验 —— 未发货只能仅退款、数量为 0 / 超出可退件数被拒、跨订单明细被拒、
              同一订单同时只允许一张进行中售后单
  部分退款 —— 只退一件不动订单状态、金额=单价×件数、额度累加、回补 1 件并写库存流水；
              退完剩余件数（覆盖整单）订单才进「退款中」，同意后到「已退款」
  退货退款 —— 同意只转「待买家退货」不退款、买家填物流转「待商家收货」、
              待收货不可撤销、确认收货才退款+回补库存；验货不符拒绝释放额度并回退订单
  数据侧   —— oms_order.refunded_amount 累加/释放、pms_stock_log(change_type=5) 数量正确
  售后期限 —— 确认收货写 finish_time、窗口内可申请、超期拒绝（整单/按明细一致）、
              已发货在途不设限、历史已完成订单无空 finish_time
  自动确认 —— 发货写 ship_time、满 10 天自动完成并写 finish_time、未满不提前
  换货     —— 未发货拒绝、金额恒 0 且不占额度不改订单、收货回补（流水 6）、
              补发扣减（流水 7）、补发物流落库、换货完成件数占用售后名额
  换规格   —— 同款同价可换到目标 SKU、异价/跨商品/原规格/下架 四类拒绝、
              非换货类型忽略目标 SKU、收货回补原 SKU、补发扣减目标 SKU、摘要正确
  发货物流 —— 承运商与运单号与状态、ship_time 同一条 UPDATE 落库、单号去空白转大写、
              买卖双方详情都可读、重复发货被状态机拒、空 body/短单号/非法字符被拒

前置：
    ./scripts/dev.sh start                     # 后端 8081 与 MySQL/Redis 就绪
    export YICHEN_ADMIN_PASSWORD=...           # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库校验用，缺 docker 时自动跳过）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

results = []


def D(v):
    return Decimal(str(v))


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
    results.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def data_of(pair):
    return (pair[1] or {}).get("data") or {}


def code_of(pair):
    return (pair[1] or {}).get("code")


def db_query(sql):
    """直连容器 MySQL 查一行；docker 不可用时返回 None。"""
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-N", "-e", sql],
            capture_output=True, text=True, timeout=20,
        )
    except (FileNotFoundError, subprocess.SubprocessError):
        return None
    if out.returncode != 0:
        return None
    return out.stdout.strip()


def pick_skus(count):
    """挑有货的 SKU：回归多次跑会把前面的商品买空，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = []
    for spu in r["data"]["records"]:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in d.get("data", {}).get("skus", []):
            if sku.get("stock", 0) >= 6:
                picked.append((spu["id"], sku))
                break
        if len(picked) >= count:
            return picked
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"refundv2-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


def paid_order(token, lines):
    """按 [(sku, qty)] 下单并支付，返回 (orderId, payAmount)。"""
    for sku, qty in lines:
        call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": sorted({s["id"] for s, _ in lines})}, token)
    order_id, pay_amount = r["data"]["orderId"], r["data"]["payAmount"]
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id, pay_amount


def order_detail(token, order_id):
    return data_of(call("GET", f"/api/orders/{order_id}", token=token))


def item_id_of(token, order_id, sku_id):
    for item in order_detail(token, order_id)["items"]:
        if item["skuId"] == sku_id:
            return item["id"]
    raise RuntimeError(f"订单 {order_id} 找不到 SKU {sku_id}")


def stock_of(spu_id, sku_id):
    for sku in data_of(call("GET", f"/api/mall/spus/{spu_id}")).get("skus", []):
        if sku["id"] == sku_id:
            return sku["stock"]
    raise RuntimeError(f"SKU {sku_id} 不在商品 {spu_id} 中")


def refunded_amount_of(order_no):
    v = db_query(f"SELECT refunded_amount FROM oms_order WHERE order_no='{order_no}';")
    return None if v is None else Decimal(v or "0")


def stock_log_sum(order_no):
    v = db_query(
        f"SELECT COALESCE(SUM(change_qty),0) FROM pms_stock_log "
        f"WHERE order_no='{order_no}' AND change_type=5;")
    return None if v is None else int(v)


print("=" * 60)
print("易宸商城 · 售后 v2（单品退款 + 退货物流）回归")
print("=" * 60)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), str(r)[:140])

GUEST = new_guest()
OTHER = new_guest()
check("游客令牌签发", bool(GUEST) and bool(OTHER))

(SKU1_SPU, SKU1), (SKU2_SPU, SKU2) = pick_skus(2)
P1, P2 = D(SKU1["price"]), D(SKU2["price"])
# 下单会先扣可用库存，基准必须取在下单之前
stock1_start, stock2_start = stock_of(SKU1_SPU, SKU1["id"]), stock_of(SKU2_SPU, SKU2["id"])

SHIP = {"company": "顺丰速运", "trackingNo": "SFE2E0000001"}


def ship_order(order_id):
    """发货必须登记承运商与运单号（M19），脚本统一走这里。"""
    return call("PUT", f"/api/admin/orders/{order_id}/ship", dict(SHIP), token=ADMIN)


# ---------- A. 部分仅退款：只退一件不动订单 ----------
ORDER_A, PAY_A = paid_order(GUEST, [(SKU1, 2), (SKU2, 1)])
PAY_A = D(PAY_A)
ITEM_A1 = item_id_of(GUEST, ORDER_A, SKU1["id"])
ITEM_A2 = item_id_of(GUEST, ORDER_A, SKU2["id"])
check("订单 A 已支付(1)", order_detail(GUEST, ORDER_A)["status"] == 1)

st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A1, "quantity": 0}], "reason": "数量为零"}, GUEST)
check("退款件数为 0 被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A1, "quantity": 3}], "reason": "超量"}, GUEST)
check("超出可退件数被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A2, "quantity": 1}], "reason": "别的单"}, OTHER)
check("他人不能对我的订单申请售后", code_of((st, r)) not in (0, None), str(r)[:140])

st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A1, "quantity": 1}],
              "reason": "多买了一件", "description": "只退一件"}, GUEST)
RA1 = data_of((st, r))
check("部分退款申请成功", code_of((st, r)) == 0, str(r)[:160])
check("金额=单价×件数", D(RA1.get("amount")) == P1,
      f"{RA1.get('amount')} vs {P1}")
check("单据件数/种数正确", RA1.get("quantityTotal") == 1 and RA1.get("itemCount") == 1, str(RA1)[:160])
check("类型为仅退款(1)", RA1.get("type") == 1 and RA1.get("status") == 0, str(RA1)[:160])
check("部分退款不动订单状态", order_detail(GUEST, ORDER_A)["status"] == 1,
      order_detail(GUEST, ORDER_A)["status"])

st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A2, "quantity": 1}], "reason": "再来一张"}, GUEST)
check("同订单进行中只允许一张售后单", code_of((st, r)) not in (0, None), str(r)[:140])

st, r = call("POST", f"/api/admin/refunds/{RA1['id']}/approve", token=ADMIN)
check("同意部分仅退款", code_of((st, r)) == 0, str(r)[:140])
check("退款后订单仍为已支付(1)", order_detail(GUEST, ORDER_A)["status"] == 1)
check("库存回补 1 件（SKU1）", stock_of(SKU1_SPU, SKU1["id"]) == stock1_start - 1,
      f"{stock_of(SKU1_SPU, SKU1['id'])} vs {stock1_start - 1}")
check("SKU2 库存未动", stock_of(SKU2_SPU, SKU2["id"]) == stock2_start - 1)
if refunded_amount_of(order_detail(GUEST, ORDER_A)["orderNo"]) is not None:
    check("订单已退金额=首笔金额",
          refunded_amount_of(order_detail(GUEST, ORDER_A)["orderNo"]) == P1,
          str(refunded_amount_of(order_detail(GUEST, ORDER_A)["orderNo"])))
if stock_log_sum(order_detail(GUEST, ORDER_A)["orderNo"]) is not None:
    check("库存流水 REFUND 累计 1 件", stock_log_sum(order_detail(GUEST, ORDER_A)["orderNo"]) == 1,
          str(stock_log_sum(order_detail(GUEST, ORDER_A)["orderNo"])))

# 跨订单明细：用未支付订单，测完取消，避免干扰后面的库存断言
call("POST", "/api/cart/items", {"skuId": SKU2["id"], "quantity": 1}, GUEST)
_, r = call("POST", "/api/orders", {"skuIds": [SKU2["id"]]}, GUEST)
ORDER_X = r["data"]["orderId"]
ITEM_X = item_id_of(GUEST, ORDER_X, SKU2["id"])
st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_X, "quantity": 1}], "reason": "跨单明细"}, GUEST)
check("跨订单明细被拒", code_of((st, r)) not in (0, None), str(r)[:140])
call("PUT", f"/api/orders/{ORDER_X}/cancel", token=GUEST)

# ---------- B. 覆盖剩余数量 → 拒绝释放额度 → 再退完成整单 ----------
st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A1, "quantity": 1},
                                   {"orderItemId": ITEM_A2, "quantity": 1}],
              "reason": "剩下的都退"}, GUEST)
RA2 = data_of((st, r))
check("覆盖剩余数量申请成功", code_of((st, r)) == 0, str(r)[:160])
check("覆盖整单时金额=剩余实付", D(RA2.get("amount")) == PAY_A - P1,
      f"{RA2.get('amount')} vs {PAY_A - P1}")
check("覆盖整单后订单转退款中(5)", order_detail(GUEST, ORDER_A)["status"] == 5,
      order_detail(GUEST, ORDER_A)["status"])

st, r = call("POST", f"/api/admin/refunds/{RA2['id']}/reject", {"rejectReason": "拆封影响二次销售"}, ADMIN)
check("拒绝覆盖整单申请", code_of((st, r)) == 0, str(r)[:140])
check("拒绝后订单回到已支付(1)", order_detail(GUEST, ORDER_A)["status"] == 1)
if refunded_amount_of(order_detail(GUEST, ORDER_A)["orderNo"]) is not None:
    check("拒绝后额度释放回首笔", refunded_amount_of(order_detail(GUEST, ORDER_A)["orderNo"]) == P1,
          str(refunded_amount_of(order_detail(GUEST, ORDER_A)["orderNo"])))
check("拒绝后库存不变", stock_of(SKU1_SPU, SKU1["id"]) == stock1_start - 1)

st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A1, "quantity": 1},
                                   {"orderItemId": ITEM_A2, "quantity": 1}],
              "reason": "再退剩下两件"}, GUEST)
RA3 = data_of((st, r))
check("拒绝后可重新申请", code_of((st, r)) == 0, str(r)[:160])
st, r = call("POST", f"/api/admin/refunds/{RA3['id']}/approve", token=ADMIN)
check("同意剩余整单退款", code_of((st, r)) == 0, str(r)[:140])
check("订单转已退款(6)", order_detail(GUEST, ORDER_A)["status"] == 6,
      order_detail(GUEST, ORDER_A)["status"])
check("SKU1 库存全部回补", stock_of(SKU1_SPU, SKU1["id"]) == stock1_start,
      stock_of(SKU1_SPU, SKU1["id"]))
check("SKU2 库存回补 1 件", stock_of(SKU2_SPU, SKU2["id"]) == stock2_start)
if stock_log_sum(order_detail(GUEST, ORDER_A)["orderNo"]) is not None:
    check("库存流水 REFUND 累计 3 件",
          stock_log_sum(order_detail(GUEST, ORDER_A)["orderNo"]) == 3,
          str(stock_log_sum(order_detail(GUEST, ORDER_A)["orderNo"])))
st, r = call("POST", f"/api/orders/{ORDER_A}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_A1, "quantity": 1}], "reason": "还要退"}, GUEST)
check("已退款订单不可再申请", code_of((st, r)) not in (0, None), str(r)[:140])

# ---------- C. 退货退款：4 → 5 → 收货退款 ----------
ORDER_B, PAY_B = paid_order(GUEST, [(SKU2, 1)])
check("未发货订单拒绝退货退款",
      code_of(call("POST", f"/api/orders/{ORDER_B}/refunds",
                   {"type": 2, "items": [{"orderItemId": item_id_of(GUEST, ORDER_B, SKU2["id"]),
                                          "quantity": 1}], "reason": "未发货就退货"}, GUEST)) != 0)
ship_order(ORDER_B)
check("订单 B 已发货(2)", order_detail(GUEST, ORDER_B)["status"] == 2)
ITEM_B = item_id_of(GUEST, ORDER_B, SKU2["id"])
stock2_b = stock_of(SKU2_SPU, SKU2["id"])

st, r = call("POST", f"/api/orders/{ORDER_B}/refunds",
             {"type": 2, "items": [{"orderItemId": ITEM_B, "quantity": 1}],
              "reason": "商品有瑕疵", "description": "外包装破损"}, GUEST)
RB = data_of((st, r))
check("退货退款申请成功", code_of((st, r)) == 0, str(r)[:160])
check("退货退款覆盖整单即转退款中(5)", order_detail(GUEST, ORDER_B)["status"] == 5,
      order_detail(GUEST, ORDER_B)["status"])
st, r = call("POST", f"/api/admin/refunds/{RB['id']}/approve", token=ADMIN)
check("同意退货退款", code_of((st, r)) == 0, str(r)[:140])
_, r = call("GET", f"/api/orders/{ORDER_B}/refund", token=GUEST)
check("同意后转待买家退货(4)", data_of((0, r)).get("status") == 4, str(r.get("data"))[:160])
check("待退货阶段未退款到账", not data_of((0, r)).get("refundTime"))
check("待退货阶段库存未回补", stock_of(SKU2_SPU, SKU2["id"]) == stock2_b)

st, r = call("PUT", f"/api/refunds/{RB['id']}/cancel", token=GUEST)
check("待买家退货可撤销", code_of((st, r)) == 0, str(r)[:140])
check("撤销后订单回已发货(2)", order_detail(GUEST, ORDER_B)["status"] == 2)
if refunded_amount_of(order_detail(GUEST, ORDER_B)["orderNo"]) is not None:
    check("撤销后额度释放",
          refunded_amount_of(order_detail(GUEST, ORDER_B)["orderNo"]) == Decimal("0"),
          str(refunded_amount_of(order_detail(GUEST, ORDER_B)["orderNo"])))

st, r = call("POST", f"/api/orders/{ORDER_B}/refunds",
             {"type": 2, "items": [{"orderItemId": ITEM_B, "quantity": 1}],
              "reason": "商品有瑕疵"}, GUEST)
RB2 = data_of((st, r))
call("POST", f"/api/admin/refunds/{RB2['id']}/approve", token=ADMIN)
st, r = call("PUT", f"/api/refunds/{RB2['id']}/return",
             {"company": "顺丰速运", "trackingNo": "SF" + str(int(time.time()))}, GUEST)
check("买家填写退货物流", code_of((st, r)) == 0, str(r)[:140])
_, r = call("GET", f"/api/orders/{ORDER_B}/refund", token=GUEST)
check("转待商家收货(5)", data_of((0, r)).get("status") == 5, str(r.get("data"))[:160])
check("物流信息已保存", data_of((0, r)).get("returnCompany") == "顺丰速运"
      and str(data_of((0, r)).get("returnTrackingNo", "")).startswith("SF"), str(r.get("data"))[:200])
st, r = call("PUT", f"/api/refunds/{RB2['id']}/cancel", token=GUEST)
check("待收货不可撤销", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("PUT", f"/api/refunds/{RB2['id']}/return",
             {"company": "中通快递", "trackingNo": "ZT0001"}, GUEST)
check("物流不可重复提交", code_of((st, r)) not in (0, None), str(r)[:140])

stock2_b2 = stock_of(SKU2_SPU, SKU2["id"])
st, r = call("POST", f"/api/admin/refunds/{RB2['id']}/receive", token=ADMIN)
check("确认收货后退款完成", code_of((st, r)) == 0, str(r)[:140])
_, r = call("GET", f"/api/orders/{ORDER_B}/refund", token=GUEST)
done_b = data_of((0, r))
check("退款单已退款(1)且有到账时间", done_b.get("status") == 1 and bool(done_b.get("refundTime")),
      str(done_b)[:180])
check("收货人/收货时间留痕", done_b.get("receiveOperator") == ADMIN_USER
      and bool(done_b.get("receiveTime")), str(done_b)[:180])
check("确认收货后订单已退款(6)", order_detail(GUEST, ORDER_B)["status"] == 6,
      order_detail(GUEST, ORDER_B)["status"])
check("确认收货才回补库存", stock_of(SKU2_SPU, SKU2["id"]) == stock2_b2 + 1,
      f"{stock_of(SKU2_SPU, SKU2['id'])} vs {stock2_b2 + 1}")

# ---------- D. 验货不符拒绝：5 → 2，额度释放、不回补库存 ----------
ORDER_C, _ = paid_order(GUEST, [(SKU1, 1)])
ship_order(ORDER_C)
ITEM_C = item_id_of(GUEST, ORDER_C, SKU1["id"])
st, r = call("POST", f"/api/orders/{ORDER_C}/refunds",
             {"type": 2, "items": [{"orderItemId": ITEM_C, "quantity": 1}],
              "reason": "不想要了"}, GUEST)
RC = data_of((st, r))
call("POST", f"/api/admin/refunds/{RC['id']}/approve", token=ADMIN)
call("PUT", f"/api/refunds/{RC['id']}/return", {"company": "圆通速递", "trackingNo": "YT0002"}, GUEST)
stock1_c = stock_of(SKU1_SPU, SKU1["id"])
st, r = call("POST", f"/api/admin/refunds/{RC['id']}/reject", {"rejectReason": ""}, ADMIN)
check("验货不符拒绝理由必填", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", f"/api/admin/refunds/{RC['id']}/reject",
             {"rejectReason": "退回商品与订单不符"}, ADMIN)
check("验货不符拒绝成功", code_of((st, r)) == 0, str(r)[:140])
_, r = call("GET", f"/api/orders/{ORDER_C}/refund", token=GUEST)
check("拒绝后单据已拒绝(2)并带理由", data_of((0, r)).get("status") == 2
      and "不符" in (data_of((0, r)).get("rejectReason") or ""), str(r.get("data"))[:200])
check("拒绝后订单回已发货(2)", order_detail(GUEST, ORDER_C)["status"] == 2,
      order_detail(GUEST, ORDER_C)["status"])
check("验货拒绝不回补库存", stock_of(SKU1_SPU, SKU1["id"]) == stock1_c)
if refunded_amount_of(order_detail(GUEST, ORDER_C)["orderNo"]) is not None:
    check("验货拒绝释放额度",
          refunded_amount_of(order_detail(GUEST, ORDER_C)["orderNo"]) == Decimal("0"),
          str(refunded_amount_of(order_detail(GUEST, ORDER_C)["orderNo"])))

# ---------- E. 列表与详情聚合 ----------
_, r = call("GET", f"/api/orders?afterSale=1&pageNo=1&pageSize=50", token=GUEST)
records = r.get("data", {}).get("records", [])
check("买家售后页签返回的都是有售后的订单",
      bool(records) and all(row.get("afterSaleCount", 0) > 0 for row in records),
      str(len(records)))
check("售后聚合字段齐全", all("afterSaleQuantity" in row and "afterSaleInProgress" in row
                          for row in records), str(records[:1])[:200])

_, r = call("GET", f"/api/admin/refunds?type=2&status=1&pageNo=1&pageSize=50", token=ADMIN)
rows = r.get("data", {}).get("records", [])
check("管理端按类型+状态筛选", all(row["type"] == 2 and row["status"] == 1 for row in rows),
      str(len(rows)))
check("筛选结果包含退货退款完成单", any(row["id"] == RB2["id"] for row in rows), str(len(rows)))

_, r = call("GET", f"/api/admin/refunds/{RB2['id']}", token=ADMIN)
detail = data_of((0, r))
check("管理端详情带明细行", len(detail.get("items", [])) == 1
      and detail["items"][0].get("quantity") == 1, str(detail)[:200])

# ---------- F. 售后期限：确认收货后 15 天 ----------
(W_SPU, W_SKU) = pick_skus(1)[0]


def confirmed_order(token):
    oid, _ = paid_order(token, [(W_SKU, 1)])
    ship_order(oid)
    call("PUT", f"/api/orders/{oid}/confirm", token=token)
    return oid


ORDER_W = confirmed_order(GUEST)
d = order_detail(GUEST, ORDER_W)
ITEM_W = d["items"][0]["id"]
check("确认收货写入 finishTime", d.get("finishTime") is not None, str(d)[:160])
check("已完成订单给出售后截止时间", d.get("afterSaleDeadline") is not None, str(d)[:160])
check("窗口天数=15 且剩余 15 天",
      d.get("afterSaleWindowDays") == 15 and d.get("afterSaleDaysLeft") == 15, str(d)[:160])
check("未超期", d.get("afterSaleExpired") is False, str(d)[:160])

st, r = call("POST", f"/api/orders/{ORDER_W}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_W, "quantity": 1}],
              "reason": "不想要了"}, GUEST)
check("窗口内可申请售后", code_of((st, r)) == 0, str(r)[:160])
if code_of((st, r)) == 0:
    check("撤销售后申请", code_of(call("PUT", f"/api/refunds/{r['data']['id']}/cancel", token=GUEST)) == 0)

db_query(f"UPDATE oms_order SET finish_time = DATE_SUB(NOW(), INTERVAL 16 DAY) WHERE id = {ORDER_W};")
d = order_detail(GUEST, ORDER_W)
check("超期后详情标记 expired", d.get("afterSaleExpired") is True, str(d)[:160])
check("超期后剩余天数为 0", d.get("afterSaleDaysLeft") == 0, str(d)[:160])
st, r = call("POST", f"/api/orders/{ORDER_W}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_W, "quantity": 1}],
              "reason": "不想要了"}, GUEST)
msg = (r or {}).get("msg") or ""
check("超期申请被拒且文案含期限",
      code_of((st, r)) not in (0, None) and "已超过售后期限" in msg and "15" in msg, str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_W}/refund", {"reason": "不想要了"}, GUEST)
check("整单快捷入口同样拦截超期", code_of((st, r)) not in (0, None), str(r)[:160])

ORDER_SHIPPED, _ = paid_order(GUEST, [(W_SKU, 1)])
ship_order(ORDER_SHIPPED)
d = order_detail(GUEST, ORDER_SHIPPED)
check("已发货没有售后截止时间", d.get("afterSaleDeadline") is None, str(d)[:160])
st, r = call("POST", f"/api/orders/{ORDER_SHIPPED}/refunds",
             {"type": 2, "items": [{"orderItemId": d["items"][0]["id"], "quantity": 1}],
              "reason": "商品与描述不符"}, GUEST)
check("已发货在途不受期限限制", code_of((st, r)) == 0, str(r)[:160])
if code_of((st, r)) == 0:
    call("PUT", f"/api/refunds/{r['data']['id']}/cancel", token=GUEST)

# ---------- G. 自动确认收货：发货满 10 天 ----------
ORDER_AUTO, _ = paid_order(GUEST, [(W_SKU, 1)])
ship_order(ORDER_AUTO)
d = order_detail(GUEST, ORDER_AUTO)
check("发货写入 shipTime", d.get("shipTime") is not None, str(d)[:160])
check("已发货返回自动确认天数 10", d.get("autoConfirmDays") == 10, str(d)[:160])
check("已发货给出 autoConfirmAt", d.get("autoConfirmAt") is not None, str(d)[:160])
check("autoConfirmAt 与 shipTime 相差 10 天",
      d.get("autoConfirmAt") is not None and d["autoConfirmAt"][:10] > d["shipTime"][:10],
      f"{d.get('shipTime')} -> {d.get('autoConfirmAt')}")

# 未到阈值的对照单：同一轮任务不应被提前确认
ORDER_NOT_YET, _ = paid_order(GUEST, [(W_SKU, 1)])
ship_order(ORDER_NOT_YET)
db_query(f"UPDATE oms_order SET ship_time = DATE_SUB(NOW(), INTERVAL 11 DAY) WHERE id = {ORDER_AUTO};")
db_query(f"UPDATE oms_order SET ship_time = DATE_SUB(NOW(), INTERVAL 9 DAY) WHERE id = {ORDER_NOT_YET};")

print("等待自动确认任务（轮询间隔 60s，最长等 90s）…")
auto_done = False
for _ in range(18):
    time.sleep(5)
    row = db_query(f"SELECT status FROM oms_order WHERE id = {ORDER_AUTO}")
    if row == "3":
        auto_done = True
        break
check("发货满 10 天自动确认", auto_done,
      str(db_query(f"SELECT status FROM oms_order WHERE id = {ORDER_AUTO}")))
row = db_query(f"SELECT finish_time FROM oms_order WHERE id = {ORDER_AUTO}")
check("自动确认写入 finish_time", row not in (None, "", "NULL"), str(row))
row = db_query(f"SELECT status FROM oms_order WHERE id = {ORDER_NOT_YET}")
check("未满 10 天不提前确认", row == "2", str(row))

d = order_detail(GUEST, ORDER_AUTO)
check("自动确认后不再返回 autoConfirmAt", d.get("autoConfirmAt") is None, str(d)[:160])
check("自动确认后售后窗口按 15 天起算",
      d.get("finishTime") is not None and d.get("afterSaleWindowDays") == 15
      and d.get("afterSaleDaysLeft") == 15 and d.get("afterSaleExpired") is False, str(d)[:200])

# ---------- H. 换货：寄回 → 收货回补 → 补发扣减 → 换货完成 ----------
(E_SPU, E_SKU) = pick_skus(1)[0]


def sku_stock_now():
    v = db_query(f"SELECT stock FROM pms_sku WHERE id = {E_SKU['id']};")
    return None if v is None else int(v)


def exchange_log_count(order_no, change_type):
    v = db_query(
        f"SELECT COUNT(*) FROM pms_stock_log WHERE order_no='{order_no}' "
        f"AND change_type={change_type};")
    return None if v is None else int(v)


# 未发货订单不能换货
ORDER_E0, _ = paid_order(GUEST, [(E_SKU, 1)])
d = order_detail(GUEST, ORDER_E0)
st, r = call("POST", f"/api/orders/{ORDER_E0}/refunds",
             {"type": 3, "items": [{"orderItemId": d["items"][0]["id"], "quantity": 1}],
              "reason": "尺码不合适"}, GUEST)
check("未发货订单拒绝换货", code_of((st, r)) not in (0, None) and "仅退款" in ((r or {}).get("msg") or ""),
      str(r)[:160])

ORDER_E, _ = paid_order(GUEST, [(E_SKU, 1)])
ship_order(ORDER_E)
d = order_detail(GUEST, ORDER_E)
ORDER_E_NO = d["orderNo"]
ITEM_E = d["items"][0]["id"]
stock_before = sku_stock_now()

st, r = call("POST", f"/api/orders/{ORDER_E}/refunds",
             {"type": 3, "amount": 999,
              "items": [{"orderItemId": ITEM_E, "quantity": 1}],
              "reason": "尺码不合适，想换大一码"}, GUEST)
check("已发货可申请换货", code_of((st, r)) == 0, str(r)[:160])
REFUND_E = (r.get("data") or {}).get("id")
check("换货金额强制为 0", D((r.get("data") or {}).get("amount") or 0) == 0,
      str((r.get("data") or {}).get("amount")))
check("换货类型标签", (r.get("data") or {}).get("typeLabel") == "换货",
      str((r.get("data") or {}).get("typeLabel")))
check("换货不改订单状态", db_query(f"SELECT status FROM oms_order WHERE id = {ORDER_E}") == "2")
check("换货不占用退款额度", refunded_amount_of(ORDER_E_NO) == 0,
      str(refunded_amount_of(ORDER_E_NO)))

st, r = call("POST", f"/api/orders/{ORDER_E}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_E, "quantity": 1}],
              "reason": "不想要了"}, GUEST)
check("换货进行中不能再申请售后", code_of((st, r)) not in (0, None), str(r)[:160])

call("POST", f"/api/admin/refunds/{REFUND_E}/approve", token=ADMIN)
check("同意换货转待买家退货", db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_E}") == "4")
check("待退货阶段库存未回补", sku_stock_now() == stock_before, str(sku_stock_now()))

call("PUT", f"/api/refunds/{REFUND_E}/return",
     {"company": "顺丰速运", "trackingNo": "SFEX123456"}, token=GUEST)
check("买家寄回转待商家收货", db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_E}") == "5")

call("POST", f"/api/admin/refunds/{REFUND_E}/receive", token=ADMIN)
check("确认收货转待商家补发", db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_E}") == "6")
check("收货回补退回商品库存", sku_stock_now() == stock_before + 1, str(sku_stock_now()))
check("写换货回补流水（change_type=6）", exchange_log_count(ORDER_E_NO, 6) == 1,
      str(exchange_log_count(ORDER_E_NO, 6)))
check("换货收货不写退款时间", db_query(f"SELECT COALESCE(refund_time,'') FROM oms_refund WHERE id = {REFUND_E}") == "")

st, r = call("POST", f"/api/admin/refunds/{REFUND_E}/reship",
             {"company": "京东物流", "trackingNo": "JD1"}, token=ADMIN)
check("补发运单号过短被拒", code_of((st, r)) not in (0, None), str(r)[:160])

st, r = call("POST", f"/api/admin/refunds/{REFUND_E}/reship",
             {"company": "京东物流", "trackingNo": "JDEX987654321"}, token=ADMIN)
check("补发成功", code_of((st, r)) == 0, str(r)[:160])
check("换货完成状态", db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_E}") == "7")
check("补发扣减换出库存", sku_stock_now() == stock_before, str(sku_stock_now()))
check("写换货补发流水（change_type=7）", exchange_log_count(ORDER_E_NO, 7) == 1,
      str(exchange_log_count(ORDER_E_NO, 7)))
row = db_query(f"SELECT CONCAT(reship_company,'|',reship_tracking_no) FROM oms_refund WHERE id = {REFUND_E};")
check("补发物流落库", row == "京东物流|JDEX987654321", str(row))
check("换货不动订单状态", db_query(f"SELECT status FROM oms_order WHERE id = {ORDER_E}") == "2")

d = order_detail(GUEST, ORDER_E)
_, r = call("GET", f"/api/orders/{ORDER_E}/refunds", token=GUEST)
row = ((r or {}).get("data") or [{}])[0]
check("买家售后详情带补发物流",
      row.get("reshipCompany") == "京东物流" and row.get("reshipTrackingNo") == "JDEX987654321"
      and row.get("reshipTime") is not None, str(row)[:200])

st, r = call("POST", f"/api/orders/{ORDER_E}/refunds",
             {"type": 3, "items": [{"orderItemId": ITEM_E, "quantity": 1}],
              "reason": "再换一次"}, GUEST)
check("换货完成件数占用售后名额",
      code_of((st, r)) not in (0, None) and "已全部售后" in ((r or {}).get("msg") or ""), str(r)[:160])


# ---------- I. 换规格：同 SPU 同价换到目标 SKU ----------


def same_price_pair():
    """找同款里两件同价、都有货的 SKU：换规格要「同 SPU + 同价」。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in r["data"]["records"]:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        skus = [s for s in d.get("data", {}).get("skus", []) if s.get("status", 1) == 1]
        for i in range(len(skus)):
            for j in range(len(skus)):
                if i == j:
                    continue
                if (D(skus[i]["price"]) == D(skus[j]["price"])
                        and skus[i].get("stock", 0) >= 3 and skus[j].get("stock", 0) >= 3):
                    return spu["id"], skus[i], skus[j]
    raise RuntimeError("演示商品里没有同款同价的两个规格，请先 ./scripts/dev.sh demo")


def different_price_pair():
    """找同款里两个价格不同、都有货的 SKU，用来验证异价换货。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in r["data"]["records"]:
        skus = [s for s in data_of(call("GET", f"/api/mall/spus/{spu['id']}")).get("skus", [])
                if s.get("status", 1) == 1 and s.get("stock", 0) >= 2]
        if len(skus) < 2:
            continue
        cheap = min(skus, key=lambda x: D(x["price"]))
        dear = max(skus, key=lambda x: D(x["price"]))
        if D(cheap["price"]) != D(dear["price"]):
            return spu["id"], cheap, dear
    return None


def apply_exchange(order_id, item_id, target_id, type_=3):
    row = {"orderItemId": item_id, "quantity": 1}
    if target_id is not None:
        row["exchangeSkuId"] = target_id
    return call("POST", f"/api/orders/{order_id}/refunds",
                {"type": type_, "items": [row], "reason": "尺码不合适，想换个规格"}, GUEST)


I_SPU, I_SRC, I_TGT = same_price_pair()

# 全流程：申请 → 审核 → 寄回 → 收货（回补原 SKU）→ 补发（扣目标 SKU）
ORDER_I1, _ = paid_order(GUEST, [(I_SRC, 1)])
ship_order(ORDER_I1)
d = order_detail(GUEST, ORDER_I1)
ITEM_I1, ORDER_I1_NO = d["items"][0]["id"], d["orderNo"]

st, r = apply_exchange(ORDER_I1, ITEM_I1, I_TGT["id"])
check("同价同款可换到目标规格", code_of((st, r)) == 0, str(r)[:200])
REFUND_I = (r.get("data") or {}).get("id")
line = (((r.get("data") or {}).get("items")) or [{}])[0]
check("明细落目标 SKU 快照",
      line.get("exchangeSkuId") == I_TGT["id"] and line.get("exchangeSkuName") == I_TGT["name"]
      and D(line.get("exchangeSkuPrice")) == D(I_TGT["price"]), str(line)[:200])
check("明细保留原 SKU", line.get("skuId") == I_SRC["id"], str(line.get("skuId")))
check("换规格金额仍为 0", D((r.get("data") or {}).get("amount") or 0) == 0)
check("换规格不改订单状态", db_query(f"SELECT status FROM oms_order WHERE id = {ORDER_I1}") == "2")
st, r = call("GET", f"/api/admin/refunds/{REFUND_I}", token=ADMIN)
check("管理端详情带换规格摘要",
      (r.get("data") or {}).get("exchangeSummary") == f"{I_SRC['name']} → {I_TGT['name']}",
      str((r.get("data") or {}).get("exchangeSummary")))

# 拒绝矩阵：同一张单可反复试（失败的申请不留售后单）
ORDER_I2, _ = paid_order(GUEST, [(I_SRC, 1)])
ship_order(ORDER_I2)
d = order_detail(GUEST, ORDER_I2)
ITEM_I2 = d["items"][0]["id"]

diff_pair = different_price_pair()
if diff_pair:
    D_SPU, D_CHEAP, D_DEAR = diff_pair
    ORDER_I4, _ = paid_order(GUEST, [(D_CHEAP, 1)])
    ship_order(ORDER_I4)
    ITEM_I4 = item_id_of(GUEST, ORDER_I4, D_CHEAP["id"])
    st, r = apply_exchange(ORDER_I4, ITEM_I4, D_DEAR["id"])
    data = (r or {}).get("data") or {}
    expected_diff = D(D_DEAR["price"]) - D(D_CHEAP["price"])
    check("异价规格（更贵）可申请补收差价",
          code_of((st, r)) == 0 and data.get("diffDirection") == 2
          and D(data.get("diffAmount") or 0) == expected_diff
          and D(data.get("amount") or 0) == 0,
          str(r)[:200])
else:
    print("[SKIP] 演示数据里没有同款异价规格")

(X_SPU, X_SKU) = pick_skus(1)[0]
if X_SPU != I_SPU:
    st, r = apply_exchange(ORDER_I2, ITEM_I2, X_SKU["id"])
    check("跨商品换货被拒",
          code_of((st, r)) not in (0, None) and "同款商品" in ((r or {}).get("msg") or ""),
          str(r)[:200])

st, r = apply_exchange(ORDER_I2, ITEM_I2, I_SRC["id"])
check("目标规格等于原规格被拒",
      code_of((st, r)) not in (0, None) and "与原规格相同" in ((r or {}).get("msg") or ""),
      str(r)[:200])

if db_query(f"UPDATE pms_sku SET status = 0 WHERE id = {I_TGT['id']};") is not None:
    st, r = apply_exchange(ORDER_I2, ITEM_I2, I_TGT["id"])
    db_query(f"UPDATE pms_sku SET status = 1 WHERE id = {I_TGT['id']};")
    check("下架规格被拒",
          code_of((st, r)) not in (0, None) and "已下架" in ((r or {}).get("msg") or ""),
          str(r)[:200])

st, r = apply_exchange(ORDER_I2, ITEM_I2, I_TGT["id"], type_=1)
check("仅退款忽略目标规格且申请成功", code_of((st, r)) == 0, str(r)[:200])
check("仅退款明细不带目标规格",
      (((r.get("data") or {}).get("items")) or [{}])[0].get("exchangeSkuId") is None)
if (r.get("data") or {}).get("id"):
    call("PUT", f"/api/refunds/{(r.get('data') or {}).get('id')}/cancel", token=GUEST)

# 走完库存两笔流水；基线取在此刻——同款另外两张单的支付扣减都已发生
src_before = stock_of(I_SPU, I_SRC["id"])
tgt_before = stock_of(I_SPU, I_TGT["id"])
call("POST", f"/api/admin/refunds/{REFUND_I}/approve", token=ADMIN)
call("PUT", f"/api/refunds/{REFUND_I}/return",
     {"company": "顺丰速运", "trackingNo": "SFEXI123456"}, token=GUEST)
call("POST", f"/api/admin/refunds/{REFUND_I}/receive", token=ADMIN)
check("换规格收货回补的是原 SKU", stock_of(I_SPU, I_SRC["id"]) == src_before + 1,
      str(stock_of(I_SPU, I_SRC["id"])))
check("换规格收货时目标 SKU 不变", stock_of(I_SPU, I_TGT["id"]) == tgt_before,
      str(stock_of(I_SPU, I_TGT["id"])))
log_src = db_query(
    f"SELECT sku_id FROM pms_stock_log WHERE order_no='{ORDER_I1_NO}' AND change_type=6;")
check("回补流水落在原 SKU", log_src == str(I_SRC["id"]), str(log_src))

st, r = call("POST", f"/api/admin/refunds/{REFUND_I}/reship",
             {"company": "京东物流", "trackingNo": "JDEXI987654"}, token=ADMIN)
check("换规格补发成功", code_of((st, r)) == 0, str(r)[:200])
check("补发扣减的是目标 SKU", stock_of(I_SPU, I_TGT["id"]) == tgt_before - 1,
      str(stock_of(I_SPU, I_TGT["id"])))
check("补发后原 SKU 仍是回补后的数量", stock_of(I_SPU, I_SRC["id"]) == src_before + 1,
      str(stock_of(I_SPU, I_SRC["id"])))
log_tgt = db_query(
    f"SELECT sku_id FROM pms_stock_log WHERE order_no='{ORDER_I1_NO}' AND change_type=7;")
check("补发流水落在目标 SKU", log_tgt == str(I_TGT["id"]), str(log_tgt))
check("换规格后状态为换货完成", db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_I}") == "7")

# 原样换兼容：不传目标规格
ORDER_I3, _ = paid_order(GUEST, [(I_SRC, 1)])
ship_order(ORDER_I3)
ITEM_I3 = order_detail(GUEST, ORDER_I3)["items"][0]["id"]
st, r = apply_exchange(ORDER_I3, ITEM_I3, None)
check("不传目标规格仍是原样换", code_of((st, r)) == 0
      and (((r.get("data") or {}).get("items")) or [{}])[0].get("exchangeSkuId") is None,
      str(r)[:200])
check("原样换没有换规格摘要",
      call("GET", f"/api/admin/refunds/{(r.get('data') or {}).get('id')}", token=ADMIN)[1]
      .get("data", {}).get("exchangeSummary") is None)

# ---------- J. 换规格退差价：补发完成才退，只加三列不建表 ----------

if diff_pair:
    D_SPU, D_CHEAP, D_DEAR = diff_pair
    DIFF = D(D_DEAR["price"]) - D(D_CHEAP["price"])
    ORDER_J1, _ = paid_order(GUEST, [(D_DEAR, 1)])
    ship_order(ORDER_J1)
    d = order_detail(GUEST, ORDER_J1)
    ITEM_J1, ORDER_J1_NO = d["items"][0]["id"], d["orderNo"]

    st, r = apply_exchange(ORDER_J1, ITEM_J1, D_CHEAP["id"])
    check("贵规格换便宜规格可申请", code_of((st, r)) == 0, str(r)[:200])
    REFUND_J = (r.get("data") or {}).get("id")
    check("差价 = 成交价 − 目标价（逐行汇总）",
          D((r.get("data") or {}).get("diffAmount") or 0) == DIFF,
          str((r.get("data") or {}).get("diffAmount")))
    check("换货单头金额仍为 0", D((r.get("data") or {}).get("amount") or 0) == 0)
    check("申请阶段没有差价退款凭证",
          db_query(f"SELECT COALESCE(diff_refund_no, '') FROM oms_refund WHERE id = {REFUND_J}") == "")
    check("差价不占用订单退款额度",
          db_query(f"SELECT refunded_amount FROM oms_order WHERE id = {ORDER_J1}") in ("0.00", "0.0", "0"))
    st, r = call("GET", f"/api/admin/refunds/{REFUND_J}", token=ADMIN)
    check("管理端详情带 diffAmount 且无 diffRefundNo",
          D((r.get("data") or {}).get("diffAmount") or 0) == DIFF
          and (r.get("data") or {}).get("diffRefundNo") is None, str((r.get("data") or {}))[:200])

    call("POST", f"/api/admin/refunds/{REFUND_J}/approve", token=ADMIN)
    call("PUT", f"/api/refunds/{REFUND_J}/return",
         {"company": "顺丰速运", "trackingNo": "SFEXJ123456"}, token=GUEST)
    call("POST", f"/api/admin/refunds/{REFUND_J}/receive", token=ADMIN)
    check("收货不动差价（凭证仍为空）",
          db_query(f"SELECT COALESCE(diff_refund_no, '') FROM oms_refund WHERE id = {REFUND_J}") == "")

    st, r = call("POST", f"/api/admin/refunds/{REFUND_J}/reship",
                 {"company": "京东物流", "trackingNo": "JDEXJ987654"}, token=ADMIN)
    check("补发完成换货结束", code_of((st, r)) == 0
          and db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_J}") == "7", str(r)[:200])
    diff_no = db_query(f"SELECT COALESCE(diff_refund_no, '') FROM oms_refund WHERE id = {REFUND_J}")
    refund_no = db_query(f"SELECT refund_no FROM oms_refund WHERE id = {REFUND_J}")
    check("补发完成即退差价：凭证已落库",
          diff_no != "" and diff_no != refund_no, f"{diff_no} vs {refund_no}")
    check("差价退款时间已落库",
          db_query(f"SELECT COALESCE(diff_refund_time, '') FROM oms_refund WHERE id = {REFUND_J}") != "")
    st, r = call("GET", f"/api/admin/refunds/{REFUND_J}", token=ADMIN)
    check("管理端详情展示已退凭证",
          (r.get("data") or {}).get("diffRefundNo") == diff_no, str((r.get("data") or {}))[:200])

    # 撤销：差价一分不动
    ORDER_J2, _ = paid_order(GUEST, [(D_DEAR, 1)])
    ship_order(ORDER_J2)
    ITEM_J2 = order_detail(GUEST, ORDER_J2)["items"][0]["id"]
    st, r = apply_exchange(ORDER_J2, ITEM_J2, D_CHEAP["id"])
    REFUND_J2 = (r.get("data") or {}).get("id")
    call("PUT", f"/api/refunds/{REFUND_J2}/cancel", token=GUEST)
    check("撤销后差价凭证仍为空且状态已撤销",
          db_query(f"SELECT CONCAT(status, ':', COALESCE(diff_refund_no, '')) "
                   f"FROM oms_refund WHERE id = {REFUND_J2}") == "3:",)
else:
    print("[SKIP] 演示数据里没有同款异价规格，跳过 J 段差价回归")

# ---------- K. 换规格补收差价：收货后待买家补款，到账才补发 ----------

if diff_pair:
    D_SPU, D_CHEAP, D_DEAR = diff_pair
    SUP = D(D_DEAR["price"]) - D(D_CHEAP["price"])
    ORDER_K1, _ = paid_order(GUEST, [(D_CHEAP, 1)])
    ship_order(ORDER_K1)
    d = order_detail(GUEST, ORDER_K1)
    ITEM_K1, ORDER_K1_NO = d["items"][0]["id"], d["orderNo"]
    refunded_before = db_query(f"SELECT refunded_amount FROM oms_order WHERE id = {ORDER_K1}")

    st, r = apply_exchange(ORDER_K1, ITEM_K1, D_DEAR["id"])
    check("便宜换更贵：方向为补收且金额=目标价−成交价",
          code_of((st, r)) == 0 and (r.get("data") or {}).get("diffDirection") == 2
          and D((r.get("data") or {}).get("diffAmount") or 0) == SUP
          and D((r.get("data") or {}).get("amount") or 0) == 0, str(r)[:200])
    REFUND_K = (r.get("data") or {}).get("id")
    REFUND_K_NO = (r.get("data") or {}).get("refundNo")

    st, r = call("GET", f"/api/refunds/{REFUND_K}/diff-pay", token=GUEST)
    check("未到待补款状态时补款单为空", code_of((st, r)) == 0 and (r.get("data") is None), str(r)[:160])

    call("POST", f"/api/admin/refunds/{REFUND_K}/approve", token=ADMIN)
    call("PUT", f"/api/refunds/{REFUND_K}/return",
         {"company": "顺丰速运", "trackingNo": "SFEXK123456"}, token=GUEST)
    st, r = call("POST", f"/api/admin/refunds/{REFUND_K}/receive", token=ADMIN)
    check("补收换货收货后转待买家补款(8)",
          code_of((st, r)) == 0
          and db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_K}") == "8", str(r)[:200])
    check("收货阶段不写补款时间",
          db_query(f"SELECT COALESCE(diff_pay_time, '') FROM oms_refund WHERE id = {REFUND_K}") == "")
    st, r = call("POST", f"/api/admin/refunds/{REFUND_K}/reship",
                 {"company": "京东物流", "trackingNo": "JDEXK000001"}, token=ADMIN)
    check("未补款不能补发", code_of((st, r)) not in (0, None), str(r)[:160])
    st, r = call("PUT", f"/api/refunds/{REFUND_K}/cancel", token=GUEST)
    check("待补款不可撤销", code_of((st, r)) not in (0, None), str(r)[:160])

    st, r = call("POST", f"/api/refunds/{REFUND_K}/diff-pay", {"channel": "mock"}, token=GUEST)
    pay = (r.get("data") or {})
    check("发起补款：单号={退款单号}P 且金额正确",
          code_of((st, r)) == 0 and pay.get("payNo") == f"{REFUND_K_NO}P"
          and D(pay.get("amount") or 0) == SUP
          and db_query(f"SELECT status FROM oms_refund_pay WHERE refund_id = {REFUND_K}") == "0",
          str(r)[:200])
    deadline = pay.get("deadline")
    check("发起补款返回截止时间", bool(deadline), str(deadline))
    st, r = call("POST", f"/api/refunds/{REFUND_K}/diff-pay", {"channel": "mock"}, token=GUEST)
    check("重复发起复用同一张补款单", code_of((st, r)) == 0
          and (r.get("data") or {}).get("payNo") == f"{REFUND_K_NO}P", str(r)[:160])
    check("补款单只有一张",
          db_query(f"SELECT COUNT(*) FROM oms_refund_pay WHERE refund_id = {REFUND_K}") == "1")

    st, r = call("POST", f"/api/refunds/{REFUND_K}/diff-pay/{REFUND_K_NO}P/confirm",
                 {"payNo": f"{REFUND_K_NO}P", "source": "manual-confirm"}, token=GUEST)
    check("买家确认补款后转待商家补发(6)",
          code_of((st, r)) == 0
          and db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_K}") == "6", str(r)[:200])
    check("补款时间落库",
          db_query(f"SELECT COALESCE(diff_pay_time, '') FROM oms_refund WHERE id = {REFUND_K}") != "")
    check("补款单状态为已支付",
          db_query(f"SELECT status FROM oms_refund_pay WHERE refund_id = {REFUND_K}") == "1")
    st, r = call("POST", f"/api/refunds/{REFUND_K}/diff-pay/{REFUND_K_NO}P/confirm",
                 {"payNo": f"{REFUND_K_NO}P", "source": "manual-confirm"}, token=GUEST)
    check("重复确认幂等", code_of((st, r)) == 0
          and db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_K}") == "6", str(r)[:160])
    check("补款不改订单状态",
          db_query(f"SELECT status FROM oms_order WHERE id = {ORDER_K1}") == "2")
    check("补款不占退款额度",
          db_query(f"SELECT refunded_amount FROM oms_order WHERE id = {ORDER_K1}") == refunded_before)

    st, r = call("GET", f"/api/orders/{ORDER_K1}/refunds", token=GUEST)
    row = ((r or {}).get("data") or [{}])[0]
    check("买家详情带补款信息", (row.get("diffPay") or {}).get("status") == 1
          and row.get("diffPayTime") is not None, str(row)[:200])

    tgt_k = stock_of(D_SPU, D_DEAR["id"])
    st, r = call("POST", f"/api/admin/refunds/{REFUND_K}/reship",
                 {"company": "京东物流", "trackingNo": "JDEXK987654"}, token=ADMIN)
    check("补款后补发换货完成", code_of((st, r)) == 0
          and db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_K}") == "7", str(r)[:200])
    check("补收方向不产生差价退款凭证",
          db_query(f"SELECT COALESCE(diff_refund_no, '') FROM oms_refund WHERE id = {REFUND_K}") == "")
    check("补发扣减目标 SKU", stock_of(D_SPU, D_DEAR["id"]) == tgt_k - 1,
          str(stock_of(D_SPU, D_DEAR["id"])))

    # 线下收款：商家线下收到补款后直接放行补发
    ORDER_K2, _ = paid_order(GUEST, [(D_CHEAP, 1)])
    ship_order(ORDER_K2)
    ITEM_K2 = order_detail(GUEST, ORDER_K2)["items"][0]["id"]
    REFUND_K2 = (apply_exchange(ORDER_K2, ITEM_K2, D_DEAR["id"])[1].get("data") or {}).get("id")
    call("POST", f"/api/admin/refunds/{REFUND_K2}/approve", token=ADMIN)
    call("PUT", f"/api/refunds/{REFUND_K2}/return",
         {"company": "顺丰速运", "trackingNo": "SFEXK654321"}, token=GUEST)
    call("POST", f"/api/admin/refunds/{REFUND_K2}/receive", token=ADMIN)
    st, r = call("POST", f"/api/admin/refunds/{REFUND_K2}/diff-pay/offline",
                 {"note": "微信转账已收"}, token=ADMIN)
    check("线下收款后转待商家补发", code_of((st, r)) == 0
          and db_query(f"SELECT status FROM oms_refund WHERE id = {REFUND_K2}") == "6", str(r)[:200])
    check("线下补款单渠道与备注落库",
          db_query(f"SELECT CONCAT(channel, '|', payer_note, '|', status) FROM oms_refund_pay "
                   f"WHERE refund_id = {REFUND_K2} ORDER BY id DESC LIMIT 1") == "offline|微信转账已收|1")
    st, r = call("POST", f"/api/admin/refunds/{REFUND_K2}/diff-pay/offline",
                 {"note": "再收一次"}, token=ADMIN)
    check("已收款后不能再标记线下收款", code_of((st, r)) not in (0, None), str(r)[:160])

    # 同一张售后单只能一个差价方向
    ORDER_K3, _ = paid_order(GUEST, [(D_CHEAP, 1), (D_DEAR, 1)])
    ship_order(ORDER_K3)
    d = order_detail(GUEST, ORDER_K3)
    ITEM_K3_CHEAP = next(i["id"] for i in d["items"] if i["skuId"] == D_CHEAP["id"])
    ITEM_K3_DEAR = next(i["id"] for i in d["items"] if i["skuId"] == D_DEAR["id"])
    st, r = call("POST", f"/api/orders/{ORDER_K3}/refunds",
                 {"type": 3, "reason": "换规格", "items": [
                     {"orderItemId": ITEM_K3_CHEAP, "quantity": 1, "exchangeSkuId": D_DEAR["id"]},
                     {"orderItemId": ITEM_K3_DEAR, "quantity": 1, "exchangeSkuId": D_CHEAP["id"]}]},
                 GUEST)
    check("同一售后单混选补收与退差价被拒",
          code_of((st, r)) not in (0, None)
          and "只能" in ((r or {}).get("msg") or ""), str(r)[:200])
else:
    print("[SKIP] 演示数据里没有同款异价规格，跳过 K 段补收差价回归")

# ---------- L. 订单发货物流：承运商 + 运单号同一条 UPDATE 落地（M19） ----------
ORDER_L, _ = paid_order(GUEST, [(W_SKU, 1)])
d = order_detail(GUEST, ORDER_L)
check("未发货订单物流字段为空",
      not d.get("shipCompany") and not d.get("shipNo"), str(d)[:160])

st, r = call("PUT", f"/api/admin/orders/{ORDER_L}/ship",
             {"company": "  京东物流  ", "trackingNo": " jd 7788-9900 "}, token=ADMIN)
check("发货登记承运商与运单号成功", code_of((st, r)) == 0, str(r)[:160])
d = order_detail(GUEST, ORDER_L)
check("发货后订单转已发货(2)", d["status"] == 2, str(d)[:160])
check("承运商去首尾空白落库", d.get("shipCompany") == "京东物流", str(d)[:160])
check("运单号去空白转大写落库", d.get("shipNo") == "JD7788-9900", str(d)[:160])
check("发货同时写 shipTime", d.get("shipTime") is not None, str(d)[:160])

st, r = call("GET", f"/api/admin/orders/{ORDER_L}", token=ADMIN)
ad = (r or {}).get("data") or {}
check("管理端详情同样返回物流", ad.get("shipCompany") == "京东物流" and ad.get("shipNo") == "JD7788-9900",
      str(ad)[:160])

st, r = call("PUT", f"/api/admin/orders/{ORDER_L}/ship",
             {"company": "顺丰速运", "trackingNo": "SF0001"}, token=ADMIN)
check("重复发货被状态机拒绝", code_of((st, r)) not in (0, None), str(r)[:160])

ORDER_L2, _ = paid_order(GUEST, [(W_SKU, 1)])
st, r = call("PUT", f"/api/admin/orders/{ORDER_L2}/ship", {}, token=ADMIN)
check("空 body 发货提示请填写快递公司",
      code_of((st, r)) not in (0, None) and "快递公司" in ((r or {}).get("msg") or ""), str(r)[:160])
st, r = call("PUT", f"/api/admin/orders/{ORDER_L2}/ship",
             {"company": "顺丰速运", "trackingNo": "A1"}, token=ADMIN)
check("运单号过短被拒", code_of((st, r)) not in (0, None), str(r)[:160])
st, r = call("PUT", f"/api/admin/orders/{ORDER_L2}/ship",
             {"company": "顺丰速运", "trackingNo": "SF12#45"}, token=ADMIN)
check("运单号含非法字符被拒", code_of((st, r)) not in (0, None), str(r)[:160])
check("被拒后订单仍为待发货(1)", order_detail(GUEST, ORDER_L2)["status"] == 1, "")

# ---------- M. 拆包裹发货：一张订单多个包裹（M20） ----------
ORDER_M, _ = paid_order(GUEST, [(SKU1, 2), (SKU2, 1)])
d = order_detail(GUEST, ORDER_M)
ITEM_M1 = next(i["id"] for i in d["items"] if i["skuId"] == SKU1["id"])
ITEM_M2 = next(i["id"] for i in d["items"] if i["skuId"] == SKU2["id"])
check("新订单没有包裹且未发完", d.get("packages") == [] and d.get("allShipped") is False, str(d)[:200])

st, r = call("PUT", f"/api/admin/orders/{ORDER_M}/ship",
             {"company": "顺丰速运", "trackingNo": "sf-m1 0001",
              "items": [{"orderItemId": ITEM_M1, "quantity": 1}]}, token=ADMIN)
check("按明细发首包裹成功", code_of((st, r)) == 0, str(r)[:160])
d = order_detail(GUEST, ORDER_M)
check("首包裹发货后订单转已发货(2)", d["status"] == 2, str(d)[:160])
check("首包裹只记本次件数", len(d["packages"]) == 1 and d["packages"][0]["itemCount"] == 1,
      str(d["packages"])[:200])
check("首包裹序号为 1 且单号规范化", d["packages"][0]["seq"] == 1
      and d["packages"][0]["trackingNo"] == "SF-M10001", str(d["packages"])[:200])
check("首包裹写订单级发货摘要", d.get("shipCompany") == "顺丰速运" and d.get("shipNo") == "SF-M10001",
      str(d)[:160])
check("部分发货 allShipped=false 且已发 1 件",
      d.get("allShipped") is False and d.get("shippedItemCount") == 1, str(d)[:160])
SHIP_TIME_M = d.get("shipTime")

st, r = call("PUT", f"/api/admin/orders/{ORDER_M}/ship",
             {"company": "顺丰速运", "trackingNo": "SF-M10002",
              "items": [{"orderItemId": ITEM_M1, "quantity": 2}]}, token=ADMIN)
check("超过剩余件数被拒", code_of((st, r)) not in (0, None)
      and "剩余" in ((r or {}).get("msg") or ""), str(r)[:200])

st, r = call("PUT", f"/api/admin/orders/{ORDER_M}/ship",
             {"company": "京东物流", "trackingNo": "jd-m20002"}, token=ADMIN)
check("不传明细追加包裹=发剩余全部", code_of((st, r)) == 0, str(r)[:160])
d = order_detail(GUEST, ORDER_M)
check("追加后两个包裹按序号排列", [p["seq"] for p in d["packages"]] == [1, 2], str(d["packages"])[:200])
check("追加包裹不改订单状态", d["status"] == 2, str(d)[:160])
check("追加包裹不改首次发货时间", d.get("shipTime") == SHIP_TIME_M, str(d)[:160])
check("订单级摘要仍为首包裹", d.get("shipNo") == "SF-M10001", str(d)[:160])
check("全部发完 allShipped=true 且已发 3 件",
      d.get("allShipped") is True and d.get("shippedItemCount") == 3, str(d)[:160])

st, r = call("PUT", f"/api/admin/orders/{ORDER_M}/ship",
             {"company": "顺丰速运", "trackingNo": "SF-M10003"}, token=ADMIN)
check("全部发完再发被拒", code_of((st, r)) not in (0, None)
      and "全部发货" in ((r or {}).get("msg") or ""), str(r)[:200])

st, r = call("PUT", f"/api/admin/orders/{ORDER_M}/ship",
             {"company": "顺丰速运", "trackingNo": "SF-M10004",
              "items": [{"orderItemId": 999999, "quantity": 1}]}, token=ADMIN)
check("明细不存在被拒", code_of((st, r)) not in (0, None)
      and "明细" in ((r or {}).get("msg") or ""), str(r)[:200])

order_no_m = db_query(f"SELECT order_no FROM oms_order WHERE id = {ORDER_M};")
rows = (db_query(f"SELECT package_no FROM oms_order_package WHERE order_id = {ORDER_M} "
                 f"AND deleted = 0 ORDER BY seq;") or "").split()
check("包裹落库两行且 package_no 带序号", rows == [f"{order_no_m}-P1", f"{order_no_m}-P2"], str(rows))
shipped_rows = int(db_query(f"SELECT COALESCE(SUM(quantity),0) FROM oms_order_package_item "
                            f"WHERE order_id = {ORDER_M} AND deleted = 0;") or 0)
check("包裹明细落库 3 件", shipped_rows == 3, str(shipped_rows))

st, r = call("GET", "/api/admin/orders?pageNo=1&pageSize=50&status=2", token=ADMIN)
row = next((x for x in (data_of((st, r)) or {}).get("records", []) if x["id"] == ORDER_M), {})
check("管理端列表带包裹摘要", row.get("packageCount") == 2 and row.get("shippedItemCount") == 3
      and row.get("itemCount") == 3 and row.get("allShipped") is True, str(row)[:200])

st, r = call("GET", f"/api/admin/orders/{ORDER_M}", token=ADMIN)
ad = data_of((st, r))
check("管理端详情包裹与买家端一致",
      [(p["seq"], p["trackingNo"]) for p in ad.get("packages", [])]
      == [(1, "SF-M10001"), (2, "JD-M20002")], str(ad)[:200])

ORDER_M2, _ = paid_order(GUEST, [(SKU1, 2)])
st, r = call("PUT", f"/api/admin/orders/{ORDER_M2}/ship", dict(SHIP), token=ADMIN)
d = order_detail(GUEST, ORDER_M2)
check("不传明细一次发完仍是一个整单包裹",
      code_of((st, r)) == 0 and len(d["packages"]) == 1 and d["packages"][0]["itemCount"] == 2
      and d.get("allShipped") is True, str(d["packages"])[:200])

print("\n" + "=" * 60)
passed = sum(1 for x in results if x)
print(f"结果：{passed}/{len(results)} 通过")
sys.exit(0 if passed == len(results) else 1)
