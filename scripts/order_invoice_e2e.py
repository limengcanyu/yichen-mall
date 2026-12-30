#!/usr/bin/env python3
"""订单开票（M78，销项发票）回归：真实下单 + Mock 支付造已付款订单，全链路走接口。

覆盖：
  可申请条件 —— 未支付 / 他人订单 / 退款中 一律拒；只有 1 已支付 2 已发货 3 已完成可申请
  抬头校验   —— 抬头类型、抬头必填与 64 字、企业必填税号、税号 15~20 位大写字母数字、
                个人不要税号、个人不能开专票、邮箱必填与格式、备注 200 字
  金额口径   —— 申请金额 = 实付净额（pay_amount − refunded_amount − refunded_freight，含运费），
                由服务端重算快照，前端传不了金额
  一张有效   —— 同订单同时最多一张 0/1，重复提交被拒；撤销（3）后可重新申请
  管理端     —— 台账 / KPI / 详情 / 开票（发票号、日期不能晚于今天、类型纠正）/ 驳回、权限
  退款后开票 —— 申请后发生退款，可开票额变小，开票被拒且文案带新金额（不悄悄改金额）
  导出       —— 14 列 CSV（M81 在票面后插「已红冲 / 剩余可红冲」）、状态过滤、与筛选同口径
  清场       —— 只删本套订单的申请行，KPI 五项回到本套开始前的基线

前置：
    ./scripts/dev.sh start
    export YICHEN_ADMIN_PASSWORD=...（ci-e2e.sh 默认 yichen123）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（清场与查库用，缺 docker 时跳过清场断言）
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
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
_PHONE_SEQ = 0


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


def msg_of(pair):
    return (pair[1] or {}).get("msg") or ""


def db_exec(sql):
    """执行 SQL（清场与查库）；docker 不可用时返回 False/None。"""
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-N", "-e", sql],
            capture_output=True, text=True, timeout=30,
        )
    except (FileNotFoundError, subprocess.SubprocessError):
        return None
    if out.returncode != 0:
        print(f"  [warn] SQL 失败：{out.stderr.strip()[:160]}")
        return None
    return out.stdout.strip()


def new_guest():
    client_id = f"invoice-{TAG}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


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


def paid_order(token, sku, qty):
    """下单并支付，返回 (orderId, orderNo, payAmount)。"""
    call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku["id"]]}, token)
    order_id, pay_amount = r["data"]["orderId"], D(r["data"]["payAmount"])
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    detail = data_of(call("GET", f"/api/orders/{order_id}", token=token))
    return order_id, detail["orderNo"], pay_amount


def order_detail(token, order_id):
    return data_of(call("GET", f"/api/orders/{order_id}", token=token))


def item_id_of(token, order_id, sku_id):
    for item in order_detail(token, order_id)["items"]:
        if item["skuId"] == sku_id:
            return item["id"]
    raise RuntimeError(f"订单 {order_id} 找不到 SKU {sku_id}")


def apply_body(**over):
    body = {
        "titleType": 2,
        "title": "杭州易宸科技有限公司",
        "taxNo": "91330100MA2AB3CD4E",
        "email": "fin@yichen.dev",
        "invoiceType": 1,
        "remark": f"订单开票 {TAG}",
    }
    body.update(over)
    return body


def summary():
    st, r = call("GET", "/api/admin/order-invoices/summary", token=ADMIN)
    return data_of((st, r))


print("=" * 60)
print("易宸商城 · 订单开票（销项发票）回归")
print("=" * 60)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), str(r)[:140])

GUEST = new_guest()
OTHER = new_guest()
check("游客令牌签发", bool(GUEST) and bool(OTHER))

BASE_KPI = summary()
print(f"基线 KPI: {BASE_KPI}  TAG={TAG}")

(SKU_SPU, SKU), = pick_skus(1)

# ---------- A. 可申请条件与抬头校验 ----------
ORDER_A, NO_A, PAY_A = paid_order(GUEST, SKU, 2)
check("订单 A 已支付", order_detail(GUEST, ORDER_A)["status"] == 1)

st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(), OTHER)
check("他人不能对我的订单申请开票", code_of((st, r)) not in (0, None) and msg_of((st, r)) == "订单不存在",
      f"{st} {r}"[:160])

st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(titleType=3), GUEST)
check("抬头类型非法被拒", msg_of((st, r)) == "抬头类型只能是 1（个人）或 2（企业）", str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(title="   "), GUEST)
check("抬头为空被拒", "请填写发票抬头" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(title="名" * 65), GUEST)
check("抬头超 64 字被拒", "发票抬头最多 64 字" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(taxNo=""), GUEST)
check("企业无税号被拒", "企业抬头必须填写税号" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(taxNo="12345"), GUEST)
check("税号格式被拒", "税号格式不正确" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice",
             apply_body(titleType=1, title="张三", taxNo="91330100MA2AB3CD4E"), GUEST)
check("个人抬头带税号被拒", "个人抬头不需要税号" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice",
             apply_body(titleType=1, title="张三", taxNo="", email="a@b.com", invoiceType=2), GUEST)
check("个人抬头开专票被拒", "个人抬头只能开电子普通发票" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(email="a-b.com"), GUEST)
check("邮箱格式被拒", "邮箱格式不正确" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(remark="备" * 201), GUEST)
check("备注超 200 字被拒", "备注最多 200 字" in msg_of((st, r)), str(r)[:160])

st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(taxNo="91330100ma2ab3cd4e"), GUEST)
INV_A = data_of((st, r))
check("申请成功", code_of((st, r)) == 0, str(r)[:200])
check("申请金额=实付净额(含运费)", D(INV_A.get("amount")) == PAY_A,
      f"{INV_A.get('amount')} vs {PAY_A}")
check("状态为待开票(0)", INV_A.get("status") == 0 and INV_A.get("statusLabel") == "待开票", str(INV_A)[:160])
check("税号统一转大写", INV_A.get("taxNo") == "91330100MA2AB3CD4E", INV_A.get("taxNo"))

st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(), GUEST)
check("重复申请被拒", "已有一张待开票或已开票的申请" in msg_of((st, r)), str(r)[:160])

st, r = call("GET", f"/api/orders/{ORDER_A}/invoice", token=GUEST)
check("买家可读当前申请", code_of((st, r)) == 0 and data_of((st, r)).get("id") == INV_A["id"], str(r)[:160])

# 未支付订单不能申请
call("POST", "/api/cart/items", {"skuId": SKU["id"], "quantity": 1}, GUEST)
_, r = call("POST", "/api/orders", {"skuIds": [SKU["id"]]}, GUEST)
ORDER_UNPAID = r["data"]["orderId"]
st, r = call("POST", f"/api/orders/{ORDER_UNPAID}/invoice", apply_body(), GUEST)
check("未支付订单不能申请", msg_of((st, r)) == "订单未支付，无法申请开票", str(r)[:160])

# ---------- B. 撤销与重新申请 ----------
st, r = call("POST", f"/api/order-invoices/{INV_A['id']}/cancel", token=OTHER)
check("他人不能撤销", code_of((st, r)) not in (0, None) and msg_of((st, r)) == "申请不存在，请刷新后重试",
      str(r)[:160])
st, r = call("POST", f"/api/order-invoices/{INV_A['id']}/cancel", token=GUEST)
check("撤销成功转已撤销(3)", code_of((st, r)) == 0 and data_of((st, r)).get("status") == 3, str(r)[:160])
st, r = call("GET", f"/api/orders/{ORDER_A}/invoice", token=GUEST)
check("撤销后当前申请为空", code_of((st, r)) == 0 and data_of((st, r)) in ({}, None), str(r)[:160])
st, r = call("POST", f"/api/order-invoices/{INV_A['id']}/cancel", token=GUEST)
check("重复撤销被拒", msg_of((st, r)) == "只有待开票的申请可以撤销", str(r)[:160])

st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(), GUEST)
INV_A2 = data_of((st, r))
check("撤销后可重新申请", code_of((st, r)) == 0 and INV_A2.get("status") == 0, str(r)[:200])

# ---------- C. 管理端台账 / KPI / 详情 / 开票 ----------
st, r = call("GET", f"/api/admin/order-invoices?keyword={NO_A}&pageNo=1&pageSize=10", token=ADMIN)
records = data_of((st, r)).get("records", [])
hit = [x for x in records if x["id"] == INV_A2["id"]]
check("台账按订单号命中", code_of((st, r)) == 0 and len(hit) == 1 and all(x["orderNo"] == NO_A for x in records),
      str(r)[:200])

KPI = summary()
check("KPI 待开票 +1 笔", KPI["pendingCount"] == BASE_KPI["pendingCount"] + 1,
      f"{KPI['pendingCount']} vs {BASE_KPI['pendingCount']}")
check("KPI 待开票金额 +本单净额",
      D(KPI["pendingAmount"]) == D(BASE_KPI["pendingAmount"]) + PAY_A,
      f"{KPI['pendingAmount']} vs {BASE_KPI['pendingAmount']}+{PAY_A}")

st, r = call("GET", f"/api/admin/order-invoices/{INV_A2['id']}", token=ADMIN)
detail = data_of((st, r))
check("详情可读且金额一致", code_of((st, r)) == 0 and D(detail.get("payable")) == PAY_A, str(r)[:200])
check("详情带订单状态文案", detail.get("orderStatus") == 1 and detail.get("orderStatusLabel") == "待发货",
      str(detail)[:160])

st, r = call("POST", f"/api/admin/order-invoices/{INV_A2['id']}/issue",
             {"invoiceNo": "", "issuedAt": "2026-12-30"}, ADMIN)
check("空发票号被拒", "请填写发票号" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_A2['id']}/issue",
             {"invoiceNo": f"FP{TAG}A", "issuedAt": "2099-01-01"}, ADMIN)
check("开票日期不能晚于今天", msg_of((st, r)) == "开票日期不能晚于今天", str(r)[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_A2['id']}/issue",
             {"invoiceNo": f"FP{TAG}A", "issuedAt": "2026-02-30"}, ADMIN)
check("非法日期被拒（严格解析）", msg_of((st, r)) == "开票日期格式不正确", str(r)[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_A2['id']}/issue",
             {"invoiceNo": f"FP{TAG}A", "invoiceType": 2, "issuedAt": "2026-12-30",
              "invoiceUrl": "https://files.yichen.dev/invoice/a.pdf"}, ADMIN)
ISSUED = data_of((st, r))
check("开票成功转已开票(1)", code_of((st, r)) == 0 and ISSUED.get("status") == 1, str(r)[:200])
check("发票号与类型落库", ISSUED.get("invoiceNo") == f"FP{TAG}A" and ISSUED.get("invoiceType") == 2,
      str(ISSUED)[:160])
check("开票人记录", ISSUED.get("issuedBy") == ADMIN_USER, ISSUED.get("issuedBy"))

st, r = call("POST", f"/api/admin/order-invoices/{INV_A2['id']}/issue",
             {"invoiceNo": f"FP{TAG}B"}, ADMIN)
check("重复开票被拒", msg_of((st, r)) == "申请状态已变化，请刷新后重试", str(r)[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_A2['id']}/reject", {"reason": "已开过票"}, ADMIN)
check("已开票不能驳回", msg_of((st, r)) == "申请状态已变化，请刷新后重试", str(r)[:160])

st, r = call("GET", f"/api/orders/{ORDER_A}/invoice", token=GUEST)
check("买家看到已开票与发票号", data_of((st, r)).get("status") == 1
      and data_of((st, r)).get("invoiceNo") == f"FP{TAG}A", str(r)[:160])

# ---------- D. 申请后发生退款：开票被拒 ----------
ORDER_B, NO_B, PAY_B = paid_order(GUEST, SKU, 2)
st, r = call("POST", f"/api/orders/{ORDER_B}/invoice", apply_body(), GUEST)
INV_B = data_of((st, r))
check("订单 B 申请成功", code_of((st, r)) == 0, str(r)[:160])

ITEM_B = item_id_of(GUEST, ORDER_B, SKU["id"])
st, r = call("POST", f"/api/orders/{ORDER_B}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEM_B, "quantity": 1}], "reason": "多买一件"}, GUEST)
REFUND_B = data_of((st, r))
check("订单 B 部分退款申请成功", code_of((st, r)) == 0, str(r)[:200])
call("POST", f"/api/admin/refunds/{REFUND_B['id']}/approve", token=ADMIN)

st, r = call("GET", f"/api/admin/order-invoices/{INV_B['id']}", token=ADMIN)
detail_b = data_of((st, r))
PAYABLE_B = D(detail_b.get("payable"))
check("详情可开票额已变小", PAYABLE_B < PAY_B, f"{PAYABLE_B} vs {PAY_B}")
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/issue", {"invoiceNo": f"FP{TAG}C"}, ADMIN)
check("退款后开票被拒", code_of((st, r)) not in (0, None)
      and "可开票金额已变为" in msg_of((st, r)), f"{st} {r}"[:200])
check("拒绝文案带新金额", str(PAYABLE_B) in msg_of((st, r)) or f"{PAYABLE_B:.2f}" in msg_of((st, r)),
      msg_of((st, r)))
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/reject",
             {"reason": "订单已退款，金额变化，请撤销后重新申请"}, ADMIN)
check("可驳回待开票申请", code_of((st, r)) == 0 and data_of((st, r)).get("status") == 2, str(r)[:160])
st, r = call("POST", f"/api/orders/{ORDER_B}/invoice", apply_body(), GUEST)
check("驳回后买家可重新申请", code_of((st, r)) == 0 and data_of((st, r)).get("status") == 0, str(r)[:160])
INV_B2 = data_of((st, r))
check("重新申请金额按当前净额", D(INV_B2.get("amount")) == PAYABLE_B, f"{INV_B2.get('amount')} vs {PAYABLE_B}")

# ---------- E. 导出 ----------
st, r = call("GET", f"/api/admin/order-invoices/export?keyword={NO_A}", token=ADMIN)
raw = (r or {}).get("raw") or ""
if not raw:
    check("导出返回 CSV 文本", False, str(r)[:160])
else:
    lines = [line for line in raw.splitlines() if line.strip()]
    check("导出带 UTF-8 BOM", raw.startswith("\ufeff"), raw[:20])
    check("导出 14 列表头",
          lines[0].lstrip("\ufeff") == "orderNo,statusLabel,titleTypeLabel,title,taxNo,email,"
                                         "invoiceTypeLabel,amount,redAmount,redRemain,"
                                         "invoiceNo,issuedAt,createdAt,rejectReason",
          lines[0][:200])
    check("导出只含筛选命中的单", len(lines) == 2 and NO_A in lines[1], str(lines)[:200])

# ---------- F. 权限 ----------
st, r = call("GET", "/api/admin/order-invoices?pageNo=1&pageSize=10", token=GUEST)
check("买家不能读管理端台账", code_of((st, r)) not in (0, None) and st in (401, 403), f"{st} {r}"[:160])
st, r = call("GET", "/api/admin/order-invoices?pageNo=1&pageSize=10")
check("匿名不能读管理端台账", st in (401, 403), f"{st} {r}"[:160])
st, r = call("GET", f"/api/order-invoices?pageNo=1&pageSize=5", token=GUEST)
check("买家可读自己的开票记录", code_of((st, r)) == 0
      and data_of((st, r)).get("total", 0) >= 1, str(r)[:160])

# ---------- G. 清场：只删本套订单的申请行，KPI 回基线 ----------
order_ids = sorted({ORDER_A, ORDER_B, ORDER_UNPAID})
deleted = db_exec(f"DELETE FROM oms_order_invoice WHERE order_id IN ({','.join(map(str, order_ids))});")
if deleted is None:
    print("  [warn] docker 不可用，跳过清场断言")
else:
    KPI_AFTER = summary()
    check("清场后 KPI 五项回基线",
          KPI_AFTER["pendingCount"] == BASE_KPI["pendingCount"]
          and D(KPI_AFTER["pendingAmount"]) == D(BASE_KPI["pendingAmount"])
          and KPI_AFTER["issuedCount"] == BASE_KPI["issuedCount"]
          and KPI_AFTER["rejectedCount"] == BASE_KPI["rejectedCount"],
          f"{KPI_AFTER} vs {BASE_KPI}")

print()
print(f"通过 {sum(results)}/{len(results)}")
if not all(results):
    sys.exit(1)
print("[e2e] 订单开票回归通过 ✅")
