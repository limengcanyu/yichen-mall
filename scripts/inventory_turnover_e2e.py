#!/usr/bin/env python3
"""M66 库存周转与呆滞分析（纯读 · 零 DDL）回归（第 42 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（summary / skus / sku-history 三个读口都拦住）
  基线   —— 取造数前的区间汇总与五桶，之后所有断言都按「与本套基线做差」判
  造数   —— 自建 1 个商品 5 个 SKU（A 慢销 / B 呆滞 / C 无库存 / D 零动销 / E 正常），
             下 9 单（A 6×50、B 3×30）并把支付时间前移到 10 天前
  汇总   —— skuCount +5、stockQty +1530、soldQty +690、五桶各 +1、五桶合计 = skuCount、
             missingCostCount 不变（本套 5 个 SKU 都有成本价）
  排行   —— 行级口径逐项核（库存 / 销量 / 日均 / 周转天数 / 状态 / 金额），
             金额排序非递增（缺价行沉底）
  days   —— 30 / 90 / 180 放行，abc / 45 一律回落 90；同一个 A 在 90 天是慢销、30 天是正常
  state  —— dead / zero / all 正常，NOPE 回落 slow（非法不报错）
  limit  —— 3 放行；abc / 0 / 99（超上限 50）一律回落 20
  history—— 点集恒为 months 个（3/6/12，abc 回落 6）、空月补 0、点求和 = 窗口销量；
             周转天数与状态**必须与排行同一个 days 窗口一致**（M66-2 首轮截图就是这里打架）
  退款   —— 订单状态改成已退款后销量不回退（口径：只认 pay_time 是否落窗口）
  下架   —— SKU status=0 后不进 skuCount、不进排行、不计入状态桶
  缺价   —— 清空某 SKU 成本价：该行金额 null、汇总金额 null、missingCostCount +1；恢复后复原
  清场   —— 删订单链与库存流水、删自建商品与 SKU，汇总与五桶对齐基线

口径：
  销量 = 支付时间落 [start, end) 的明细件数，退款 / 取消 / 超时都不回退；
  库存金额 = 可用库存 × 成本价，缺价即 null（空 ≠ 0），库存为 0 恒 0.00；
  只统计在售 SKU（status=1）；周转天数 = 库存 /（销量 / days），1 位小数，无销量为 null；
  状态五分支顺序短路：无库存 EMPTY → 零动销 ZERO → 超 dead-days(180) DEAD →
  超 slow-days(60) SLOW → 其余 NORMAL。

前置：
    ./scripts/dev.sh start
    bash scripts/ci-e2e.sh 会自己起栈与播演示数据；手工跑需先
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V46（M66 零 DDL，不建表不加列不加索引）。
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
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
# TAG 必须定长 7 位：% 100000 补零，否则落到 3~4 位时手机号拼不满 11 位（v0.48.0 的坑）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
_PHONE_SEQ = 0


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


def num(value, default=0.0):
    if value is None:
        return default
    try:
        return float(value)
    except (TypeError, ValueError):
        return default


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    """自注册独享会员（TAG 定长 7 位，手机号拼满 11 位）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"周转{prefix}-{TAG}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册周转测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 视图接口 ----------
def summary(days=None, token="__admin__"):
    query = "" if days is None else f"?days={days}"
    return call("GET", "/api/admin/inventory/turnover/summary" + query, None,
                ADMIN if token == "__admin__" else token)


def skus(days=None, state=None, limit=None, token="__admin__"):
    params = []
    if days is not None:
        params.append(f"days={days}")
    if state is not None:
        params.append(f"state={state}")
    if limit is not None:
        params.append(f"limit={limit}")
    query = "" if not params else "?" + "&".join(params)
    return call("GET", "/api/admin/inventory/turnover/skus" + query, None,
                ADMIN if token == "__admin__" else token)


def history(sku_id=None, months=None, days=None, token="__admin__"):
    params = []
    if sku_id is not None:
        params.append(f"skuId={sku_id}")
    if months is not None:
        params.append(f"months={months}")
    if days is not None:
        params.append(f"days={days}")
    query = "" if not params else "?" + "&".join(params)
    return call("GET", "/api/admin/inventory/turnover/sku-history" + query, None,
                ADMIN if token == "__admin__" else token)


