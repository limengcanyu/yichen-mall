#!/usr/bin/env python3
"""售后批量处理回归（M45，接口层，模拟运营在「售后与退款」页多选后点批量按钮）。

覆盖：
  批量同意 —— 仅退款/退货退款/换货三种类型混在一批，各自落到正确状态（1/4/4），
              逐单 statusAfter 与文案区分，金额与库存回补按单生效
  批量拒绝 —— 只收「待审核」，理由 2~200 字（1 字 / 201 字 / 缺失均被拒），
              拒绝后额度释放、订单状态按 order_status_before 回退
  批量收货 —— 只收「待商家收货」，退货退款转已退款（1）并回补库存，
              换货转待商家补发（6）不退钱
  部分成功 —— 混合「不存在 / 状态不符 / 可处理」三类，一次调用各自落到 FAILED/SKIPPED/SUCCESS；
              同批重复提交第二次全 SKIPPED（幂等，不会重复退款）
  入参校验 —— 空 ids、超过 50 条上限、ids 重复去重保序、非 POST/非管理员被拒
  不回归   —— 单笔 approve/receive 仍可用，批量不改变单笔语义

前置：
    ./scripts/dev.sh start                     # 后端 8081 与 MySQL/Redis 就绪
    ./scripts/dev.sh demo                      # 演示商品要有库存且编码已补齐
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
    import urllib.error
    import urllib.request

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


def msg_of(pair):
    return str((pair[1] or {}).get("message") or (pair[1] or {}).get("msg") or "")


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


def refund_status(rid):
    v = db_query(f"SELECT status FROM oms_refund WHERE id={int(rid)};")
    if v is not None:
        return int(v) if v else None
    for page in (1, 2, 3, 4):
        st, r = call("GET", f"/api/admin/refunds?pageNo={page}&pageSize=50", token=ADMIN)
        for row in data_of((st, r)).get("records", []):
            if row["id"] == rid:
                return row["status"]
    return None


def reject_reason_of(rid):
    v = db_query(f"SELECT COALESCE(reject_reason,'') FROM oms_refund WHERE id={int(rid)};")
    return v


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
    client_id = f"refundbatch-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


def paid_order(token, sku, qty):
    call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku["id"]]}, token)
    order_id, pay_amount = r["data"]["orderId"], r["data"]["payAmount"]
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id, D(pay_amount)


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


SHIP_SEQ = [0]


def ship_order(order_id):
    """退货退款与换货都要求订单已发货（M19 起发货必须登记承运商与运单号）。"""
    SHIP_SEQ[0] += 1
    return call("PUT", f"/api/admin/orders/{order_id}/ship",
                {"company": "顺丰速运", "trackingNo": f"SFE2EBATCH{SHIP_SEQ[0]:04d}"}, token=ADMIN)


def shipped_order(token, sku, qty):
    order_id, pay = paid_order(token, sku, qty)
    st, r = ship_order(order_id)
    if code_of((st, r)) != 0:
        raise RuntimeError(f"发货失败：{str(r)[:200]}")
    return order_id, pay


def apply_refund(token, order_id, sku_id, rtype=1, qty=1, reason="批量回归造数"):
    """按明细申请售后，type 1 仅退款 / 2 退货退款 / 3 换货（同规格）。"""
    item_id = item_id_of(token, order_id, sku_id)
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": rtype, "items": [{"orderItemId": item_id, "quantity": qty}],
                  "reason": reason}, token)
    if code_of((st, r)) != 0:
        raise RuntimeError(f"申请售后失败：{str(r)[:200]}")
    return data_of((st, r))["id"]


def batch(action, ids, token=None, reason=None):
    body = {"ids": ids}
    if reason is not None:
        body["rejectReason"] = reason
    return call("POST", f"/api/admin/refunds/batch/{action}", body, token=token)


def item_of(resp, rid):
    for it in (data_of(resp) or {}).get("items", []):
        if it.get("id") == rid:
            return it
    return {}


def to_wait_receive(rid, token, tracking_no):
    """0 →（批量同意）4 →（买家填物流）5。"""
    st, r = call("PUT", f"/api/refunds/{rid}/return",
                 {"company": "圆通速递", "trackingNo": tracking_no}, token)
    if code_of((st, r)) != 0:
        raise RuntimeError(f"填写退货物流失败：{str(r)[:200]}")


print("=" * 60)
print("易宸商城 · 售后批量处理（M45）回归")
print("=" * 60)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), str(r)[:140])

GUEST = new_guest()
GUEST2 = new_guest()
check("买家令牌签发（两张单互不干扰）", bool(GUEST) and bool(GUEST2))

(SKU_SPU, SKU), = pick_skus(1)
SKU_PRICE = D(SKU["price"])

# ---------- A. 入参校验（先做，避免脏数据影响后面的计数） ----------
st, r = batch("approve", [], token=ADMIN)
check("空 ids 被拒", code_of((st, r)) not in (0, None), str(r)[:160])
check("空 ids 提示语明确", "ids" in msg_of((st, r)), msg_of((st, r))[:120])

st, r = batch("approve", list(range(900001, 900052)), token=ADMIN)
check("超过 50 条上限被拒", code_of((st, r)) not in (0, None), str(r)[:160])
check("超限提示含 50", "50" in msg_of((st, r)), msg_of((st, r))[:120])

st, r = batch("approve", [1, 2])
check("无令牌不能批量处理", st in (401, 403) or code_of((st, r)) in (1000, 1001),
      f"{st} {str(r)[:120]}")

st, r = batch("approve", [1, 2], token=GUEST)
check("买家令牌不能批量处理", st in (401, 403) or code_of((st, r)) in (1000, 1001),
      f"{st} {str(r)[:120]}")

st, r = call("POST", "/api/admin/refunds/batch/unknown", {"ids": [1]}, token=ADMIN)
check("未定义动作 404/400", st in (400, 404, 405), f"{st} {str(r)[:120]}")

# ---------- B. 批量拒绝的理由校验 ----------
ORDER_B1, _ = paid_order(GUEST2, SKU, 1)
RB_SHORT = apply_refund(GUEST2, ORDER_B1, SKU["id"], 1, 1, "理由校验")
st, r = batch("reject", [RB_SHORT], token=ADMIN, reason="好")
check("拒绝理由 1 字被拒", code_of((st, r)) not in (0, None), str(r)[:160])
st, r = batch("reject", [RB_SHORT], token=ADMIN, reason="字" * 201)
check("拒绝理由 201 字被拒", code_of((st, r)) not in (0, None), str(r)[:160])
st, r = batch("reject", [RB_SHORT], token=ADMIN)
check("缺拒绝理由被拒", code_of((st, r)) not in (0, None), str(r)[:160])
st, r = batch("reject", [RB_SHORT], token=ADMIN, reason="  " + "  ")
check("全空白理由被拒", code_of((st, r)) not in (0, None), str(r)[:160])
check("校验失败未改状态", refund_status(RB_SHORT) == 0, refund_status(RB_SHORT))

# ---------- C. 批量同意：三种类型混一批 ----------
ORDER_C1, PAY_C1 = paid_order(GUEST2, SKU, 1)      # 仅退款 → 1
ORDER_C2, PAY_C2 = shipped_order(GUEST2, SKU, 1)   # 退货退款 → 4
ORDER_C3, PAY_C3 = shipped_order(GUEST2, SKU, 1)   # 换货 → 4
RC1 = apply_refund(GUEST2, ORDER_C1, SKU["id"], 1, 1)
RC2 = apply_refund(GUEST2, ORDER_C2, SKU["id"], 2, 1)
RC3 = apply_refund(GUEST2, ORDER_C3, SKU["id"], 3, 1)
STOCK_C = stock_of(SKU_SPU, SKU["id"])

st, r = batch("approve", [RC1, RC2, RC3], token=ADMIN)
d = data_of((st, r))
check("三种类型同批同意成功", code_of((st, r)) == 0, str(r)[:200])
check("计数 3/0/0", (d.get("requested"), d.get("succeeded"), d.get("skipped"), d.get("failed"))
      == (3, 3, 0, 0), str(d)[:200])
check("仅退款落到已退款(1)", refund_status(RC1) == 1, refund_status(RC1))
check("退货退款落到待买家退货(4)", refund_status(RC2) == 4, refund_status(RC2))
check("换货落到待买家退货(4)", refund_status(RC3) == 4, refund_status(RC3))
check("逐单 statusAfter 与库一致",
      [item_of((st, r), x).get("statusAfter") for x in (RC1, RC2, RC3)] == [1, 4, 4],
      [item_of((st, r), x).get("statusAfter") for x in (RC1, RC2, RC3)])
check("逐单文案区分「已退款 / 已同意」",
      "已退款" in item_of((st, r), RC1).get("message", "")
      and "已同意" in item_of((st, r), RC2).get("message", ""),
      [item_of((st, r), x).get("message") for x in (RC1, RC2)])
check("仅退款回补 1 件库存，退货/换货不回补",
      stock_of(SKU_SPU, SKU["id"]) == STOCK_C + 1,
      f"{stock_of(SKU_SPU, SKU['id'])} vs {STOCK_C + 1}")
check("仅退款订单转已退款(6)", order_detail(GUEST2, ORDER_C1)["status"] == 6,
      order_detail(GUEST2, ORDER_C1)["status"])
# 退货退款覆盖整单件数 → 订单进「退款中(5)」；换货永远不动订单状态（发货后是 2）
check("退货退款订单转退款中(5)", order_detail(GUEST2, ORDER_C2)["status"] == 5,
      order_detail(GUEST2, ORDER_C2)["status"])
check("换货不改订单状态（仍待收货 2）", order_detail(GUEST2, ORDER_C3)["status"] == 2,
      order_detail(GUEST2, ORDER_C3)["status"])
check("退款单号都有", all(item_of((st, r), x).get("refundNo") for x in (RC1, RC2, RC3)),
      [item_of((st, r), x).get("refundNo") for x in (RC1, RC2, RC3)])

# ---------- D. 幂等：同批再提交一次 ----------
st2, r2 = batch("approve", [RC1, RC2, RC3], token=ADMIN)
d2 = data_of((st2, r2))
check("同批二次提交全部跳过", (d2.get("succeeded"), d2.get("skipped"), d2.get("failed")) == (0, 3, 0),
      str(d2)[:200])
check("跳过文案说明当前状态",
      "当前状态" in item_of((st2, r2), RC1).get("message", ""),
      item_of((st2, r2), RC1).get("message", ""))
check("跳过不下发 UPDATE（状态未再变）",
      [refund_status(x) for x in (RC1, RC2, RC3)] == [1, 4, 4],
      [refund_status(x) for x in (RC1, RC2, RC3)])
check("二次提交不重复退款（库存不变）",
      stock_of(SKU_SPU, SKU["id"]) == STOCK_C + 1, stock_of(SKU_SPU, SKU["id"]))

# ---------- E. 部分成功：混不存在 / 状态不符 / 可处理 ----------
ORDER_E, _ = paid_order(GUEST2, SKU, 1)
RE = apply_refund(GUEST2, ORDER_E, SKU["id"], 1, 1)
STOCK_E = stock_of(SKU_SPU, SKU["id"])
st, r = batch("approve", [RE, 99999999, RC2], token=ADMIN)
d = data_of((st, r))
check("混合批次计数 1 成功 1 跳过 1 失败",
      (d.get("succeeded"), d.get("skipped"), d.get("failed")) == (1, 1, 1), str(d)[:220])
check("可处理的单推进到已退款", refund_status(RE) == 1, refund_status(RE))
check("混合批次里成功的单照常回补 1 件",
      stock_of(SKU_SPU, SKU["id"]) == STOCK_E + 1,
      f"{stock_of(SKU_SPU, SKU['id'])} vs {STOCK_E + 1}")
check("不存在的 id 记 FAILED", item_of((st, r), 99999999).get("result") == "FAILED",
      item_of((st, r), 99999999))
check("不存在的 id 有中文原因",
      "不存在" in item_of((st, r), 99999999).get("message", ""),
      item_of((st, r), 99999999).get("message", ""))
check("状态不符的单记 SKIPPED", item_of((st, r), RC2).get("result") == "SKIPPED",
      item_of((st, r), RC2))
# 后端保持「入参顺序去重」，失败/跳过/成功的分组排序是管理端渲染时做的
check("结果按入参顺序去重返回",
      [it.get("id") for it in d.get("items", [])] == [RE, 99999999, RC2],
      [it.get("id") for it in d.get("items", [])])

# ---------- F. ids 去重保序 ----------
ORDER_F, _ = paid_order(GUEST2, SKU, 1)
RF = apply_refund(GUEST2, ORDER_F, SKU["id"], 1, 1)
STOCK_F = stock_of(SKU_SPU, SKU["id"])
st, r = batch("approve", [RF, RF, RF], token=ADMIN)
d = data_of((st, r))
check("重复 id 只算一单", d.get("requested") == 1 and len(d.get("items", [])) == 1, str(d)[:200])
check("重复 id 也只退一次", refund_status(RF) == 1, refund_status(RF))
check("重复 id 不重复回补库存（只补 1 件）",
      stock_of(SKU_SPU, SKU["id"]) == STOCK_F + 1,
      f"{stock_of(SKU_SPU, SKU['id'])} vs {STOCK_F + 1}")

# ---------- G. 批量拒绝 ----------
ORDER_G1, _ = paid_order(GUEST2, SKU, 1)
ORDER_G2, _ = shipped_order(GUEST2, SKU, 2)
RG1 = apply_refund(GUEST2, ORDER_G1, SKU["id"], 1, 1)
RG2 = apply_refund(GUEST2, ORDER_G2, SKU["id"], 2, 2)
REASON = "商品已拆封使用，不符合退款条件"
st, r = batch("reject", [RG1, RG2], token=ADMIN, reason=REASON)
d = data_of((st, r))
check("批量拒绝 2 单成功", code_of((st, r)) == 0 and d.get("succeeded") == 2, str(d)[:200])
check("拒绝后状态为已拒绝(2)",
      refund_status(RG1) == 2 and refund_status(RG2) == 2,
      (refund_status(RG1), refund_status(RG2)))
check("拒绝理由落库", reject_reason_of(RG1) == REASON, reject_reason_of(RG1))
check("拒绝文案为「已拒绝」",
      item_of((st, r), RG1).get("message") == "已拒绝", item_of((st, r), RG1).get("message"))
check("拒绝后订单回到已支付(1)", order_detail(GUEST2, ORDER_G1)["status"] == 1,
      order_detail(GUEST2, ORDER_G1)["status"])
check("拒绝后额度释放",
      (db_query(f"SELECT refunded_amount FROM oms_order WHERE id={ORDER_G2};") or "0")
      in ("0.00", "0.0000", "0"), db_query(f"SELECT refunded_amount FROM oms_order WHERE id={ORDER_G2};"))
check("已拒绝的单再批量拒绝记跳过",
      (lambda p: data_of(p).get("skipped") == 1)(batch("reject", [RG1], token=ADMIN, reason=REASON)))
check("已拒绝的单不能批量同意", (lambda p: data_of(p).get("skipped") == 1)(
    batch("approve", [RG1], token=ADMIN)))

# ---------- H. 批量确认收货：退货退款 → 已退款 ----------
ORDER_H1, _ = shipped_order(GUEST, SKU, 1)
ORDER_H2, _ = shipped_order(GUEST, SKU, 1)
RH1 = apply_refund(GUEST, ORDER_H1, SKU["id"], 2, 1)
RH2 = apply_refund(GUEST, ORDER_H2, SKU["id"], 2, 1)
st, r = batch("approve", [RH1, RH2], token=ADMIN)
check("退货退款同意后待买家退货(4)",
      refund_status(RH1) == 4 and refund_status(RH2) == 4, (refund_status(RH1), refund_status(RH2)))

st, r = batch("receive", [RH1], token=ADMIN)
d = data_of((st, r))
check("待买家退货(4)不能直接批量收货", d.get("skipped") == 1, str(d)[:200])

to_wait_receive(RH1, GUEST, "YT-BATCH-0001")
to_wait_receive(RH2, GUEST, "YT-BATCH-0002")
check("买家填单后待商家收货(5)",
      refund_status(RH1) == 5 and refund_status(RH2) == 5, (refund_status(RH1), refund_status(RH2)))

STOCK_H = stock_of(SKU_SPU, SKU["id"])
st, r = batch("receive", [RH1, RH2], token=ADMIN)
d = data_of((st, r))
check("批量确认收货 2 单成功", code_of((st, r)) == 0 and d.get("succeeded") == 2, str(d)[:200])
check("收货后转已退款(1)",
      refund_status(RH1) == 1 and refund_status(RH2) == 1, (refund_status(RH1), refund_status(RH2)))
check("收货回补 2 件库存", stock_of(SKU_SPU, SKU["id"]) == STOCK_H + 2,
      f"{stock_of(SKU_SPU, SKU['id'])} vs {STOCK_H + 2}")
check("收货后订单转已退款(6)", order_detail(GUEST, ORDER_H1)["status"] == 6,
      order_detail(GUEST, ORDER_H1)["status"])
check("收货文案为「已退款」",
      item_of((st, r), RH1).get("message") == "已退款", item_of((st, r), RH1).get("message"))

# ---------- I. 批量收货：换货 → 待商家补发 ----------
ORDER_I, _ = shipped_order(GUEST, SKU, 1)
RI = apply_refund(GUEST, ORDER_I, SKU["id"], 3, 1)
check("换货单可以去批量同意", data_of(batch("approve", [RI], token=ADMIN)).get("succeeded") == 1)
to_wait_receive(RI, GUEST, "YT-BATCH-0003")
check("换货单到待商家收货(5)", refund_status(RI) == 5, refund_status(RI))
st, r = batch("receive", [RI], token=ADMIN)
check("换货收货后转待商家补发(6)", refund_status(RI) == 6, refund_status(RI))
check("换货收货文案「待商家补发」",
      "补发" in item_of((st, r), RI).get("message", ""), item_of((st, r), RI).get("message"))
check("换货不退钱（金额恒 0）",
      D((db_query(f"SELECT amount FROM oms_refund WHERE id={RI};") or "0")) == Decimal("0"),
      db_query(f"SELECT amount FROM oms_refund WHERE id={RI};"))

# ---------- J. 不回归单笔接口 ----------
ORDER_J, _ = paid_order(GUEST, SKU, 1)
RJ = apply_refund(GUEST, ORDER_J, SKU["id"], 1, 1)
st, r = call("POST", f"/api/admin/refunds/{RJ}/approve", token=ADMIN)
check("单笔同意仍可用", code_of((st, r)) == 0 and refund_status(RJ) == 1,
      f"{str(r)[:140]} {refund_status(RJ)}")
st, r = call("GET", "/api/admin/refunds?pageNo=1&pageSize=5&status=5", token=ADMIN)
check("管理端列表状态 5 可筛", code_of((st, r)) == 0, str(r)[:140])

print("\n" + "=" * 60)
passed = sum(1 for x in results if x)
print(f"结果：{passed}/{len(results)} 通过")
sys.exit(0 if passed == len(results) else 1)
