#!/usr/bin/env python3
"""M42 店铺生命周期治理回归（接口层，覆盖到期判定 / 续期 / 提醒 / 真实定时任务）。

覆盖：
  权限     —— 未登录 401、子店管理员 403、平台超管可读可写
  到期时间 —— 编辑到期时间（ISO 格式）后列表回显，长期店铺 expireDaysLeft=null
  临期提醒 —— expiring=true 只出「未过期且剩余天数 ≤ 阈值」的店，平台自营与长期店不出现
  到期判定 —— 到期即视为停用：登录被拒、X-Tenant-Code 被拒、公开选店列表消失、管理端仍可见
  巡检任务 —— 以 TENANT_EXPIRE_CHECK_MS=5000 重启 app，等真实定时任务把 status 从 1 写成 0
  续期     —— 起算 max(now, 原到期)、上限 3650 天、平台自营不可续期、默认不自动启用
  跨店看板 —— 每行回显 expireAt/expireDaysLeft/expiringSoon，total.todos.expiringShops 与之一致

前置：
    ./scripts/dev.sh start                       # 或用 bash scripts/ci-e2e.sh 跑全量
    export YICHEN_ADMIN_PASSWORD=...             # 平台超管密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
    export YICHEN_SKIP_APP_RESTART=1             # 跳过定时任务段落（本地不想重启容器时）

说明：本套会 `docker compose up -d --no-deps --force-recreate app` 两次（带短轮询 / 恢复默认），
只重建 app 容器不动数据卷，结束前一定恢复默认巡检间隔。
"""
import base64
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
REDIS_CONTAINER = os.environ.get("YICHEN_REDIS_CONTAINER", "yichen-mall-redis-1")
SKIP_RESTART = os.environ.get("YICHEN_SKIP_APP_RESTART") == "1"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（平台超管密码）")

RESULTS = []
TAG = f"{int(time.time()) % 1000000:06d}"
CODE_A = f"e2e_exp_a_{TAG}"
CODE_B = f"e2e_exp_b_{TAG}"
CODE_LONG = f"e2e_exp_c_{TAG}"
SUB_ADMIN = "expboss"
SUB_PWD = "exp123456"
CREATED_IDS = []
CREATED_CODES = [CODE_A, CODE_B, CODE_LONG]
ADMIN = ""
SHOP_A = None
SHOP_B = None


def call(method, path, body=None, token=None, tenant=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if tenant:
        req.add_header("X-Tenant-Code", tenant)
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


def jwt_tid(token):
    payload = token.split(".")[1]
    payload += "=" * (-len(payload) % 4)
    return json.loads(base64.urlsafe_b64decode(payload)).get("tid")


def admin_login(username=ADMIN_USER, password=None):
    st, r = call("POST", "/api/auth/login", {"username": username, "password": password or ADMIN_PASSWORD})
    return ((data_of((st, r)) or {}).get("accessToken")) or "", (st, r)


def iso(value):
    """接受 struct_time 或 datetime，返回后端要求的 ISO 时间（带 T、无微秒）。"""
    if hasattr(value, "strftime"):
        return value.strftime("%Y-%m-%dT%H:%M:%S")
    return time.strftime("%Y-%m-%dT%H:%M:%S", value)


def now_local():
    return time.time()


def db_exec(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "--default-character-set=utf8mb4",
             "-uroot", "-D", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=60)
        return out.returncode == 0
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


def db_int(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-N", "-B",
             "-uroot", "-D", "yichen_mall", "-e", sql],
            capture_output=True, text=True, timeout=30)
        return out.stdout.strip()
    except (FileNotFoundError, subprocess.SubprocessError):
        return ""


def redis_del(pattern):
    try:
        scan = subprocess.run(
            ["docker", "exec", REDIS_CONTAINER, "redis-cli", "--scan", "--pattern", pattern],
            capture_output=True, text=True, timeout=30)
        for key in [k for k in scan.stdout.split() if k]:
            subprocess.run(["docker", "exec", REDIS_CONTAINER, "redis-cli", "DEL", key],
                           capture_output=True, timeout=10)
        return True
    except (FileNotFoundError, subprocess.SubprocessError):
        return False


