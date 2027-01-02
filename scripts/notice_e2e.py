#!/usr/bin/env python3
"""M93 站内通知中心回归（第 67 套，接口层 + 独立 SQL 核对）。

覆盖：
  支付成功    —— 会员下单支付后落 1 条 ORDER_PAID，标题/正文金额/业务单号/分类逐项核对
  发货        —— 首发包裹落 1 条 ORDER_SHIPPED（含承运商、运单号、件数）；
                 同一单追加包裹**不重复发**（幂等靠「首发 1→2 那次状态流转」）
  退货退款    —— 商家同意 → REFUND_WAIT_RETURN（含「N 天内寄回」）；
                 商家确认收货 → REFUND_DONE；同一退款单两条，不多不少
  仅退款      —— 商家同意直接 REFUND_DONE，该退款单**没有** WAIT_RETURN
  未读数      —— total 与 trade/aftersale/member 三分类，标记已读后逐项递减
  已读        —— 单条标记两次幂等、read-all 返回实际条数、再调为 0
  查询口径    —— category 过滤 / 未知 category 等于不筛 / unreadOnly / page=0 归一 / size 上限 100
  隔离        —— 会员 B 看不到会员 A 的消息；B 标记 A 的消息被拒且 A 仍为未读
  游客不发信  —— 游客下单支付 + 发货后不发任何通知（member_id 必须为正）
  管理端台账  —— 按 bizNo / memberKeyword / type / read 过滤，收件手机号与昵称下发，
                 memberKeyword 查不到会员时 total=0（不退化成全量）
  摘要        —— days 归一为 7、readRate 一位小数、members 去重人数
  权限        —— 会员令牌调管理端 403、匿名 401/403
  清场        —— 本套 sys_notice / 售后 / 订单 / 支付单 / 库存流水全删，SKU 库存回补

口径：
  通知是业务状态流转后的**旁路**：`NoticeService.publish` 用独立事务 + 内部吞异常，
  **幂等靠状态流转**（条件更新 0 行就不发），不建去重表、不看 bizNo 是否已存在。
  收件人只有注册会员：`member_id = ums_member.id`，游客 userId 是稳定负数直接丢弃。

前置：
    ./scripts/dev.sh start && bash scripts/dev.sh rebuild app   # 需含 V68 与通知端点
    bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import json
import os
import random
import re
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
Created = {"orders": [], "order_nos": [], "refunds": [], "members": [], "qty": 0}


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
    except Exception as e:
        return 0, {"error": str(e)[:200]}


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:280]}"))


def data_of(pair):
    return (pair[1] or {}).get("data")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or "")


def code_of(pair):
    return (pair[1] or {}).get("code")


def money(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


# ---------- DB ----------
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


def db_num(sql):
    try:
        return int(db_scalar(sql) or 0)
    except Exception:
        return 0


def sql_exec(sql):
    return subprocess.run(
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-B",
         "--default-character-set=utf8mb4", "yichen_mall", "-e", sql],
        capture_output=True, text=True, timeout=60,
    )


def exec_ok(sql, why=""):
    out = sql_exec(sql)
    if out.returncode != 0:
        check(f"造数/清理 SQL 执行（{why}）", False, (out.stderr or "")[:200])
        return False
    return True


def notice_count(biz_no, type_=None):
    sql = "SELECT COUNT(*) FROM sys_notice WHERE deleted = 0 AND biz_no = '%s'" % biz_no
    if type_:
        sql += " AND type = '%s'" % type_
    return db_num(sql)


# ---------- 造数 ----------
def login_admin():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    """注册会员并返回 (token, phone, memberId)。手机号必须可靠唯一（TAG 定长 + 进程内自增）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"通知{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册会员失败：{phone} -> {st} {r}")
    member_id = db_num(f"SELECT id FROM ums_member WHERE phone = '{phone}' AND tenant_id = 0")
    Created["members"].append(member_id)
    return token, phone, member_id


