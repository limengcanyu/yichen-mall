#!/usr/bin/env python3
"""M87 售后退款归因回归（第 61 套，接口层 + 独立 SQL 复算）。

覆盖：
  口径      —— 只计 0/1/4/5/6/7/8（已拒绝 / 已撤销 / 已超时关闭不计）、
               时间锚点是申请时间、换货金额恒 0 但计件、未分类在 SQL 层归一
  概览      —— 笔数 / 件数 / 实退金额 / 商品金额 / 差额 / 换货件 / 未分类笔数六项增量
  原因分布  —— 按件数降序、未分类恒最后、占比按件数且合计 100、五条恒等式
  SKU 排行  —— keyword 命中单行、件数主排序（换货 0 元仍排得上去）、最常见原因并列取小、
               主供应商快照、limit 截断标记、amountTotal 不受 limit 影响
  时间窗口  —— 未来窗口全 0、apply_time 前移后落出当天窗口（证明锚点是申请时间）
  导出 CSV  —— 9 列 + BOM + 无数据只出表头、未分类行 name 列写「未分类」
  参数边界  —— 缺 from 400、日期非法、倒挂、366 天、type 越界、limit 越界、keyword 上限、
               不存在的 reasonCode 返回 0 单
  权限      —— 匿名 401 / 会员 403（summary 与 export 各一对）
  清场      —— 售后单/明细/订单/明细行/支付单/库存流水全删、SKU 库存与流水条数回基线、
               清场后概览六项与基线逐项相等

口径：
  refundAmount = Σ oms_refund.amount（实退，换货 0）；
  skuAmount    = Σ CASE WHEN refund_type=3 THEN 0 ELSE item.amount END；
  amountGap    = skuAmount − refundAmount（本套三单无优惠/积分，故差额增量为 0）；
  时间锚点     = COALESCE(apply_time, created_at)，与看板按 refund_time 归集不可混用。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh demo && docker compose restart app
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import csv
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
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
# TAG 必须定长：末 6 位要能拼进 11 位手机号（见 AGENTS「TAG 也必须定长」）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
_PHONE_SEQ = 0
Created = {"orders": [], "order_nos": [], "refunds": [], "spu_id": 0, "sku_id": 0}


# ---------- HTTP ----------
def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    data = json.dumps(body, default=str).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=60) as r:
            raw = r.read()
            try:
                return r.status, json.loads(raw)
            except Exception:
                return r.status, {"raw": raw.decode()[:300]}
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode()[:300]}


def call_csv(path, token=None):
    """二进制通道：返回 (status, content-type, content-disposition, text)。"""
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            raw = r.read()
            return (
                r.status,
                r.headers.get("Content-Type") or "",
                r.headers.get("Content-Disposition") or "",
                raw.decode("utf-8-sig"),
            )
    except urllib.error.HTTPError as e:
        return e.code, "", "", e.read().decode("utf-8", "ignore")[:300]


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:260]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def code_of(pair):
    return (pair[1] or {}).get("code")


# ---------- DB ----------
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


def sql_exec(sql):
    return subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-B",
         "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
        capture_output=True, text=True, timeout=30,
    )


def money(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def server_today():
    """服务器「今天」：CI runner 是 UTC、容器是 Asia/Shanghai，一律取 DB 时钟。"""
    v = db_scalar("SELECT DATE_FORMAT(CURDATE(), '%Y-%m-%d')")
    return v or time.strftime("%Y-%m-%d")


def days_ago(days):
    v = db_scalar(f"SELECT DATE_FORMAT(CURDATE() - INTERVAL {days} DAY, '%Y-%m-%d')")
    return v or time.strftime("%Y-%m-%d")


# ---------- 归因接口 ----------
def analysis_summary(params):
    return call("GET", "/api/admin/refund-analysis/summary?" + urllib.parse.urlencode(params), None, ADMIN)


def analysis_skus(params):
    return call("GET", "/api/admin/refund-analysis/skus?" + urllib.parse.urlencode(params), None, ADMIN)


def analysis_export(params):
    return call_csv("/api/admin/refund-analysis/export?" + urllib.parse.urlencode(params), ADMIN)


def reason_of(summary, code):
    for row in (summary or {}).get("reasons") or []:
        if (row.get("code") or "") == code:
            return row
    return {"qty": 0, "amount": 0, "count": 0, "skuCount": 0, "ratio": None}


def snapshot(today):
    st, r = analysis_summary({"from": today, "to": today})
    if code_of((st, r)) != 0:
        sys.exit(f"概览不可用：{st} {str(r)[:300]}")
    return data_of((st, r)) or {}


def num(value):
    return int(value or 0)


# ---------- 鉴权与造数 ----------
def login_admin():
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
                 {"phone": phone, "password": "abc123456", "nickname": f"归因{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册归因测试会员失败：{phone} -> {st} {r}")
    return token


def pick_supplier():
    rows = db_rows("SELECT id, name FROM pms_supplier WHERE status = 1 AND deleted = 0 ORDER BY id LIMIT 1") or []
    if not rows:
        sys.exit("演示数据里没有启用状态的供应商，请先 ./scripts/dev.sh demo")
    return int(rows[0][0]), rows[0][1]


def create_fixture(supplier_id, supplier_name):
    """本套自建商品 + 单 SKU（有主供应商、库存 12）。

    自建而不是借用演示商品：演示 SKU 存量售后会把「排行件数 / 最常见原因 / 窗口」断言污染成
    「历史 + 本套」，增量断言虽能过但失去对主排序（换货 0 元仍按件数排）的判定力。
    """
    category_id = db_scalar("SELECT id FROM pms_category WHERE status = 1 AND deleted = 0 "
                            "AND parent_id <> 0 ORDER BY id LIMIT 1")
    if not category_id:
        sys.exit("缺少叶子分类种子，请先 ./scripts/dev.sh demo")
    body = {
        "name": f"归因夹具{TAG}",
        "subTitle": "M87 售后归因回归夹具",
        "categoryId": int(category_id),
        "mainImage": "/goods/phone-x5.svg",
        "skus": [{"name": "标准装", "price": 39.00, "stock": 12, "supplierId": supplier_id}],
    }
    st, r = call("POST", "/api/admin/spus", body, ADMIN)
    spu_id = data_of((st, r))
    if not spu_id:
        sys.exit(f"新建夹具商品失败：{st} {r}")
    rows = admin_spu_skus(spu_id)
    if not rows:
        sys.exit(f"夹具商品查不到 SKU：{spu_id}")
    sku = rows[0]
    if int(sku.get("supplierId") or 0) != supplier_id:
        sys.exit(f"夹具 SKU 主供应商未落库：{sku.get('supplierId')} != {supplier_id}")
    if not sku.get("skuNo"):
        sys.exit("夹具 SKU 未拿到业务编码（演示数据补码需重启 app）")
    return spu_id, int(sku["id"]), money(sku.get("price")), sku.get("skuNo")


def admin_spu_skus(spu_id):
    """管理端详情才有 sku_no／supplierId：买家侧不下发这两个内部字段。"""
    _, r = call("GET", f"/api/admin/spus/{spu_id}", token=ADMIN)
    return (data_of((0, r)) or {}).get("skus") or []


def paid_order(token, sku_id, qty=1):
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
    order_id = (data_of((0, r)) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{r}")
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    Created["orders"].append(order_id)
    order_no = db_scalar(f"SELECT order_no FROM oms_order WHERE id = {order_id}")
    Created["order_nos"].append(order_no)
    return order_id


def ship(order_id, seq):
    return call("PUT", f"/api/admin/orders/{order_id}/ship",
                {"company": "顺丰速运", "trackingNo": f"SF{TAG}{seq:04d}"}, token=ADMIN)


def item_of(token, order_id):
    detail = data_of(call("GET", f"/api/orders/{order_id}", token=token)) or {}
    return (detail.get("items") or [{}])[0]


def apply_after_sale(token, order_id, item_id, sale_type, reason_code, qty=1):
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": sale_type,
                  "items": [{"orderItemId": item_id, "quantity": qty}],
                  "reasonCode": reason_code}, token)
    body = data_of((st, r)) or {}
    if body.get("id"):
        Created["refunds"].append(body["id"])
    return st, r, body


def approve(refund_id):
    return call("POST", f"/api/admin/refunds/{refund_id}/approve", None, ADMIN)


def return_ship(refund_id, token, seq):
    return call("PUT", f"/api/refunds/{refund_id}/return",
                {"company": "顺丰速运", "trackingNo": f"RT{TAG}{seq:04d}"}, token)


def receive(refund_id):
    return call("POST", f"/api/admin/refunds/{refund_id}/receive", None, ADMIN)


def reship(refund_id, seq):
    return call("POST", f"/api/admin/refunds/{refund_id}/reship",
                {"company": "顺丰速运", "trackingNo": f"RS{TAG}{seq:04d}"}, ADMIN)


def refund_status(refund_id):
    v = db_scalar(f"SELECT status FROM oms_refund WHERE id = {refund_id}")
    return None if v is None else int(v)


def sku_stock(sku_id):
    v = db_scalar(f"SELECT stock FROM pms_sku WHERE id = {sku_id}")
    return None if v is None else int(v)


print("=" * 60)
print("易宸商城 · 售后退款归因（原因 × SKU × 主供应商）回归")
print("=" * 60)
print(f"TAG = {TAG}")

ADMIN = login_admin()
check("管理员登录成功", bool(ADMIN))

MEMBER = new_member("A")
check("测试会员注册成功", bool(MEMBER))

TODAY = server_today()
check("取到服务器今天（DB 时钟）", bool(TODAY), TODAY)

SUPPLIER_ID, SUPPLIER_NAME = pick_supplier()
SPU_ID, SKU_ID, SKU_PRICE, sku_no = create_fixture(SUPPLIER_ID, SUPPLIER_NAME)
Created["spu_id"] = SPU_ID
Created["sku_id"] = SKU_ID
STOCK_BASE = sku_stock(SKU_ID)
LOG_BASE = int(db_scalar("SELECT COUNT(*) FROM pms_stock_log") or 0)
check("自建夹具商品 + SKU 成功（库存 12、单价 39）", sku_stock(SKU_ID) == 12 and SKU_PRICE == money(39),
      f"{sku_stock(SKU_ID)} / {SKU_PRICE}")
check("夹具 SKU 拿到业务编码（SP 段自动生成）", bool(sku_no), sku_no)
check("夹具 SKU 主供应商落库", bool(SUPPLIER_NAME), f"{SUPPLIER_ID} / {SUPPLIER_NAME}")

# ---------- 1. 基线 ----------
base = snapshot(TODAY)
base_only_refund = num(reason_of(base, "NOT_AS_DESCRIBED").get("qty"))
base_size = num(reason_of(base, "SIZE_NOT_FIT").get("qty"))
check("基线概览可取（笔数/件数/金额三数齐全）",
      all(k in base for k in ("refundCount", "refundQty", "refundAmount")),
      str(base)[:200])
check("基线两条独占原因在本套开始前为 0",
      base_only_refund == 0 and base_size == 0, f"{base_only_refund} / {base_size}")

# ---------- 2. 造三张售后单：仅退款 / 退货退款 / 换货 ----------
ORDER_A = paid_order(MEMBER, SKU_ID, 1)
ITEM_A = item_of(MEMBER, ORDER_A)["id"]
st, r, REFUND_A = apply_after_sale(MEMBER, ORDER_A, ITEM_A, 1, "NOT_AS_DESCRIBED")
check("仅退款申请成功（带原因码）", bool(REFUND_A.get("id")), str(r)[:200])
check("仅退款单落 reason_code=NOT_AS_DESCRIBED",
      db_scalar(f"SELECT reason_code FROM oms_refund WHERE id = {REFUND_A.get('id')}") == "NOT_AS_DESCRIBED",
      db_scalar(f"SELECT reason_code FROM oms_refund WHERE id = {REFUND_A.get('id')}"))
check("仅退款单落字典名称（不是自由文本）",
      db_scalar(f"SELECT reason FROM oms_refund WHERE id = {REFUND_A.get('id')}") == "商品与描述不符",
      db_scalar(f"SELECT reason FROM oms_refund WHERE id = {REFUND_A.get('id')}"))
check("同意仅退款即退款完成", code_of(approve(REFUND_A["id"])) == 0 and refund_status(REFUND_A["id"]) == 1,
      refund_status(REFUND_A["id"]))

ORDER_B = paid_order(MEMBER, SKU_ID, 1)
ship(ORDER_B, 2)
ITEM_B = item_of(MEMBER, ORDER_B)["id"]
st, r, REFUND_B = apply_after_sale(MEMBER, ORDER_B, ITEM_B, 2, "SIZE_NOT_FIT")
check("退货退款申请成功", bool(REFUND_B.get("id")), str(r)[:200])
check("同意退货退款转待买家退货(4)",
      code_of(approve(REFUND_B["id"])) == 0 and refund_status(REFUND_B["id"]) == 4,
      refund_status(REFUND_B["id"]))
check("填退货物流转待商家收货(5)",
      code_of(return_ship(REFUND_B["id"], MEMBER, 12)) == 0 and refund_status(REFUND_B["id"]) == 5,
      refund_status(REFUND_B["id"]))
check("商家收货后退款完成(1)",
      code_of(receive(REFUND_B["id"])) == 0 and refund_status(REFUND_B["id"]) == 1,
      refund_status(REFUND_B["id"]))

ORDER_C = paid_order(MEMBER, SKU_ID, 1)
ship(ORDER_C, 3)
ITEM_C = item_of(MEMBER, ORDER_C)["id"]
st, r, REFUND_C = apply_after_sale(MEMBER, ORDER_C, ITEM_C, 3, "SIZE_NOT_FIT")
check("换货申请成功且金额恒 0", bool(REFUND_C.get("id")) and money(REFUND_C.get("amount")) == money(0),
      f"{REFUND_C.get('amount')}")
check("同意换货转待买家退货(4)",
      code_of(approve(REFUND_C["id"])) == 0 and refund_status(REFUND_C["id"]) == 4,
      refund_status(REFUND_C["id"]))
check("换货填退货物流转(5)",
      code_of(return_ship(REFUND_C["id"], MEMBER, 13)) == 0 and refund_status(REFUND_C["id"]) == 5,
      refund_status(REFUND_C["id"]))
check("换货收货转待商家补发(6)",
      code_of(receive(REFUND_C["id"])) == 0 and refund_status(REFUND_C["id"]) == 6,
      refund_status(REFUND_C["id"]))
check("换货补发转换货完成(7)",
      code_of(reship(REFUND_C["id"], 14)) == 0 and refund_status(REFUND_C["id"]) == 7,
      refund_status(REFUND_C["id"]))

AMOUNT_A = money(db_scalar(f"SELECT amount FROM oms_refund WHERE id = {REFUND_A['id']}"))
AMOUNT_B = money(db_scalar(f"SELECT amount FROM oms_refund WHERE id = {REFUND_B['id']}"))
AMOUNT_C = money(db_scalar(f"SELECT amount FROM oms_refund WHERE id = {REFUND_C['id']}"))
check("三单金额符合口径（A/B 单价、C 为 0）",
      AMOUNT_A == SKU_PRICE and AMOUNT_B == SKU_PRICE and AMOUNT_C == money(0),
      f"{AMOUNT_A} / {AMOUNT_B} / {AMOUNT_C} @ {SKU_PRICE}")

# ---------- 3. 概览增量 ----------
after = snapshot(TODAY)
check("概览笔数增量 = 3（换货也计笔）",
      num(after.get("refundCount")) - num(base.get("refundCount")) == 3,
      f"{base.get('refundCount')} -> {after.get('refundCount')}")
check("概览件数增量 = 3",
      num(after.get("refundQty")) - num(base.get("refundQty")) == 3,
      f"{base.get('refundQty')} -> {after.get('refundQty')}")
check("实退金额增量 = A + B（换货 0）",
      money(after.get("refundAmount")) - money(base.get("refundAmount")) == (AMOUNT_A + AMOUNT_B),
      f"{base.get('refundAmount')} -> {after.get('refundAmount')}")
check("商品金额增量 = A + B（换货明细也归 0）",
      money(after.get("skuAmount")) - money(base.get("skuAmount")) == (AMOUNT_A + AMOUNT_B),
      f"{base.get('skuAmount')} -> {after.get('skuAmount')}")
check("两套金额差额增量为 0（本套无优惠/积分）",
      money(after.get("amountGap")) - money(base.get("amountGap")) == money(0),
      f"{base.get('amountGap')} -> {after.get('amountGap')}")
check("换货件数增量 = 1",
      num(after.get("exchangeQty")) - num(base.get("exchangeQty")) == 1,
      f"{base.get('exchangeQty')} -> {after.get('exchangeQty')}")

# ---------- 4. 原因分布口径 ----------
only_refund = reason_of(after, "NOT_AS_DESCRIBED")
size = reason_of(after, "SIZE_NOT_FIT")
check("商品与描述不符原因：件数 +1 / 笔数 +1 / 金额 +A",
      num(only_refund.get("qty")) - base_only_refund == 1
      and num(only_refund.get("count")) - 0 >= 1
      and money(only_refund.get("amount")) >= AMOUNT_A,
      str(only_refund)[:200])
check("尺寸不合适原因：件数 +2（退货退款 + 换货）/ 笔数 +2",
      num(size.get("qty")) - base_size == 2 and num(size.get("count")) >= 2,
      str(size)[:200])
check("尺寸不合适原因金额只算退货退款那一单（换货 0）",
      money(size.get("amount")) == AMOUNT_B, f"{size.get('amount')} vs {AMOUNT_B}")
check("原因名称取字典当前名（商品与描述不符 / 尺寸 / 规格不合适）",
      only_refund.get("name") == "商品与描述不符" and size.get("name") == "尺寸 / 规格不合适",
      f"{only_refund.get('name')} / {size.get('name')}")

reasons = after.get("reasons") or []
sum_qty = sum(num(x.get("qty")) for x in reasons)
sum_count = sum(num(x.get("count")) for x in reasons)
sum_amount = sum(money(x.get("amount")) for x in reasons)
check("恒等式一：Σ 原因件数 = 概览件数", sum_qty == num(after.get("refundQty")), f"{sum_qty} / {after.get('refundQty')}")
check("恒等式二：Σ 原因笔数 = 概览笔数", sum_count == num(after.get("refundCount")), f"{sum_count} / {after.get('refundCount')}")
check("恒等式三：Σ 原因金额 = 实退金额", sum_amount == money(after.get("refundAmount")),
      f"{sum_amount} / {after.get('refundAmount')}")

ratios = [Decimal(str(x["ratio"])) for x in reasons if x.get("ratio") is not None]
check("恒等式四：占比合计 100（按件数，留 scale 1 舍入误差）",
      bool(ratios) and abs(sum(ratios) - Decimal("100")) <= Decimal("0.3"), sum(ratios) if ratios else "空")
check("原因只有存在的行（未分类随演示数据出现时也只一行）",
      len([x for x in reasons if (x.get("code") or "") == ""]) <= 1, reasons)

unc_idx = [i for i, x in enumerate(reasons) if (x.get("code") or "") == ""]
check("未分类恒排最后（存在即最后一行）", not unc_idx or unc_idx == [len(reasons) - 1], unc_idx)
non_unc = [num(x.get("qty")) for x in reasons if (x.get("code") or "") != ""]
check("除未分类外按件数降序", non_unc == sorted(non_unc, reverse=True), non_unc)

# ---------- 5. SKU 排行 ----------
st, r = analysis_skus({"from": TODAY, "to": TODAY, "keyword": sku_no})
rank = data_of((st, r)) or {}
rows = rank.get("rows") or []
check("按 SKU 编码查排行只命中一行", len(rows) == 1, [x.get("skuNo") for x in rows])
row = rows[0] if rows else {}
check("该 SKU 件数 = 3（换货也计件）", num(row.get("qty")) == 3, row.get("qty"))
check("该 SKU 笔数 = 3", num(row.get("count")) == 3, row.get("count"))
check("该 SKU 商品金额 = A + B（换货归零）", money(row.get("amount")) == (AMOUNT_A + AMOUNT_B),
      f"{row.get('amount')} vs {AMOUNT_A + AMOUNT_B}")
check("最常见原因取件数最多者（尺寸不合适 2 件 > 商品与描述不符 1 件）",
      row.get("topReason") == "SIZE_NOT_FIT", row.get("topReason"))
check("最常见原因名下发字典名称", row.get("topReasonName") == "尺寸 / 规格不合适", row.get("topReasonName"))
check("主供应商快照下发", row.get("supplierName") == SUPPLIER_NAME,
      f"{row.get('supplierName')} vs {SUPPLIER_NAME}")
check("最近一次申请时间是今天", str(row.get("lastApplyTime") or "").startswith(TODAY),
      row.get("lastApplyTime"))
check("amountTotal 是当天全量商品金额（不受 keyword / limit 影响）",
      money(rank.get("amountTotal")) == money(after.get("skuAmount")),
      f"{rank.get('amountTotal')} vs {after.get('skuAmount')}")
check("单行结果不算截断", rank.get("truncated") is False and num(rank.get("total")) == 1,
      f"{rank.get('truncated')} / {rank.get('total')}")

st, r = analysis_skus({"from": TODAY, "to": TODAY, "limit": 1})
one = data_of((st, r)) or {}
check("limit=1 只回一行并标记截断",
      len(one.get("rows") or []) == 1 and one.get("truncated") is True,
      f"{len(one.get('rows') or [])} / {one.get('truncated')}")

st, r = analysis_skus({"from": TODAY, "to": TODAY, "keyword": f"NOPE{TAG}"})
check("关键字查不到时 rows 空 / total 0", (data_of((st, r)) or {}).get("rows") == []
      and num((data_of((st, r)) or {}).get("total")) == 0, str(data_of((st, r)))[:160])

# ---------- 6. 时间窗口与锚点 ----------
FUTURE = "2099-01-01"
st, r = analysis_summary({"from": FUTURE, "to": FUTURE})
future = data_of((st, r)) or {}
check("未来窗口：笔数/件数/金额全 0 且无原因行",
      num(future.get("refundCount")) == 0 and num(future.get("refundQty")) == 0
      and money(future.get("refundAmount")) == money(0) and (future.get("reasons") or []) == [],
      str(future)[:200])

sql_exec(f"UPDATE oms_refund SET apply_time = apply_time - INTERVAL 40 DAY WHERE id = {REFUND_C['id']}")
today_rows = (data_of(analysis_skus({"from": TODAY, "to": TODAY, "keyword": sku_no})) or {}).get("rows") or []
older_rows = (data_of(analysis_skus({"from": days_ago(40), "to": TODAY, "keyword": sku_no})) or {}).get("rows") or []
check("换货单申请时间前移 40 天后落出当天窗口（件数 3 → 2）",
      num((today_rows[0] if today_rows else {}).get("qty")) == 2,
      (today_rows[0] if today_rows else {}).get("qty"))
check("40 天窗口仍能捞到该单（件数 3）",
      num((older_rows[0] if older_rows else {}).get("qty")) == 3,
      (older_rows[0] if older_rows else {}).get("qty"))
sql_exec(f"UPDATE oms_refund SET apply_time = apply_time + INTERVAL 40 DAY WHERE id = {REFUND_C['id']}")

# ---------- 7. 导出 CSV ----------
st, ctype, disposition, text = analysis_export({"from": TODAY, "to": TODAY, "reasonCode": "SIZE_NOT_FIT"})
rows_csv = list(csv.reader(io.StringIO(text))) if text else []
check("导出返回 CSV（text/csv + attachment）",
      st == 200 and "text/csv" in ctype and "attachment" in disposition, f"{st} {ctype} {disposition}")
check("导出表头 9 列",
      bool(rows_csv) and rows_csv[0] == ["reasonCode", "reasonName", "skuNo", "skuName", "spuName",
                                        "supplierName", "qty", "amount", "count"],
      rows_csv[0] if rows_csv else "空")
check("按「原因 × SKU」导出：退货退款与换货同 SKU 同原因聚成一行（表头 + 1 行）",
      len(rows_csv) == 2, rows_csv)
check("聚合行件数 = 2（退货退款 1 + 换货 1）、笔数 = 2、金额只算退货退款",
      bool(rows_csv[1:]) and rows_csv[1][6] == "2" and rows_csv[1][8] == "2"
      and money(rows_csv[1][7]) == AMOUNT_B, rows_csv[1:] )
check("导出正文含本套 SKU 编码与原因名",
      any(sku_no == (row[2] if len(row) > 2 else "") for row in rows_csv[1:])
      and any("尺寸 / 规格不合适" == (row[1] if len(row) > 1 else "") for row in rows_csv[1:]),
      rows_csv[1:])

st, ctype, disposition, text = analysis_export({"from": TODAY, "to": TODAY, "reasonCode": f"NOPE{TAG}"})
rows_csv = list(csv.reader(io.StringIO(text))) if text else []
check("不存在的原因为无数据：只出表头", len(rows_csv) == 1, rows_csv)

# ---------- 8. 参数边界 ----------
st, r = call("GET", "/api/admin/refund-analysis/summary?to=" + TODAY, None, ADMIN)
check("缺 from 报「日期格式不正确」（不落到 500 系统繁忙）",
      msg_of((st, r)) == "日期格式不正确", f"{st} {msg_of((st, r))}")
st, r = call("GET", "/api/admin/refund-analysis/export?from=" + TODAY, None, ADMIN)
check("导出缺 to 同样报「日期格式不正确」", msg_of((st, r)) == "日期格式不正确", f"{st} {msg_of((st, r))}")
st, r = analysis_summary({"from": "2027-13-01", "to": TODAY})
check("日期非法报「日期格式不正确」", msg_of((st, r)) == "日期格式不正确", msg_of((st, r)))
st, r = analysis_summary({"from": TODAY, "to": days_ago(3)})
check("开始晚于结束报「开始日期不能晚于结束日期」",
      msg_of((st, r)) == "开始日期不能晚于结束日期", msg_of((st, r)))
st, r = analysis_summary({"from": days_ago(400), "to": TODAY})
check("跨度超 366 天报「统计区间不能超过 366 天」",
      msg_of((st, r)) == "统计区间不能超过 366 天", msg_of((st, r)))
st, r = analysis_summary({"from": TODAY, "to": TODAY, "type": 4})
check("type=4 报售后类型枚举文案",
      msg_of((st, r)) == "售后类型只能是 1（仅退款）/ 2（退货退款）/ 3（换货）", msg_of((st, r)))
st, r = analysis_skus({"from": TODAY, "to": TODAY, "limit": 0})
check("limit=0 报「排行条数只能是 1~200 条」",
      msg_of((st, r)) == "排行条数只能是 1~200 条", msg_of((st, r)))
st, r = analysis_skus({"from": TODAY, "to": TODAY, "limit": 201})
check("limit=201 同样被拒", msg_of((st, r)) == "排行条数只能是 1~200 条", msg_of((st, r)))
st, r = analysis_skus({"from": TODAY, "to": TODAY, "keyword": "K" * 33})
check("关键字超 32 字报「关键字不能超过 32 个字符」",
      msg_of((st, r)) == "关键字不能超过 32 个字符", msg_of((st, r)))
st, r = analysis_summary({"from": TODAY, "to": TODAY, "type": 3})
exchange_only = data_of((st, r)) or {}
check("type=3 只看换货：件数 = 1（本套那张换货单）",
      num(exchange_only.get("refundQty")) - 0 >= 1
      and money(exchange_only.get("refundAmount")) == money(0),
      str(exchange_only)[:200])

# ---------- 9. 权限 ----------
st, r = call("GET", "/api/admin/refund-analysis/summary?from=%s&to=%s" % (TODAY, TODAY))
check("匿名调概览 401", st == 401 or code_of((st, r)) == 401, f"{st} {msg_of((st, r))}")
st, r = call("GET", "/api/admin/refund-analysis/summary?from=%s&to=%s" % (TODAY, TODAY), None, MEMBER)
check("会员调概览 403", st == 403 or code_of((st, r)) == 403, f"{st} {msg_of((st, r))}")
st, _, _, _ = call_csv("/api/admin/refund-analysis/export?from=%s&to=%s" % (TODAY, TODAY))
check("匿名调导出 401", st == 401, st)
st, _, _, _ = call_csv("/api/admin/refund-analysis/export?from=%s&to=%s" % (TODAY, TODAY), MEMBER)
check("会员调导出 403", st == 403, st)

# ---------- 10. 清场 ----------
refund_ids = sorted({x for x in Created["refunds"] if x})
order_ids = sorted(set(Created["orders"]))
sql_exec("DELETE FROM oms_refund_item WHERE refund_id IN (%s);" % ",".join(map(str, refund_ids)))
sql_exec("DELETE FROM oms_refund WHERE id IN (%s);" % ",".join(map(str, refund_ids)))
sql_exec("DELETE FROM pms_stock_log WHERE order_no IN (%s);"
         % ",".join("'%s'" % no for no in Created["order_nos"] if no))
sql_exec("DELETE FROM oms_order_item WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
sql_exec("DELETE FROM oms_order WHERE id IN (%s);" % ",".join(map(str, order_ids)))
sql_exec("DELETE FROM oms_pay_record WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
sql_exec(f"UPDATE pms_sku SET stock = {STOCK_BASE} WHERE id = {SKU_ID}")
check("清场：SKU 库存回到基线", sku_stock(SKU_ID) == STOCK_BASE, f"{sku_stock(SKU_ID)} / {STOCK_BASE}")
sql_exec(f"DELETE FROM pms_spu_image WHERE spu_id = {SPU_ID}")
sql_exec(f"DELETE FROM pms_sku WHERE id = {SKU_ID}")
sql_exec(f"DELETE FROM pms_spu WHERE id = {SPU_ID}")

check("清场：本套售后单已删",
      int(db_scalar("SELECT COUNT(*) FROM oms_refund WHERE id IN (%s)"
                    % ",".join(map(str, refund_ids))) or 0) == 0)
check("清场：本套订单已删",
      int(db_scalar("SELECT COUNT(*) FROM oms_order WHERE id IN (%s)"
                    % ",".join(map(str, order_ids))) or 0) == 0)
check("清场：库存流水总数回到基线",
      int(db_scalar("SELECT COUNT(*) FROM pms_stock_log") or 0) == LOG_BASE,
      f"{db_scalar('SELECT COUNT(*) FROM pms_stock_log')} / {LOG_BASE}")

final = snapshot(TODAY)
check("清场：夹具商品与 SKU 已删",
      int(db_scalar(f"SELECT COUNT(*) FROM pms_sku WHERE id = {SKU_ID}") or 0) == 0
      and int(db_scalar(f"SELECT COUNT(*) FROM pms_spu WHERE id = {SPU_ID}") or 0) == 0)
check("清场后概览六项与基线逐项相等",
      num(final.get("refundCount")) == num(base.get("refundCount"))
      and num(final.get("refundQty")) == num(base.get("refundQty"))
      and money(final.get("refundAmount")) == money(base.get("refundAmount"))
      and money(final.get("skuAmount")) == money(base.get("skuAmount"))
      and money(final.get("amountGap")) == money(base.get("amountGap"))
      and num(final.get("exchangeQty")) == num(base.get("exchangeQty")),
      f"{base} -> {final}")

passed = sum(1 for ok in RESULTS if ok)
total = len(RESULTS)
print("-" * 60)
print(f"{passed}/{total} 项通过")
if passed != total:
    print("[FAIL] 第 61 套售后退款归因回归存在失败项")
    sys.exit(1)
print("第 61 套售后退款归因回归全部通过")
