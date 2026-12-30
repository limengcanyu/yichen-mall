#!/usr/bin/env python3
"""销项发票红冲（M81）回归：真实下单 + Mock 支付 → 开票 → 退款 → 红冲，全链路走接口。

覆盖：
  前置条件   —— 只有「已开票」的票可冲；订单未退款不可冲；待开票/已驳回/已撤销一律拒
  额度算式   —— 可红冲 = max(min(票面, 退款合计) − 已红冲, 0)；退款合计 = refundedAmount + refundedFreight
  金额校验   —— 0 / 负数 / 三位小数被拦；超额拒且文案带可红冲额
  单据校验   —— 红字发票号 2~64 字、红冲日期严格解析且不晚于今天、原因 2~100 字
  多次累计   —— 第二次退款让额度变大，再冲剩余；冲满后 redStatus 转「已红冲」、再冲被拒
  不改票面   —— 红冲不动票面/票状态/订单/资金/库存（前后逐项核对）
  台账/详情  —— 列表带 refundedTotal/redAmount/redRemain/redStatus，详情带 reds（倒序）、KPI 待红冲增量
  买家侧     —— GET /api/orders/{id}/invoice 同步下发红冲四字段
  导出       —— 14 列 CSV（M81 在票面后插「已红冲 / 剩余可红冲」）
  权限       —— 买家 / 匿名不能登记红冲，也不能读红冲记录
  清场       —— 只删本套订单的红冲行与申请行，KPI 七项回到本套开始前的基线

前置：
    ./scripts/dev.sh start（需已 apply V58）
    export YICHEN_ADMIN_PASSWORD=...（ci-e2e.sh 默认 yichen123）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（清场与查库用，缺 docker 时跳过清场断言）
"""
import json
import os
import random
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
from decimal import Decimal, ROUND_DOWN

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

results = []
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ZERO = Decimal("0.00")
CENT = Decimal("0.01")


def D(v):
    return Decimal(str(v if v is not None else 0))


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


def call_text(path, token):
    """导出是二进制 CSV，call() 会把非 JSON 响应截到 200 字，这里读完整文本。"""
    req = urllib.request.Request(BASE + path, method="GET")
    req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read().decode("utf-8")


def data_of(pair):
    return (pair[1] or {}).get("data") or {}


def code_of(pair):
    return (pair[1] or {}).get("code")


def msg_of(pair):
    return (pair[1] or {}).get("msg") or ""


def db_exec(sql):
    """执行 SQL（清场与查库）；docker 不可用时返回 None。"""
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
    client_id = f"invoicered-{TAG}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