def new_guest():
    _, r = call("POST", "/api/mall/guest",
                {"clientId": f"notice-{int(time.time())}-{random.randint(1000, 9999)}"})
    return (data_of((0, r)) or {}).get("token")


def pick_sku(min_stock=20):
    """挑一个库存足够的 SKU：本套连下 6 单，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in (data_of((0, r)) or {}).get("records") or []:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data_of((0, d)) or {}).get("skus") or []:
            if int(sku.get("stock") or 0) >= min_stock:
                return sku
    sys.exit("演示商品库存不足，请先 bash scripts/demo-seed.sh")


def paid_order(token, sku, qty=1):
    """加购 → 下单 → 支付，返回 (orderId, orderNo, payAmount)。"""
    call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    st, r = call("POST", "/api/orders", {"skuIds": [sku["id"]]}, token)
    body = data_of((st, r)) or {}
    order_id = body.get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{st} {r}")
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    order_no = db_scalar(f"SELECT order_no FROM oms_order WHERE id = {order_id}")
    Created["orders"].append(order_id)
    Created["order_nos"].append(order_no)
    Created["qty"] += qty
    return order_id, order_no, body.get("payAmount")


def order_detail(token, order_id):
    return data_of(call("GET", f"/api/orders/{order_id}", token=token)) or {}


def first_item(token, order_id):
    return (order_detail(token, order_id).get("items") or [])[0]


def ship(order_id, tracking_no, items=None):
    body = {"company": "顺丰速运", "trackingNo": tracking_no}
    if items is not None:
        body["items"] = items
    return call("PUT", f"/api/admin/orders/{order_id}/ship", body, ADMIN)


def apply_refund(token, order_id, item_id, type_=2, quantity=1):
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": type_,
                  "items": [{"orderItemId": item_id, "quantity": quantity}],
                  "reason": "通知回归造数" if type_ == 1 else "商品有瑕疵"},
                 token)
    body = data_of((st, r)) or {}
    if not body.get("id"):
        sys.exit(f"申请售后失败：{st} {r}")
    Created["refunds"].append(body["id"])
    return body


def approve(refund_id):
    return call("POST", f"/api/admin/refunds/{refund_id}/approve", None, ADMIN)


def return_goods(refund_id, token):
    return call("PUT", f"/api/refunds/{refund_id}/return",
                {"company": "圆通速递", "trackingNo": f"YT{TAG}"}, token)


def receive(refund_id):
    return call("POST", f"/api/admin/refunds/{refund_id}/receive", None, ADMIN)


# ---------- 通知端点 ----------
def my_notices(token, **params):
    query = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
    page = data_of(call("GET", "/api/member/notices?" + query, token=token)) or {}
    return page


def my_rows(token, **params):
    return my_notices(token, **params).get("records") or []


def find_notice(token, biz_no, type_=None):
    for row in my_rows(token, page=1, size=100):
        if row.get("bizNo") == biz_no and (type_ is None or row.get("type") == type_):
            return row
    return None


def unread_of(token):
    return data_of(call("GET", "/api/member/notices/unread-count", token=token)) or {}


def read_one(token, notice_id):
    return call("POST", f"/api/member/notices/{notice_id}/read", None, token)


def read_all(token):
    return call("POST", "/api/member/notices/read-all", None, token)


def admin_notices(**params):
    params.setdefault("days", 7)
    params.setdefault("pageNo", 1)
    params.setdefault("pageSize", 50)
    query = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
    return data_of(call("GET", "/api/admin/notices?" + query, token=ADMIN)) or {}


def admin_summary(days=7):
    return data_of(call("GET", f"/api/admin/notices/summary?days={days}", token=ADMIN)) or {}


print("=" * 60)
print("易宸商城 · 站内通知中心回归（M93）")
print("=" * 60)

ADMIN = login_admin()
check("管理员登录成功", bool(ADMIN))

TOKEN_A, PHONE_A, MEMBER_A = new_member("甲")
TOKEN_B, PHONE_B, MEMBER_B = new_member("乙")
check("会员甲注册并登录", bool(TOKEN_A) and MEMBER_A > 0, f"{PHONE_A} / {MEMBER_A}")
check("会员乙注册并登录", bool(TOKEN_B) and MEMBER_B > 0, f"{PHONE_B} / {MEMBER_B}")
check("两名会员 id 不同", MEMBER_A != MEMBER_B, f"{MEMBER_A} / {MEMBER_B}")

SKU = pick_sku(20)
check("挑到库存足够的 SKU", bool(SKU), str(SKU)[:140])
STOCK_BASE = int(SKU.get("stock") or 0)
NOTICE_LOG_BASE = db_num("SELECT COUNT(*) FROM sys_notice WHERE deleted = 0")

# ---------- 1. 支付成功 ----------
ORDER_1, NO_1, PAY_1 = paid_order(TOKEN_A, SKU, 2)
D1 = order_detail(TOKEN_A, ORDER_1)
check("订单 1 已支付(1)", D1.get("status") == 1, f"{D1.get('status')}")
check("DB：订单 1 一条 ORDER_PAID 通知", notice_count(NO_1, "ORDER_PAID") == 1,
      notice_count(NO_1, "ORDER_PAID"))
check("DB：该单通知收件人=会员甲", db_scalar(
    f"SELECT member_id FROM sys_notice WHERE biz_no = '{NO_1}' AND type = 'ORDER_PAID'") == str(MEMBER_A),
    db_scalar(f"SELECT member_id FROM sys_notice WHERE biz_no = '{NO_1}'"))
N1 = find_notice(TOKEN_A, NO_1, "ORDER_PAID")
check("买家侧能看到支付成功通知", N1 is not None, str(my_rows(TOKEN_A, page=1, size=5))[:200])
N1 = N1 or {}
check("支付成功标题=「支付成功」", N1.get("title") == "支付成功", N1.get("title"))
check("支付成功分类=交易(1)", int(N1.get("category") or 0) == 1, N1.get("category"))
check("支付成功 bizType=order / bizNo=订单号",
      N1.get("bizType") == "order" and N1.get("bizNo") == NO_1, f"{N1.get('bizType')} {N1.get('bizNo')}")
check("支付成功正文带实付金额", str(money(PAY_1)) in str(N1.get("content") or ""),
      f"{N1.get('content')} / {PAY_1}")
check("支付成功初始为未读", N1.get("read") is False, N1.get("read"))

U1 = unread_of(TOKEN_A)
check("未读 total ≥ 1", int(U1.get("total") or 0) >= 1, U1)
check("未读分类 trade ≥ 1", int(U1.get("trade") or 0) >= 1, U1)
check("未读分类键齐全（total/trade/aftersale/member）",
      {"total", "trade", "aftersale", "member"} <= set(U1.keys()), list(U1.keys()))

# ---------- 2. 发货：首发一条、追加不发 ----------
ITEM_1 = first_item(TOKEN_A, ORDER_1)
st, r = ship(ORDER_1, f"SF{TAG}A", [{"orderItemId": ITEM_1["id"], "quantity": 1}])
check("首发包裹发货成功", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("DB：发货只落 1 条 ORDER_SHIPPED", notice_count(NO_1, "ORDER_SHIPPED") == 1,
      notice_count(NO_1, "ORDER_SHIPPED"))
N2 = find_notice(TOKEN_A, NO_1, "ORDER_SHIPPED") or {}
check("发货通知标题=「已发货」", N2.get("title") == "已发货", N2.get("title"))
check("发货通知正文带承运商与运单号",
      "顺丰速运" in str(N2.get("content") or "") and f"SF{TAG}A" in str(N2.get("content") or ""),
      N2.get("content"))
check("发货通知正文件数=本次发出件数(1)", "1 件" in str(N2.get("content") or ""), N2.get("content"))

st, r = ship(ORDER_1, f"SF{TAG}B", [{"orderItemId": ITEM_1["id"], "quantity": 1}])
check("追加包裹发货成功", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("追加包裹不重发通知", notice_count(NO_1, "ORDER_SHIPPED") == 1,
      notice_count(NO_1, "ORDER_SHIPPED"))
check("该单通知总数=2（支付 + 发货）", notice_count(NO_1) == 2, notice_count(NO_1))

# ---------- 3. 退货退款：同意 → 待寄回，收货 → 已退款 ----------
ORDER_2, NO_2, _ = paid_order(TOKEN_A, SKU, 1)
st, r = ship(ORDER_2, f"SF{TAG}C")
check("订单 2 整单发货（退货退款前提）", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
REFUND_2 = apply_refund(TOKEN_A, ORDER_2, first_item(TOKEN_A, ORDER_2)["id"], type_=2, quantity=1)
st, r = approve(REFUND_2["id"])
check("退货退款申请被同意", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
WAIT = find_notice(TOKEN_A, REFUND_2.get("refundNo"), "REFUND_WAIT_RETURN") or {}
check("落 REFUND_WAIT_RETURN", bool(WAIT), REFUND_2.get("refundNo"))
check("待寄回标题=「退货申请已通过」", WAIT.get("title") == "退货申请已通过", WAIT.get("title"))
check("待寄回正文带寄回时限（7 天内）", "7 天内寄回" in str(WAIT.get("content") or ""),
      WAIT.get("content"))
check("待寄回分类=售后(2)", int(WAIT.get("category") or 0) == 2, WAIT.get("category"))
check("待寄回 bizType=refund", WAIT.get("bizType") == "refund", WAIT.get("bizType"))
check("DB：同意后该退款单只有 1 条通知", notice_count(REFUND_2.get("refundNo")) == 1,
      notice_count(REFUND_2.get("refundNo")))

st, r = return_goods(REFUND_2["id"], TOKEN_A)
check("买家提交退货物流", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("提交物流本身不发通知（不白造条数）", notice_count(REFUND_2.get("refundNo")) == 1,
      notice_count(REFUND_2.get("refundNo")))

st, r = receive(REFUND_2["id"])
check("商家确认收货成功", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
DONE_2 = find_notice(TOKEN_A, REFUND_2.get("refundNo"), "REFUND_DONE") or {}
check("落 REFUND_DONE", bool(DONE_2), REFUND_2.get("refundNo"))
check("退款到账标题=「退款已到账」", DONE_2.get("title") == "退款已到账", DONE_2.get("title"))
REFUND_2_AMOUNT = money(db_scalar(
    f"SELECT amount FROM oms_refund WHERE refund_no = '{REFUND_2.get('refundNo')}'"))
check("退款到账正文带金额", f"{REFUND_2_AMOUNT} 元" in str(DONE_2.get("content") or ""),
      f"{DONE_2.get('content')} / {REFUND_2_AMOUNT}")
check("DB：该退款单两条（待寄回 + 已退款）", notice_count(REFUND_2.get("refundNo")) == 2,
      notice_count(REFUND_2.get("refundNo")))
check("DB：该退款单无重复 REFUND_DONE", notice_count(REFUND_2.get("refundNo"), "REFUND_DONE") == 1,
      notice_count(REFUND_2.get("refundNo"), "REFUND_DONE"))

# ---------- 4. 仅退款：同意直接到账 ----------
ORDER_3, NO_3, _ = paid_order(TOKEN_A, SKU, 1)
REFUND_3 = apply_refund(TOKEN_A, ORDER_3, first_item(TOKEN_A, ORDER_3)["id"], type_=1, quantity=1)
st, r = approve(REFUND_3["id"])
check("仅退款申请被同意", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("仅退款落 REFUND_DONE", notice_count(REFUND_3.get("refundNo"), "REFUND_DONE") == 1,
      notice_count(REFUND_3.get("refundNo")))
check("仅退款不发 REFUND_WAIT_RETURN", notice_count(REFUND_3.get("refundNo"), "REFUND_WAIT_RETURN") == 0,
      notice_count(REFUND_3.get("refundNo"), "REFUND_WAIT_RETURN"))

# ---------- 5. 未读数与已读 ----------
U2 = unread_of(TOKEN_A)
TOTAL_BEFORE = int(U2.get("total") or 0)
check("未读 total 随四笔业务递增到 ≥6", TOTAL_BEFORE >= 6, U2)
check("未读 total = trade + aftersale + member",
      TOTAL_BEFORE == int(U2.get("trade") or 0) + int(U2.get("aftersale") or 0)
      + int(U2.get("member") or 0), U2)
check("未读 aftersale ≥ 3（待寄回 + 两笔到账）", int(U2.get("aftersale") or 0) >= 3, U2)

LATEST = (my_rows(TOKEN_A, page=1, size=1) or [{}])[0]
st, r = read_one(TOKEN_A, LATEST.get("id"))
check("标记单条已读成功", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("标记已读后未读 -1", int(unread_of(TOKEN_A).get("total") or 0) == TOTAL_BEFORE - 1,
      unread_of(TOKEN_A))
st, r = read_one(TOKEN_A, LATEST.get("id"))
check("重复标记同一消息幂等（code=0）", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("重复标记未读数不再变", int(unread_of(TOKEN_A).get("total") or 0) == TOTAL_BEFORE - 1,
      unread_of(TOKEN_A))
check("DB：该消息 read_at 非空",
      db_scalar(f"SELECT read_at IS NOT NULL FROM sys_notice WHERE id = {LATEST.get('id')}") == "1",
      db_scalar(f"SELECT read_at FROM sys_notice WHERE id = {LATEST.get('id')}"))

st, r = read_all(TOKEN_A)
check("全部已读接口成功", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("全部已读返回实际更新条数", int(data_of((st, r)) or 0) == TOTAL_BEFORE - 1,
      f"{data_of((st, r))} / {TOTAL_BEFORE - 1}")
check("全部已读后未读 total=0", int(unread_of(TOKEN_A).get("total") or 0) == 0, unread_of(TOKEN_A))
check("全部已读后三分类都为 0",
      [int(unread_of(TOKEN_A).get(k) or 0) for k in ("trade", "aftersale", "member")] == [0, 0, 0],
      unread_of(TOKEN_A))
st, r = read_all(TOKEN_A)
check("再调全部已读返回 0（幂等）", code_of((st, r)) == 0 and int(data_of((st, r)) or 0) == 0,
      f"{st} {data_of((st, r))}")

# ---------- 6. 查询口径 ----------
ALL_A = my_notices(TOKEN_A, page=1, size=100)
check("买家侧消息总数 ≥6", int(ALL_A.get("total") or 0) >= 6, ALL_A.get("total"))
check("read=true 时 read 字段全为 true", all(row.get("read") for row in ALL_A.get("records") or []),
      [row.get("read") for row in (ALL_A.get("records") or [])[:5]])
check("每条都带 title/content/bizNo/createdAt",
      all(row.get("title") and row.get("content") and row.get("bizNo") and row.get("createdAt")
          for row in ALL_A.get("records") or []), str((ALL_A.get("records") or [])[:1])[:200])

AFTER = my_notices(TOKEN_A, category=2, page=1, size=100)
check("category=2 只返回售后类", all(int(row.get("category") or 0) == 2 for row in AFTER.get("records") or []),
      [row.get("category") for row in (AFTER.get("records") or [])[:5]])
check("category=2 条数与 aftersale 未读数一致（3 条）", int(AFTER.get("total") or 0) == 3,
      AFTER.get("total"))
UNKNOWN = my_notices(TOKEN_A, category=99, page=1, size=100)
check("未知 category 等于不筛", int(UNKNOWN.get("total") or 0) == int(ALL_A.get("total") or 0),
      f"{UNKNOWN.get('total')} / {ALL_A.get('total')}")
PAGE0 = my_notices(TOKEN_A, page=0, size=20)
check("page=0 归一为第一页（有记录且不报错）", len(PAGE0.get("records") or []) > 0
      and int(PAGE0.get("total") or 0) == int(ALL_A.get("total") or 0), PAGE0)
BIG = my_notices(TOKEN_A, page=1, size=999)
check("size=999 被收敛（返回 ≤100 条且不报错）", 0 < len(BIG.get("records") or []) <= 100,
      len(BIG.get("records") or []) if BIG.get("records") is not None else str(BIG)[:140])

# ---------- 7. 跨会员隔离 ----------
check("会员乙看不到甲的订单通知",
      all(row.get("bizNo") != NO_1 for row in my_rows(TOKEN_B, page=1, size=100)),
      my_rows(TOKEN_B, page=1, size=10))
check("会员乙按 bizNo 查甲的单=0（乙方无该消息）",
      int(my_notices(TOKEN_B, page=1, size=100).get("total") or 0) == 0,
      my_notices(TOKEN_B, page=1, size=100).get("total"))
check("会员乙未读数 total=0", int(unread_of(TOKEN_B).get("total") or 0) == 0, unread_of(TOKEN_B))

ORDER_4, NO_4, _ = paid_order(TOKEN_A, SKU, 1)
N4 = find_notice(TOKEN_A, NO_4, "ORDER_PAID") or {}
st, r = read_one(TOKEN_B, N4.get("id"))
check("乙标记甲的消息被拒", code_of((st, r)) != 0, f"{st} {str(r)[:140]}")
check("乙标记被拒文案=「消息不存在」", "消息不存在" in msg_of((st, r)), msg_of((st, r)))
check("甲的消息仍为未读（乙动不了）",
      db_scalar(f"SELECT read_at IS NULL FROM sys_notice WHERE id = {N4.get('id')}") == "1",
      db_scalar(f"SELECT read_at FROM sys_notice WHERE id = {N4.get('id')}"))
st, r = read_one(TOKEN_A, 99999999)
check("标记不存在的消息被拒", code_of((st, r)) != 0, f"{st} {str(r)[:140]}")

# ---------- 8. 游客不发信 ----------
GUEST = new_guest()
check("游客令牌签发", bool(GUEST))
G_ORDER, G_NO, _ = paid_order(GUEST, SKU, 1)
check("游客订单已支付", order_detail(GUEST, G_ORDER).get("status") == 1,
      order_detail(GUEST, G_ORDER).get("status"))
st, r = ship(G_ORDER, f"SF{TAG}G")
check("游客订单可发货", code_of((st, r)) == 0, f"{st} {str(r)[:140]}")
check("游客下单支付不发通知", notice_count(G_NO) == 0, notice_count(G_NO))
check("管理端按游客单号查通知 total=0", int(admin_notices(bizNo=G_NO).get("total") or 0) == 0,
      admin_notices(bizNo=G_NO).get("total"))
st, r = call("GET", "/api/member/notices?page=1&size=10", token=GUEST)
check("游客调会员消息接口 403", st == 403 or code_of((st, r)) == 403, f"{st} {str(r)[:140]}")

# ---------- 9. 管理端只读台账 ----------
A1 = admin_notices(bizNo=NO_1)
check("台账按订单号查到 2 条（支付 + 发货）", int(A1.get("total") or 0) == 2, A1.get("total"))
rows1 = A1.get("records") or []
check("台账行带收件手机号", all(row.get("memberPhone") == PHONE_A for row in rows1),
      [row.get("memberPhone") for row in rows1])
check("台账行带收件昵称", all(row.get("memberName") == "通知甲" for row in rows1),
      [row.get("memberName") for row in rows1])
check("台账行带事件中文名", all(row.get("typeName") for row in rows1),
      [row.get("typeName") for row in rows1])
check("台账行 bizNo 与查询一致", all(row.get("bizNo") == NO_1 for row in rows1),
      [row.get("bizNo") for row in rows1])

A2 = admin_notices(memberKeyword=PHONE_A)
check("按会员手机号搜命中多条", int(A2.get("total") or 0) >= 6, A2.get("total"))
check("按会员手机号搜只出现该会员", all(int(row.get("memberId") or 0) == MEMBER_A
                                        for row in A2.get("records") or []),
      [row.get("memberId") for row in (A2.get("records") or [])[:5]])
check("手机号关键字也按昵称可搜到甲", int(admin_notices(memberKeyword="通知甲").get("total") or 0) >= 6,
      admin_notices(memberKeyword="通知甲").get("total"))

NONE = admin_notices(memberKeyword="19900000000")
check("查不存在的手机号 total=0（不退化成全量）", int(NONE.get("total") or 0) == 0, NONE.get("total"))
check("查不存在的手机号 records 为空", (NONE.get("records") or []) == [], NONE.get("records"))

PAID_ONLY = admin_notices(type="ORDER_PAID", pageSize=100)
check("按事件码筛只出支付成功", all(row.get("type") == "ORDER_PAID"
                                    for row in PAID_ONLY.get("records") or []) and
      int(PAID_ONLY.get("total") or 0) >= 2, [row.get("type") for row in
                                               (PAID_ONLY.get("records") or [])[:5]])

UNREAD_ONLY = admin_notices(read=0, pageSize=100)
check("read=0 只出未读", all(row.get("read") is False for row in UNREAD_ONLY.get("records") or []),
      [row.get("read") for row in (UNREAD_ONLY.get("records") or [])[:5]])
READ_ONLY = admin_notices(read=1, pageSize=100)
check("read=1 只出已读", all(row.get("read") is True for row in READ_ONLY.get("records") or []),
      [row.get("read") for row in (READ_ONLY.get("records") or [])[:5]])
check("read=0 + read=1 条数之和 = 全量",
      int(UNREAD_ONLY.get("total") or 0) + int(READ_ONLY.get("total") or 0)
      == int(admin_notices(pageSize=100).get("total") or 0),
      f"{UNREAD_ONLY.get('total')} + {READ_ONLY.get('total')} vs "
      f"{admin_notices(pageSize=100).get('total')}")

S7 = admin_summary(7)
check("摘要 days=7", int(S7.get("days") or 0) == 7, S7)
check("摘要 total ≥ 本套条数", int(S7.get("total") or 0) >= 6, S7)
check("摘要 unread ≥ 1（会员乙那条未读在库里）", int(S7.get("unread") or 0) >= 1, S7)
check("摘要 readRate 为一位小数字符串", re.fullmatch(r"\d+\.\d", str(S7.get("readRate") or "")),
      S7.get("readRate"))
check("摘要 members ≥ 1（去重收件人数）", int(S7.get("members") or 0) >= 1, S7)
S5 = admin_summary(5)
check("摘要 days 非法值归一为 7", int(S5.get("days") or 0) == 7, S5.get("days"))

st, r = call("GET", "/api/admin/notices?pageNo=1&pageSize=10", token=TOKEN_A)
check("会员令牌调管理端台账 403", st == 403 or code_of((st, r)) == 403, f"{st} {str(r)[:140]}")
st, r = call("GET", "/api/admin/notices/summary", token=TOKEN_A)
check("会员令牌调管理端摘要 403", st == 403 or code_of((st, r)) == 403, f"{st} {str(r)[:140]}")
st, r = call("GET", "/api/admin/notices?pageNo=1&pageSize=10")
check("匿名调管理端台账 401/403", st in (401, 403), f"{st} {str(r)[:140]}")

# ---------- 10. 清场 ----------
member_ids = ",".join(str(x) for x in Created["members"])
refund_ids = sorted(set(Created["refunds"]))
order_ids = sorted(set(Created["orders"]))
order_nos = ",".join("'%s'" % no for no in Created["order_nos"])
exec_ok(f"DELETE FROM sys_notice WHERE member_id IN ({member_ids});", "通知")
if refund_ids:
    ids = ",".join(map(str, refund_ids))
    exec_ok(f"DELETE FROM oms_refund_pay WHERE refund_id IN ({ids});", "补款单")
    exec_ok(f"DELETE FROM oms_refund_item WHERE refund_id IN ({ids});", "售后明细")
    exec_ok(f"DELETE FROM oms_refund WHERE id IN ({ids});", "售后单")
exec_ok(f"DELETE FROM pms_stock_log WHERE order_no IN ({order_nos});", "库存流水")
exec_ok(f"DELETE FROM oms_order_package_item WHERE order_id IN ({','.join(map(str, order_ids))});",
        "包裹明细")
exec_ok(f"DELETE FROM oms_order_package WHERE order_id IN ({','.join(map(str, order_ids))});", "包裹")
exec_ok(f"DELETE FROM oms_order_item WHERE order_id IN ({','.join(map(str, order_ids))});", "订单明细")
exec_ok(f"DELETE FROM oms_order WHERE id IN ({','.join(map(str, order_ids))});", "订单")
exec_ok(f"DELETE FROM oms_pay_record WHERE order_id IN ({','.join(map(str, order_ids))});", "支付单")
# 库存按「跑之前快照」还原：本套独占该 SKU（e2e 串行），不靠加减件数推算，
# 因为退货退款收货会自己回补 1 件、仅退款不回补，加减法在这里必然算错
exec_ok(f"UPDATE pms_sku SET stock = {STOCK_BASE} WHERE id = {SKU['id']}", "还原库存快照")

check("清场：本套通知已删", db_num(f"SELECT COUNT(*) FROM sys_notice WHERE member_id IN ({member_ids})") == 0,
      db_num(f"SELECT COUNT(*) FROM sys_notice WHERE member_id IN ({member_ids})"))
check("清场：本套订单已删",
      db_num(f"SELECT COUNT(*) FROM oms_order WHERE id IN ({','.join(map(str, order_ids))})") == 0)
check("清场：本套售后单已删",
      not refund_ids or db_num(f"SELECT COUNT(*) FROM oms_refund WHERE id IN ({','.join(map(str, refund_ids))})") == 0,
      refund_ids)
SKU_STOCK_NOW = int(db_scalar(f"SELECT stock FROM pms_sku WHERE id = {SKU['id']}") or 0)
check("清场：SKU 库存回到基线", SKU_STOCK_NOW == STOCK_BASE, f"{SKU_STOCK_NOW} / {STOCK_BASE}")
check("清场：本套库存流水已删",
      db_num(f"SELECT COUNT(*) FROM pms_stock_log WHERE order_no IN ({order_nos})") == 0)
# 本套只按 member_id 删自己两名会员的通知，游客全程不发：表总数必须严格回到基线条数
NOW_TOTAL = db_num("SELECT COUNT(*) FROM sys_notice WHERE deleted = 0")
check("清场：通知总数回到基线", NOW_TOTAL == NOTICE_LOG_BASE, f"{NOW_TOTAL} / {NOTICE_LOG_BASE}")

passed = sum(1 for ok in RESULTS if ok)
total = len(RESULTS)
print("-" * 60)
print(f"{passed}/{total} 项通过")
if passed != total:
    print("[FAIL] 第 67 套站内通知中心回归存在失败项")
    sys.exit(1)
print("第 67 套站内通知中心回归全部通过")
