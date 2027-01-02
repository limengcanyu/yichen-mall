#!/usr/bin/env python3
"""M39 多租户底座回归（接口层，覆盖店铺 CRUD / 登录编码 / 跨店隔离 / 初始化 / 启停联动）。

覆盖：
  平台自营   —— 不传 tenantCode 与传 plat 等价、编码大小写不敏感、登录响应带 tenant{id,code,name}
  公开接口   —— GET /api/mall/tenant 按编码查店（不传按 plat）、不存在与停用同口径 400
  列表权限   —— 未登录 / 游客 / 子店管理员都拿不到列表（子店是 403「仅平台超管可管理店铺」）
  列表筛选   —— status 0/1 过滤、非法状态 400、keyword 同时匹配编码与名称、超 32 字 400
  新建       —— 编码转小写、重复编码 400、编码/名称/密码各类校验、缺省与自定管理员账号均可登录
  令牌租户   —— JWT 里的 tid 等于店铺 id；子店令牌访问别的店的资源看不到
  数据隔离   —— 子店分类与平台分类互不可见、同手机号可在两店各注册一次、账号不跨店
  初始化     —— 首次 8 类播种（3/1/4/1/1/10/1/8）、二次全 skipped、initialized 翻转、
                初始化后可读到本店分类/运费/等级/签到/评价奖励/售后原因/盘点原因、满减默认停用
  编辑       —— 改名/联系人/到期时间生效、编码不可改、清空到期回到长期、不存在 400
  启停       —— 停用后管理员登录/会员登录/公开查店全被拒、列表 status=0 可见、
                重复停用幂等、重新启用恢复、平台自营不可停用、状态非法 400
  清理       —— 用例新建的 e2e 店铺连同其主数据、账号、会员一起从库里删掉

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis/S3 就绪
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（清理测试店铺用，缺 docker 时跳过）
"""
import base64
import itertools
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
# 手机号必须可靠唯一：TAG 取 6 位 + 进程内自增拼满 11 位，避免与演示数据或并发脚本撞号
TAG = f"{int(time.time()) % 1000000:06d}"
PHONE_SEQ = itertools.count(1)
CODE_A = f"e2e_{TAG}_a"
CODE_B = f"e2e_{TAG}_b"
CREATED_IDS = []


def new_phone():
    return "13" + TAG + f"{next(PHONE_SEQ):03d}"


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


def money(value):
    return round(float(value or 0), 2)


def jwt_tid(token):
    """只读令牌 payload 里的 tid，用于断言令牌确实绑在某个店铺上。"""
    payload = token.split(".")[1]
    payload += "=" * (-len(payload) % 4)
    return json.loads(base64.urlsafe_b64decode(payload)).get("tid")


def admin_login(code=None):
    body = {"username": ADMIN_USER, "password": ADMIN_PASSWORD}
    if code is not None:
        body["tenantCode"] = code
    st, r = call("POST", "/api/auth/login", body)
    return code_of((st, r)), r


def db_exec(sql):
    """删测试数据用；docker 不可用时返回 False。"""
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=30)
        return out.returncode == 0
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


# ---------- A. 平台自营与公开店铺接口 ----------
print("== A. 平台自营与公开店铺接口 ==")
code, r = admin_login()
check("平台管理员登录成功", code == 0, r)
ADMIN = (data_of((code, r)) or {}).get("accessToken") or ""
PLAT = (data_of((code, r)) or {}).get("tenant") or {}
check("登录响应带店铺身份且为平台自营", PLAT.get("id") == 0 and PLAT.get("code") == "plat", PLAT)
check("店铺身份含 id/code/name 三项", set(PLAT) >= {"id", "code", "name"}, PLAT)
check("平台自营店名非空", bool(PLAT.get("name")), PLAT)

code, r = admin_login("PLAT")
check("tenantCode 大小写不敏感（PLAT 命中 plat）",
      code == 0 and ((data_of((code, r)) or {}).get("tenant") or {}).get("id") == 0, r)