def wait_ping(seconds=240):
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(BASE + "/api/ping", timeout=3) as r:
                if r.status == 200:
                    return True
        except Exception:
            pass
        time.sleep(2)
    return False


def recreate_app(env_extra=None):
    """只重建 app 容器（不动数据卷与其它服务），env_extra 覆盖 compose 里的默认值。"""
    env = dict(os.environ)
    env.pop("TENANT_EXPIRE_CHECK_MS", None)
    env.update(env_extra or {})
    done = subprocess.run(
        ["docker", "compose", "up", "-d", "--no-deps", "--force-recreate", "app"],
        cwd=ROOT, env=env, capture_output=True, text=True, timeout=300)
    if done.returncode != 0:
        print(done.stdout[-800:], done.stderr[-800:])
    return done.returncode == 0 and wait_ping()


def tenant_row(code):
    st, r = call("GET", "/api/admin/tenants", token=ADMIN)
    for row in data_of((st, r)) or []:
        if row.get("code") == code:
            return row
    return None


def days_from_now(iso_text):
    """把 ISO 到期时间换算成距今秒数，用于断言「剩余天数」量级。"""
    try:
        return (time.mktime(time.strptime(iso_text, "%Y-%m-%dT%H:%M:%S")) - now_local()) / 86400
    except Exception:
        return -999


def create_shop(code, name):
    st, r = call("POST", "/api/admin/tenants", {
        "code": code, "name": name, "contact": "到期用例",
        "adminUsername": SUB_ADMIN, "adminPassword": SUB_PWD,
    }, token=ADMIN)
    data = data_of((st, r)) or {}
    if isinstance(data.get("id"), int):
        CREATED_IDS.append(data["id"])
    return data.get("id"), (st, r)


def set_expire(shop_id, name, iso_text):
    body = {"name": name, "contact": "到期用例"}
    if iso_text is not None:
        body["expireAt"] = iso_text
    return call("PUT", f"/api/admin/tenants/{shop_id}", body, token=ADMIN)


# ---------- A. 权限 ----------
print("== A. 权限与基线 ==")
st, r = call("GET", "/api/admin/tenants")
check("未登录读店铺列表 → 401", st == 401, (st, r))

ADMIN, pair = admin_login()
check("平台超管登录成功", code_of(pair) == 0 and bool(ADMIN), pair)

st, r = call("POST", "/api/admin/tenants/0/renew", {"days": 30})
check("未登录调续期 → 401", st == 401, (st, r))

# ---------- B. 建店并写到期时间 ----------
print("== B. 新建三店：临期 / 到期 / 长期 ==")
ID_A, pair_a = create_shop(CODE_A, "到期 A 店")
check("新建临期 A 店成功", isinstance(ID_A, int), pair_a)
ID_B, pair_b = create_shop(CODE_B, "到期 B 店")
check("新建到期 B 店成功", isinstance(ID_B, int), pair_b)
ID_LONG, pair_c = create_shop(CODE_LONG, "长期 C 店")
check("新建长期 C 店成功", isinstance(ID_LONG, int), pair_c)

st, r = call("POST", "/api/auth/login",
             {"username": SUB_ADMIN, "password": SUB_PWD, "tenantCode": CODE_A})
SUB_TOKEN = ((data_of((st, r)) or {}).get("accessToken")) or ""
check("子店管理员登录成功且 tid 绑店铺",
      bool(SUB_TOKEN) and jwt_tid(SUB_TOKEN) == ID_A if SUB_TOKEN else False,
      jwt_tid(SUB_TOKEN) if SUB_TOKEN else (st, r))

st, r = call("GET", "/api/admin/tenants", token=SUB_TOKEN)
check("子店管理员读店铺列表 → 403 专用文案",
      code_of((st, r)) == 403 and msg_of((st, r)) == "仅平台超管可管理店铺", r)

# A 店 5 天后到期（临期）；B 店昨天已到期；C 店不设到期时间（长期）
FUTURE_ISO = iso(time.localtime(time.time() + 5 * 86400))
PAST_ISO = iso(time.localtime(time.time() - 86400))
st, r = put_a = set_expire(ID_A, "到期 A 店", FUTURE_ISO)
row_a = (data_of((st, r)) or {})
check("编辑到期时间为 5 天后成功", code_of((st, r)) == 0 and row_a.get("expireAt") == FUTURE_ISO, r)
check("临期店 expireDaysLeft=5、expiringSoon=true、expired=false",
      row_a.get("expireDaysLeft") == 5 and row_a.get("expiringSoon") is True
      and row_a.get("expired") is False, row_a)
