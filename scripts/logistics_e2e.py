#!/usr/bin/env python3
"""M25 物流轨迹全链路验证（接口层，模拟买家订单详情与运营后台的轨迹查看/刷新）。

覆盖：
  权限   —— 未登录查轨迹 401、他人订单按「订单不存在」拒绝、游客调管理端接口被拒
  懒同步 —— 发货后立即出现「已揽收」；10 分钟内重复查询不重复落库；手动同步幂等 added=0
  节点   —— ship_time 前移 31h 出 4 个节点（派送中）、40h 出 5 个节点（已签收），
            节点全部 <= now、按时间倒序、状态文案与状态码一致
  终态   —— 已签收的包裹不再拉渠道，sync added=0 且 trace_synced_at 不变
  拆包裹 —— 两个包裹各自轨迹、单号独立、包裹号 -P1/-P2
  历史单 —— 没有包裹行但有订单级单号的订单返回 legacy 占位包裹与空节点
  数据   —— oms_ship_trace 行数、tenant_id、deleted 与接口口径一致；订单列表不带轨迹

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis 就绪
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库与造历史单用，缺 docker 时跳过该组）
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

RESULTS = []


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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:220]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def code_of(pair):
    return (pair[1] or {}).get("code")


def db_query(sql):
    """直连容器 MySQL 查一行；docker 不可用时返回 None。"""
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-D", "yichen_mall", "-N", "-B", "-e", sql],
            capture_output=True, text=True, timeout=30,
        )
    except (FileNotFoundError, subprocess.SubprocessError):
        return None
    if out.returncode != 0:
        return None
    return out.stdout.strip()


def db_exec(sql):
    return db_query(sql)


def pick_skus(count):
    """挑有货的 SKU：多轮回归会把前面的商品买空，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = []
    for spu in (data_of((_, r)) or {}).get("records", []):
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data_of((_, d)) or {}).get("skus", []):
            if sku.get("stock", 0) >= 6:
                picked.append(sku)
                break
        if len(picked) >= count:
            return picked
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"logistics-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return (data_of((_, r)) or {}).get("token")


def paid_order(token, skus_qtys):
    """按 [(sku, qty)] 下单并支付。"""
    for sku, qty in skus_qtys:
        call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": sorted({s["id"] for s, _ in skus_qtys})}, token)
    order_id = (data_of((_, r)) or {})["orderId"]
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id


def order_items(token, order_id):
    _, r = call("GET", f"/api/orders/{order_id}", token=token)
    return (data_of((_, r)) or {}).get("items", [])


def traces_of(token, order_id, admin=False):
    path = f"/api/admin/orders/{order_id}/traces" if admin else f"/api/orders/{order_id}/traces"
    return call("GET", path, token=token)


print("=" * 60)
print("易宸商城 · 物流轨迹（M25）回归")
print("=" * 60)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, r)) or {}).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), r)

GUEST = new_guest()
OTHER = new_guest()
check("游客令牌签发", bool(GUEST) and bool(OTHER))

SKUS = pick_skus(2)
S1, S2 = SKUS
ORDER = paid_order(GUEST, [(S1, 1), (S2, 1)])
check("订单已支付(1)", ((data_of(call("GET", f"/api/orders/{ORDER}", token=GUEST)) or {}).get("status")) == 1)

# ---------- A. 未发货与权限 ----------
st, r = traces_of(GUEST, ORDER)
check("未发货轨迹为空数组", st == 200 and code_of((st, r)) == 0 and data_of((st, r))["packages"] == [], r)
st, r = traces_of(None, ORDER)
check("未登录查轨迹 401", st == 401, (st, r))
st, r = traces_of(OTHER, ORDER)
check("他人订单按订单不存在拒绝", code_of((st, r)) == 1000 and "订单不存在" in str(r), (st, r))
st, r = call("GET", f"/api/admin/orders/{ORDER}/traces", token=GUEST)
check("游客调管理端轨迹被拒", st in (401, 403) or code_of((st, r)) != 0, (st, r))
st, r = call("GET", f"/api/admin/orders/{ORDER}/traces")
check("未登录调管理端轨迹 401", st == 401, (st, r))

# ---------- B. 首个包裹发货：懒同步与节流 ----------
st, r = call("PUT", f"/api/admin/orders/{ORDER}/ship",
             {"company": "顺丰速运", "trackingNo": "SFE2ELOG0001",
              "items": [{"orderItemId": order_items(GUEST, ORDER)[0]["id"], "quantity": 1}]},
             token=ADMIN)
check("首包裹发货成功", code_of((st, r)) == 0, (st, r))

st, r = traces_of(GUEST, ORDER)
pkgs = (data_of((st, r)) or {}).get("packages") or []
check("发货后 1 个包裹", len(pkgs) == 1, r)
check("首个节点「已揽收」", pkgs and pkgs[0]["statusText"] == "已揽收" and pkgs[0]["statusCode"] == "PICKED", pkgs)
check("节点数量与时间不倒挂", pkgs and len(pkgs[0]["nodes"]) == 1
      and pkgs[0]["nodes"][0]["nodeTime"] <= pkgs[0]["shipTime"], pkgs)