code, r = admin_login("ghost_shop")
check("不存在的店铺登录被拒且文案统一",
      code != 0 and "店铺不存在或已停用" in msg_of((code, r)), r)

st, r = call("GET", "/api/mall/tenant?code=plat")
d = data_of((st, r)) or {}
check("公开按编码查店返回平台自营",
      st == 200 and d.get("code") == "plat" and d.get("platform") is True, r)
check("公开店铺字段只含 code/name/platform（不含到期时间等运营字段）",
      set(d) == {"code", "name", "platform"}, d)
st, r = call("GET", "/api/mall/tenant")
check("公开查店不传编码按平台自营处理",
      code_of((st, r)) == 0 and ((data_of((st, r)) or {}).get("code") == "plat"), r)
st, r = call("GET", f"/api/mall/tenant?code={CODE_A.upper()}")
check("公开查店编码大小写不敏感（不存在店也是统一文案）",
      code_of((st, r)) != 0 and "店铺不存在或已停用" in msg_of((st, r)), r)

# ---------- B. 列表权限与筛选 ----------
print("== B. 列表权限与筛选 ==")
st, r = call("GET", "/api/admin/tenants")
check("未登录拿不到店铺列表", st == 401 or code_of((st, r)) == 401, r)
st, r = call("POST", "/api/mall/guest", {"clientId": f"tenant-{TAG}-guest"})
GUEST = ((data_of((st, r)) or {}).get("token")) or ""
st, r = call("GET", "/api/admin/tenants", token=GUEST)
check("游客令牌拿不到店铺列表", code_of((st, r)) != 0, r)

st, r = call("GET", "/api/admin/tenants", token=ADMIN)
rows = data_of((st, r)) or []
check("平台超管能拉到店铺列表", code_of((st, r)) == 0 and isinstance(rows, list) and rows, r)
check("平台自营固定在第一行且标记 platform", rows and rows[0].get("id") == 0 and rows[0].get("platform") is True, rows[:1])
check("列表项含 initialized/expired 标记",
      rows and {"initialized", "expired", "status", "code", "name"} <= set(rows[0]), rows[:1])
st, r = call("GET", "/api/admin/tenants?status=1", token=ADMIN)
on = data_of((st, r)) or []
check("status=1 只回启用店", on and all(x.get("status") == 1 for x in on), on[:1])
st, r = call("GET", "/api/admin/tenants?status=2", token=ADMIN)
check("status 非法报「状态只能是 0 或 1」",
      code_of((st, r)) != 0 and "状态只能是 0 或 1" in msg_of((st, r)), r)
st, r = call("GET", "/api/admin/tenants?keyword=" + "x" * 33, token=ADMIN)
check("keyword 超 32 字报错", code_of((st, r)) != 0 and "关键词最多 32 字" in msg_of((st, r)), r)

# ---------- C. 新建店铺 ----------
print("== C. 新建店铺 ==")
st, r = call("POST", "/api/admin/tenants", {
    "code": CODE_A.upper(), "name": "E2E 甲店", "contact": "测试员", "phone": "13800009999",
    "remark": "e2e 自动创建",
}, token=ADMIN)
shop = data_of((st, r)) or {}
SHOP_ID = shop.get("id")
if SHOP_ID:
    CREATED_IDS.append(SHOP_ID)
check("新建店铺成功", code_of((st, r)) == 0 and isinstance(SHOP_ID, int) and SHOP_ID > 0, r)
check("编码统一转小写入库", shop.get("code") == CODE_A.lower(), shop)
check("新店默认启用、非平台、未初始化",
      shop.get("status") == 1 and shop.get("platform") is False
      and shop.get("initialized") is False and shop.get("expired") is False, shop)

