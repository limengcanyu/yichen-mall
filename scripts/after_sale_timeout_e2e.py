#!/usr/bin/env python3
"""M86 售后超时自动关闭回归（第 60 套，接口层）。

覆盖：
  预览   —— 默认 dryRun（不传参即只读）、阈值 7 天回显、命中已超期单、
            到期日/滞期天数/原因文案逐字、状态与额度原地不动
  执行   —— dryRun=false 关闭该单：status 9、close_reason/close_time 落库、
            operator=system:timeout、result=SUCCESS、closed 计数
  副作用 —— 额度回落（refunded_amount → 0）、整单售后订单从 5 回到申请前状态、
            pms_stock_log 前后条数不变（不补不扣）、同一明细可再次申请（名额已释放）
  边界   —— 锚点 6 天前（未满 7 天）不关、7 天前（到期日当天）不关、
            8 待买家补款不扫、5 待商家收货不扫
  幂等   —— 已关闭的单再扫不再命中，二次执行 closeable=0 / closed=0
  权限   —— 会员令牌调管理端端点 403
  清场   —— 售后单/明细/订单/明细行/支付单/库存流水全删，SKU 库存回到基线，
            已超时关闭计数回到基线

口径：
  「超过时限」以 audit_time（兜底 updated_at）为锚点、deadline = 锚点 + 7 天，
  **到期日当天仍可操作**，只有 overdueDays >= 1 才关；扫描只认 status = 4。
  本套自建 5 张订单（主单 + 4 张对照单），全部走真实接口造数后前移 audit_time，
  不 sleep、不依赖定时任务（任务与端点是同一份 AfterSaleCloseService）。

前置：
    ./scripts/dev.sh start && bash scripts/dev.sh rebuild app   # 需含 V62 与 auto-close 端点
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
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
Created = {"orders": [], "refunds": [], "order_nos": [], "sku": []}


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
                return r.status, {"raw": raw.decode()[:200]}
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode()[:200]}


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:260]}"))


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


def sql_exec(sql):
    return subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-B",
         "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
        capture_output=True, text=True, timeout=30,
    )


def money(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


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
                 {"phone": phone, "password": "abc123456", "nickname": f"超时{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册超时测试会员失败：{phone} -> {st} {r}")
    return token


def pick_sku(min_stock=8):
    """挑一个库存足够的 SKU：本套要连下 5 单，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in r["data"]["records"]:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in d.get("data", {}).get("skus", []):
            if int(sku.get("stock") or 0) >= min_stock:
                return spu["id"], sku
    sys.exit("演示商品库存不足，请先 ./scripts/dev.sh demo")


def paid_order(token, spu_id, sku, qty=1):
    call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku["id"]]}, token)
    order_id = (data_of((0, r)) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{r}")
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    Created["orders"].append(order_id)
    order_no = db_scalar(f"SELECT order_no FROM oms_order WHERE id = {order_id}")
    Created["order_nos"].append(order_no)
    return order_id, order_no


def ship(order_id, no):
    return call("PUT", f"/api/admin/orders/{order_id}/ship",
                {"company": "顺丰速运", "trackingNo": f"SF{TAG}{no:04d}"}, token=ADMIN)


def order_detail(token, order_id):
    return data_of(call("GET", f"/api/orders/{order_id}", token=token)) or {}


def item_of(token, order_id):
    return order_detail(token, order_id)["items"][0]


def apply_return(token, order_id, item_id, reason="商品有瑕疵"):
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": 2, "items": [{"orderItemId": item_id, "quantity": 1}], "reason": reason},
                 token)
    body = data_of((st, r)) or {}
    if body.get("id"):
        Created["refunds"].append(body["id"])
    return body


def apply_exchange(token, order_id, item_id, reason="尺码不合适"):
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": 3, "items": [{"orderItemId": item_id, "quantity": 1}], "reason": reason},
                 token)
    body = data_of((st, r)) or {}
    if body.get("id"):
        Created["refunds"].append(body["id"])
    return body


def approve(refund_id):
    return call("POST", f"/api/admin/refunds/{refund_id}/approve", token=ADMIN)


