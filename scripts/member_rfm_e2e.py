#!/usr/bin/env python3
"""M67 会员 RFM 分层（纯读 · 零 DDL）回归（第 43 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（summary / members / profile 三个读口都拦住）
  基线   —— 取造数前的汇总与九群，之后所有断言都按「与本套基线做差」判
  造数   —— 自建 1 个商品 2 个 SKU（¥1000 / ¥10），注册 9 个会员并按设计下 24 单，
             再按会员逐个 SQL 前移 pay_time 把 R 打进「近 / 远」两侧
  口径   —— 全退单（refunded = pay）不进 F/M、部分退款按净额计（净额 = 实付 − 已退）
  恒等式 —— active + lapsed = memberTotal、Σ群人数 = memberTotal、Σ群净额 = amountTotal
  阈值   —— 用 SQL 独立复刻中位数（含偶数平均 + 四舍五入）与接口 thresholds 逐项相等
  分群   —— 用接口返回的阈值复算每个会员的群码，与所在群清单一致（排序键可整串复刻）
  归一   —— days 只认 30/90/180、limit 1~50、months 3/6/12、segment 未知回落 CHAMPION
  清单   —— 8 群按净额降序、LAPSED 按注册时间降序、limit 截断而 memberCount 不截断
  画像   —— 月点集恒 months 个且求和 = 同口径 SQL 净额、最近订单含已退款单、脏 id 报错
  清场   —— 删订单链 / 会员 / 积分账户 / 自建商品，汇总与九群对齐基线

口径：
  有效订单 = pay_amount − refunded_amount > 0（全退单既不算一次购买也不贡献金额）；
  R = 自然日差（今天买过 0、昨天买过 1），负数收敛为 0；
  阈值 = 活跃会员的**中位数**（偶数取中间两数算术平均，R/F 四舍五入取整、M 2 位小数），
        判定含等号（R ≤ 阈值算「近」、F ≥ 阈值算「高频」、M ≥ 阈值算「高价值」）；
  九群顺序固定 CHAMPION → LOYAL → POTENTIAL → AT_RISK → VALUE → KEEP → DEVELOP →
  HIBERNATE → LAPSED；LAPSED 不参与中位数计算、rDays 为 null、orders = 0。

前置：
    ./scripts/dev.sh start
    bash scripts/ci-e2e.sh 会自己起栈与播演示数据；手工跑需先
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V46（M67 零 DDL，不建表不加列不加索引）。
"""
import json
import math
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from decimal import Decimal, ROUND_HALF_UP

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
# TAG 必须定长 7 位：% 100000 补零，否则落到 3~4 位时手机号拼不满 11 位（v0.48.0 的坑）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
_PHONE_SEQ = 0

SEGMENTS = ["CHAMPION", "LOYAL", "POTENTIAL", "AT_RISK", "VALUE", "KEEP", "DEVELOP",
            "HIBERNATE", "LAPSED"]


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=60) as r:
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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def code_of(pair):
    return (pair[1] or {}).get("code")


def db_rows(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-N", "-B",
             "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=60,
        )
        if out.returncode != 0:
            return None
        return [line.split("\t") for line in out.stdout.strip().splitlines() if line.strip()]
    except Exception:
        return None


def db_scalar(sql):
    rows = db_rows(sql)
    if not rows or not rows[0]:
        return None
    return rows[0][0]


def sql_exec(sql):
    return subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-B",
         "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
        capture_output=True, text=True, timeout=60,
    )


def int_of(value, default=-1):
    """0 是合法值，不能用 `value or default` 判空（清场断言曾因此把 0 判成 -1）。"""
    return default if value is None else int(value)


def dec_of(value, default="0.00"):
    if value is None:
        return Decimal(default)
    return Decimal(str(value))


