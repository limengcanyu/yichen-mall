#!/usr/bin/env python3
"""M69 供应商交付绩效（OTIF）回归（第 45 套，接口层）。

覆盖：
  权限   —— 匿名读三端点 401，会员 403
  交期   —— 建单带交期落库；标记已下单可从空补一次；已填交期传不同值报「创建后不可改」；
             已下单的单不能再标记
  准时   —— 首到货日 <= 交期（当天算准时）；未填交期的单不进分母（coverRate 明示覆盖率）
  首到货 —— 一单两批到货只算 1 张单，firstArrived 取全量 MIN（不是最后一次）
  周期   —— P50 / P90 用 nearest-rank（样本 [0, 6, 20] → 6 / 20）
  超期   —— 超期天数、平均/最长、超期排行按天数倒序、limit 生效
  件数   —— 到货/入库/拒收/待退与供应商对账同源（两页数字相等）
  分组   —— 未指定供应商恒排最后；合计 = 各行之和
  参数   —— days 回落 90、limit 越界文案、供应商不存在文案
  只读   —— 三端点前后库存与库存流水条数不变
  清场   —— 补货单/到货/规则/自建供应商全部删除，SKU 供应商与成本价还原，汇总回基线

口径：
  本套自建供应商并把一个演示 SKU 临时挂过去，所以「新供应商行」的指标是本套独享、可精确断言；
  「未指定供应商」组可能被别的数据占着，一律用「与本套基线做差」。
  schema V47（pms_replenish_order.expected_date）。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import datetime
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
_PHONE_SEQ = 0

METRIC_INT_KEYS = [
    "deliveredOrders", "pendingOrders", "withDueOrders", "onTimeOrders", "lateOrders",
    "arrivedQty", "receivedQty", "rejectedQty", "returnedQty", "pendingReturnQty",
]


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
            capture_output=True, text=True, timeout=30,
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


def server_today():
    """服务端（MySQL 容器，TZ=Asia/Shanghai）的「今天」。

    CI runner 是 UTC、容器是 +08，UTC 16:00 之后（北京次日 00:00~08:00）两边差一天；
    用本机 date.today() 造业务日期再跟接口回显比对会假红（v0.80.0 第 48 套即如此）。
    """
    raw = db_scalar("select curdate();")
    return datetime.date.fromisoformat(raw) if raw else datetime.date.today()




def sql_exec(sql):
    return subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-B",
         "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
        capture_output=True, text=True, timeout=30,
    )


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"绩效{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册绩效测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 绩效三端点 ----------
def eval_summary(days=None, supplier_id=None, token=None):
    query = {}
    if days is not None:
        query["days"] = days
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    path = "/api/admin/supplier-eval/summary"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def eval_detail(supplier_id=None, days=None, token=None):
    query = {}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if days is not None:
        query["days"] = days
    path = "/api/admin/supplier-eval/detail"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def eval_late(days=None, limit=None, token=None):
    query = {}
    if days is not None:
        query["days"] = days
    if limit is not None:
        query["limit"] = limit
    path = "/api/admin/supplier-eval/late"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def reconcile_summary(day, supplier_id=None):
    query = {"from": day, "to": day}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    return call("GET", "/api/admin/supplier-reconcile/summary?" + urllib.parse.urlencode(query),
                None, ADMIN)


# ---------- 采购链路（造数） ----------
def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def set_cost(sku_id, cost):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": cost}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_supplier(name):
    return call("POST", "/api/admin/suppliers", {"name": name}, ADMIN)


def create_order(sku_ids, expected_date=None):
    body = {"skuIds": sku_ids, "salesDays": 30}
    if expected_date:
        body["expectedDate"] = expected_date
    return call("POST", "/api/admin/replenish/orders", body, ADMIN)


def mark_ordered(order_id, expected_date=None, remark=None):
    body = {}
    if expected_date:
        body["expectedDate"] = expected_date
    if remark:
        body["remark"] = remark
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", body, ADMIN)


def receive(order_id, order_item_id, arrived, qualified=None, rejected=0):
    """登记到货；免检规则（inspectRequired=0）只能传实到件数，传三数会被后端拒绝。"""
    item = {"orderItemId": order_item_id, "arrivedQty": arrived}
    if qualified is not None:
        item.update({"qualifiedQty": qualified, "concededQty": 0, "rejectedQty": rejected})
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts",
                {"items": [item]}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def stock_log_count():
    value = db_scalar("select count(*) from pms_stock_log;")
    return int(value) if value is not None else None


def metrics_of(row):
    row = row or {}
    return {key: int(row.get(key) or 0) for key in METRIC_INT_KEYS}


def percent(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def row_of(payload, supplier_id):
    for row in (payload or {}).get("suppliers") or []:
        if row.get("supplierId") == supplier_id:
            return row
    return None


def rows_of(payload):
    return list((payload or {}).get("suppliers") or [])


def metric_delta(after, before):
    a, b = metrics_of(after), metrics_of(before)
    return {key: a[key] - b[key] for key in METRIC_INT_KEYS}


def expect_delta(after, before, **expected):
    want = {key: 0 for key in METRIC_INT_KEYS}
    want.update(expected)
    return metric_delta(after, before) == want


def make_order(sku_id, expected_date, remark):
    """建一张单 SKU 的补货单并标记已下单；返回 (orderId, orderItemId, replenishNo)。"""
    st, r = create_order([sku_id])
    created = data_of((st, r)) or {}
    orders = created.get("orders") or []
    if not orders:
        sys.exit(f"生成补货单失败（SKU {sku_id}）：{st} {r}")
    oid = orders[0].get("orderId")
    st, r = mark_ordered(oid, expected_date, remark)
    if code_of((st, r)) != 0:
        sys.exit(f"标记已下单失败（{oid}）：{st} {r}")
    head = order_detail(oid)
    items = head.get("items") or []
    if not items:
        sys.exit(f"补货单 {oid} 没有明细")
    return oid, items[0].get("id"), (head.get("order") or {}).get("replenishNo") or ""


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()
    day = today.isoformat()
    due_on_time = (today + datetime.timedelta(days=3)).isoformat()
    due_late = (today - datetime.timedelta(days=2)).isoformat()
    due_unspecified = (today + datetime.timedelta(days=1)).isoformat()

    # ---------- 0. 选两个在售 SKU：一个临时挂自建供应商，一个保持未指定 ----------
    with_supplier = db_rows(
        "select id, sku_no, supplier_id, cost_price, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 1;"
    )
    without_supplier = db_rows(
        "select id, sku_no, supplier_id, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is null order by id limit 1;"
    )
    if not with_supplier or not without_supplier:
        sys.exit("演示数据不足：需要至少一个带供应商和一个未指定供应商的在售 SKU，"
                 "请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    sku_a, sku_a_no = int(with_supplier[0][0]), with_supplier[0][1]
    old_supplier, old_cost, stock_a = (
        int(with_supplier[0][2]), with_supplier[0][3], int(with_supplier[0][4]))
    sku_b, sku_b_no, stock_b = (
        int(without_supplier[0][0]), without_supplier[0][1], int(without_supplier[0][3]))
    print(f"场景：SKU {sku_a_no}（原供应商 {old_supplier} → 本套自建）与 "
          f"SKU {sku_b_no}（未指定供应商），TAG={TAG}")

    # ---------- 1. 基线（未指定组要按差量断言） ----------
    st, r = eval_summary(90)
    base = data_of((st, r)) or {}
    check("基线汇总可读且回显区间", st == 200 and base.get("days") == 90
          and base.get("label") == "近 90 天" and bool(base.get("totals")), f"{st} {r}")
    base_unspecified = row_of(base, None)
    base_total = base.get("totals") or {}
    base_late_orders = int(base_total.get("lateOrders") or 0)

    created_orders = []
    created_nos = []
    supplier_id = None
    try:
        # ---------- 2. 自建供应商 + 把这个 SKU 临时挂过去（绩效行本套独享） ----------
        st, r = create_supplier(f"绩效e2e {TAG}")
        supplier_id = (data_of((st, r)) or {}).get("id")
        check("自建供应商成功", code_of((st, r)) == 0 and supplier_id, f"{st} {r}")
        if not supplier_id:
            sys.exit(f"自建供应商失败：{st} {r}")
        out = sql_exec(f"update pms_sku set supplier_id={supplier_id} where id={sku_a};")
        check("把演示 SKU 临时挂到自建供应商", out.returncode == 0, out.stderr[:120])
        st, r = set_cost(sku_a, 12.5)
        check("给该 SKU 设成本价 12.50（入库金额可精确断言）", code_of((st, r)) == 0, f"{st} {r}")
        for sku_id in (sku_a, sku_b):
            set_stock(sku_id, 0)
        st, r = save_rules([
            {"skuId": sku_a, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"},
            {"skuId": sku_b, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 0, "remark": f"e2e-{TAG}"},
        ])
        check("批量保存 2 条规则（a 需检 / b 免检）", data_of((st, r)) == 2, f"{st} {r}")

        # ---------- 3. 四张单：准时 / 超期 / 未约定 / 未指定供应商 ----------
        order_a, item_a, no_a = make_order(sku_a, due_on_time, f"准时单 {TAG}")
        created_orders.append(order_a)
        created_nos.append(no_a)
        order_b, item_b, no_b = make_order(sku_a, due_late, f"超期单 {TAG}")
        created_orders.append(order_b)
        created_nos.append(no_b)
        order_c, item_c, no_c = make_order(sku_a, None, f"未约定交期 {TAG}")
        created_orders.append(order_c)
        created_nos.append(no_c)
        order_d, item_d, no_d = make_order(sku_b, due_unspecified, f"未指定供应商 {TAG}")
        created_orders.append(order_d)
        created_nos.append(no_d)
        check("四张补货单都建出来了且单号互不相同",
              len({no_a, no_b, no_c, no_d}) == 4 and all(created_orders), (created_nos, created_orders))

        head_a = (order_detail(order_a) or {}).get("order") or {}
        head_c = (order_detail(order_c) or {}).get("order") or {}
        check("建单带交期落库、未传交期为空",
              head_a.get("expectedDate") == due_on_time and head_c.get("expectedDate") is None,
              (head_a.get("expectedDate"), head_c.get("expectedDate")))
        check("下单后状态 1（已下单）", head_a.get("status") == 1, head_a.get("status"))

        # 交期只能从空补一次：已下单的单再标记会被状态拦住
        st, r = mark_ordered(order_a, (today + datetime.timedelta(days=9)).isoformat())
        check("已下单的单再标记被拒（只允许待下单）",
              code_of((st, r)) != 0 and "待下单" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

        # ---------- 4. 到货：A 两批（首到货要取 MIN）、B/C/D 各一批 ----------
        st, r = receive(order_a, item_a, 10, 8, 2)
        check("单 A 第一批到货 10（合格 8 / 拒收 2）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("rejectedQty") == 2,
              f"{st} {msg_of((st, r))}")
        st, r = receive(order_a, item_a, 3, 3, 0)
        check("单 A 第二批到货 3（合格 3 / 拒收 0）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        head = (order_detail(order_a) or {}).get("order") or {}
        check("单 A 累计入库 11 / 拒收 2，状态 3（部分到货）",
              head.get("receivedQty") == 11 and head.get("rejectedQty") == 2
              and head.get("status") == 3, head)
        st, r = receive(order_b, item_b, 6, 6, 0)
        check("单 B 到货 6（合格 6）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        st, r = receive(order_c, item_c, 5, 5, 0)
        check("单 C 到货 5（合格 5）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        st, r = receive(order_d, item_d, 4)
        check("单 D 到货 4（免检规则只传真到件数）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("receivedQty") == 4,
              f"{st} {msg_of((st, r))}")

        # ---------- 5. 时间改造：A 首到货挪到昨天（两批里更早那条）、下单日拉长算周期 ----------
        rid_a1 = db_scalar(f"select id from pms_replenish_receipt where order_id={order_a} "
                           "order by id limit 1;")
        sql_exec(f"update pms_replenish_receipt set created_at = now() - interval 1 day "
                 f"where id={rid_a1};")
        sql_exec(f"update pms_replenish_order set ordered_at = now() - interval 7 day "
                 f"where id={order_a};")
        sql_exec(f"update pms_replenish_order set ordered_at = now() - interval 20 day "
                 f"where id={order_b};")
        sql_exec(f"update pms_replenish_order set ordered_at = now() - interval 3 day "
                 f"where id={order_d};")

        # ---------- 6. 汇总：新供应商行精确断言 ----------
        st, r = eval_summary(90)
        after = data_of((st, r)) or {}
        mine = row_of(after, supplier_id)
        check("汇总里出现本套自建供应商行", st == 200 and mine is not None, f"{st} {r}")
        if not mine:
            sys.exit(f"汇总里没有自建供应商行：{after}")
        m = mine.get("metrics") or {}
        check("到货单 3 张（A/B/C，A 两批只算一张）", m.get("deliveredOrders") == 3, m)
        check("约定了交期 2 张（C 未填不进分母）", m.get("withDueOrders") == 2, m)
        check("准时 1 / 超期 1（B 超期 2 天）",
              m.get("onTimeOrders") == 1 and m.get("lateOrders") == 1, m)
        check("准时率 50.00%", percent(m.get("onTimeRate")) == Decimal("50.00"), m.get("onTimeRate"))
        check("交期覆盖率 66.67%", percent(m.get("coverRate")) == Decimal("66.67"), m.get("coverRate"))
        check("平均超期 2.00 天 / 最长 2 天",
              percent(m.get("avgLateDays")) == Decimal("2.00") and m.get("maxLateDays") == 2, m)
        check("件数：到货 24 / 入库 22 / 拒收 2",
              (m.get("arrivedQty"), m.get("receivedQty"), m.get("rejectedQty")) == (24, 22, 2), m)
        check("拒收率 8.33% / 入库率 91.67%",
              percent(m.get("rejectRate")) == Decimal("8.33")
              and percent(m.get("receiveRate")) == Decimal("91.67"), m)
        check("待退 2 件、已退 0 件（退货率 0.00%，分母是拒收件）",
              m.get("pendingReturnQty") == 2 and m.get("returnedQty") == 0
              and percent(m.get("returnRate")) == Decimal("0.00"), m)
        check("交付周期 P50 = 6 / P90 = 20（样本 0/6/20 的 nearest-rank）",
              m.get("p50Days") == 6 and m.get("p90Days") == 20, (m.get("p50Days"), m.get("p90Days")))
        check("入库金额 = 22 件 × 12.50 = 275.00",
              percent(m.get("receivedAmount")) == Decimal("275.00"), m.get("receivedAmount"))
        check("关注标记 = true（有超期单）", mine.get("watch") is True, mine.get("watch"))
        check("在途 0 张", m.get("pendingOrders") == 0, m.get("pendingOrders"))

        # ---------- 7. 与对账同源 + 未指定组差量 ----------
        # 对账按「到货时间」归集，绩效件数按「单」给全量；A 的首批在昨天、第二批在今天，
        # 所以两天窗口合计必须正好等于 A/B/C 的全量件数（同一条 reconcileMapper.summarize）。
        yesterday = (today - datetime.timedelta(days=1)).isoformat()
        st1, r1 = reconcile_summary(yesterday, supplier_id)
        st2, r2 = reconcile_summary(day, supplier_id)
        rec1 = (data_of((st1, r1)) or {}).get("rows") or []
        rec2 = (data_of((st2, r2)) or {}).get("rows") or []
        rec_sum = tuple(
            (rec1[0].get(k) or 0) + (rec2[0].get(k) or 0) if rec1 and rec2 else None
            for k in ("arrivedQty", "receivedQty", "rejectedQty"))
        check("与供应商对账同源：昨天+今天两窗合计 = 绩效全量三数",
              rec_sum == (m.get("arrivedQty"), m.get("receivedQty"), m.get("rejectedQty")),
              (rec_sum, (m.get("arrivedQty"), m.get("receivedQty"), m.get("rejectedQty"))))
        check("对账行回显的是本套自建供应商",
              bool(rec2) and rec2[0].get("supplierId") == supplier_id
              and rec2[0].get("supplierName") == f"绩效e2e {TAG}", rec2[:1])
        unspecified = row_of(after, None)
        check("未指定供应商行：到货单 +1 / 交期 +1 / 准时 +1 / 件数 +4",
              unspecified is not None
              and expect_delta(unspecified.get("metrics"), base_unspecified,
                               deliveredOrders=1, withDueOrders=1, onTimeOrders=1,
                               arrivedQty=4, receivedQty=4),
              (unspecified.get("metrics") if unspecified else None,
               (base_unspecified or {}).get("metrics")))
        rows = rows_of(after)
        check("未指定供应商恒排最后一行",
              bool(rows) and rows[-1].get("supplierId") is None,
              [x.get("name") for x in rows])
        check("本套供应商行排在未指定之前且带编码",
              bool(mine.get("code")) and rows.index(mine) < len(rows) - 1, mine.get("code"))
        totals = after.get("totals") or {}
        check("合计：到货单 +4（A/B/C 三张 + D 一张）",
              int(totals.get("deliveredOrders") or 0) - int(base_total.get("deliveredOrders") or 0) == 4,
              (totals.get("deliveredOrders"), base_total.get("deliveredOrders")))
        check("合计：超期单 +1",
              int(totals.get("lateOrders") or 0) - base_late_orders == 1,
              (totals.get("lateOrders"), base_late_orders))
        check("合计件数与两行之和一致（到货 28 = 24 + 4）",
              int(totals.get("arrivedQty") or 0)
              - int(base_total.get("arrivedQty") or 0) == 28,
              (totals.get("arrivedQty"), base_total.get("arrivedQty")))

        # ---------- 8. 明细：首到货取 MIN、分月、结果分布 ----------
        st, r = eval_detail(supplier_id, 90)
        detail = data_of((st, r)) or {}
        check("明细头部回显供应商与区间",
              st == 200 and detail.get("supplierId") == supplier_id
              and detail.get("days") == 90 and detail.get("name") == f"绩效e2e {TAG}", f"{st} {r}")
        orders = detail.get("orders") or []
        check("单据清单 3 条且未截断", len(orders) == 3 and detail.get("ordersTruncated") is False,
              (len(orders), detail.get("ordersTruncated")))
        by_no = {x.get("replenishNo"): x for x in orders}
        order_a_row = by_no.get(no_a) or {}
        check("单 A 首到货 = 昨天那批（取全量 MIN，不是最后一次）",
              str(order_a_row.get("firstArrivedAt") or "").startswith(
                  (today - datetime.timedelta(days=1)).isoformat()),
              order_a_row.get("firstArrivedAt"))
        check("单 A 准时（首到货 <= 交期，当天也算）",
              order_a_row.get("expectedDate") == due_on_time and order_a_row.get("lateDays") == 0,
              order_a_row)
        order_b_row = by_no.get(no_b) or {}
        check("单 B 超期 2 天", order_b_row.get("lateDays") == 2, order_b_row)
        order_c_row = by_no.get(no_c) or {}
        check("单 C 没填交期：expectedDate 为空、超期 0",
              order_c_row.get("expectedDate") is None and order_c_row.get("lateDays") == 0,
              order_c_row)
        check("单 A 到货件数按全量给（13 件，含两批）",
              order_a_row.get("arrivedQty") == 13 and order_a_row.get("rejectedQty") == 2,
              order_a_row)
        months = detail.get("months") or []
        check("分月序列至少本月一行且单数与明细一致",
              bool(months) and months[-1].get("month") == today.strftime("%Y-%m")
              and sum(int(x.get("deliveredOrders") or 0) for x in months) == 3, months)
        check("明细指标与汇总行同一套数",
              metrics_of(detail.get("metrics")) == metrics_of(m), (detail.get("metrics"), m))
        st, r = eval_detail(0, 90)
        uns_detail = data_of((st, r)) or {}
        check("supplierId=0 的明细是未指定供应商组",
              code_of((st, r)) == 0 and uns_detail.get("supplierId") is None
              and uns_detail.get("name") == "未指定供应商", f"{st} {r}")

        # ---------- 9. 超期排行 ----------
        st, r = eval_late(90, 20)
        late = data_of((st, r)) or {}
        items = late.get("items") or []
        mine_late = next((x for x in items if x.get("replenishNo") == no_b), None)
        check("超期排行里有本套超期单且天数 2",
              st == 200 and bool(mine_late) and mine_late.get("lateDays") == 2, f"{st} {r}")
        check("超期排行按天数倒序",
              all(int(a.get("lateDays") or 0) >= int(b.get("lateDays") or 0)
                  for a, b in zip(items, items[1:])), [x.get("lateDays") for x in items])
        check("排行每行带约定日与首到货时间",
              bool(mine_late) and mine_late.get("expectedDate") == due_late
              and bool(mine_late.get("firstArrivedAt")), mine_late)
        st, r = eval_late(90, 1)
        top = (data_of((st, r)) or {}).get("items") or []
        check("limit=1 只回 1 条", len(top) == 1, top)

        # ---------- 10. 参数归一与业务错误 ----------
        st, r = eval_summary(45)
        fallback = data_of((st, r)) or {}
        check("days=45 回落 90（label 同步）",
              fallback.get("days") == 90 and fallback.get("label") == "近 90 天", fallback.get("label"))
        st, r = eval_summary(None, supplier_id)
        check("days 不传同样按 90",
              (data_of((st, r)) or {}).get("days") == 90, data_of((st, r)))
        st, r = eval_late(90, 0)
        check("limit=0 报「条数只能是 1~20 条」", "条数只能是 1~20 条" in msg_of((st, r)), f"{st} {r}")
        st, r = eval_late(90, 21)
        check("limit=21 同样被拒", "条数只能是 1~20 条" in msg_of((st, r)), f"{st} {r}")
        st, r = eval_summary(90, 999999)
        check("供应商不存在报中文业务错误",
              "供应商不存在" in msg_of((st, r)), f"{st} {r}")
        st, r = eval_detail(999999, 90)
        check("明细同样校验供应商存在", "供应商不存在" in msg_of((st, r)), f"{st} {r}")

        # ---------- 11. 在途：再建一张已下单但不到货的单，pendingOrders=1 ----------
        order_e, item_e, no_e = make_order(sku_a, (today + datetime.timedelta(days=5)).isoformat(),
                                          f"在途单 {TAG}")
        created_orders.append(order_e)
        created_nos.append(no_e)
        st, r = eval_summary(90)
        pending = row_of(data_of((st, r)) or {}, supplier_id) or {}
        check("在途 1 张（已下单无任何到货，不受区间限制）",
              (pending.get("metrics") or {}).get("pendingOrders") == 1, pending.get("metrics"))
        check("在途单不进准时率分母（约定了交期但没到货）",
              (pending.get("metrics") or {}).get("withDueOrders") == 2, pending.get("metrics"))

        # 交期只能从空补一次：E 建单时就带了交期，标记时传不同日期被拒
        st, r = create_order([sku_a], (today + datetime.timedelta(days=10)).isoformat())
        created_f = data_of((st, r)) or {}
        f_orders = created_f.get("orders") or []
        order_f = f_orders[0].get("orderId") if f_orders else None
        if order_f:
            created_orders.append(order_f)
        st, r = mark_ordered(order_f, (today + datetime.timedelta(days=20)).isoformat())
        check("建单带交期后再传不同交期报「创建后不可改」",
              "创建后不可改" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = mark_ordered(order_f, (today + datetime.timedelta(days=10)).isoformat())
        check("传同一交期放行", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

        # ---------- 12. 权限 ----------
        st, r = eval_summary(90, token="")
        check("匿名读汇总 401", st == 401, f"{st} {r}")
        st, r = eval_detail(supplier_id, 90, token="")
        check("匿名读明细 401", st == 401, f"{st} {r}")
        st, r = eval_late(90, 10, token="")
        check("匿名读超期排行 401", st == 401, f"{st} {r}")
        member = new_member("权限")
        st, r = eval_summary(90, token=member)
        check("会员读汇总 403", st == 403, f"{st} {r}")
        st, r = eval_detail(supplier_id, 90, token=member)
        check("会员读明细 403", st == 403, f"{st} {r}")
        st, r = eval_late(90, 10, token=member)
        check("会员读超期排行 403", st == 403, f"{st} {r}")

        # ---------- 13. 只读 ----------
        stock_before = {sku_a: stock_of(sku_a), sku_b: stock_of(sku_b)}
        logs_before = stock_log_count()
        eval_summary(90)
        eval_detail(supplier_id, 90)
        eval_late(90, 10)
        check("三端点都是纯读：库存不变",
              {sku_a: stock_of(sku_a), sku_b: stock_of(sku_b)} == stock_before, stock_before)
        check("三端点都是纯读：库存流水条数不变",
              stock_log_count() == logs_before, (logs_before, stock_log_count()))

    finally:
        # ---------- 14. 清场（只锁本套件的单 / 规则 / 供应商 / 流水） ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        sql_exec("delete from pms_replenish_receipt_item where receipt_id in "
                 f"(select id from pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order where id in ({ids});")
        sql_exec(f"delete from pms_replenish_rule where remark='e2e-{TAG}';")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from pms_stock_log where change_type=8 and order_no in ({nos});")
        if supplier_id:
            sql_exec(f"update pms_sku set supplier_id={old_supplier} where id={sku_a};")
            sql_exec(f"delete from pms_supplier where id={supplier_id};")
            check("清场后自建供应商已删除",
                  db_scalar(f"select count(*) from pms_supplier where id={supplier_id};") == "0",
                  supplier_id)
        check("清场后 SKU 的供应商已还原", db_scalar(f"select supplier_id from pms_sku where id={sku_a};")
              == str(old_supplier), (old_supplier, db_scalar(
                  f"select supplier_id from pms_sku where id={sku_a};")))
        set_cost(sku_a, None if old_cost in (None, "", "NULL") else str(old_cost))
        set_stock(sku_a, stock_a)
        set_stock(sku_b, stock_b)
        check("清场后两张 SKU 的库存与成本价已还原",
              stock_of(sku_a) == stock_a and stock_of(sku_b) == stock_b, (stock_a, stock_b))
        check("清场后本套补货单与到货单都没了",
              db_scalar(f"select count(*) from pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({ids});")
              == "0", ids)
        check("清场后 e2e 规则没留残余",
              db_scalar(f"select count(*) from pms_replenish_rule where remark='e2e-{TAG}';") == "0",
              TAG)
        st, r = eval_summary(90)
        restored = data_of((st, r)) or {}
        check("清场后汇总与本套基线深度相等（清场干净且没误伤别的数据）",
              row_of(restored, supplier_id) is None
              and metrics_of(restored.get("totals")) == metrics_of(base_total)
              and metrics_of(row_of(restored, None)) == metrics_of(base_unspecified),
              (restored.get("totals"), base_total))

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M69 供应商交付绩效（OTIF）全链路通过 ✅")


if __name__ == "__main__":
    main()