st, r = call("POST", "/api/admin/tenants", {"code": CODE_A, "name": "重复编码店"}, token=ADMIN)
check("重复编码（同大小写）被拒", code_of((st, r)) != 0 and "店铺编码已存在" in msg_of((st, r)), r)
st, r = call("POST", "/api/admin/tenants", {"code": CODE_A.upper(), "name": "重复编码店"}, token=ADMIN)
check("重复编码（大小写不同）同样被拒", code_of((st, r)) != 0 and "店铺编码已存在" in msg_of((st, r)), r)
st, r = call("POST", "/api/admin/tenants", {"code": "测试店", "name": "非法编码"}, token=ADMIN)
check("编码含中文被 Bean Validation 拒绝",
      code_of((st, r)) != 0 and "只能包含字母、数字、下划线与连字符" in msg_of((st, r)), r)
st, r = call("POST", "/api/admin/tenants", {"code": "a", "name": "太短"}, token=ADMIN)
check("编码不足 2 位被拒", code_of((st, r)) != 0, r)
st, r = call("POST", "/api/admin/tenants", {"code": f"e2e_long_{TAG}" + "x" * 20, "name": "太长"}, token=ADMIN)
check("编码超 32 位被拒", code_of((st, r)) != 0, r)
st, r = call("POST", "/api/admin/tenants", {"code": f"e2e_{TAG}_noname", "name": "   "}, token=ADMIN)
check("名称为空白被拒", code_of((st, r)) != 0 and "请填写店铺名称" in msg_of((st, r)), r)

code, r = admin_login(CODE_A)
SUB_TOKEN = (data_of((code, r)) or {}).get("accessToken") or ""
SUB_TENANT = (data_of((code, r)) or {}).get("tenant") or {}
check("新店可用缺省管理员 admin/yichen123 登录", code == 0 and bool(SUB_TOKEN), r)
check("新店登录响应 tenant.id 等于店铺 id", SUB_TENANT.get("id") == SHOP_ID, SUB_TENANT)
check("新店令牌 tid 绑定店铺", jwt_tid(SUB_TOKEN) == SHOP_ID if SUB_TOKEN else False, SUB_TOKEN[:24])

st, r = call("POST", "/api/admin/tenants", {
    "code": CODE_B, "name": "E2E 乙店",
    "adminUsername": "boss", "adminPassword": "boss123456",
}, token=ADMIN)
shop_b = data_of((st, r)) or {}
SHOP_B_ID = shop_b.get("id")
if SHOP_B_ID:
    CREATED_IDS.append(SHOP_B_ID)
check("新建第二家店成功", code_of((st, r)) == 0 and isinstance(SHOP_B_ID, int), r)
code, r = admin_login(CODE_B)
check("自定管理员账号不能再用缺省 admin 登录", code != 0, r)
st, r = call("POST", "/api/auth/login",
             {"username": "boss", "password": "boss123456", "tenantCode": CODE_B})
check("自定管理员账号可登录", code_of((st, r)) == 0, r)
st, r = call("POST", "/api/admin/tenants", {
    "code": f"e2e_{TAG}_bad", "name": "密码太短店", "adminPassword": "123",
}, token=ADMIN)
check("管理员密码不足 6 位被拒", code_of((st, r)) != 0 and "6~32 位" in msg_of((st, r)), r)

# ---------- D. 子店权限与跨店隔离 ----------
print("== D. 子店权限与跨店隔离 ==")
st, r = call("GET", "/api/admin/tenants", token=SUB_TOKEN)
check("子店管理员拉店铺列表被 403「仅平台超管可管理店铺」",
      code_of((st, r)) == 403 and "仅平台超管" in msg_of((st, r)), r)
st, r = call("POST", f"/api/admin/tenants/{SHOP_ID}/bootstrap", token=SUB_TOKEN)
check("子店管理员初始化自己的店也被 403", code_of((st, r)) == 403, r)
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}", {"name": "偷改"}, token=SUB_TOKEN)
check("子店管理员编辑资料被 403", code_of((st, r)) == 403, r)
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}/status", {"status": 0}, token=SUB_TOKEN)
check("子店管理员停用自己的店被 403", code_of((st, r)) == 403, r)