check("临期店此时仍可用（status=1）", row_a.get("status") == 1, row_a)

st, r = set_expire(ID_B, "到期 B 店", PAST_ISO)
row_b = (data_of((st, r)) or {})
check("到期 B 店写过去时间成功，expired=true、expireDaysLeft=0",
      code_of((st, r)) == 0 and row_b.get("expired") is True
      and row_b.get("expireDaysLeft") == 0 and row_b.get("expiringSoon") is False, row_b)
check("到期但巡检未跑到时 status 仍是 1（到期判定不依赖任务）",
      row_b.get("status") == 1, row_b)

row_c = tenant_row(CODE_LONG) or {}
check("长期店 expireDaysLeft=null、expiringSoon=false、expired=false",
      row_c.get("expireAt") is None and row_c.get("expireDaysLeft") is None
      and row_c.get("expiringSoon") is False and row_c.get("expired") is False, row_c)

# ---------- C. 临期筛选 ----------
print("== C. 临期筛选 ==")
st, r = call("GET", "/api/admin/tenants?expiring=true", token=ADMIN)
codes = [x.get("code") for x in (data_of((st, r)) or [])]
check("expiring=true 命中临期 A 店", CODE_A in codes, codes)
check("expiring=true 不含已到期的 B 店", CODE_B not in codes, codes)
check("expiring=true 不含长期 C 店", CODE_LONG not in codes, codes)
check("expiring=true 不含平台自营", "plat" not in codes, codes)

st, r = call("GET", "/api/admin/tenants?expiring=false", token=ADMIN)
all_codes = [x.get("code") for x in (data_of((st, r)) or [])]
check("expiring=false 等同不过滤（三店都在）",
      all(x in all_codes for x in CREATED_CODES), all_codes)

st, r = call("GET", f"/api/admin/tenants?keyword={CODE_A}&expiring=true", token=ADMIN)
rows = data_of((st, r)) or []
check("keyword 与 expiring 叠加生效（只 1 行）",
      len(rows) == 1 and rows[0].get("code") == CODE_A, rows)

# ---------- D. 到期即视为停用 ----------
print("== D. 到期即视为停用 ==")
st, r = call("POST", "/api/auth/login",
             {"username": SUB_ADMIN, "password": SUB_PWD, "tenantCode": CODE_B})
check("到期店管理员登录被拒（统一文案）",
      code_of((st, r)) != 0 and msg_of((st, r)) == "店铺不存在或已停用", r)

st, r = call("POST", "/api/mall/guest", {}, tenant=CODE_B)
check("到期店取游客会话被拒", code_of((st, r)) != 0 and msg_of((st, r)) == "店铺不存在或已停用", r)

st, r = call("GET", "/api/mall/spus?pageSize=1", tenant=CODE_B)
check("到期店浏览商品被拒（X-Tenant-Code 生效）",
      code_of((st, r)) != 0 and msg_of((st, r)) == "店铺不存在或已停用", r)

st, r = call("GET", "/api/mall/tenants")
public_codes = [x.get("code") for x in (data_of((st, r)) or [])]
check("到期店不出现在公开选店列表", CODE_B not in public_codes, public_codes)
check("临期店仍在公开选店列表（未到期就照常营业）", CODE_A in public_codes, public_codes)
check("长期店在公开选店列表", CODE_LONG in public_codes, public_codes)

st, r = call("GET", f"/api/mall/tenant?code={CODE_B}")
check("公开按编码查到期店 → 400 统一文案",
      code_of((st, r)) == 400 and msg_of((st, r)) == "店铺不存在或已停用", r)

st, r = call("GET", "/api/admin/tenants?keyword=" + CODE_B, token=ADMIN)
rows = data_of((st, r)) or []
check("管理端仍能看到到期店（面板不隐藏）",
      len(rows) == 1 and rows[0].get("expired") is True, rows)

# ---------- E. 续期 ----------
print("== E. 续期 ==")
st, r = call("POST", "/api/admin/tenants/0/renew", {"days": 30}, token=ADMIN)
check("平台自营不可续期",
      code_of((st, r)) != 0 and "平台自营店铺长期有效" in msg_of((st, r)), r)