def money(value):
    return dec_of(value).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(label):
    """自注册独享会员（TAG 定长 7 位，手机号拼满 11 位）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"分群{label}-{TAG}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册分群测试会员失败：{phone} -> {st} {r}")
    member_id = db_scalar(f"select id from ums_member where phone = '{phone}' and deleted = 0;")
    if not member_id:
        sys.exit(f"注册成功但查不到会员：{phone}")
    return int(member_id), token


# ---------- 视图接口 ----------
def summary(days=None, token="__admin__"):
    query = "" if days is None else f"?days={days}"
    return call("GET", "/api/admin/members/rfm/summary" + query, None,
                ADMIN if token == "__admin__" else token)


def members(segment=None, days=None, limit=None, token="__admin__"):
    params = []
    if segment is not None:
        params.append(f"segment={segment}")
    if days is not None:
        params.append(f"days={days}")
    if limit is not None:
        params.append(f"limit={limit}")
    query = "" if not params else "?" + "&".join(params)
    return call("GET", "/api/admin/members/rfm/members" + query, None,
                ADMIN if token == "__admin__" else token)


def profile(member_id, days=None, months=None, token="__admin__"):
    params = []
    if days is not None:
        params.append(f"days={days}")
    if months is not None:
        params.append(f"months={months}")
    query = "" if not params else "?" + "&".join(params)
    return call("GET", f"/api/admin/members/rfm/members/{member_id}/profile" + query, None,
                ADMIN if token == "__admin__" else token)


def segment_of(view, code):
    for row in (view or {}).get("segments") or []:
        if row.get("code") == code:
            return row
    return None


def segment_count(view, code):
    row = segment_of(view, code)
    return 0 if row is None else int(row.get("memberCount") or 0)


# ---------- 阈值与分群的独立复刻（与 RfmService 同口径，改一边必红） ----------
def median_ints(values):
    if not values:
        return None
    ordered = sorted(values)
    n = len(ordered)
    if n % 2 == 1:
        return ordered[n // 2]
    # Java Math.round(正数) = floor(x + 0.5)
    return int(math.floor((ordered[n // 2 - 1] + ordered[n // 2]) / 2 + 0.5))


def median_amounts(values):
    if not values:
        return None
    ordered = sorted(values)
    n = len(ordered)
    if n % 2 == 1:
        return ordered[n // 2].quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
    total = ordered[n // 2 - 1] + ordered[n // 2]
    return (total / 2).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)


def same_num(api_value, sql_value, as_money=False):
    """接口阈值与 SQL 复刻比对：两边都为空视为相等。

    空库（没有活跃会员）时接口把 rDays / fOrders / mAmount 都下发 null，SQL 侧空集也是空，
    但 money(None) 会兜成 0.00，直接用 money(api) == sql 会在干净库上误红（第 43 套实测）。
    """
    if api_value is None or sql_value is None:
        return api_value is None and sql_value is None
    return money(api_value) == sql_value if as_money else int(api_value) == int(sql_value)


def segment_by(r_days, orders, net, thresholds):
    r_thr = thresholds.get("rDays")
    f_thr = thresholds.get("fOrders")
    m_thr = thresholds.get("mAmount")
    r_near = r_thr is not None and r_days is not None and r_days <= int(r_thr)
    f_high = f_thr is None or int(orders) >= int(f_thr)
    m_high = m_thr is None or money(net) >= money(m_thr)
    if f_high and m_high:
        return "CHAMPION" if r_near else "LOYAL"
    if m_high:
        return "POTENTIAL" if r_near else "AT_RISK"
    if f_high:
        return "VALUE" if r_near else "KEEP"
    return "DEVELOP" if r_near else "HIBERNATE"


def active_rows_sql(days=90):
    """与 MemberRfmQueryMapper.orderAggBetween 同口径的活跃会员指标（只读，供阈值复算）。

    净额 > 0 必须放在 WHERE 里（mapper 如此）：这样 COUNT(*) 与 MAX(pay_time) 都只覆盖
    有效单——全退单既不进 F、也不参与 R 的取值。
    """
    rows = db_rows(
        "select o.user_id, count(*), "
        "round(sum(o.pay_amount - coalesce(o.refunded_amount, 0)), 2), "
        "datediff(curdate(), date(max(o.pay_time))) "
        "from oms_order o join ums_member mem on mem.id = o.user_id "
        "and mem.deleted = 0 and mem.tenant_id = o.tenant_id "
        "where o.deleted = 0 and o.tenant_id = 0 "
        "and o.pay_time is not null "
        f"and o.pay_time >= date_sub(now(), interval {days} day) and o.pay_time < now() "
        "and (o.pay_amount - coalesce(o.refunded_amount, 0)) > 0 "
        "group by o.user_id;"
    ) or []
    parsed = []
    for row in rows:
        parsed.append({
            "memberId": int(row[0]),
            "orders": int(row[1]),
            "net": money(row[2]),
            "rDays": max(0, int(row[3])),
        })
    return parsed


def member_metric(order_ids):
    """按 mapper 同口径现算某会员本套订单的 F / M / R，供「口径」断言做独立复刻。"""
    csv = ",".join(str(i) for i in order_ids)
    row = (db_rows(
        "select count(*), round(sum(pay_amount - coalesce(refunded_amount, 0)), 2), "
        "datediff(curdate(), date(max(pay_time))) "
        f"from oms_order where id in ({csv}) and deleted = 0 and pay_time is not null "
        "and (pay_amount - coalesce(refunded_amount, 0)) > 0;") or [["0", "0.00", "0"]])[0]
    return int(row[0]), money(row[1]), max(0, int(row[2]))


# ---------- 造数 ----------
def create_spu(category_id):
    """2 个 SKU：P 单价 ¥1000（高价值单）、Q 单价 ¥10（高频单），库存各 500 件。"""
    body = {
        "name": f"分群样品-{TAG}",
        "categoryId": category_id,
        "skus": [
            {"name": "分群P高价", "price": 1000.00, "stock": 500},
            {"name": "分群Q低价", "price": 10.00, "stock": 500},
        ],
    }
    st, r = call("POST", "/api/admin/spus", body, ADMIN)
    spu_id = data_of((st, r))
    if not spu_id:
        sys.exit(f"建测试商品失败：{st} {r}")
    rows = db_rows(f"select id from pms_sku where spu_id={spu_id} and deleted=0 order by id;") or []
    if len(rows) != 2:
        sys.exit(f"测试商品 SKU 数不对：{rows}")
    return spu_id, [int(row[0]) for row in rows]


def first_leaf_category_id():
    value = db_scalar("select id from pms_category where deleted = 0 and status = 1 "
                      "and parent_id > 0 order by id limit 1;")
    if not value:
        sys.exit("没有可用的叶子分类，请先播演示数据")
    return int(value)


def buy(token, sku_id, quantity=1):
    added = call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    if code_of(added) != 0:
        sys.exit(f"加购失败：{sku_id} x{quantity} -> {added}")
    created = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
    order_id = (data_of(created) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{created}")
    paid = call("PUT", f"/api/orders/{order_id}/pay", None, token)
    if code_of(paid) != 0:
        sys.exit(f"支付失败：{order_id} -> {paid}")
    return int(order_id)


def shift_pay_time(order_ids, days):
    if not order_ids:
        return
    csv = ",".join(str(i) for i in order_ids)
    sql_exec("update oms_order set pay_time = date_sub(now(), interval "
             f"{days} day), created_at = date_sub(now(), interval {days} day) - interval 3 minute "
             f"where id in ({csv});")


def main():
    global ADMIN
    ADMIN = login()
    category_id = first_leaf_category_id()
    anonymous = None

    spu_id = None
    sku_ids = []
    all_orders = []
    member_ids = []
    plans = {}

    base = data_of(summary(90)) or {}
    base_total = int(base.get("memberTotal") or 0)
    base_active = int(base.get("activeCount") or 0)
    base_lapsed = int(base.get("lapsedCount") or 0)
    base_amount = money(base.get("amountTotal"))
    base_segments = {code: segment_count(base, code) for code in SEGMENTS}

    try:
        # ---------- 基线 ----------
        check("基线：summary 可用、days=90、label 与区间自洽",
              code_of(summary(90)) == 0 and base.get("days") == 90
              and base.get("label") == "近 90 天" and base.get("start") and base.get("end"), base)
        check("基线：active + lapsed = memberTotal",
              base_active + base_lapsed == base_total, (base_active, base_lapsed, base_total))
        check("基线：九群人数合计 = memberTotal",
              sum(base_segments.values()) == base_total, (base_total, base_segments))
        check("基线：九群顺序固定（CHAMPION 首、LAPSED 末）",
              [row.get("code") for row in base.get("segments") or []] == SEGMENTS,
              [row.get("code") for row in base.get("segments") or []])
        base_sql = active_rows_sql(90)
        check("基线：阈值与 SQL 独立复刻一致",
              same_num(base.get("thresholds", {}).get("rDays"), median_ints([x["rDays"] for x in base_sql]))
              and same_num(base.get("thresholds", {}).get("fOrders"), median_ints([x["orders"] for x in base_sql]))
              and same_num(base.get("thresholds", {}).get("mAmount"),
                           median_amounts([x["net"] for x in base_sql]), as_money=True),
              (base.get("thresholds"), base_sql))

        # ---------- 权限（探针就是「不消费会员 I」，不额外多造人：基线才不会被它污染） ----------
        probe_id, probe_token = new_member("I")
        member_ids.append(probe_id)
        plans["I"] = {"memberId": probe_id, "token": probe_token, "orders": []}
        for name, fn in (
            ("summary", lambda t: summary(90, t)),
            ("members", lambda t: members("CHAMPION", 90, 20, t)),
            ("profile", lambda t: profile(probe_id, 90, 12, t)),
        ):
            st, r = fn(anonymous)
            check(f"匿名访问 {name} 返回 401", st == 401, (st, r))
            st, r = fn(probe_token)
            check(f"会员访问 {name} 返回 403", st == 403, (st, r))

        # ---------- 造数：商品 + 9 个会员 ----------
        spu_id, sku_ids = create_spu(category_id)
        sku_p, sku_q = sku_ids
        check("建自建商品成功（2 个 SKU）", len(sku_ids) == 2, sku_ids)

        labels = ["A", "B", "C", "D", "E", "G", "H", "J"]
        for label in labels:
            member_id, token = new_member(label)
            plans[label] = {"memberId": member_id, "token": token, "orders": []}
            member_ids.append(member_id)
        check("注册 9 个分群测试会员成功（含不消费的 I）",
              len({p["memberId"] for p in plans.values()}) == 9,
              {k: v["memberId"] for k, v in plans.items()})

        def run(label, sku, quantity, times, shift_days):
            for _ in range(times):
                plans[label]["orders"].append(buy(plans[label]["token"], sku, quantity))
            shift_pay_time(plans[label]["orders"], shift_days)

        # A：3 单 × Q 10 件 = 300，今天（R0）；第 3 单全退 → 实际 F2 / M200
        # B：5 单 × Q 1 件 + 1 单 Q 10 件（100 元，不满 200 门槛故无满减），
        #    60 天前；第 6 单部分退 70 → 净额 30（部分退款按净额计）
        # C：2 单 × P 1 件 = 2000，5 天前
        # D：1 单 P + 3 单 Q = 1030，70 天前
        # E：1 单 Q = 10，1 天前
        # G：1 单 P 3 件 = 3000，80 天前
        # H：4 单 P = 4000，2 天前
        # J：1 单 Q = 10，65 天前
        # I：不消费
        run("A", sku_q, 10, 3, 0)
        run("B", sku_q, 1, 5, 60)
        plans["B"]["orders"].append(buy(plans["B"]["token"], sku_q, 10))
        shift_pay_time(plans["B"]["orders"], 60)
        run("C", sku_p, 1, 2, 5)
        run("D", sku_p, 1, 1, 70)
        for _ in range(3):
            plans["D"]["orders"].append(buy(plans["D"]["token"], sku_q, 1))
        shift_pay_time(plans["D"]["orders"], 70)
        run("E", sku_q, 1, 1, 1)
        run("G", sku_p, 3, 1, 80)
        run("H", sku_p, 1, 4, 2)
        run("J", sku_q, 1, 1, 65)
        for label in labels:
            all_orders.extend(plans[label]["orders"])
        check("下单并支付 22 单成功（A3 B6 C2 D4 E1 G1 H4 J1）",
              len(all_orders) == 22, len(all_orders))

        # A 第 3 单全退（refunded = pay）→ 不进 F/M
        a_refund = plans["A"]["orders"][-1]
        # B 第 6 单部分退 70 → 净额 = 100 − 70 = 30
        b_partial = plans["B"]["orders"][-1]
        refunded = sql_exec(
            f"update oms_order set refunded_amount = pay_amount where id = {a_refund};"
            f"update oms_order set refunded_amount = 70.00 where id = {b_partial};")
        check("退款金额写入 SQL 成功（全退 1 单 + 部分退 1 单）", refunded.returncode == 0,
              refunded.stderr[:200])
        check("全退单净额为 0、部分退单净额为 30（100 − 70）",
              db_scalar(f"select round(pay_amount - refunded_amount, 2) from oms_order "
                        f"where id = {a_refund};") == "0.00"
              and db_scalar(f"select round(pay_amount - refunded_amount, 2) from oms_order "
                            f"where id = {b_partial};") == "30.00",
              (db_scalar(f"select round(pay_amount - refunded_amount, 2) from oms_order where id = {a_refund};"),
               db_scalar(f"select round(pay_amount - refunded_amount, 2) from oms_order where id = {b_partial};")))

        # ---------- 汇总：与本套基线做差 ----------
        view = data_of(summary(90)) or {}
        check("汇总：memberTotal = 基线 + 9",
              int(view.get("memberTotal") or 0) == base_total + 9,
              (base_total, view.get("memberTotal")))
        check("汇总：activeCount = 基线 + 8（I 不消费）",
              int(view.get("activeCount") or 0) == base_active + 8,
              (base_active, view.get("activeCount")))
        check("汇总：lapsedCount = 基线 + 1",
              int(view.get("lapsedCount") or 0) == base_lapsed + 1,
              (base_lapsed, view.get("lapsedCount")))
        check("汇总：active + lapsed = memberTotal",
              int(view.get("activeCount") or 0) + int(view.get("lapsedCount") or 0)
              == int(view.get("memberTotal") or 0), view)
        check("汇总：九群人数合计 = memberTotal",
              sum(segment_count(view, code) for code in SEGMENTS) == int(view.get("memberTotal") or 0),
              {code: segment_count(view, code) for code in SEGMENTS})
        seg_amount = sum((money(segment_of(view, code).get("netAmount"))
                          for code in SEGMENTS if segment_of(view, code)), Decimal("0.00"))
        check("汇总：九群净额合计 = amountTotal",
              seg_amount == money(view.get("amountTotal")),
              (str(seg_amount), view.get("amountTotal")))
        active_now = int(view.get("activeCount") or 0)
        if active_now > 0:
            expect_avg = (money(view.get("amountTotal")) / active_now).quantize(
                Decimal("0.01"), rounding=ROUND_HALF_UP)
            check("汇总：avgAmount = 净额 / 活跃人数（2 位四舍五入）",
                  money(view.get("avgAmount")) == expect_avg,
                  (view.get("avgAmount"), str(expect_avg)))
        else:
            check("汇总：无活跃会员时 avgAmount 为 null（空 ≠ 0）",
                  view.get("avgAmount") is None, view.get("avgAmount"))

        # ---------- 阈值：SQL 独立复刻 ----------
        rows90 = active_rows_sql(90)
        thr = view.get("thresholds") or {}
        check("阈值：rDays = SQL 复刻的中位数",
              same_num(thr.get("rDays"), median_ints([x["rDays"] for x in rows90])),
              (thr.get("rDays"), median_ints([x["rDays"] for x in rows90])))
        check("阈值：fOrders = SQL 复刻的中位数",
              same_num(thr.get("fOrders"), median_ints([x["orders"] for x in rows90])),
              (thr.get("fOrders"), median_ints([x["orders"] for x in rows90])))
        check("阈值：mAmount = SQL 复刻的中位数（2 位小数）",
              same_num(thr.get("mAmount"), median_amounts([x["net"] for x in rows90]), as_money=True),
              (thr.get("mAmount"), str(median_amounts([x["net"] for x in rows90]))))

        # ---------- 本套 8 个活跃会员的 F / M / R（金额按 SQL 现算，不硬编码单价：演示满减会改写实付） ----------
        listed = {}
        for code in SEGMENTS:
            view_list = data_of(members(code, 90, 50)) or {}
            for item in view_list.get("items") or []:
                listed[int(item.get("memberId"))] = (code, item)
        ok_metrics = True
        detail = {}
        for label in labels:
            member_id = plans[label]["memberId"]
            f_expect, m_expect, r_expect = member_metric(plans[label]["orders"])
            pair = listed.get(member_id)
            if not pair:
                ok_metrics = False
                detail[label] = "缺席"
                continue
            item = pair[1]
            detail[label] = (f_expect, m_expect if m_expect == "" else str(m_expect),
                             r_expect, item.get("orders"), str(item.get("netAmount")),
                             item.get("rDays"))
            if (int(item.get("orders") or 0) != f_expect
                    or money(item.get("netAmount")) != m_expect
                    or item.get("rDays") != r_expect):
                ok_metrics = False
        check("口径：8 位活跃会员的 F / M / R 与 mapper 同口径 SQL 复刻逐项相等", ok_metrics, detail)

        # 全退单不进 F：A 下了 3 单，其中 1 单全退 → F 必须只算 2
        a_window_orders = int_of(db_scalar(
            f"select count(*) from oms_order where id = {a_refund};"), 0)
        a_item = listed.get(plans["A"]["memberId"], ("", {}))[1]
        check("口径：全退单不进 F（A 下 3 单、1 单全退 → orders = 2）",
              a_window_orders == 1 and int(a_item.get("orders") or 0) == 2
              and money(a_item.get("netAmount")) == member_metric(plans["A"]["orders"])[1],
              (a_window_orders, a_item.get("orders"), a_item.get("netAmount")))

        # 部分退款按净额：B 的第 6 单实付 100、已退 70 → 净额 30 仍计入 F 与 M
        b_item = listed.get(plans["B"]["memberId"], ("", {}))[1]
        b_net_sql = money(db_scalar(f"select round(pay_amount - coalesce(refunded_amount, 0), 2) "
                                    f"from oms_order where id = {b_partial};"))
        check("口径：部分退款单净额 30 仍计入 F 与 M（不按原实付 100）",
              b_net_sql == Decimal("30.00") and int(b_item.get("orders") or 0) == 6
              and money(b_item.get("netAmount")) == Decimal("80.00"),
              (str(b_net_sql), b_item.get("orders"), b_item.get("netAmount")))

        # ---------- 分群：用接口阈值复算，与清单归属一致 ----------
        seg_ok = True
        seg_detail = {}
        for label in labels:
            member_id = plans[label]["memberId"]
            pair = listed.get(member_id)
            if not pair:
                seg_ok = False
                continue
            code, item = pair
            expect_code = segment_by(item.get("rDays"), item.get("orders"), item.get("netAmount"), thr)
            seg_detail[label] = (code, expect_code)
            if code != expect_code:
                seg_ok = False
        check("分群：用返回阈值复算的群码与清单归属一致（8 人）", seg_ok, seg_detail)

        i_id = plans["I"]["memberId"]
        i_pair = listed.get(i_id)
        check("分群：不消费会员归入 LAPSED 且 rDays / orders / netAmount 三零态",
              i_pair is not None and i_pair[0] == "LAPSED"
              and i_pair[1].get("rDays") is None and int(i_pair[1].get("orders") or 0) == 0
              and money(i_pair[1].get("netAmount")) == Decimal("0.00"),
              None if i_pair is None else i_pair[1])

        touched = {listed[plans[label]["memberId"]][0] for label in labels if plans[label]["memberId"] in listed}
        check("分群：本套 8 人至少覆盖 5 个不同群（分类有区分度）",
              len(touched) >= 5, sorted(touched))

        # ---------- 清单排序与截断 ----------
        for code in ("CHAMPION", "LOYAL", "POTENTIAL", "AT_RISK", "VALUE", "KEEP",
                     "DEVELOP", "HIBERNATE"):
            rows = (data_of(members(code, 90, 50)) or {}).get("items") or []
            nets = [money(row.get("netAmount")) for row in rows]
            rs = [int_of(row.get("rDays"), 10 ** 6) for row in rows]
            ordered = all(
                (nets[i] > nets[i + 1])
                or (nets[i] == nets[i + 1] and rs[i] <= rs[i + 1])
                for i in range(len(nets) - 1)
            )
            check(f"清单：{code} 按净额降序 → R 升序", ordered, (nets[:6], rs[:6]))

        lapsed_rows = (data_of(members("LAPSED", 90, 50)) or {}).get("items") or []
        created = [str(row.get("createdAt") or "") for row in lapsed_rows]
        check("清单：LAPSED 按注册时间降序（新注册在前）",
              created == sorted(created, reverse=True), created[:6])
        check("清单：LAPSED 每行 rDays 为 null、时间列为注册时间",
              all(row.get("rDays") is None and row.get("createdAt") for row in lapsed_rows),
              lapsed_rows[:2])

        lapsed_full = data_of(members("LAPSED", 90, 50)) or {}
        lapsed_one = data_of(members("LAPSED", 90, 1)) or {}
        check("清单：limit 截断 items 但 memberCount 仍是全量",
              len(lapsed_one.get("items") or []) == 1
              and int(lapsed_one.get("memberCount") or 0) == len(lapsed_full.get("items") or []),
              (len(lapsed_one.get("items") or []), lapsed_one.get("memberCount"),
               len(lapsed_full.get("items") or [])))

        # ---------- 参数归一 ----------
        check("归一：days=30 / 180 放行",
              (data_of(summary(30)) or {}).get("days") == 30
              and (data_of(summary(180)) or {}).get("days") == 180, None)
        check("归一：days=7 / abc 回落 90",
              (data_of(summary(7)) or {}).get("days") == 90
              and (data_of(summary("abc")) or {}).get("days") == 90, None)
        check("归一：segment 未知回落 CHAMPION",
              (data_of(members("NOPE", 90, 20)) or {}).get("segment") == "CHAMPION"
              and (data_of(members("", 90, 20)) or {}).get("segment") == "CHAMPION", None)
        check("归一：limit 0 / 51 / abc 回落 20，1 / 50 放行",
              (data_of(members("LAPSED", 90, 0)) or {}).get("limit") == 20
              and (data_of(members("LAPSED", 90, 51)) or {}).get("limit") == 20
              and (data_of(members("LAPSED", 90, "abc")) or {}).get("limit") == 20
              and (data_of(members("LAPSED", 90, 1)) or {}).get("limit") == 1
              and (data_of(members("LAPSED", 90, 50)) or {}).get("limit") == 50, None)
        check("归一：months 3 / 6 / 12 放行，9 / abc 回落 12",
              len((data_of(profile(plans["H"]["memberId"], 90, 3)) or {}).get("months") or []) == 3
              and len((data_of(profile(plans["H"]["memberId"], 90, 6)) or {}).get("months") or []) == 6
              and len((data_of(profile(plans["H"]["memberId"], 90, 12)) or {}).get("months") or []) == 12
              and len((data_of(profile(plans["H"]["memberId"], 90, 9)) or {}).get("months") or []) == 12
              and len((data_of(profile(plans["H"]["memberId"], 90, "abc")) or {}).get("months") or []) == 12,
              None)

        # ---------- 画像 ----------
        h_id = plans["H"]["memberId"]
        prof = data_of(profile(h_id, 90, 12)) or {}
        h_f, h_m, h_r = member_metric(plans["H"]["orders"])
        check("画像：R/F/M 与清单同窗口（H 三数与 SQL 复刻一致）",
              int(prof.get("orders") or 0) == h_f and money(prof.get("netAmount")) == h_m
              and prof.get("rDays") == h_r,
              (h_f, str(h_m), h_r, prof.get("orders"), prof.get("netAmount"), prof.get("rDays")))
        check("画像：分群与清单归属一致",
              prof.get("segment") == listed.get(h_id, ("", {}))[0], (prof.get("segment"), listed.get(h_id, ("",))[0]))
        check("画像：月点集恒为 12 个且月份严格递增",
              len(prof.get("months") or []) == 12
              and [p.get("month") for p in prof.get("months") or []]
              == sorted(p.get("month") for p in prof.get("months") or []),
              [p.get("month") for p in prof.get("months") or []])
        month_sum = sum((money(p.get("netAmount")) for p in prof.get("months") or []), Decimal("0.00"))
        sql_month = db_scalar(
            "select round(coalesce(sum(pay_amount - coalesce(refunded_amount, 0)), 0), 2) "
            "from oms_order where deleted = 0 and tenant_id = 0 "
            f"and user_id = {h_id} and pay_time >= date_sub(date_format(curdate(), '%Y-%m-01'), "
            "interval 11 month) and pay_time < date_add(date_format(curdate(), '%Y-%m-01'), "
            "interval 1 month) "
            "having sum(pay_amount - coalesce(refunded_amount, 0)) > 0;") or "0.00"
        check("画像：月点求和 = 同口径 SQL 净额（12 个月窗口）",
              month_sum == money(sql_month), (str(month_sum), sql_month))
        check("画像：最近订单 ≤ 10 笔、含已退款单字段、按支付时间降序",
              len(prof.get("recentOrders") or []) == 4
              and all("refundedAmount" in row for row in prof.get("recentOrders") or [])
              and [row.get("payTime") for row in prof.get("recentOrders") or []]
              == sorted([row.get("payTime") for row in prof.get("recentOrders") or []], reverse=True),
              prof.get("recentOrders"))

        a_prof = data_of(profile(plans["A"]["memberId"], 90, 6)) or {}
        refund_row = [row for row in a_prof.get("recentOrders") or [] if money(row.get("refundedAmount")) > 0]
        check("画像：含已退款单（A 的最近订单里能看到退款事实）",
              len(refund_row) >= 1 and refund_row[0].get("statusLabel"),
              a_prof.get("recentOrders"))

        i_prof = data_of(profile(i_id, 90, 3)) or {}
        check("画像：未消费会员返回 LAPSED + rDays null + 三点点集",
              i_prof.get("segment") == "LAPSED" and i_prof.get("rDays") is None
              and len(i_prof.get("months") or []) == 3
              and money(i_prof.get("netAmount")) == Decimal("0.00"), i_prof)

        st, r = profile(99999999, 90, 12)
        check("画像：不存在的会员报「会员不存在」", code_of((st, r)) == 1000 and "会员不存在" in msg_of((st, r)),
              (st, r))
        st, r = profile("abc", 90, 12)
        check("画像：非数字会员 ID 报「会员不存在」而不是 500",
              code_of((st, r)) == 1000 and "会员不存在" in msg_of((st, r)), (st, r))

    finally:
        # ---------- 清场 ----------
        orders = ",".join(str(i) for i in all_orders) or "0"
        if all_orders:
            sql_exec(f"delete from oms_refund_item where refund_id in "
                     f"(select id from oms_refund where order_id in ({orders}));")
            sql_exec(f"delete from oms_refund where order_id in ({orders});")
            sql_exec(f"delete from oms_order_item where order_id in ({orders});")
            sql_exec(f"delete from oms_order_package_item where package_id in "
                     f"(select id from oms_order_package where order_id in ({orders}));")
            sql_exec(f"delete from oms_order_package where order_id in ({orders});")
            sql_exec(f"delete from oms_pay_record where order_id in ({orders});")
            sql_exec(f"delete from oms_order where id in ({orders});")
        if sku_ids:
            skus_csv = ",".join(str(i) for i in sku_ids)
            sql_exec(f"delete from pms_stock_log where sku_id in ({skus_csv});")
            sql_exec(f"delete from pms_favorite where spu_id = {spu_id or 0};")
            sql_exec(f"delete from pms_footprint where spu_id = {spu_id or 0};")
            sql_exec(f"delete from pms_sku where id in ({skus_csv});")
        if spu_id:
            sql_exec(f"delete from pms_spu where id = {spu_id};")
        if member_ids:
            members_csv = ",".join(str(i) for i in member_ids)
            sql_exec(f"delete from ums_point_log where member_id in ({members_csv});")
            sql_exec(f"delete from ums_point_account where member_id in ({members_csv});")
            # 购物车在 Redis（yichen:cart:{tenantId}:{userId}），会员删除后不会再被读到，无需清表
        sql_exec(f"delete from ums_member where nickname like '分群%-{TAG}';")

        check("清场后本套订单链已删",
              db_scalar(f"select count(*) from oms_order where id in ({orders});") == "0",
              orders)
        check("清场后自建商品与 SKU 已删",
              (spu_id is None) or (
                  db_scalar(f"select count(*) from pms_spu where id = {spu_id};") == "0"
                  and db_scalar(f"select count(*) from pms_sku where spu_id = {spu_id};") == "0"),
              spu_id)
        check("清场后本套会员与积分账户已删",
              db_scalar(f"select count(*) from ums_member where nickname like '分群%-{TAG}';") == "0",
              f"分群%-{TAG}")

        tail = data_of(summary(90)) or {}
        check("清场后汇总回基线（总数 / 活跃 / 未消费 / 净额）",
              int_of(tail.get("memberTotal")) == base_total
              and int_of(tail.get("activeCount")) == base_active
              and int_of(tail.get("lapsedCount")) == base_lapsed
              and money(tail.get("amountTotal")) == base_amount,
              (base_total, tail.get("memberTotal"), base_active, tail.get("activeCount"),
               base_lapsed, tail.get("lapsedCount"), str(base_amount), tail.get("amountTotal")))
        check("清场后九群计数回基线",
              all(segment_count(tail, code) == base_segments[code] for code in SEGMENTS),
              {code: (base_segments[code], segment_count(tail, code))
               for code in SEGMENTS if base_segments[code] != segment_count(tail, code)})

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M67 会员 RFM 分层（纯读）通过 ✅")


if __name__ == "__main__":
    main()
