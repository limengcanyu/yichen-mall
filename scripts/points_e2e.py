#!/usr/bin/env python3
"""M32 会员等级与积分回归（接口层，覆盖等级维护 / 公开列表 / 账户 / 试算上限 / 冻结释放 / 支付结算 / 退款回滚 / 三端一致）。

覆盖：
  权限   —— 会员/游客/匿名访问积分与等级管理接口的边界
  等级   —— 四档种子、新建/编辑/启停、门槛重复与倍率越界、编码规范化、公开列表只出启用
  账户   —— 余额/冻结/可用/成长/等级/下一档进度、流水分页与类型文案
  试算   —— maxPoints 取「base−0.01」与可用积分的较小值并按 rate 取整、非整数倍收敛
  冻结   —— 下单只冻结不写流水、超可用收敛、取消释放、冻结期重复使用收敛
  结算   —— 支付扣减 + 按等级倍率发放 + 成长值累加 + 订单 earned_points 快照
  退款   —— 整单退款退回 points_used 并扣回 earned_points，部分退款不动积分
  一致   —— estimate 与下单实付一致、买家与管理端订单积分字段一致、会员详情与积分接口一致

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo
    export YICHEN_ADMIN_PASSWORD=...（初始管理员密码，不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库校验用，缺 docker 时自动跳过）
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
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
_PHONE_SEQ = 0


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
    return (pair[1] or {}).get("data")


def code_of(pair):
    return (pair[1] or {}).get("code")


def msg_of(pair):
    return (pair[1] or {}).get("msg") or ""


def db_query(sql):
    """直连容器 MySQL 查一行；docker 不可用时返回 None。"""
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-N", "-e", sql],
            capture_output=True, text=True, timeout=20,
        )
    except (FileNotFoundError, subprocess.SubprocessError):
        return None
    if out.returncode != 0:
        return None
    return out.stdout.strip()


def db_exec(sql):
    return db_query(sql) is not None


def D(v):
    return Decimal(str(v if v is not None else "0"))


def pick_skus(count):
    """挑有货的 SKU：回归多次跑会把前面的商品买空，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = []
    for spu in (r.get("data") or {}).get("records", []):
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (d.get("data") or {}).get("skus", []):
            if sku.get("stock", 0) >= 6:
                picked.append((spu["id"], sku))
                break
    # 按价格从高到低挑：积分抵扣上限按商品额算，便宜商品会让「5000 分」被上限收敛
    picked.sort(key=lambda row: D(row[1].get("price")), reverse=True)
    if len(picked) >= count:
        return picked[:count]
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"points-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return (data_of((0, r)) or {}).get("token")