st, r = call("GET", "/api/mall/categories")
plat_cats = data_of((st, r)) or []
PLAT_CAT_IDS = {c.get("id") for c in plat_cats}
check("平台分类树非空（演示数据仍在）", bool(plat_cats), plat_cats[:2])
st, r = call("GET", "/api/mall/categories", token=SUB_TOKEN)
check("未初始化的子店分类树为空", not (data_of((st, r)) or []), r)

phone = new_phone()
st, r = call("POST", "/api/member/auth/register",
             {"phone": phone, "password": "pass1234", "tenantCode": CODE_A})
check("子店可注册会员", code_of((st, r)) == 0, r)
st, r = call("POST", "/api/member/auth/register", {"phone": phone, "password": "pass1234"})
check("同一手机号可在平台自营再注册一次（按店铺唯一）", code_of((st, r)) == 0, r)
st, r = call("POST", "/api/member/auth/register", {"phone": phone, "password": "pass1234"})
check("同店重复注册被拒", code_of((st, r)) != 0 and "已注册" in msg_of((st, r)), r)
st, r = call("POST", "/api/member/auth/login",
             {"phone": phone, "password": "pass1234", "tenantCode": CODE_A})
check("子店会员可登录", code_of((st, r)) == 0, r)
st, r = call("POST", "/api/member/auth/login",
             {"phone": phone, "password": "other123", "tenantCode": CODE_A})
check("子店会员密码错误被拒", code_of((st, r)) != 0, r)

# ---------- E. 初始化主数据 ----------
print("== E. 初始化主数据 ==")
st, r = call("POST", f"/api/admin/tenants/{SHOP_ID}/bootstrap", token=ADMIN)
boot = data_of((st, r)) or {}
created = boot.get("created") or {}
check("首次初始化成功", code_of((st, r)) == 0 and boot.get("tenantId") == SHOP_ID, r)
check("播种 10 类主数据", set(created) == {"categories", "freightRule", "levels", "signInRule",
                                        "commentRewardRule", "refundReasons", "promotion",
                                        "stocktakeReasons", "paymentAccounts", "roles"}, created)
check("分类 3 条 / 运费 1 条 / 等级 4 档",
      created.get("categories") == 3 and created.get("freightRule") == 1
      and created.get("levels") == 4, created)
check("签到 1 / 评价奖励 1 / 售后原因 10 / 满减 1 / 盘点原因 8 / 资金账户 1",
      created.get("signInRule") == 1 and created.get("commentRewardRule") == 1
      and created.get("refundReasons") == 10 and created.get("promotion") == 1
      and created.get("stocktakeReasons") == 8 and created.get("paymentAccounts") == 1, created)
check("首次初始化没有跳过项", not boot.get("skipped"), boot)

st, r = call("POST", f"/api/admin/tenants/{SHOP_ID}/bootstrap", token=ADMIN)
boot2 = data_of((st, r)) or {}
check("二次初始化幂等：不再新建", code_of((st, r)) == 0 and not (boot2.get("created") or {}), boot2)
check("二次初始化 10 类全部 skipped", set(boot2.get("skipped") or []) == set(created), boot2)

st, r = call("GET", f"/api/admin/tenants?keyword={CODE_A}", token=ADMIN)
row = (data_of((st, r)) or [{}])[0]
check("初始化后列表标记 initialized=true", row.get("initialized") is True, row)

st, r = call("GET", "/api/mall/categories", token=SUB_TOKEN)
sub_cats = data_of((st, r)) or []
check("初始化后本店分类树 3 个", len(sub_cats) == 3, [c.get("name") for c in sub_cats])
check("子店分类与平台演示分类互不重叠",
      all(c.get("id") not in PLAT_CAT_IDS for c in sub_cats), [c.get("id") for c in sub_cats])

st, r = call("POST", "/api/admin/categories",
             {"name": f"E2E子店分类{TAG}", "sortNo": 900, "enabled": 1}, token=SUB_TOKEN)
_cat = data_of((st, r))
SUB_CAT_ID = _cat.get("id") if isinstance(_cat, dict) else _cat
check("子店管理员能在自己店内建分类", code_of((st, r)) == 0 and bool(SUB_CAT_ID), r)
st, r = call("GET", "/api/mall/categories", token=SUB_TOKEN)
check("子店自建分类在本店可见",
      any(c.get("id") == SUB_CAT_ID for c in (data_of((st, r)) or [])), r)
