#!/usr/bin/env python3
"""M61 采购价与应付金额（成本价 + 采购/到货/对账金额）回归（第 37 套，接口层）。

覆盖：
  成本价 —— PUT /api/admin/skus/{id}/cost-price：设置 / 清空（0 与 null 同义）/
             负价、三位小数、超上限、SKU 不存在的中文文案；匿名 401、会员 403
  预览   —— 单价与建议金额 = 建议量 × 成本价；缺价行金额为空且计入 missingCostCount；
             单行缺价时 preview.totalAmount 为空（不给部分和）
  快照   —— 生成补货单时把成本价写进明细；**之后改 SKU 成本价不回刷历史单**
             （单头 totalAmount 与明细 costPrice 都不变），到货金额也按快照算
  到货   —— 需检行入库金额只算「合格 + 让步」，拒收金额单列；免检行按本次到货；
             缺价行到货金额为空（不是 0），单头因一行缺价而为空
  退货   —— 拒收件退货不冲减入库金额，退货金额单独一列
  对账   —— 供应商行 / 明细行的四金额与件数同源；全缺价供应商行金额为空且 missingCostCount>0；
             合计 = 各行金额之和（只累加有价行）
  导出   —— 15 列表头；供应商行金额与汇总行同源；全缺价行金额列留空（不写 0）
  只读   —— 对账 / 明细 / 导出都不动 pms_sku.stock 与 pms_stock_log；改成本价也不写库存流水
  清场   —— 退货 / 到货 / 补货单 / 规则删除，成本价与主供应商还原，汇总回到造数前基线

口径：
  断言一律用「与本套件基线做差」；金额比较用 0.005 容差（后端两位小数）。
  「基线金额为 null」表示该组区间内原本全是缺价行，此时新增有价金额应恰好等于本次金额。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V42（pms_sku.cost_price / pms_replenish_order_item.cost_price /
pms_replenish_order.total_amount）+ 空 ≠ 0 + 金额快照。
"""
import csv
import datetime
import io
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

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

CSV_HEADER = [
    "supplierCode", "supplierName", "from", "to", "arrivedQty", "receivedQty",
    "rejectedQty", "returnedQty", "pendingReturnQty",
    "receivedAmount", "rejectedAmount", "returnedAmount",
    "receiptCount", "orderCount", "skuCount",
]
NUM_KEYS = [
    "arrivedQty", "receivedQty", "rejectedQty", "returnedQty",
    "pendingReturnQty", "receiptCount", "orderCount", "skuCount", "missingCostCount",
]
MONEY_KEYS = ["receivedAmount", "rejectedAmount", "returnedAmount"]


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


