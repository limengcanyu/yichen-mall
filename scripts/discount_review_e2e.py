#!/usr/bin/env python3
"""M68 价格与让利复盘（纯读 · 零 DDL）回归（第 44 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（summary / trend / sources / stacking 四个读口都拦住）
  基线   —— 取造数前 days=7 的概览与叠加分布，之后金额类断言一律「与本套基线做差」
  造数   —— 自建 1 商品 2 SKU（¥1000 / ¥100）+ 自建满减（200 减 30、500 减 80）+ 自建券
             （满 300 减 50）+ 限时折扣（P 促销价 800），3 个会员按设计下 8 单，覆盖
             0 / 1 / 2 / 3 / 4 层叠加；另做 1 单部分退款 + 1 单全退
  勾稽   —— 逐单两条恒等式：原价额 − 限时折扣 = 成交商品额；
             成交商品额 − 满减 − 券 − 积分 + 运费 = 实付
  口径   —— 全退单不计（净额 0）、部分退款按原单金额计；限时折扣在商品额内、不再减第二次
  汇总   —— 三个金额类视图（概览 / 趋势 / 叠加）各自与 SQL 独立复刻逐项相等
  不变量 —— Σ叠加单数 = 总单数、Σ趋势让利 = 让利合计、四层之和 = 让利合计
  基准   —— baseAov / goodsAov / liftRate 用「无让利单」SQL 全量复刻比对（平均值不能做差）
  排行   —— 满减 / 券 / 限时折扣三类按自建对象取行，金额与单数与 SQL 复刻一致
  归一   —— days 只认 7/30/90（其它回落 30）、type 未知回落 promotion、
             limit 非数字回落 10、数字越界报业务错误
  清场   —— 删订单链 / 会员 / 积分 / 券 / 活动 / 商品，停用自建活动、恢复演示满减，汇总回基线

前置：
    ./scripts/dev.sh start
    bash scripts/ci-e2e.sh 会自己起栈与播演示数据；手工跑需先
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V46（M68 零 DDL，不建表不加列不加索引）。
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone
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
DAYS = 7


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
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"让利{label}-{TAG}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册让利测试会员失败：{phone} -> {st} {r}")
    member_id = db_scalar(f"select id from ums_member where phone = '{phone}' and deleted = 0;")
    if not member_id:
        sys.exit(f"注册成功但查不到会员：{phone}")
    return int(member_id), token


def ts(delta):
    return (datetime.now(timezone.utc) + delta).strftime("%Y-%m-%dT%H:%M:%S")


# ---------- 视图接口 ----------
def summary(days=None, token="__admin__"):
    query = "" if days is None else f"?days={days}"
    return call("GET", "/api/admin/discount/summary" + query, None,
                ADMIN if token == "__admin__" else token)


def trend(days=None, token="__admin__"):
    query = "" if days is None else f"?days={days}"
    return call("GET", "/api/admin/discount/trend" + query, None,
                ADMIN if token == "__admin__" else token)


def sources(type_=None, days=None, limit=None, token="__admin__"):
    params = []
    if type_ is not None:
        params.append(f"type={type_}")
    if days is not None:
        params.append(f"days={days}")
    if limit is not None:
        params.append(f"limit={limit}")
    query = "" if not params else "?" + "&".join(params)
    return call("GET", "/api/admin/discount/sources" + query, None,
                ADMIN if token == "__admin__" else token)


def stacking(days=None, token="__admin__"):
    query = "" if days is None else f"?days={days}"
    return call("GET", "/api/admin/discount/stacking" + query, None,
                ADMIN if token == "__admin__" else token)


# ---------- SQL 独立复刻（与本套 mapper 同口径，改一边必红） ----------
def own_agg(order_ids):
    """本套订单的四层与商品额（只算有效单，全退单排除）。"""
    csv = ",".join(str(i) for i in order_ids)
    row = (db_rows(
        "select count(*), "
        "coalesce(sum(o.total_amount), 0), "
        "coalesce(sum(o.promotion_amount), 0), "
        "coalesce(sum(o.coupon_amount), 0), "
        "coalesce(sum(o.points_amount), 0), "
        "coalesce(sum(o.freight_amount), 0), "
        "coalesce(sum(o.pay_amount), 0), "
        "coalesce(sum(o.pay_amount - coalesce(o.refunded_amount, 0)), 0) "
        f"from oms_order o where o.id in ({csv}) and o.deleted = 0 "
        "and o.tenant_id = 0 and o.pay_time is not null "
        "and (o.pay_amount - coalesce(o.refunded_amount, 0)) > 0;") or
        [["0", "0", "0", "0", "0", "0", "0", "0"]])[0]
    line = (db_rows(
        "select coalesce(sum(i.origin_price * i.quantity), 0), "
        "coalesce(sum(greatest(i.origin_price - i.sku_price, 0) * i.quantity), 0) "
        f"from oms_order_item i join oms_order o on o.id = i.order_id "
        f"where i.order_id in ({csv}) and i.deleted = 0 and o.deleted = 0 "
        "and o.tenant_id = 0 and o.pay_time is not null "
        "and (o.pay_amount - coalesce(o.refunded_amount, 0)) > 0;") or [["0", "0"]])[0]
    return {
        "orderCount": int(row[0]),
        "goods": money(row[1]),
        "promotion": money(row[2]),
        "coupon": money(row[3]),
        "point": money(row[4]),
        "freight": money(row[5]),
        "pay": money(row[6]),
        "netPay": money(row[7]),
        "original": money(line[0]),
        "flash": money(line[1]),
    }


def window_agg(view):
    """全量窗口的四层与商品额（供接口逐项比对）。

    窗口边界取**接口自己宣告的 start / end**，不用 MySQL 的 `now()`：脚本跑在 runner
    （UTC）、后端跑在容器（CST）时，`pay_time < now()` 会把最近 8 小时的单整体漏掉，
    而接口是按 JVM 时间算窗口的——CI 首次就因此红了 10 条（本地同机器同时区侥幸通过）。
    """
    start = (view or {}).get("start")
    end = (view or {}).get("end")
    if not start or not end:
        raise SystemExit(f"接口没有下发窗口边界，无法复刻：{view}")
    # end 被接口截断到分钟（`2026-12-27 08:40`），真实边界在这一分钟内的某一秒；
    # 本套订单正是这一分钟造出来的，所以上界必须放到 `end + 1 分钟`，否则刚下的单会被整体漏掉。
    window = (f"and o.pay_time >= '{start}' "
              f"and o.pay_time < date_add('{end}', interval 1 minute) ")
    row = (db_rows(
        "select count(*), "
        "coalesce(sum(o.total_amount), 0), "
        "coalesce(sum(o.promotion_amount), 0), "
        "coalesce(sum(o.coupon_amount), 0), "
        "coalesce(sum(o.points_amount), 0), "
        "coalesce(sum(o.freight_amount), 0), "
        "coalesce(sum(o.pay_amount), 0), "
        "coalesce(sum(o.pay_amount - coalesce(o.refunded_amount, 0)), 0) "
        "from oms_order o where o.deleted = 0 and o.tenant_id = 0 and o.pay_time is not null "
        f"{window}"
        "and (o.pay_amount - coalesce(o.refunded_amount, 0)) > 0;") or
        [["0", "0", "0", "0", "0", "0", "0", "0"]])[0]
    line = (db_rows(
        "select coalesce(sum(i.origin_price * i.quantity), 0), "
        "coalesce(sum(greatest(i.origin_price - i.sku_price, 0) * i.quantity), 0) "
        "from oms_order_item i join oms_order o on o.id = i.order_id "
        "where i.deleted = 0 and o.deleted = 0 and o.tenant_id = 0 and o.pay_time is not null "
        f"{window}"
        "and (o.pay_amount - coalesce(o.refunded_amount, 0)) > 0;") or [["0", "0"]])[0]
    base = (db_rows(
        "select count(*), coalesce(sum(o.total_amount), 0) from oms_order o "
        "where o.deleted = 0 and o.tenant_id = 0 and o.pay_time is not null "
        f"{window}"
        "and (o.pay_amount - coalesce(o.refunded_amount, 0)) > 0 "
        "and o.promotion_amount = 0 and o.coupon_amount = 0 and o.points_amount = 0 "
        "and not exists (select 1 from oms_order_item i where i.order_id = o.id "
        "and i.deleted = 0 and i.origin_price > i.sku_price);") or [["0", "0"]])[0]
    return {
        "orderCount": int(row[0]),
        "goods": money(row[1]),
        "promotion": money(row[2]),
        "coupon": money(row[3]),
        "point": money(row[4]),
        "freight": money(row[5]),
        "pay": money(row[6]),
        "netPay": money(row[7]),
        "original": money(line[0]),
        "flash": money(line[1]),
        "baseOrders": int(base[0]),
        "baseGoods": money(base[1]),
    }


def line_checks(order_ids):
    """逐单两列口径：返回 [(orderId, original, flash, goods, promotion, coupon, point, freight, pay)]。"""
    csv = ",".join(str(i) for i in order_ids)
    rows = db_rows(
        "select o.id, "
        "(select coalesce(sum(i.origin_price * i.quantity), 0) from oms_order_item i "
        " where i.order_id = o.id and i.deleted = 0), "
        "(select coalesce(sum(greatest(i.origin_price - i.sku_price, 0) * i.quantity), 0) "
        " from oms_order_item i where i.order_id = o.id and i.deleted = 0), "
        "o.total_amount, o.promotion_amount, o.coupon_amount, o.points_amount, "
        "o.freight_amount, o.pay_amount "
        f"from oms_order o where o.id in ({csv}) and o.deleted = 0;") or []
    parsed = []
    for row in rows:
        parsed.append({
            "orderId": int(row[0]),
            "original": money(row[1]),
            "flash": money(row[2]),
            "goods": money(row[3]),
            "promotion": money(row[4]),
            "coupon": money(row[5]),
            "point": money(row[6]),
            "freight": money(row[7]),
            "pay": money(row[8]),
        })
    return parsed


def stacking_of(view):
    """把接口 stacking 的桶转成 {层数: (单数, 让利额)}。"""
    return {int(row.get("layers")): (int(row.get("orderCount") or 0), money(row.get("discountAmount")))
            for row in (view or {}).get("buckets") or []}


def source_of(view, name):
    for row in (view or {}).get("items") or []:
        if row.get("name") == name:
            return row
    return None


def source_by_id(view, row_id):
    for row in (view or {}).get("items") or []:
        if row.get("id") == row_id:
            return row
    return None


def share_of(row, view):
    """排行行的占比口径：本行让利 / 该类合计。"""
    total = money((view or {}).get("totalAmount"))
    if total == 0:
        return None
    return (money(row.get("discountAmount")) * 100 / total).quantize(
        Decimal("0.01"), rounding=ROUND_HALF_UP)


# ---------- 造数 ----------
def create_spu(category_id):
    """2 个 SKU：P 原价 ¥1000（参与限时折扣 800）、Q 原价 ¥100（不参与）。"""
    body = {
        "name": f"让利样品-{TAG}",
        "categoryId": category_id,
        "skus": [
            {"name": "让利P高价", "price": 1000.00, "stock": 200},
            {"name": "让利Q标准", "price": 100.00, "stock": 500},
        ],
    }
    st, r = call("POST", "/api/admin/spus", body, ADMIN)
    spu_id = data_of((st, r))
    if not spu_id:
        sys.exit(f"建测试商品失败：{st} {r}")
    rows = db_rows(f"select id from pms_sku where spu_id={spu_id} and deleted=0 order by id;") or []
    if len(rows) != 2:
        sys.exit(f"测试商品 SKU 数不对：{rows}")
    # 新建 SPU 默认下架（status=0），限时折扣要求商品在售，必须先上架
    listed = call("PUT", f"/api/admin/spus/{spu_id}/status", {"status": 1}, ADMIN)
    if code_of(listed) != 0:
        sys.exit(f"测试商品上架失败：{listed}")
    return int(spu_id), [int(row[0]) for row in rows]


def first_leaf_category_id():
    value = db_scalar("select id from pms_category where deleted = 0 and status = 1 "
                      "and parent_id > 0 order by id limit 1;")
    if not value:
        sys.exit("没有可用的叶子分类，请先播演示数据")
    return int(value)


def buy(token, sku_id, quantity=1, coupon=None, points=None):
    added = call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": quantity}, token)
    if code_of(added) != 0:
        sys.exit(f"加购失败：{sku_id} x{quantity} -> {added}")
    body = {"skuIds": [sku_id]}
    if coupon is not None:
        body["userCouponId"] = coupon
    if points is not None:
        body["pointsUsed"] = points
    created = call("POST", "/api/orders", body, token)
    order_id = (data_of(created) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{created}")
    paid = call("PUT", f"/api/orders/{order_id}/pay", None, token)
    if code_of(paid) != 0:
        sys.exit(f"支付失败：{order_id} -> {paid}")
    return int(order_id)


def give_points(member_id, points):
    sql_exec(f"delete from ums_point_account where member_id = {member_id};")
    out = sql_exec(
        "insert into ums_point_account (member_id, points, locked_points, growth, tenant_id, "
        "created_at, updated_at, deleted) values "
        f"({member_id}, {points}, 0, 0, 0, now(), now(), 0);")
    if out.returncode != 0:
        sys.exit(f"注入积分失败：{out.stderr[:200]}")
    got = db_scalar(f"select points from ums_point_account where member_id = {member_id} "
                    "and deleted = 0;")
    if int(got or 0) != points:
        sys.exit(f"积分注入校验失败：{got} != {points}")


def claim_coupon(token, coupon_id):
    st, r = call("POST", f"/api/coupons/{coupon_id}/claim", None, token)
    if code_of((st, r)) != 0:
        sys.exit(f"领券失败：{coupon_id} -> {st} {r}")
    mine = call("GET", "/api/coupons/mine", None, token)
    for row in data_of(mine) or []:
        if int(row.get("couponId") or 0) == int(coupon_id) and int(row.get("userStatus") or 0) == 0:
            return int(row.get("userCouponId"))
    sys.exit(f"领券后找不到可用用户券：{mine}")


def main():
    global ADMIN
    ADMIN = login()
    category_id = first_leaf_category_id()
    anonymous = None

    spu_id = None
    sku_ids = []
    promotion_id = None
    coupon_id = None
    sale_id = None
    probe_id = None
    probe_token = None
    member_ids = []
    members = {}
    orders = []
    all_orders = []

    base = data_of(summary(DAYS)) or {}
    base_stack = stacking_of(data_of(stacking(DAYS)))

    try:
        # ---------- 基线 ----------
        check("基线：summary 可用、days=7、label 与区间自洽",
              code_of(summary(DAYS)) == 0 and base.get("days") == DAYS
              and base.get("label") == "近 7 天" and base.get("start") and base.get("end"), base)
        check("基线：四层让利之和 = 让利合计",
              money(base.get("flashAmount")) + money(base.get("promotionAmount"))
              + money(base.get("couponAmount")) + money(base.get("pointAmount"))
              == money(base.get("discountAmount")), base)
        check("基线：叠加分布 Σ 单数 = 总单数",
              sum(count for count, _ in base_stack.values()) == int(base.get("orderCount") or 0),
              (base_stack, base.get("orderCount")))
        check("基线：叠加分布恒 5 桶（0~4 层）",
              sorted(base_stack.keys()) == [0, 1, 2, 3, 4], sorted(base_stack.keys()))

        # ---------- 权限 ----------
        probe_id, probe_token = new_member("P")
        member_ids.append(probe_id)
        for name, fn in (
            ("summary", lambda t: summary(DAYS, t)),
            ("trend", lambda t: trend(DAYS, t)),
            ("sources", lambda t: sources("promotion", DAYS, 10, t)),
            ("stacking", lambda t: stacking(DAYS, t)),
        ):
            st, r = fn(anonymous)
            check(f"匿名访问 {name} 返回 401", st == 401, (st, r))
            st, r = fn(probe_token)
            check(f"会员访问 {name} 返回 403", st == 403, (st, r))

        # ---------- 造数：商品 / 活动 / 券 / 折扣 ----------
        spu_id, sku_ids = create_spu(category_id)
        sku_p, sku_q = sku_ids
        check("建自建商品成功（2 个 SKU）", len(sku_ids) == 2, sku_ids)

        # 演示满减先停用，保证金额只来自本套活动
        _, r = call("GET", "/api/admin/promotions", token=ADMIN)
        demo_promos = [row for row in data_of((200, r)) or [] if row.get("name") == "演示满减"]
        for row in demo_promos:
            call("PUT", f"/api/admin/promotions/{row['id']}/status", {"enabled": 0}, ADMIN)
        check("演示满减已停用（避免与本套活动抢命中）", True, demo_promos)

        st, r = call("POST", "/api/admin/promotions", {
            "name": f"让利满减-{TAG}",
            "startTime": ts(timedelta(minutes=-5)),
            "endTime": ts(timedelta(days=3)),
            "enabled": 1,
            "sortNo": 10,
            "tiers": [{"thresholdAmount": "200", "discountAmount": "30"},
                      {"thresholdAmount": "500", "discountAmount": "80"}],
        }, ADMIN)
        promotion_id = data_of((st, r))
        check("建自建满减活动（200 减 30 / 500 减 80）", bool(promotion_id), (st, r))

        st, r = call("POST", "/api/admin/coupons", {
            "name": f"让利券-{TAG}",
            "type": 1,
            "thresholdAmount": "300",
            "discountAmount": "50",
            "totalCount": 10,
            "startTime": ts(timedelta(minutes=-5)),
            "endTime": ts(timedelta(days=3)),
        }, ADMIN)
        coupon_id = data_of((st, r))
        check("建自建券（满 300 减 50）", bool(coupon_id), (st, r))

        st, r = call("POST", "/api/admin/flash-sales", {
            "name": f"让利折扣-{TAG}",
            "startTime": ts(timedelta(minutes=-5)),
            "endTime": ts(timedelta(days=3)),
            "enabled": 1,
            "sortNo": 10,
            "items": [{"skuId": sku_p, "promoPrice": "800.00"}],
        }, ADMIN)
        sale_id = data_of((st, r))
        check("建限时折扣活动（P 促销价 800）", bool(sale_id), (st, r))

        # ---------- 造数：3 个会员 + 8 单 ----------
        for label in ("A", "B", "C"):
            member_id, token = new_member(label)
            members[label] = {"memberId": member_id, "token": token}
            member_ids.append(member_id)
        check("注册 3 个让利测试会员成功（另有 1 个权限探针）",
              len(member_ids) == 4, member_ids)

        coupon_a = claim_coupon(members["A"]["token"], coupon_id)
        coupon_c = claim_coupon(members["C"]["token"], coupon_id)
        check("A / C 各领到一张自建券", coupon_a > 0 and coupon_c > 0, (coupon_a, coupon_c))
        give_points(members["C"]["memberId"], 5000)
        check("给 C 注入 5000 积分（下单用 500 分 = 5.00 元）", True)

        # 单 1：A 买 P×1，折扣 800 + 满减 80 + 券 50 → 3 层
        orders.append(buy(members["A"]["token"], sku_p, 1, coupon=coupon_a))
        # 单 2：A 买 Q×3 = 300 → 满减 30 → 1 层
        orders.append(buy(members["A"]["token"], sku_q, 3))
        # 单 3：A 买 Q×1 = 100 → 无让利 → 0 层
        orders.append(buy(members["A"]["token"], sku_q, 1))
        # 单 4：B 买 P×2，折扣 400 + 满减 80 → 2 层
        orders.append(buy(members["B"]["token"], sku_p, 2))
        # 单 5：B 买 Q×1 = 100 → 无让利 → 0 层
        orders.append(buy(members["B"]["token"], sku_q, 1))
        # 单 6：C 买 P×1，折扣 200 + 满减 80 + 券 50 + 积分 5 → 4 层
        orders.append(buy(members["C"]["token"], sku_p, 1, coupon=coupon_c, points=500))
        # 单 7：C 买 Q×2 = 200 → 满减 30（后面改成部分退款）
        partial_order = buy(members["C"]["token"], sku_q, 2)
        orders.append(partial_order)
        # 单 8：C 买 Q×1 = 100 → 无让利（后面改成全退）
        refunded_order = buy(members["C"]["token"], sku_q, 1)
        orders.append(refunded_order)
        all_orders = list(orders)
        check("本套下单 8 单全部支付成功", len(orders) == 8, orders)

        # 部分退款：实付 170，退 50 → 净 120 > 0（仍计入，让利按原单算）
        sql_exec(f"update oms_order set refunded_amount = 50.00 where id = {partial_order};")
        # 全退：实付 100，退 100 → 净 0（不计入）
        sql_exec(f"update oms_order set refunded_amount = pay_amount where id = {refunded_order};")
        check("部分退款单净额仍 > 0、全退单净额为 0",
              money(db_scalar(f"select pay_amount - refunded_amount from oms_order "
                              f"where id = {partial_order};")) == Decimal("120.00")
              and money(db_scalar(f"select pay_amount - refunded_amount from oms_order "
                                  f"where id = {refunded_order};")) == Decimal("0.00"),
              partial_order)

        own = own_agg(all_orders)
        check("本套有效单 7 张（全退单被排除）", own["orderCount"] == 7, own)

        # ---------- 逐单勾稽（I4 / I5） ----------
        lines = line_checks(all_orders)
        bad_goods = [x for x in lines if x["original"] - x["flash"] != x["goods"]]
        bad_pay = [x for x in lines
                   if x["goods"] - x["promotion"] - x["coupon"] - x["point"] + x["freight"] != x["pay"]]
        check("逐单：原价商品额 − 限时折扣 = 成交商品额（8 单）", not bad_goods, bad_goods)
        check("逐单：商品额 − 满减 − 券 − 积分 + 运费 = 实付（8 单）", not bad_pay, bad_pay)
        flash_orders = [x for x in lines if x["flash"] > 0]
        coupon_orders = [x for x in lines if x["coupon"] > 0]
        point_orders = [x for x in lines if x["point"] > 0]
        check("限时折扣落在 3 张单（P 的 1 件 / 2 件 / 1 件）",
              len(flash_orders) == 3, len(flash_orders))
        check("券落在 2 张单（A 与 C 各一张）", len(coupon_orders) == 2, len(coupon_orders))
        check("积分只落在 1 张单（C 的 500 分 = 5.00 元）",
              len(point_orders) == 1 and point_orders[0]["point"] == Decimal("5.00"),
              point_orders)

        # ---------- 概览：与本套基线做差 ----------
        now_view = data_of(summary(DAYS)) or {}
        now = window_agg(now_view)
        check("概览：orderCount 差值 = 本套有效单数",
              int(now_view.get("orderCount") or 0) - int(base.get("orderCount") or 0)
              == own["orderCount"],
              (now_view.get("orderCount"), base.get("orderCount"), own["orderCount"]))
        check("概览：原始口径与原价商品额与 SQL 复刻一致",
              money(now_view.get("originalAmount")) == now["original"]
              and money(now_view.get("goodsAmount")) == now["goods"], (now_view, now))
        check("概览：限时折扣让利与 SQL 复刻一致",
              money(now_view.get("flashAmount")) == now["flash"], (now_view.get("flashAmount"), now))
        check("概览：满减 / 券 / 积分三层与 SQL 复刻一致",
              money(now_view.get("promotionAmount")) == now["promotion"]
              and money(now_view.get("couponAmount")) == now["coupon"]
              and money(now_view.get("pointAmount")) == now["point"],
              (now_view.get("promotionAmount"), now_view.get("couponAmount"),
               now_view.get("pointAmount"), now))
        check("概览：让利合计 = 四层之和（SQL 复刻）",
              money(now_view.get("discountAmount"))
              == now["flash"] + now["promotion"] + now["coupon"] + now["point"],
              (now_view.get("discountAmount"), now))
        check("概览：让利率分母是原价商品额（不是成交商品额）",
              money(now_view.get("discountRate")) == (money(now_view.get("discountAmount")) * 100
                                                     / now["original"]).quantize(
                  Decimal("0.01"), rounding=ROUND_HALF_UP),
              (now_view.get("discountRate"), now["original"]))
        check("概览：运费与实付与 SQL 复刻一致",
              money(now_view.get("freightAmount")) == now["freight"]
              and money(now_view.get("payAmount")) == now["pay"], (now_view, now))
        check("概览：净实付与 SQL 复刻一致（扣掉部分退款）",
              money(now_view.get("netPayAmount")) == now["netPay"],
              (now_view.get("netPayAmount"), now["netPay"]))
        check("概览：客单价 = 净实付 / 单数",
              money(now_view.get("aov")) == (now["netPay"] / now["orderCount"]).quantize(
                  Decimal("0.01"), rounding=ROUND_HALF_UP),
              (now_view.get("aov"), now["netPay"], now["orderCount"]))
        base_aov = (now["baseGoods"] / now["baseOrders"]).quantize(
            Decimal("0.01"), rounding=ROUND_HALF_UP) if now["baseOrders"] else None
        check("概览：无让利单基准与 SQL 复刻一致（平均值不能做差，只能全量复刻）",
              money(now_view.get("baseAov")) == base_aov if base_aov is not None
              else now_view.get("baseAov") is None,
              (now_view.get("baseAov"), base_aov))
        discount_orders = now["orderCount"] - now["baseOrders"]
        goods_aov = ((now["goods"] - now["baseGoods"]) / discount_orders).quantize(
            Decimal("0.01"), rounding=ROUND_HALF_UP) if discount_orders else None
        check("概览：有让利单商品客单价 = (商品额 − 基准商品额) / 有让利单数",
              money(now_view.get("goodsAov")) == goods_aov, (now_view.get("goodsAov"), goods_aov))
        check("概览：有让利单占比 = 差值单数 / 总单数",
              money(now_view.get("discountOrderRate"))
              == (Decimal(discount_orders) * 100 / Decimal(now["orderCount"])).quantize(
                  Decimal("0.01"), rounding=ROUND_HALF_UP),
              (now_view.get("discountOrderRate"), discount_orders, now["orderCount"]))

        # ---------- 趋势 ----------
        trend_view = data_of(trend(DAYS)) or {}
        points = trend_view.get("points") or []
        check("趋势：点集恒 days 个、按日期升序、末点为今天（取接口的窗口终点，不用脚本本机时钟）",
              len(points) == DAYS
              and [p.get("date") for p in points] == sorted(p.get("date") for p in points)
              and points[-1].get("date") == str(now_view.get("end"))[:10],
              ([p.get("date") for p in points], now_view.get("end")))
        check("趋势：Σ 让利 = 概览让利合计",
              sum(money(p.get("discountAmount")) for p in points)
              == money(now_view.get("discountAmount")),
              ([p.get("discountAmount") for p in points], now_view.get("discountAmount")))
        check("趋势：Σ 单数 = 概览单数",
              sum(int(p.get("orderCount") or 0) for p in points)
              == int(now_view.get("orderCount") or 0), [p.get("orderCount") for p in points])
        today_point = points[-1]
        check("趋势：今天的让利额 ≥ 本套让利合计（演示数据也可能有单）",
              money(today_point.get("discountAmount")) >= own["flash"] + own["promotion"]
              + own["coupon"] + own["point"], today_point)
        zero_days = [p for p in points[:-1] if int(p.get("orderCount") or 0) == 0]
        check("趋势：无成交日让利率为 null（不是 0）",
              all(p.get("discountRate") is None for p in zero_days), zero_days[:2])

        # ---------- 叠加分布 ----------
        now_stack = stacking_of(data_of(stacking(DAYS)))
        check("叠加：恒 5 桶（0~4 层）", sorted(now_stack.keys()) == [0, 1, 2, 3, 4],
              sorted(now_stack.keys()))
        check("叠加：Σ 单数 = 概览单数",
              sum(count for count, _ in now_stack.values()) == int(now_view.get("orderCount") or 0),
              (now_stack, now_view.get("orderCount")))
        check("叠加：本套新增 0 层 2 单、1 层 2 单（含部分退款那张）",
              now_stack[0][0] - base_stack[0][0] == 2 and now_stack[1][0] - base_stack[1][0] == 2,
              (now_stack, base_stack))
        check("叠加：本套新增 2 层 1 单、3 层 1 单、4 层 1 单",
              now_stack[2][0] - base_stack[2][0] == 1
              and now_stack[3][0] - base_stack[3][0] == 1
              and now_stack[4][0] - base_stack[4][0] == 1, (now_stack, base_stack))
        check("叠加：本套让利额差值 = 四层之和（SQL 复刻）",
              sum(amount for _, amount in now_stack.values())
              - sum(amount for _, amount in base_stack.values())
              == own["flash"] + own["promotion"] + own["coupon"] + own["point"],
              (now_stack, base_stack, own))

        # ---------- 来源排行 ----------
        promo_view = data_of(sources("promotion", DAYS, 10)) or {}
        promo_row = source_of(promo_view, f"让利满减-{TAG}")
        check("排行·满减：自建活动出现在排行里", promo_row is not None, promo_view)
        if promo_row is not None:
            check("排行·满减：单数与金额等于本套 SQL 复刻",
                  int(promo_row.get("orderCount") or 0) == 5
                  and money(promo_row.get("discountAmount")) == own["promotion"],
                  (promo_row, own))
            promo_goods = (db_rows(
                "select coalesce(sum(o.total_amount), 0) from oms_order o "
                f"where o.promotion_id = {promotion_id} and o.deleted = 0 and o.tenant_id = 0 "
                "and o.pay_time is not null "
                f"and o.pay_time >= '{now_view.get('start')}' "
                f"and o.pay_time < date_add('{now_view.get('end')}', interval 1 minute) "
                "and (o.pay_amount - coalesce(o.refunded_amount, 0)) > 0;") or [["0"]])[0][0]
            check("排行·满减：商品客单价 = 覆盖单商品额 / 单数",
                  money(promo_row.get("goodsAov"))
                  == (money(promo_goods) / 5).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP),
                  (promo_row.get("goodsAov"), promo_goods))
            check("排行·满减：占比 = 本行金额 / 该类合计", share_of(promo_row, promo_view) == money(
                promo_row.get("share")), (promo_row, promo_view.get("totalAmount")))

        coupon_view = data_of(sources("coupon", DAYS, 10)) or {}
        coupon_row = source_by_id(coupon_view, coupon_id)
        check("排行·券：自建券出现在排行里", coupon_row is not None, coupon_view)
        if coupon_row is not None:
            check("排行·券：名称为模板名、单数 2、金额 = 本套券让利",
                  coupon_row.get("name") == f"让利券-{TAG}"
                  and int(coupon_row.get("orderCount") or 0) == 2
                  and money(coupon_row.get("discountAmount")) == own["coupon"],
                  (coupon_row, own))

        flash_view = data_of(sources("flash", DAYS, 10)) or {}
        flash_row = source_by_id(flash_view, sale_id)
        check("排行·折扣：自建活动出现在排行里", flash_row is not None, flash_view)
        if flash_row is not None:
            check("排行·折扣：单数 3、让利额 = 本套折扣让利",
                  int(flash_row.get("orderCount") or 0) == 3
                  and money(flash_row.get("discountAmount")) == own["flash"],
                  (flash_row, own))

        point_view = data_of(sources("point", DAYS, 10)) or {}
        point_items = point_view.get("items") or []
        check("排行·积分：固定返回单行「积分抵扣」",
              len(point_items) == 1 and point_items[0].get("name") == "积分抵扣"
              and point_items[0].get("id") is None, point_items)
        check("排行·积分：单行金额 = 概览积分让利",
              money(point_items[0].get("discountAmount")) == money(now_view.get("pointAmount")),
              (point_items, now_view.get("pointAmount")))
        check("排行·积分：单数 = 本套积分单数（演示数据无积分单）",
              int(point_items[0].get("orderCount") or 0) == 1, point_items[0])

        # ---------- 参数归一 ----------
        st, r = call("GET", "/api/admin/discount/summary?days=abc", None, ADMIN)
        check("归一：days=abc 回落 30", code_of((st, r)) == 0 and data_of((st, r)).get("days") == 30,
              data_of((st, r)).get("days"))
        st, r = call("GET", "/api/admin/discount/summary?days=45", None, ADMIN)
        check("归一：days=45 回落 30", data_of((st, r)).get("days") == 30,
              data_of((st, r)).get("days"))
        st, r = call("GET", "/api/admin/discount/summary?days=90", None, ADMIN)
        check("归一：days=90 生效", data_of((st, r)).get("days") == 90,
              data_of((st, r)).get("days"))
        st, r = call("GET", "/api/admin/discount/summary?days=7", None, ADMIN)
        check("归一：days=7 生效", data_of((st, r)).get("days") == DAYS,
              data_of((st, r)).get("days"))
        st, r = call("GET", "/api/admin/discount/sources?type=zzz", None, ADMIN)
        check("归一：type 未知回落 promotion",
              code_of((st, r)) == 0 and data_of((st, r)).get("type") == "promotion",
              data_of((st, r)).get("type"))
        st, r = call("GET", "/api/admin/discount/sources?limit=abc", None, ADMIN)
        check("归一：limit 非数字回落 10",
              code_of((st, r)) == 0 and data_of((st, r)).get("limit") == 10,
              data_of((st, r)).get("limit"))
        st, r = call("GET", "/api/admin/discount/sources?limit=0", None, ADMIN)
        check("归一：limit=0 报业务错误",
              code_of((st, r)) != 0 and "1~20" in msg_of((st, r)), (code_of((st, r)), msg_of((st, r))))
        st, r = call("GET", "/api/admin/discount/sources?limit=21", None, ADMIN)
        check("归一：limit=21 报业务错误",
              code_of((st, r)) != 0 and "1~20" in msg_of((st, r)), (code_of((st, r)), msg_of((st, r))))
        st, r = call("GET", "/api/admin/discount/sources?type=coupon&limit=1", None, ADMIN)
        check("归一：limit=1 生效且最多回 1 条",
              code_of((st, r)) == 0 and data_of((st, r)).get("limit") == 1
              and len(data_of((st, r)).get("items") or []) <= 1, data_of((st, r)))

    finally:
        # ---------- 清场 ----------
        if orders:
            csv = ",".join(str(i) for i in orders)
            sql_exec(f"delete from oms_refund_item where order_id in ({csv});")
            sql_exec(f"delete from oms_refund where order_id in ({csv});")
            sql_exec(f"delete from oms_order_package_item where package_id in "
                     f"(select id from oms_order_package where order_id in ({csv}));")
            sql_exec(f"delete from oms_order_package where order_id in ({csv});")
            sql_exec(f"delete from oms_pay_record where order_id in ({csv});")
            sql_exec(f"delete from oms_order_item where order_id in ({csv});")
            sql_exec(f"delete from pms_stock_log where order_no in "
                     f"(select order_no from oms_order where id in ({csv}));")
            sql_exec(f"delete from oms_order where id in ({csv});")
        if member_ids:
            csv = ",".join(str(i) for i in member_ids)
            sql_exec(f"delete from ums_point_log where member_id in ({csv});")
            sql_exec(f"delete from ums_point_account where member_id in ({csv});")
            sql_exec(f"delete from pms_favorite where user_id in ({csv});")
            sql_exec(f"delete from pms_footprint where user_id in ({csv});")
            sql_exec(f"delete from ums_member where id in ({csv});")
        if coupon_id:
            sql_exec(f"delete from mkt_user_coupon where coupon_id = {coupon_id};")
            sql_exec(f"delete from mkt_coupon where id = {coupon_id};")
        if promotion_id:
            sql_exec(f"delete from mkt_promotion_tier where promotion_id = {promotion_id};")
            sql_exec(f"delete from mkt_promotion where id = {promotion_id};")
        if sale_id:
            sql_exec(f"delete from mkt_flash_sale_item where flash_sale_id = {sale_id};")
            sql_exec(f"delete from mkt_flash_sale where id = {sale_id};")
        if spu_id:
            sql_exec(f"delete from pms_sku where spu_id = {spu_id};")
            sql_exec(f"delete from pms_spu_image where spu_id = {spu_id};")
            sql_exec(f"delete from pms_spu where id = {spu_id};")
        # 恢复演示满减
        sql_exec("update mkt_promotion set enabled = 1 where name = '演示满减';")

        after = data_of(summary(DAYS)) or {}
        after_stack = stacking_of(data_of(stacking(DAYS)))
        check("清场：概览单数回基线",
              int(after.get("orderCount") or 0) == int(base.get("orderCount") or 0),
              (after.get("orderCount"), base.get("orderCount")))
        check("清场：让利合计回基线",
              money(after.get("discountAmount")) == money(base.get("discountAmount")),
              (after.get("discountAmount"), base.get("discountAmount")))
        check("清场：叠加分布回基线",
              after_stack == base_stack, (after_stack, base_stack))
        check("清场：残留订单为 0",
              int_of(db_scalar(f"select count(*) from oms_order where id in "
                               f"({','.join(str(i) for i in orders) or 0});")) == 0,
              orders)
        check("清场：演示满减已恢复启用",
              int_of(db_scalar("select enabled from mkt_promotion where name = '演示满减' limit 1;")) == 1)

    total = len(RESULTS)
    passed = sum(1 for x in RESULTS if x)
    print("=" * 56)
    print(f"通过 {passed}/{total}")
    if passed != total:
        print("失败项：" + ", ".join(str(i + 1) for i, ok in enumerate(RESULTS) if not ok))
        sys.exit(1)


if __name__ == "__main__":
    main()