def int_of(value, default=-1):
    """0 是合法值，不能用 `value or default` 判空（清场断言曾因此把 0 判成 -1）。"""
    return default if value is None else int(value)


def rows_of(view):
    # 排行视图的数组字段叫 items（不是 rows）
    return (view or {}).get("items") or []


def row_of(view, sku_id):
    for row in rows_of(view):
        if int(row.get("skuId") or 0) == sku_id:
            return row
    return None


def bucket_of(view, state):
    for bucket in (view or {}).get("states") or []:
        if bucket.get("state") == state:
            return bucket
    return None


def bucket_count(view, state):
    bucket = bucket_of(view, state)
    return 0 if bucket is None else int(bucket.get("skuCount") or 0)


def bucket_qty(view, state):
    bucket = bucket_of(view, state)
    return 0 if bucket is None else int(bucket.get("stockQty") or 0)


# ---------- 商品与库存 ----------
def first_leaf_category_id():
    st, r = call("GET", "/api/admin/categories/tree", token=ADMIN)
    tree = data_of((st, r)) or []

    def walk(nodes):
        for node in nodes:
            kids = node.get("children") or []
            if not kids:
                return node.get("id")
            found = walk(kids)
            if found:
                return found
        return None

    cid = walk(tree)
    if not cid:
        sys.exit("演示库没有可用分类，先跑 scripts/dev.sh demo")
    return cid


def create_spu(category_id):
    """5 个 SKU：A 慢销 / B 呆滞 / C 无库存 / D 零动销 / E 正常（库存先给 900，够下 9 单）。"""
    body = {
        "name": f"周转样品-{TAG}",
        "categoryId": category_id,
        "skus": [
            {"name": "周转A慢销", "price": 19.90, "stock": 900},
            {"name": "周转B呆滞", "price": 9.90, "stock": 900},
            {"name": "周转C空仓", "price": 29.90, "stock": 900},
            {"name": "周转D零动销", "price": 39.90, "stock": 900},
            {"name": "周转E正常", "price": 49.90, "stock": 900},
        ],
    }
    st, r = call("POST", "/api/admin/spus", body, ADMIN)
    spu_id = data_of((st, r))
    if not spu_id:
        sys.exit(f"建测试商品失败：{st} {r}")
    rows = db_rows(f"select id from pms_sku where spu_id={spu_id} "
                   f"and deleted=0 order by id;") or []
    if len(rows) != 5:
        sys.exit(f"测试商品 SKU 数不对：{rows}")
    return spu_id, [int(row[0]) for row in rows]


def set_cost(sku_id, price):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": price}, ADMIN)


def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return None if value in (None, "NULL", "") else int(value)


def cost_of(sku_id):
    value = db_scalar(f"select coalesce(cost_price, 'NULL') from pms_sku where id={sku_id};")
    return None if value in (None, "NULL", "") else value


# ---------- 下单造销量 ----------
def buy(token, sku_id, quantity):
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
    return order_id