PID = pkgs[0]["packageId"] if pkgs else 0
rows_before = db_query(f"SELECT COUNT(*) FROM oms_ship_trace WHERE package_id={PID};")
st, r2 = traces_of(GUEST, ORDER)
nodes_again = len(((data_of((st, r2)) or {}).get("packages") or [{}])[0].get("nodes", []))
check("10 分钟内重复查询节点数不变", nodes_again == 1, r2)
rows_after = db_query(f"SELECT COUNT(*) FROM oms_ship_trace WHERE package_id={PID};")
check("重复查询不重复落库", rows_before == rows_after == "1", (rows_before, rows_after))
check("节点 tenant_id=0 且未删除",
      db_query(f"SELECT COUNT(*) FROM oms_ship_trace WHERE package_id={PID} AND tenant_id=0 AND deleted=0;") == "1")

st, r = call("POST", f"/api/admin/orders/{ORDER}/traces/sync", token=ADMIN)
check("手动同步幂等 added=0", code_of((st, r)) == 0 and data_of((st, r)).get("added") == 0, r)
st, r = call("POST", f"/api/admin/orders/{ORDER}/traces/sync", token=ADMIN)
check("连续同步仍 added=0 且行数不变",
      data_of((st, r)).get("added") == 0
      and db_query(f"SELECT COUNT(*) FROM oms_ship_trace WHERE package_id={PID};") == "1", r)

# ---------- C. 时间前移：节点递增 ----------
def rewind(package_id, hours):
    db_exec(f"UPDATE oms_order_package SET ship_time = NOW() - INTERVAL {hours} HOUR, trace_synced_at = NULL "
            f"WHERE id={package_id}; DELETE FROM oms_ship_trace WHERE package_id={package_id};")


rewind(PID, 31)
st, r = traces_of(GUEST, ORDER)
pack = ((data_of((st, r)) or {}).get("packages") or [{}])[0]
check("31 小时前 4 个节点", len(pack.get("nodes", [])) == 4, pack)
check("最新节点「派送中」", pack.get("statusText") == "派送中" and pack.get("statusCode") == "DELIVERING", pack)
times = [n["nodeTime"] for n in pack.get("nodes", [])]
check("节点按时间倒序", times == sorted(times, reverse=True), times)

rewind(PID, 40)
st, r = traces_of(GUEST, ORDER)
pack = ((data_of((st, r)) or {}).get("packages") or [{}])[0]
check("40 小时前 5 个节点", len(pack.get("nodes", [])) == 5, pack)
check("已签收 signed=true 且状态「已签收」",
      pack.get("signed") is True and pack.get("statusText") == "已签收", pack)
check("签收节点在首位", pack["nodes"][0]["statusCode"] == "SIGNED", pack.get("nodes"))

synced_before = db_query(f"SELECT trace_synced_at FROM oms_order_package WHERE id={PID};")
st, r = call("POST", f"/api/admin/orders/{ORDER}/traces/sync", token=ADMIN)
synced_after = db_query(f"SELECT trace_synced_at FROM oms_order_package WHERE id={PID};")
check("已签收 sync added=0", data_of((st, r)).get("added") == 0, r)
check("已签收不再刷新同步时间", synced_before == synced_after, (synced_before, synced_after))

# ---------- D. 拆包裹：两个包裹独立轨迹 ----------
items = order_items(GUEST, ORDER)
st, r = call("PUT", f"/api/admin/orders/{ORDER}/ship",
             {"company": "中通快递", "trackingNo": "ZTE2ELOG0002",
              "items": [{"orderItemId": items[1]["id"], "quantity": 1}]}, token=ADMIN)
check("第二包裹发货成功", code_of((st, r)) == 0, (st, r))
st, r = traces_of(GUEST, ORDER)
pkgs = (data_of((st, r)) or {}).get("packages") or []
check("订单共 2 个包裹", len(pkgs) == 2, pkgs)
check("两个包裹各自有轨迹", all(p.get("nodes") for p in pkgs), pkgs)
check("包裹号 -P1 / -P2", [p["packageNo"].rsplit("-", 1)[-1] for p in pkgs] == ["P1", "P2"],
      [p["packageNo"] for p in pkgs])
check("两个包裹单号独立", {p["trackingNo"] for p in pkgs} == {"SFE2ELOG0001", "ZTE2ELOG0002"}, pkgs)
st, r = traces_of(ADMIN, ORDER, admin=True)
check("管理端可读同一份轨迹", len((data_of((st, r)) or {}).get("packages") or []) == 2, r)

# ---------- E. 历史订单（无包裹行）legacy 占位 ----------
ORDER_L = paid_order(GUEST, [(S1, 1)])
st, r = call("PUT", f"/api/admin/orders/{ORDER_L}/ship",
             {"company": "韵达快递", "trackingNo": "YDE2ELOG0003"}, token=ADMIN)
check("历史单先正常发货", code_of((st, r)) == 0, (st, r))
db_exec(f"DELETE FROM oms_order_package WHERE order_id={ORDER_L}; DELETE FROM oms_ship_trace "
        f"WHERE package_id NOT IN (SELECT id FROM oms_order_package);")
st, r = traces_of(GUEST, ORDER_L)
pkgs = (data_of((st, r)) or {}).get("packages") or []
check("历史单返回 legacy 占位包裹", len(pkgs) == 1 and pkgs[0]["legacy"] is True, pkgs)
check("历史单无节点且文案明确", pkgs and pkgs[0]["nodes"] == []
      and pkgs[0]["statusText"] == "历史订单，暂无轨迹", pkgs)

# ---------- F. 列表不带轨迹 ----------
st, r = call("GET", "/api/orders?pageNo=1&pageSize=10", token=GUEST)
records = (data_of((st, r)) or {}).get("records") or []
check("订单列表不返回轨迹字段",
      all("traces" not in row and "packages" not in row for row in records), records[:1])

print()
passed = sum(RESULTS)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
