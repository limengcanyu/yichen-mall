#!/usr/bin/env python3
"""M38 退货物流跟踪回归（接口层，模拟买家 H5 售后卡与运营后台的退货轨迹查看/刷新）。

覆盖：
  权限   —— 未登录 401、他人售后单按「售后单不存在」拒绝、会员调管理端接口被拒
  可查条件 —— 仅退款单不可查（文案「仅退款无需寄回」）、退货单未填单号不可查、
              填单号后 trackable=true、returnTime/receiveTime/承运商/单号口径一致
  懒同步 —— 填物流后首查出现「买家已寄出」1 个节点；10 分钟内重复查 added=0 且不重复落库；
            管理端手动 sync 幂等 added=0
  节点   —— return_time 前移 31h 出 4 个节点（派送中）、40h 出 5 个节点（商家已签收），
            全部 <= now、按时间倒序、退货语境文案与状态码一致
  终态   —— 商家确认收货后 received=true，不再拉渠道、sync added=0 且 synced_at 不变
  换货   —— 换货单同样可查退货轨迹
  数据   —— oms_return_trace 行数/tenant_id/deleted/refund_no 与接口口径一致；售后列表不带轨迹

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis 就绪
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库与时间前移用，缺 docker 时跳过该组）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
# 同一秒内多次运行也不能撞号：时间戳后 4 位 + 进程内随机 4 位（3+4+4=11 位）
TAG = str(int(time.time()))[-4:]
PHONE_SEED = random.randint(0, 9999)
_PHONE_SEQ = 0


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


def new_member():
    """注册会员拿令牌：手机号必须可靠唯一，否则注册失败拿不到 token。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG}{PHONE_SEED:04d}"[-11:]
    for _ in range(3):
        st, r = call("POST", "/api/member/auth/register", {"phone": phone, "password": "yichen123"})
        if code_of((st, r)) == 0:
            return (data_of((st, r)) or {}).get("accessToken")
        phone = f"139{TAG}{random.randint(0, 9999):04d}"[-11:]
    return None


def new_guest():
    client_id = f"returntrace-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return (data_of((0, r)) or {}).get("token")