st, r = call("GET", "/api/mall/categories")
check("平台分类树看不到子店自建分类",
      all(c.get("id") != SUB_CAT_ID for c in (data_of((st, r)) or [])), r)

st, r = call("GET", "/api/admin/refund-reasons", token=SUB_TOKEN)
reasons = data_of((st, r)) or []
check("本店售后原因 10 条", len(reasons) == 10, len(reasons))

st, r = call("GET", "/api/admin/freight-rule", token=SUB_TOKEN)
freight = data_of((st, r)) or {}
check("本店运费规则 99 元免运费", money(freight.get("freeThreshold")) == 99.0, freight)

st, r = call("GET", "/api/mall/member-levels", token=SUB_TOKEN)
levels = data_of((st, r)) or []
check("本店会员等级 4 档", len(levels) == 4, len(levels))

st, r = call("GET", "/api/mall/sign-in/rule", token=SUB_TOKEN)
sign = data_of((st, r)) or {}
check("本店签到规则 5 分 / 7 天 / 20 分",
      sign.get("basePoints") == 5 and sign.get("cycleDays") == 7
      and sign.get("cycleBonus") == 20 and bool(sign.get("text")), sign)

st, r = call("GET", "/api/mall/comment-reward", token=SUB_TOKEN)
reward = data_of((st, r)) or {}
check("本店评价奖励 10 + 20", reward.get("basePoints") == 10 and reward.get("imagePoints") == 20, reward)

st, r = call("GET", "/api/admin/stocktake-reasons", token=SUB_TOKEN)
st_reasons = data_of((st, r)) or []
check("本店盘点原因 8 条", len(st_reasons) == 8, len(st_reasons))

st, r = call("GET", "/api/mall/promotions", token=SUB_TOKEN)
check("开业满减默认停用，进行中活动为空", code_of((st, r)) == 0 and not (data_of((st, r)) or []), r)

st, r = call("POST", "/api/admin/tenants/99999999/bootstrap", token=ADMIN)
check("初始化不存在的店铺报「店铺不存在」",
      code_of((st, r)) != 0 and "店铺不存在" in msg_of((st, r)), r)

# ---------- F. 编辑店铺资料 ----------
print("== F. 编辑店铺资料 ==")
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}", {
    "name": "E2E 甲店（改名）", "contact": "李四", "phone": "13900001111",
    "expireAt": "2027-12-31T23:59:59", "remark": "到期有值",
}, token=ADMIN)
edited = data_of((st, r)) or {}
check("编辑改名与联系方式生效",
      code_of((st, r)) == 0 and edited.get("name") == "E2E 甲店（改名）"
      and edited.get("contact") == "李四", edited)
check("编辑不改编码", edited.get("code") == CODE_A.lower(), edited)
check("编辑写入到期时间", str(edited.get("expireAt") or "").startswith("2027-12-31"), edited)
check("有到期时间且未到期时 expired=false", edited.get("expired") is False, edited)

st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}", {"name": "改回长期"}, token=ADMIN)
check("清空到期时间回到长期", code_of((st, r)) == 0 and not (data_of((st, r)) or {}).get("expireAt"), r)
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}", {"name": ""}, token=ADMIN)
check("编辑时名称空白被拒", code_of((st, r)) != 0, r)
st, r = call("PUT", "/api/admin/tenants/99999999", {"name": "不存在"}, token=ADMIN)
check("编辑不存在的店铺报「店铺不存在」",
      code_of((st, r)) != 0 and "店铺不存在" in msg_of((st, r)), r)

# ---------- G. 启停联动 ----------
print("== G. 启停联动 ==")
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}/status", {"status": 0}, token=ADMIN)
check("停用店铺成功", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 0, r)
code, r = admin_login(CODE_A)
check("停用后店铺管理员登录被拒（统一文案）",
      code != 0 and "店铺不存在或已停用" in msg_of((code, r)), r)
