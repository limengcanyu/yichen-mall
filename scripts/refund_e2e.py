#!/usr/bin/env python3
"""售后整单退款全链路验证（接口层，模拟买家 H5 与运营后台的真实调用）。

覆盖：
  买家侧 —— 游客会话、未支付不可申请、申请成功（金额取实付、单号 RF 前缀）、
            订单转「退款中」、重复申请被拒、他人不可见、撤销后订单回退、
            终态不可再撤销、退款完成后不可再申请、已取消订单不可申请
  管理侧 —— 待审核列表、拒绝必填理由、拒绝后订单回退、同意后退款单终态与渠道凭证、
            按状态与订单号过滤
  数据侧 —— 同意退款回补 SKU 可用库存、写 pms_stock_log(change_type=5)、
            商品销量不回退

前置：
    ./scripts/dev.sh start                     # 后端 8081 与 MySQL/Redis 就绪
    export YICHEN_ADMIN_PASSWORD=...           # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库校验用，缺 docker 时自动跳过该组校验）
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


def code_of(pair):
    return pair[1].get("code")


def stock_of(sku_id, spu_id):
    _, d = call("GET", f"/api/mall/spus/{spu_id}")
    for sku in d.get("data", {}).get("skus", []):
        if sku["id"] == sku_id:
            return sku["stock"]
    raise RuntimeError(f"SKU {sku_id} 不在商品 {spu_id} 中")


def db_query(sql):
    """直连容器 MySQL 查一行；docker 不可用时返回 None。"""
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-D", "yichen_mall", "-N", "-e", sql],
            capture_output=True, text=True, timeout=20,
        )
    except (FileNotFoundError, subprocess.SubprocessError):
        return None
    if out.returncode != 0:
        return None
    return out.stdout.strip()


def pick_sku():
    """挑一个有货的 SKU：回归多次跑会把首个商品买空，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=20")
    for spu in r["data"]["records"]:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in d.get("data", {}).get("skus", []):
            if sku.get("stock", 0) > 0:
                return spu["id"], sku["id"], sku["stock"]
    raise RuntimeError("演示商品全部无库存，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"refund-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


def new_paid_order(token, sku_id):
    """下一单并支付，返回 (orderId, 商品额)。

    M29 起整单退款只退商品额，运费单列在 refunded_freight，所以这里返回
    payAmount − freightAmount（无运费时与实付相同）。
    """
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
    order_id = r["data"]["orderId"]
    goods = Decimal(str(r["data"]["payAmount"])) - Decimal(str(r["data"].get("freightAmount") or 0))
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id, goods


print("=" * 56)
print("易宸商城 · 售后整单退款全链路验证")
print("=" * 56)

# ---------- 准备 ----------
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = r.get("data", {}).get("accessToken")
check("管理员登录成功", r.get("code") == 0 and bool(ADMIN), str(r)[:140])

GUEST = new_guest()
check("游客令牌签发", bool(GUEST))

SPU_ID, SKU_ID, stock_before = pick_sku()
sold_before = db_query(f"SELECT sold_count FROM pms_spu WHERE id={SPU_ID};")

# ---------- 买家：申请前 ----------
ORDER, PAY_AMOUNT = new_paid_order(GUEST, SKU_ID)
_, r = call("GET", f"/api/orders/{ORDER}/refund", token=GUEST)
check("未申请时退款单为空", r.get("code") == 0 and r.get("data") is None, str(r)[:140])

_, r = call("GET", f"/api/orders/{ORDER}", token=GUEST)
check("订单已支付(1)", r["data"]["status"] == 1, r["data"]["status"])

# 未支付不可申请
call("POST", "/api/cart/items", {"skuId": SKU_ID, "quantity": 1}, GUEST)
_, r = call("POST", "/api/orders", {"skuIds": [SKU_ID]}, GUEST)
UNPAID = r["data"]["orderId"]
st, r = call("POST", f"/api/orders/{UNPAID}/refund", {"reason": "未支付就退"}, GUEST)
check("未支付订单不可申请退款", r.get("code") not in (0, None), str(r)[:140])
call("PUT", f"/api/orders/{UNPAID}/cancel", token=GUEST)
st, r = call("POST", f"/api/orders/{UNPAID}/refund", {"reason": "已取消还想退"}, GUEST)
check("已取消订单不可申请退款", r.get("code") not in (0, None), str(r)[:140])

# 缺原因被拦
st, r = call("POST", f"/api/orders/{ORDER}/refund", {"reason": ""}, GUEST)
check("退款原因必填", r.get("code") not in (0, None), str(r)[:140])

# ---------- 申请 → 撤销 ----------
st, r = call("POST", f"/api/orders/{ORDER}/refund", {"reason": "不想要了", "description": "e2e 冒烟"},
             GUEST)
REFUND = r.get("data") or {}
check("申请退款成功", r.get("code") == 0, str(r)[:140])
check("退款金额只取商品额（不含运费）", Decimal(str(REFUND.get("amount"))) == Decimal(str(PAY_AMOUNT)),
      f"{REFUND.get('amount')} vs {PAY_AMOUNT}")
check("退款单号 RF 前缀 + 待审核", str(REFUND.get("refundNo", "")).startswith("RF")
      and REFUND.get("status") == 0, str(REFUND)[:160])

_, r = call("GET", f"/api/orders/{ORDER}", token=GUEST)
check("订单转「退款中」(5)", r["data"]["status"] == 5, r["data"]["status"])

st, r = call("POST", f"/api/orders/{ORDER}/refund", {"reason": "重复申请"}, GUEST)
check("重复申请被拒", r.get("code") not in (0, None), str(r)[:140])

OTHER = new_guest()
st, r = call("GET", f"/api/orders/{ORDER}/refund", token=OTHER)
check("其他游客看不到该退款单", r.get("code") != 0 or r.get("data") is None, str(r)[:140])

st, r = call("PUT", f"/api/refunds/{REFUND['id']}/cancel", token=GUEST)
check("买家撤销申请成功", r.get("code") == 0, str(r)[:140])
_, r = call("GET", f"/api/orders/{ORDER}", token=GUEST)
check("撤销后订单回到已支付(1)", r["data"]["status"] == 1, r["data"]["status"])
_, r = call("GET", f"/api/orders/{ORDER}/refund", token=GUEST)
check("撤销后退款单为已撤销(3)", r["data"]["status"] == 3, str(r.get("data"))[:140])
st, r = call("PUT", f"/api/refunds/{REFUND['id']}/cancel", token=GUEST)
check("终态退款单不可重复撤销", r.get("code") not in (0, None), str(r)[:140])
st, r = call("PUT", f"/api/refunds/{REFUND['id']}/cancel", token=OTHER)
check("他人不可撤销我的退款单", r.get("code") not in (0, None), str(r)[:140])

# ---------- 拒绝 ----------
st, r = call("POST", f"/api/orders/{ORDER}/refund", {"reason": "协商一致退款"}, GUEST)
REFUND2 = r["data"]
st, r = call("POST", f"/api/admin/refunds/{REFUND2['id']}/reject", {"rejectReason": ""}, ADMIN)
check("拒绝理由必填", r.get("code") not in (0, None), str(r)[:140])

_, r = call("GET", "/api/admin/refunds?status=0&pageNo=1&pageSize=50", token=ADMIN)
pending_ids = [row["id"] for row in r["data"]["records"]]
check("管理端待审核列表含该单", REFUND2["id"] in pending_ids, str(pending_ids)[:160])

st, r = call("POST", f"/api/admin/refunds/{REFUND2['id']}/reject",
             {"rejectReason": "商品已拆封使用，不符合退款条件"}, ADMIN)
check("拒绝退款成功", r.get("code") == 0, str(r)[:140])
_, r = call("GET", f"/api/orders/{ORDER}", token=GUEST)
check("拒绝后订单回到已支付(1)", r["data"]["status"] == 1, r["data"]["status"])
_, r = call("GET", f"/api/orders/{ORDER}/refund", token=GUEST)
latest = r.get("data") or {}
check("买家可见拒绝理由", latest.get("status") == 2
      and "拆封" in (latest.get("rejectReason") or ""), str(latest)[:160])
st, r = call("PUT", f"/api/refunds/{REFUND2['id']}/cancel", token=GUEST)
check("已拒绝的退款单不可撤销", r.get("code") not in (0, None), str(r)[:140])

# ---------- 同意退款 ----------
st, r = call("POST", f"/api/orders/{ORDER}/refund", {"reason": "还是要退", "description": "第二次申请"},
             GUEST)
REFUND3 = r["data"]
# 销量口径是「已付款件数」：以退款前的值做基准，退款不应回退它
sold_before_refund = db_query(f"SELECT sold_count FROM pms_spu WHERE id={SPU_ID};")
st, r = call("POST", f"/api/admin/refunds/{REFUND3['id']}/approve", token=ADMIN)
check("同意退款成功", r.get("code") == 0, str(r)[:140])

_, r = call("GET", f"/api/orders/{ORDER}", token=GUEST)
check("订单转「已退款」(6)", r["data"]["status"] == 6, r["data"]["status"])
_, r = call("GET", f"/api/orders/{ORDER}/refund", token=GUEST)
done = r.get("data") or {}
check("退款单为已退款(1)", done.get("status") == 1, str(done)[:140])
check("渠道与渠道退款号已回写", done.get("channel") == "mock"
      and str(done.get("channelRefundNo", "")).startswith("MRF"), str(done)[:200])
check("到账时间已记录", bool(done.get("refundTime")), str(done.get("refundTime")))
check("审核人留痕", done.get("operator") == ADMIN_USER, str(done.get("operator")))

st, r = call("POST", f"/api/orders/{ORDER}/refund", {"reason": "再退一次"}, GUEST)
check("已退款订单不可再申请", r.get("code") not in (0, None), str(r)[:140])

# 拒绝后重新申请也可同意（覆盖 order_status_before 回退目标）
check("库存回到下单前水位", stock_of(SKU_ID, SPU_ID) == stock_before,
      f"{stock_of(SKU_ID, SPU_ID)} vs {stock_before}")

# ---------- 管理端过滤 ----------
_, r = call("GET", "/api/admin/refunds?status=1&pageNo=1&pageSize=200", token=ADMIN)
refunded_ids = [row["id"] for row in r["data"]["records"]]
check("按状态筛选出已退款单", REFUND3["id"] in refunded_ids, str(len(refunded_ids)))

_, r = call("GET", "/api/admin/refunds?status=3&pageNo=1&pageSize=200", token=ADMIN)
cancelled_ids = [row["id"] for row in r["data"]["records"]]
check("按状态筛选出已撤销单", REFUND["id"] in cancelled_ids, str(len(cancelled_ids)))

_, r = call("GET", f"/api/admin/refunds?orderNo={done.get('orderNo')}&pageNo=1&pageSize=50",
            token=ADMIN)
check("按订单号过滤命中", r["data"]["total"] >= 1
      and all(row["orderNo"] == done.get("orderNo") for row in r["data"]["records"]),
      str(r["data"]["total"]))

_, r = call("GET", "/api/admin/orders?status=6&pageNo=1&pageSize=50", token=ADMIN)
check("订单管理可按已退款筛选", all(row["status"] == 6 for row in r["data"]["records"]),
      str(r["data"]["total"]))

# ---------- 数据侧 ----------
log = db_query(
    f"SELECT change_type, change_qty, operator FROM pms_stock_log "
    f"WHERE order_no='{done.get('orderNo')}' AND change_type=5 ORDER BY id DESC LIMIT 1;")
if log is None:
    print("[SKIP] 无法连容器 MySQL，跳过库存流水与销量校验")
else:
    parts = log.split("\t")
    check("库存流水写入 REFUND(5)", parts[0] == "5", log)
    check("回补数量为 1", parts[1] == "1", log)
    check("流水 operator 记录审核人", parts[2] == ADMIN_USER, log)
    if sold_before_refund is None:
        print("[SKIP] 读不到 sold_count，跳过销量校验")
    else:
        sold_after = db_query(f"SELECT sold_count FROM pms_spu WHERE id={SPU_ID};")
        check("商品销量不回退", sold_after == sold_before_refund,
              f"{sold_after} vs {sold_before_refund}")

print("\n" + "=" * 56)
passed = sum(1 for x in results if x)
print(f"结果：{passed}/{len(results)} 通过")
sys.exit(0 if passed == len(results) else 1)
