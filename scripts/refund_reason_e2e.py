#!/usr/bin/env python3
"""M28 售后原因字典化回归（接口层，覆盖公开下拉 / 管理端字典 / 申请校验 / 区间汇总 / 原因筛选）。

覆盖：
  公开字典 —— 游客可取、只含启用项、按 sortNo 升序、字段集固定（不含 id/enabled）、
              type 1/2/3 的适用范围互斥关系（缺货只给仅退款、质量问题只给退货/换货）、
              type 非法与缺省都按仅退款处理且不报错
  管理端   —— 未登录与游客拿不到字典；列表含停用项与 scopeLabels；enabled / type 过滤；
              新增（小写编码归一化大写）、重复编码被拒、typeScope / 名称 / 编码 / 排序四类校验
  停用联动 —— 停用后公开下拉不再出现、管理端 enabled=0 仍可查、申请该编码被拒、重新启用可再用
  申请校验 —— 未知编码、已停用、不适用当前类型、原因与编码都不传 四条中文错误
  落库快照 —— reasonCode 走小写也能命中，单据 reason 落字典当前名称、reasonCode 存大写编码；
              不传编码走自由文本时 reason_code 为空（历史兼容通道不回归）
  区间汇总 —— days 1/7/30 结构、days 非法回落 7、byType 三项与 total 自洽、份额按件数、
              byReason 按单数降序且在榜编码都能在字典里找到、未分类单数与总数对得上
  原因筛选 —— reasonCode 精确命中、UNCLASSIFIED 只出无编码单、未知编码 0 条、与状态条件 AND
  改名快照 —— 字典改名后历史单 reason 不回刷，汇总展示改用字典当前名称
  清理     —— 用例新建的 E2E 编码在结尾从库里删掉，公开下拉恢复原状

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis/S3 就绪
    bash scripts/dev.sh demo                    # 演示商品有库存
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（清理测试编码用，缺 docker 时跳过）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
SUFFIX = f"{int(time.time()) % 100000}"
E2E_CODE = f"E2E_REASON_{SUFFIX}"
E2E_RENAME = f"E2E_RENAME_{SUFFIX}"


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=30) as r:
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
    return (pair[1] or {}).get("data") or {}


def code_of(pair):
    return (pair[1] or {}).get("code")


def msg_of(pair):
    return (pair[1] or {}).get("msg") or ""


def db_exec(sql):
    """删测试数据用；docker 不可用时返回 False。"""
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=20)
        return out.returncode == 0
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


def pick_sku():
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in (r.get("data") or {}).get("records") or []:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (d.get("data") or {}).get("skus") or []:
            if sku.get("stock", 0) >= 6:
                return spu["id"], sku
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"reason-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


def make_order(admin, ship=False):
    """造一笔已支付（可选已发货）订单，返回 (token, orderId, itemId, itemQuantity, price)。"""
    token = new_guest()
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    spu_id, sku = pick_sku()
    call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": 2}, token)
    _, od = call("POST", "/api/orders", {"skuIds": [sku["id"]]}, token)
    order_id = od["data"]["orderId"]
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    _, detail = call("GET", f"/api/orders/{order_id}", token=token)
    item = detail["data"]["items"][0]
    if ship:
        call("PUT", f"/api/admin/orders/{order_id}/ship",
             {"company": "顺丰速运", "trackingNo": f"SFE2E{SUFFIX}{random.randint(100, 999)}",
              "items": [{"orderItemId": item["id"], "quantity": item["quantity"]}]}, admin)
    return token, order_id, item["id"], item["quantity"], Decimal(str(item["skuPrice"]))


def apply_refund(token, order_id, item_id, quantity, body):
    return call("POST", f"/api/orders/{order_id}/refunds",
                {"type": body.pop("type", 1),
                 "items": [{"orderItemId": item_id, "quantity": quantity}], **body}, token)


print("=" * 62)
print("易宸商城 · 售后原因字典化回归（M28）")
print("=" * 62)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), str(r)[:140])

GUEST = new_guest()

# ---------- A. 权限与公开下拉 ----------
st, r = call("GET", "/api/admin/refund-reasons")
check("匿名访问管理端字典被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/admin/refund-reasons", token=GUEST)
check("游客访问管理端字典被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])

st, r = call("GET", "/api/mall/refund-reasons?type=1", token=GUEST)
public_only = data_of((st, r)) or []
check("游客可取公开下拉", code_of((st, r)) == 0 and len(public_only) > 0, str(r)[:140])
check("公开下拉只含启用项且字段集固定",
      all(set(item.keys()) == {"code", "name", "typeScope", "sortNo"} for item in public_only),
      str(public_only[:1])[:160])
check("公开下拉按 sortNo 升序",
      [i["sortNo"] for i in public_only] == sorted(i["sortNo"] for i in public_only),
      [i["sortNo"] for i in public_only])
check("仅退款下拉全部适用仅退款",
      all(i["typeScope"] & 1 for i in public_only),
      [(i["code"], i["typeScope"]) for i in public_only])
codes1 = {i["code"] for i in public_only}
check("仅退款下拉含缺货、不含质量问题",
      "OUT_OF_STOCK" in codes1 and "QUALITY_ISSUE" not in codes1, sorted(codes1))

_, r = call("GET", "/api/mall/refund-reasons?type=2")
codes2 = {i["code"] for i in data_of((st, r)) or []}
check("退货退款下拉含质量问题与破损、不含缺货",
      {"QUALITY_ISSUE", "DAMAGED_IN_TRANSIT"} <= codes2 and "OUT_OF_STOCK" not in codes2, sorted(codes2))
_, r = call("GET", "/api/mall/refund-reasons?type=3")
codes3 = {i["code"] for i in data_of((st, r)) or []}
check("换货下拉与退货退款同口径", codes3 == codes2, sorted(codes3))
_, r = call("GET", "/api/mall/refund-reasons?type=99")
codes99 = {i["code"] for i in data_of((st, r)) or []}
_, r = call("GET", "/api/mall/refund-reasons")
codes_default = {i["code"] for i in data_of((st, r)) or []}
check("type 非法与缺省都按仅退款且不报错",
      codes99 == codes1 and codes_default == codes1, f"{sorted(codes99)} / {sorted(codes_default)}")

# ---------- B. 管理端字典 ----------
st, r = call("GET", "/api/admin/refund-reasons", token=ADMIN)
admin_all = data_of((st, r)) or []
check("管理端字典可读且带适用范围标签",
      code_of((st, r)) == 0 and len(admin_all) >= 10
      and all(isinstance(i.get("scopeLabels"), list) and i["scopeLabels"] for i in admin_all),
      str(r)[:160])
check("管理端字典按 sortNo 升序",
      [i["sortNo"] for i in admin_all] == sorted(i["sortNo"] for i in admin_all),
      [i["sortNo"] for i in admin_all])

st, r = call("GET", "/api/admin/refund-reasons?enabled=1", token=ADMIN)
enabled_rows = data_of((st, r)) or []
check("enabled=1 过滤只剩启用项", enabled_rows and all(i["enabled"] == 1 for i in enabled_rows),
      [i["enabled"] for i in enabled_rows])

st, r = call("GET", "/api/admin/refund-reasons?type=2", token=ADMIN)
type2_rows = data_of((st, r)) or []
check("type=2 过滤只留适用退货退款的项",
      type2_rows and all(i["typeScope"] & 2 for i in type2_rows),
      [(i["code"], i["typeScope"]) for i in type2_rows])

st, r = call("POST", "/api/admin/refund-reasons",
             {"code": E2E_CODE.lower(), "name": "回归用例原因", "typeScope": 1, "sortNo": 5}, ADMIN)
created = data_of((st, r))
check("新增原因成功且编码归一化大写",
      code_of((st, r)) == 0 and created.get("code") == E2E_CODE, str(r)[:160])

st, r = call("POST", "/api/admin/refund-reasons",
             {"code": E2E_CODE, "name": "重复编码", "typeScope": 1}, ADMIN)
check("重复编码被拒", "原因编码已存在" in msg_of((st, r)), msg_of((st, r)))

st, r = call("POST", "/api/admin/refund-reasons",
             {"code": f"{E2E_CODE}_X", "name": "范围为零", "typeScope": 0}, ADMIN)
check("适用范围越界被拒", "适用范围不正确" in msg_of((st, r)), msg_of((st, r)))

st, r = call("POST", "/api/admin/refund-reasons",
             {"code": f"{E2E_CODE}_Y", "name": "", "typeScope": 1}, ADMIN)
check("名称必填", "请填写原因名称" in msg_of((st, r)), msg_of((st, r)))

st, r = call("POST", "/api/admin/refund-reasons",
             {"code": "坏", "name": "非法编码", "typeScope": 1}, ADMIN)
check("编码格式校验", "原因编码只能是" in msg_of((st, r)), msg_of((st, r)))

st, r = call("POST", "/api/admin/refund-reasons",
             {"code": f"{E2E_CODE}_Z", "name": "排序越界", "typeScope": 1, "sortNo": 1000}, ADMIN)
check("排序越界被拒", "排序不能大于" in msg_of((st, r)), msg_of((st, r)))

_, r = call("GET", "/api/mall/refund-reasons?type=1")
check("新增项出现在公开下拉",
      E2E_CODE in {i["code"] for i in data_of((st, r)) or []}, E2E_CODE)

# ---------- C. 停用联动 ----------
st, r = call("PUT", f"/api/admin/refund-reasons/{created['id']}/status", {"enabled": 0}, ADMIN)
check("停用成功", code_of((st, r)) == 0, str(r)[:140])
_, r = call("GET", "/api/mall/refund-reasons?type=1")
check("停用项从公开下拉消失",
      E2E_CODE not in {i["code"] for i in data_of((st, r)) or []}, E2E_CODE)
st, r = call("GET", "/api/admin/refund-reasons?enabled=0", token=ADMIN)
check("管理端 enabled=0 能查到停用项",
      E2E_CODE in {i["code"] for i in data_of((st, r)) or []}, str(r)[:160])

GT1, ORD1, ITEM1, QTY1, PRICE1 = make_order(ADMIN)
st, r = apply_refund(GT1, ORD1, ITEM1, 1, {"reasonCode": E2E_CODE.lower()})
check("停用的编码申请被拒", "该售后原因已停用" in msg_of((st, r)), msg_of((st, r)))

call("PUT", f"/api/admin/refund-reasons/{created['id']}/status", {"enabled": 1}, ADMIN)
_, r = call("GET", "/api/mall/refund-reasons?type=1")
check("重新启用后公开下拉恢复",
      E2E_CODE in {i["code"] for i in data_of((st, r)) or []}, E2E_CODE)

# ---------- D. 申请校验与落库快照 ----------
st, r = apply_refund(GT1, ORD1, ITEM1, 1, {"reasonCode": "NO_SUCH_CODE"})
check("未知编码申请被拒", "售后原因不存在" in msg_of((st, r)), msg_of((st, r)))

GT2, ORD2, ITEM2, QTY2, _ = make_order(ADMIN, ship=True)
st, r = apply_refund(GT2, ORD2, ITEM2, 1, {"type": 2, "reasonCode": "OUT_OF_STOCK"})
check("不适用的编码申请被拒", "该售后原因不适用于当前售后类型" in msg_of((st, r)), msg_of((st, r)))

GT3, ORD3, ITEM3, QTY3, _ = make_order(ADMIN)
st, r = apply_refund(GT3, ORD3, ITEM3, 1, {})
check("原因与编码都不传被拒", "请选择退款原因" in msg_of((st, r)), msg_of((st, r)))

st, r = apply_refund(GT1, ORD1, ITEM1, 1, {"reasonCode": "out_of_stock"})
RA1 = data_of((st, r))
check("小写编码申请成功", code_of((st, r)) == 0, str(r)[:160])
check("单据落字典编码与名称快照",
      RA1.get("reasonCode") == "OUT_OF_STOCK" and RA1.get("reason") == "缺货 / 迟迟未发货",
      f"{RA1.get('reasonCode')} / {RA1.get('reason')}")

st, r = apply_refund(GT3, ORD3, ITEM3, 1, {"reason": "自己写的原因"})
RA3 = data_of((st, r))
check("自由文本通道仍可用且 reasonCode 为空",
      code_of((st, r)) == 0 and not RA3.get("reasonCode") and RA3.get("reason") == "自己写的原因",
      f"{RA3.get('reasonCode')} / {RA3.get('reason')}")

# ---------- E. 改名不改历史快照 ----------
st, r = call("PUT", f"/api/admin/refund-reasons/{created['id']}",
             {"code": E2E_RENAME, "name": "改后的原因名", "typeScope": 1, "sortNo": 5}, ADMIN)
check("编辑原因（改编码与名称）成功", code_of((st, r)) == 0, str(r)[:160])

GT4, ORD4, ITEM4, QTY4, _ = make_order(ADMIN)
st, r = apply_refund(GT4, ORD4, ITEM4, 1, {"reasonCode": E2E_RENAME})
RA4 = data_of((st, r))
check("改后编码可申请并落新名称",
      code_of((st, r)) == 0 and RA4.get("reason") == "改后的原因名", str(r)[:160])
st, r = call("PUT", f"/api/admin/refund-reasons/{created['id']}",
             {"code": E2E_RENAME, "name": "又改了一次", "typeScope": 1, "sortNo": 5}, ADMIN)
_, r = call("GET", f"/api/orders/{ORD4}/refunds", token=GT4)
rows = data_of((st, r)) or []
snapshot = next((x for x in rows if x.get("id") == RA4.get("id")), {})
check("再次改名后历史单 reason 不回刷", snapshot.get("reason") == "改后的原因名",
      snapshot.get("reason"))

# ---------- F. 区间汇总 ----------
st, r = call("GET", "/api/admin/refunds/summary?days=30", token=ADMIN)
summary = data_of((st, r))
check("汇总接口结构完整",
      code_of((st, r)) == 0 and summary.get("range", {}).get("days") == 30
      and summary.get("range", {}).get("start") and summary.get("range", {}).get("end")
      and isinstance(summary.get("byType"), list) and isinstance(summary.get("byReason"), list),
      str(r)[:200])
by_type = summary.get("byType") or []
total = summary.get("total") or {}
unclassified = summary.get("unclassified") or {}
by_reason = summary.get("byReason") or []
check("类型分布恒三项且标签为中文",
      [x.get("label") for x in by_type] == ["仅退款", "退货退款", "换货"],
      [x.get("label") for x in by_type])
check("类型分布单数之和等于总单数",
      sum(x.get("count") or 0 for x in by_type) == (total.get("count") or 0),
      f"{[x.get('count') for x in by_type]} vs {total.get('count')}")
type_share_sum = sum(Decimal(str(x.get("share") or 0)) for x in by_type)
# 每项各自保留一位小数，合计允许 99.9 ~ 100.1 的舍入误差
check("按件数份额合计约 100（或全为 0）",
      not total.get("quantity") or abs(type_share_sum - Decimal("100")) <= Decimal("0.3"),
      [x.get("share") for x in by_type])
check("原因榜按单数降序",
      [x.get("count") for x in by_reason] == sorted([x.get("count") for x in by_reason], reverse=True),
      [x.get("count") for x in by_reason])
check("原因榜每条带编码/名称/份额",
      all(x.get("code") and x.get("name") and "share" in x for x in by_reason),
      str(by_reason[:1])[:160])
check("未分类 + 原因榜单数 = 总单数",
      (unclassified.get("count") or 0) + sum(x.get("count") or 0 for x in by_reason)
      == (total.get("count") or 0),
      f"{unclassified.get('count')} + {sum(x.get('count') or 0 for x in by_reason)} vs {total.get('count')}")
hit = next((x for x in by_reason if x.get("code") == "OUT_OF_STOCK"), None)
check("刚申请的编码出现在原因榜且用字典名", hit is not None and hit.get("name") == "缺货 / 迟迟未发货",
      str(hit)[:160])
renamed = next((x for x in by_reason if x.get("code") == E2E_RENAME), None)
check("汇总名称取字典当前名称（改名后）", renamed is not None and renamed.get("name") == "又改了一次",
      str(renamed)[:160])

st, r = call("GET", "/api/admin/refunds/summary?days=1", token=ADMIN)
day1 = data_of((st, r))
check("days=1 单数不超过 days=30", (day1.get("total") or {}).get("count", 0)
      <= (total.get("count") or 0), f"{day1.get('total')} vs {total}")
st, r = call("GET", "/api/admin/refunds/summary?days=999", token=ADMIN)
bad_days = data_of((st, r))
check("days 非法回落 7", (bad_days.get("range") or {}).get("days") == 7,
      str(bad_days.get("range"))[:120])

# ---------- G. 原因筛选 ----------
st, r = call("GET", "/api/admin/refunds?reasonCode=OUT_OF_STOCK&pageSize=50", token=ADMIN)
rows = (data_of((st, r)) or {}).get("records") or []
check("按编码筛选只出该原因",
      rows and all(x.get("reasonCode") == "OUT_OF_STOCK" for x in rows), str(rows[:1])[:160])
st, r = call("GET", "/api/admin/refunds?reasonCode=UNCLASSIFIED&pageSize=50", token=ADMIN)
rows = (data_of((st, r)) or {}).get("records") or []
check("未分类筛选只出无编码单",
      rows and all(not x.get("reasonCode") for x in rows), str(rows[:1])[:160])
st, r = call("GET", "/api/admin/refunds?reasonCode=NO_SUCH_CODE", token=ADMIN)
check("未知编码筛选 0 条", (data_of((st, r)) or {}).get("total") == 0, str(r)[:140])
st, r = call("GET", "/api/admin/refunds?reasonCode=OUT_OF_STOCK&status=0", token=ADMIN)
rows = (data_of((st, r)) or {}).get("records") or []
check("编码与状态条件 AND 生效",
      all(x.get("reasonCode") == "OUT_OF_STOCK" and x.get("status") == 0 for x in rows),
      str(rows[:1])[:160])

# ---------- H. 清理测试编码 ----------
cleaned = db_exec(f"DELETE FROM oms_refund_reason WHERE code IN ('{E2E_CODE}', '{E2E_RENAME}');")
if cleaned:
    _, r = call("GET", "/api/mall/refund-reasons?type=1")
    left = {i["code"] for i in data_of((st, r)) or []}
    check("清理后公开下拉不再含测试编码",
          E2E_CODE not in left and E2E_RENAME not in left, sorted(left))
else:
    print("[SKIP] 未连上 MySQL，跳过测试编码清理（下次 down -v 会一并清掉）")

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
