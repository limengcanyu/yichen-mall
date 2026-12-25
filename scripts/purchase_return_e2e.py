#!/usr/bin/env python3
"""M59 采购退货（拒收件退供应商）回归（第 35 套，接口层）。

覆盖：
  权限   —— 匿名读列表 / 可退清单 / 建单 / 确认 / 取消 401，会员 403
  参数   —— 关键词超 32 字、日期倒挂、补货单 / 退货单不存在的中文业务错误
  建单   —— 空明细、重复行、件数 0、超可退、到货行不存在、原因与备注长度边界（DTO 400）
  额度   —— 可退 = 拒收 − 已退；部分退货后额度递减；超额度被拒且不占用；退到用尽后清单不再出该行
  流转   —— 确认 0→1（重复确认幂等）、已退货不可取消、取消 0→2（重复取消幂等）并释放额度
  不变量 —— 建单 / 确认 / 取消前后 pms_sku.stock 与 pms_stock_log 条数完全不变（拒收件从未入库）
  口径   —— 列表状态 / 关键词 / 补货单 / 供应商筛选，列表与详情一致，到货记录下发 returnedQty / returnableQty
  清场   —— 退货单 / 到货 / 补货单 / 规则 / 库存全部还原

前置：
    ./scripts/dev.sh start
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
    if not MYSQL_CONTAINER:
        return None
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


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    """自注册独享会员（手机号用 TAG 末 6 位 + 2 位序号拼满 11 位，TAG 必须定长 7 位）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"退货{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册退货测试会员失败：{phone} -> {st} {r}")
    return token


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