def new_member(prefix):
    """手机号用 TAG 末 6 位 + 2 位自增序号，避免同脚本内撞号（见 sign_in_e2e 说明）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc123456", "nickname": f"积分{prefix}"})
    data = data_of((0, r)) or {}
    return phone, data.get("accessToken"), (data.get("member") or {}).get("id")


def seed_account(member_id, points, growth=0, with_log=True):
    """直接造积分余额：e2e 没有管理端充值接口，按 M24 直插数据的既有做法。"""
    db_exec(f"INSERT INTO ums_point_account (member_id, points, locked_points, growth) "
            f"VALUES ({member_id}, {points}, 0, {growth}) "
            f"ON DUPLICATE KEY UPDATE points={points}, locked_points=0, growth={growth}")
    if with_log and points > 0:
        db_exec(f"INSERT INTO ums_point_log (member_id, type, points, balance_after, remark) "
                f"VALUES ({member_id}, 1, {points}, {points}, 'E2E 预置积分')")


def points_of(token):
    return data_of(call("GET", "/api/member/points", token=token)) or {}


def logs_of(token, type_=None, page=1, size=20):
    path = f"/api/member/points/logs?pageNo={page}&pageSize={size}"
    if type_:
        path += f"&type={type_}"
    return data_of(call("GET", path, token=token)) or {}


def ensure_cart(token, skus, quantity=1):
    """把购物车里这些 SKU 的数量定死：试算与下单都按购物车数量算，残留数量会让金额漂移。"""
    for sku in skus:
        call("POST", "/api/cart/items", {"skuId": sku, "quantity": quantity}, token)
        call("PUT", "/api/cart/items", {"skuId": sku, "quantity": quantity}, token)


def estimate(token, skus, points_used=None):
    # 试算要求 SKU 在购物车里（与 H5 结算页一致），先补齐再算
    ensure_cart(token, skus)
    body = {"skuIds": skus}
    if points_used is not None:
        body["pointsUsed"] = points_used
    return call("POST", "/api/orders/estimate", body, token)


def create_order(token, skus, points_used=None, quantity=1):
    ensure_cart(token, skus, quantity)
    body = {"skuIds": skus, "receiverName": "积分回归", "receiverPhone": "13900000000",
            "receiverAddress": "浙江省杭州市余杭区积分路 32 号"}
    if points_used is not None:
        body["pointsUsed"] = points_used
    return call("POST", "/api/orders", body, token)


def paid_order(token, skus, points_used=None):
    st, r = create_order(token, skus, points_used)
    order_id = (data_of((st, r)) or {}).get("orderId")
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id, r


def order_of(token, order_id):
    return data_of(call("GET", f"/api/orders/{order_id}", token=token)) or {}


def admin_order(order_id):
    return data_of(call("GET", f"/api/admin/orders/{order_id}", token=ADMIN)) or {}


def refund_whole(token, order_id):
    items = [{"orderItemId": it["id"], "quantity": it["quantity"]}
             for it in order_of(token, order_id).get("items", [])]
    st, r = call("POST", f"/api/orders/{order_id}/refunds",
                 {"type": 1, "items": items, "reasonCode": "NO_LONGER_NEEDED"}, token)
    refund = data_of((st, r)) or {}
    if refund.get("id"):
        call("POST", f"/api/admin/refunds/{refund['id']}/approve", token=ADMIN)
    return refund


print("=" * 60)
print("易宸商城 · 会员等级与积分回归（M32）")
print("=" * 60)

# ---------- 0. 身份与基础数据 ----------
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, r)) or {}).get("accessToken")
check("管理员登录成功", bool(ADMIN), str(r)[:140])

GUEST = new_guest()
check("游客令牌签发", bool(GUEST))

PHONE_A, MEM_A, ID_A = new_member("A")
PHONE_L, MEM_L, ID_L = new_member("L")
check("两个测试会员注册成功", bool(MEM_A) and bool(MEM_L) and ID_A and ID_L)

seed_account(ID_A, 5000)
seed_account(ID_L, 0, growth=980)
(SKU1_SPU, SKU1), (SKU2_SPU, SKU2), (SKU3_SPU, SKU3) = pick_skus(3)
print(f"    商品：SKU {SKU1['id']}={SKU1['price']} / {SKU2['id']}={SKU2['price']} / {SKU3['id']}={SKU3['price']}")

# ---------- A. 权限边界 ----------
st, r = call("GET", "/api/member/points")
check("匿名访问我的积分被拒", code_of((st, r)) not in (0, None) or st in (401, 403), str(r)[:140])
st, r = call("GET", "/api/member/points", token=GUEST)
check("游客访问我的积分被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/admin/member-levels")
check("匿名访问等级管理被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/admin/member-levels", token=MEM_A)
check("会员访问等级管理被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])

# ---------- B. 公开等级列表 ----------
st, r = call("GET", "/api/mall/member-levels")
levels = data_of((st, r)) or []
check("公开等级列表成功且至少 4 档", code_of((st, r)) == 0 and len(levels) >= 4, str(r)[:140])
mins = [int(lv.get("growthMin") or 0) for lv in levels]
check("公开列表按成长门槛升序", mins == sorted(mins), mins)
check("公开条目字段齐全", all(
    {"code", "name", "growthMin", "pointRate", "text"} <= set(lv.keys()) for lv in levels), levels[:2])
check("公开列表只出启用档", all(lv.get("enabled", 1) in (None, 1) for lv in levels))
st, r = call("GET", "/api/mall/member-levels?x=1")
check("公开列表匿名可读（无需令牌）", code_of((st, r)) == 0, str(r)[:140])

# ---------- C. 等级维护 ----------
st, r = call("GET", "/api/admin/member-levels", token=ADMIN)
admin_levels = data_of((st, r)) or []
check("管理端列出四档种子", len([lv for lv in admin_levels if lv.get("code") in
                                    ("NORMAL", "SILVER", "GOLD", "DIAMOND")]) == 4, len(admin_levels))

TMP_CODE = f"PTS{TAG}"
st, r = call("POST", "/api/admin/member-levels",
             {"code": TMP_CODE.lower(), "name": "回归临时档", "growthMin": 777777,
              "pointRate": 1.1, "sortNo": 90}, ADMIN)
TMP_ID = data_of((st, r))
check("新建临时等级成功且编码转大写", code_of((st, r)) == 0 and TMP_ID, str(r)[:140])
st, r = call("GET", "/api/admin/member-levels", token=ADMIN)
created = [lv for lv in (data_of((st, r)) or []) if lv.get("id") == TMP_ID]
check("新建档编码落库为大写", bool(created) and created[0]["code"] == TMP_CODE, created)

st, r = call("POST", "/api/admin/member-levels",
             {"code": f"X{TAG}", "name": "撞车档", "growthMin": 1000, "pointRate": 1.0}, ADMIN)
check("成长门槛与现有档重复被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/admin/member-levels",
             {"code": f"N{TAG}", "name": "负门槛", "growthMin": -1, "pointRate": 1.0}, ADMIN)
check("负成长门槛被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/admin/member-levels",
             {"code": f"R{TAG}", "name": "倍率零", "growthMin": 888888, "pointRate": 0}, ADMIN)
check("倍率 0 被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/admin/member-levels",
             {"code": f"B{TAG}", "name": "倍率超限", "growthMin": 888889, "pointRate": 11}, ADMIN)
check("倍率超过 10 被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/admin/member-levels",
             {"code": "中文编码", "name": "非法编码", "growthMin": 888890, "pointRate": 1.0}, ADMIN)
check("非法编码被拒", code_of((st, r)) not in (0, None), str(r)[:140])

st, r = call("PUT", f"/api/admin/member-levels/{TMP_ID}",
             {"code": TMP_CODE, "name": "回归临时档改", "growthMin": 777777,
              "pointRate": 1.3, "sortNo": 91}, ADMIN)
st2, r2 = call("GET", "/api/admin/member-levels", token=ADMIN)
edited = [lv for lv in (data_of((st2, r2)) or []) if lv.get("id") == TMP_ID]
check("编辑名称与倍率生效", code_of((st, r)) == 0 and edited and edited[0]["name"] == "回归临时档改"
      and D(edited[0]["pointRate"]) == D("1.30"), edited)

st, r = call("PUT", f"/api/admin/member-levels/{TMP_ID}/status", {"enabled": 0}, ADMIN)
check("停用临时等级成功", code_of((st, r)) == 0, str(r)[:140])
_, r = call("GET", "/api/mall/member-levels")
check("停用档不出现在公开列表", all(lv.get("code") != TMP_CODE for lv in (data_of((0, r)) or [])))
st, r = call("PUT", f"/api/admin/member-levels/{TMP_ID}/status", {"enabled": 1}, ADMIN)
_, r = call("GET", "/api/mall/member-levels")
check("重新启用后回到公开列表", any(lv.get("code") == TMP_CODE for lv in (data_of((0, r)) or [])))
clean = db_exec(f"DELETE FROM ums_member_level WHERE id={TMP_ID}")
check("清理临时等级", clean, TMP_ID)

# ---------- D. 会员列表与详情 ----------
st, r = call("GET", f"/api/admin/members?keyword={PHONE_A}&page=1&size=10", token=ADMIN)
rows = (data_of((st, r)) or {}).get("records") or []
row_a = next((x for x in rows if x.get("phone") == PHONE_A), None)
check("会员列表按手机号命中", bool(row_a), str(r)[:160])
check("列表行带等级/成长值/积分", bool(row_a) and row_a.get("levelName")
      and row_a.get("growth") is not None and row_a.get("points") is not None, row_a)

st, r = call("GET", "/api/admin/members?levelCode=NOPE", token=ADMIN)
check("按不存在的等级筛选被拒", code_of((st, r)) not in (0, None), str(r)[:140])

st, r = call("GET", f"/api/admin/members/{ID_A}", token=ADMIN)
detail = data_of((st, r)) or {}
check("会员详情返回资料/积分/流水三段",
      {"profile", "points", "logs"} <= set(detail.keys()), list(detail.keys()))
check("详情可用积分 = 余额 − 冻结",
      int(detail["points"]["availablePoints"]) == int(detail["points"]["points"]) - int(detail["points"]["lockedPoints"]),
      detail.get("points"))

# ---------- E. 账户初始态 ----------
view_a = points_of(MEM_A)
check("预置后余额 5000、冻结 0、可用 5000",
      int(view_a.get("points")) == 5000 and int(view_a.get("lockedPoints")) == 0
      and int(view_a.get("availablePoints")) == 5000, view_a)
check("默认普通会员、倍率 1.00、开关开启",
      view_a.get("levelCode") == "NORMAL" and D(view_a.get("pointRate")) == D("1.00")
      and view_a.get("enabled") is True, view_a)
logs_a = logs_of(MEM_A)
check("流水含预置获取记录且类型文案可读",
      int(logs_a.get("total") or 0) >= 1 and (logs_a.get("records") or [{}])[0].get("typeText"), logs_a.get("total"))
check("下一档为银卡、缺口 1000",
      view_a.get("nextLevelCode") == "SILVER" and int(view_a.get("growthGap")) == 1000, view_a)

# ---------- F. 试算上限 ----------
est0 = data_of(estimate(MEM_A, [SKU1["id"]])) or {}
check("不带积分试算 pointsUsed=0、maxPoints>0",
      int(est0.get("pointsUsed") or 0) == 0 and D(est0.get("pointsAmount")) == 0
      and int(est0.get("maxPoints") or 0) > 0, est0)
point_base = D(est0.get("totalAmount")) - D(est0.get("promotionAmount")) - D(est0.get("couponAmount"))

est1 = data_of(estimate(MEM_A, [SKU1["id"]], 5000)) or {}
check("带 5000 分试算：抵扣 ¥50",
      int(est1.get("pointsUsed") or 0) == 5000 and D(est1.get("pointsAmount")) == D("50.00"), est1)
check("试算实付 = 商品额 − 满减 − 券 − 积分 + 运费",
      D(est1.get("payAmount")) == (D(est1["totalAmount"]) - D(est1.get("promotionAmount") or 0)
                                   - D(est1.get("couponAmount") or 0) - D(est1["pointsAmount"])
                                   + D(est1.get("freightAmount") or 0)), est1)
est2 = data_of(estimate(MEM_A, [SKU1["id"]], 5050)) or {}
check("非整数倍积分向下收敛到整数倍", int(est2.get("pointsUsed") or 0) % 100 == 0
      and int(est2.get("pointsUsed") or 0) <= 5000, est2)
est3 = data_of(estimate(MEM_A, [SKU1["id"]], 99999)) or {}
check("超可用被收敛为 maxPoints", int(est3.get("pointsUsed") or 0) == int(est3.get("maxPoints") or 0)
      and int(est3.get("pointsUsed") or 0) <= 5000, est3)
check("maxPoints 不超过可用积分", int(est3.get("maxPoints") or 0) <= int(est3.get("availablePoints") or 0), est3)

est_small = data_of(estimate(MEM_A, [SKU3["id"]], 99999)) or {}
small_base = D(est_small.get("totalAmount")) - D(est_small.get("promotionAmount") or 0) \
    - D(est_small.get("couponAmount") or 0)
expect_max = int((small_base - D("0.01")).to_integral_value(rounding="ROUND_DOWN")) * 100
check("小额商品 maxPoints 按「base−0.01」取整",
      int(est_small.get("maxPoints") or 0) == min(expect_max, int(est_small.get("availablePoints") or 0)),
      f"max={est_small.get('maxPoints')} expect={expect_max} base={small_base}")
check("抵扣后实付保留 0.01 兜底", D(est_small.get("payAmount")) >= D("0.01") or D(est_small.get("totalAmount")) < D("1.00"),
      est_small.get("payAmount"))

st, r = estimate(GUEST, [SKU1["id"]], 100)
check("游客带积分试算被拒且提示登录", code_of((st, r)) not in (0, None) and "游客" in msg_of((st, r)), str(r)[:160])

# ---------- G. 下单冻结与释放 ----------
st, r = create_order(MEM_A, [SKU1["id"]], 3000)
order_f = (data_of((st, r)) or {}).get("orderId")
check("带 3000 分下单成功", code_of((st, r)) == 0 and order_f, str(r)[:160])
order_f_view = order_of(MEM_A, order_f)
check("订单积分快照 pointsUsed=3000 / amount=30",
      int(order_f_view.get("pointsUsed") or 0) == 3000 and D(order_f_view.get("pointsAmount")) == D("30.00"),
      order_f_view.get("pointsUsed"))
view_f = points_of(MEM_A)
check("下单冻结 3000、可用剩 2000",
      int(view_f.get("lockedPoints")) == 3000 and int(view_f.get("availablePoints")) == 2000, view_f)
check("冻结不写积分流水", int(logs_of(MEM_A).get("total") or 0) == int(logs_a.get("total") or 0))

st, r = create_order(MEM_A, [SKU1["id"]], 5000)
order_f2 = (data_of((st, r)) or {}).get("orderId")
check("冻结期再下一单被收敛到剩余可用", code_of((st, r)) == 0
      and int(order_of(MEM_A, order_f2).get("pointsUsed") or 0) == 2000, str(r)[:160])

st, r = call("PUT", f"/api/orders/{order_f}/cancel", token=MEM_A)
view_c = points_of(MEM_A)
check("取消首单释放冻结", code_of((st, r)) == 0 and int(view_c.get("lockedPoints")) == 2000
      and int(view_c.get("availablePoints")) == 3000, view_c)
check("取消后订单状态为已取消(4)", int(order_of(MEM_A, order_f).get("status")) == 4)

st, r = call("PUT", f"/api/orders/{order_f2}/cancel", token=MEM_A)
check("取消第二单后冻结归零", int(points_of(MEM_A).get("lockedPoints")) == 0)

# ---------- H. 支付结算 ----------
before_pay = points_of(MEM_A)
ORDER_P, pay_body = paid_order(MEM_A, [SKU1["id"]], 3000)
view_p = points_of(MEM_A)
check("支付后余额扣减 3000（并加上本单获得）、冻结归零",
      int(view_p.get("points")) == int(before_pay.get("points")) - 3000
      + int(order_of(MEM_A, ORDER_P).get("earnedPoints") or 0)
      and int(view_p.get("lockedPoints")) == 0, view_p)
order_p = order_of(MEM_A, ORDER_P)
earned_expected = int((D(order_p.get("payAmount")) - D(order_p.get("freightAmount") or 0))
                      * D(order_p.get("pointRate") or 1)) if order_p.get("pointRate") else \
    int(D(before_pay.get("pointRate")) * (D(order_p.get("payAmount")) - D(order_p.get("freightAmount") or 0)))
check("支付后写入 earnedPoints 且与账户增量一致",
      int(order_p.get("earnedPoints") or 0) > 0
      and int(view_p.get("points")) == int(before_pay.get("points")) - 3000 + int(order_p.get("earnedPoints") or 0),
      order_p.get("earnedPoints"))
expect_earned = int((D(order_p.get("payAmount")) - D(order_p.get("freightAmount") or 0)) * D("1.00"))
check("按 1 倍发放积分（向下取整）", int(order_p.get("earnedPoints") or 0) == expect_earned,
      f"earned={order_p.get('earnedPoints')} expect={expect_earned}")
check("成长值累加实付减运费", int(view_p.get("growth")) == int(before_pay.get("growth")) + expect_earned,
      view_p.get("growth"))
use_logs = logs_of(MEM_A, type_=2).get("records") or []
check("支付生成抵扣流水（-3000）", any(int(x.get("points")) == -3000 for x in use_logs), use_logs[:1])
earn_logs = logs_of(MEM_A, type_=1).get("records") or []
check("支付生成获取流水且带倍率文案",
      any(int(x.get("points") or 0) > 0 and x.get("orderNo") == order_p.get("orderNo") for x in earn_logs),
      earn_logs[:1])
check("积分余额不为负", int(view_p.get("points")) >= 0)

# ---------- I. 等级升级与倍率 ----------
# 第一单：结算时成长值还是 900（普通会员），按 1 倍发放，发完成长值跨档升银卡
st, r = paid_order(MEM_L, [SKU2["id"]])
ORDER_L = (data_of((st, r)) or {}).get("orderId")
view_l = points_of(MEM_L)
order_l = order_of(MEM_L, ORDER_L)
goods_l = D(order_l.get("payAmount")) - D(order_l.get("freightAmount") or 0)
check("成长值跨档后升级为银卡", view_l.get("levelCode") == "SILVER", view_l.get("levelCode"))
check("升级当单按结算时的普通倍率发放",
      int(order_l.get("earnedPoints") or 0) == int(goods_l.to_integral_value(rounding="ROUND_DOWN")),
      f"earned={order_l.get('earnedPoints')} goods={goods_l}")

# 第二单：已是银卡，按 1.2 倍发放
st, r = paid_order(MEM_L, [SKU2["id"]])
ORDER_L2 = (data_of((st, r)) or {}).get("orderId")
order_l2 = order_of(MEM_L, ORDER_L2)
goods_l2 = D(order_l2.get("payAmount")) - D(order_l2.get("freightAmount") or 0)
check("银卡按 1.2 倍发放积分", int(order_l2.get("earnedPoints") or 0)
      == int((goods_l2 * D("1.20")).to_integral_value(rounding="ROUND_DOWN")),
      f"earned={order_l2.get('earnedPoints')} goods={goods_l2}")

# ---------- J. 退款回滚 ----------
before_refund = points_of(MEM_A)
refund = refund_whole(MEM_A, ORDER_P)
after_refund = points_of(MEM_A)
check("整单退款退回 pointsUsed 并扣回 earnedPoints", int(after_refund.get("points"))
      == int(before_refund.get("points")) + int(order_p.get("pointsUsed") or 0)
      - int(order_p.get("earnedPoints") or 0), after_refund)
check("整单退款扣回 earnedPoints", int(after_refund.get("growth"))
      == max(0, int(before_refund.get("growth")) - int(order_p.get("earnedPoints") or 0)), after_refund.get("growth"))
back_logs = logs_of(MEM_A, type_=3).get("records") or []
claw_logs = logs_of(MEM_A, type_=4).get("records") or []
check("退款落「退回」流水", any(int(x.get("points") or 0) > 0 for x in back_logs), back_logs[:1])
check("退款落「扣回」流水", any(int(x.get("points") or 0) < 0 for x in claw_logs), claw_logs[:1])
check("退款后订单为已退款(6)", int(order_of(MEM_A, ORDER_P).get("status")) == 6)
check("退款后积分不为负", int(after_refund.get("points")) >= 0)

# 部分退款：退 2 件中的 1 件，积分完全不动
st, r = create_order(MEM_A, [SKU2["id"]], None, quantity=2)
ORDER_PART = (data_of((st, r)) or {}).get("orderId")
call("PUT", f"/api/orders/{ORDER_PART}/pay", token=MEM_A)
before_part = points_of(MEM_A)
items = order_of(MEM_A, ORDER_PART).get("items") or []
st, r = call("POST", f"/api/orders/{ORDER_PART}/refunds",
             {"type": 1, "items": [{"orderItemId": items[0]["id"], "quantity": 1}],
              "reasonCode": "NO_LONGER_NEEDED"}, MEM_A)
part_refund = data_of((st, r)) or {}
if part_refund.get("id"):
    call("POST", f"/api/admin/refunds/{part_refund['id']}/approve", token=ADMIN)
after_part = points_of(MEM_A)
check("部分退款不退积分、不扣回", int(after_part.get("points")) == int(before_part.get("points"))
      and int(after_part.get("growth")) == int(before_part.get("growth")), (before_part, after_part))
check("部分退款后订单仍在已支付(1)", int(order_of(MEM_A, ORDER_PART).get("status")) == 1)

# ---------- K. 三端一致 ----------
est_c = data_of(estimate(MEM_A, [SKU3["id"]], 1000)) or {}
st, r = create_order(MEM_A, [SKU3["id"]], 1000)
ORDER_C = (data_of((st, r)) or {}).get("orderId")
created_c = order_of(MEM_A, ORDER_C)
check("试算实付与下单实付一致", D(est_c.get("payAmount")) == D(created_c.get("payAmount")), (est_c.get("payAmount"), created_c.get("payAmount")))
check("试算与下单的抵扣积分一致", int(est_c.get("pointsUsed") or 0) == int(created_c.get("pointsUsed") or 0))
adm_c = admin_order(ORDER_C)
check("买家与管理端订单积分字段一致", int(adm_c.get("pointsUsed") or 0) == int(created_c.get("pointsUsed") or 0)
      and D(adm_c.get("pointsAmount")) == D(created_c.get("pointsAmount")), (adm_c.get("pointsUsed"), created_c.get("pointsUsed")))
call("PUT", f"/api/orders/{ORDER_C}/cancel", token=MEM_A)

st, r = call("GET", f"/api/admin/members/{ID_A}", token=ADMIN)
adm_points = ((data_of((st, r)) or {}).get("points") or {})
mine = points_of(MEM_A)
check("会员详情积分与我的积分一致", int(adm_points.get("points")) == int(mine.get("points"))
      and int(adm_points.get("availablePoints")) == int(mine.get("availablePoints")),
      (adm_points.get("points"), mine.get("points")))

print("-" * 60)
print(f"共 {len(RESULTS)} 项，通过 {sum(RESULTS)}，失败 {len(RESULTS) - sum(RESULTS)}")
sys.exit(0 if all(RESULTS) else 1)