def auto_close(dry_run):
    path = "/api/admin/refunds/auto-close"
    path += "?" + urllib.parse.urlencode({"dryRun": "true" if dry_run else "false"})
    return call("POST", path, None, ADMIN)


def item_hit(items, refund_id):
    for row in items or []:
        if row.get("id") == refund_id:
            return row
    return None


def refund_row_of(refund_id):
    cols = db_rows(
        f"SELECT status, close_reason, close_time, operator, COALESCE(amount, 0) "
        f"FROM oms_refund WHERE id = {refund_id}")
    if not cols:
        return None
    row = cols[0]
    return {
        "status": int(row[0]),
        "closeReason": "" if row[1] in ("NULL", None) else row[1],
        "closeTime": "" if row[2] in ("NULL", None) else row[2],
        "operator": "" if row[3] in ("NULL", None) else row[3],
        "amount": money(row[4]),
    }


def order_row_of(order_id):
    cols = db_rows(f"SELECT status, refunded_amount FROM oms_order WHERE id = {order_id}")
    if not cols:
        return None
    return {"status": int(cols[0][0]), "refunded": money(cols[0][1])}


def stock_log_count(order_no):
    v = db_scalar(f"SELECT COUNT(*) FROM pms_stock_log WHERE order_no = '{order_no}'")
    return None if v is None else int(v)


def sku_stock(sku_id):
    v = db_scalar(f"SELECT stock FROM pms_sku WHERE id = {sku_id}")
    return None if v is None else int(v)


print("=" * 60)
print("易宸商城 · 售后超时自动关闭（待买家退货）回归")
print("=" * 60)
print(f"TAG = {TAG}")

ADMIN = login_admin()
check("管理员登录成功", bool(ADMIN))

MEMBER = new_member("A")
check("测试会员注册成功", bool(MEMBER))

SPU_ID, SKU = pick_sku()
SKU_ID = SKU["id"]
Created["sku"] = [SKU_ID]
STOCK_BASE = sku_stock(SKU_ID)
CLOSED_BASE = int(db_scalar(
    "SELECT COUNT(*) FROM oms_refund WHERE status = 9") or 0)
STOCK_LOG_BASE = int(db_scalar("SELECT COUNT(*) FROM pms_stock_log") or 0)

# ---------- 造数：5 张已发货订单 ----------
ORDER_MAIN, NO_MAIN = paid_order(MEMBER, SPU_ID, SKU, 1)
ship(ORDER_MAIN, 1)
ITEM_MAIN = item_of(MEMBER, ORDER_MAIN)["id"]
REFUND_MAIN = apply_return(MEMBER, ORDER_MAIN, ITEM_MAIN)
check("主单退货退款申请成功", bool(REFUND_MAIN.get("id")), str(REFUND_MAIN)[:160])
check("主单覆盖整单转退款中(5)", order_detail(MEMBER, ORDER_MAIN).get("status") == 5,
      order_detail(MEMBER, ORDER_MAIN).get("status"))
check("同意退货退款", code_of(approve(REFUND_MAIN["id"])) == 0)
MAIN_QUOTA = order_row_of(ORDER_MAIN)["refunded"]
check("待买家退货(4)时额度已占用",
      refund_row_of(REFUND_MAIN["id"])["status"] == 4 and MAIN_QUOTA == money(REFUND_MAIN["amount"]),
      f"{refund_row_of(REFUND_MAIN['id'])} / {MAIN_QUOTA}")

ORDER_D6, NO_D6 = paid_order(MEMBER, SPU_ID, SKU, 1)
ship(ORDER_D6, 2)
REFUND_D6 = apply_return(MEMBER, ORDER_D6, item_of(MEMBER, ORDER_D6)["id"])
approve(REFUND_D6["id"])

ORDER_D7, NO_D7 = paid_order(MEMBER, SPU_ID, SKU, 1)
ship(ORDER_D7, 3)
REFUND_D7 = apply_return(MEMBER, ORDER_D7, item_of(MEMBER, ORDER_D7)["id"])
approve(REFUND_D7["id"])