def detail_of(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def receipts_of(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}/receipts", token=ADMIN)) or []


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def stock_log_count():
    value = db_scalar("select count(*) from pms_stock_log;")
    return int(value) if value is not None else None


def purchase_log_count(sku_id):
    value = db_scalar(f"select count(*) from pms_stock_log where sku_id={sku_id} and change_type=8;")
    return int(value) if value is not None else None


# ---------- 退货单接口 ----------
def returns_list(**params):
    query = "&".join(f"{k}={v}" for k, v in params.items() if v is not None)
    return call("GET", "/api/admin/purchase-returns" + (f"?{query}" if query else ""), None, ADMIN)


def returnable_of(order_id, token=None):
    return call("GET", f"/api/admin/purchase-returns/returnable?orderId={order_id}",
                None, token or ADMIN)


def create_return(order_id, reason, items, remark=None, token=None, anonymous=False):
    body = {"orderId": order_id, "reason": reason, "items": items}
    if remark is not None:
        body["remark"] = remark
    # anonymous=True 才是真匿名：不传 token 与「默认用管理员」必须区分开
    auth = None if anonymous else (token or ADMIN)
    return call("POST", "/api/admin/purchase-returns", body, auth)


def confirm_return(return_id, token=None):
    return call("POST", f"/api/admin/purchase-returns/{return_id}/confirm", {}, token or ADMIN)


def cancel_return(return_id, token=None):
    return call("POST", f"/api/admin/purchase-returns/{return_id}/cancel", {}, token or ADMIN)


def detail_return(return_id, token=None):
    return call("GET", f"/api/admin/purchase-returns/{return_id}", None, token or ADMIN)


def main():
    global ADMIN
    ADMIN = login()

    # ---------- 0. 造场景：2 个演示 SKU，库存归零 + 需检规则 ----------
    rows = db_rows(
        "select id, sku_no, name, stock from pms_sku "
        "where deleted=0 and status=1 order by id limit 2;"
    )
    if not rows or len(rows) < 2:
        sys.exit("演示数据不足：请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    sku_a, sku_b = int(rows[0][0]), int(rows[1][0])
    original = {int(r[0]): int(r[3]) for r in rows}
    created_orders = []
    created_nos = []
    created_returns = []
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

        created = data_of(create_order([sku_a, sku_b])) or {}
        order_id = created.get("orderId")
        if not order_id:
            sys.exit(f"生成补货单失败：{created}")
        created_orders.append(order_id)
        mark_ordered(order_id)
        detail = detail_of(order_id)
        order_no = detail["order"]["replenishNo"]
        created_nos.append(order_no)
        items = {x["skuId"]: x for x in detail.get("items") or []}
        item_a, item_b = items[sku_a], items[sku_b]
        check("补货单生成两行并标记已下单", len(items) == 2 and detail["order"]["status"] == 1,
              detail["order"])

        # a 行：到货 20 件 → 合格 12 / 拒收 8；b 行：到货 10 件全合格（不产生可退额度）
        st, r = receive(order_id, [{"orderItemId": item_a["id"], "arrivedQty": 20,
                                    "qualifiedQty": 12, "concededQty": 0, "rejectedQty": 8}])
        check("a 行到货 20 件、拒收 8 件", code_of((st, r)) == 0 and
              (data_of((st, r)) or {}).get("rejectedQty") == 8, f"{st} {msg_of((st, r))}")
        st, r = receive(order_id, [{"orderItemId": item_b["id"], "arrivedQty": 10,
                                    "qualifiedQty": 10, "concededQty": 0, "rejectedQty": 0}])
        check("b 行到货 10 件全合格", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
        head = detail_of(order_id)["order"]
        check("单头 status=3 且入库 22 / 拒收 8",
              head["status"] == 3 and head["receivedQty"] == 22 and head["rejectedQty"] == 8, head)

        stock_after_receive = stock_of(sku_a)
        purchase_logs_after_receive = purchase_log_count(sku_a)
        all_logs_after_receive = stock_log_count()
        check("到货入库后 a 库存 = 12、采购入库流水 1 条",
              stock_after_receive == 12 and purchase_logs_after_receive == 1,
              f"stock={stock_after_receive} logs={purchase_logs_after_receive}")

        # ---------- 1. 可退清单口径 ----------
        st, r = returnable_of(order_id)
        rows_ret = data_of((st, r)) or []
        check("可退清单只出拒收大于 0 的行（1 行）", len(rows_ret) == 1, rows_ret)
        row_a = rows_ret[0] if rows_ret else {}
        check("可退 = 拒收 8 − 已退 0",
              row_a.get("rejectedQty") == 8 and row_a.get("returnedQty") == 0
              and row_a.get("returnableQty") == 8, row_a)
        check("可退行带来源到货单号与 SKU 编码",
              bool(row_a.get("receiptNo")) and row_a.get("skuNo") == items[sku_a]["skuNo"]
              and row_a.get("skuId") == sku_a, row_a)
        check("拒收 0 的 b 行不出现在可退清单",
              all(x.get("skuId") != sku_b for x in rows_ret), [x.get("skuId") for x in rows_ret])
        receipt_item_id = row_a.get("receiptItemId") or row_a.get("id")

        # ---------- 2. 权限 ----------
        st, r = call("GET", "/api/admin/purchase-returns")
        check("匿名读退货单列表 401", st == 401, f"{st} {r}")
        st, r = call("GET", f"/api/admin/purchase-returns/returnable?orderId={order_id}")
        check("匿名读可退清单 401", st == 401, f"{st} {r}")
        st, r = create_return(order_id, "越权", [{"receiptItemId": receipt_item_id, "returnQty": 1}],
                             anonymous=True)
        check("匿名建退货单 401", st == 401, f"{st} {r}")
        st, r = call("POST", "/api/admin/purchase-returns/1/confirm", {})
        check("匿名确认退货单 401", st == 401, f"{st} {r}")
        st, r = call("POST", "/api/admin/purchase-returns/1/cancel", {})
        check("匿名取消退货单 401", st == 401, f"{st} {r}")

        member = new_member("权限")
        st, r = returns_list()
        check("会员读退货单列表 403", call("GET", "/api/admin/purchase-returns", None, member)[0] == 403,
              st)
        st, r = create_return(order_id, "越权", [{"receiptItemId": receipt_item_id, "returnQty": 1}],
                             token=member)
        check("会员建退货单 403", st == 403, f"{st} {r}")
        st, r = confirm_return(1, member)
        check("会员确认退货单 403", st == 403, f"{st} {r}")
        st, r = cancel_return(1, member)
        check("会员取消退货单 403", st == 403, f"{st} {r}")

        # ---------- 3. 参数负例 ----------
        st, r = returns_list(keyword="x" * 33)
        check("关键词超 32 字被拒", "关键词最多 32 字" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = returns_list(**{"from": "2026-12-25", "to": "2026-12-20"})
        check("开始日期晚于结束日期被拒", "开始日期不能晚于结束日期" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = returnable_of(99999999)
        check("可退清单传不存在的补货单被拒", "补货单不存在：99999999" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = detail_return(99999999)
        check("详情传不存在的退货单被拒", "退货单不存在：99999999" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")

        # ---------- 4. 建单负例（都不占用额度） ----------
        st, r = create_return(order_id, "件数为零", [{"receiptItemId": receipt_item_id, "returnQty": 0}])
        check("件数 0 被 DTO 拦下", code_of((st, r)) == 400 and "退货件数至少 1 件" in msg_of((st, r)),
              f"{st} {r}")
        st, r = create_return(order_id, "重复行", [{"receiptItemId": receipt_item_id, "returnQty": 1},
                                                {"receiptItemId": receipt_item_id, "returnQty": 2}])
        check("同一到货行填两次被拒",
              f"同一到货行只能填一次：{receipt_item_id}" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = create_return(order_id, "超额度", [{"receiptItemId": receipt_item_id, "returnQty": 9}])
        check("超过可退额度被拒并给出可退数",
              "可退 8 件，本次填了 9 件" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = create_return(order_id, "行不存在", [{"receiptItemId": 99999999, "returnQty": 1}])
        check("到货行不存在被拒", "到货行不存在：99999999" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = create_return(order_id, "   ", [{"receiptItemId": receipt_item_id, "returnQty": 1}])
        check("退货原因为空被拒", code_of((st, r)) == 400 and "退货原因必填" in msg_of((st, r)),
              f"{st} {r}")
        st, r = create_return(order_id, "退" * 101, [{"receiptItemId": receipt_item_id, "returnQty": 1}])
        check("退货原因超 100 字被拒",
              code_of((st, r)) == 400 and "退货原因最多 100 字" in msg_of((st, r)), f"{st} {r}")
        st, r = create_return(order_id, "备注超长", [{"receiptItemId": receipt_item_id, "returnQty": 1}],
                             remark="备" * 256)
        check("备注超 255 字被拒",
              code_of((st, r)) == 400 and "备注最多 255 字" in msg_of((st, r)), f"{st} {r}")
        st, r = create_return(order_id, "空明细", [])
        check("空明细被 DTO 拦下", code_of((st, r)) == 400 and "至少要退一行" in msg_of((st, r)),
              f"{st} {r}")
        st, r = returnable_of(order_id)
        check("负例跑完额度没被占用（可退仍 8）",
              ((data_of((st, r)) or [{}])[0]).get("returnableQty") == 8, data_of((st, r)))

        # ---------- 5. 建单正例 1：退 5 件（少于可退） ----------
        st, r = create_return(order_id, "外观划痕，退回供应商", [
            {"receiptItemId": receipt_item_id, "returnQty": 5}], remark=f"e2e-{TAG}")
        created1 = data_of((st, r)) or {}
        ret1 = created1.get("id")
        check("部分件数建单成功", code_of((st, r)) == 0 and bool(ret1), f"{st} {msg_of((st, r))}")
        if ret1:
            created_returns.append(ret1)
        return_no1 = created1.get("returnNo") or ""
        check("退货单号形如 PT + 8 位日期 + 6 位序号",
              len(return_no1) == 16 and return_no1.startswith("PT") and return_no1[2:10].isdigit()
              and return_no1[10:].isdigit(), return_no1)
        check("新建单初始状态待退货、件数 5",
              created1.get("status") == 0 and created1.get("statusLabel") == "待退货"
              and created1.get("totalQty") == 5, created1)

        st, r = returnable_of(order_id)
        row_after5 = (data_of((st, r)) or [{}])[0]
        check("退 5 件后已退 5、可退 3",
              row_after5.get("returnedQty") == 5 and row_after5.get("returnableQty") == 3, row_after5)

        st, r = detail_return(ret1)
        det1 = data_of((st, r)) or {}
        head1 = det1.get("order") or {}
        line1 = (det1.get("items") or [{}])[0]
        check("详情单头带补货单号 / 供应商 / 原因 / 建单人",
              head1.get("replenishNo") == order_no and head1.get("reason") == "外观划痕，退回供应商"
              and head1.get("createdBy") == ADMIN_USER and head1.get("itemCount") == 1, head1)
        check("详情明细带来源到货单号 / 该批拒收 / 本次退",
              line1.get("receiptNo") == row_a.get("receiptNo") and line1.get("rejectedQty") == 8
              and line1.get("returnQty") == 5 and line1.get("skuNo") == item_a["skuNo"], line1)

        st, r = returns_list(status=0, keyword=return_no1)
        page0 = data_of((st, r)) or {}
        hit1 = [x for x in page0.get("records") or [] if x.get("id") == ret1]
        check("按退货单号关键词查得到待退货单", len(hit1) == 1, page0)
        check("列表行件数与详情一致（5 件 / 1 行）",
              bool(hit1) and hit1[0].get("totalQty") == 5 and hit1[0].get("itemCount") == 1, hit1[:1])
        st, r = returns_list(keyword=order_no)
        check("按补货单号关键词也能命中这张退货单",
              any(x.get("id") == ret1 for x in ((data_of((st, r)) or {}).get("records") or [])),
              data_of((st, r)))

        # ---------- 6. 额度上限：再退 4 件被拒 ----------
        st, r = create_return(order_id, "超额度", [{"receiptItemId": receipt_item_id, "returnQty": 4}])
        check("剩余 3 件时退 4 件被拒",
              "可退 3 件，本次填了 4 件" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = returnable_of(order_id)
        check("被拒后可退仍是 3",
              ((data_of((st, r)) or [{}])[0]).get("returnableQty") == 3, data_of((st, r)))

        # ---------- 7. 建单正例 2：把额度退到用尽 ----------
        st, r = create_return(order_id, "来料尺寸不符", [
            {"receiptItemId": receipt_item_id, "returnQty": 3}])
        created2 = data_of((st, r)) or {}
        ret2 = created2.get("id")
        check("退满剩余 3 件成功", code_of((st, r)) == 0 and bool(ret2), f"{st} {msg_of((st, r))}")
        if ret2:
            created_returns.append(ret2)
        st, r = returnable_of(order_id)
        check("额度用尽后可退清单不再出该行", (data_of((st, r)) or []) == [], data_of((st, r)))
        st, r = create_return(order_id, "已用尽", [{"receiptItemId": receipt_item_id, "returnQty": 1}])
        check("额度用尽后再建单被拒（可退 0）",
              "可退 0 件，本次填了 1 件" in msg_of((st, r)), f"{st} {msg_of((st, r))}")

        # ---------- 8. 不变量：退货不动库存、不写流水 ----------
        check("建单两张后 a 库存仍是入库后的 12 件", stock_of(sku_a) == stock_after_receive,
              stock_of(sku_a))
        check("建单两张后采购入库流水条数不变",
              purchase_log_count(sku_a) == purchase_logs_after_receive, purchase_log_count(sku_a))
        check("建单两张后库存流水总条数不变", stock_log_count() == all_logs_after_receive,
              f"{stock_log_count()} vs {all_logs_after_receive}")
        check("退货单没有写任何 change_type 8 之外的流水",
              db_scalar(f"select count(*) from pms_stock_log where order_no='{return_no1}';") == "0",
              return_no1)

        # ---------- 9. 确认流转 ----------
        st, r = confirm_return(ret1)
        done1 = data_of((st, r)) or {}
        check("确认后 0 → 1 已退货",
              done1.get("status") == 1 and done1.get("statusLabel") == "已退货", done1)
        check("确认写确认人与时间",
              done1.get("finishedBy") == ADMIN_USER and bool(done1.get("finishedAt")), done1)
        st, r = confirm_return(ret1)
        check("重复确认幂等返回已退货单",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1,
              f"{st} {msg_of((st, r))}")
        st, r = cancel_return(ret1)
        check("已退货的单不可取消",
              "只有「待退货」的退货单可以取消，当前状态：已退货" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("取消被拒后状态仍是已退货",
              (data_of(detail_return(ret1)) or {}).get("order", {}).get("status") == 1,
              data_of(detail_return(ret1)))

        # ---------- 10. 取消释放额度 ----------
        st, r = cancel_return(ret2)
        canceled2 = data_of((st, r)) or {}
        check("取消后 0 → 2 已取消",
              canceled2.get("status") == 2 and canceled2.get("statusLabel") == "已取消", canceled2)
        check("取消写取消人与时间",
              canceled2.get("canceledBy") == ADMIN_USER and bool(canceled2.get("canceledAt")),
              canceled2)
        st, r = cancel_return(ret2)
        check("重复取消幂等返回已取消单",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 2,
              f"{st} {msg_of((st, r))}")
        st, r = returnable_of(order_id)
        released = (data_of((st, r)) or [{}])[0]
        check("取消释放 3 件额度（可退回到 3）",
              released.get("returnedQty") == 5 and released.get("returnableQty") == 3, released)
        st, r = confirm_return(ret2)
        check("已取消的单不可确认",
              "只有「待退货」的退货单可以确认，当前状态：已取消" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")

        st, r = create_return(order_id, "释放后重新建单", [
            {"receiptItemId": receipt_item_id, "returnQty": 3}])
        created3 = data_of((st, r)) or {}
        ret3 = created3.get("id")
        check("额度释放后可以再建单退 3 件", code_of((st, r)) == 0 and bool(ret3),
              f"{st} {msg_of((st, r))}")
        if ret3:
            created_returns.append(ret3)
        check("再建单后又可退用尽", (data_of(returnable_of(order_id)) or []) == [],
              data_of(returnable_of(order_id)))

        # ---------- 11. 列表筛选与到货记录口径 ----------
        st, r = returns_list(status=1)
        rows1 = (data_of((st, r)) or {}).get("records") or []
        check("status=1 只出已退货的单",
              all(x.get("status") == 1 for x in rows1) and any(x.get("id") == ret1 for x in rows1),
              [x.get("id") for x in rows1][:5])
        st, r = returns_list(status=2)
        rows2 = (data_of((st, r)) or {}).get("records") or []
        check("status=2 只出已取消的单",
              all(x.get("status") == 2 for x in rows2) and any(x.get("id") == ret2 for x in rows2),
              [x.get("id") for x in rows2][:5])
        st, r = returns_list(orderId=order_id, pageSize=100)
        mine = (data_of((st, r)) or {}).get("records") or []
        check("按补货单筛选出本单的全部 3 张退货单",
              sorted(x.get("id") for x in mine) == sorted(created_returns), mine)
        supplier_id = head1.get("supplierId")
        if supplier_id:
            st, r = returns_list(supplierId=supplier_id, pageSize=100)
            by_supplier = (data_of((st, r)) or {}).get("records") or []
            check("按供应商筛选命中本单退货单",
                  any(x.get("id") == ret1 for x in by_supplier), by_supplier[:3])
        else:
            check("按供应商筛选命中本单退货单（本单无供应商，跳过）", True, "")
        st, r = returns_list(orderId=order_id, pageNo=1, pageSize=2)
        paged = data_of((st, r)) or {}
        check("分页 total 与 records 长度各自正确",
              (paged.get("total") or 0) == 3 and len(paged.get("records") or []) == 2, paged)

        receipt_rows = [i for rec in receipts_of(order_id) for i in (rec.get("items") or [])
                        if i.get("orderItemId") == item_a["id"]]
        check("到货记录行下发 returnedQty=8 / returnableQty=0",
              bool(receipt_rows) and receipt_rows[0].get("returnedQty") == 8
              and receipt_rows[0].get("returnableQty") == 0, receipt_rows)
        receipt_b = [i for rec in receipts_of(order_id) for i in (rec.get("items") or [])
                     if i.get("orderItemId") == item_b["id"]]
        check("未拒收的 b 行 returnedQty / returnableQty 都是 0",
              bool(receipt_b) and receipt_b[0].get("returnedQty") == 0
              and receipt_b[0].get("returnableQty") == 0, receipt_b)

    finally:
        # ---------- 12. 清场 ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        # 按补货单收口而不是只删本次记住的 id：中途断言失败时也能把已建成的单清干净
        ret_ids = (f"(select id from pms_purchase_return where order_id in ({ids}))")
        sql_exec(f"delete from pms_purchase_return_item where return_id in {ret_ids};")
        sql_exec(f"delete from pms_purchase_return where order_id in ({ids});")
        sql_exec("delete from pms_replenish_receipt_item where receipt_id in "
                 f"(select id from pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order where id in ({ids});")
        sql_exec("delete from pms_replenish_rule "
                 f"where remark='e2e-{TAG}';")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from pms_stock_log where change_type=8 and order_no in ({nos});")
        for sku_id, stock in original.items():
            set_stock(sku_id, stock)

        check("清场后本单的退货单与明细都没了",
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
        check("清场后库存与流水总条数已还原",
              all(stock_of(s) == original[s] for s in original)
              and stock_log_count() == all_logs_after_receive, original)

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M59 采购退货（拒收件退供应商）全链路通过 ✅")


if __name__ == "__main__":
    main()