def main():
    global ADMIN
    ADMIN = login()
    member = new_member("会")
    anonymous = None

    spu_id = None
    sku_ids = []
    order_ids = []
    member_id = db_scalar(f"select id from ums_member where nickname = '周转会-{TAG}';") or "0"

    try:
        # ---------- 基线（造数前） ----------
        base = data_of(summary(90)) or {}
        base_sku_count = int(base.get("skuCount") or 0)
        base_stock_qty = int(base.get("stockQty") or 0)
        base_sold_qty = int(base.get("soldQty") or 0)
        base_missing = int(base.get("missingCostCount") or 0)
        base_states = {
            state: (bucket_count(base, state), bucket_qty(base, state))
            for state in ("NORMAL", "SLOW", "DEAD", "ZERO", "EMPTY")
        }
        check("基线：summary 可用、days=90、label 与区间自洽",
              code_of(summary(90)) == 0 and base.get("days") == 90
              and base.get("label") == "近 90 天" and base.get("from") and base.get("to"), base)
        check("基线：五桶 SKU 数合计等于 skuCount",
              sum(v[0] for v in base_states.values()) == base_sku_count,
              (base_sku_count, base_states))
        check("基线：存在在售 SKU（演示数据已播种）", base_sku_count >= 5, base_sku_count)

        # ---------- 权限 ----------
        for path, name in (
            ("/api/admin/inventory/turnover/summary", "summary"),
            ("/api/admin/inventory/turnover/skus", "skus"),
            ("/api/admin/inventory/turnover/sku-history", "sku-history"),
        ):
            st, r = call("GET", path, None, anonymous)
            check(f"匿名访问 {name} 返回 401", st == 401, (st, r))
            st, r = call("GET", path, None, member)
            check(f"会员访问 {name} 返回 403", st == 403, (st, r))

        # ---------- 造数 ----------
        category_id = first_leaf_category_id()
        spu_id, sku_ids = create_spu(category_id)
        sku_a, sku_b, sku_c, sku_d, sku_e = sku_ids
        check("建自建商品成功（5 个 SKU）", len(sku_ids) == 5, sku_ids)

        costs = [(sku_a, 10.00), (sku_b, 2.00), (sku_c, 5.00), (sku_d, 8.00), (sku_e, 1.50)]
        cost_ok = all(code_of(set_cost(sid, price)) == 0 for sid, price in costs)
        check("5 个 SKU 成本价写入成功", cost_ok and cost_of(sku_a) not in (None, "0.00"),
              [(sid, cost_of(sid)) for sid, _ in costs])

        for _ in range(6):
            order_ids.append(buy(member, sku_a, 50))
        for _ in range(3):
            order_ids.append(buy(member, sku_b, 30))
        for _ in range(6):
            order_ids.append(buy(member, sku_e, 50))
        check("下单并支付 15 单成功（A 6×50、B 3×30、E 6×50）", len(order_ids) == 15, order_ids)
        check("A / E 库存各扣 300、B 扣 90",
              stock_of(sku_a) == 600 and stock_of(sku_b) == 810 and stock_of(sku_e) == 600,
              (stock_of(sku_a), stock_of(sku_b), stock_of(sku_e)))

        # 支付时间统一前移 10 天（同时前移创建时间，避免「支付早于创建」）；
        # 10 天既落在 90 天窗口也落在 30 天窗口，用来交叉验证 days 切换
        shifted = sql_exec(
            "update oms_order set pay_time = date_sub(now(), interval 10 day), "
            "created_at = date_sub(now(), interval 10 day) - interval 3 minute "
            f"where id in ({','.join(str(i) for i in order_ids)});")
        check("支付时间前移 SQL 成功（造数不能静默失败）", shifted.returncode == 0,
              shifted.stderr[:200])
        check("15 单支付时间都落在 10 天前",
              db_scalar(f"select count(*) from oms_order where id in "
                        f"({','.join(str(i) for i in order_ids)}) "
                        f"and pay_time < date_sub(now(), interval 9 day);") == "15",
              order_ids)

        # 库存落到目标值（下单已扣，SET 覆盖）：A 250 / B 1200 / C 0 / D 50 / E 30
        targets = [(sku_a, 250), (sku_b, 1200), (sku_c, 0), (sku_d, 50), (sku_e, 30)]
        check("库存覆盖到目标值成功",
              all(code_of(set_stock(sid, value)) == 0 for sid, value in targets)
              and [stock_of(sid) for sid, _ in targets] == [250, 1200, 0, 50, 30],
              [(sid, stock_of(sid)) for sid, _ in targets])

        # ---------- 汇总（与基线做差） ----------
        view90 = data_of(summary(90)) or {}
        check("汇总：skuCount = 基线 + 5",
              int(view90.get("skuCount") or 0) == base_sku_count + 5,
              (base_sku_count, view90.get("skuCount")))
        check("汇总：库存件数 = 基线 + 1530",
              int(view90.get("stockQty") or 0) == base_stock_qty + 1530,
              (base_stock_qty, view90.get("stockQty")))
        check("汇总：期间销量 = 基线 + 690（A 300 + B 90 + E 300）",
              int(view90.get("soldQty") or 0) == base_sold_qty + 690,
              (base_sold_qty, view90.get("soldQty")))
        check("汇总：五桶合计仍等于 skuCount",
              sum(bucket_count(view90, s) for s in
                  ("NORMAL", "SLOW", "DEAD", "ZERO", "EMPTY")) == int(view90.get("skuCount") or 0),
              view90.get("states"))
        check("汇总：SLOW / DEAD / ZERO / EMPTY / NORMAL 各 +1",
              all(bucket_count(view90, s) == base_states[s][0] + 1 for s in
                  ("NORMAL", "SLOW", "DEAD", "ZERO", "EMPTY")),
              {s: (base_states[s][0], bucket_count(view90, s)) for s in base_states})
        check("汇总：缺价计数与本套无关（本套 5 个都有成本价）",
              int(view90.get("missingCostCount") or 0) == base_missing,
              (base_missing, view90.get("missingCostCount")))
        check("汇总：整体周转天数与库存/销量自洽",
              abs(num(view90.get("turnoverDays"))
                  - num(view90.get("stockQty")) / (num(view90.get("soldQty")) / 90)) < 0.2,
              (view90.get("turnoverDays"), view90.get("stockQty"), view90.get("soldQty")))

        # ---------- 排行行级口径 ----------
        rank = data_of(skus(90, "all", 50)) or {}
        rows = rows_of(rank)
        row_a, row_b, row_c = row_of(rank, sku_a), row_of(rank, sku_b), row_of(rank, sku_c)
        row_d, row_e = row_of(rank, sku_d), row_of(rank, sku_e)
        check("排行：limit=50 时 5 个本套 SKU 都在",
              all(x is not None for x in (row_a, row_b, row_c, row_d, row_e)),
              [sku_ids, len(rows)])
        check("排行：A 库存 250 / 销量 300 / 日均 3.3333 / 周转 75.0 / 慢销",
              row_a is not None and int(row_a.get("stock")) == 250
              and int(row_a.get("soldQty")) == 300
              and abs(num(row_a.get("dailyAvg")) - 3.3333) < 0.0002
              and abs(num(row_a.get("turnoverDays")) - 75.0) < 0.05
              and row_a.get("state") == "SLOW" and row_a.get("stateLabel") == "慢销", row_a)
        check("排行：B 库存 1200 / 销量 90 / 周转 1200.0 / 呆滞",
              row_b is not None and int(row_b.get("stock")) == 1200
              and int(row_b.get("soldQty")) == 90
              and abs(num(row_b.get("turnoverDays")) - 1200.0) < 0.5
              and row_b.get("state") == "DEAD", row_b)
        check("排行：C 库存 0 / 无销量 / 周转为 null / 无库存 / 金额 0.00",
              row_c is not None and int(row_c.get("stock")) == 0
              and int(row_c.get("soldQty")) == 0
              and row_c.get("turnoverDays") is None
              and row_c.get("state") == "EMPTY"
              and num(row_c.get("stockAmount"), -1) == 0.0, row_c)
        check("排行：D 库存 50 / 无销量 / 周转为 null / 零动销",
              row_d is not None and int(row_d.get("stock")) == 50
              and int(row_d.get("soldQty")) == 0
              and row_d.get("turnoverDays") is None
              and row_d.get("state") == "ZERO", row_d)
        check("排行：E 库存 30 / 销量 300 / 周转 9.0 / 正常",
              row_e is not None and int(row_e.get("stock")) == 30
              and int(row_e.get("soldQty")) == 300
              and abs(num(row_e.get("turnoverDays")) - 9.0) < 0.05
              and row_e.get("state") == "NORMAL", row_e)
        check("排行：库存金额 = 可用库存 × 成本价（2500/2400/0/400/45）",
              abs(num((row_a or {}).get("stockAmount"), -1) - 2500.00) < 0.01
              and abs(num((row_b or {}).get("stockAmount"), -1) - 2400.00) < 0.01
              and abs(num((row_c or {}).get("stockAmount"), -1) - 0.00) < 0.01
              and abs(num((row_d or {}).get("stockAmount"), -1) - 400.00) < 0.01
              and abs(num((row_e or {}).get("stockAmount"), -1) - 45.00) < 0.01,
              [(x or {}).get("stockAmount") for x in (row_a, row_b, row_c, row_d, row_e)])
        # 排序键照 RANKING 逐字复刻：缺价在后 → 金额降序 → 库存降序 → SKU ID 升序。
        # 干净库里除本套 5 个 SKU 之外全部缺价（演示数据没维护成本价），所以只能整串比键，
        # 不能像首版那样假设「首行金额最大、末行 SKU ID 最大」（CI 就是在这里红的）。
        def rank_key(row):
            amount = row.get("stockAmount")
            return (1 if amount is None else 0,
                    -(num(amount) if amount is not None else 0.0),
                    -int(row.get("stock") or 0),
                    int(row.get("skuId") or 0))

        keys = [rank_key(r) for r in rows]
        check("排行：按库存金额降序、缺价行沉底、末位按 SKU ID 升序",
              all(keys[i] <= keys[i + 1] for i in range(len(keys) - 1)),
              [r.get("stockAmount") for r in rows[:8]])
        check("排行：只含在售 SKU、锁定库存单独展示",
              all(r.get("skuNo") for r in rows)
              and all(int(r.get("lockedStock") or 0) >= 0 for r in rows), rows[:1])

        # ---------- days 切换 ----------
        view30 = data_of(summary(30)) or {}
        rank30 = data_of(skus(30, "all", 50)) or {}
        row_a30 = row_of(rank30, sku_a)
        check("days=30：label 与区间跟着变、五桶合计 = skuCount",
              view30.get("days") == 30 and view30.get("label") == "近 30 天"
              and sum(bucket_count(view30, s) for s in
                      ("NORMAL", "SLOW", "DEAD", "ZERO", "EMPTY"))
              == int(view30.get("skuCount") or 0), view30)
        check("days=30：同一个 A 周转降到 25.0 且转正常（销量不变、分母变小）",
              row_a30 is not None and int(row_a30.get("soldQty")) == 300
              and abs(num(row_a30.get("turnoverDays")) - 25.0) < 0.05
              and row_a30.get("state") == "NORMAL", row_a30)
        check("days=abc 回落 90", (data_of(summary("abc")) or {}).get("days") == 90,
              data_of(summary("abc")))
        check("days=45 回落 90", (data_of(summary(45)) or {}).get("days") == 90,
              data_of(summary(45)))
        check("days=180 放行", (data_of(summary(180)) or {}).get("days") == 180,
              data_of(summary(180)))

        # ---------- state / limit 归一 ----------
        dead_view = data_of(skus(90, "dead", 50)) or {}
        check("state=dead：每行都是呆滞且包含 B",
              all(r.get("state") == "DEAD" for r in rows_of(dead_view))
              and row_of(dead_view, sku_b) is not None, rows_of(dead_view)[:2])
        zero_view = data_of(skus(90, "zero", 50)) or {}
        check("state=zero：每行都是零动销且包含 D",
              all(r.get("state") == "ZERO" for r in rows_of(zero_view))
              and row_of(zero_view, sku_d) is not None, rows_of(zero_view)[:2])
        slow_view = data_of(skus(90, "NOPE", 50)) or {}
        check("state=NOPE 回落 slow（非法值不报错）且包含 A",
              code_of(skus(90, "NOPE", 50)) == 0
              and all(r.get("state") == "SLOW" for r in rows_of(slow_view))
              and row_of(slow_view, sku_a) is not None, rows_of(slow_view)[:2])
        check("limit=3 只回 3 行", len(rows_of(data_of(skus(90, "all", 3)) or {})) == 3,
              len(rows_of(data_of(skus(90, "all", 3)) or {})))
        fallback = [skus(90, "all", value) for value in ("abc", 0, 99)]
        check("limit=abc / 0 / 99（超上限 50）一律回落 20",
              all(len(rows_of(data_of(pair) or {})) == 20 for pair in fallback),
              [len(rows_of(data_of(pair) or {})) for pair in fallback])
        check("limit=50 放行（不回落 20）", code_of(skus(90, "all", 50)) == 0
              and len(rows_of(data_of(skus(90, "all", 50)) or {})) >= 6,
              len(rows_of(data_of(skus(90, "all", 50)) or {})))

        # ---------- sku-history ----------
        hist = data_of(history(sku_a, 6, 90)) or {}
        points = hist.get("points") or []
        check("history：months=6 点集恒 6 个、月份升序、月格式 yyyy-MM",
              len(points) == 6
              and all(len(str(p.get("month"))) == 7 for p in points)
              and [p.get("month") for p in points] == sorted(p.get("month") for p in points),
              points)
        check("history：点求和等于窗口销量 300（空月补 0 不丢件）",
              sum(int(p.get("soldQty") or 0) for p in points) == 300,
              [p.get("soldQty") for p in points])
        check("history：周转天数与状态跟排行同一个 days 窗口（75.0 / 慢销，不是 6 个月折算）",
              abs(num(hist.get("turnoverDays")) - 75.0) < 0.05
              and hist.get("state") == "SLOW" and hist.get("stateLabel") == "慢销"
              and int(hist.get("days") or 0) == 90
              and abs(num(hist.get("turnoverDays"))
                      - num((row_a or {}).get("turnoverDays"))) < 0.001,
              (hist.get("turnoverDays"), hist.get("state"), (row_a or {}).get("turnoverDays")))
        hist30 = data_of(history(sku_a, 6, 30)) or {}
        check("history：days=30 时周转 25.0 / 正常，与排行 days=30 一致",
              abs(num(hist30.get("turnoverDays")) - 25.0) < 0.05
              and hist30.get("state") == "NORMAL" and int(hist30.get("days") or 0) == 30,
              (hist30.get("turnoverDays"), hist30.get("state")))
        check("history：months=3 / 12 点集跟着变、abc 回落 6",
              len((data_of(history(sku_a, 3, 90)) or {}).get("points") or []) == 3
              and len((data_of(history(sku_a, 12, 90)) or {}).get("points") or []) == 12
              and len((data_of(history(sku_a, "abc", 90)) or {}).get("points") or []) == 6,
              None)
        check("history：days=abc 回落 90", int((data_of(history(sku_a, 6, "abc")) or {})
                                              .get("days") or 0) == 90,
              data_of(history(sku_a, 6, "abc")))
        ghost = data_of(history(99999999, 6, 90)) or {}
        check("history：SKU 不存在不报错——名称与状态 null、点集仍补 6 个",
              code_of(history(99999999, 6, 90)) == 0 and ghost.get("skuNo") is None
              and ghost.get("skuName") is None and ghost.get("state") is None
              and ghost.get("turnoverDays") is None and ghost.get("stock") == 0
              and len(ghost.get("points") or []) == 6, ghost)
        bare = data_of(history(None, None, None)) or {}
        check("history：不带任何参数——回落 months=6 / days=90、点集 6 个",
              code_of(history(None, None, None)) == 0 and bare.get("months") == 6
              and bare.get("days") == 90 and len(bare.get("points") or []) == 6, bare)
        check("history：spuName / skuNo / skuName 回填自建商品",
              ghost.get("spuName") is None
              and (hist.get("spuName") or "").startswith("周转样品-")
              and (hist.get("skuNo") or "").startswith("SP"), hist.get("spuName"))

        # ---------- 退款不回退 ----------
        refunded = sql_exec(
            f"update oms_order set status = 6 where id in "
            f"({','.join(str(i) for i in order_ids[:2])});")
        check("退款造数 SQL 成功", refunded.returncode == 0, refunded.stderr[:200])
        after_refund = data_of(summary(90)) or {}
        check("订单改成已退款后期间销量不变（只认 pay_time 是否落窗口）",
              int(after_refund.get("soldQty") or 0) == int(view90.get("soldQty") or 0),
              (view90.get("soldQty"), after_refund.get("soldQty")))
        row_a_refund = row_of(data_of(skus(90, "all", 50)) or {}, sku_a)
        check("A 行销量仍 300（已退款单不回退）",
              row_a_refund is not None and int(row_a_refund.get("soldQty")) == 300,
              row_a_refund)

        # ---------- 下架 ----------
        off = sql_exec(f"update pms_sku set status = 0 where id = {sku_d};")
        check("下架造数 SQL 成功", off.returncode == 0, off.stderr[:200])
        off_view = data_of(summary(90)) or {}
        off_rank = data_of(skus(90, "zero", 50)) or {}
        check("下架后 skuCount 少 1、库存件数少 50",
              int(off_view.get("skuCount") or 0) == int(view90.get("skuCount") or 0) - 1
              and int(off_view.get("stockQty") or 0) == int(view90.get("stockQty") or 0) - 50,
              (off_view.get("skuCount"), off_view.get("stockQty")))
        check("下架后不进零动销排行",
              row_of(off_rank, sku_d) is None
              and bucket_count(off_view, "ZERO") == bucket_count(view90, "ZERO") - 1,
              (row_of(off_rank, sku_d), bucket_count(off_view, "ZERO")))
        sql_exec(f"update pms_sku set status = 1 where id = {sku_d};")
        check("恢复上架后回到原状",
              int((data_of(summary(90)) or {}).get("skuCount") or 0)
              == int(view90.get("skuCount") or 0),
              data_of(summary(90)).get("skuCount"))

        # ---------- 缺价（空 ≠ 0） ----------
        cleared = set_cost(sku_e, None)
        check("清空 E 成本价成功", code_of(cleared) == 0 and cost_of(sku_e) is None,
              (cleared, cost_of(sku_e)))
        missing_view = data_of(summary(90)) or {}
        row_e_missing = row_of(data_of(skus(90, "all", 50)) or {}, sku_e)
        check("缺价行金额为 null（不当 0 算）、状态不受影响",
              row_e_missing is not None and row_e_missing.get("stockAmount") is None
              and row_e_missing.get("costPrice") is None
              and row_e_missing.get("state") == "NORMAL", row_e_missing)
        check("任一行缺价则汇总金额 null、缺价计数 +1",
              missing_view.get("stockAmount") is None
              and int(missing_view.get("missingCostCount") or 0) == base_missing + 1,
              (missing_view.get("stockAmount"), missing_view.get("missingCostCount")))
        check("缺价不影响库存为 0 的行（C 仍 0.00）",
              num((row_of(data_of(skus(90, "all", 50)) or {}, sku_c) or {}).get("stockAmount"),
                  -1) == 0.0, None)
        restored = set_cost(sku_e, 1.50)
        check("恢复成本价后 E 金额回到 45.00",
              code_of(restored) == 0
              and abs(num((row_of(data_of(skus(90, "all", 50)) or {}, sku_e) or {})
                          .get("stockAmount"), -1) - 45.00) < 0.01,
              (row_of(data_of(skus(90, "all", 50)) or {}, sku_e) or {}).get("stockAmount"))

    finally:
        # ---------- 清场 ----------
        orders = ",".join(str(i) for i in order_ids) or "0"
        if order_ids:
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
        sql_exec(f"delete from ums_point_log where member_id = {member_id};")
        sql_exec(f"delete from ums_point_account where member_id = {member_id};")
        sql_exec(f"delete from ums_member where nickname = '周转会-{TAG}';")

        check("清场后本套订单链已删",
              db_scalar(f"select count(*) from oms_order where id in ({orders});") == "0"
              and db_scalar(f"select count(*) from oms_order_item "
                            f"where order_id in ({orders});") == "0", orders)
        check("清场后本套 SKU 的库存流水已删",
              (not sku_ids) or db_scalar(
                  f"select count(*) from pms_stock_log where sku_id in "
                  f"({','.join(str(i) for i in sku_ids)});") == "0", sku_ids)
        check("清场后自建商品与 SKU 已删",
              (spu_id is None) or (
                  db_scalar(f"select count(*) from pms_spu where id = {spu_id};") == "0"
                  and db_scalar(f"select count(*) from pms_sku where spu_id = {spu_id};") == "0"),
              spu_id)

        tail = data_of(summary(90)) or {}
        check("清场后汇总五数回基线",
              int_of(tail.get("skuCount")) == base_sku_count
              and int_of(tail.get("stockQty")) == base_stock_qty
              and int_of(tail.get("soldQty")) == base_sold_qty
              and int_of(tail.get("missingCostCount")) == base_missing,
              (base_sku_count, tail.get("skuCount"), base_stock_qty, tail.get("stockQty"),
               base_sold_qty, tail.get("soldQty"), base_missing, tail.get("missingCostCount")))
        check("清场后五桶计数回基线",
              all(bucket_count(tail, s) == base_states[s][0] for s in base_states),
              {s: (base_states[s][0], bucket_count(tail, s)) for s in base_states})

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M66 库存周转与呆滞分析（纯读）通过 ✅")


if __name__ == "__main__":
    main()