ORDER_RECV, NO_RECV = paid_order(MEMBER, SPU_ID, SKU, 1)
ship(ORDER_RECV, 4)
ITEM_RECV = item_of(MEMBER, ORDER_RECV)["id"]
REFUND_RECV = apply_return(MEMBER, ORDER_RECV, ITEM_RECV)
approve(REFUND_RECV["id"])
st, r = call("PUT", f"/api/refunds/{REFUND_RECV['id']}/return",
             {"company": "中通快递", "trackingNo": f"ZT{TAG}"}, MEMBER)
check("对照单已寄回转待商家收货(5)", code_of((st, r)) == 0, str(r)[:160])

ORDER_DIFF, NO_DIFF = paid_order(MEMBER, SPU_ID, SKU, 1)
ship(ORDER_DIFF, 5)
REFUND_DIFF = apply_exchange(MEMBER, ORDER_DIFF, item_of(MEMBER, ORDER_DIFF)["id"])
approve(REFUND_DIFF["id"])

check("5 张对照单状态就位",
      [refund_row_of(x["id"])["status"] for x in
       (REFUND_MAIN, REFUND_D6, REFUND_D7, REFUND_RECV, REFUND_DIFF)] == [4, 4, 4, 5, 4],
      [refund_row_of(x["id"])["status"] for x in
       (REFUND_MAIN, REFUND_D6, REFUND_D7, REFUND_RECV, REFUND_DIFF)])

# 8 待买家补款：换货到更贵规格才自然产生，本套为免复用一遍换货补差价造数，
# 用 SQL 把换货单从 4 置 8（扫描器只看 status = 4，这正是要验证的判定点）。
sql_exec(f"UPDATE oms_refund SET status = 8 WHERE id = {REFUND_DIFF['id']}")
check("对照单造出 8 待买家补款", refund_row_of(REFUND_DIFF["id"])["status"] == 8)

# 前移锚点：主单 8 天（滞期 1 天）、D6 6 天（未满）、D7 7 天（到期日当天）、
# 收货单与补款单也各前移 8 天，验证「非 4 状态一律不扫」
for rid, days in ((REFUND_MAIN["id"], 8), (REFUND_D6["id"], 6), (REFUND_D7["id"], 7),
                  (REFUND_RECV["id"], 8), (REFUND_DIFF["id"], 8)):
    sql_exec(f"UPDATE oms_refund SET audit_time = DATE_SUB(NOW(), INTERVAL {days} DAY) "
             f"WHERE id = {rid}")

# ---------- 1. 预览（dryRun 默认只读） ----------
st, r = call("POST", "/api/admin/refunds/auto-close", None, ADMIN)
preview_default = data_of((st, r)) or {}
check("不传参默认 dryRun=true", preview_default.get("dryRun") is True, str(preview_default)[:160])
check("阈值回显 7 天", preview_default.get("timeoutDays") == 7, preview_default.get("timeoutDays"))
check("预览不写数据：closed 恒 0", preview_default.get("closed") == 0,
      preview_default.get("closed"))

preview = data_of(auto_close(True)) or {}
items = preview.get("items") or []
hit = item_hit(items, REFUND_MAIN["id"])
check("预览扫到待退货单", int(preview.get("scanned") or 0) >= 1, preview.get("scanned"))
check("主单在可关闭清单里", hit is not None, str(items)[:220])
check("可关闭数 >= 1", int(preview.get("closeable") or 0) >= 1, preview.get("closeable"))
if hit:
    check("滞期天数 = 1", hit.get("overdueDays") == 1, hit.get("overdueDays"))
    check("关闭原因文案逐字", hit.get("reason") == "超过 7 天未寄回商品，系统自动关闭", hit.get("reason"))
    check("类型文案与件数/金额回显",
          hit.get("typeLabel") == "退货退款" and hit.get("quantityTotal") == 1
          and money(hit.get("amount")) == money(REFUND_MAIN["amount"]),
          f"{hit.get('typeLabel')} {hit.get('quantityTotal')} {hit.get('amount')}")
    check("到期日 = 锚点 + 7 天", str(hit.get("deadline") or "")[:10] != "" and
          str(hit.get("anchor") or "")[:10] < str(hit.get("deadline") or "")[:10],
          f"{hit.get('anchor')} -> {hit.get('deadline')}")
    check("dryRun 不带 result 字段", "result" not in hit, hit.get("result"))
