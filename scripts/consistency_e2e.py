#!/usr/bin/env python3
"""M92 数据一致性巡检回归（第 66 套，接口层 + 反向造数 + 独立 SQL 核对）。

覆盖：
  鉴权与清单 —— 无令牌 401、会员令牌 403；items 15 项、编码唯一且顺序固定、
                七域齐全、级别只有 1/2/3、标题/口径/指引非空、两条阈值项带「当前判定线」
  基线       —— 全跑 15 项、failed=0（15 条 SQL 在真实库全部可执行）、记下各项基线值
  选跑与拒绝 —— 单码/多码（大小写与重复去重、结果仍按清单固定顺序）、空数组等于全跑、
                未知编码整单拒绝「未知检查项：X」且不返回报告
  反向造数   —— 一次造齐 13 类违规行，让 15 项检查**全部**命中；逐项断言 count 相对基线 +1，
                证明每条 SQL 的判定方向正确（不是恒 0 也不是恒全表）
  样本       —— 违规项 samples 非空且 ≤5 条、样本行是对象、带 gap/overflow 类派生列；
                通过项 samples 为空；报告 total = passed + violated + failed
  任务台账   —— 手动执行 CONSISTENCY_CHECK：status=2、triggerType=2、affectedCount=违规项数、
                detail 文案、任务概览出现第五张卡、流水最新一条可查
  清场       —— 删掉本套造的全部行，再跑一次断言 15 项回到基线、detail「15 项全部通过」

口径：
  * 巡检只读：不改任何业务表、不落结果表；「发现问题」只能由人按 hint 去对应页面处理。
  * 结果按 ConsistencyChecks 清单的固定顺序返回（售后与额度 → 库存 → 积分与券 → 单据状态与流程）。
  * ORDER_TIMEOUT_LEAK 的判定线是「order.timeout-minutes × timeout-factor」（默认 30×2=60 分钟）、
    IDEMPOTENCY_STUCK 是「占位超过 stuck-minutes」（默认 60 分钟），两者写进 description 尾巴。
  * 本套不假设独占数据库：所有断言用「与本套基线做差」，不写「全库某检查必须为 0」。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh rebuild app   # 需含 M92 consistency 包
    export YICHEN_ADMIN_PASSWORD=...                         # 初始管理员密码（不写入仓库）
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

API = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
# TAG 必须定长：末 6 位要能拼进 11 位手机号（见 AGENTS「TAG 也必须定长」）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""

CODES = [
    "ORDER_REFUND_OVER", "REFUND_AMOUNT_MISMATCH", "REFUND_IN_PROGRESS_DUP",
    "STOCK_NEGATIVE", "STOCK_LOCK_OVER", "STOCKTAKE_DIFF_NO_LOG",
    "POINT_BALANCE_MISMATCH", "POINT_LOCKED_MISMATCH", "COUPON_ISSUED_MISMATCH",
    "ORDER_SHIP_NO_TIME", "ORDER_TIMEOUT_LEAK", "PACKAGE_OVER_SHIP",
    "REPLENISH_QTY_MISMATCH", "PREPAY_OVER_USED", "IDEMPOTENCY_STUCK",
]
DOMAINS = {"ORDER", "STOCK", "POINT", "MKT", "PURCHASE", "FINANCE", "SYSTEM"}
THRESHOLD_CODES = {"ORDER_TIMEOUT_LEAK", "IDEMPOTENCY_STUCK"}

BASE = {}          # code -> 造数前 count
INFLICTED = {}     # code -> 造数后 count
Created = {"order": [], "sku": [], "stocktake": [], "point": [], "coupon": [],
           "package": [], "replenish": [], "prepay": [], "idem": [], "refund": [],
           "item": [], "package_item": [], "stocktake_item": [], "replenish_item": []}


# ---------- HTTP ----------
def call(method, path, body=None, token=None):
    req = urllib.request.Request(API + path, method=method)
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


def login(username, password):
    st, r = call("POST", "/api/auth/login", {"username": username, "password": password})
    if code_of((st, r)) != 0:
        return None
    return (data_of((st, r)) or {}).get("accessToken")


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


def num(value):
    try:
        return int(value or 0)
    except Exception:
        return 0


def money(value):
    try:
        return round(float(value or 0), 2)
    except Exception:
        return 0.0


def count_of(table, where=""):
    sql = f"SELECT COUNT(*) FROM {table}" + (f" WHERE {where}" if where else "")
    return num(db_scalar(sql))


# ---------- 报告工具 ----------
def run_report(codes=None, token=None):
    body = {} if codes is None else {"codes": codes}
    st, r = call("POST", "/api/admin/consistency/run", body, token=token or ADMIN)
    return (st, r), data_of((st, r))


def counts_of(report):
    return {item.get("code"): item for item in (report or {}).get("items") or []}


def count_value(report, code):
    item = counts_of(report).get(code)
    if not item:
        return None
    value = item.get("count")
    return None if value is None else num(value)


# ---------- 主流程 ----------
def main():
    global ADMIN

    ADMIN = login(ADMIN_USER, ADMIN_PASSWORD)
    if not ADMIN:
        check("管理员登录", False, "登录失败，检查 YICHEN_ADMIN_USER / YICHEN_ADMIN_PASSWORD")
        return finish()
    check("管理员登录", True)
    print(f"### TAG = {TAG}")

    auth_and_items()
    baseline()
    selection()
    inflict_all()
    samples()
    job_runs()
    cleanup_and_verify()
    return finish()


def auth_and_items():
    # 1) 鉴权
    st, r = call("GET", "/api/admin/consistency/items")
    check("无令牌访问清单 401", st == 401, st)

    phone = f"139{TAG[-6:]}{1:02d}"
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": ADMIN_PASSWORD, "nickname": "E2E 巡检会员"})
    member = (data_of((st, r)) or {}).get("accessToken") if code_of((st, r)) == 0 else None
    if member:
        st, r = call("GET", "/api/admin/consistency/items", token=member)
        check("会员令牌访问清单 403", st == 403, st)
    else:
        check("会员令牌访问清单 403", False, f"会员注册失败：{msg_of((st, r))}")

    # 2) 清单
    st, r = call("GET", "/api/admin/consistency/items", token=ADMIN)
    items = data_of((st, r)) or []
    check("清单端点 200", st == 200, st)
    check("清单 15 项", len(items) == 15, len(items))
    codes = [item.get("code") for item in items]
    check("清单编码唯一", len(set(codes)) == len(codes), codes)
    check("清单编码与固定顺序一致", codes == CODES, codes)
    check("七域齐全", {str(item.get("domain")).upper() for item in items} == DOMAINS,
          {item.get("domain") for item in items})
    check("级别只有 1/2/3", all(num(item.get("severity")) in (1, 2, 3) for item in items),
          [item.get("severity") for item in items])
    check("标题/口径/指引非空",
          all(item.get("title") and item.get("description") and item.get("hint") for item in items))
    check("域中文名与级别中文名非空",
          all(item.get("domainLabel") and item.get("severityLabel") for item in items))
    labeled = {item.get("code") for item in items if "当前判定线" in str(item.get("description"))}
    check("只有两条阈值项带「当前判定线」", labeled == THRESHOLD_CODES, labeled)
    check("清单不下发结果字段", all("count" not in item and "samples" not in item for item in items))
    order_domain = [item.get("code") for item in items
                    if str(item.get("domain")).upper() == "ORDER"]
    check("订单域 6 项（含售后 3 项）", order_domain ==
          ["ORDER_REFUND_OVER", "REFUND_AMOUNT_MISMATCH", "REFUND_IN_PROGRESS_DUP",
           "ORDER_SHIP_NO_TIME", "ORDER_TIMEOUT_LEAK", "PACKAGE_OVER_SHIP"], order_domain)


def baseline():
    pair, report = run_report()
    check("全跑 200", pair[0] == 200, pair[0])
    check("全跑 15 项", (report or {}).get("total") == 15, (report or {}).get("total"))
    check("15 条 SQL 全部可执行（failed=0）", (report or {}).get("failed") == 0,
          [item.get("code") + ":" + str(item.get("error"))
           for item in (report or {}).get("items") or [] if item.get("error")])
    check("报告 total = passed + violated + failed",
          num((report or {}).get("total")) ==
          num((report or {}).get("passed")) + num((report or {}).get("violated")) +
          num((report or {}).get("failed")), report and {k: report.get(k) for k in
                                                        ("total", "passed", "violated", "failed")})
    check("ranAt 非空且 elapsedMs ≥ 0",
          bool((report or {}).get("ranAt")) and num((report or {}).get("elapsedMs")) >= 0,
          (report or {}).get("ranAt"))

    items = counts_of(report)
    check("结果项数与清单一致", len(items) == 15, len(items))
    check("结果顺序与清单一致", [i.get("code") for i in report["items"]] == CODES,
          [i.get("code") for i in report["items"]])
    for code in CODES:
        BASE[code] = count_value(report, code)
    check("基线各项 count 都有值", all(v is not None for v in BASE.values()),
          {k: v for k, v in BASE.items() if v is None})
    print(f"### 基线违规：{ {k: v for k, v in BASE.items() if v} }")


def selection():
    pair, report = run_report(["STOCK_LOCK_OVER"])
    check("单码选跑只回 1 项", (report or {}).get("total") == 1,
          (report or {}).get("total"))
    check("单码选跑回的是该项", [i.get("code") for i in (report or {}).get("items") or []] ==
          ["STOCK_LOCK_OVER"], [i.get("code") for i in (report or {}).get("items") or []])

    pair, report = run_report(["stock_lock_over", "STOCK_LOCK_OVER", "ORDER_REFUND_OVER"])
    picked = [i.get("code") for i in (report or {}).get("items") or []]
    check("多码去重保序且按清单顺序", picked == ["ORDER_REFUND_OVER", "STOCK_LOCK_OVER"], picked)

    pair, report = run_report(["NOPE_" + TAG])
    check("未知编码整单拒绝", code_of(pair) != 0, code_of(pair))
    check("未知编码文案带原值", f"未知检查项：NOPE_{TAG}" in msg_of(pair), msg_of(pair))
    check("未知编码不返回报告", data_of(pair) is None, data_of(pair))

    pair, report = run_report([])
    check("空数组等于全跑", (report or {}).get("total") == 15, (report or {}).get("total"))

    st, r = call("POST", "/api/admin/consistency/run", token=ADMIN)
    full = data_of((st, r)) or {}
    check("省略 body 等于全跑", num(full.get("total")) == 15,
          f"http={st} msg={msg_of((st, r))} keys={list(full)[:6]}")


def inflict_all():
    """一次造齐 13 类违规行，让 15 项检查全部命中。"""
    print("### 反向造数（13 类，含 1 类造两行以便分离口径）")

    # A1 只踩「额度超上限」：已退 150 > 实付 100，但售后单合计也是 150（金额对账通过）
    if exec_ok(f"""INSERT INTO oms_order(order_no,user_id,total_amount,pay_amount,refunded_amount,status,ship_time)
                   VALUES('E2E{TAG}R1',9000001,100.00,100.00,150.00,3,NOW());""", "超额单"):
        oid = num(db_scalar(f"SELECT id FROM oms_order WHERE order_no='E2E{TAG}R1' ORDER BY id DESC LIMIT 1"))
        Created["order"].append(oid)
        if exec_ok(f"""INSERT INTO oms_refund(refund_no,order_id,order_no,user_id,amount,reason,
                       order_status_before,apply_time,status)
                       VALUES('E2E{TAG}RF1',{oid},'E2E{TAG}R1',9000001,150.00,'一致性巡检造数',3,NOW(),1);""",
                   "超额单售后"):
            rid = num(db_scalar(f"SELECT id FROM oms_refund WHERE refund_no='E2E{TAG}RF1' ORDER BY id DESC LIMIT 1"))
            Created["refund"].append(rid)

    # A2 只踩「已退金额与售后合计不一致」：已退 50，但没有任何售后单
    if exec_ok(f"""INSERT INTO oms_order(order_no,user_id,total_amount,pay_amount,refunded_amount,status,ship_time)
                   VALUES('E2E{TAG}R2',9000002,100.00,100.00,50.00,3,NOW());""", "金额不平单"):
        Created["order"].append(num(db_scalar(
            f"SELECT id FROM oms_order WHERE order_no='E2E{TAG}R2' ORDER BY id DESC LIMIT 1")))

    # A3 只踩「同订单多张进行中售后」：两张 status=0、金额都为 0（换货恒 0 也合法），合计等于已退 0
    if exec_ok(f"""INSERT INTO oms_order(order_no,user_id,total_amount,pay_amount,refunded_amount,status,ship_time)
                   VALUES('E2E{TAG}R3',9000003,0.00,0.00,0.00,3,NOW());""", "重复售后单"):
        oid = num(db_scalar(f"SELECT id FROM oms_order WHERE order_no='E2E{TAG}R3' ORDER BY id DESC LIMIT 1"))
        Created["order"].append(oid)
        for seq in (1, 2):
            if exec_ok(f"""INSERT INTO oms_refund(refund_no,order_id,order_no,user_id,amount,reason,
                           order_status_before,apply_time,status,refund_type)
                           VALUES('E2E{TAG}RF3{seq}',{oid},'E2E{TAG}R3',9000003,0.00,'一致性巡检造数',3,NOW(),0,3);""",
                       f"重复售后第 {seq} 张"):
                Created["refund"].append(num(db_scalar(
                    f"SELECT id FROM oms_refund WHERE refund_no='E2E{TAG}RF3{seq}' ORDER BY id DESC LIMIT 1")))

    # B1 只踩「库存为负」：locked=-1 ≤ stock=5，不连带锁定超卖
    if exec_ok(f"""INSERT INTO pms_sku(spu_id,sku_no,name,price,stock,locked_stock)
                   VALUES(9000001,'E2E{TAG}SK1','E2E 负库存',1.00,5,-1);""", "负库存 SKU"):
        Created["sku"].append(num(db_scalar(
            f"SELECT id FROM pms_sku WHERE sku_no='E2E{TAG}SK1' ORDER BY id DESC LIMIT 1")))

    # B2 只踩「锁定量超过总库存」
    if exec_ok(f"""INSERT INTO pms_sku(spu_id,sku_no,name,price,stock,locked_stock)
                   VALUES(9000001,'E2E{TAG}SK2','E2E 超卖',1.00,10,20);""", "超卖 SKU"):
        Created["sku"].append(num(db_scalar(
            f"SELECT id FROM pms_sku WHERE sku_no='E2E{TAG}SK2' ORDER BY id DESC LIMIT 1")))

    # B3 只踩「盘点确认漏写流水」：status=3 且有差异、无 change_type=9 流水
    if exec_ok(f"""INSERT INTO pms_stocktake(stocktake_no,name,scope,status,item_count,counted_count)
                   VALUES('E2E{TAG}PC1','E2E 盘点',3,3,1,1);""", "盘点单"):
        sid = num(db_scalar(f"SELECT id FROM pms_stocktake WHERE stocktake_no='E2E{TAG}PC1' ORDER BY id DESC LIMIT 1"))
        Created["stocktake"].append(sid)
        if exec_ok(f"""INSERT INTO pms_stocktake_item(stocktake_id,sku_id,sku_no,sku_name,spu_name,
                       book_qty,counted_qty)
                       VALUES({sid},9000005,'E2E{TAG}SK1','E2E 负库存','E2E 商品',8,10);""", "盘点明细"):
            Created["stocktake_item"].append(num(db_scalar(
                f"SELECT id FROM pms_stocktake_item WHERE stocktake_id={sid} ORDER BY id DESC LIMIT 1")))

    # C1 只踩「积分余额与流水不一致」：有余额没流水
    if exec_ok(f"INSERT INTO ums_point_account(member_id,points) VALUES(9000001,100);", "积分不平"):
        Created["point"].append(num(db_scalar(
            "SELECT id FROM ums_point_account WHERE member_id=9000001 ORDER BY id DESC LIMIT 1")))

    # C2 只踩「冻结积分与待支付订单不一致」：锁 50，但该会员没有待支付单
    if exec_ok("INSERT INTO ums_point_account(member_id,points,locked_points) VALUES(9000002,0,50);",
               "冻结不平"):
        Created["point"].append(num(db_scalar(
            "SELECT id FROM ums_point_account WHERE member_id=9000002 ORDER BY id DESC LIMIT 1")))

    # C3 只踩「券发放计数与实际领取不一致」：issued=5，无人领取
    if exec_ok(f"""INSERT INTO mkt_coupon(name,type,total_count,issued_count,start_time,end_time)
                   VALUES('E2E{TAG}券',1,10,5,NOW() - INTERVAL 1 DAY,NOW() + INTERVAL 1 DAY);""", "券计数"):
        Created["coupon"].append(num(db_scalar(
            f"SELECT id FROM mkt_coupon WHERE name='E2E{TAG}券' ORDER BY id DESC LIMIT 1")))

    # D1 只踩「已发货缺发货时间」
    if exec_ok(f"""INSERT INTO oms_order(order_no,user_id,total_amount,pay_amount,status)
                   VALUES('E2E{TAG}R4',9000004,100.00,100.00,2);""", "缺发货时间单"):
        Created["order"].append(num(db_scalar(
            f"SELECT id FROM oms_order WHERE order_no='E2E{TAG}R4' ORDER BY id DESC LIMIT 1")))

    # D2 只踩「超时订单未关闭」：待支付且创建于 3 天前（判定线 60 分钟）
    if exec_ok(f"""INSERT INTO oms_order(order_no,user_id,total_amount,pay_amount,status,created_at)
                   VALUES('E2E{TAG}R5',9000005,100.00,100.00,0,NOW() - INTERVAL 3 DAY);""", "超时活单"):
        Created["order"].append(num(db_scalar(
            f"SELECT id FROM oms_order WHERE order_no='E2E{TAG}R5' ORDER BY id DESC LIMIT 1")))

    # D3 只踩「包裹累计发件超过明细件数」：明细 1 件，包裹发 5 件
    if exec_ok(f"""INSERT INTO oms_order(order_no,user_id,total_amount,pay_amount,status,ship_time)
                   VALUES('E2E{TAG}R6',9000006,100.00,100.00,2,NOW());""", "超发包裹单"):
        oid = num(db_scalar(f"SELECT id FROM oms_order WHERE order_no='E2E{TAG}R6' ORDER BY id DESC LIMIT 1"))
        Created["order"].append(oid)
        if exec_ok(f"""INSERT INTO oms_order_item(order_id,sku_id,spu_id,sku_name,sku_price,quantity,total_amount)
                       VALUES({oid},9000006,9000001,'E2E 明细',100.00,1,100.00);""", "超发明细"):
            iid = num(db_scalar(f"SELECT id FROM oms_order_item WHERE order_id={oid} ORDER BY id DESC LIMIT 1"))
            Created["item"].append(iid)
            if exec_ok(f"""INSERT INTO oms_order_package(order_id,order_no,package_no,seq,company,tracking_no,
                           item_count,ship_time,created_at,updated_at)
                           VALUES({oid},'E2E{TAG}R6','E2E{TAG}R6-P1',1,'SF','SF{TAG}',5,NOW(),NOW(),NOW());""",
                       "超发包裹"):
                pid = num(db_scalar(
                    f"SELECT id FROM oms_order_package WHERE package_no='E2E{TAG}R6-P1' ORDER BY id DESC LIMIT 1"))
                Created["package"].append(pid)
                if exec_ok(f"""INSERT INTO oms_order_package_item(package_id,order_id,order_item_id,sku_id,
                               quantity,created_at,updated_at)
                               VALUES({pid},{oid},{iid},9000006,5,NOW(),NOW());""", "超发包裹明细"):
                    Created["package_item"].append(num(db_scalar(
                        f"SELECT id FROM oms_order_package_item WHERE package_id={pid} ORDER BY id DESC LIMIT 1")))

    # E1 只踩「补货到货三数不平」：10 ≠ 8 + 1
    if exec_ok(f"INSERT INTO pms_replenish_order(replenish_no) VALUES('E2E{TAG}RP1');", "补货单"):
        rid = num(db_scalar(f"SELECT id FROM pms_replenish_order WHERE replenish_no='E2E{TAG}RP1' ORDER BY id DESC LIMIT 1"))
        Created["replenish"].append(rid)
        if exec_ok(f"""INSERT INTO pms_replenish_order_item(order_id,sku_id,sku_name,arrived_qty,received_qty,
                       rejected_qty)
                       VALUES({rid},9000006,'E2E 补货',10,8,1);""", "补货明细"):
            Created["replenish_item"].append(num(db_scalar(
                f"SELECT id FROM pms_replenish_order_item WHERE order_id={rid} ORDER BY id DESC LIMIT 1")))

    # F1 只踩「预付超额冲抵」：80 + 30 > 100
    if exec_ok(f"""INSERT INTO pms_prepayment(prepay_no,supplier_id,pay_date,amount,used_amount,refunded_amount)
                   VALUES('E2E{TAG}PP1',9000001,CURDATE(),100.00,80.00,30.00);""", "预付超额"):
        Created["prepay"].append(num(db_scalar(
            f"SELECT id FROM pms_prepayment WHERE prepay_no='E2E{TAG}PP1' ORDER BY id DESC LIMIT 1")))

    # G1 只踩「幂等占位卡死」：status=0 且创建于 2 小时前（判定线 60 分钟）
    if exec_ok(f"""INSERT INTO sys_idempotency(key_hash,idem_key,user_id,role,method,path,request_hash,
                   expire_at,status,created_at)
                   VALUES('E2E{TAG}H1','E2E{TAG}K1',1,'ADMIN','POST','/api/admin/e2e','x',
                   NOW() + INTERVAL 1 HOUR,0,NOW() - INTERVAL 2 HOUR);""", "卡死幂等"):
        Created["idem"].append(num(db_scalar(
            f"SELECT id FROM sys_idempotency WHERE idem_key='E2E{TAG}K1' ORDER BY id DESC LIMIT 1")))

    # 断言：15 项全部相对基线 +1
    pair, report = run_report()
    check("造数后全跑 200", pair[0] == 200, pair[0])
    check("造数后 failed=0（没有 SQL 报错）", num((report or {}).get("failed")) == 0,
          [i.get("code") + ":" + str(i.get("error"))
           for i in (report or {}).get("items") or [] if i.get("error")])
    for code in CODES:
        INFLICTED[code] = count_value(report, code)
        delta = None if INFLICTED[code] is None else INFLICTED[code] - BASE[code]
        check(f"造数后 {code} 相对基线 +1", delta == 1,
              f"基线 {BASE[code]} → 现在 {INFLICTED[code]}")
    check("造数后 15 项全部命中", num((report or {}).get("violated")) == 15,
          (report or {}).get("violated"))
    check("造数后 passed=0", num((report or {}).get("passed")) == 0, (report or {}).get("passed"))


def samples():
    pair, report = run_report()
    items = counts_of(report)
    lock = items.get("STOCK_LOCK_OVER") or {}
    rows = lock.get("samples") or []
    check("违规项带样本", len(rows) > 0, len(rows))
    check("样本最多 5 条", len(rows) <= 5, len(rows))
    check("样本行是对象", all(isinstance(row, dict) for row in rows), type(rows[0]) if rows else None)
    check("超卖样本带派生列 over_locked",
          rows and "over_locked" in rows[0], list(rows[0].keys()) if rows else None)
    check("样本按 id 倒序（本套造的行排在最前）",
          rows and str(rows[0].get("sku_no")) == f"E2E{TAG}SK2", rows and rows[0].get("sku_no"))
    check("样本件数为 5 件、超 10 件",
          rows and num(rows[0].get("locked_stock")) == 20 and num(rows[0].get("over_locked")) == 10,
          rows and {k: rows[0].get(k) for k in ("stock", "locked_stock", "over_locked")})

    refund_over = items.get("ORDER_REFUND_OVER") or {}
    check("超额样本带 overflow=50",
          (refund_over.get("samples") or [{}])[0].get("overflow") is not None and
          money((refund_over.get("samples") or [{}])[0].get("overflow")) == 50.0,
          (refund_over.get("samples") or [{}])[0].get("overflow"))

    stuck = items.get("IDEMPOTENCY_STUCK") or {}
    check("卡死幂等样本命中本套行",
          any(str(row.get("idem_key")) == f"E2E{TAG}K1" for row in stuck.get("samples") or []),
          [row.get("idem_key") for row in stuck.get("samples") or []])


def job_runs():
    pair, report = run_report()
    violated_now = num((report or {}).get("violated"))

    st, r = call("POST", "/api/admin/job-runs/CONSISTENCY_CHECK/run", token=ADMIN)
    result = data_of((st, r)) or {}
    check("手动执行一致性巡检 200", st == 200 and code_of((st, r)) == 0, msg_of((st, r)))
    check("任务编码与中文名", result.get("taskCode") == "CONSISTENCY_CHECK"
          and result.get("taskName") == "一致性巡检",
          {k: result.get(k) for k in ("taskCode", "taskName")})
    check("触发方式 2（手动）", num(result.get("triggerType")) == 2, result.get("triggerType"))
    check("执行结果 2（成功）", num(result.get("status")) == 2,
          {k: result.get(k) for k in ("status", "error")})
    check("影响数=违规项数", num(result.get("affectedCount")) == violated_now,
          f"{result.get('affectedCount')} vs {violated_now}")
    check("摘要说明发现异常项数", f"发现 {violated_now} 项异常" in str(result.get("detail")),
          result.get("detail"))

    st, r = call("GET", "/api/admin/job-runs/summary?days=7", token=ADMIN)
    cards = (data_of((st, r)) or {}).get("cards") or []
    codes = [card.get("taskCode") for card in cards]
    check("概览 5 张卡", len(cards) == 5, len(cards))
    check("概览第 5 张卡是一致性巡检", codes[-1:] == ["CONSISTENCY_CHECK"], codes)
    check("第 5 张卡中文名正确",
          (cards[-1] or {}).get("taskName") == "一致性巡检" if cards else False,
          (cards[-1] or {}).get("taskName") if cards else None)

    st, r = call("GET", "/api/admin/job-runs?taskCode=CONSISTENCY_CHECK&pageSize=5", token=ADMIN)
    records = (data_of((st, r)) or {}).get("records") or []
    check("流水能按任务编码查到本套执行",
          bool(records) and records[0].get("taskCode") == "CONSISTENCY_CHECK", len(records))
    check("流水带影响数", bool(records) and num(records[0].get("affectedCount")) == violated_now,
          records[0] if records else None)


def cleanup_and_verify():
    print("### 清场：删掉本套造的全部行")
    for pid in Created["package_item"]:
        exec_ok(f"DELETE FROM oms_order_package_item WHERE id={pid}", "包裹明细")
    for cid in Created["package"]:
        exec_ok(f"DELETE FROM oms_order_package WHERE id={cid}", "包裹")
    for iid in Created["item"]:
        exec_ok(f"DELETE FROM oms_order_item WHERE id={iid}", "订单明细")
    for rid in Created["refund"]:
        exec_ok(f"DELETE FROM oms_refund WHERE id={rid}", "售后单")
    for oid in Created["order"]:
        exec_ok(f"DELETE FROM oms_order WHERE id={oid}", "订单")
    for sid in Created["stocktake_item"]:
        exec_ok(f"DELETE FROM pms_stocktake_item WHERE id={sid}", "盘点明细")
    for sid in Created["stocktake"]:
        exec_ok(f"DELETE FROM pms_stocktake WHERE id={sid}", "盘点单")
    for sid in Created["sku"]:
        exec_ok(f"DELETE FROM pms_sku WHERE id={sid}", "SKU")
    for pid in Created["point"]:
        exec_ok(f"DELETE FROM ums_point_account WHERE id={pid}", "积分账户")
    for cid in Created["coupon"]:
        exec_ok(f"DELETE FROM mkt_coupon WHERE id={cid}", "券模板")
    for iid in Created["replenish_item"]:
        exec_ok(f"DELETE FROM pms_replenish_order_item WHERE id={iid}", "补货明细")
    for rid in Created["replenish"]:
        exec_ok(f"DELETE FROM pms_replenish_order WHERE id={rid}", "补货单")
    for pid in Created["prepay"]:
        exec_ok(f"DELETE FROM pms_prepayment WHERE id={pid}", "预付单")
    for iid in Created["idem"]:
        exec_ok(f"DELETE FROM sys_idempotency WHERE id={iid}", "幂等行")

    check("造数订单已删除",
          count_of("oms_order", f"order_no LIKE 'E2E{TAG}%'") == 0,
          count_of("oms_order", f"order_no LIKE 'E2E{TAG}%'"))
    check("造数 SKU 已删除",
          count_of("pms_sku", f"sku_no LIKE 'E2E{TAG}%'") == 0,
          count_of("pms_sku", f"sku_no LIKE 'E2E{TAG}%'"))
    check("造数售后单已删除",
          count_of("oms_refund", f"refund_no LIKE 'E2E{TAG}%'") == 0,
          count_of("oms_refund", f"refund_no LIKE 'E2E{TAG}%'"))

    pair, report = run_report()
    check("恢复后全跑 200", pair[0] == 200, pair[0])
    check("恢复后 failed=0", num((report or {}).get("failed")) == 0,
          [i.get("code") + ":" + str(i.get("error"))
           for i in (report or {}).get("items") or [] if i.get("error")])
    for code in CODES:
        now = count_value(report, code)
        check(f"恢复后 {code} 回基线", now == BASE[code], f"基线 {BASE[code]} → 现在 {now}")
    check("恢复后与基线违规项集合相同",
          {c for c in CODES if count_value(report, c)} == {c for c in CODES if BASE[c]},
          {c: count_value(report, c) for c in CODES if count_value(report, c)})

    st, r = call("POST", "/api/admin/job-runs/CONSISTENCY_CHECK/run", token=ADMIN)
    result = data_of((st, r)) or {}
    check("恢复后手动执行影响数=基线违规项数",
          num(result.get("affectedCount")) == len({c for c in CODES if BASE[c]}),
          f"{result.get('affectedCount')} vs {len({c for c in CODES if BASE[c]})}")
    if not any(BASE.values()):
        check("干净基线下摘要为「15 项全部通过」",
              str(result.get("detail")) == "15 项全部通过", result.get("detail"))


# ---------- 收尾 ----------
def finish():
    passed = sum(1 for ok in RESULTS if ok)
    total = len(RESULTS)
    print(f"\n===== 第 66 套 一致性巡检：{passed}/{total} 通过 =====")
    return 0 if passed == total else 1


if __name__ == "__main__":
    sys.exit(main())
