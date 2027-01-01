#!/usr/bin/env python3
"""M34 会员签到回归（接口层，覆盖权限 / 公开规则 / 规则维护 / 首签 / 连签与周期奖励 / 成长值隔离 / 今日人数 / 三端一致）。

覆盖：
  权限   —— 匿名/游客/会员访问签到与规则管理接口的边界
  公开   —— 规则字段、单日上限、文案、启停
  维护   —— 保存生效、两种单项奖励文案、两项全 0 与周期/名称/排序越界校验
  首签   —— 得分、面板快照、余额与流水、重复签到幂等
  连签   —— 第 3 天、第 7 天拿周期奖励、第 8 天回到基础值、断签归 1
  隔离   —— 只加积分余额、不加成长值、不升级
  人数   —— 管理端 todayCount 随当日签到增加
  一致   —— 公开文案与管理端预览、面板与公开规则、记录数与累计天数

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo
    export YICHEN_ADMIN_PASSWORD=...（初始管理员密码，不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（造连签历史用，缺 docker 时跳过相关断言）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import date, timedelta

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
    """手机号 = 138 + TAG 末 6 位 + 2 位自增序号（正好 11 位）。

    早期写法用 random.randint(100, 999) 拼 12 位再截断，随机位末位被截掉，
    实际只有 90 种后缀；单脚本注册 8 个会员就有约 27% 概率撞号导致注册失败
    （CI 上偶发「未签会员 nextPoints 等于基础积分」挂掉即此原因）。
    """
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"138{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc123456", "nickname": f"签到{prefix}"})
    data = data_of((0, r)) or {}
    return phone, data.get("accessToken"), (data.get("member") or {}).get("id")


def new_guest():
    client_id = f"signin-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return (data_of((0, r)) or {}).get("token")


def panel(token):
    return data_of(call("GET", "/api/member/sign-in", token=token)) or {}


def sign_in(token):
    return call("POST", "/api/member/sign-in", None, token=token)


def points_of(token):
    return data_of(call("GET", "/api/member/points", token=token)) or {}


def sign_logs(token):
    return (data_of(call("GET", "/api/member/points/logs?pageNo=1&pageSize=20&type=6", token=token)) or {}) \
        .get("records") or []


def public_rule():
    return data_of(call("GET", "/api/mall/sign-in/rule")) or {}


def admin_rule(token=None):
    return data_of(call("GET", "/api/admin/sign-in-rule", token=token or ADMIN)) or {}


def put_rule(body):
    return call("PUT", "/api/admin/sign-in-rule", body, ADMIN)


def seed_history(member_id, anchor, gaps):
    """给会员补历史签到：gaps = [(距今天数, continuous_days), ...]，直接落库（与既有 e2e 造数方式一致）。"""
    ok = True
    for offset, continuous in gaps:
        day = (anchor - timedelta(days=offset)).isoformat()
        ok = db_exec(
            f"INSERT IGNORE INTO ums_member_sign_in "
            f"(tenant_id, member_id, sign_date, continuous_days, base_points, bonus_points, reward_points) "
            f"VALUES (0, {member_id}, '{day}', {continuous}, 5, 0, 5)") and ok
    return ok


print("=" * 60)
print("易宸商城 · 会员签到回归（M34）")
print("=" * 60)

# ---------- 0. 身份与复位规则 ----------
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, r)) or {}).get("accessToken")
check("管理员登录成功", bool(ADMIN), str(r)[:140])

GUEST = new_guest()
check("游客令牌签发", bool(GUEST))

MEMBERS = {}
for name in ("首签", "连三", "连七", "连八", "断签", "停用", "人数"):
    phone, token, mid = new_member(name)
    MEMBERS[name] = {"phone": phone, "token": token, "id": mid}
check("七个测试会员注册成功", all(m["token"] and m["id"] for m in MEMBERS.values()),
      {k: v["id"] for k, v in MEMBERS.items()})

M1 = MEMBERS["首签"]["token"]
SEED = {"name": "每日签到", "basePoints": 5, "cycleDays": 7, "cycleBonus": 20, "sortNo": 10, "enabled": 1}
st, r = put_rule(SEED)
check("规则复位为种子（5 / 7 / 20 启用）", code_of((st, r)) == 0, str(r)[:140])
base_rule = admin_rule()
BASE_POINTS = int(base_rule.get("basePoints") or 5)
CYCLE_DAYS = int(base_rule.get("cycleDays") or 7)
CYCLE_BONUS = int(base_rule.get("cycleBonus") or 20)
TODAY = date.fromisoformat(panel(M1).get("today") or date.today().isoformat())
print(f"    规则：基础 {BASE_POINTS} / 周期 {CYCLE_DAYS} 天 +{CYCLE_BONUS}；今天 {TODAY}")

# ---------- A. 权限边界 ----------
st, r = call("GET", "/api/mall/sign-in/rule")
check("匿名可读公开签到规则", code_of((st, r)) == 0, str(r)[:140])
st, r = call("GET", "/api/member/sign-in")
check("匿名访问签到面板被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/member/sign-in", token=GUEST)
check("游客访问签到面板被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("POST", "/api/member/sign-in", None, GUEST)
check("游客签到被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/admin/sign-in-rule")
check("匿名访问规则管理被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/admin/sign-in-rule", token=M1)
check("会员访问规则管理被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])
st, r = call("PUT", "/api/admin/sign-in-rule", SEED, M1)
check("会员改签到规则被拒", st in (401, 403) or code_of((st, r)) not in (0, None), str(r)[:140])

# ---------- B. 公开规则 ----------
pub = public_rule()
check("公开规则字段齐全", {"enabled", "basePoints", "cycleDays", "cycleBonus", "maxDailyPoints", "text"} <= set(pub),
      pub)
check("公开规则单日上限 = 基础 + 周期奖励",
      int(pub.get("maxDailyPoints") or 0) == BASE_POINTS + CYCLE_BONUS, pub)
check("公开规则双奖励文案", str(BASE_POINTS) in (pub.get("text") or "")
      and str(CYCLE_BONUS) in (pub.get("text") or "") and str(CYCLE_DAYS) in (pub.get("text") or ""), pub.get("text"))
check("公开规则带启用标记", bool(pub.get("enabled")) is True, pub)
st, r = call("GET", "/api/mall/sign-in/rule?x=1")
check("公开规则忽略未知查询参数", code_of((st, r)) == 0, str(r)[:140])

# ---------- C. 规则维护 ----------
adm = admin_rule()
check("管理端规则字段齐全",
      {"id", "name", "basePoints", "cycleDays", "cycleBonus", "sortNo", "enabled",
       "maxDailyPoints", "previewText", "todayCount"} <= set(adm), adm)

st, r = put_rule({"name": "每日签到", "basePoints": 8, "cycleDays": 5, "cycleBonus": 30,
                  "sortNo": 10, "enabled": 1})
saved = admin_rule()
check("保存 8 / 5 / 30 生效", code_of((st, r)) == 0
      and int(saved.get("basePoints")) == 8 and int(saved.get("cycleBonus")) == 30, saved)
check("单日上限随规则重算", int(saved.get("maxDailyPoints") or 0) == 38, saved.get("maxDailyPoints"))
check("公开规则同步新值", int(public_rule().get("basePoints") or 0) == 8, public_rule())

st, r = put_rule({"name": "仅基础", "basePoints": 6, "cycleDays": 7, "cycleBonus": 0, "enabled": 1})
check("只配基础奖励保存成功", code_of((st, r)) == 0, str(r)[:140])
check("只配基础时文案不提周期", admin_rule().get("previewText") == "每天签到 +6 积分", admin_rule().get("previewText"))

st, r = put_rule({"name": "仅周期", "basePoints": 0, "cycleDays": 5, "cycleBonus": 10, "enabled": 1})
check("只配周期奖励保存成功", code_of((st, r)) == 0, str(r)[:140])
check("只配周期时文案只有周期", admin_rule().get("previewText") == "连签 5 天可得 10 积分", admin_rule().get("previewText"))

st, r = put_rule({"name": "双零", "basePoints": 0, "cycleDays": 7, "cycleBonus": 0, "enabled": 1})
check("两项奖励全 0 被拒", code_of((st, r)) not in (0, None) and "至少一项" in msg_of((st, r)), str(r)[:140])
st, r = put_rule({"name": "周期零", "basePoints": 5, "cycleDays": 0, "cycleBonus": 20, "enabled": 1})
check("周期 0 天被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = put_rule({"name": "周期超限", "basePoints": 5, "cycleDays": 31, "cycleBonus": 20, "enabled": 1})
check("周期 31 天被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = put_rule({"name": "", "basePoints": 5, "cycleDays": 7, "cycleBonus": 20, "enabled": 1})
check("规则名称为空被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = put_rule({"name": "名" * 33, "basePoints": 5, "cycleDays": 7, "cycleBonus": 20, "enabled": 1})
check("规则名称超过 32 字被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = put_rule({"name": "排序越界", "basePoints": 5, "cycleDays": 7, "cycleBonus": 20,
                  "sortNo": -1, "enabled": 1})
check("排序 -1 被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = put_rule({"name": "排序越界", "basePoints": 5, "cycleDays": 7, "cycleBonus": 20,
                  "sortNo": 10000, "enabled": 1})
check("排序 10000 被拒", code_of((st, r)) not in (0, None), str(r)[:140])
st, r = put_rule({"name": "负奖励", "basePoints": -1, "cycleDays": 7, "cycleBonus": 20, "enabled": 1})
check("负基础奖励被拒", code_of((st, r)) not in (0, None), str(r)[:140])

st, r = put_rule(SEED)
check("规则复位为种子", code_of((st, r)) == 0, str(r)[:140])

# ---------- D. 首发签到 ----------
before_pts = points_of(M1)
before_bal = int(before_pts.get("points") or 0)
before_growth = int(before_pts.get("growth") or 0)
st, r = sign_in(M1)
first = data_of((st, r)) or {}
check("首次签到成功", code_of((st, r)) == 0 and bool(first), str(r)[:160])
check("首次得基础积分", int(first.get("points") or 0) == BASE_POINTS
      and int(first.get("basePoints") or 0) == BASE_POINTS, first)
check("首次无周期奖励", int(first.get("bonusPoints") or 0) == 0, first)
check("首次连续天数为 1", int(first.get("continuousDays") or 0) == 1
      and int(first.get("totalDays") or 0) == 1, first)
check("首次签到后 todaySigned 为真", bool(first.get("todaySigned")) is True, first)

after_first = panel(M1)
check("面板 todaySigned 为真", bool(after_first.get("todaySigned")) is True, after_first)
check("面板当日得分等于基础积分", int(after_first.get("todayPoints") or 0) == BASE_POINTS, after_first)
panel_today = str(after_first.get("today"))
month_dates = [str(d) for d in (after_first.get("monthDates") or [])]
check("面板本月已签 ≥ 1 且含今天", int(after_first.get("monthSignedCount") or 0) >= 1
      and panel_today in month_dates, after_first)
check("下一次周期奖励倒计时正确",
      int(after_first.get("nextBonusDays") or 0) == max(0, CYCLE_DAYS - int(after_first.get("continuousDays") or 0)),
      after_first.get("nextBonusDays"))

after_bal = int(points_of(M1).get("points") or 0)
check("积分余额增加基础积分", after_bal == before_bal + BASE_POINTS, (before_bal, after_bal))
logs = sign_logs(M1)
check("落一条签到流水（type=6）", len(logs) == 1 and int(logs[0].get("points") or 0) == BASE_POINTS, logs[:1])

st, r = sign_in(M1)
check("当日重复签到被拒", code_of((st, r)) not in (0, None) and "已经签到" in msg_of((st, r)), str(r)[:160])
check("重复签到不重复发积分", int(points_of(M1).get("points") or 0) == after_bal)
check("重复签到后记录仍为 1 条", len(sign_logs(M1)) == 1)

# ---------- E. 连签与周期奖励 ----------
M2, ID2 = MEMBERS["连三"]["token"], MEMBERS["连三"]["id"]
seeded = seed_history(ID2, TODAY, [(1, 2), (2, 1)])
check("造连签 2 天历史成功", seeded, "docker 不可用时连签场景整体跳过")
if seeded:
    st, r = sign_in(M2)
    third = data_of((st, r)) or {}
    check("连签第 3 天连续天数为 3", int(third.get("continuousDays") or 0) == 3, third)
    check("连签第 3 天仍只有基础积分", int(third.get("points") or 0) == BASE_POINTS
          and int(third.get("bonusPoints") or 0) == 0, third)
    p3 = panel(M2)
    check("第 3 天后倒计时为周期剩余天数", int(p3.get("nextBonusDays") or 0) == CYCLE_DAYS - 3, p3.get("nextBonusDays"))
    check("第 3 天累计天数为 3", int(p3.get("totalDays") or 0) == 3, p3.get("totalDays"))

M3, ID3 = MEMBERS["连七"]["token"], MEMBERS["连七"]["id"]
seeded = seed_history(ID3, TODAY, [(i, CYCLE_DAYS - i) for i in range(1, CYCLE_DAYS)])
if seeded:
    st, r = sign_in(M3)
    seventh = data_of((st, r)) or {}
    check("连签第 7 天拿到周期奖励", int(seventh.get("continuousDays") or 0) == CYCLE_DAYS
          and int(seventh.get("bonusPoints") or 0) == CYCLE_BONUS, seventh)
    check("第 7 天总积分 = 基础 + 周期奖励",
          int(seventh.get("points") or 0) == BASE_POINTS + CYCLE_BONUS, seventh)
    p7 = panel(M3)
    check("满一轮后倒计时重置为整轮", int(p7.get("nextBonusDays") or 0) == CYCLE_DAYS, p7.get("nextBonusDays"))
    # 造的第 1 天是「今天往前 CYCLE_DAYS-1 天」，跨月时本月只含其中几天（2027-01-01 CI 曾因此红）
    this_month = sum(1 for i in range(CYCLE_DAYS)
                     if (TODAY - timedelta(days=i)).year == TODAY.year
                     and (TODAY - timedelta(days=i)).month == TODAY.month)
    check("满一轮后月签天数统计正确（只算落在本月的天数）",
          int(p7.get("monthSignedCount") or 0) == this_month,
          (p7.get("monthSignedCount"), this_month))

M4, ID4 = MEMBERS["连八"]["token"], MEMBERS["连八"]["id"]
seeded = seed_history(ID4, TODAY, [(i, CYCLE_DAYS + 1 - i) for i in range(1, CYCLE_DAYS + 1)])
if seeded:
    st, r = sign_in(M4)
    eighth = data_of((st, r)) or {}
    check("连签第 8 天连续天数为 8", int(eighth.get("continuousDays") or 0) == CYCLE_DAYS + 1, eighth)
    check("第 8 天不再发周期奖励", int(eighth.get("bonusPoints") or 0) == 0
          and int(eighth.get("points") or 0) == BASE_POINTS, eighth)

M5, ID5 = MEMBERS["断签"]["token"], MEMBERS["断签"]["id"]
seeded = seed_history(ID5, TODAY, [(2, 5)])
if seeded:
    st, r = sign_in(M5)
    broken = data_of((st, r)) or {}
    check("断签后连续天数归 1", int(broken.get("continuousDays") or 0) == 1, broken)
    check("断签后不发周期奖励", int(broken.get("bonusPoints") or 0) == 0, broken)

# ---------- F. 只加余额、不加成长值 ----------
pts1 = points_of(M1)
check("签到不增加成长值", int(pts1.get("growth") or 0) == before_growth, (before_growth, pts1.get("growth")))
check("签到不改会员等级", (pts1.get("levelCode") or pts1.get("level") or "NORMAL") == "NORMAL", pts1)
check("可用积分等于余额（无冻结）",
      int(pts1.get("availablePoints") or 0) == int(pts1.get("points") or 0), pts1)

# ---------- G. 管理端今日人数 ----------
count_before = int(admin_rule().get("todayCount") or 0)
check("管理端返回今日已签人数", count_before >= 3, count_before)
M6, ID6 = MEMBERS["人数"]["token"], MEMBERS["人数"]["id"]
call("POST", "/api/member/sign-in", None, M6)
count_after = int(admin_rule().get("todayCount") or 0)
check("今日已签人数随签到增加", count_after == count_before + 1, (count_before, count_after))

# ---------- H. 停用与恢复 ----------
M7 = MEMBERS["停用"]["token"]
st, r = put_rule({**SEED, "enabled": 0})
check("停用签到规则成功", code_of((st, r)) == 0, str(r)[:140])
closed = public_rule()
check("停用后公开规则各项归零", bool(closed.get("enabled")) is False
      and int(closed.get("basePoints") or 0) == 0 and int(closed.get("maxDailyPoints") or 0) == 0, closed)
check("停用后公开文案为空", (closed.get("text") or "") == "", closed.get("text"))
st, r = sign_in(M7)
check("停用后签到被拒且提示已关闭",
      code_of((st, r)) not in (0, None) and "关闭" in msg_of((st, r)), str(r)[:160])
check("停用后未落签到记录", int(panel(M7).get("totalDays") or 0) == 0, panel(M7).get("totalDays"))

st, r = put_rule(SEED)
check("恢复签到规则成功", code_of((st, r)) == 0, str(r)[:140])
check("恢复后文案复原", public_rule().get("text") == admin_rule().get("previewText"), public_rule().get("text"))
st, r = sign_in(M7)
check("恢复后可正常签到", code_of((st, r)) == 0, str(r)[:160])

# ---------- I. 三端一致 ----------
check("公开规则与管理端预览同源", public_rule().get("text") == admin_rule().get("previewText"),
      (public_rule().get("text"), admin_rule().get("previewText")))
panel_rule = panel(M1).get("rule") or {}
check("面板规则与公开规则一致",
      int(panel_rule.get("basePoints") or 0) == BASE_POINTS
      and int(panel_rule.get("cycleBonus") or 0) == CYCLE_BONUS, panel_rule)
phone_fresh, fresh, _ = new_member("新客")
check("未签会员注册成功", bool(fresh), phone_fresh)
check("未签会员 nextPoints 等于基础积分", int(panel(fresh).get("nextPoints") or 0) == BASE_POINTS, panel(fresh))
if db_query("select 1") is not None:
    rows = db_query(f"select count(*) from ums_member_sign_in where member_id={MEMBERS['首签']['id']}")
    check("落库记录数与面板累计天数一致", rows == str(panel(M1).get("totalDays")), (rows, panel(M1).get("totalDays")))

print("-" * 60)
print(f"共 {len(RESULTS)} 项，通过 {sum(RESULTS)}，失败 {len(RESULTS) - sum(RESULTS)}")
sys.exit(0 if all(RESULTS) else 1)