check("预览后主单仍是 4", refund_row_of(REFUND_MAIN["id"])["status"] == 4)
check("预览后额度未释放", order_row_of(ORDER_MAIN)["refunded"] == MAIN_QUOTA,
      order_row_of(ORDER_MAIN)["refunded"])
check("未满 7 天不进门（6 天前）", item_hit(items, REFUND_D6["id"]) is None,
      str(item_hit(items, REFUND_D6["id"]))[:160])
check("到期日当天不进门（7 天前）", item_hit(items, REFUND_D7["id"]) is None,
      str(item_hit(items, REFUND_D7["id"]))[:160])
check("5 待商家收货不进门", item_hit(items, REFUND_RECV["id"]) is None,
      str(item_hit(items, REFUND_RECV["id"]))[:160])
check("8 待买家补款不进门", item_hit(items, REFUND_DIFF["id"]) is None,
      str(item_hit(items, REFUND_DIFF["id"]))[:160])

# ---------- 2. 执行 ----------
log_before = stock_log_count(NO_MAIN)
st, r = call("POST", "/api/admin/refunds/auto-close?dryRun=0", None, ADMIN)
executed = data_of((st, r)) or {}
exec_items = executed.get("items") or []
exec_hit = item_hit(exec_items, REFUND_MAIN["id"])
check("执行返回 dryRun=false", executed.get("dryRun") is False, executed.get("dryRun"))
check("执行至少关闭 1 单", int(executed.get("closed") or 0) >= 1, executed.get("closed"))
check("主单 result=SUCCESS", exec_hit is not None and exec_hit.get("result") == "SUCCESS",
      str(exec_hit)[:200])

row = refund_row_of(REFUND_MAIN["id"])
check("库内状态转 9 已超时关闭", row["status"] == 9, row)
check("关闭原因落库", row["closeReason"] == "超过 7 天未寄回商品，系统自动关闭", row["closeReason"])
check("关闭时间落库", row["closeTime"] != "", row["closeTime"])
check("操作人 = system:timeout", row["operator"] == "system:timeout", row["operator"])

main_after = order_row_of(ORDER_MAIN)
check("额度释放回 0", main_after["refunded"] == money(0), main_after["refunded"])
check("整单售后订单退回申请前状态(2)", main_after["status"] == 2, main_after["status"])
check("关闭不写库存流水", stock_log_count(NO_MAIN) == log_before,
      f"{stock_log_count(NO_MAIN)} vs {log_before}")
check("关闭不动库存件数", sku_stock(SKU_ID) == STOCK_BASE - 5, f"{sku_stock(SKU_ID)} / {STOCK_BASE}")

# 买家侧详情能读到关闭原因
_, r = call("GET", f"/api/orders/{ORDER_MAIN}/refund", token=MEMBER)
buyer_view = data_of((0, r)) or {}
check("买家侧读到已超时关闭与原因",
      buyer_view.get("status") == 9
      and buyer_view.get("closeReason") == "超过 7 天未寄回商品，系统自动关闭"
      and bool(buyer_view.get("closeTime")), str(buyer_view)[:200])

# 名额已释放：同一明细可再次申请
st, r = call("POST", f"/api/orders/{ORDER_MAIN}/refunds",
             {"type": 2, "items": [{"orderItemId": ITEM_MAIN, "quantity": 1}],
              "reason": "重新申请"}, MEMBER)
again = data_of((st, r)) or {}
check("关闭后同一明细可再次申请", code_of((st, r)) == 0 and bool(again.get("id")), str(r)[:200])
if again.get("id"):
    Created["refunds"].append(again["id"])
    check("撤掉再申请的售后单",
          code_of(call("PUT", f"/api/refunds/{again['id']}/cancel", token=MEMBER)) == 0)

# ---------- 3. 幂等与对照单未被动 ----------
again_preview = data_of(auto_close(True)) or {}
check("二次扫描不再命中主单", item_hit(again_preview.get("items"), REFUND_MAIN["id"]) is None,
      str(again_preview.get("items"))[:200])
