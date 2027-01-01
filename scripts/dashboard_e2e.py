#!/usr/bin/env python3
"""M26 运营看板回归（接口层，模拟管理端工作台的一次请求 + 卖家取数口径）。

覆盖：
  权限   —— 未登录 401、游客/会员令牌访问 /api/admin/** 被拒
  参数   —— days 缺省=7、1/30 档位、越界(0/999)回落 7、range 起止日期
  结构   —— 一次返回 range/metrics/previous/compare/trend/hotProducts/lowStock/todos/orderTotal/statusCounts/salesAmount
  口径   —— GMV 增量=三张实付之和、付款单/下单数/客单价/转化率、净 GMV=GMV-区间退款、退款率、GMV 含退款单
  趋势   —— 点数=天数、日期连续升序、末日=今天、各日之和分别等于 GMV 与付款单数
  环比   —— 上期为 0 返回 null；订单前移 8 天后进上期，7 天 GMV 减少、30 天不变
  待办   —— 待发货随付款 +3、整单退款后 -1；低库存 SKU 数=低库存列表口径
  热销   —— 按已付款件数聚合，目标 SPU 件数增量与下单一致，金额=件数×单价
  低库存 —— 可售(stock-locked)<=阈值才进榜，补货后消失，禁用 SKU 不参与
  资产   —— 累计订单数与状态分布之和对齐、累计交易额只算 1/2/3
  会员   —— 新注册会员与收藏、足迹计入区间

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis 就绪
    bash scripts/dev.sh demo                    # 演示商品有库存
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库核对与时间前移用，缺 docker 时跳过该组）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import date, datetime, timedelta
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
TWO = Decimal("0.01")
ONE = Decimal("0.1")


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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    return (pair[1] or {}).get("data") or {}


def code_of(pair):
    return (pair[1] or {}).get("code")


def dec(value):
    return Decimal(str(value if value is not None else 0)).quantize(TWO)


def dec1(value):
    return Decimal(str(value if value is not None else 0)).quantize(ONE)


def db_query(sql):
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


DB = db_query("SELECT 1;") == "1"


def overview(days=None, token=None):
    path = "/api/admin/dashboard" if days is None else f"/api/admin/dashboard?days={days}"
    return data_of(call("GET", path, token=token))


def pick_skus(count):
    """挑有货的 SKU：多套回归会把前面的商品买空，不能固定取第一条。

    先按 stock>=8 挑；不够再放宽到 stock>=4（本脚本最多一次买 3 件），
    实在没有才报错让调用方去跑 dev.sh demo。
    """
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    records = data_of((_, r)).get("records", [])
    for floor in (8, 4):
        picked = []
        for spu in records:
            _, d = call("GET", f"/api/mall/spus/{spu['id']}")
            for sku in data_of((_, d)).get("skus", []):
                if sku.get("stock", 0) >= floor:
                    picked.append((spu["id"], sku))
                    break
            if len(picked) >= count:
                return picked
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"dashboard-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return data_of((_, r)).get("token")


def new_member(nickname):
    phone = "135%08d" % random.randint(0, 99999999)
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc12345", "nickname": nickname})
    return data_of((_, r))


def order_of(token, lines, pay=True):
    """按 [(sku, qty)] 下单（可选支付），返回 (orderId, payAmount)。"""
    for sku, qty in lines:
        call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": sorted({s["id"] for s, _ in lines})}, token)
    order_id = data_of((_, r))["orderId"]
    pay_amount = dec(data_of((_, r))["payAmount"])
    if pay:
        call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id, pay_amount


print("=" * 60)
print("易宸商城 · 运营看板（M26）回归")
print("=" * 60)

# ---------- A. 权限 ----------
st, r = call("GET", "/api/admin/dashboard")
check("未登录访问看板 401", st == 401, (st, r))
GUEST = new_guest()
st, r = call("GET", "/api/admin/dashboard", token=GUEST)
check("游客访问看板被拒", st in (401, 403) or code_of((st, r)) != 0, (st, r))
MEMBER = new_member("看板会员")
st, r = call("GET", "/api/admin/dashboard", token=MEMBER.get("accessToken"))
check("会员访问看板被拒（仅 ADMIN）", st in (401, 403) or code_of((st, r)) != 0, (st, r))

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), r)

# ---------- B. 参数归一与结构 ----------
base = overview(token=ADMIN)
check("默认区间 7 天", base.get("range", {}).get("days") == 7
      and base["range"].get("label") == "近 7 天", base.get("range"))
# 区间右端必须取服务端（MySQL 容器 TZ=Asia/Shanghai）的「今天」：CI runner 是 UTC，
# 用本机 date.today() 会在 UTC 16:00 后（北京次日 00:00~08:00）与容器差一天。
db_today = db_query("SELECT curdate();") if DB else None
today = date.fromisoformat(db_today) if db_today else date.today()
check("区间右端为今天、左端为 7 天前",
      base["range"].get("endDate") == today.isoformat()
      and base["range"].get("startDate") == (today - timedelta(days=6)).isoformat(), base.get("range"))

d1 = overview(1, ADMIN)
d30 = overview(30, ADMIN)
check("days=1 返回今天单点", d1.get("range", {}).get("days") == 1 and len(d1.get("trend") or []) == 1
      and d1["range"]["label"] == "今天"
      and d1["range"]["startDate"] == d1["range"]["endDate"] == today.isoformat(), d1.get("range"))
check("days=30 返回 30 个点且文案「近 30 天」",
      d30.get("range", {}).get("days") == 30 and len(d30.get("trend") or []) == 30
      and d30["range"]["label"] == "近 30 天", d30.get("range"))
check("days=0 回落 7 天", overview(0, ADMIN).get("range", {}).get("days") == 7)
check("days=999 回落 7 天", overview(999, ADMIN).get("range", {}).get("days") == 7)

top_keys = {"range", "metrics", "prev", "trend", "hotProducts", "lowStock", "todos",
            "orderTotal", "statusCounts", "salesAmount"}
check("返回体字段齐全", top_keys <= set(base.keys()), sorted(base.keys()))
metrics = base.get("metrics") or {}
check("metrics 含净额/退款/会员/收藏/足迹/环比",
      {"gmv", "netGmv", "orders", "paidOrders", "aov", "payRate", "refundAmount", "refundRate",
       "newMembers", "favorites", "viewUsers", "compare"} <= set(metrics.keys()), sorted(metrics.keys()))
check("statusCounts 覆盖 7 个状态", set((base.get("statusCounts") or {}).keys())
      == {"0", "1", "2", "3", "4", "5", "6"}, base.get("statusCounts"))

# ---------- C. 造数：3 张已付款 + 1 张未付款 ----------
SKUS = pick_skus(3)
S1, SPU1 = SKUS[0][1], SKUS[0][0]
S2 = SKUS[1][1]
S3 = SKUS[2][1]
check("挑到 3 个有货 SKU", len(SKUS) == 3 and all(s.get("stock", 0) >= 4 for _, s in SKUS), SKUS)

GUEST2 = new_guest()
O1, P1 = order_of(GUEST2, [(S1, 2)])
O2, P2 = order_of(GUEST2, [(S2, 1)])
O3, P3 = order_of(GUEST2, [(S3, 3)])
O4, P4 = order_of(GUEST2, [(S1, 1)], pay=False)
check("三张订单已支付(1)",
      all((data_of(call("GET", f"/api/orders/{o}", token=GUEST2)) or {}).get("status") == 1
          for o in (O1, O2, O3)), (O1, O2, O3))
check("第四张保持待支付(0)",
      (data_of(call("GET", f"/api/orders/{O4}", token=GUEST2)) or {}).get("status") == 0)

after = overview(token=ADMIN)
m_after = after["metrics"]
paid_sum = P1 + P2 + P3

check("GMV 增量=三张实付之和",
      dec(m_after["gmv"]) - dec(metrics["gmv"]) == paid_sum,
      (metrics["gmv"], m_after["gmv"], str(paid_sum)))
check("付款订单 +3", m_after["paidOrders"] - metrics["paidOrders"] == 3,
      (metrics["paidOrders"], m_after["paidOrders"]))
check("下单数 +4（含未付款）", m_after["orders"] - metrics["orders"] == 4,
      (metrics["orders"], m_after["orders"]))
check("支付转化率=付款单/下单数（1 位小数）",
      dec1(m_after["payRate"])
      == (Decimal(m_after["paidOrders"]) * 100 / Decimal(m_after["orders"])).quantize(ONE),
      (m_after["payRate"], m_after["paidOrders"], m_after["orders"]))
check("客单价=GMV/付款单数（2 位小数）",
      dec(m_after["aov"]) == (dec(m_after["gmv"]) / Decimal(m_after["paidOrders"])).quantize(TWO),
      (m_after["aov"], m_after["gmv"], m_after["paidOrders"]))
check("净 GMV=GMV-区间已退款（不小于 0）",
      dec(m_after["netGmv"]) == max(dec(m_after["gmv"]) - dec(m_after["refundAmount"]), Decimal("0.00")),
      (m_after["netGmv"], m_after["gmv"], m_after["refundAmount"]))
check("待办「待发货」+3", after["todos"]["pendingShip"] - base["todos"]["pendingShip"] == 3,
      (base["todos"], after["todos"]))

# ---------- D. 趋势 ----------
trend = after.get("trend") or []
check("7 天趋势 7 个点", len(trend) == 7, len(trend))
dates = [p["date"] for p in trend]
check("趋势日期连续升序", dates == [(today - timedelta(days=6 - i)).isoformat() for i in range(7)], dates)
check("趋势末日为今天", dates[-1] == today.isoformat(), dates[-1])
check("趋势各日 GMV 之和=区间 GMV",
      sum(dec(p["gmv"]) for p in trend) == dec(m_after["gmv"]),
      (str(sum(dec(p["gmv"]) for p in trend)), m_after["gmv"]))
check("趋势各日单量之和=区间付款单数",
      sum(int(p["orders"]) for p in trend) == int(m_after["paidOrders"]),
      (sum(int(p["orders"]) for p in trend), m_after["paidOrders"]))
check("今天这一柱包含刚下的三张",
      dec(trend[-1]["gmv"]) >= paid_sum and int(trend[-1]["orders"]) >= 3, trend[-1])

# ---------- E. 热销（按已付款件数） ----------
def hot_map(ov):
    return {int(p["spuId"]): (int(p["quantity"]), dec(p["amount"])) for p in (ov.get("hotProducts") or [])}


# 不在榜时按「0 件 / 0.00 元」兜底：TWO 是量化精度，不能当零用（差 0.01 会误判）
ZERO = Decimal("0.00")
hot_before, hot_after = hot_map(base), hot_map(after)
s1_qty = hot_after.get(SPU1, (0, ZERO))[0] - hot_before.get(SPU1, (0, ZERO))[0]
s1_amount = hot_after.get(SPU1, (0, ZERO))[1] - hot_before.get(SPU1, (0, ZERO))[1]
check("热销榜目标 SPU 件数 +2（未付款那单不计）", s1_qty == 2, (hot_before.get(SPU1), hot_after.get(SPU1)))
check("热销金额增量=件数×该 SKU 单价", s1_amount == (dec(S1["price"]) * 2).quantize(TWO),
      (str(s1_amount), S1["price"]))
check("热销榜最多 5 条且件数降序",
      len(after.get("hotProducts") or []) <= 5
      and [p["quantity"] for p in after["hotProducts"]]
      == sorted([p["quantity"] for p in after["hotProducts"]], reverse=True),
      after.get("hotProducts"))

# ---------- F. 整单退款：GMV 不变、净额扣减 ----------
st, r = call("POST", f"/api/orders/{O3}/refund", {"reason": "看板回归退款"}, GUEST2)
refund_id = (data_of((st, r)) or {}).get("id")
check("买家申请整单退款", code_of((st, r)) == 0 and bool(refund_id), r)
st, r = call("POST", f"/api/admin/refunds/{refund_id}/approve", token=ADMIN)
check("管理员审核通过", code_of((st, r)) == 0, r)

refunded = overview(token=ADMIN)
m_ref = refunded["metrics"]
check("GMV 不因退款回退（含退款单）", dec(m_ref["gmv"]) == dec(m_after["gmv"]),
      (m_after["gmv"], m_ref["gmv"]))
check("区间退款额=退款单金额",
      dec(m_ref["refundAmount"]) - dec(m_after["refundAmount"]) == P3,
      (m_after["refundAmount"], m_ref["refundAmount"], str(P3)))
check("净 GMV=GMV-退款额", dec(m_ref["netGmv"]) == (dec(m_ref["gmv"]) - dec(m_ref["refundAmount"])).quantize(TWO),
      (m_ref["netGmv"], m_ref["gmv"], m_ref["refundAmount"]))
check("退款率=退款额/GMV（1 位小数）",
      dec1(m_ref["refundRate"]) == (dec(m_ref["refundAmount"]) * 100 / dec(m_ref["gmv"])).quantize(ONE),
      (m_ref["refundRate"], m_ref["refundAmount"], m_ref["gmv"]))
check("商品销量不回退（热销件数不变）",
      hot_map(refunded).get(SPU1, (0, TWO))[0] == hot_after.get(SPU1, (0, TWO))[0],
      (hot_after.get(SPU1), hot_map(refunded).get(SPU1)))
check("订单转已退款(6)", str(refunded["statusCounts"]["6"]) == str(int(after["statusCounts"]["6"]) + 1),
      (after["statusCounts"], refunded["statusCounts"]))
check("待办「待发货」回落到 +2", refunded["todos"]["pendingShip"] - base["todos"]["pendingShip"] == 2,
      (base["todos"], refunded["todos"]))
check("累计交易额只算 1/2/3（退款单被剔除）",
      dec(refunded["salesAmount"]) - dec(base["salesAmount"]) == P1 + P2,
      (base["salesAmount"], refunded["salesAmount"], str(P1 + P2)))

# ---------- G. 环比：上期无数据为 null，前移 8 天后进上期 ----------
check("环比一致性：上期 GMV 为 0 时 compare.gmv 为 null，否则有值",
      (dec(refunded["prev"]["gmv"]) == Decimal("0.00")) == (m_ref["compare"]["gmv"] is None),
      (refunded["prev"]["gmv"], m_ref["compare"]["gmv"]))
check("上期口径与本期同结构（prev 只带指标与环比空位）",
      {"gmv", "paidOrders", "orders", "aov"} <= set(refunded["prev"].keys())
      and dec(refunded["prev"]["gmv"]) >= Decimal("0.00"), refunded["prev"])

if DB:
    db_exec(f"UPDATE oms_order SET created_at = NOW() - INTERVAL 8 DAY, pay_time = NOW() - INTERVAL 8 DAY "
            f"WHERE id = {O2};")
    moved = overview(token=ADMIN)
    check("订单前移 8 天后 7 天 GMV 减 O2", dec(moved["metrics"]["gmv"]) == (dec(m_ref["gmv"]) - P2).quantize(TWO),
          (m_ref["gmv"], moved["metrics"]["gmv"], str(P2)))
    check("同期 30 天 GMV 不变（前移到底仍在 30 天内）",
      dec(overview(30, ADMIN)["metrics"]["gmv"]) == dec(d30["metrics"]["gmv"]) + paid_sum,
          (d30["metrics"]["gmv"], overview(30, ADMIN)["metrics"]["gmv"]))
    check("上期有了 O2，环比不再为 null", moved["metrics"]["compare"]["gmv"] is not None
          and dec(moved["prev"]["gmv"]) >= P2, (moved["prev"], moved["metrics"]["compare"]))
    check("前移后今天那柱少了 O2", int(moved["trend"][-1]["orders"]) <= int(trend[-1]["orders"]),
          (trend[-1], moved["trend"][-1]))
else:
    print("[SKIP] 未连上 MySQL，跳过时间前移与环比上期校验")

# ---------- H. 低库存：可售口径与补货消失 ----------
low_before = base.get("lowStock") or []
if DB:
    target = db_query("SELECT id FROM pms_sku WHERE deleted=0 AND status=1 "
                      "AND stock - locked_stock > 10 ORDER BY id ASC LIMIT 1;")
    if target:
        tid = int(target)
        db_exec(f"UPDATE pms_sku SET stock = 4, locked_stock = 1 WHERE id = {tid};")
        low = overview(token=ADMIN)
        row = next((x for x in (low.get("lowStock") or []) if int(x["skuId"]) == tid), None)
        check("可售 3 的 SKU 进低库存榜", row is not None, (tid, low.get("lowStock"))[:1] + (str(low.get("lowStock"))[:160],))
        check("低库存返回可售与锁定数", row and int(row["available"]) == 3 and int(row["locked"]) == 1, row)
        check("低库存待办随榜变化", int(low["todos"]["lowStockCount"]) >= 1
              and int(low["todos"]["lowStockCount"]) >= len(low["lowStock"]), low["todos"])
        check("低库存按可售升序", [int(x["available"]) for x in low["lowStock"]]
              == sorted(int(x["available"]) for x in low["lowStock"]), low.get("lowStock"))
        check("低库存每条可售都 <= 10", all(int(x["available"]) <= 10 for x in low["lowStock"]),
              low.get("lowStock"))
        db_exec(f"UPDATE pms_sku SET stock = 60, locked_stock = 0 WHERE id = {tid};")
        check("补货后该 SKU 退出榜单",
              all(int(x["skuId"]) != tid for x in (overview(token=ADMIN).get("lowStock") or [])), tid)

        db_exec(f"UPDATE pms_sku SET status = 0 WHERE id = {tid}; UPDATE pms_sku SET stock = 0 WHERE id = {tid};")
        check("禁用 SKU 不参与低库存",
              all(int(x["skuId"]) != tid for x in (overview(token=ADMIN).get("lowStock") or [])), tid)
        db_exec(f"UPDATE pms_sku SET status = 1, stock = 60 WHERE id = {tid};")
    else:
        print("[SKIP] 没有可售库存充足的 SKU，跳过低库存用例")
else:
    print("[SKIP] 未连上 MySQL，跳过低库存用例")

# ---------- I. 会员 / 收藏 / 足迹计入区间 ----------
member = new_member("看板新增会员")
MTOKEN = member.get("accessToken")
check("注册会员拿到令牌", bool(MTOKEN), member)
spu_for_visit = SPU1
call("POST", f"/api/favorites/{spu_for_visit}", None, MTOKEN)
call("POST", f"/api/footprints/{spu_for_visit}", None, MTOKEN)
member_view = overview(token=ADMIN)
check("新增会员计入区间", member_view["metrics"]["newMembers"] - m_ref["newMembers"] >= 1,
      (m_ref["newMembers"], member_view["metrics"]["newMembers"]))
check("收藏数计入区间", member_view["metrics"]["favorites"] - m_ref["favorites"] >= 1,
      (m_ref["favorites"], member_view["metrics"]["favorites"]))
check("浏览人数计入区间", member_view["metrics"]["viewUsers"] - m_ref["viewUsers"] >= 1,
      (m_ref["viewUsers"], member_view["metrics"]["viewUsers"]))

# ---------- J. 资产口径与数据一致性 ----------
check("累计订单数=状态分布之和",
      int(member_view["orderTotal"]) == sum(int(v) for v in member_view["statusCounts"].values()),
      (member_view["orderTotal"], member_view["statusCounts"]))
if DB:
    # 管理端看板是「当前登录店铺」的视角（平台自营 = tenant_id 0），SQL 侧必须同口径，
    # 否则前序套/子店残留的订单会让全库统计比接口多。
    db_total = db_query("SELECT COUNT(*) FROM oms_order WHERE deleted = 0 AND tenant_id = 0;")
    check("累计订单数与库内一致", str(member_view["orderTotal"]) == db_total,
          (member_view["orderTotal"], db_total))
    db_sales = dec(db_query("SELECT COALESCE(SUM(pay_amount),0) FROM oms_order "
                            "WHERE deleted = 0 AND tenant_id = 0 AND status IN (1,2,3);"))
    check("累计交易额与库内一致", dec(member_view["salesAmount"]) == db_sales,
          (member_view["salesAmount"], str(db_sales)))

check("待办四项都是非负整数",
      all(int(member_view["todos"][k]) >= 0 for k in
          ("pendingShip", "pendingRefund", "pendingReship", "pendingDiffPay", "lowStockCount")),
      member_view["todos"])

# ---------- K. 店铺结算对账（M51） ----------
print("\n=== K. 店铺结算对账（M51）===")


def iso(d):
    return d.isoformat()


def settlement_list(query="", token=ADMIN):
    return call("GET", "/api/admin/settlements" + query, None, token)


def create_settlement(start, end, remark=None, token=ADMIN):
    body = {"periodStart": start, "periodEnd": end}
    if remark is not None:
        body["remark"] = remark
    return call("POST", "/api/admin/settlements", body, token)


st, r = call("GET", "/api/admin/settlements")
check("未登录访问结算列表被拒", st == 401, st)

first_of_month = today.replace(day=1)
prev_month_start = (first_of_month - timedelta(days=1)).replace(day=1)
s_yesterday = today - timedelta(days=1)
s_tomorrow = today + timedelta(days=1)

base = data_of(settlement_list("?pageNo=1&pageSize=5"))
check("结算列表结构", isinstance(base.get("records"), list) and "total" in base, base)

# 含今天的区间：partial 必须为 true，金额与库内同口径
st, r = create_settlement(iso(s_yesterday), iso(s_tomorrow), "M51 进行中区间")
live = data_of((st, r))
check("生成结算单成功", code_of((st, r)) == 0, r)
check("新单为待确认", live.get("status") == 0 and live.get("statusLabel") == "待确认", live)
check("单号 ST+日期+6 位序号",
      str(live.get("settleNo", "")).startswith("ST") and len(str(live.get("settleNo", ""))) == 16,
      live.get("settleNo"))
check("区间含今天时 partial=true", live.get("partial") is True, live)
check("默认佣金率为 0、应结=净额",
      dec(live.get("commissionRate")) == 0 and dec(live.get("commissionAmount")) == 0
      and dec(live.get("settleAmount")) == dec(live.get("netGmv")), live)

live_id = live.get("id")
created_ids = [live_id] if live_id else []

if DB:
    lo = f"{iso(s_yesterday)} 00:00:00"
    hi = f"{iso(s_tomorrow)} 00:00:00"
    db_gmv = dec(db_query(f"SELECT COALESCE(SUM(pay_amount),0) FROM oms_order WHERE deleted=0 "
                          f"AND tenant_id=0 AND pay_time >= '{lo}' AND pay_time < '{hi}';"))
    db_orders = int(db_query(f"SELECT COUNT(*) FROM oms_order WHERE deleted=0 AND tenant_id=0 "
                             f"AND pay_time >= '{lo}' AND pay_time < '{hi}';"))
    db_refund = dec(db_query(f"SELECT COALESCE(SUM(amount),0) FROM oms_refund WHERE deleted=0 "
                             f"AND status=1 AND tenant_id=0 AND refund_time >= '{lo}' "
                             f"AND refund_time < '{hi}';"))
    db_refund_count = int(db_query(f"SELECT COUNT(*) FROM oms_refund WHERE deleted=0 "
                                   f"AND status=1 AND tenant_id=0 AND refund_time >= '{lo}' "
                                   f"AND refund_time < '{hi}';"))
    check("GMV 与库内一致（pay_time 口径）", dec(live.get("gmv")) == db_gmv, (live.get("gmv"), db_gmv))
    check("订单数与库内一致", int(live.get("orderCount")) == db_orders, (live.get("orderCount"), db_orders))
    check("退款金额与库内一致", dec(live.get("refundAmount")) == db_refund,
          (live.get("refundAmount"), db_refund))
    check("退款单数与库内一致", int(live.get("refundCount")) == db_refund_count,
          (live.get("refundCount"), db_refund_count))
    check("净 GMV = max(GMV-退款,0)",
          dec(live.get("netGmv")) == max(db_gmv - db_refund, Decimal("0")).quantize(TWO),
          (live.get("netGmv"), str(db_gmv), str(db_refund)))
else:
    print("[SKIP] 未连上 MySQL，跳过结算金额对账")

st, r = create_settlement(iso(s_yesterday), iso(s_tomorrow))
check("同区间重复生成被拒",
      code_of((st, r)) == 1000 and str(live.get("settleNo")) in str(r.get("msg")), r)
st, r = create_settlement(iso(today), iso(s_tomorrow))
check("部分重叠也被拒", code_of((st, r)) == 1000 and "重叠" in str(r.get("msg")), r)
st, r = create_settlement(iso(today), iso(today))
check("开始=结束被拒", code_of((st, r)) == 1000 and "必须早于" in str(r.get("msg")), r)
st, r = create_settlement(iso(today - timedelta(days=400)), iso(today))
check("跨度超 366 天被拒", code_of((st, r)) == 1000 and "366" in str(r.get("msg")), r)
st, r = create_settlement(iso(today), iso(today + timedelta(days=2)))
check("结束晚于明天被拒", code_of((st, r)) == 1000 and "明天" in str(r.get("msg")), r)
st, r = create_settlement(iso(s_yesterday), iso(s_tomorrow), "x" * 201)
check("备注超长被拒", code_of((st, r)) == 1000 and "200" in str(r.get("msg")), r)

# 上月「整月」的末日是本月初一的前一天；若写到 first_of_month，月初当天会与本期单重叠（2027-01-01 CI 曾因此红）
st, r = create_settlement(iso(prev_month_start), iso(first_of_month - timedelta(days=1)), "M51 上个自然月")
prev = data_of((st, r))
check("上个自然月整月可生成", code_of((st, r)) == 0 and prev.get("partial") is False, r)
if prev.get("id"):
    created_ids.append(prev["id"])

st, r = call("PUT", f"/api/admin/settlements/{live_id}/void", None, ADMIN)
voided = data_of((st, r))
check("作废成功且状态=2", code_of((st, r)) == 0 and voided.get("status") == 2
      and voided.get("statusLabel") == "已作废", voided)
check("作废留痕操作人", bool(voided.get("settledBy")) and bool(voided.get("settledAt")), voided)

st, r = create_settlement(iso(s_yesterday), iso(s_tomorrow), "M51 重新生成")
again = data_of((st, r))
check("作废后可重生成同区间", code_of((st, r)) == 0 and again.get("id") != live_id
      and again.get("settleNo") != live.get("settleNo"), r)
again_id = again.get("id")
if again_id:
    created_ids.append(again_id)

st, r = call("PUT", f"/api/admin/settlements/{again_id}/confirm", None, ADMIN)
confirmed = data_of((st, r))
check("确认成功且状态=1", code_of((st, r)) == 0 and confirmed.get("status") == 1
      and confirmed.get("statusLabel") == "已确认", confirmed)
st, r = call("PUT", f"/api/admin/settlements/{again_id}/confirm", None, ADMIN)
check("已确认单不能再确认", code_of((st, r)) == 1000 and "只有待确认" in str(r.get("msg")), r)
st, r = call("PUT", f"/api/admin/settlements/{again_id}/void", None, ADMIN)
check("已确认单不能作废", code_of((st, r)) == 1000, r)

listed = data_of(settlement_list("?status=1&pageNo=1&pageSize=50"))
check("状态筛选只返回已确认",
      bool(listed.get("records")) and all(int(x["status"]) == 1 for x in listed.get("records")),
      listed.get("records"))
from_only = data_of(settlement_list(f"?from={iso(first_of_month)}&pageNo=1&pageSize=50"))
check("from 过滤按开始日期生效",
      all(x["periodStart"] >= iso(first_of_month) for x in from_only.get("records", [])),
      from_only.get("records"))

detail = data_of(call("GET", f"/api/admin/settlements/{again_id}", None, ADMIN))
check("详情字段齐全",
      all(k in detail for k in ("settleNo", "periodStart", "periodEnd", "orderCount", "gmv",
                                "refundCount", "refundAmount", "netGmv", "commissionRate",
                                "commissionAmount", "settleAmount", "status", "partial")), detail)
st, r = call("GET", "/api/admin/settlements/999999", None, ADMIN)
check("不存在的单报业务错误", code_of((st, r)) == 1000 and "不存在" in str(r.get("msg")), r)

# ---------- L. 导出结算单（M52） ----------
print("\n--- L. 导出结算单 ---")

st, _, body = raw_get("/api/admin/settlements/export")
check("未登录导出被拒（401）", st == 401, st)

st, headers, body = raw_get("/api/admin/settlements/export", ADMIN)
ctype = headers.get("Content-Type", "")
disp = headers.get("Content-Disposition", "")
check("导出返回 200 + text/csv", st == 200 and ctype.startswith("text/csv"), f"{st} {ctype}")
check("Content-Disposition 带 settlements-*.csv",
      "attachment" in disp and "settlements-" in disp and disp.endswith('.csv"'), disp)
check("正文以 UTF-8 BOM 开头", body[:3] == b"\xef\xbb\xbf", body[:6])

lines = body.decode("utf-8-sig").splitlines()
expected_headers = ("settleNo,periodStart,periodEnd,orderCount,gmv,refundCount,refundAmount,netGmv,"
                    "commissionRate,commissionAmount,settleAmount,statusLabel,settledBy,settledAt,remark")
check("表头 15 列与设计一致", lines[0] == expected_headers, lines[0][:120])

db_total = db_query("SELECT COUNT(*) FROM mkt_settlement WHERE deleted = 0 AND tenant_id = 0;")
check("行数与库内结算单数一致", db_total is not None and str(len(lines) - 1) == db_total,
      f"导出 {len(lines) - 1} 行 / 库内 {db_total}")
check("佣金率都是四位小数",
      all(len(r.split(",")[8].split(".")[-1]) == 4 for r in lines[1:] if len(r.split(",")) > 9),
      lines[1][:140] if len(lines) > 1 else "空表")

st, _, body = raw_get("/api/admin/settlements/export?status=1", ADMIN)
rows = body.decode("utf-8-sig").splitlines()[1:]
check("status=1 过滤后每行都是已确认",
      all(r.split(",")[11] == "已确认" for r in rows), len(rows))

st, _, body = raw_get("/api/admin/settlements/export?status=3", ADMIN)
check("非法结算状态被拒", "非法结算状态" in json.loads(body.decode()).get("msg", ""), body[:100])
st, _, body = raw_get("/api/admin/settlements/export?from=2026-12-31&to=2026-12-01", ADMIN)
check("起止日期倒挂被拒", json.loads(body.decode()).get("msg") == "开始日期不能晚于结束日期",
      body[:100])

# 自清理：本轮生成的单直接删掉（含已确认的），否则重复执行会撞区间
if DB and created_ids:
    ids = ",".join(str(i) for i in created_ids if i)
    if ids:
        db_exec(f"DELETE FROM mkt_settlement WHERE id IN ({ids});")
        left = db_query(f"SELECT COUNT(*) FROM mkt_settlement WHERE id IN ({ids});")
        check("本轮结算单已清理", left == "0", left)
else:
    print("[SKIP] 未连上 MySQL，结算单留在库里（下次跑可能撞区间）")

print()
passed = sum(RESULTS)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