st, r = call("POST", f"/api/admin/tenants/{ID_B}/renew", {"days": 0}, token=ADMIN)
check("续期天数 0 被拒（1~3650）",
      code_of((st, r)) != 0 and "1~3650" in msg_of((st, r)), r)
st, r = call("POST", f"/api/admin/tenants/{ID_B}/renew", {"days": 3651}, token=ADMIN)
check("续期天数 3651 被拒（上限 3650）",
      code_of((st, r)) != 0 and "1~3650" in msg_of((st, r)), r)
st, r = call("POST", f"/api/admin/tenants/{ID_B}/renew", {"enable": True}, token=ADMIN)
check("缺 days 被拒（必填校验）", code_of((st, r)) != 0, r)

st, r = call("POST", f"/api/admin/tenants/{ID_B}/renew", {"days": 30}, token=ADMIN)
renewed = data_of((st, r)) or {}
check("已到期店铺续期 30 天成功", code_of((st, r)) == 0, r)
check("续期从「现在」起算 → expireDaysLeft=30、expiringSoon=true（阈值含等号）",
      renewed.get("expireDaysLeft") == 30 and renewed.get("expiringSoon") is True
      and renewed.get("expired") is False, renewed)
check("默认不自动启用：续期后 status 仍是 1（本店未被任务停用，所以无需启用）",
      renewed.get("status") == 1, renewed)

st, r = call("PUT", f"/api/admin/tenants/{ID_A}", {"name": "到期 A 店", "expireAt": FUTURE_ISO},
             token=ADMIN)
before = (data_of((st, r)) or {}).get("expireAt")
st, r = call("POST", f"/api/admin/tenants/{ID_A}/renew", {"days": 10}, token=ADMIN)
after = (data_of((st, r)) or {}).get("expireAt")
check("提前续期不抹掉剩余时间（原到期 + 10 天）",
      code_of((st, r)) == 0 and days_from_now(after) >= 14.9 and after > before,
      {"before": before, "after": after})

st, r = call("POST", f"/api/admin/tenants/{ID_B}/renew", {"days": 3650}, token=ADMIN)
check("续期后到期时间超过 3650 天被拒",
      code_of((st, r)) != 0 and "3650" in msg_of((st, r)), r)

st, r = call("PUT", f"/api/admin/tenants/{ID_A}/status", {"status": 0}, token=ADMIN)
check("先手动停用 A 店", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 0, r)
st, r = call("POST", f"/api/admin/tenants/{ID_A}/renew", {"days": 30, "enable": True}, token=ADMIN)
check("续期 + enable=true 同时恢复启用",
      code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1, r)

# ---------- F. 跨店看板回显 ----------
print("== F. 跨店看板回显 ==")
st, r = call("GET", "/api/admin/dashboard/shops?days=7", token=ADMIN)
view = data_of((st, r)) or {}
shops = view.get("shops") or []
dash_a = next((x for x in shops if x.get("code") == CODE_A), {}) or {}
dash_b = next((x for x in shops if x.get("code") == CODE_B), {}) or {}
check("看板行带 expireAt / expireDaysLeft / expiringSoon 三字段",
      {"expireAt", "expireDaysLeft", "expiringSoon"} <= set(dash_a), sorted(dash_a))
check("看板行天数与店铺列表同口径（A 店续期后 ≥ 35 天）",
      isinstance(dash_a.get("expireDaysLeft"), int) and dash_a["expireDaysLeft"] >= 35, dash_a)
check("看板行 B 店续期 30 天后 expiringSoon=true",
      dash_b.get("expiringSoon") is True, dash_b)
total = view.get("total") or {}
todos = total.get("todos") or {}
expected = sum(1 for x in shops if x.get("expiringSoon"))
check("total.todos.expiringShops 等于临期店铺行数",
      todos.get("expiringShops") == expected, {"todos": todos, "expected": expected})

