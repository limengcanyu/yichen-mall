#!/usr/bin/env python3
"""M60 供应商对账（拒收/退货口径汇总 + 月结导出）回归（第 36 套，接口层）。

覆盖：
  权限   —— 匿名读汇总 / 明细 / 导出 401，会员 403
  造数   —— 两个演示 SKU（一个有供应商、一个未指定供应商）各走一单需检到货，含拒收
  汇总   —— 五数（到货 / 入库 / 拒收 / 已退 / 待退）按供应商归集；合计 = 各行之和；
             未指定供应商单独成行且恒定排最后；from/to 回显
  明细   —— 逐到货批次行，五数与供应商行同源；SKU 编码大小写与空格归一后精确匹配；
             分页；上月窗口不含本次到货；supplierId=0 只出未指定行
  占用   —— 建退货单即占额度（已退含未确认），确认后数字不变，取消后释放回原状
  参数   —— 日期倒挂 / 超 366 天 / 格式错、关键词超 32 字、供应商不存在的中文业务错误
  导出   —— text/csv + attachment + UTF-8 BOM + 15 列表头（M61 起含三个金额列）；供应商行数字与汇总一致，
             未指定行 code 留空
  只读   —— 汇总 / 明细 / 导出前后 pms_sku.stock、pms_stock_log 与退货单条数完全不变
  清场   —— 退货单 / 到货 / 补货单 / 规则全部删除，库存还原，汇总回到造数前的基线

口径：
  断言一律用「与本套件基线做差」（演示库里可能有别人造的到货），清场后要求汇总与基线**深度相等**，
  既证明清场干净，又不会误伤其它数据。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V41（新索引 idx_receipt_created）+ 时间锚点＝到货时间，退货确认时间不参与归集。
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
    "pendingReturnQty", "receiptCount", "orderCount", "skuCount",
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
                 {"phone": phone, "password": "abc123456", "nickname": f"对账{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册对账测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 对账接口 ----------
def summary(from_, to_, supplier_id=None, keyword=None, token=None):
    query = {"from": from_, "to": to_}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if keyword is not None:
        query["keyword"] = keyword
    return call("GET", "/api/admin/supplier-reconcile/summary?" + urllib.parse.urlencode(query),
                None, token if token is not None else ADMIN)


def detail(from_, to_, supplier_id=None, sku_no=None, page_no=None, page_size=None, token=None):
    query = {"from": from_, "to": to_}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if sku_no is not None:
        query["skuNo"] = sku_no
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    return call("GET", "/api/admin/supplier-reconcile/detail?" + urllib.parse.urlencode(query),
                None, token if token is not None else ADMIN)


def export_path(from_, to_, supplier_id=None):
    query = {"from": from_, "to": to_}
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    return "/api/admin/supplier-reconcile/export?" + urllib.parse.urlencode(query)


# ---------- 采购链路（造数） ----------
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


def returnable_of(order_id):
    return data_of(call("GET", f"/api/admin/purchase-returns/returnable?orderId={order_id}",
                        token=ADMIN)) or []


def create_return(order_id, reason, items):
    return call("POST", "/api/admin/purchase-returns",
                {"orderId": order_id, "reason": reason, "items": items}, ADMIN)


def confirm_return(return_id):
    return call("POST", f"/api/admin/purchase-returns/{return_id}/confirm", {}, ADMIN)


def cancel_return(return_id):
    return call("POST", f"/api/admin/purchase-returns/{return_id}/cancel", {}, ADMIN)


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def stock_log_count():
    value = db_scalar("select count(*) from pms_stock_log;")
    return int(value) if value is not None else None


def return_count():
    value = db_scalar("select count(*) from pms_purchase_return;")
    return int(value) if value is not None else None


def rows_by_supplier(payload):
    """把汇总行按 supplierId（None 表示未指定）索引，便于做差。"""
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
    """可加的那七个数做差；skuCount 是 DISTINCT 计数，跨窗口相减没有意义（同一 SKU 再来一批不会涨）。"""
    diff = delta(after, before)
    diff.pop("skuCount", None)
    return diff


def main():
    global ADMIN
    ADMIN = login()
    today = server_today()
    day = today.isoformat()
    last_month_end = today.replace(day=1) - datetime.timedelta(days=1)
    last_month_from = last_month_end.replace(day=1).isoformat()
    last_month_to = last_month_end.isoformat()

    # ---------- 0. 选两个演示 SKU：一个有供应商、一个未指定供应商 ----------
    with_supplier = db_rows(
        "select id, sku_no, supplier_id, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is not null order by id limit 1;"
    )
    without_supplier = db_rows(
        "select id, sku_no, supplier_id, stock from pms_sku "
        "where deleted=0 and status=1 and supplier_id is null order by id limit 1;"
    )
    if not with_supplier or not without_supplier:
        sys.exit("演示数据不足：需要至少一个带供应商和一个未指定供应商的在售 SKU，"
                 "请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    sku_a, sku_a_no, supplier_id, stock_a = (
        int(with_supplier[0][0]), with_supplier[0][1], int(with_supplier[0][2]),
        int(with_supplier[0][3]))
    sku_b, sku_b_no, stock_b = (
        int(without_supplier[0][0]), without_supplier[0][1], int(without_supplier[0][3]))
    print(f"场景：SKU {sku_a_no}（供应商 {supplier_id}）与 SKU {sku_b_no}（未指定供应商），TAG={TAG}")

    # ---------- 1. 造数前的基线（后面全部用差量断言） ----------
    st, r = summary(day, day)
    base = data_of((st, r)) or {}
    check("基线汇总可读且回显区间", st == 200 and base.get("from") == day and base.get("to") == day,
          f"{st} {r}")
    base_rows = rows_by_supplier(base)
    base_total = base.get("totals") or {}

    created_orders = []
    created_nos = []
    created_returns = []
    logs_after_receive = None
    try:
        for sku_id in (sku_a, sku_b):
            set_stock(sku_id, 0)
        st, r = save_rules([
            {"skuId": sku_a, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"},
            {"skuId": sku_b, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"},
        ])
        check("批量保存 2 条需检规则", data_of((st, r)) == 2, f"{st} {r}")

        # M57 拆单：两个 SKU 供应商不同，会拆成 2 张补货单（一张未指定供应商）
        created = data_of(create_order([sku_a, sku_b])) or {}
        split_orders = created.get("orders") or []
        # 先登记单号再断言：中途失败时 finally 也能把已建成的单清干净
        created_orders.extend(x.get("orderId") for x in split_orders if x.get("orderId"))
        check("按供应商拆成 2 张补货单（其中 1 张未指定供应商）",
              created.get("orderCount") == 2 and len(split_orders) == 2
              and sum(1 for x in split_orders if x.get("supplierId") is None) == 1,
              created.get("splitHint"))
        if len(split_orders) != 2:
            sys.exit(f"生成补货单失败：{created}")

        order_a, order_b, no_a, no_b = None, None, "", ""
        for entry in split_orders:
            oid = entry.get("orderId")
            mark_ordered(oid)
            head = order_detail(oid)
            order_head = head.get("order") or {}
            first_item = (head.get("items") or [{}])[0]
            order_no = order_head.get("replenishNo") or ""
            created_nos.append(order_no)
            if order_head.get("supplierId") is not None:
                order_a, no_a = oid, order_no
                arrived, qualified, rejected = 10, 6, 4
            else:
                order_b, no_b = oid, order_no
                arrived, qualified, rejected = 8, 5, 3
            st, r = receive(oid, [{"orderItemId": first_item.get("id"), "arrivedQty": arrived,
                                   "qualifiedQty": qualified, "concededQty": 0,
                                   "rejectedQty": rejected}])
            label = "带供应商单" if order_head.get("supplierId") is not None else "未指定单"
            check(f"{label}到货 {arrived} 件、拒收 {rejected} 件", code_of((st, r)) == 0
                  and (data_of((st, r)) or {}).get("rejectedQty") == rejected,
                  f"{st} {msg_of((st, r))}")
            head = (order_detail(oid) or {}).get("order") or {}
            check(f"{label} status=3 且入库 {qualified} / 拒收 {rejected}",
                  head.get("status") == 3 and head.get("receivedQty") == qualified
                  and head.get("rejectedQty") == rejected, head)
        check("两张补货单都建出来了且各自带单号",
              bool(order_a) and bool(order_b) and no_a != no_b, (order_a, no_a, order_b, no_b))
        order_id = order_a
        logs_after_receive = stock_log_count()

        # ---------- 2. 汇总：五数、合计、未指定分组与排序 ----------
        st, r = summary(day, day)
        after = data_of((st, r)) or {}
        after_rows = rows_by_supplier(after)
        check("汇总能读出本套两家（有供应商 + 未指定）",
              supplier_id in after_rows and None in after_rows,
              list(after_rows.keys()))
        check("带供应商行：到货 +10 / 入库 +6 / 拒收 +4 / 已退 +0 / 待退 +4",
              delta_core(after_rows.get(supplier_id), base_rows.get(supplier_id))
              == {"arrivedQty": 10, "receivedQty": 6, "rejectedQty": 4, "returnedQty": 0,
                  "pendingReturnQty": 4, "receiptCount": 1, "orderCount": 1},
              delta_core(after_rows.get(supplier_id), base_rows.get(supplier_id)))
        check("未指定供应商行：到货 +8 / 入库 +5 / 拒收 +3 / 待退 +3",
              delta_core(after_rows.get(None), base_rows.get(None))
              == {"arrivedQty": 8, "receivedQty": 5, "rejectedQty": 3, "returnedQty": 0,
                  "pendingReturnQty": 3, "receiptCount": 1, "orderCount": 1},
              delta_core(after_rows.get(None), base_rows.get(None)))
        check("合计 = 两行之和（+18 / +11 / +7 / +0 / +7）",
              delta_core(after.get("totals"), base_total)
              == {"arrivedQty": 18, "receivedQty": 11, "rejectedQty": 7, "returnedQty": 0,
                  "pendingReturnQty": 7, "receiptCount": 2, "orderCount": 2},
              delta_core(after.get("totals"), base_total))
        check("skuCount 是去重计数：只增不减（本套两家都进了汇总）",
              nums_of(after_rows.get(supplier_id))["skuCount"]
              >= nums_of(base_rows.get(supplier_id))["skuCount"] + (0 if supplier_id in base_rows else 1)
              and nums_of(after_rows.get(None))["skuCount"] >= 1
              and nums_of(after.get("totals"))["skuCount"] >= nums_of(base_total)["skuCount"],
              (nums_of(after_rows.get(supplier_id)).get("skuCount"),
               nums_of(after.get("totals")).get("skuCount")))
        names = [x.get("supplierName") for x in after.get("rows") or []]
        check("未指定供应商恒定排在最后一行",
              bool(names) and names[-1] == "未指定供应商", names)
        check("每行「已退 + 待退 = 拒收」恒成立",
              all(nums_of(x)["returnedQty"] + nums_of(x)["pendingReturnQty"] == nums_of(x)["rejectedQty"]
                  for x in after.get("rows") or []),
              [nums_of(x) for x in after.get("rows") or []])
        st, r = summary(day, day, supplier_id=0)
        only_unspecified = data_of((st, r)) or {}
        check("supplierId=0 只出未指定供应商一行",
              len(only_unspecified.get("rows") or []) == 1
              and (only_unspecified.get("rows") or [{}])[0].get("supplierId") is None,
              only_unspecified.get("rows"))
        only_rows = only_unspecified.get("rows") or []
        check("supplierId=0 的合计等于该行自己",
              len(only_rows) == 1
              and nums_of(only_unspecified.get("totals")) == nums_of(only_rows[0]),
              only_unspecified)

        # ---------- 3. 明细：同源、归一、分页与窗口 ----------
        st, r = detail(day, day, supplier_id=supplier_id, page_size=50)
        page = data_of((st, r)) or {}
        mine = [x for x in page.get("records") or [] if x.get("replenishNo") == no_a
                and x.get("skuId") == sku_a]
        check("明细能查到本套 a 行的到货批次", len(mine) == 1, page.get("records"))
        row_a = mine[0] if mine else {}
        check("明细 a 行五数与汇总行同源（10 / 6 / 4 / 0 / 4）",
              [row_a.get(k) for k in ("arrivedQty", "receivedQty", "rejectedQty",
                                       "returnedQty", "pendingReturnQty")] == [10, 6, 4, 0, 4],
              row_a)
        check("明细行带到货单号、补货单号与 SKU 名称",
              bool(row_a.get("receiptNo")) and row_a.get("replenishNo") == no_a
              and bool(row_a.get("skuName")), row_a)
        st, r = detail(day, day, supplier_id=supplier_id, sku_no=f"  {sku_a_no.lower()}  ")
        normalized = data_of((st, r)) or {}
        check("SKU 编码小写 + 前后空格归一后命中同一行",
              any(x.get("receiptNo") == row_a.get("receiptNo")
                  and x.get("skuId") == sku_a for x in normalized.get("records") or []),
              normalized.get("records"))
        st, r = detail(day, day, supplier_id=supplier_id, sku_no="NO-SUCH-SKU-XYZ")
        check("SKU 编码不匹配时明细 total=0",
              (data_of((st, r)) or {}).get("total") == 0, data_of((st, r)))
        st, r = detail(day, day, supplier_id=supplier_id, page_no=1, page_size=1)
        paged = data_of((st, r)) or {}
        check("明细分页：pageSize=1 只回 1 行且 total ≥ 1",
              len(paged.get("records") or []) <= 1 and (paged.get("total") or 0) >= 1, paged)
        st, r = detail(last_month_from, last_month_to, supplier_id=supplier_id, page_size=50)
        last_month = data_of((st, r)) or {}
        check("上月窗口不含本次到货（时间锚点是到货时间）",
              all(x.get("replenishNo") != no_a
                  for x in last_month.get("records") or []), last_month.get("records"))
        st, r = detail(day, day, supplier_id=0, page_size=50)
        unspecified_detail = data_of((st, r)) or {}
        check("supplierId=0 的明细全部属于未指定供应商",
              bool(unspecified_detail.get("records"))
              and all(x.get("supplierId") is None for x in unspecified_detail.get("records") or []),
              unspecified_detail.get("records"))

        # ---------- 4. 退货占用：已退含未确认、确认不改数字、取消释放 ----------
        ret_rows = returnable_of(order_id)
        row_ret = next((x for x in ret_rows if x.get("skuId") == sku_a), None)
        check("可退清单出 a 行（拒收 4、可退 4）",
              bool(row_ret) and row_ret.get("rejectedQty") == 4
              and row_ret.get("returnableQty") == 4, ret_rows)
        receipt_item_id = (row_ret or {}).get("receiptItemId")

        st, r = create_return(order_id, "外观磨损", [{"receiptItemId": receipt_item_id, "returnQty": 2}])
        ret1 = (data_of((st, r)) or {}).get("id")
        check("建退货单退 2 件（待退货）", code_of((st, r)) == 0 and bool(ret1),
              f"{st} {msg_of((st, r))}")
        if ret1:
            created_returns.append(ret1)
        st, r = summary(day, day)
        held = rows_by_supplier(data_of((st, r)) or {}).get(supplier_id)
        check("建单即占额度：已退 +2、待退仍 2（4 − 2）",
              nums_of(held)["returnedQty"] - nums_of(base_rows.get(supplier_id))["returnedQty"] == 2
              and nums_of(held)["pendingReturnQty"]
              - nums_of(base_rows.get(supplier_id))["pendingReturnQty"] == 2, nums_of(held))
        st, r = detail(day, day, supplier_id=supplier_id, page_size=50)
        row_detail = next((x for x in (data_of((st, r)) or {}).get("records") or []
                           if x.get("replenishNo") == no_a and x.get("skuId") == sku_a), {})
        check("明细下发的已退 / 待退也是实时值（2 / 2）",
              row_detail.get("returnedQty") == 2 and row_detail.get("pendingReturnQty") == 2,
              row_detail)
        st, r = confirm_return(ret1)
        check("确认已退成功（0→1）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        st, r = summary(day, day)
        confirmed = rows_by_supplier(data_of((st, r)) or {}).get(supplier_id)
        check("确认后对账数字不变（已退仍 2、待退仍 2）",
              nums_of(confirmed)["returnedQty"] == nums_of(held)["returnedQty"]
              and nums_of(confirmed)["pendingReturnQty"] == nums_of(held)["pendingReturnQty"],
              nums_of(confirmed))

        st, r = create_return(order_id, "运输破损", [{"receiptItemId": receipt_item_id, "returnQty": 1}])
        ret2 = (data_of((st, r)) or {}).get("id")
        check("再建一张退 1 件（额度剩 2）", code_of((st, r)) == 0 and bool(ret2),
              f"{st} {msg_of((st, r))}")
        st, r = summary(day, day)
        held2 = rows_by_supplier(data_of((st, r)) or {}).get(supplier_id)
        check("占用累加：已退 3 / 待退 1",
              nums_of(held2)["returnedQty"] - nums_of(base_rows.get(supplier_id))["returnedQty"] == 3
              and nums_of(held2)["pendingReturnQty"]
              - nums_of(base_rows.get(supplier_id))["pendingReturnQty"] == 1, nums_of(held2))
        st, r = cancel_return(ret2)
        check("取消第二张单成功（0→2）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        st, r = summary(day, day)
        released = rows_by_supplier(data_of((st, r)) or {}).get(supplier_id)
        check("取消后额度释放，已退回到 2 / 待退回到 2",
              nums_of(released)["returnedQty"] - nums_of(base_rows.get(supplier_id))["returnedQty"] == 2
              and nums_of(released)["pendingReturnQty"]
              - nums_of(base_rows.get(supplier_id))["pendingReturnQty"] == 2, nums_of(released))

        # ---------- 5. 参数校验 ----------
        st, r = summary("2026-12-31", "2026-12-01")
        check("日期倒挂报中文文案", code_of((st, r)) != 0
              and msg_of((st, r)) == "开始日期不能晚于结束日期", f"{st} {r}")
        st, r = summary("2024-01-01", "2026-12-31")
        check("超过 366 天报中文文案", code_of((st, r)) != 0
              and msg_of((st, r)) == "统计区间最多 366 天", f"{st} {r}")
        st, r = summary("2026/12/01", day)
        check("日期格式错报中文文案", code_of((st, r)) != 0
              and msg_of((st, r)) == "日期格式不正确", f"{st} {r}")
        st, r = summary(day, day, keyword="超" * 33)
        check("关键词超 32 字报中文文案", code_of((st, r)) != 0
              and msg_of((st, r)) == "关键词最多 32 字", f"{st} {r}")
        st, r = summary(day, day, supplier_id=999999)
        check("供应商不存在报中文文案", code_of((st, r)) != 0
              and msg_of((st, r)) == "供应商不存在：999999", f"{st} {r}")
        st, r = detail(day, day, supplier_id=999999)
        check("明细同样校验供应商存在性", code_of((st, r)) != 0, f"{st} {r}")

        # ---------- 6. 月结导出 ----------
        st, headers, raw = get_raw(export_path(day, day), ADMIN)
        ctype = headers.get("Content-Type") or ""
        check("导出返回 200 + text/csv", st == 200 and ctype.startswith("text/csv"),
              f"{st} {ctype}")
        disposition = headers.get("Content-Disposition") or ""
        check("导出带附件名且是 .csv",
              "attachment" in disposition and ".csv" in disposition, disposition)
        check("导出以 UTF-8 BOM 开头", raw.startswith(b"\xef\xbb\xbf"), raw[:8])
        text = raw.decode("utf-8-sig")
        table = list(csv.reader(io.StringIO(text)))
        check("导出表头 15 列逐字一致", bool(table) and table[0] == CSV_HEADER, table[0] if table else table)
        body = table[1:]
        code_of_supplier = str(db_scalar(f"select code from pms_supplier where id={supplier_id};") or "")
        export_row = next((x for x in body if x and x[0] == code_of_supplier), None)
        check("导出含本供应商一行（编码与名称正确）",
              bool(export_row) and export_row[1]
              and export_row[2] == day and export_row[3] == day, export_row)
        if export_row:
            check("导出五数与汇总行一致（到货 ≥10、拒收 ≥4、已退 ≥2）",
                  int(export_row[4]) >= 10 and int(export_row[6]) >= 4 and int(export_row[7]) >= 2,
                  export_row)
            check("三个金额单元格是空串或两位小数（M61：缺价留空，不写 0.00）",
                  all(cell == "" or (cell.count(".") == 1 and len(cell.split(".")[1]) == 2)
                      for cell in export_row[9:12]), export_row[9:12])
            check("计数三列仍在金额列之后（12/13/14）",
                  all(export_row[i].isdigit() for i in (12, 13, 14)), export_row[12:15])
        check("未指定供应商行的编码列留空（不是 null 字样）",
              any(x and x[0] == "" and x[1] == "未指定供应商" for x in body),
              [x[:3] for x in body if x and x[1] == "未指定供应商"])
        st, headers, raw = get_raw(export_path(day, day, supplier_id=supplier_id), ADMIN)
        single = list(csv.reader(io.StringIO(raw.decode("utf-8-sig"))))
        check("按供应商过滤导出只出 1 行数据",
              st == 200 and len(single) == 2 and single[1][0] == code_of_supplier, single)

        # ---------- 7. 权限 ----------
        st, r = call("GET", "/api/admin/supplier-reconcile/summary?from=" + day + "&to=" + day)
        check("匿名读汇总 401", st == 401, f"{st} {r}")
        st, r = call("GET", "/api/admin/supplier-reconcile/detail?from=" + day + "&to=" + day)
        check("匿名读明细 401", st == 401, f"{st} {r}")
        st, _, _ = get_raw(export_path(day, day))
        check("匿名导出 401", st == 401, st)
        member = new_member("权限")
        st, r = summary(day, day, token=member)
        check("会员读汇总 403", st == 403, f"{st} {r}")
        st, r = detail(day, day, token=member)
        check("会员读明细 403", st == 403, f"{st} {r}")
        st, _, _ = get_raw(export_path(day, day), member)
        check("会员导出 403", st == 403, st)

        # ---------- 8. 只读断言 ----------
        stock_before = {sku_a: stock_of(sku_a), sku_b: stock_of(sku_b)}
        logs_before = stock_log_count()
        returns_before = return_count()
        summary(day, day)
        detail(day, day, page_size=50)
        get_raw(export_path(day, day), ADMIN)
        check("汇总 / 明细 / 导出都是纯读：库存不变",
              {sku_a: stock_of(sku_a), sku_b: stock_of(sku_b)} == stock_before, stock_before)
        check("汇总 / 明细 / 导出都是纯读：库存流水条数不变",
              stock_log_count() == logs_before, (logs_before, stock_log_count()))
        check("汇总 / 明细 / 导出都是纯读：退货单条数不变",
              return_count() == returns_before, (returns_before, return_count()))

    finally:
        # ---------- 9. 清场（只锁本套件的补货单 / 规则 / 流水） ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        ret_ids = f"(select id from pms_purchase_return where order_id in ({ids}))"
        sql_exec(f"delete from pms_purchase_return_item where return_id in {ret_ids};")
        sql_exec(f"delete from pms_purchase_return where order_id in ({ids});")
        sql_exec("delete from pms_replenish_receipt_item where receipt_id in "
                 f"(select id from pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order where id in ({ids});")
        sql_exec(f"delete from pms_replenish_rule where remark='e2e-{TAG}';")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from pms_stock_log where change_type=8 and order_no in ({nos});")
        set_stock(sku_a, stock_a)
        set_stock(sku_b, stock_b)

        check("清场后本套的退货单与明细都没了",
              db_scalar(f"select count(*) from pms_purchase_return where order_id in ({ids});") == "0"
              and db_scalar("select count(*) from pms_purchase_return_item "
                            f"where return_id in {ret_ids};") == "0", ids)
        check("清场后补货单与到货单都没了",
              db_scalar(f"select count(*) from pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({ids});")
              == "0", ids)
        check("清场后 e2e 规则没留残余",
              db_scalar(f"select count(*) from pms_replenish_rule where remark='e2e-{TAG}';") == "0",
              TAG)
        check("清场后两个 SKU 库存已还原",
              stock_of(sku_a) == stock_a and stock_of(sku_b) == stock_b,
              (stock_a, stock_of(sku_a), stock_b, stock_of(sku_b)))
        st, r = summary(day, day)
        restored = data_of((st, r)) or {}
        check("清场后汇总与本套基线深度相等（清场干净且没误伤别的数据）",
              rows_by_supplier(restored).keys() == rows_by_supplier(base).keys()
              and all(nums_of(rows_by_supplier(restored).get(k)) == nums_of(rows_by_supplier(base).get(k))
                      for k in rows_by_supplier(base).keys())
              and nums_of(restored.get("totals")) == nums_of(base.get("totals")),
              (restored.get("totals"), base.get("totals")))

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M60 供应商对账（拒收/退货口径汇总 + 月结导出）全链路通过 ✅")


if __name__ == "__main__":
    main()