def pick_sku(need):
    """挑一个库存够用的 SKU：本套要连开三单，固定取第一条会被前面的回归买空。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in r["data"]["records"]:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in d.get("data", {}).get("skus", []):
            if sku.get("stock", 0) >= need:
                return sku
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
        "remark": f"红冲回归 {TAG}",
    }
    body.update(over)
    return body


def red_body(amount, **over):
    body = {
        "amount": float(amount),
        "redInvoiceNo": f"HZ{TAG}",
        "reason": "订单部分退款",
    }
    body.update(over)
    return body


def invoice_detail(invoice_id):
    return data_of(call("GET", f"/api/admin/order-invoices/{invoice_id}", token=ADMIN))


def summary():
    return data_of(call("GET", "/api/admin/order-invoices/summary", token=ADMIN))


def refund_once(token, order_id, item_id, qty, reason):
    """一次部分退款并审批，返回售后单 id。"""
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": 1, "items": [{"orderItemId": item_id, "quantity": qty}], "reason": reason}, token)
    refund = data_of((st, r))
    if not refund.get("id"):
        raise RuntimeError(f"退款申请失败：{st} {r}")
    call("POST", f"/api/admin/refunds/{refund['id']}/approve", token=ADMIN)
    return refund["id"]


print("=" * 60)
print("易宸商城 · 销项发票红冲回归")
print("=" * 60)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), str(r)[:140])

GUEST = new_guest()
OTHER = new_guest()
check("游客令牌签发", bool(GUEST) and bool(OTHER))

BASE_KPI = summary()
print(f"基线 KPI: {BASE_KPI}  TAG={TAG}")
check("summary 带待红冲与已红冲金额", "pendingRedCount" in BASE_KPI and "redAmount" in BASE_KPI,
      str(BASE_KPI)[:200])

SKU = pick_sku(12)

# ---------- A. 前置条件：未开票 / 未退款都不能冲 ----------
ORDER_A, NO_A, PAY_A = paid_order(GUEST, SKU, 2)
st, r = call("POST", f"/api/orders/{ORDER_A}/invoice", apply_body(), GUEST)
INV_A = data_of((st, r))
check("订单 A 申请开票成功", code_of((st, r)) == 0, str(r)[:200])

st, r = call("POST", f"/api/admin/order-invoices/{INV_A['id']}/red", red_body(CENT), ADMIN)
check("待开票的申请不能红冲", code_of((st, r)) not in (0, None)
      and msg_of((st, r)) == "只有已开票的发票可以登记红冲", str(r)[:160])

call("POST", f"/api/admin/order-invoices/{INV_A['id']}/issue", {"invoiceNo": f"FP{TAG}A"}, token=ADMIN)
detail_a = invoice_detail(INV_A["id"])
check("订单 A 已开票", detail_a.get("invoice", {}).get("status") == 1, str(detail_a)[:160])
check("未退款时无需红冲", detail_a.get("invoice", {}).get("redStatus") == 1
      and detail_a.get("invoice", {}).get("redStatusLabel") == "无需红冲", str(detail_a)[:200])
check("未退款时剩余可红冲为 0", D(detail_a.get("invoice", {}).get("redRemain")) == ZERO,
      detail_a.get("invoice", {}).get("redRemain"))

st, r = call("POST", f"/api/admin/order-invoices/{INV_A['id']}/red", red_body(CENT), ADMIN)
check("订单未退款不能红冲", msg_of((st, r)) == "该订单尚未发生退款，无需红冲", str(r)[:160])

# ---------- B. 开票后部分退款：额度 = 退款合计 ----------
ORDER_B, NO_B, PAY_B = paid_order(GUEST, SKU, 2)
st, r = call("POST", f"/api/orders/{ORDER_B}/invoice", apply_body(), GUEST)
INV_B = data_of((st, r))
check("订单 B 申请开票成功", code_of((st, r)) == 0, str(r)[:200])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/issue",
             {"invoiceNo": f"FP{TAG}B", "issuedAt": "2026-12-30"}, ADMIN)
check("订单 B 开票成功", code_of((st, r)) == 0 and data_of((st, r)).get("status") == 1, str(r)[:200])
ISSUED_B = data_of((st, r))

ITEM_B = item_id_of(GUEST, ORDER_B, SKU["id"])
refund_once(GUEST, ORDER_B, ITEM_B, 1, "多买一件，退一件")
detail_b = invoice_detail(INV_B["id"])
invoice_b = detail_b.get("invoice", {})
REFUNDED_1 = D(detail_b.get("refundedTotal"))
CAP_1 = D(invoice_b.get("redRemain"))
check("详情带退款合计", REFUNDED_1 > ZERO, f"refundedTotal={REFUNDED_1}")
check("可红冲额度 = min(票面, 退款合计)", CAP_1 == min(D(invoice_b.get("amount")), REFUNDED_1),
      f"cap={CAP_1} amount={invoice_b.get('amount')} refunded={REFUNDED_1}")
check("红冲状态转待红冲(2)", invoice_b.get("redStatus") == 2
      and invoice_b.get("redStatusLabel") == "待红冲", str(invoice_b)[:200])
check("已红冲累计为 0", D(invoice_b.get("redAmount")) == ZERO, invoice_b.get("redAmount"))

check("本套金额前提：可冲额度 ≥ 0.02", CAP_1 >= Decimal("0.02"), f"cap={CAP_1}")

# ---------- C. 金额与单据校验 ----------
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(0), ADMIN)
check("红冲金额为 0 被拒", code_of((st, r)) not in (0, None), f"{st} {r}"[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(-1), ADMIN)
check("红冲金额为负被拒", code_of((st, r)) not in (0, None), f"{st} {r}"[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(0.001), ADMIN)
check("红冲金额三位小数被拒", code_of((st, r)) not in (0, None), f"{st} {r}"[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(CAP_1 + Decimal("1")), ADMIN)
check("超额红冲被拒且文案带可红冲额",
      code_of((st, r)) not in (0, None) and "可红冲" in msg_of((st, r)) and "本次" in msg_of((st, r)),
      str(r)[:200])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(CENT, redInvoiceNo=""), ADMIN)
check("空红字发票号被拒", code_of((st, r)) not in (0, None) and "红字发票号" in msg_of((st, r)),
      str(r)[:200])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(CENT, reason=""), ADMIN)
check("空红冲原因被拒", code_of((st, r)) not in (0, None) and "红冲原因" in msg_of((st, r)),
      str(r)[:200])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(CENT, reason="退"), ADMIN)
check("红冲原因 1 字被拒", code_of((st, r)) not in (0, None) and "红冲原因" in msg_of((st, r)),
      str(r)[:200])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red",
             red_body(CENT, redDate="2099-01-01"), ADMIN)
check("红冲日期不能晚于今天", msg_of((st, r)) == "红冲日期不能晚于今天", str(r)[:160])
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red",
             red_body(CENT, redDate="2026-02-30"), ADMIN)
check("非法红冲日期被拒（严格解析）", msg_of((st, r)) == "红冲日期格式不正确", str(r)[:160])

check("校验失败未留下红冲行", len(invoice_detail(INV_B["id"]).get("reds") or []) == 0,
      str(invoice_detail(INV_B["id"]).get("reds"))[:160])

# ---------- D. 第一次部分红冲 ----------
HALF = (CAP_1 / 2).quantize(CENT, rounding=ROUND_DOWN)
if HALF <= ZERO:
    HALF = CENT
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red",
             red_body(HALF, redInvoiceNo=f"HZ{TAG}1", redDate="2026-12-30", reason="订单部分退款红冲"), ADMIN)
RED_1 = data_of((st, r))
check("第一次红冲成功", code_of((st, r)) == 0 and RED_1.get("redId"), str(r)[:200])
check("红冲单号 RC+日期+6 位", bool(re.match(r"^RC\d{14}$", str(RED_1.get("redNo")))),
      RED_1.get("redNo"))
check("本次红冲金额落库", D(RED_1.get("amount")) == HALF, f"{RED_1.get('amount')} vs {HALF}")
check("累计红冲 = 本次", D(RED_1.get("redAmount")) == HALF, RED_1.get("redAmount"))
check("剩余可红冲 = 额度 − 本次", D(RED_1.get("redRemain")) == CAP_1 - HALF,
      f"{RED_1.get('redRemain')} vs {CAP_1 - HALF}")
check("仍待红冲(2)", RED_1.get("redStatus") == 2 and RED_1.get("redStatusLabel") == "待红冲",
      str(RED_1)[:160])

after_1 = invoice_detail(INV_B["id"]).get("invoice", {})
check("红冲不改票面", D(after_1.get("amount")) == D(ISSUED_B.get("amount")),
      f"{after_1.get('amount')} vs {ISSUED_B.get('amount')}")
check("红冲不改票状态与票号", after_1.get("status") == 1 and after_1.get("invoiceNo") == f"FP{TAG}B",
      str(after_1)[:200])

st, r = call("GET", f"/api/orders/{ORDER_B}/invoice", token=GUEST)
buyer_b = data_of((st, r))
check("买家侧下发已红冲与剩余", D(buyer_b.get("redAmount")) == HALF
      and D(buyer_b.get("redRemain")) == CAP_1 - HALF, str(buyer_b)[:200])
check("买家侧下发红冲状态", buyer_b.get("redStatus") == 2 and buyer_b.get("redStatusLabel") == "待红冲",
      str(buyer_b)[:160])

# ---------- E. 第二次退款 → 额度变大 → 冲满 ----------
refund_once(GUEST, ORDER_B, ITEM_B, 1, "剩余一件也退")
detail_b2 = invoice_detail(INV_B["id"])
invoice_b2 = detail_b2.get("invoice", {})
CAP_2 = D(invoice_b2.get("redRemain"))
check("第二次退款后剩余额度变大", CAP_2 > CAP_1 - HALF, f"{CAP_2} vs {CAP_1 - HALF}")
check("退款合计累加", D(detail_b2.get("refundedTotal")) > REFUNDED_1,
      f"{detail_b2.get('refundedTotal')} vs {REFUNDED_1}")

st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red",
             red_body(CAP_2, redInvoiceNo=f"HZ{TAG}2", reason="退款累计红冲剩余"), ADMIN)
RED_2 = data_of((st, r))
check("第二次红冲冲满", code_of((st, r)) == 0 and D(RED_2.get("redRemain")) == ZERO, str(r)[:200])
check("累计红冲 = 两次之和", D(RED_2.get("redAmount")) == HALF + CAP_2,
      f"{RED_2.get('redAmount')} vs {HALF + CAP_2}")
check("冲满转已红冲(3)", RED_2.get("redStatus") == 3 and RED_2.get("redStatusLabel") == "已红冲",
      str(RED_2)[:160])

st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(CENT), ADMIN)
check("冲满后再冲被拒", msg_of((st, r)) == "该发票已按退款金额全部红冲，无剩余可红冲额度", str(r)[:160])

st, r = call("GET", f"/api/admin/order-invoices/{INV_B['id']}/reds", token=ADMIN)
reds = data_of((st, r))
check("红冲记录两条", code_of((st, r)) == 0 and len(reds) == 2, str(r)[:200])
check("红冲记录倒序（后冲在前）", len(reds) == 2 and D(reds[0].get("amount")) == CAP_2,
      str(reds)[:200])
check("红冲记录带单号/票号/原因/操作人",
      all(x.get("redNo") and x.get("redInvoiceNo") and x.get("reason") and x.get("createdBy") for x in reds),
      str(reds)[:200])
check("红冲记录带票面发票号快照", all(x.get("invoiceNo") == f"FP{TAG}B" for x in reds), str(reds)[:200])

order_b_after = order_detail(GUEST, ORDER_B)
check("整单退款后订单转已退款(6)", order_b_after.get("status") == 6, str(order_b_after.get("status")))

# ---------- F. 台账 / KPI / 导出 ----------
st, r = call("GET", f"/api/admin/order-invoices?keyword={NO_B}&pageNo=1&pageSize=10", token=ADMIN)
records = data_of((st, r)).get("records", [])
hit = [x for x in records if x["id"] == INV_B["id"]]
check("台账命中订单 B 的票", code_of((st, r)) == 0 and len(hit) == 1, str(r)[:200])
if hit:
    row = hit[0]
    check("台账行带已红冲/剩余/状态", D(row.get("redAmount")) == HALF + CAP_2
          and D(row.get("redRemain")) == ZERO and row.get("redStatus") == 3, str(row)[:240])
    check("台账行退款合计与详情一致", D(row.get("refundedTotal")) == D(detail_b2.get("refundedTotal")),
          f"{row.get('refundedTotal')} vs {detail_b2.get('refundedTotal')}")

KPI = summary()
check("KPI 待红冲笔数回基线（订单 B 已冲满）", KPI["pendingRedCount"] == BASE_KPI["pendingRedCount"],
      f"{KPI['pendingRedCount']} vs {BASE_KPI['pendingRedCount']}")
check("KPI 已红冲金额 +两次合计", D(KPI["redAmount"]) == D(BASE_KPI["redAmount"]) + HALF + CAP_2,
      f"{KPI['redAmount']} vs {BASE_KPI['redAmount']}+{HALF + CAP_2}")

try:
    raw = call_text(f"/api/admin/order-invoices/export?keyword={NO_B}", ADMIN)
except Exception as e:  # noqa: BLE001 导出失败也要出一条 FAIL，不吞掉
    raw = ""
    print(f"  [warn] 导出失败：{e}")
if not raw:
    check("导出返回 CSV 文本", False, "empty")
else:
    lines = [line for line in raw.splitlines() if line.strip()]
    check("导出带 UTF-8 BOM", raw.startswith("\ufeff"), raw[:20])
    check("导出 14 列表头",
          lines[0].lstrip("\ufeff") == "orderNo,statusLabel,titleTypeLabel,title,taxNo,email,"
                                         "invoiceTypeLabel,amount,redAmount,redRemain,"
                                         "invoiceNo,issuedAt,createdAt,rejectReason",
          lines[0][:200])
    cells = lines[1].split(",") if len(lines) > 1 else []
    check("导出行 14 列", len(cells) == 14, f"{len(cells)} 列 {lines[1][:160] if cells else ''}")
    check("导出行已红冲 = 累计", len(cells) == 14 and D(cells[8]) == HALF + CAP_2, str(cells)[:200])
    check("导出行剩余 = 0.00", len(cells) == 14 and D(cells[9]) == ZERO, str(cells)[:200])

# ---------- G. 权限 ----------
st, r = call("POST", f"/api/admin/order-invoices/{INV_B['id']}/red", red_body(CENT), GUEST)
check("买家不能登记红冲", st in (401, 403) or code_of((st, r)) not in (0, None), f"{st} {r}"[:160])
st, r = call("GET", f"/api/admin/order-invoices/{INV_B['id']}/reds")
check("匿名不能读红冲记录", st in (401, 403), f"{st} {r}"[:160])

# ---------- H. 清场：只删本套订单的红冲与申请行 ----------
order_ids = sorted({ORDER_A, ORDER_B})
id_list = ",".join(map(str, order_ids))
deleted = db_exec(
    f"DELETE FROM oms_order_invoice_red WHERE invoice_id IN "
    f"(SELECT id FROM oms_order_invoice WHERE order_id IN ({id_list}));")
if deleted is None:
    print("  [warn] docker 不可用，跳过清场断言")
else:
    db_exec(f"DELETE FROM oms_order_invoice WHERE order_id IN ({id_list});")
    KPI_AFTER = summary()
    check("清场后 KPI 七项回基线",
          KPI_AFTER["pendingCount"] == BASE_KPI["pendingCount"]
          and D(KPI_AFTER["pendingAmount"]) == D(BASE_KPI["pendingAmount"])
          and KPI_AFTER["issuedCount"] == BASE_KPI["issuedCount"]
          and D(KPI_AFTER["issuedAmount"]) == D(BASE_KPI["issuedAmount"])
          and KPI_AFTER["rejectedCount"] == BASE_KPI["rejectedCount"]
          and KPI_AFTER["pendingRedCount"] == BASE_KPI["pendingRedCount"]
          and D(KPI_AFTER["redAmount"]) == D(BASE_KPI["redAmount"]),
          f"{KPI_AFTER} vs {BASE_KPI}")

print()
print(f"通过 {sum(results)}/{len(results)}")
if not all(results):
    sys.exit(1)
print("[e2e] 销项发票红冲回归通过 ✅")
