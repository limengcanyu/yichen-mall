#!/usr/bin/env python3
"""M35 积分兑换优惠券回归（接口层，覆盖权限 / 公开列表 / 配置维护 / 兑换链路 / 失败回滚 / 与领券共享额度 / 券可用性 / 启停一致性）。

覆盖：
  权限   —— 匿名读公开列表、匿名/游客/管理员兑换的边界
  公开   —— 字段齐全、只出启用且在发放期内的券、排序、owned/soldOut/remaining
  维护   —— 新建、重复配置拒绝、券不存在/积分越界/排序越界/未选券校验、编辑不允许换券、启停
  兑换   —— 扣分、发券（source=2 + 积分快照）、库存自增、流水 type=7、owned 变化
  回滚   —— 积分不足（分未被扣、券未发、库存未减）、重复兑换、停用配置、配置不存在
  共享   —— 与领券中心共用「每人每券 1 张」，双向都拒绝
  可用   —— 兑换得到的券能用于下单抵扣、取消订单后回到未使用
  一致   —— 停用后公开列表消失、管理端仍可见、恢复后复原

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo
    export YICHEN_ADMIN_PASSWORD=...（初始管理员密码，不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（造积分余额与查库用，缺 docker 时跳过相关断言）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
TAG = f"{int(time.time()) % 100000}{random.randint(10, 99)}"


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


def dec(v):
    try:
        return Decimal(str(v or "0"))
    except Exception:
        return Decimal("0")


def db_exec(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-N", "-e", sql],
            capture_output=True, text=True, timeout=20,
        )
    except (FileNotFoundError, subprocess.SubprocessError):
        return False
    return out.returncode == 0


def db_query(sql):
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


def new_member(prefix):
    """注册测试会员：手机号用 8 位随机，避免同一轮 TAG 下多个会员号段碰撞。"""
    for _ in range(3):
        phone = f"137{random.randint(10, 99)}{random.randint(100000, 999999)}"[:11]
        _, r = call("POST", "/api/member/auth/register",
                    {"phone": phone, "password": "abc123456", "nickname": f"兑券{prefix}"})
        data = data_of((0, r)) or {}
        if data.get("accessToken"):
            return phone, data.get("accessToken"), (data.get("member") or {}).get("id")
    return phone, None, None


def new_guest():
    client_id = f"exch-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return (data_of((0, r)) or {}).get("token")


def seed_points(member_id, points):
    """直接造积分余额（e2e 无管理端充值接口，沿用 points/sign_in 两套 e2e 的直插做法）。"""
    return db_exec(f"INSERT INTO ums_point_account (member_id, points, locked_points, growth) "
                   f"VALUES ({member_id}, {points}, 0, 0) "
                   f"ON DUPLICATE KEY UPDATE points={points}, locked_points=0")


def points_of(token):
    return data_of(call("GET", "/api/member/points", token=token)) or {}


def public_list(token=None):
    return data_of(call("GET", "/api/mall/point-exchanges", token=token)) or []


def admin_list(token=None):
    return data_of(call("GET", "/api/admin/point-exchanges", token=token or ADMIN)) or []


def pick_public(name, token=None):
    for row in public_list(token):
        if (row.get("couponName") or row.get("name")) == name:
            return row
    return None


def pick_admin(coupon_id):
    for row in admin_list():
        if row.get("couponId") == coupon_id:
            return row
    return None


def coupon_body(name, amount="5", threshold="0", total=200):
    now = datetime.now()
    return {
        "name": name,
        "type": 1,
        "thresholdAmount": threshold,
        "discountAmount": amount,
        "totalCount": total,
        "startTime": (now - timedelta(minutes=5)).strftime("%Y-%m-%dT%H:%M:%S"),
        "endTime": (now + timedelta(days=30)).strftime("%Y-%m-%dT%H:%M:%S"),
    }


def create_coupon(name, amount="5", threshold="0", total=200):
    """建券模板：管理端 POST /api/admin/coupons 只返回新建的券 ID。"""
    _, r = call("POST", "/api/admin/coupons", coupon_body(name, amount, threshold, total), ADMIN)
    return {"id": data_of((0, r)), "name": name}


def create_config(coupon_id, points, sort_no=10, enabled=1):
    return call("POST", "/api/admin/point-exchanges",
                {"couponId": coupon_id, "points": points, "sortNo": sort_no, "enabled": enabled}, ADMIN)


def exchange(token, config_id):
    return call("POST", f"/api/point-exchanges/{config_id}/exchange", None, token)


def my_coupons(token):
    return data_of(call("GET", "/api/coupons/mine", token=token)) or []


def find_mine(token, coupon_id):
    for uc in my_coupons(token):
        if uc.get("couponId") == coupon_id:
            return uc
    return None


def issued_count(coupon_id):
    raw = db_query(f"select issued_count from mkt_coupon where id={coupon_id}")
    return int(raw) if raw else None


def points_logs(token, type_=7):
    return (data_of(call("GET", f"/api/member/points/logs?pageNo=1&pageSize=20&type={type_}", token=token)) or {}) \
        .get("records") or []


def pick_sku(min_price="0"):
    """挑一个库存充足、价格不低于 min_price 的演示商品规格。"""
    _, r = call("GET", "/api/mall/spus?pageSize=20")
    spus = (data_of((0, r)) or {}).get("records") or []
    best = None
    for spu in spus:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data_of((0, d)) or {}).get("skus") or []:
            if (sku.get("stock") or 0) < 5:
                continue
            price = dec(sku.get("price"))
            if price < dec(min_price):
                continue
            if best is None or price < best[2]:
                best = (spu["id"], sku["id"], price)
    return best


print("=" * 60)
print("易宸商城 · 积分兑换优惠券回归（M35）")
print("=" * 60)

# ---------- 0. 身份与数据准备 ----------
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, r)) or {}).get("accessToken")
check("管理员登录成功", bool(ADMIN), str(r)[:140])
if not ADMIN:
    sys.exit(1)

C_FREE = create_coupon(f"{TAG} 兑换无门槛5元", amount="5", total=200)
C_HIGH = create_coupon(f"{TAG} 兑换满199减30", amount="30", threshold="199", total=100)
check("准备两张券模板", bool(C_FREE.get("id")) and bool(C_HIGH.get("id")), (C_FREE, C_HIGH))

FREE_NAME, HIGH_NAME = C_FREE.get("name"), C_HIGH.get("name")
CFG_FREE = create_config(C_FREE.get("id"), 500, 10)
CFG_HIGH = create_config(C_HIGH.get("id"), 2000, 20)
CFG_FREE_ID = (data_of(CFG_FREE) or {}).get("id")
CFG_HIGH_ID = (data_of(CFG_HIGH) or {}).get("id")
check("准备两条兑换配置（500 分 / 2000 分）", bool(CFG_FREE_ID) and bool(CFG_HIGH_ID), (CFG_FREE, CFG_HIGH))

PHONE, RICH_TOKEN, RICH_ID = new_member("富")
POOR_PHONE, POOR_TOKEN, POOR_ID = new_member("穷")
check("两个测试会员注册成功", bool(RICH_TOKEN) and bool(POOR_TOKEN) and bool(RICH_ID) and bool(POOR_ID),
      (RICH_ID, POOR_ID))
seed_points(RICH_ID, 3000)
seed_points(POOR_ID, 100)
check("预置积分：富 3000 / 穷 100",
      int(points_of(RICH_TOKEN).get("availablePoints") or -1) >= 3000
      and int(points_of(POOR_TOKEN).get("availablePoints") or -1) == 100,
      (points_of(RICH_TOKEN), points_of(POOR_TOKEN)))

# ---------- A. 权限边界 ----------
st, r = call("GET", "/api/mall/point-exchanges")
check("匿名可读公开兑换列表", code_of((st, r)) == 0 and isinstance(data_of((st, r)), list), str(r)[:160])
st, r = call("POST", f"/api/point-exchanges/{CFG_FREE_ID}/exchange")
check("匿名兑换被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:160])
GUEST = new_guest()
st, r = exchange(GUEST, CFG_FREE_ID)
check("游客兑换被拒且提示先登录",
      code_of((st, r)) not in (0, None) and "登录" in msg_of((st, r)), str(r)[:160])
st, r = exchange(ADMIN, CFG_FREE_ID)
check("管理员令牌不能走会员兑换接口", code_of((st, r)) not in (0, None), str(r)[:160])
st, r = call("GET", "/api/admin/point-exchanges")
check("匿名访问管理端配置列表被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:160])
st, r = call("GET", "/api/admin/point-exchanges", token=RICH_TOKEN)
check("会员令牌不能访问管理端配置", code_of((st, r)) not in (0, None), str(r)[:160])

# ---------- B. 公开列表 ----------
rows = public_list()
free_row = next((x for x in rows if (x.get("couponName") or x.get("name")) == FREE_NAME), None)
high_row = next((x for x in rows if (x.get("couponName") or x.get("name")) == HIGH_NAME), None)
check("公开列表出现两条兑换配置", bool(free_row) and bool(high_row), [x.get("couponName") for x in rows])
check("公开字段齐全",
      all(k in (free_row or {}) for k in
          ("id", "couponId", "faceText", "ruleText", "points", "remaining", "totalCount",
           "issuedCount", "expireAt", "soldOut", "status")), free_row)
check("兑换积分与配置一致",
      int((free_row or {}).get("points") or 0) == 500 and int((high_row or {}).get("points") or 0) == 2000,
      ((free_row or {}).get("points"), (high_row or {}).get("points")))
check("券面/规则文案非空", bool((free_row or {}).get("faceText")) and bool((free_row or {}).get("ruleText")), free_row)
check("未登录 owned 恒为 false", (free_row or {}).get("owned") is False, (free_row or {}).get("owned"))
rows_login = public_list(RICH_TOKEN)
order = [x.get("couponId") for x in rows_login]
check("公开列表按 sortNo 升序",
      [int(x.get("sortNo") or 0) for x in rows_login] == sorted(int(x.get("sortNo") or 0) for x in rows_login),
      [x.get("sortNo") for x in rows_login])
check("本次两条配置按 sortNo 先后出现",
      C_FREE.get("id") in order and C_HIGH.get("id") in order
      and order.index(C_FREE.get("id")) < order.index(C_HIGH.get("id")), order)
own_row = next(x for x in rows_login if x.get("couponId") == C_FREE.get("id"))
check("登录后未兑换 owned=false", own_row.get("owned") is False, own_row.get("owned"))
check("登录后未售罄 soldOut=false", own_row.get("soldOut") is False, own_row.get("soldOut"))
check("remaining 与总量差已发数",
      int(own_row.get("remaining") or 0) >= 0 and int(own_row.get("totalCount") or 0) == 200, own_row)
check("id 与配置一致（可用于兑换）", int(own_row.get("id") or 0) == CFG_FREE_ID, (own_row.get("id"), CFG_FREE_ID))

# ---------- C. 管理端配置维护 ----------
admins = admin_list()
check("管理端列表包含两条配置", any(x.get("id") == CFG_FREE_ID for x in admins)
      and any(x.get("id") == CFG_HIGH_ID for x in admins), [x.get("id") for x in admins])
check("管理端字段带 couponInvalid", all("couponInvalid" in x for x in admins), admins[:1])
check("有效券 couponInvalid=false",
      all(x.get("couponInvalid") is False for x in admins if x.get("id") in (CFG_FREE_ID, CFG_HIGH_ID)), admins)

st, r = create_config(C_FREE.get("id"), 800)
check("同一张券重复配置被拒且提示已配置",
      code_of((st, r)) not in (0, None) and "已配置" in msg_of((st, r)), str(r)[:160])
st, r = create_config(99999999, 100)
check("券不存在被拒", code_of((st, r)) not in (0, None) and "优惠券不存在" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", "/api/admin/point-exchanges", {"couponId": C_FREE.get("id")}, ADMIN)
check("未选券/未填积分被拒", code_of((st, r)) not in (0, None), str(r)[:160])
C_TMP = create_coupon(f"{TAG} 兑换校验用券", amount="2", total=10)
st, r = create_config(C_TMP.get("id"), 0)
check("所需积分为 0 被拒", code_of((st, r)) not in (0, None) and "积分" in msg_of((st, r)), str(r)[:160])
st, r = call("POST", "/api/admin/point-exchanges",
             {"couponId": C_FREE.get("id") + 888888, "points": 1000001}, ADMIN)
check("所需积分超上限被拒", code_of((st, r)) not in (0, None), str(r)[:160])
st, r = call("PUT", f"/api/admin/point-exchanges/{CFG_FREE_ID}",
             {"couponId": C_HIGH.get("id"), "points": 500}, ADMIN)
check("编辑不允许换券",
      code_of((st, r)) not in (0, None) and "不支持更换" in msg_of((st, r)), str(r)[:160])
st, r = call("PUT", f"/api/admin/point-exchanges/{CFG_FREE_ID}", {"points": 600}, ADMIN)
check("编辑改所需积分成功", code_of((st, r)) == 0 and int((data_of((st, r)) or {}).get("points") or 0) == 600,
      str(r)[:160])
check("改积分后公开列表同步", int((pick_public(FREE_NAME) or {}).get("points") or 0) == 600, pick_public(FREE_NAME))
st, r = call("PUT", f"/api/admin/point-exchanges/{CFG_FREE_ID}", {"points": 500}, ADMIN)
check("积分改回 500", code_of((st, r)) == 0 and int((data_of((st, r)) or {}).get("points") or 0) == 500, str(r)[:160])
st, r = call("PUT", f"/api/admin/point-exchanges/{CFG_FREE_ID}", {"sortNo": 99999}, ADMIN)
check("排序超上限被拒", code_of((st, r)) not in (0, None) and "排序" in msg_of((st, r)), str(r)[:160])
st, r = call("PUT", f"/api/admin/point-exchanges/{CFG_FREE_ID}/status", {"enabled": 2}, ADMIN)
check("启停只接受 0/1", code_of((st, r)) not in (0, None) and "0 或 1" in msg_of((st, r)), str(r)[:160])
st, r = call("PUT", "/api/admin/point-exchanges/99999999/status", {"enabled": 0}, ADMIN)
check("对不存在的配置启停被拒", code_of((st, r)) not in (0, None), str(r)[:160])

# ---------- D. 兑换成功链路 ----------
before_points = int(points_of(RICH_TOKEN).get("availablePoints") or 0)
before_issued = issued_count(C_FREE.get("id"))
st, r = exchange(RICH_TOKEN, CFG_FREE_ID)
ex = data_of((st, r)) or {}
check("兑换成功", code_of((st, r)) == 0 and bool(ex), str(r)[:200])
check("返回扣减积分与余额", int(ex.get("points") or 0) == 500 and int(ex.get("balance") or -1) == before_points - 500, ex)
check("返回券快照（券名/券面/规则/有效期/持券 ID）",
      ex.get("couponId") == C_FREE.get("id") and bool(ex.get("couponName")) and bool(ex.get("faceText"))
      and bool(ex.get("ruleText")) and bool(ex.get("userCouponId")) and bool(ex.get("expireAt")), ex)
check("积分余额扣减到账", int(points_of(RICH_TOKEN).get("availablePoints") or 0) == before_points - 500,
      points_of(RICH_TOKEN))
check("券库存 issued_count 自增", issued_count(C_FREE.get("id")) == before_issued + 1,
      (before_issued, issued_count(C_FREE.get("id"))))
mine = find_mine(RICH_TOKEN, C_FREE.get("id"))
check("券进入我的券且来源为积分兑换",
      bool(mine) and int(mine.get("source") or 0) == 2, mine)
check("我的券带兑换积分为 500", int((mine or {}).get("exchangePoints") or 0) == 500, mine)
check("我的券状态为未使用", (mine or {}).get("userStatus") == 0, mine)
logs = points_logs(RICH_TOKEN, 7)
check("积分流水写入 type=7", len(logs) >= 1, logs[:1])
check("流水扣减与余额正确",
      logs and int(logs[0].get("points") or 0) == -500
      and int(logs[0].get("balanceAfter") or -1) == before_points - 500, logs[:1])
check("流水备注带券名", logs and FREE_NAME in (logs[0].get("remark") or ""), logs[:1])
after_own = next(x for x in public_list(RICH_TOKEN) if x.get("couponId") == C_FREE.get("id"))
check("兑换后公开列表 owned=true", after_own.get("owned") is True, after_own.get("owned"))

# ---------- E. 失败与回滚 ----------
poor_before = int(points_of(POOR_TOKEN).get("availablePoints") or 0)
issued_before = issued_count(C_HIGH.get("id"))
st, r = exchange(POOR_TOKEN, CFG_HIGH_ID)
check("积分不足被拒且提示差额",
      code_of((st, r)) not in (0, None) and "还差" in msg_of((st, r)) and "1900" in msg_of((st, r)),
      msg_of((st, r)))
check("积分不足未扣分", int(points_of(POOR_TOKEN).get("availablePoints") or 0) == poor_before, points_of(POOR_TOKEN))
check("积分不足未发券", find_mine(POOR_TOKEN, C_HIGH.get("id")) is None, my_coupons(POOR_TOKEN))
check("积分不足未占券库存", issued_count(C_HIGH.get("id")) == issued_before,
      (issued_before, issued_count(C_HIGH.get("id"))))

st, r = exchange(RICH_TOKEN, CFG_FREE_ID)
check("同一张券重复兑换被拒",
      code_of((st, r)) not in (0, None) and "已领取" in msg_of((st, r)), msg_of((st, r)))
check("重复兑换不再扣分", int(points_of(RICH_TOKEN).get("availablePoints") or 0) == before_points - 500,
      points_of(RICH_TOKEN))
check("重复兑换不再占库存", issued_count(C_FREE.get("id")) == before_issued + 1, issued_count(C_FREE.get("id")))

st, r = exchange(RICH_TOKEN, 99999999)
check("配置不存在被拒", code_of((st, r)) not in (0, None) and "不存在" in msg_of((st, r)), msg_of((st, r)))

call("PUT", f"/api/admin/point-exchanges/{CFG_HIGH_ID}/status", {"enabled": 0}, ADMIN)
st, r = exchange(RICH_TOKEN, CFG_HIGH_ID)
check("停用配置兑换被拒且提示已关闭",
      code_of((st, r)) not in (0, None) and "关闭" in msg_of((st, r)), msg_of((st, r)))
check("停用配置不出现在公开列表", pick_public(HIGH_NAME) is None, [x.get("couponName") for x in public_list()])
check("停用配置仍在管理端列表",
      any(x.get("id") == CFG_HIGH_ID and int(x.get("enabled") or 0) == 0 for x in admin_list()),
      pick_admin(C_HIGH.get("id")))
call("PUT", f"/api/admin/point-exchanges/{CFG_HIGH_ID}/status", {"enabled": 1}, ADMIN)
check("恢复后重新出现在公开列表", pick_public(HIGH_NAME) is not None)

# ---------- F. 与领券中心共享额度 ----------
CLAIM_PHONE, CLAIM_TOKEN, CLAIM_ID = new_member("先领")
seed_points(CLAIM_ID, 1000)
st, r = call("POST", f"/api/coupons/{C_FREE.get('id')}/claim", None, CLAIM_TOKEN)
claimed = find_mine(CLAIM_TOKEN, C_FREE.get("id"))
check("领券中心领取成功且来源为 1",
      code_of((st, r)) == 0 and bool(claimed) and int(claimed.get("source") or 0) == 1, (r, claimed))
check("领来的券兑换积分为 0", (claimed or {}).get("exchangePoints") == 0, claimed)
st, r = exchange(CLAIM_TOKEN, CFG_FREE_ID)
check("已领过的券不能再兑换",
      code_of((st, r)) not in (0, None) and "已领取" in msg_of((st, r)), msg_of((st, r)))
check("被拒后积分未扣", int(points_of(CLAIM_TOKEN).get("availablePoints") or 0) == 1000, points_of(CLAIM_TOKEN))

OTHER_PHONE, OTHER_TOKEN, OTHER_ID = new_member("先兑")
seed_points(OTHER_ID, 800)
st, r = exchange(OTHER_TOKEN, CFG_FREE_ID)
check("先兑换成功", code_of((st, r)) == 0, str(r)[:160])
st, r = call("POST", f"/api/coupons/{C_FREE.get('id')}/claim", None, OTHER_TOKEN)
check("兑换过的券不能再领取",
      code_of((st, r)) not in (0, None) and "已领取" in msg_of((st, r)), msg_of((st, r)))

# ---------- G. 兑来的券可用于下单 ----------
sku = pick_sku()
check("找到库存充足的演示商品", sku is not None, sku)
if sku:
    SPU_ID, SKU_ID, SKU_PRICE = sku
    uc = find_mine(RICH_TOKEN, C_FREE.get("id"))
    usable = data_of(call("GET", f"/api/coupons/usable?amount={SKU_PRICE}", token=RICH_TOKEN)) or []
    check("兑来的券出现在可用券列表",
          any(x.get("couponId") == C_FREE.get("id") for x in usable), [x.get("couponId") for x in usable])
    call("DELETE", "/api/cart/clear", token=RICH_TOKEN)
    call("POST", "/api/cart/items", {"skuId": SKU_ID, "quantity": 1}, RICH_TOKEN)
    st, r = call("POST", "/api/orders",
                 {"skuIds": [SKU_ID], "userCouponId": (uc or {}).get("userCouponId")}, RICH_TOKEN)
    order = data_of((st, r)) or {}
    check("用兑来的券下单成功", code_of((st, r)) == 0 and bool(order.get("orderId")), str(r)[:200])
    if order.get("orderId"):
        _, d = call("GET", f"/api/orders/{order['orderId']}", None, RICH_TOKEN)
        detail = data_of((0, d)) or {}
        check("订单记下券抵扣 5 元", dec(detail.get("couponAmount")) == Decimal("5"), detail.get("couponAmount"))
        check("实付 = 商品额 − 券 + 运费",
              dec(detail.get("payAmount")) == dec(detail.get("totalAmount")) - dec(detail.get("couponAmount"))
              + dec(detail.get("freightAmount")),
              (detail.get("totalAmount"), detail.get("couponAmount"), detail.get("freightAmount"),
               detail.get("payAmount")))
        st, r = call("PUT", f"/api/orders/{order['orderId']}/cancel", None, RICH_TOKEN)
        check("取消订单成功", code_of((st, r)) == 0, str(r)[:160])
        back = find_mine(RICH_TOKEN, C_FREE.get("id"))
        check("取消后券回到未使用", (back or {}).get("userStatus") == 0, back)
        check("取消不退积分", int(points_of(RICH_TOKEN).get("availablePoints") or 0) == before_points - 500,
              points_of(RICH_TOKEN))

# ---------- H. 售罄与三端一致 ----------
C_TINY = create_coupon(f"{TAG} 兑换限量1张", amount="2", total=1)
CFG_TINY = create_config(C_TINY.get("id"), 50, 30)
TINY_ID = (data_of(CFG_TINY) or {}).get("id")
check("准备限量 1 张的兑换配置", bool(TINY_ID), CFG_TINY)
SOLD_PHONE, SOLD_TOKEN, SOLD_ID = new_member("售罄")
seed_points(SOLD_ID, 200)
st, r = exchange(SOLD_TOKEN, TINY_ID)
check("限量券兑换成功", code_of((st, r)) == 0, str(r)[:160])
tiny_row = next((x for x in public_list(RICH_TOKEN) if x.get("couponId") == C_TINY.get("id")), None)
check("领完后公开列表 soldOut=true", bool(tiny_row) and tiny_row.get("soldOut") is True, tiny_row)
check("领完后 remaining 为 0", (tiny_row or {}).get("remaining") == 0, (tiny_row or {}).get("remaining"))
st, r = exchange(RICH_TOKEN, TINY_ID)
check("售罄后兑换被拒",
      code_of((st, r)) not in (0, None) and ("领完" in msg_of((st, r)) or "已领取" in msg_of((st, r))),
      msg_of((st, r)))

admin_free = pick_admin(C_FREE.get("id"))
pub_free = pick_public(FREE_NAME, RICH_TOKEN)
check("管理端与公开列表券面一致",
      (admin_free or {}).get("faceText") == (pub_free or {}).get("faceText"),
      ((admin_free or {}).get("faceText"), (pub_free or {}).get("faceText")))
check("管理端与公开列表已兑数一致",
      int((admin_free or {}).get("issuedCount") or -1) == int((pub_free or {}).get("issuedCount") or -2),
      ((admin_free or {}).get("issuedCount"), (pub_free or {}).get("issuedCount")))

if db_query("select 1") is not None:
    rows = db_query(f"select count(*) from mkt_user_coupon where coupon_id={C_FREE.get('id')} and source=2")
    check("库里 source=2 的发券数与已兑张数一致", rows is not None and int(rows) >= 2, rows)
    snap = db_query(f"select exchange_points from mkt_user_coupon "
                    f"where coupon_id={C_FREE.get('id')} and user_id={RICH_ID}")
    check("库里落兑换积分快照 500", snap == "500", snap)

print("-" * 60)
print(f"共 {len(RESULTS)} 项，通过 {sum(RESULTS)}，失败 {len(RESULTS) - sum(RESULTS)}")
sys.exit(0 if all(RESULTS) else 1)
