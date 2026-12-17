#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
支付确认并发幂等验证（针对 SELECT ... FOR UPDATE 行锁的真实并发测试）。

前置：
    ./scripts/dev.sh start
    export YICHEN_ADMIN_PASSWORD=...        # 初始管理员密码

验证点（核心是第 4 条 locked_stock，它是"不重复扣减"的直接证据）：
    1. 同一待支付单发 N 个并发 confirm，全部返回成功（幂等，无状态机异常）
    2. 订单最终状态 = 已支付(1)，支付单状态 = 成功(1)
    3. 可用库存 stock 在下单锁定时扣 1，支付确认阶段不再变动
    4. locked_stock 在确认后恰好回落 1（下单锁 1 → 确认扣 1），证明未重复扣减
    5. 事后重复 confirm 仍幂等返回成功

库存语义（见 SkuMapper）：
    下单 lockStock:      stock -= n, locked_stock += n
    支付 confirmDeduct:  locked_stock -= n
    取消 unlockReplenish: stock += n, locked_stock -= n

用法：
    python3 scripts/payment_concurrency_e2e.py
"""

import hashlib
import hmac
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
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


def sku_stock(sku_id, spu_id):
    """从公开商品详情读取可用库存 stock。"""
    _, d = call("GET", f"/api/mall/spus/{spu_id}")
    for sku in d.get("data", {}).get("skus", []):
        if sku["id"] == sku_id:
            return sku["stock"]
    raise RuntimeError(f"SKU {sku_id} 不在商品 {spu_id} 中")


def db_locked_stock(sku_id):
    """直连容器 MySQL 查 locked_stock（验证不重复扣减的直接证据）。"""
    sql = f"SELECT locked_stock FROM pms_sku WHERE id={sku_id};"
    out = subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-D", "yichen_mall", "-N", "-e", sql],
        capture_output=True, text=True, timeout=20,
    )
    if out.returncode != 0:
        raise RuntimeError(f"查库失败: {out.stderr.strip()[:200]}")
    return int(out.stdout.strip().splitlines()[0])


print("=" * 56)
print("易宸商城 · 支付确认并发幂等验证（FOR UPDATE 行锁）")
print("=" * 56)

_, r = call("POST", "/api/auth/login", {"username": "admin", "password": ADMIN_PASSWORD})
check("管理员登录成功", r.get("code") == 0, r)

client_id = f"conc-{int(time.time())}-{random.randint(1000, 9999)}"
_, r = call("POST", "/api/mall/guest", {"clientId": client_id})
check("游客令牌签发", r.get("code") == 0, r)
token = r["data"]["token"]

# 选一个有库存的 SKU
_, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=20")
spu_id = sku_id = None
for spu in r.get("data", {}).get("records", []):
    _, d = call("GET", f"/api/mall/spus/{spu['id']}")
    for sku in d.get("data", {}).get("skus", []):
        if sku.get("stock", 0) >= 8:
            spu_id, sku_id = spu["id"], sku["id"]
            break
    if sku_id:
        break
if not sku_id:
    sys.exit("没有库存 ≥8 的 SKU，无法测试")
print(f"选用商品 {spu_id} / SKU {sku_id}")

# ---- 记录下单前基线 ----
stock_before = sku_stock(sku_id, spu_id)
locked_before = db_locked_stock(sku_id)

# 加购 → 下单（锁定库存）→ 创建支付单
call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token)
_, r = call("POST", "/api/orders", {
    "skuIds": [sku_id],
    "receiverName": "并发测试",
    "receiverPhone": "13900005678",
    "receiverAddress": "浙江省杭州市西湖区文三路 200 号",
}, token)
check("下单成功", r.get("code") == 0, r)
order_id = r["data"]["orderId"]

_, r = call("POST", "/api/payments", {"orderId": order_id, "channel": "mock"}, token)
check("创建支付单成功", r.get("code") == 0, r)
pay_no = r["data"]["payNo"]

# ---- P2 安全回归：越权确认与未签名回调必须被拒 ----
_, other = call("POST", "/api/mall/guest", {"clientId": f"other-{client_id}"})
check("第二个游客令牌签发", other.get("code") == 0, other)
_, r = call("POST", f"/api/payments/{pay_no}/confirm", None, other["data"]["token"])
check("他人确认支付单被拒绝", r.get("code") not in (0, None), r)
_, r = call("POST", "/api/payments/notify/mock", {"payNo": pay_no, "source": "unsigned"})
check("未签名回调被拒绝", r.get("code") not in (0, None), r)
_, d = call("GET", f"/api/payments/{pay_no}", None, token)
check("安全攻击后支付单仍待支付(0)", d.get("data", {}).get("status") == 0, d)

# ---- 回调金额校验：金额与支付单不一致（签名按篡改后的金额重算）必须被拒 ----
MOCK_SECRET = os.environ.get("YICHEN_MOCK_SIGN_SECRET", "yichen-dev-mock-secret")


def mock_sign(pay_no_value, amount_text, ts, nonce):
    canonical = f"{pay_no_value}|{amount_text}|{ts}|{nonce}"
    return hmac.new(MOCK_SECRET.encode(), canonical.encode(), hashlib.sha256).hexdigest()


def signed_notify(pay_no_value, amount_text):
    ts = int(time.time())
    nonce = uuid.uuid4().hex[:16]
    return {"payNo": pay_no_value, "amount": amount_text, "timestamp": ts,
            "nonce": nonce, "sign": mock_sign(pay_no_value, amount_text, ts, nonce)}


_, r = call("POST", "/api/payments/notify/mock", signed_notify(pay_no, "0.01"))
check("金额与支付单不一致的回调被拒", r.get("code") not in (0, None) and "金额" in str(r.get("msg", "")), r)
_, d = call("GET", f"/api/payments/{pay_no}", None, token)
check("金额篡改后支付单仍未支付", d.get("data", {}).get("status") == 0, d)

# 下单后：stock 应 -1，locked_stock 应 +1
stock_after_order = sku_stock(sku_id, spu_id)
locked_after_order = db_locked_stock(sku_id)
check("下单锁定：stock -1", stock_before - stock_after_order == 1,
      f"before={stock_before}, after={stock_after_order}")
check("下单锁定：locked_stock +1", locked_after_order - locked_before == 1,
      f"before={locked_before}, after={locked_after_order}")

# ---- 并发确认：8 个线程同时打同一支付单 ----
N = 8
gate = {"go": False}


def do_confirm(_):
    while not gate["go"]:  # 自旋等待，尽量同时发出
        pass
    return call("POST", f"/api/payments/{pay_no}/confirm", None, token)


with ThreadPoolExecutor(max_workers=N) as ex:
    futures = [ex.submit(do_confirm, i) for i in range(N)]
    time.sleep(0.05)
    gate["go"] = True
    responses = [f.result(timeout=60) for f in futures]

statuses = [s for s, _ in responses]
codes = [p.get("code") for _, p in responses]
check(f"{N} 个并发确认全部 HTTP 200", all(s == 200 for s in statuses), statuses)
check(f"{N} 个并发确认业务码全为 0（幂等，无重复状态机异常）",
      all(c == 0 for c in codes), codes)

# ---- 确认后核对状态与库存 ----
_, d = call("GET", f"/api/orders/{order_id}", None, token)
check("订单最终状态=已支付(1)", d.get("data", {}).get("status") == 1,
      d.get("data", {}).get("status"))

_, d = call("GET", f"/api/payments/{pay_no}", None, token)
check("支付单状态=成功(1)", d.get("data", {}).get("status") == 1,
      d.get("data", {}).get("status"))

stock_after_confirm = sku_stock(sku_id, spu_id)
check("确认阶段不改可用库存 stock", stock_after_confirm == stock_after_order,
      f"下单后={stock_after_order}, 确认后={stock_after_confirm}")

locked_after_confirm = db_locked_stock(sku_id)
check("locked_stock 恰好回落 1（无重复扣减，核心证据）",
      locked_after_order - locked_after_confirm == 1,
      f"下单后={locked_after_order}, 确认后={locked_after_confirm}, 扣减={locked_after_order - locked_after_confirm}")

# 事后重复确认仍幂等
_, r = call("POST", f"/api/payments/{pay_no}/confirm", None, token)
check("事后重复确认仍幂等成功", r.get("code") == 0, r)
locked_after_repeat = db_locked_stock(sku_id)
check("重复确认不再扣减 locked_stock", locked_after_repeat == locked_after_confirm,
      f"确认后={locked_after_confirm}, 重复后={locked_after_repeat}")

# ---- 合法签名回调驱动支付成功（走 notify 路径而非 /confirm）----
call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token)
_, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
notify_order = r["data"]["orderId"]
_, r = call("POST", "/api/payments", {"orderId": notify_order, "channel": "mock"}, token)
notify_pay_no = r["data"]["payNo"]
notify_body = r["data"]["payParams"]["notifyBody"]

req = urllib.request.Request(BASE + "/api/payments/notify/mock", method="POST",
                             data=notify_body.encode())
req.add_header("Content-Type", "application/json")
with urllib.request.urlopen(req, timeout=30) as resp:
    notify_text = resp.read().decode().strip()
check("合法签名回调返回 success", notify_text == "success", notify_text)
_, d = call("GET", f"/api/payments/{notify_pay_no}", None, token)
check("回调后支付单为成功(1)", d.get("data", {}).get("status") == 1, d)
_, d = call("GET", f"/api/orders/{notify_order}", None, token)
check("回调后订单为已支付(1)", d.get("data", {}).get("status") == 1, d)

passed = sum(results)
total = len(results)
print("=" * 56)
print(f"结果：{passed}/{total} 通过")
sys.exit(0 if passed == total else 1)