def pick_skus(count):
    """挑有货的 SKU：多轮回归会把前面的商品买空，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = []
    for spu in (data_of((0, r)) or {}).get("records", []):
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data_of((0, d)) or {}).get("skus", []):
            if sku.get("stock", 0) >= 8:
                picked.append(sku)
                break
        if len(picked) >= count:
            return picked
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def paid_order(token, skus_qtys):
    """按 [(sku, qty)] 下单并支付，返回 orderId。"""
    for sku, qty in skus_qtys:
        call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": sorted({s["id"] for s, _ in skus_qtys})}, token)
    order_id = (data_of((0, r)) or {})["orderId"]
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id


def order_items(token, order_id):
    _, r = call("GET", f"/api/orders/{order_id}", token=token)
    return (data_of((0, r)) or {}).get("items", [])


def ship_order(order_id, seq):
    """退货退款/换货要求订单已发货，先按 M19 口径登记承运商与运单号。"""
    return call("PUT", f"/api/admin/orders/{order_id}/ship",
                {"company": "顺丰速运", "trackingNo": f"SFE2ERT{seq:04d}"}, token=ADMIN)


def traces_of(token, refund_id, admin=False):
    path = f"/api/admin/refunds/{refund_id}/return-traces" if admin else f"/api/refunds/{refund_id}/return-traces"
    return call("GET", path, token=token)


def rewind(refund_id, hours):
    """把退货寄出时间前移并清掉已落节点，模拟「快递又走了几个小时」。"""
    db_exec(f"UPDATE oms_refund SET return_time = NOW() - INTERVAL {hours} HOUR, "
            f"return_trace_synced_at = NULL WHERE id={refund_id}; "
            f"DELETE FROM oms_return_trace WHERE refund_id={refund_id};")


print("=" * 60)
print("易宸商城 · 退货物流跟踪（M38）回归")
print("=" * 60)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, r)) or {}).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), r)

MEMBER = new_member()
OTHER = new_member()
check("会员注册并签发令牌", bool(MEMBER) and bool(OTHER))

SKU1, SKU2 = pick_skus(2)

# ---------- A. 退货退款主链路 ----------
ORDER = paid_order(MEMBER, [(SKU1, 1)])
ITEMS = order_items(MEMBER, ORDER)
check("订单已支付(1)", (data_of(call("GET", f"/api/orders/{ORDER}", token=MEMBER)) or {}).get("status") == 1)
check("订单发货(2)", code_of(ship_order(ORDER, 1)) == 0)

st, r = call("POST", f"/api/orders/{ORDER}/refunds",
             {"type": 2, "items": [{"orderItemId": ITEMS[0]["id"], "quantity": 1}],
              "reason": "商品有瑕疵"}, MEMBER)
REFUND = (data_of((st, r)) or {}).get("id")
check("申请退货退款成功", code_of((st, r)) == 0 and bool(REFUND), r)

st, r = traces_of(MEMBER, REFUND)
view = data_of((st, r)) or {}
check("待审核时不可查且无节点", view.get("trackable") is False and view.get("nodes") == [], view)
check("待审核文案「尚未填写退货单号」", view.get("statusText") == "尚未填写退货单号", view)

st, r = call("POST", f"/api/admin/refunds/{REFUND}/approve", token=ADMIN)
check("商家同意转待买家退货", code_of((st, r)) == 0, r)

TRACKING_NO = "YT" + str(int(time.time()))[-8:]
st, r = call("PUT", f"/api/refunds/{REFUND}/return",
             {"company": "圆通速递", "trackingNo": TRACKING_NO}, MEMBER)
check("买家填写退货物流", code_of((st, r)) == 0, r)

st, r = traces_of(MEMBER, REFUND)
view = data_of((st, r)) or {}
nodes = view.get("nodes") or []
check("填单号后 trackable=true", view.get("trackable") is True, view)
check("状态码 PICKED、文案「买家已寄出」",
      view.get("statusCode") == "PICKED" and view.get("statusText") == "买家已寄出", view)
check("承运商与单号与提交一致",
      view.get("company") == "圆通速递" and view.get("trackingNo") == TRACKING_NO, view)
check("寄出时间已落库、未收货", bool(view.get("returnTime")) and view.get("receiveTime") is None
      and view.get("received") is False, view)
check("首个节点出现且早于等于寄出时间",
      len(nodes) == 1 and nodes[0]["statusCode"] == "PICKED"
      and str(nodes[0]["nodeTime"]) <= str(view.get("returnTime")), nodes)
check("首查 added>=1", (view.get("added") or 0) >= 1, view)

rows_first = db_query(f"SELECT COUNT(*) FROM oms_return_trace WHERE refund_id={REFUND};")
st, r = traces_of(MEMBER, REFUND)
check("10 分钟内重复查询 added=0 且节点数不变",
      (data_of((st, r)) or {}).get("added") == 0
      and len((data_of((st, r)) or {}).get("nodes") or []) == 1, r)
check("重复查询不重复落库",
      db_query(f"SELECT COUNT(*) FROM oms_return_trace WHERE refund_id={REFUND};") == rows_first == "1")

st, r = call("POST", f"/api/admin/refunds/{REFUND}/return-traces/sync", token=ADMIN)
check("管理端手动同步幂等 added=0", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("added") == 0, r)
st, r = traces_of(ADMIN, REFUND, admin=True)
admin_view = data_of((st, r)) or {}
check("管理端视图与买家一致",
      admin_view.get("statusCode") == "PICKED"
      and len(admin_view.get("nodes") or []) == 1
      and admin_view.get("trackingNo") == TRACKING_NO, admin_view)

refund_no = db_query(f"SELECT refund_no FROM oms_refund WHERE id={REFUND};")
check("节点 tenant_id=0 / deleted=0 / refund_no 一致",
      db_query(f"SELECT COUNT(*) FROM oms_return_trace WHERE refund_id={REFUND} "
               f"AND tenant_id=0 AND deleted=0 AND refund_no='{refund_no}';") == "1")

# ---------- B. 时间推进：节点递增 ----------
rewind(REFUND, 31)
st, r = traces_of(MEMBER, REFUND)
view = data_of((st, r)) or {}
nodes = view.get("nodes") or []
check("31 小时前 4 个节点", len(nodes) == 4, nodes)
check("最新节点「派送中」", view.get("statusText") == "派送中" and view.get("statusCode") == "DELIVERING", view)
times = [n["nodeTime"] for n in nodes]
check("节点按时间倒序", times == sorted(times, reverse=True), times)
# 上界对齐服务端时钟：容器固定 TZ=Asia/Shanghai，而 CI runner 是 UTC，
# 直接拿脚本本地时间比较会差 8 小时误判。syncedAt 是本次同步的服务端时刻，最可靠。
server_now = str(view.get("syncedAt") or "")[:19]
check("节点全部不晚于服务端当前时间",
      bool(server_now) and all(str(t) <= server_now for t in times),
      {"syncedAt": server_now, "times": times})

rewind(REFUND, 40)
st, r = traces_of(MEMBER, REFUND)
view = data_of((st, r)) or {}
nodes = view.get("nodes") or []
check("40 小时前 5 个节点", len(nodes) == 5, nodes)
check("签收节点文案「商家已签收」",
      nodes and nodes[0]["statusCode"] == "SIGNED" and view.get("statusText") == "商家已签收", view)
check("未收货时 received=false", view.get("received") is False, view)

# ---------- C. 商家收货即终态 ----------
st, r = call("POST", f"/api/admin/refunds/{REFUND}/receive", token=ADMIN)
check("商家确认收货并退款", code_of((st, r)) == 0, r)

st, r = traces_of(MEMBER, REFUND)
view = data_of((st, r)) or {}
check("收货后 received=true 且有收货时间",
      view.get("received") is True and bool(view.get("receiveTime")), view)
synced_before = db_query(f"SELECT return_trace_synced_at FROM oms_refund WHERE id={REFUND};")
st, r = call("POST", f"/api/admin/refunds/{REFUND}/return-traces/sync", token=ADMIN)
check("已收货 sync added=0", (data_of((st, r)) or {}).get("added") == 0, r)
check("已收货不再刷新同步时间",
      db_query(f"SELECT return_trace_synced_at FROM oms_refund WHERE id={REFUND};") == synced_before)

# ---------- D. 仅退款单不可查 ----------
ORDER2 = paid_order(MEMBER, [(SKU2, 1)])
ITEMS2 = order_items(MEMBER, ORDER2)
st, r = call("POST", f"/api/orders/{ORDER2}/refunds",
             {"type": 1, "items": [{"orderItemId": ITEMS2[0]["id"], "quantity": 1}],
              "reason": "不想要了"}, MEMBER)
ONLY_REFUND = (data_of((st, r)) or {}).get("id")
st, r = traces_of(MEMBER, ONLY_REFUND)
view = data_of((st, r)) or {}
check("仅退款单 trackable=false", view.get("trackable") is False, view)
check("仅退款文案「仅退款无需寄回」", view.get("statusText") == "仅退款无需寄回", view)
check("仅退款单无节点", view.get("nodes") == [], view)

# ---------- E. 换货单同样可查 ----------
SKU3 = pick_skus(3)[2]
ORDER3 = paid_order(MEMBER, [(SKU3, 1)])
ITEMS3 = order_items(MEMBER, ORDER3)
check("换货单订单已发货", code_of(ship_order(ORDER3, 3)) == 0)
st, r = call("POST", f"/api/orders/{ORDER3}/refunds",
             {"type": 3, "items": [{"orderItemId": ITEMS3[0]["id"], "quantity": 1}],
              "reason": "尺码不合适"}, MEMBER)
EXCHANGE = (data_of((st, r)) or {}).get("id")
call("POST", f"/api/admin/refunds/{EXCHANGE}/approve", token=ADMIN)
call("PUT", f"/api/refunds/{EXCHANGE}/return",
     {"company": "中通快递", "trackingNo": "ZT" + str(int(time.time()))[-8:]}, MEMBER)
st, r = traces_of(MEMBER, EXCHANGE)
view = data_of((st, r)) or {}
check("换货单可查退货轨迹", view.get("trackable") is True
      and view.get("refundType") == 3 and len(view.get("nodes") or []) == 1, view)
check("换货文案同为「买家已寄出」", view.get("statusText") == "买家已寄出", view)

# ---------- F. 权限与列表口径 ----------
st, r = traces_of(None, REFUND)
check("未登录查退货轨迹 401", st == 401, (st, r))
st, r = traces_of(OTHER, REFUND)
check("他人售后单按「售后单不存在」拒绝", code_of((st, r)) == 1000 and "售后单不存在" in str(r), r)
st, r = call("GET", f"/api/admin/refunds/{REFUND}/return-traces", token=MEMBER)
check("会员调管理端退货轨迹被拒", st in (401, 403) or code_of((st, r)) != 0, (st, r))
st, r = call("GET", f"/api/admin/refunds/{REFUND}/return-traces")
check("未登录调管理端退货轨迹 401", st == 401, (st, r))
st, r = call("GET", f"/api/admin/refunds/999999/return-traces", token=ADMIN)
check("管理端查不存在售后单报业务错误", code_of((st, r)) == 1000, (st, r))

st, r = call("GET", f"/api/orders/{ORDER}/refunds", token=MEMBER)
rows = data_of((st, r)) or []
check("售后列表不带轨迹字段",
      all("nodes" not in row and "returnTraces" not in row for row in rows), rows[:1])
check("售后列表保留退货物流三要素",
      rows and rows[0].get("returnTrackingNo") == TRACKING_NO, rows[:1])

st, r = traces_of(MEMBER, REFUND)
view = data_of((st, r)) or {}
check("视图字段齐全",
      {"refundId", "refundNo", "refundType", "company", "trackingNo", "returnTime",
       "receiveTime", "received", "trackable", "syncedAt", "statusCode", "statusText",
       "nodes"} <= set(view.keys()), sorted(view.keys()))

print()
passed = sum(RESULTS)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
