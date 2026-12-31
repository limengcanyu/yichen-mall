#!/usr/bin/env python3
"""M70 供应商质量分级回归（第 46 套，接口层）。

覆盖：
  权限   —— 匿名读三端点 401，会员 403
  三分   —— 到货 = 合格 + 让步 + 拒收（M58 硬不变量），三率之和恒 100，让步率单列有值
  评级   —— A（拒收 ≤2.00% 且退货 ≤20%）/ B（其余）/ C（拒收 ≥5.00% 或退货 >50%）/ 样本不足（<100 件）
  退货   —— 建退货单即占额度：returnedQty 立刻 +N、pendingReturnQty 相应减少、退货率与待退率分母都是拒收
  环比   —— 上一等长窗口对照：改善 / 恶化 / 无上期；trend 带宽 0.50 个百分点；gradeChange 降级
  排行   —— 未指定供应商恒排最后 → C 档优先 → 拒收率高的在前
  明细   —— 分月序列、到货行清单按拒收件倒序、含让步行也在清单里、detail(0) 是未指定组
  最差行 —— 按拒收件数倒序、limit 生效与越界文案
  参数   —— days 非数字回落 90（不再 500）、limit 非数字给业务文案、供应商不存在文案
  对账   —— 同窗口 M69 summary 合计七项与 M70 合计完全相等（两页同源）
  只读   —— 三端点前后库存与库存流水条数不变
  清场   —— 单 / 到货 / 退货 / 规则 / 自建供应商全删，SKU 供应商与成本价与库存还原，汇总与基线深度相等

口径：
  本套自建 4 家供应商（A / B / C / 样本不足各一），各把演示 SKU 临时挂过去，所以每家行的指标本套独享、
  可精确断言；「未指定供应商」组可能被别的数据占着，一律「与本套基线做差」。
  历史窗口的到货靠 SQL 把 created_at 前移 100 天造出来（落在上一等长窗口内）。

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
    "arrivedQty", "qualifiedQty", "concededQty", "rejectedQty", "receivedQty",
    "returnedQty", "pendingReturnQty", "missingCostRows",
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
                 {"phone": phone, "password": "abc123456", "nickname": f"质量{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册质量测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 质量三端点 ----------
def quality_summary(days=None, supplier_id=None, token=None):
    query = {}
    if days is not None:
        query["days"] = days
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    path = "/api/admin/supplier-quality/summary"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def quality_detail(supplier_id=None, days=None, token=None):
    query = {}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if days is not None:
        query["days"] = days
    path = "/api/admin/supplier-quality/detail"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def quality_worst(days=None, limit=None, token=None):
    query = {}
    if days is not None:
        query["days"] = days
    if limit is not None:
        query["limit"] = limit
    path = "/api/admin/supplier-quality/worst"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def eval_summary(days=None):
    path = "/api/admin/supplier-eval/summary"
    if days is not None:
        path += "?" + urllib.parse.urlencode({"days": days})
    return call("GET", path, None, ADMIN)


# ---------- 采购链路（造数） ----------
def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def set_cost(sku_id, cost):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": cost}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_supplier(name):
    return call("POST", "/api/admin/suppliers", {"name": name}, ADMIN)


def create_order(sku_ids):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": sku_ids, "salesDays": 30}, ADMIN)


def mark_ordered(order_id, remark=None):
    body = {"remark": remark} if remark else {}
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", body, ADMIN)


def receive(order_id, order_item_id, arrived, qualified, conceded, rejected):
    """需检规则必须传三数（M58：三者之和 = 实到件数）。"""
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts",
                {"items": [{"orderItemId": order_item_id, "arrivedQty": arrived,
                            "qualifiedQty": qualified, "concededQty": conceded,
                            "rejectedQty": rejected}]}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def returnable(order_id):
    return data_of(call("GET", f"/api/admin/purchase-returns/returnable?orderId={order_id}",
                        token=ADMIN)) or []


def create_return(order_id, receipt_item_id, qty, reason):
    return call("POST", "/api/admin/purchase-returns",
                {"orderId": order_id, "reason": reason,
                 "items": [{"receiptItemId": receipt_item_id, "returnQty": qty}]}, ADMIN)


def confirm_return(return_id):
    return call("POST", f"/api/admin/purchase-returns/{return_id}/confirm", None, ADMIN)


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


def make_order(sku_id, remark):
    """建一张单 SKU 的补货单并标记已下单；返回 (orderId, orderItemId, replenishNo)。"""
    st, r = create_order([sku_id])
    orders = (data_of((st, r)) or {}).get("orders") or []
    if not orders:
        sys.exit(f"生成补货单失败（SKU {sku_id}）：{st} {r}")
    oid = orders[0].get("orderId")
    st, r = mark_ordered(oid, remark)
    if code_of((st, r)) != 0:
        sys.exit(f"标记已下单失败（{oid}）：{st} {r}")
    head = order_detail(oid)
    items = head.get("items") or []
    if not items:
        sys.exit(f"补货单 {oid} 没有明细")
    return oid, items[0].get("id"), (head.get("order") or {}).get("replenishNo") or ""


def receipt_item_id_of(order_id):
    """本套每张单只有一个明细行、一次到货，直接取该单最新到货明细行。"""
    value = db_scalar("select i.id from pms_replenish_receipt_item i "
                      "join pms_replenish_receipt r on r.id = i.receipt_id "
                      f"where r.order_id = {order_id} order by i.id desc limit 1;")
    return int(value) if value else None


def shift_receipt_days_ago(order_id, days):
    """把某单的到货与下单时间一起前移，造「上一等长窗口」的到货。"""
    sql_exec(f"update pms_replenish_receipt set created_at = now() - interval {days} day "
             f"where order_id = {order_id};")
    sql_exec(f"update pms_replenish_receipt_item i join pms_replenish_receipt r "
             f"on r.id = i.receipt_id set i.created_at = now() - interval {days} day "
             f"where r.order_id = {order_id};")
    sql_exec(f"update pms_replenish_order set ordered_at = now() - interval {days} day "
             f"where id = {order_id};")


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()
    month = today.strftime("%Y-%m")

    # ---------- 0. 六个可挂供应商在售 SKU + 一个未指定 SKU ----------
    # 每家供应商需要两张单（本期 / 上期）就必须有两个 SKU：同一 SKU 的第二次「生成补货单」
    # 会被补货建议复用在途单上，拿不到第二张单。
    with_supplier = db_rows(
        "select id, sku_no, supplier_id, cost_price, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 6;")
    without_supplier = db_rows(
        "select id, sku_no, supplier_id, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is null order by id limit 1;")
    if not with_supplier or len(with_supplier) < 6 or not without_supplier:
        sys.exit("演示数据不足：需要至少 6 个带供应商、1 个未指定供应商的在售 SKU，"
                 "请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    skus = [
        {
            "id": int(row[0]), "no": row[1], "old_supplier": int(row[2]),
            "old_cost": row[3], "old_stock": int(row[4]), "supplier": None,
        }
        for row in with_supplier
    ]
    sku_u = {
        "id": int(without_supplier[0][0]), "no": without_supplier[0][1],
        "old_stock": int(without_supplier[0][3]),
    }
    print(f"场景：SKU {[x['no'] for x in skus]}（分挂 4 家自建供应商）与 "
          f"{sku_u['no']}（未指定供应商），TAG={TAG}")

    # ---------- 1. 基线（未指定组按差量断言） ----------
    st, r = quality_summary(90)
    base = data_of((st, r)) or {}
    check("基线汇总可读且回显区间", st == 200 and base.get("days") == 90
          and base.get("label") == "近 90 天" and bool(base.get("totals")), f"{st} {r}")
    base_unspecified = row_of(base, None)
    base_total = base.get("totals") or {}

    created_orders = []
    created_nos = []
    returns = []
    supplier_ids = []
    try:
        # ---------- 2. 四家自建供应商（A 一家一 SKU、C/B 各两家 SKU）+ 需检规则 + 成本价 ----------
        for label, indexes in (("A", [0]), ("C", [1, 2]), ("B", [3, 4]), ("样本", [5])):
            st, r = create_supplier(f"质量e2e{label} {TAG}")
            sid = (data_of((st, r)) or {}).get("id")
            if not sid:
                sys.exit(f"自建供应商失败：{st} {r}")
            supplier_ids.append(sid)
            for index in indexes:
                skus[index]["supplier"] = sid
                out = sql_exec(f"update pms_sku set supplier_id={sid} where id={skus[index]['id']};")
                if out.returncode != 0:
                    sys.exit(f"挂供应商失败：{out.stderr[:120]}")
        for sku in skus:
            set_cost(sku["id"], 10)
            set_stock(sku["id"], 0)
        check("四家自建供应商都建出来并把 6 个演示 SKU 挂过去（成本价 10.00、库存 0）",
              len(supplier_ids) == 4 and len(set(supplier_ids)) == 4
              and all(sku["supplier"] for sku in skus), supplier_ids)
        st, r = save_rules([
            {"skuId": sku["id"], "safetyStock": 120, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"} for sku in skus
        ] + [{"skuId": sku_u["id"], "safetyStock": 120, "coverDays": 1, "minOrderQty": 5,
              "inspectRequired": 1, "remark": f"e2e-{TAG}"}])
        check("批量保存 7 条需检规则", data_of((st, r)) == 7, f"{st} {r}")
        set_cost(sku_u["id"], 10)
        set_stock(sku_u["id"], 0)

        # ---------- 3. 造到货：含让步 / 部分拒收 / 全合格 / 样本不足 / 未指定 ----------
        sku_a, sku_c_prev, sku_c, sku_b_prev, sku_b, sku_s = skus
        sup_a, sup_c, sup_b, sup_s = (sku["supplier"] for sku in skus[:1] + skus[1:2]
                                      + skus[3:4] + skus[5:6])

        # A 档：100 件 = 合格 95 + 让步 4 + 拒收 1（拒收 1.00%、退货 0%）→ A
        order_a, item_a, no_a = make_order(sku_a["id"], f"含让步 {TAG}")
        created_orders.append(order_a)
        created_nos.append(no_a)
        st, r = receive(order_a, item_a, 100, 95, 4, 1)
        check("A 档单到货 100（入库 99 = 合格 95 + 让步 4、拒收 1）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("receivedQty") == 99
              and (data_of((st, r)) or {}).get("rejectedQty") == 1, f"{st} {msg_of((st, r))}")
        check("到货单回显的入库金额 = 99 × 10.00 = 990.00",
              percent((data_of((st, r)) or {}).get("receivedAmount")) == Decimal("990.00"),
              data_of((st, r)))

        # C 档：上期 100 件拒收 8（8.00%）→ 本期 100 件拒收 6（6.00%）→ 改善、仍 C
        order_c_prev, item_c_prev, no_c_prev = make_order(sku_c_prev["id"], f"上期拒收多 {TAG}")
        created_orders.append(order_c_prev)
        created_nos.append(no_c_prev)
        st, r = receive(order_c_prev, item_c_prev, 100, 92, 0, 8)
        check("C 档上期单到货 100（拒收 8）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        shift_receipt_days_ago(order_c_prev, 100)

        order_c, item_c, no_c = make_order(sku_c["id"], f"本期部分拒收 {TAG}")
        created_orders.append(order_c)
        created_nos.append(no_c)
        st, r = receive(order_c, item_c, 100, 94, 0, 6)
        check("C 档本期单到货 100（合格 94 / 拒收 6）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

        # B 档：上期 100 件全合格（A 档）→ 本期 100 件拒收 3（3.00%）→ 降级 + 恶化
        order_b_prev, item_b_prev, no_b_prev = make_order(sku_b_prev["id"], f"上期全合格 {TAG}")
        created_orders.append(order_b_prev)
        created_nos.append(no_b_prev)
        st, r = receive(order_b_prev, item_b_prev, 100, 100, 0, 0)
        check("B 档上期单到货 100（全合格）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        shift_receipt_days_ago(order_b_prev, 100)

        order_b, item_b, no_b = make_order(sku_b["id"], f"本期轻微拒收 {TAG}")
        created_orders.append(order_b)
        created_nos.append(no_b)
        st, r = receive(order_b, item_b, 100, 97, 0, 3)
        check("B 档本期单到货 100（合格 97 / 拒收 3）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

        # 样本不足：50 件全合格（< 100 → grade 为空）
        order_s, item_s, no_s = make_order(sku_s["id"], f"样本不足 {TAG}")
        created_orders.append(order_s)
        created_nos.append(no_s)
        st, r = receive(order_s, item_s, 50, 50, 0, 0)
        check("样本不足单到货 50（全合格）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

        # 未指定供应商：10 件（合格 9 / 拒收 1）
        order_u, item_u, no_u = make_order(sku_u["id"], f"未指定供应商 {TAG}")
        created_orders.append(order_u)
        created_nos.append(no_u)
        st, r = receive(order_u, item_u, 10, 9, 0, 1)
        check("未指定供应商单到货 10（合格 9 / 拒收 1）",
              code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

        # 在途：再建一张不收货的单（不影响质量页任何指标）
        order_pending, _, no_pending = make_order(sku_c_prev["id"], f"在途 {TAG}")
        created_orders.append(order_pending)
        created_nos.append(no_pending)

        # ---------- 4. 退货：C 档本期拒收 6 件里退 2 件（建单即占额度） ----------
        ret_items = returnable(order_c) or []
        check("可退清单里有本期到货行且可退 6 件",
              bool(ret_items) and int(ret_items[0].get("returnableQty") or 0) == 6, ret_items[:1])
        rid = receipt_item_id_of(order_c)
        st, r = create_return(order_c, rid, 2, f"外观划痕 {TAG}")
        ret = (data_of((st, r)) or {}).get("id")
        check("建退货单成功（退 2 件）", code_of((st, r)) == 0 and ret, f"{st} {msg_of((st, r))}")
        if ret:
            returns.append(ret)
            st, r = confirm_return(ret)
            check("确认退货单（状态 1 已退货）",
                  code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1,
                  f"{st} {msg_of((st, r))}")

        # ---------- 5. 汇总：四家行精确断言 ----------
        st, r = quality_summary(90)
        after = data_of((st, r)) or {}
        check("汇总可读", st == 200, f"{st} {r}")
        row_a = row_of(after, sup_a)
        row_c = row_of(after, sup_c)
        row_b = row_of(after, sup_b)
        row_s = row_of(after, sup_s)
        check("四家自建供应商都出现在排行里",
              all(x is not None for x in (row_a, row_c, row_b, row_s)),
              [x.get("name") for x in rows_of(after)])
        if not all(x is not None for x in (row_a, row_c, row_b, row_s)):
            sys.exit(f"排行缺行：{after}")

        ma = row_a.get("metrics") or {}
        check("A 档三分件数：到货 100 / 合格 95 / 让步 4 / 拒收 1 / 入库 99",
              (ma.get("arrivedQty"), ma.get("qualifiedQty"), ma.get("concededQty"),
               ma.get("rejectedQty"), ma.get("receivedQty")) == (100, 95, 4, 1, 99), ma)
        check("A 档三率：95.00% / 4.00% / 1.00%（让步率单列，与入库率区分）",
              (percent(ma.get("qualifiedRate")), percent(ma.get("concedeRate")),
               percent(ma.get("rejectRate"))) == (Decimal("95.00"), Decimal("4.00"), Decimal("1.00")), ma)
        check("A 档入库率对照 = 99.00%", percent(ma.get("receiveRate")) == Decimal("99.00"), ma)
        check("A 档退货率 0.00% / 待退 1 件",
              percent(ma.get("returnRate")) == Decimal("0.00")
              and ma.get("pendingReturnQty") == 1, ma)
        check("A 档入库金额 = 99 件 × 10.00 = 990.00",
              percent(ma.get("receivedAmount")) == Decimal("990.00"), ma.get("receivedAmount"))
        check("A 档评级 A 稳定", row_a.get("grade") == "A", row_a.get("grade"))
        check("A 档无上期：prev 全空、trend 为空、gradeChange 为空",
              (row_a.get("prev") or {}).get("arrivedQty") is None
              and row_a.get("trend") is None and row_a.get("gradeChange") is None,
              (row_a.get("prev"), row_a.get("trend"), row_a.get("gradeChange")))

        mc = row_c.get("metrics") or {}
        check("C 档本期件数：到货 100 / 拒收 6 / 已退 2 / 待退 4",
              (mc.get("arrivedQty"), mc.get("rejectedQty"), mc.get("returnedQty"),
               mc.get("pendingReturnQty")) == (100, 6, 2, 4), mc)
        check("C 档拒收率 6.00% / 退货率 33.33% / 待退率 66.67%",
              percent(mc.get("rejectRate")) == Decimal("6.00")
              and percent(mc.get("returnRate")) == Decimal("33.33")
              and percent(mc.get("pendingReturnRate")) == Decimal("66.67"), mc)
        check("C 档评级 C 待整改（拒收 ≥ 5.00%）", row_c.get("grade") == "C", row_c.get("grade"))
        check("C 档环比：上期 8.00% → 本期 6.00%，改善（-2.00 个百分点）",
              row_c.get("trend") == 1
              and percent((row_c.get("prev") or {}).get("rejectRate")) == Decimal("8.00")
              and percent((row_c.get("prev") or {}).get("rejectRateDelta")) == Decimal("-2.00"),
              row_c.get("prev"))
        check("C 档评级不变（上期也是 C）", row_c.get("gradeChange") == 0, row_c.get("gradeChange"))

        mb = row_b.get("metrics") or {}
        check("B 档本期件数：到货 100 / 拒收 3 / 拒收率 3.00%",
              (mb.get("arrivedQty"), mb.get("rejectedQty")) == (100, 3)
              and percent(mb.get("rejectRate")) == Decimal("3.00"), mb)
        check("B 档评级 B 观察（拒收 > 2.00% 但 < 5.00%）", row_b.get("grade") == "B", row_b.get("grade"))
        check("B 档环比恶化：上期 0.00% → 本期 3.00%（+3.00 个百分点）",
              row_b.get("trend") == 2
              and percent((row_b.get("prev") or {}).get("rejectRate")) == Decimal("0.00")
              and percent((row_b.get("prev") or {}).get("rejectRateDelta")) == Decimal("3.00"),
              row_b.get("prev"))
        check("B 档评级降级（上期 A → 本期 B）", row_b.get("gradeChange") == 2, row_b.get("gradeChange"))

        ms = row_s.get("metrics") or {}
        check("样本不足行：到货 50 / 合格 50 / 三率 100.00 · 0.00 · 0.00",
              (ms.get("arrivedQty"), ms.get("qualifiedQty")) == (50, 50)
              and percent(ms.get("qualifiedRate")) == Decimal("100.00"), ms)
        check("样本不足行评级为空（不评级，也不给 B）", row_s.get("grade") is None, row_s.get("grade"))

        # ---------- 6. 三率之和恒 100 ----------
        for name, metrics in (("A", ma), ("C", mc), ("B", mb), ("样本不足", ms)):
            total = (Decimal(str(metrics.get("qualifiedRate") or 0))
                     + Decimal(str(metrics.get("concedeRate") or 0))
                     + Decimal(str(metrics.get("rejectRate") or 0)))
            check(f"{name} 三率之和 = 100（±0.02 容许四舍五入）", abs(total - Decimal("100")) <= Decimal("0.02"),
                  (metrics.get("qualifiedRate"), metrics.get("concedeRate"), metrics.get("rejectRate")))
        totals = after.get("totals") or {}
        totals_sum = (Decimal(str(totals.get("qualifiedRate") or 0))
                      + Decimal(str(totals.get("concedeRate") or 0))
                      + Decimal(str(totals.get("rejectRate") or 0)))
        check("合计三率之和 = 100（±0.02）", abs(totals_sum - Decimal("100")) <= Decimal("0.02"), totals)

        # ---------- 7. 合计 = 行求和、比率按合计重算 ----------
        row_sum = sum(int(x.get("metrics", {}).get("arrivedQty") or 0) for x in rows_of(after))
        check("合计到货件 = 各行之和", int(totals.get("arrivedQty") or 0) == row_sum, (totals, row_sum))
        check("合计合格率按合计值重算（不是各行比率平均）",
              percent(totals.get("qualifiedRate")) == percent(
                  round(Decimal(str(totals.get("qualifiedQty") or 0))
                        / Decimal(str(totals.get("arrivedQty") or 1)) * 100, 2)),
              totals.get("qualifiedRate"))

        # ---------- 8. 排序：未指定最后、C 档优先 ----------
        rows = rows_of(after)
        check("未指定供应商恒排最后一行",
              bool(rows) and rows[-1].get("supplierId") is None, [x.get("name") for x in rows])
        check("C 档行排在 B / A 之前",
              rows.index(row_c) < rows.index(row_b) < rows.index(row_a),
              [x.get("grade") for x in rows])

        # ---------- 9. 明细：分月、行清单、让步行、detail(0) ----------
        st, r = quality_detail(sup_a, 90)
        detail_a = data_of((st, r)) or {}
        check("A 档明细头部回显供应商与区间",
              st == 200 and detail_a.get("supplierId") == sup_a
              and detail_a.get("days") == 90 and detail_a.get("grade") == "A", f"{st} {r}")
        check("A 档明细指标与排行行同一套数",
              metrics_of(detail_a.get("metrics")) == metrics_of(ma),
              (detail_a.get("metrics"), ma))
        months = detail_a.get("months") or []
        check("A 档分月只有本月一行、件数与明细一致",
              len(months) == 1 and months[0].get("month") == month
              and months[0].get("arrivedQty") == 100, months)
        lines = detail_a.get("rows") or []
        check("A 档行清单含让步件（让步 4 / 拒收 1 同在一行）",
              len(lines) == 1 and lines[0].get("concededQty") == 4
              and lines[0].get("rejectedQty") == 1, lines[:1])
        check("A 档未截断", detail_a.get("rowsTruncated") is False, detail_a.get("rowsTruncated"))

        st, r = quality_detail(sup_c, 90)
        detail_c = data_of((st, r)) or {}
        check("C 档明细：本期一行、拒收 6 / 已退 2、金额 940.00",
              st == 200 and len(detail_c.get("rows") or []) == 1
              and (detail_c.get("rows") or [{}])[0].get("rejectedQty") == 6
              and (detail_c.get("rows") or [{}])[0].get("returnedQty") == 2
              and percent((detail_c.get("rows") or [{}])[0].get("amount")) == Decimal("940.00"),
              detail_c.get("rows"))
        check("C 档明细的 months 只覆盖窗口（100 天前的历史单不进分月）",
              len(detail_c.get("months") or []) == 1 and detail_c["months"][0].get("month") == month,
              detail_c.get("months"))
        check("C 档明细 prev 有上期到货 100 件", (detail_c.get("prev") or {}).get("arrivedQty") == 100,
              detail_c.get("prev"))

        st, r = quality_detail(0, 90)
        uns_detail = data_of((st, r)) or {}
        check("supplierId=0 的明细是未指定供应商组",
              code_of((st, r)) == 0 and uns_detail.get("supplierId") is None
              and uns_detail.get("name") == "未指定供应商", f"{st} {r}")
        check("未指定组明细件数 +10（与本套基线做差）",
              int((uns_detail.get("metrics") or {}).get("arrivedQty") or 0)
              - int((base_unspecified or {}).get("metrics", {}).get("arrivedQty") or 0) == 10,
              (uns_detail.get("metrics"), base_unspecified))
        st, r = quality_detail(None, 90)
        check("supplierId 不传同样按未指定组（不落到「查全部」）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("supplierId") is None, f"{st} {r}")

        # ---------- 10. 最差行排行 ----------
        st, r = quality_worst(90, 20)
        worst = data_of((st, r)) or {}
        items = worst.get("items") or []
        check("最差行排行可读且不含 0 拒收行", st == 200
              and all(int(x.get("rejectedQty") or 0) > 0 for x in items), f"{st} {r}")
        check("最差行按拒收件数倒序",
              all(int(x.get("rejectedQty") or 0) >= int(y.get("rejectedQty") or 0)
                  for x, y in zip(items, items[1:])), [x.get("rejectedQty") for x in items])
        mine_worst = [x for x in items if x.get("replenishNo") == no_c]
        check("C 档本期那行出现在排行里（拒收 6 / 到货 100 = 6.00%）",
              bool(mine_worst) and mine_worst[0].get("rejectedQty") == 6
              and percent(mine_worst[0].get("rejectRate")) == Decimal("6.00"), mine_worst[:1])
        st, r = quality_worst(90, 1)
        check("limit=1 只回 1 条", len((data_of((st, r)) or {}).get("items") or []) == 1, data_of((st, r)))

        # ---------- 11. 与 M69 同源对账（同窗口七项完全相等） ----------
        st, r = eval_summary(90)
        eval_totals = (data_of((st, r)) or {}).get("totals") or {}
        same_keys = ["arrivedQty", "receivedQty", "rejectedQty", "returnedQty",
                     "pendingReturnQty", "missingCostRows"]
        check("与 M69 summary 合计六项件数全部相等",
              all(int(totals.get(k) or 0) == int(eval_totals.get(k) or 0) for k in same_keys),
              {k: (totals.get(k), eval_totals.get(k)) for k in same_keys})
        check("与 M69 入库金额相等",
              percent(totals.get("receivedAmount")) == percent(eval_totals.get("receivedAmount")),
              (totals.get("receivedAmount"), eval_totals.get("receivedAmount")))

        # ---------- 12. 参数归一与业务错误 ----------
        st, r = quality_summary(45)
        fallback = data_of((st, r)) or {}
        check("days=45 回落 90（label 同步）",
              fallback.get("days") == 90 and fallback.get("label") == "近 90 天", fallback.get("label"))
        st, r = quality_summary(None)
        check("days 不传同样按 90", (data_of((st, r)) or {}).get("days") == 90, data_of((st, r)))
        st, r = call("GET", "/api/admin/supplier-quality/summary?days=abc", None, ADMIN)
        check("days=abc 回落 90 而不是 code 500 系统繁忙",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("days") == 90, f"{st} {r}")
        st, r = quality_worst(90, 0)
        check("limit=0 报「条数只能是 1~20 条」", "条数只能是 1~20 条" in msg_of((st, r)), f"{st} {r}")
        st, r = quality_worst(90, 21)
        check("limit=21 同样被拒", "条数只能是 1~20 条" in msg_of((st, r)), f"{st} {r}")
        st, r = call("GET", "/api/admin/supplier-quality/worst?limit=abc", None, ADMIN)
        check("limit=abc 也给业务文案（不落 500）",
              code_of((st, r)) == 1000 and "条数只能是 1~20 条" in msg_of((st, r)), f"{st} {r}")
        st, r = quality_summary(90, 999999)
        check("供应商不存在报中文业务错误", "供应商不存在" in msg_of((st, r)), f"{st} {r}")
        st, r = quality_detail(999999, 90)
        check("明细同样校验供应商存在", "供应商不存在" in msg_of((st, r)), f"{st} {r}")

        # ---------- 13. 权限 ----------
        st, r = quality_summary(90, token="")
        check("匿名读汇总 401", st == 401, f"{st} {r}")
        st, r = quality_detail(sup_a, 90, token="")
        check("匿名读明细 401", st == 401, f"{st} {r}")
        st, r = quality_worst(90, 10, token="")
        check("匿名读最差行 401", st == 401, f"{st} {r}")
        member = new_member("权限")
        st, r = quality_summary(90, token=member)
        check("会员读汇总 403", st == 403, f"{st} {r}")
        st, r = quality_detail(sup_a, 90, token=member)
        check("会员读明细 403", st == 403, f"{st} {r}")
        st, r = quality_worst(90, 10, token=member)
        check("会员读最差行 403", st == 403, f"{st} {r}")

        # ---------- 14. 只读 ----------
        sku_ids = [x["id"] for x in skus] + [sku_u["id"]]
        stock_before = {sid: stock_of(sid) for sid in sku_ids}
        logs_before = stock_log_count()
        quality_summary(90)
        quality_detail(sup_a, 90)
        quality_worst(90, 10)
        check("三端点都是纯读：库存不变",
              {sid: stock_of(sid) for sid in sku_ids} == stock_before, stock_before)
        check("三端点都是纯读：库存流水条数不变",
              stock_log_count() == logs_before, (logs_before, stock_log_count()))

    finally:
        # ---------- 15. 清场（只锁本套的单 / 到货 / 退货 / 规则 / 供应商） ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        ret_ids = "(" + (",".join(str(x) for x in returns) or "0") + ")"
        sql_exec(f"delete from pms_purchase_return_item where return_id in {ret_ids};")
        sql_exec(f"delete from pms_purchase_return where id in {ret_ids} or order_id in ({ids});")
        sql_exec("delete from pms_replenish_receipt_item where receipt_id in "
                 f"(select id from pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order where id in ({ids});")
        sql_exec(f"delete from pms_replenish_rule where remark='e2e-{TAG}';")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from pms_stock_log where change_type=8 and order_no in ({nos});")
        for sku in skus:
            sql_exec(f"update pms_sku set supplier_id={sku['old_supplier']} where id={sku['id']};")
            set_cost(sku["id"], None if sku["old_cost"] in (None, "", "NULL") else str(sku["old_cost"]))
            set_stock(sku["id"], sku["old_stock"])
        set_cost(sku_u["id"], None)
        set_stock(sku_u["id"], sku_u["old_stock"])
        if supplier_ids:
            sql_exec("delete from pms_supplier where id in ("
                     + ",".join(str(x) for x in supplier_ids) + ");")
            check("清场后自建供应商已删除",
                  db_scalar("select count(*) from pms_supplier where id in ("
                            + ",".join(str(x) for x in supplier_ids) + ");") == "0", supplier_ids)
        check("清场后 4 个 SKU 的供应商已还原",
              all(db_scalar(f"select supplier_id from pms_sku where id={sku['id']};")
                  == str(sku["old_supplier"]) for sku in skus), [sku["old_supplier"] for sku in skus])
        check("清场后本套补货单 / 到货 / 退货都没了",
              db_scalar(f"select count(*) from pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({ids});")
              == "0"
              and db_scalar(f"select count(*) from pms_purchase_return where order_id in ({ids});") == "0",
              ids)
        check("清场后 e2e 规则没留残余",
              db_scalar(f"select count(*) from pms_replenish_rule where remark='e2e-{TAG}';") == "0", TAG)
        st, r = quality_summary(90)
        restored = data_of((st, r)) or {}
        restored_unspecified = row_of(restored, None)
        check("清场后汇总与本套基线深度相等（清场干净且没误伤别的数据）",
              (restored_unspecified is None) == (base_unspecified is None)
              and metrics_of(restored.get("totals")) == metrics_of(base_total)
              and metrics_of(restored_unspecified) == metrics_of(base_unspecified),
              (restored.get("totals"), base_total))
        check("清场后本套供应商行全部消失",
              all(row_of(restored, sid) is None for sid in supplier_ids), supplier_ids)

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M70 供应商质量分级全链路通过 ✅")


if __name__ == "__main__":
    main()