def get_raw(path, token=None):
    """二进制下载：拿状态码、响应头与原始字节（导出走 text/csv，不能按 JSON 解）。"""
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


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
    """自注册独享会员（TAG 定长 7 位，手机号拼满 11 位）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"金额{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册金额测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 成本价 ----------
def set_cost(sku_id, cost, token="__admin__"):
    """token="" 表示真的不带令牌（匿名），默认走管理员。"""
    body = {"costPrice": cost}
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", body,
                ADMIN if token == "__admin__" else token)


def cost_of(sku_id):
    value = db_scalar(f"select cost_price from pms_sku where id={sku_id};")
    return None if value in (None, "NULL", "") else float(value)


# ---------- 补货链路 ----------
def preview(keyword, only_low=True):
    query = {"salesDays": 30, "keyword": keyword, "onlyLow": "true" if only_low else "false"}
    return call("GET", "/api/admin/replenish/preview?" + urllib.parse.urlencode(query), None, ADMIN)


def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_order(sku_ids, sales_days=30):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": sku_ids, "salesDays": sales_days}, ADMIN)


def mark_ordered(order_id):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", {}, ADMIN)


def receive(order_id, items):
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts", {"items": items}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def order_list(status=None, page_size=100):
    query = {"pageNo": 1, "pageSize": page_size}
    if status is not None:
        query["status"] = status
    return data_of(call("GET", "/api/admin/replenish/orders?" + urllib.parse.urlencode(query),
                        None, ADMIN)) or {}


def returnable_of(order_id):
    return data_of(call("GET", f"/api/admin/purchase-returns/returnable?orderId={order_id}",
                        token=ADMIN)) or []


def create_return(order_id, reason, items):
    return call("POST", "/api/admin/purchase-returns",
                {"orderId": order_id, "reason": reason, "items": items}, ADMIN)


def confirm_return(return_id):
    return call("POST", f"/api/admin/purchase-returns/{return_id}/confirm", {}, ADMIN)


# ---------- 对账 ----------
def summary(from_, to_, supplier_id=None, token=None):
    query = {"from": from_, "to": to_}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    return call("GET", "/api/admin/supplier-reconcile/summary?" + urllib.parse.urlencode(query),
                None, token if token is not None else ADMIN)


def detail(from_, to_, supplier_id=None, sku_no=None, page_size=50, token=None):
    query = {"from": from_, "to": to_, "pageNo": 1, "pageSize": page_size}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if sku_no is not None:
        query["skuNo"] = sku_no
    return call("GET", "/api/admin/supplier-reconcile/detail?" + urllib.parse.urlencode(query),
                None, token if token is not None else ADMIN)


def export_path(from_, to_, supplier_id=None):
    query = {"from": from_, "to": to_}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    return "/api/admin/supplier-reconcile/export?" + urllib.parse.urlencode(query)


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def stock_log_count():
    value = db_scalar("select count(*) from pms_stock_log;")
    return int(value) if value is not None else None


def rows_by_supplier(payload):
    indexed = {}
    for row in (payload or {}).get("rows") or []:
        indexed[row.get("supplierId")] = row
    return indexed


def nums_of(row):
    row = row or {}
    return {key: int(row.get(key) or 0) for key in NUM_KEYS}


def delta(after, before):
    after_nums, before_nums = nums_of(after), nums_of(before)
    return {key: after_nums[key] - before_nums[key] for key in NUM_KEYS}


def delta_core(after, before):
    """可加的数字做差；skuCount 是 DISTINCT 计数，跨窗口相减没有意义。"""
    diff = delta(after, before)
    diff.pop("skuCount", None)
    return diff


def money_of(row, key):
    value = (row or {}).get(key)
    return None if value is None else float(value)


def money_expect(after_row, before_row, key, delta_amount):
    """金额断言：基线为 null（该组原本全是缺价行）时，本次有价金额应恰好等于增量。

    <p>null 的语义是「算不全」，所以它**不会**因为新增有价行而变成部分和以外的数：
    基线 null + 本次有价 → 期望恰为本次金额。
    """
    after = money_of(after_row, key)
    before = money_of(before_row, key)
    expected = delta_amount if before is None else before + delta_amount
    return after is not None and abs(after - expected) < 0.005, (before, after, expected)


def approx(actual, expected):
    return actual is not None and abs(float(actual) - float(expected)) < 0.005


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()
    day = today.isoformat()

    # ---------- 0. 选三个演示 SKU：带供应商 / 未指定供应商 / 再一个未指定（临时挂到供应商 3） ----------
    with_supplier = db_rows(
        "select id, sku_no, supplier_id, stock, cost_price from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 1;"
    )
    without_supplier = db_rows(
        "select id, sku_no, supplier_id, stock, cost_price from pms_sku "
        "where deleted=0 and status=1 and supplier_id is null order by id limit 2;"
    )
    if not with_supplier or len(without_supplier or []) < 2:
        sys.exit("演示数据不足：需要至少一个带供应商 + 两个未指定供应商的在售 SKU，"
                 "请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    sku_a, sku_a_no, supplier_id, stock_a, cost_a = (
        int(with_supplier[0][0]), with_supplier[0][1], int(with_supplier[0][2]),
        int(with_supplier[0][3]), with_supplier[0][4])
    sku_b, sku_b_no, stock_b, cost_b = (
        int(without_supplier[0][0]), without_supplier[0][1],
        int(without_supplier[0][3]), without_supplier[0][4])
    sku_c, sku_c_no, stock_c, cost_c = (
        int(without_supplier[1][0]), without_supplier[1][1],
        int(without_supplier[1][3]), without_supplier[1][4])
    # 第三个 SKU 临时挂到一个「不等于 A 供应商」的供应商上：全缺价组才能单独成一行
    other = db_scalar(f"select id from pms_supplier where deleted=0 and id<>{supplier_id} "
                      "order by id limit 1;")
    if other is None:
        sys.exit("演示数据不足：需要至少两家供应商（第三个 SKU 要挂到另一家才能测全缺价组）")
    supplier_c = int(other)
    print(f"场景：A={sku_a_no}(供应商 {supplier_id}) B={sku_b_no}(未指定) "
          f"C={sku_c_no}(临时挂供应商 {supplier_c})，TAG={TAG}")

    st, r = summary(day, day)
    base = data_of((st, r)) or {}
    check("基线汇总可读且回显区间", st == 200 and base.get("from") == day and base.get("to") == day,
          f"{st} {r}")
    base_rows = rows_by_supplier(base)
    base_total = base.get("totals") or {}
    rule_snapshot = {}
    for item in db_rows("select sku_id, safety_stock, cover_days, min_order_qty, enabled, "
                        "inspect_required, remark from pms_replenish_rule "
                        f"where sku_id in ({sku_a},{sku_b},{sku_c}) and deleted=0;") or []:
        rule_snapshot[int(item[0])] = item[1:]

    created_orders = []
    created_nos = []
    created_returns = []
    moved_c = False
    try:
        # ---------- 1. 成本价接口 ----------
        st, r = set_cost(sku_a, 88.50)
        body = data_of((st, r)) or {}
        check("设置成本价 88.50 成功并回显三位标识",
              code_of((st, r)) == 0 and body.get("skuId") == sku_a
              and body.get("skuNo") == sku_a_no and approx(body.get("costPrice"), 88.50),
              f"{st} {r}")
        check("成本价已落库（pms_sku.cost_price=88.50）", approx(cost_of(sku_a), 88.50),
              cost_of(sku_a))
        st, r = set_cost(sku_a, 0)
        check("传 0 等于清空（cost_price 变 NULL）",
              code_of((st, r)) == 0 and cost_of(sku_a) is None, (f"{st} {r}", cost_of(sku_a)))
        st, r = set_cost(sku_a, 88.50)
        st, r = set_cost(sku_a, None)
        check("传 null 同样清空", code_of((st, r)) == 0 and cost_of(sku_a) is None,
              (f"{st} {r}", cost_of(sku_a)))
        st, r = set_cost(sku_a, -1)
        check("负价报「成本价必须大于 0」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "成本价必须大于 0", f"{st} {r}")
        st, r = set_cost(sku_a, 1.234)
        check("三位小数直接拒绝（不四舍五入）",
              code_of((st, r)) != 0 and msg_of((st, r)) == "成本价最多两位小数：1.234", f"{st} {r}")
        check("被拒的非法值没有写库", cost_of(sku_a) is None, cost_of(sku_a))
        st, r = set_cost(sku_a, 100000000)
        check("超过上限报「成本价不能超过 99999999.99」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "成本价不能超过 99999999.99", f"{st} {r}")
        st, r = set_cost(99999999, 10)
        check("SKU 不存在报「SKU 不存在：99999999」",
              code_of((st, r)) != 0 and msg_of((st, r)) == "SKU 不存在：99999999", f"{st} {r}")

        # ---------- 2. 造数：三个 SKU 设成本价 / 库存 / 规则 ----------
        set_cost(sku_a, 88.50)
        set_cost(sku_b, 20.00)
        set_cost(sku_c, None)  # 缺价组
        moved_c = True
        sql_exec(f"update pms_sku set supplier_id={supplier_c} where id={sku_c};")
        for sku_id in (sku_a, sku_b, sku_c):
            set_stock(sku_id, 0)
        st, r = save_rules([
            {"skuId": sku_a, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "enabled": 1, "inspectRequired": 1, "remark": f"e2e-{TAG}"},
            {"skuId": sku_b, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "enabled": 1, "inspectRequired": 0, "remark": f"e2e-{TAG}"},
            {"skuId": sku_c, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "enabled": 1, "inspectRequired": 0, "remark": f"e2e-{TAG}"},
        ])
        check("批量保存 3 条规则（A 需检、B/C 免检）", data_of((st, r)) == 3, f"{st} {r}")

        # ---------- 3. 预览：单价 / 建议金额 / 缺价传播 ----------
        st, r = preview(sku_a_no)
        rows = (data_of((st, r)) or {}).get("rows") or []
        row_a = rows[0] if rows else {}
        check("预览 A 行带成本价 88.50 与建议量", approx(row_a.get("costPrice"), 88.50)
              and int(row_a.get("suggestQty") or 0) > 0, row_a)
        check("预览 A 行金额 = 建议量 × 88.50",
              approx(row_a.get("amount"),
                     round(int(row_a.get("suggestQty") or 0) * 88.50, 2)), row_a)
        preview_a = data_of((st, r)) or {}
        check("预览单行全有价时 totalAmount = 该行金额且 missingCostCount=0",
              approx(preview_a.get("totalAmount"), row_a.get("amount"))
              and int(preview_a.get("missingCostCount") or 0) == 0, preview_a)
        suggest_a = int(row_a.get("suggestQty") or 0)

        st, r = preview(sku_c_no)
        row_c = ((data_of((st, r)) or {}).get("rows") or [{}])[0]
        preview_c = data_of((st, r)) or {}
        check("缺价行 costPrice / amount 都为空（不是 0）",
              row_c.get("costPrice") is None and row_c.get("amount") is None, row_c)
        check("缺价单行 preview.totalAmount 为空、missingCostCount=1",
              preview_c.get("totalAmount") is None
              and int(preview_c.get("missingCostCount") or 0) == 1, preview_c)

        # ---------- 4. 生成补货单：按供应商拆三张，快照落库 ----------
        created = data_of(create_order([sku_a, sku_b, sku_c])) or {}
        split_orders = created.get("orders") or []
        created_orders.extend(x.get("orderId") for x in split_orders if x.get("orderId"))
        check("按供应商拆成 3 张补货单", created.get("orderCount") == 3 and len(split_orders) == 3,
              created.get("splitHint") or created)
        if len(split_orders) != 3:
            sys.exit(f"生成补货单失败：{created}")

        order_a = order_b = order_c = None
        for entry in split_orders:
            oid = entry.get("orderId")
            sid = entry.get("supplierId")
            mark_ordered(oid)
            if sid is not None and int(sid) == supplier_id:
                order_a = oid
            elif sid is None:
                order_b = oid
            else:
                order_c = oid
        check("三张单分别对应 A / B / C", bool(order_a) and bool(order_b) and bool(order_c),
              (order_a, order_b, order_c))

        head_a = order_detail(order_a)
        head_b = order_detail(order_b)
        head_c = order_detail(order_c)
        created_nos.extend([(head_a.get("order") or {}).get("replenishNo"),
                            (head_b.get("order") or {}).get("replenishNo"),
                            (head_c.get("order") or {}).get("replenishNo")])
        item_a = (head_a.get("items") or [{}])[0]
        item_b = (head_b.get("items") or [{}])[0]
        item_c = (head_c.get("items") or [{}])[0]
        check("A 单明细快照成本价 88.50", approx(item_a.get("costPrice"), 88.50), item_a)
        check("A 单单头 totalAmount = 建议量 × 88.50",
              approx((head_a.get("order") or {}).get("totalAmount"),
                     round(suggest_a * 88.50, 2)), head_a.get("order"))
        check("A 单 missingCostCount=0", int((head_a.get("order") or {}).get("missingCostCount")) == 0,
              head_a.get("order"))
        check("B 单明细快照成本价 20.00 且单头金额 = 建议量 × 20.00",
              approx(item_b.get("costPrice"), 20.00)
              and approx((head_b.get("order") or {}).get("totalAmount"),
                         round(int(item_b.get("suggestQty") or 0) * 20.00, 2)), head_b)
        check("C 单明细成本价为空、单头 totalAmount 为空、missingCostCount=1",
              item_c.get("costPrice") is None
              and (head_c.get("order") or {}).get("totalAmount") is None
              and int((head_c.get("order") or {}).get("missingCostCount")) == 1, head_c)

        # ---------- 5. 改 SKU 成本价：历史单与到货金额都不回刷 ----------
        set_cost(sku_a, 99.00)
        set_cost(sku_b, 25.00)
        set_cost(sku_c, 30.00)
        head_a2 = order_detail(order_a)
        head_b2 = order_detail(order_b)
        head_c2 = order_detail(order_c)
        check("改价后 A 单单头金额不变（仍是 88.50 快照）",
              approx((head_a2.get("order") or {}).get("totalAmount"),
                     (head_a.get("order") or {}).get("totalAmount")), head_a2.get("order"))
        check("改价后 A 单明细 costPrice 不变",
              approx((head_a2.get("items") or [{}])[0].get("costPrice"), 88.50),
              head_a2.get("items"))
        check("改价后 B 单明细 costPrice 不变（20.00）",
              approx((head_b2.get("items") or [{}])[0].get("costPrice"), 20.00),
              head_b2.get("items"))
        check("给 C 补上成本价 30 后，C 单单头仍是「算不全」（不回刷）",
              (head_c2.get("order") or {}).get("totalAmount") is None
              and (head_c2.get("items") or [{}])[0].get("costPrice") is None, head_c2)
        pending = order_list(status=1)
        listed = {x.get("id"): x for x in pending.get("records") or []}
        check("补货单列表下发建议金额与缺价计数（A 有价、C 算不全）",
              approx((listed.get(order_a) or {}).get("totalAmount"),
                     (head_a.get("order") or {}).get("totalAmount"))
              and (listed.get(order_c) or {}).get("totalAmount") is None
              and int((listed.get(order_c) or {}).get("missingCostCount")) == 1,
              [listed.get(order_a), listed.get(order_c)])

        # ---------- 6. 到货：入库金额只算合格 + 让步，拒收单列，缺价为空 ----------
        st, r = receive(order_a, [{"orderItemId": item_a.get("id"), "arrivedQty": 10,
                                   "qualifiedQty": 6, "concededQty": 2, "rejectedQty": 2}])
        recv_a = data_of((st, r)) or {}
        check("A 单需检到货 10（合格 6 / 让步 2 / 拒收 2）",
              code_of((st, r)) == 0 and recv_a.get("receivedQty") == 8
              and recv_a.get("rejectedQty") == 2, f"{st} {msg_of((st, r))}")
        check("A 单本次入库金额 = 8 × 88.50（按快照，不按改后的 99）",
              approx(recv_a.get("receivedAmount"), 708.00), recv_a.get("receivedAmount"))
        detail_a = order_detail(order_a)
        receipt_a = (detail_a.get("receipts") or [{}])[0]
        check("A 单到货记录单头金额 708.00", approx(receipt_a.get("receivedAmount"), 708.00),
              receipt_a)
        receipt_line = (receipt_a.get("items") or [{}])[0]
        check("A 单到货明细：单价 88.50 / 入库 708.00 / 拒收 177.00",
              approx(receipt_line.get("unitPrice"), 88.50)
              and approx(receipt_line.get("receivedAmount"), 708.00)
              and approx(receipt_line.get("rejectedAmount"), 177.00), receipt_line)

        st, r = receive(order_b, [{"orderItemId": item_b.get("id"), "arrivedQty": 8}])
        recv_b = data_of((st, r)) or {}
        check("B 单免检到货 8 件，入库金额 = 8 × 20.00",
              code_of((st, r)) == 0 and recv_b.get("receivedQty") == 8
              and approx(recv_b.get("receivedAmount"), 160.00), f"{st} {msg_of((st, r))}")

        st, r = receive(order_c, [{"orderItemId": item_c.get("id"), "arrivedQty": 5}])
        recv_c = data_of((st, r)) or {}
        check("C 单缺价到货 5 件：入库金额为空（不是 0）",
              code_of((st, r)) == 0 and recv_c.get("receivedQty") == 5
              and recv_c.get("receivedAmount") is None, f"{st} {msg_of((st, r))}")
        check("C 单件数照常推进到部分到货（缺价不影响状态机）",
              (recv_c.get("order") or {}).get("status") == 3, recv_c.get("order"))

        # ---------- 7. 退货：不冲减入库金额，退货金额单列 ----------
        ret_rows = returnable_of(order_a)
        row_ret = next((x for x in ret_rows if x.get("skuId") == sku_a), None)
        check("A 单可退 2 件（拒收 2 件）",
              bool(row_ret) and row_ret.get("returnableQty") == 2, ret_rows)
        st, r = create_return(order_a, "外观磨损",
                              [{"receiptItemId": (row_ret or {}).get("receiptItemId"), "returnQty": 1}])
        ret_id = (data_of((st, r)) or {}).get("id")
        check("建退货单 1 件成功", code_of((st, r)) == 0 and bool(ret_id), f"{st} {msg_of((st, r))}")
        if ret_id:
            created_returns.append(ret_id)
            st, r = confirm_return(ret_id)
            check("确认退货成功（0→1），退货不动库存", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")

        # ---------- 8. 对账：行级四金额与汇总 ----------
        st, r = detail(day, day, supplier_id=supplier_id, sku_no=sku_a_no)
        page_a = data_of((st, r)) or {}
        line_a = next((x for x in page_a.get("records") or []
                       if x.get("replenishNo") == (head_a.get("order") or {}).get("replenishNo")), {})
        check("对账明细 A 行：单价 88.50 / 入库 708.00 / 拒收 177.00 / 已退 88.50",
              approx(line_a.get("unitPrice"), 88.50)
              and approx(line_a.get("receivedAmount"), 708.00)
              and approx(line_a.get("rejectedAmount"), 177.00)
              and approx(line_a.get("returnedAmount"), 88.50), line_a)
        st, r = detail(day, day, supplier_id=0, sku_no=sku_b_no)
        line_b = ((data_of((st, r)) or {}).get("records") or [{}])[0]
        check("对账明细 B 行：单价 20.00 / 入库 160.00 / 拒收 0",
              approx(line_b.get("unitPrice"), 20.00)
              and approx(line_b.get("receivedAmount"), 160.00)
              and (line_b.get("rejectedAmount") in (None, 0)), line_b)
        st, r = detail(day, day, supplier_id=supplier_c, sku_no=sku_c_no)
        line_c = ((data_of((st, r)) or {}).get("records") or [{}])[0]
        check("对账明细 C 行：单价与三个金额全为空，件数照常",
              line_c.get("unitPrice") is None and line_c.get("receivedAmount") is None
              and line_c.get("rejectedAmount") is None and line_c.get("returnedAmount") is None
              and line_c.get("receivedQty") == 5, line_c)

        st, r = summary(day, day)
        after = data_of((st, r)) or {}
        after_rows = rows_by_supplier(after)
        row_a_now = after_rows.get(supplier_id)
        row_b_now = after_rows.get(None)
        row_c_now = after_rows.get(supplier_c)
        ok, info = money_expect(row_a_now, base_rows.get(supplier_id), "receivedAmount", 708.00)
        check("供应商行入库金额 = 基线 + 708.00", ok, info)
        ok, info = money_expect(row_a_now, base_rows.get(supplier_id), "rejectedAmount", 177.00)
        check("供应商行拒收金额 = 基线 + 177.00", ok, info)
        ok, info = money_expect(row_a_now, base_rows.get(supplier_id), "returnedAmount", 88.50)
        check("供应商行退货金额 = 基线 + 88.50（退货不冲减入库金额）", ok, info)
        check("供应商行 missingCostCount 不变（本套全是快照有价行）",
              nums_of(row_a_now)["missingCostCount"] == nums_of(base_rows.get(supplier_id))["missingCostCount"],
              (nums_of(base_rows.get(supplier_id)), nums_of(row_a_now)))
        ok, info = money_expect(row_b_now, base_rows.get(None), "receivedAmount", 160.00)
        check("未指定供应商行入库金额 = 基线 + 160.00", ok, info)
        check("全缺价供应商行：三个金额都为空且 missingCostCount ≥ 1",
              money_of(row_c_now, "receivedAmount") is None
              and money_of(row_c_now, "rejectedAmount") is None
              and money_of(row_c_now, "returnedAmount") is None
              and nums_of(row_c_now)["missingCostCount"] >= 1, row_c_now)
        check("件数与 M60 口径一致（到货 +23 / 入库 +21 / 拒收 +2 / 待退 +1）",
              delta_core(after.get("totals"), base_total)
              == {"arrivedQty": 23, "receivedQty": 21, "rejectedQty": 2, "returnedQty": 1,
                  "pendingReturnQty": 1, "receiptCount": 3, "orderCount": 3,
                  "missingCostCount": 1},
              delta_core(after.get("totals"), base_total))
        ok, info = money_expect(after.get("totals"), base_total, "receivedAmount", 868.00)
        check("合计入库金额 = 基线 + 868.00（708 + 160，缺价行不计入）", ok, info)
        ok, info = money_expect(after.get("totals"), base_total, "rejectedAmount", 177.00)
        check("合计拒收金额 = 基线 + 177.00", ok, info)
        ok, info = money_expect(after.get("totals"), base_total, "returnedAmount", 88.50)
        check("合计退货金额 = 基线 + 88.50", ok, info)

        # ---------- 9. 导出 15 列 ----------
        st, headers, raw = get_raw(export_path(day, day), ADMIN)
        ctype = headers.get("Content-Type") or ""
        check("导出返回 200 + text/csv", st == 200 and ctype.startswith("text/csv"),
              f"{st} {ctype}")
        check("导出以 UTF-8 BOM 开头", raw.startswith(b"\xef\xbb\xbf"), raw[:8])
        table = list(csv.reader(io.StringIO(raw.decode("utf-8-sig"))))
        check("导出表头 15 列逐字一致", bool(table) and table[0] == CSV_HEADER,
              table[0] if table else table)
        body = table[1:]
        code_a = str(db_scalar(f"select code from pms_supplier where id={supplier_id};") or "")
        export_a = next((x for x in body if x and x[0] == code_a), None)
        check("导出含本供应商行（区间回显正确）",
              bool(export_a) and export_a[2] == day and export_a[3] == day, export_a)
        if export_a:
            check("导出金额三列与汇总行同源（入库 ≥ 708 / 拒收 ≥ 177 / 退货 ≥ 88.50）",
                  float(export_a[9]) >= 708.00 - 0.005 and float(export_a[10]) >= 177.00 - 0.005
                  and float(export_a[11]) >= 88.50 - 0.005, export_a[9:12])
            check("导出计数三列在金额列之后（表头顺序没串）",
                  export_a[12].isdigit() and export_a[13].isdigit() and export_a[14].isdigit(),
                  export_a[12:15])
        st, headers, raw = get_raw(export_path(day, day, supplier_id=supplier_c), ADMIN)
        single = list(csv.reader(io.StringIO(raw.decode("utf-8-sig"))))
        check("按全缺价供应商过滤导出只出 1 行", st == 200 and len(single) == 2, single)
        if len(single) == 2:
            check("全缺价供应商行的三个金额单元格留空（不是 0.00）",
                  single[1][9] == "" and single[1][10] == "" and single[1][11] == "",
                  single[1][9:12])
            check("全缺价行件数照常（入库 5 件）", single[1][5] == "5", single[1][:9])
        st, headers, raw = get_raw(export_path(day, day, supplier_id=0), ADMIN)
        unspecified = list(csv.reader(io.StringIO(raw.decode("utf-8-sig"))))
        if len(unspecified) == 2:
            check("未指定供应商行入库金额与汇总同源（≥ 160.00）",
                  float(unspecified[1][9]) >= 160.00 - 0.005, unspecified[1][9:12])

        # ---------- 10. 权限 ----------
        st, r = set_cost(sku_a, 1, token="")
        check("匿名改成本价 401", st == 401, f"{st} {r}")
        member = new_member("权限")
        st, r = set_cost(sku_a, 1, token=member)
        check("会员改成本价 403", st == 403, f"{st} {r}")
        st, r = set_cost(sku_a, 1)
        check("管理员仍可正常改成本价（权限分区没误伤）", code_of((st, r)) == 0, f"{st} {r}")
        set_cost(sku_a, 99.00)

        # ---------- 11. 只读断言 ----------
        stock_before = {x: stock_of(x) for x in (sku_a, sku_b, sku_c)}
        logs_before = stock_log_count()
        before = cost_of(sku_a)
        set_cost(sku_a, 77.77)
        check("改成本价不写库存流水", stock_log_count() == logs_before,
              (logs_before, stock_log_count()))
        check("改成本价不动库存", {x: stock_of(x) for x in (sku_a, sku_b, sku_c)} == stock_before,
              stock_before)
        set_cost(sku_a, before)
        summary(day, day)
        detail(day, day, page_size=50)
        get_raw(export_path(day, day), ADMIN)
        check("对账 / 明细 / 导出都是纯读：库存不变",
              {x: stock_of(x) for x in (sku_a, sku_b, sku_c)} == stock_before, stock_before)
        check("对账 / 明细 / 导出都是纯读：库存流水条数不变",
              stock_log_count() == logs_before, (logs_before, stock_log_count()))

    finally:
        # ---------- 12. 清场 ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        ret_ids = f"(select id from pms_purchase_return where order_id in ({ids}))"
        sql_exec(f"delete from pms_purchase_return_item where return_id in {ret_ids};")
        sql_exec(f"delete from pms_purchase_return where order_id in ({ids});")
        sql_exec("delete from pms_replenish_receipt_item where receipt_id in "
                 f"(select id from pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order where id in ({ids});")
        for sku_id in (sku_a, sku_b, sku_c):
            old = rule_snapshot.get(sku_id)
            if old is None:
                sql_exec(f"delete from pms_replenish_rule where sku_id={sku_id} "
                         f"and remark='e2e-{TAG}';")
            else:
                safety, cover, min_qty, enabled, inspect, remark = old
                remark_sql = "NULL" if remark in (None, "NULL", "") else f"'{remark}'"
                sql_exec(f"update pms_replenish_rule set safety_stock={safety}, "
                         f"cover_days={cover}, min_order_qty={min_qty}, enabled={enabled}, "
                         f"inspect_required={inspect}, remark={remark_sql} where sku_id={sku_id};")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from pms_stock_log where change_type=8 and order_no in ({nos});")
        if moved_c:
            sql_exec(f"update pms_sku set supplier_id=null where id={sku_c};")
        for sku_id, original in ((sku_a, cost_a), (sku_b, cost_b), (sku_c, cost_c)):
            set_cost(sku_id, None if original in (None, "NULL", "") else float(original))
        set_stock(sku_a, stock_a)
        set_stock(sku_b, stock_b)
        set_stock(sku_c, stock_c)

        check("清场后补货单 / 到货 / 退货 / 规则都没了",
              db_scalar(f"select count(*) from pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({ids});")
              == "0"
              and db_scalar(f"select count(*) from pms_purchase_return where order_id in ({ids});")
              == "0"
              and db_scalar(f"select count(*) from pms_replenish_rule where remark='e2e-{TAG}';")
              == "0",
              ids)
        check("清场后三个 SKU 的成本价已还原",
              cost_of(sku_a) is None and cost_of(sku_b) is None and cost_of(sku_c) is None,
              (cost_of(sku_a), cost_of(sku_b), cost_of(sku_c)))
        check("清场后第三个 SKU 的主供应商已还原为未指定",
              db_scalar(f"select supplier_id from pms_sku where id={sku_c};") in ("NULL", ""),
              db_scalar(f"select supplier_id from pms_sku where id={sku_c};"))
        check("清场后三个 SKU 库存已还原",
              stock_of(sku_a) == stock_a and stock_of(sku_b) == stock_b
              and stock_of(sku_c) == stock_c,
              (stock_a, stock_of(sku_a), stock_b, stock_of(sku_b), stock_c, stock_of(sku_c)))
        st, r = summary(day, day)
        restored = data_of((st, r)) or {}
        same_rows = rows_by_supplier(restored)
        check("清场后汇总与本套基线深度相等（含金额与缺价计数）",
              same_rows.keys() == rows_by_supplier(base).keys()
              and all(nums_of(same_rows.get(k)) == nums_of(rows_by_supplier(base).get(k))
                      for k in rows_by_supplier(base).keys())
              and all(money_of(same_rows.get(k), key) == money_of(rows_by_supplier(base).get(k), key)
                      for k in rows_by_supplier(base).keys() for key in MONEY_KEYS)
              and nums_of(restored.get("totals")) == nums_of(base.get("totals"))
              and all(money_of(restored.get("totals"), key) == money_of(base.get("totals"), key)
                      for key in MONEY_KEYS),
              (restored.get("totals"), base.get("totals")))

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M61 采购价与应付金额（成本价 + 采购/到货/对账金额）全链路通过 ✅")


if __name__ == "__main__":
    main()