st, r = call("POST", "/api/member/auth/login",
             {"phone": phone, "password": "pass1234", "tenantCode": CODE_A})
check("停用后会员登录被拒", code_of((st, r)) != 0 and "店铺不存在或已停用" in msg_of((st, r)), r)
st, r = call("GET", f"/api/mall/tenant?code={CODE_A}")
check("停用后公开查店被拒", code_of((st, r)) != 0 and "店铺不存在或已停用" in msg_of((st, r)), r)
st, r = call("GET", "/api/admin/tenants?status=0", token=ADMIN)
off = data_of((st, r)) or []
check("列表 status=0 能看到停用店", any(x.get("id") == SHOP_ID for x in off), off[:2])
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}/status", {"status": 0}, token=ADMIN)
check("重复停用幂等成功", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 0, r)
st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}/status", {"status": 2}, token=ADMIN)
check("状态非法报「状态只能是 0 或 1」",
      code_of((st, r)) != 0 and "状态只能是 0 或 1" in msg_of((st, r)), r)

st, r = call("PUT", f"/api/admin/tenants/{SHOP_ID}/status", {"status": 1}, token=ADMIN)
check("重新启用成功", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1, r)
code, r = admin_login(CODE_A)
check("启用后店铺管理员恢复登录", code == 0, r)
st, r = call("PUT", "/api/admin/tenants/0/status", {"status": 0}, token=ADMIN)
check("平台自营不可停用",
      code_of((st, r)) != 0 and "平台自营店铺不可停用" in msg_of((st, r)), r)

st, r = call("POST", f"/api/admin/tenants/{SHOP_B_ID}/bootstrap", token=ADMIN)
check("第二家店初始化成功", code_of((st, r)) == 0, r)
call("PUT", f"/api/admin/tenants/{SHOP_B_ID}/status", {"status": 0}, token=ADMIN)
st, r = call("POST", f"/api/admin/tenants/{SHOP_B_ID}/bootstrap", token=ADMIN)
check("停用店不能初始化（先启用再初始化）",
      code_of((st, r)) != 0 and "店铺已停用" in msg_of((st, r)), r)
call("PUT", f"/api/admin/tenants/{SHOP_B_ID}/status", {"status": 1}, token=ADMIN)

# ---------- H. 关键词搜索 ----------
print("== H. 关键词搜索 ==")
st, r = call("GET", f"/api/admin/tenants?keyword={TAG}_a", token=ADMIN)
rows = data_of((st, r)) or []
check("keyword 命中店铺编码", len(rows) == 1 and rows[0].get("id") == SHOP_ID, rows[:1])
st, r = call("GET", "/api/admin/tenants?keyword=" + urllib.request.quote("改回长期"), token=ADMIN)
rows = data_of((st, r)) or []
check("keyword 命中店铺名称", any(x.get("id") == SHOP_ID for x in rows), rows[:2])
st, r = call("GET", f"/api/admin/tenants?keyword=nomatch_{TAG}", token=ADMIN)
check("keyword 无匹配返回空数组", data_of((st, r)) == [], r)

# ---------- I. 清理测试店铺 ----------
print("== I. 清理测试店铺 ==")
if CREATED_IDS:
    ids = ",".join(str(i) for i in CREATED_IDS)
    cleaned = db_exec(";".join([
        f"DELETE FROM pms_category WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_freight_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member_level WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_sign_in_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_comment_reward_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_refund_reason WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_promotion_tier WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_promotion WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_user WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_tenant WHERE id IN ({ids})",
    ]))
    if cleaned:
        st, r = call("GET", f"/api/admin/tenants?keyword={TAG}", token=ADMIN)
        left = data_of((st, r)) or []
        check("清理后列表不再含 e2e 店铺", not left, left[:2])
    else:
        print("[SKIP] 未连上 MySQL，跳过测试店铺清理（下次 down -v 会一并清掉）")
else:
    print("[SKIP] 没有成功建店，无需清理")

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