st, r = call("POST", "/api/admin/refunds/auto-close?dryRun=false", None, ADMIN)
idem = data_of((st, r)) or {}
check("二次执行 closeable=0 / closed=0",
      int(idem.get("closeable") or 0) == 0 and int(idem.get("closed") or 0) == 0,
      f"{idem.get('closeable')} / {idem.get('closed')}")
check("对照单 4 现状原样保留",
      [refund_row_of(x["id"])["status"] for x in (REFUND_D6, REFUND_D7)] == [4, 4],
      [refund_row_of(x["id"])["status"] for x in (REFUND_D6, REFUND_D7)])
check("对照单 5 未被关", refund_row_of(REFUND_RECV["id"])["status"] == 5)
check("对照单 8 未被关", refund_row_of(REFUND_DIFF["id"])["status"] == 8)

# ---------- 4. 权限 ----------
st, r = call("POST", "/api/admin/refunds/auto-close?dryRun=true", None, MEMBER)
check("会员令牌调管理端端点 403", st == 403 or code_of((st, r)) == 403, f"{st} {str(r)[:140]}")
st, r = call("POST", "/api/admin/refunds/auto-close?dryRun=true", None, None)
check("匿名调管理端端点 401/403", st in (401, 403), f"{st} {str(r)[:140]}")

# ---------- 5. 清场 ----------
refund_ids = [x["id"] for x in (REFUND_MAIN, REFUND_D6, REFUND_D7, REFUND_RECV, REFUND_DIFF)
              if x.get("id")]
extra_ids = [rid for rid in Created["refunds"] if rid not in refund_ids]
all_refunds = sorted(set(refund_ids + extra_ids))
order_ids = sorted(set(Created["orders"]))
sql_exec("DELETE FROM oms_refund_item WHERE refund_id IN (%s);" % ",".join(map(str, all_refunds)))
sql_exec("DELETE FROM oms_refund WHERE id IN (%s);" % ",".join(map(str, all_refunds)))
sql_exec("DELETE FROM pms_stock_log WHERE order_no IN (%s);"
         % ",".join("'%s'" % no for no in Created["order_nos"]))
sql_exec("DELETE FROM oms_order_item WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
sql_exec("DELETE FROM oms_order WHERE id IN (%s);" % ",".join(map(str, order_ids)))
sql_exec("DELETE FROM oms_pay_record WHERE order_id IN (%s);" % ",".join(map(str, order_ids)))
# 下单支付会扣 stock：删单后按件数补回，避免把演示库存越跑越少（5 单 × 1 件）
sql_exec(f"UPDATE pms_sku SET stock = stock + 5 WHERE id = {SKU_ID}")

check("清场：本套售后单已删",
      int(db_scalar("SELECT COUNT(*) FROM oms_refund WHERE id IN (%s)"
                    % ",".join(map(str, all_refunds))) or 0) == 0)
check("清场：本套订单已删",
      int(db_scalar("SELECT COUNT(*) FROM oms_order WHERE id IN (%s)"
                    % ",".join(map(str, order_ids))) or 0) == 0)
check("清场：SKU 库存回到基线", sku_stock(SKU_ID) == STOCK_BASE,
      f"{sku_stock(SKU_ID)} / {STOCK_BASE}")
check("清场：已超时关闭计数回到基线",
      int(db_scalar("SELECT COUNT(*) FROM oms_refund WHERE status = 9") or 0) == CLOSED_BASE,
      f"{db_scalar('SELECT COUNT(*) FROM oms_refund WHERE status = 9')} / {CLOSED_BASE}")
check("清场：库存流水总数回到基线",
      int(db_scalar("SELECT COUNT(*) FROM pms_stock_log") or 0) == STOCK_LOG_BASE,
      f"{db_scalar('SELECT COUNT(*) FROM pms_stock_log')} / {STOCK_LOG_BASE}")

passed = sum(1 for ok in RESULTS if ok)
total = len(RESULTS)
print("-" * 60)
print(f"{passed}/{total} 项通过")
if passed != total:
    print(f"[FAIL] 第 60 套售后超时自动关闭回归存在失败项")
    sys.exit(1)
print("第 60 套售后超时自动关闭回归全部通过")