# ---------- G. 真实定时任务把 status 写实 ----------
print("== G. 到期巡检任务（真实调度）==")
ID_TASK, pair_t = create_shop(f"e2e_exp_t_{TAG}", "巡检 T 店")
check("新建巡检 T 店成功", isinstance(ID_TASK, int), pair_t)
set_expire(ID_TASK, "巡检 T 店", iso(time.localtime(time.time() - 3600)))
row_t = tenant_row(f"e2e_exp_t_{TAG}") or {}
check("巡检前 T 店 status=1 但 expired=true",
      row_t.get("status") == 1 and row_t.get("expired") is True, row_t)

if SKIP_RESTART:
    print("[SKIP] YICHEN_SKIP_APP_RESTART=1：跳过 app 重启，未验证真实定时任务")
else:
    ok = recreate_app({"TENANT_EXPIRE_CHECK_MS": "5000"})
    check("以 5s 巡检间隔重启 app 并恢复就绪", ok)
    ADMIN, pair = admin_login()
    check("重启后平台超管可登录", code_of(pair) == 0 and bool(ADMIN), pair)

    stop_written = False
    for _ in range(20):
        time.sleep(2)
        status = db_int(f"SELECT status FROM sys_tenant WHERE code = 'e2e_exp_t_{TAG}'")
        if status == "0":
            stop_written = True
            break
    check("定时任务把到期店的 status 从 1 写成 0", stop_written, status)

    row_t = tenant_row(f"e2e_exp_t_{TAG}") or {}
    check("写实后管理端 status=0 且 expired=true",
          row_t.get("status") == 0 and row_t.get("expired") is True, row_t)

    st, r = call("POST", "/api/auth/login",
                 {"username": SUB_ADMIN, "password": SUB_PWD, "tenantCode": f"e2e_exp_t_{TAG}"})
    check("写实后该店登录被拒（与到期判定同一文案）",
          code_of((st, r)) != 0 and msg_of((st, r)) == "店铺不存在或已停用", r)

    st, r = call("POST", f"/api/admin/tenants/{ID_TASK}/renew", {"days": 30}, token=ADMIN)
    check("续期后到期时间回到 30 天后",
          (data_of((st, r)) or {}).get("expireDaysLeft") == 30, r)
    check("续期默认不启用：status 仍为 0（任务已写实）",
          (data_of((st, r)) or {}).get("status") == 0, data_of((st, r)))
    st, r = call("POST", f"/api/admin/tenants/{ID_TASK}/renew", {"days": 30, "enable": True},
                 token=ADMIN)
    check("再续期并 enable=true 后恢复启用",
          (data_of((st, r)) or {}).get("status") == 1, r)

    restored = recreate_app()
    check("巡检间隔恢复默认（600000ms）并重启就绪", restored)
    ADMIN, pair = admin_login()
    check("恢复默认后平台超管仍可登录", code_of(pair) == 0 and bool(ADMIN), pair)

# ---------- H. 清理 ----------
print("== H. 清理测试店铺 ==")
if CREATED_IDS:
    ids = ",".join(str(i) for i in CREATED_IDS)
    cleaned = db_exec(";".join([
        f"DELETE FROM oms_pay_record WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_item WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_package_item WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order_package WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_order WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_stock_log WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_sku WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_spu WHERE tenant_id IN ({ids})",
        f"DELETE FROM pms_category WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_freight_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member_level WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_point_account WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_point_log WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_sign_in_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_comment_reward_rule WHERE tenant_id IN ({ids})",
        f"DELETE FROM oms_refund_reason WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_promotion_tier WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_promotion WHERE tenant_id IN ({ids})",
        f"DELETE FROM mkt_user_coupon WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_user WHERE tenant_id IN ({ids})",
        f"DELETE FROM ums_member WHERE tenant_id IN ({ids})",
        f"DELETE FROM sys_tenant WHERE id IN ({ids})",
    ]))
    if cleaned:
        st, r = call("GET", "/api/admin/tenants", token=ADMIN)
        left = [x.get("code") for x in (data_of((st, r)) or [])
                if x.get("code") in CREATED_CODES or x.get("code") == f"e2e_exp_t_{TAG}"]
        check("清理后店铺列表不再含 e2e 店铺", not left, left)
        redis_del(f"yichen:cart:*:{TAG}*")
    else:
        print("[SKIP] 未连上 MySQL，跳过测试店铺清理（下次 down -v 会一并清掉）")
else:
    print("[SKIP] 没有成功建店，无需清理")

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
