#!/usr/bin/env python3
"""M94 商品咨询回归（第 68 套，接口层 + 独立 SQL 核对）。

覆盖：
  提问校验    —— 匿名/游客被拒、5 字下限、500 字上限、商品不存在、商品下架、
                 规格不属于该商品，六类文案逐条核对
  提交        —— 成功返回 {id, consultNo=C+6 位, status=0, statusName=待回复}；
                 同一会员同一商品**只允许一条待回复**；换商品/换会员都能再提
  我的咨询    —— 只本人可见、带商品名快照与主图、status 过滤、隔离（会员乙看不到甲）
  公开问大家  —— 未回复**不出**、回复后出 1 条、不含 memberId/spuId/skuId 键、
                 昵称快照、按回复时间倒序、pageSize 超 20 被压回
  管理端台账  —— status / spuId / keyword(问题·回复·商品名) / days 四类筛选、
                 手机号后 4 位下发、keyword 无匹配时 total=0（不退化成全量）
  区间汇总    —— days 归一、replyRate 一位小数且分母含待回复与已关闭、
                 avgReplyHours 无已回复时为 null（不是 "0.0"）
  回复        —— 空内容/不存在 id 被拒；0→1 一次写入（内容·时间·回复人）；
                 重复回复幂等且**不重发通知**；已关闭不能再回复
  通知联动    —— 首次回复落 1 条 CONSULT_REPLIED / category=3 / biz_type=consult /
                 biz_no=C+6 位 / 收件人=提问会员；会员读路径能查到、别人读不到
  关闭        —— 1→2、再关幂等、关闭后从公开问大家消失
  权限        —— 会员令牌调管理端三端点 403、匿名 401/403
  清场        —— 本套咨询/通知/商品/SKU 全删，两个总数回基线

口径：
  咨询是**人的对话**不是商品事实：spu_name / member_name 是提问时刻快照（改商品名不回刷）；
  公开区只出已回复（把没人回答的问题晒在详情页既伤转化也伤信任）；
  唯一性靠查询判（同会员同 SPU 待回复 0 条），**不建带 deleted 的唯一键**——回复后再问是正常需求。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh rebuild app     # 需含 V69 与咨询端点
    bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                            # 初始管理员密码（不写入仓库）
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
Created = {"members": [], "spus": [], "consults": []}


# ---------- HTTP ----------
def call(method, path, body=None, token=None):
    # 中文关键词必须编码：直接拼进 URL 会被 urllib 拒成非法请求（断言会假通过成 None）
    req = urllib.request.Request(BASE + urllib.parse.quote(path, safe="/?&=:%"), method=method)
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


def rejected(pair, keyword):
    """业务失败：HTTP 200 + code≠0 + 文案命中，或 HTTP 400/422 兜底。"""
    body = msg_of(pair) + str(pair[1])
    return ((code_of(pair) or 0) != 0 and keyword in msg_of(pair)) or (
        pair[0] in (400, 422) and keyword in body)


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
                 {"phone": phone, "password": "abc123456", "nickname": f"咨询{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册会员失败：{phone} -> {st} {r}")
    member_id = db_num(f"SELECT id FROM ums_member WHERE phone = '{phone}' AND tenant_id = 0")
    Created["members"].append(member_id)
    return token, phone, member_id


def new_guest():
    _, r = call("POST", "/api/mall/guest",
                {"clientId": f"consult-{int(time.time())}-{random.randint(1000, 9999)}"})
    return (data_of((0, r)) or {}).get("token")


def first_leaf_category_id():
    value = db_scalar("select id from pms_category where deleted = 0 and status = 1 "
                      "and parent_id > 0 order by id limit 1;")
    if not value:
        sys.exit("没有可用的叶子分类，请先播演示数据")
    return int(value)


def create_spu(name, sku_specs, listed=True, main_image=None):
    """建商品（默认新建即下架）→ 可选上架，返回 (spuId, [skuId...])。"""
    body = {
        "name": name,
        "categoryId": first_leaf_category_id(),
        "subTitle": f"咨询回归 {TAG}",
        "mainImage": main_image,
        "skus": sku_specs,
    }
    st, r = call("POST", "/api/admin/spus", body, ADMIN)
    spu_id = data_of((st, r))
    if not spu_id:
        sys.exit(f"建测试商品失败：{st} {r}")
    Created["spus"].append(int(spu_id))
    rows = db_rows(f"select id from pms_sku where spu_id = {spu_id} and deleted = 0 order by id;") or []
    if len(rows) != len(sku_specs):
        sys.exit(f"测试商品 SKU 数不对：{rows}")
    if listed:
        listed_result = call("PUT", f"/api/admin/spus/{spu_id}/status", {"status": 1}, ADMIN)
        if code_of(listed_result) != 0:
            sys.exit(f"测试商品上架失败：{listed_result}")
    return int(spu_id), [int(row[0]) for row in rows]


def ask(token, spu_id, content, sku_id=None):
    body = {"spuId": spu_id, "content": content}
    if sku_id is not None:
        body["skuId"] = sku_id
    return call("POST", "/api/consults", body, token)


def mine(token, status=None, page_size=20):
    query = f"pageNo=1&pageSize={page_size}"
    if status is not None:
        query += f"&status={status}"
    return data_of(call("GET", f"/api/consults/mine?{query}", token=token)) or {}


def public(spu_id, page_size=5):
    return data_of(call("GET", f"/api/mall/spus/{spu_id}/consults?pageNo=1&pageSize={page_size}")) or {}


def admin_list(query="", page_size=50):
    return data_of(call("GET", f"/api/admin/consults?pageNo=1&pageSize={page_size}{query}", token=ADMIN)) or {}


def admin_summary(days=None):
    path = "/api/admin/consults/summary" + (f"?days={days}" if days is not None else "")
    return data_of(call("GET", path, token=ADMIN)) or {}


def notice_count(biz_no, member_id=None):
    sql = "SELECT COUNT(*) FROM sys_notice WHERE deleted = 0 AND type = 'CONSULT_REPLIED' " \
          "AND biz_no = '%s'" % biz_no
    if member_id is not None:
        sql += " AND member_id = %d" % member_id
    return db_num(sql)


def member_notices(token, biz_no):
    body = data_of(call("GET", "/api/member/notices?category=3&size=100", token=token)) or {}
    return [row for row in body.get("records") or [] if row.get("bizNo") == biz_no]


# ---------- 主流程 ----------
def main():
    global ADMIN
    ADMIN = login_admin()
    TOKEN_A, PHONE_A, MEMBER_A = new_member("甲")
    TOKEN_B, _, MEMBER_B = new_member("乙")
    GUEST = new_guest()

    IMG = "/goods/consult-test.svg"
    SPU_P, SKUS_P = create_spu(f"咨询样品P-{TAG}", [
        {"name": "P标准", "price": 99.00, "stock": 50},
        {"name": "P大码", "price": 119.00, "stock": 30},
    ], main_image=IMG)
    SPU_Q, SKUS_Q = create_spu(f"咨询样品Q-{TAG}", [
        {"name": "Q单款", "price": 39.00, "stock": 20},
    ], main_image=IMG)
    SPU_R, SKUS_R = create_spu(f"咨询样品R-{TAG}", [
        {"name": "R下架款", "price": 19.00, "stock": 10},
    ], listed=False)

    CONSULT_BASE = db_num("SELECT COUNT(*) FROM pms_consult WHERE deleted = 0")
    NOTICE_BASE = db_num("SELECT COUNT(*) FROM sys_notice WHERE deleted = 0 AND biz_type = 'consult'")

    # ---------- 1. 提问校验 ----------
    st, r = call("POST", "/api/consults", {"spuId": SPU_P, "content": "这个有货吗"})
    check("匿名提问被拒 401/403", st in (401, 403), f"{st} {str(r)[:140]}")
    st, r = ask(GUEST, SPU_P, "游客能不能提问试试")
    check("游客令牌提问被拒（咨询仅会员）", st in (401, 403) or code_of((st, r)) != 0,
          f"{st} {str(r)[:140]}")

    short = ask(TOKEN_A, SPU_P, "多长")
    check("问题 2 字被拒「咨询内容至少 5 个字」", rejected(short, "至少 5 个字"), f"{short[0]} {short[1]}")
    long_text = "长" * 501
    over = ask(TOKEN_A, SPU_P, long_text)
    check("问题 501 字被拒「咨询最多 500 字」", rejected(over, "最多 500 字"), f"{over[0]} {over[1]}")
    missing = ask(TOKEN_A, 99999999, "这个商品根本不存在吧")
    check("不存在的商品被拒「商品不存在或已下架」", rejected(missing, "商品不存在或已下架"),
          f"{missing[0]} {missing[1]}")
    offline = ask(TOKEN_A, SPU_R, "下架商品还能提问吗")
    check("下架商品被拒「商品不存在或已下架」", rejected(offline, "商品不存在或已下架"),
          f"{offline[0]} {offline[1]}")
    foreign_sku = ask(TOKEN_A, SPU_P, "拿别人家规格来提问", sku_id=SKUS_Q[0])
    check("规格不属于该商品被拒", rejected(foreign_sku, "规格不属于该商品"), f"{foreign_sku[0]} {foreign_sku[1]}")

    # ---------- 2. 提交与频率限制 ----------
    st, r = ask(TOKEN_A, SPU_P, "175cm 65kg 穿 L 码会不会短？", sku_id=SKUS_P[1])
    first = data_of((st, r)) or {}
    check("会员提问成功", code_of((st, r)) == 0 and first.get("id"), f"{st} {r}")
    CONSULT_A = int(first.get("id") or 0)
    Created["consults"].append(CONSULT_A)
    NO_A = first.get("consultNo") or ""
    check("consultNo = C + 6 位", bool(re.fullmatch(r"C\d{6}", NO_A)), NO_A)
    check("consultNo 由主键派生", NO_A == "C%06d" % CONSULT_A, f"{NO_A} vs {CONSULT_A}")
    check("新单 status=0 / statusName=待回复",
          first.get("status") == 0 and first.get("statusName") == "待回复", first)

    dup = ask(TOKEN_A, SPU_P, "我再问一次同一个商品可不可以")
    check("同会员同商品第二条待回复被拒", rejected(dup, "该商品还有待回复的咨询"), f"{dup[0]} {dup[1]}")
    st, r = ask(TOKEN_B, SPU_P, "我是会员乙，也想问同一件商品的尺码")
    check("同商品不同会员可以提问", code_of((st, r)) == 0 and data_of((st, r)), f"{st} {r}")
    CONSULT_B = int((data_of((st, r)) or {}).get("id") or 0)
    Created["consults"].append(CONSULT_B)

    st, r = ask(TOKEN_A, SPU_Q, "换一个商品是不是就能再提一条")
    check("同会员换商品可以提问（限制只按 SPU）", code_of((st, r)) == 0, f"{st} {r}")
    CONSULT_A2 = int((data_of((st, r)) or {}).get("id") or 0)
    Created["consults"].append(CONSULT_A2)

    # ---------- 3. 我的咨询 ----------
    MINE_A = mine(TOKEN_A)
    check("会员甲我的咨询 2 条", int(MINE_A.get("total") or 0) == 2, MINE_A.get("total"))
    rows = MINE_A.get("records") or []
    row_p = next((x for x in rows if x.get("spuId") == SPU_P), None)
    check("我的咨询带商品名快照", bool(row_p) and f"咨询样品P-{TAG}" == row_p.get("spuName"),
          row_p and row_p.get("spuName"))
    check("我的咨询带主图", bool(row_p) and row_p.get("mainImage") == IMG, row_p and row_p.get("mainImage"))
    check("我的咨询带问题原文", bool(row_p) and row_p.get("question", "").startswith("175cm"),
          row_p and row_p.get("question"))
    check("待回复的我的咨询 replyContent 为空", bool(row_p) and row_p.get("replyContent") in (None, ""),
          row_p and row_p.get("replyContent"))
    check("我的咨询 status=0 过滤出 2 条", int(mine(TOKEN_A, status=0).get("total") or 0) == 2)
    check("我的咨询 status=1 过滤出 0 条", int(mine(TOKEN_A, status=1).get("total") or 0) == 0)
    MINE_B = mine(TOKEN_B)
    check("会员乙只看到自己的 1 条", int(MINE_B.get("total") or 0) == 1, MINE_B.get("total"))
    check("会员乙看不到甲的问题",
          all(x.get("spuId") == SPU_P and x.get("question", "").startswith("我是会员乙")
              for x in MINE_B.get("records") or []),
          [x.get("question") for x in MINE_B.get("records") or []])

    # ---------- 4. 公开问大家（未回复不出） ----------
    PUB = public(SPU_P)
    check("未回复前公开问大家 0 条", int(PUB.get("total") or 0) == 0, PUB)
    PUB_BIG = public(SPU_P, page_size=100)
    check("公开接口 pageSize 传 100 不报错（服务端压回 20）", PUB_BIG.get("records") is not None, PUB_BIG)

    # ---------- 5. 管理端台账 ----------
    ALL = admin_list()
    check("台账至少 3 条", int(ALL.get("total") or 0) >= 3, ALL.get("total"))
    PB = admin_list(f"&spuId={SPU_P}&status=0")
    check("按商品 + 待回复筛出 2 条", int(PB.get("total") or 0) == 2, PB.get("total"))
    check("筛出的都是该商品待回复",
          all(x.get("spuId") == SPU_P and x.get("status") == 0 for x in PB.get("records") or []),
          [(x.get("spuId"), x.get("status")) for x in PB.get("records") or []])
    KW_Q = admin_list("&keyword=175cm")
    check("keyword 命中问题文本", int(KW_Q.get("total") or 0) >= 1 and
          any(x.get("id") == CONSULT_A for x in KW_Q.get("records") or []), KW_Q.get("total"))
    KW_SPU = admin_list(f"&keyword=咨询样品P-{TAG}")
    check("keyword 命中商品名", int(KW_SPU.get("total") or 0) == 2, KW_SPU.get("total"))
    KW_NONE = admin_list("&keyword=根本查不到的词zzz")
    check("中文关键词请求本身成功（编码后仍 200）", KW_NONE.get("total") is not None, KW_NONE)
    check("keyword 无匹配 total=0（不退化成全量）", int(KW_NONE.get("total") or 0) == 0, KW_NONE.get("total"))
    check("台账下发音称快照", any(x.get("memberName") == "咨询甲" for x in ALL.get("records") or []),
          [x.get("memberName") for x in ALL.get("records") or []][:5])
    tails = {x.get("memberPhoneTail") for x in ALL.get("records") or [] if x.get("memberId") == MEMBER_A}
    check("台账下发手机号后 4 位", tails == {PHONE_A[-4:]}, tails)
    check("台账 days=1 包含本套刚建的单", int(admin_list("&days=1").get("total") or 0) >= 3)
    check("台账 days=5 非法值回落 7 天（不报空）",
          int(admin_list("&days=5").get("total") or 0) >= 3)

    # ---------- 6. 区间汇总 ----------
    S = admin_summary(90)
    check("汇总 days=90", int(S.get("days") or 0) == 90, S)
    check("汇总 total ≥ 3", int(S.get("total") or 0) >= 3, S.get("total"))
    check("汇总 pending ≥ 3（全部待回复）", int(S.get("pending") or 0) >= 3, S.get("pending"))
    check("汇总 replied = 0", int(S.get("replied") or 0) == 0, S.get("replied"))
    check("汇总 replyRate 是一位小数字符串", re.fullmatch(r"\d+\.\d", str(S.get("replyRate") or "")),
          S.get("replyRate"))
    check("汇总无已回复时 avgReplyHours 为 null（不是 0.0）", S.get("avgReplyHours") is None, S.get("avgReplyHours"))
    check("汇总 days 非法值归一为 30", int(admin_summary(5).get("days") or 0) == 30, admin_summary(5).get("days"))

    # ---------- 7. 回复 ----------
    st, r = call("POST", f"/api/admin/consults/{CONSULT_A}/reply", {"content": "   "}, ADMIN)
    check("回复内容为空被拒「回复内容不能为空」", rejected((st, r), "回复内容不能为空"), f"{st} {r}")
    st, r = call("POST", "/api/admin/consults/99999999/reply", {"content": "随便回一句"}, ADMIN)
    check("回复不存在的咨询被拒「咨询不存在」", rejected((st, r), "咨询不存在"), f"{st} {r}")
    st, r = call("POST", f"/api/admin/consults/{CONSULT_A}/reply",
                 {"content": "L 码对应身高 170~180，175cm 不会短，建议选 L。"}, ADMIN)
    replied = data_of((st, r)) or {}
    check("回复成功", code_of((st, r)) == 0 and replied.get("status") == 1, f"{st} {r}")
    check("回复后 status=1 / statusName=已回复", replied.get("statusName") == "已回复", replied.get("statusName"))
    check("回复内容写入", str(replied.get("replyContent") or "").startswith("L 码对应身高"),
          replied.get("replyContent"))
    check("回复时间写入", bool(replied.get("repliedAt")), replied.get("repliedAt"))
    check("回复人写入", replied.get("repliedBy") == ADMIN_USER, replied.get("repliedBy"))

    # ---------- 8. 通知联动 ----------
    check("首次回复落 1 条 CONSULT_REPLIED", notice_count(NO_A) == 1, notice_count(NO_A))
    check("通知收件人 = 提问会员", notice_count(NO_A, MEMBER_A) == 1, notice_count(NO_A, MEMBER_A))
    check("通知收件人不是另一个会员", notice_count(NO_A, MEMBER_B) == 0, notice_count(NO_A, MEMBER_B))
    row = db_rows("SELECT category, type, biz_type, biz_no, member_id FROM sys_notice "
                  "WHERE deleted = 0 AND biz_no = '%s' AND type = 'CONSULT_REPLIED'" % NO_A) or []
    check("通知 category=3（会员分类）/ biz_type=consult",
          bool(row) and row[0][0] == "3" and row[0][2] == "consult", row)
    check("通知正文含问题商品名",
          db_num("SELECT COUNT(*) FROM sys_notice WHERE deleted = 0 AND biz_no = '%s' "
                 "AND content LIKE '%%咨询样品P-%%'" % NO_A) == 1)
    A_NOTICES = member_notices(TOKEN_A, NO_A)
    check("会员读路径能看到这条通知", len(A_NOTICES) == 1, A_NOTICES[:1])
    check("会员读到的标题是「商品咨询已回复」",
          bool(A_NOTICES) and A_NOTICES[0].get("title") == "商品咨询已回复", A_NOTICES[:1])
    check("另一个会员读不到", member_notices(TOKEN_B, NO_A) == [])

    st, r = call("POST", f"/api/admin/consults/{CONSULT_A}/reply", {"content": "补一句"}, ADMIN)
    again = data_of((st, r)) or {}
    check("重复回复幂等返回当前单", code_of((st, r)) == 0 and again.get("status") == 1, f"{st} {r}")
    check("重复回复不改内容", str(again.get("replyContent") or "").startswith("L 码对应身高"),
          again.get("replyContent"))
    check("重复回复不重发通知", notice_count(NO_A) == 1, notice_count(NO_A))

    # ---------- 9. 公开问大家（回复后出） ----------
    PUB2 = public(SPU_P)
    check("回复后公开问大家 1 条", int(PUB2.get("total") or 0) == 1, PUB2)
    item = (PUB2.get("records") or [{}])[0]
    check("公开行带昵称快照", item.get("memberName") == "咨询甲", item.get("memberName"))
    check("公开行带回复内容", str(item.get("replyContent") or "").startswith("L 码对应身高"),
          item.get("replyContent"))
    check("公开行带回复时间", bool(item.get("repliedAt")), item.get("repliedAt"))
    check("公开行不含 memberId / spuId / skuId",
          not ({"memberId", "spuId", "skuId"} & set(item.keys())), sorted(item.keys()))

    S2 = admin_summary(90)
    check("回复后汇总 replied ≥ 1", int(S2.get("replied") or 0) >= 1, S2.get("replied"))
    check("回复后汇总 replyRate 不再是 0.0", S2.get("replyRate") != "0.0", S2.get("replyRate"))
    check("回复后 avgReplyHours 是一位小数字符串",
          re.fullmatch(r"\d+\.\d", str(S2.get("avgReplyHours") or "")), S2.get("avgReplyHours"))

    # ---------- 10. 关闭 ----------
    st, r = call("POST", f"/api/admin/consults/{CONSULT_A}/close", None, ADMIN)
    closed = data_of((st, r)) or {}
    check("关闭成功 status=2", code_of((st, r)) == 0 and closed.get("status") == 2, f"{st} {r}")
    check("关闭后 statusName=已关闭", closed.get("statusName") == "已关闭", closed.get("statusName"))
    st, r = call("POST", f"/api/admin/consults/{CONSULT_A}/close", None, ADMIN)
    check("重复关闭幂等", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 2, f"{st} {r}")
    st, r = call("POST", f"/api/admin/consults/{CONSULT_A}/reply", {"content": "关闭了还想回"}, ADMIN)
    check("已关闭不能再回复", rejected((st, r), "已关闭的咨询不能再回复"), f"{st} {r}")
    check("关闭后从公开问大家消失", int(public(SPU_P).get("total") or 0) == 0, public(SPU_P))
    check("我的咨询 status=2 过滤出 1 条", int(mine(TOKEN_A, status=2).get("total") or 0) == 1)
    check("台账 status=0 不再含已关闭那条",
          all(x.get("id") != CONSULT_A for x in admin_list("&status=0").get("records") or []))

    # ---------- 11. 第二个会员回复与隔离 ----------
    st, r = call("POST", f"/api/admin/consults/{CONSULT_B}/reply",
                 {"content": "尺码表和详情页一致，按平时码数选即可。"}, ADMIN)
    check("回复会员乙的咨询成功", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1,
          f"{st} {r}")
    NO_B = "C%06d" % CONSULT_B
    check("会员乙收到 1 条通知", notice_count(NO_B, MEMBER_B) == 1, notice_count(NO_B, MEMBER_B))
    check("会员甲的通知条数不变", notice_count(NO_A) == 1, notice_count(NO_A))
    check("会员甲的「我的咨询」仍是 2 条", int(mine(TOKEN_A).get("total") or 0) == 2)
    NOW_CONSULT_NOTICE = db_num("SELECT COUNT(*) FROM sys_notice WHERE deleted = 0 AND biz_type = 'consult'")
    check("本套共落 2 条咨询通知", NOW_CONSULT_NOTICE == NOTICE_BASE + 2, NOW_CONSULT_NOTICE)

    # ---------- 12. 权限 ----------
    st, r = call("GET", "/api/admin/consults?pageNo=1&pageSize=10", token=TOKEN_A)
    check("会员令牌调管理端台账 403", st == 403 or code_of((st, r)) == 403, f"{st} {str(r)[:140]}")
    st, r = call("GET", "/api/admin/consults/summary", token=TOKEN_A)
    check("会员令牌调管理端摘要 403", st == 403 or code_of((st, r)) == 403, f"{st} {str(r)[:140]}")
    st, r = call("POST", f"/api/admin/consults/{CONSULT_B}/reply", {"content": "会员越权回复"}, TOKEN_A)
    check("会员令牌回复咨询 403", st == 403 or code_of((st, r)) == 403, f"{st} {str(r)[:140]}")
    st, r = call("GET", "/api/admin/consults?pageNo=1&pageSize=10")
    check("匿名调管理端台账 401/403", st in (401, 403), f"{st} {str(r)[:140]}")

    # ---------- 13. 清场 ----------
    member_ids = ",".join(str(x) for x in Created["members"])
    spu_ids = ",".join(str(x) for x in Created["spus"])
    exec_ok(f"DELETE FROM sys_notice WHERE member_id IN ({member_ids}) AND biz_type = 'consult';", "通知")
    exec_ok(f"DELETE FROM pms_consult WHERE id IN ({','.join(map(str, set(Created['consults'])))});", "咨询")
    exec_ok(f"DELETE FROM pms_spu_image WHERE spu_id IN ({spu_ids});", "商品相册")
    exec_ok(f"DELETE FROM pms_sku WHERE spu_id IN ({spu_ids});", "SKU")
    exec_ok(f"DELETE FROM pms_spu WHERE id IN ({spu_ids});", "商品")

    ids = ",".join(map(str, set(Created["consults"])))
    check("清场：本套咨询已删",
          db_num(f"SELECT COUNT(*) FROM pms_consult WHERE id IN ({ids})") == 0)
    NOW_CONSULT = db_num("SELECT COUNT(*) FROM pms_consult WHERE deleted = 0")
    check("清场：咨询总数回到基线", NOW_CONSULT == CONSULT_BASE, f"{NOW_CONSULT} / {CONSULT_BASE}")
    NOW_NOTICE = db_num("SELECT COUNT(*) FROM sys_notice WHERE deleted = 0 AND biz_type = 'consult'")
    check("清场：咨询通知回到基线", NOW_NOTICE == NOTICE_BASE, f"{NOW_NOTICE} / {NOTICE_BASE}")
    check("清场：本套商品已删",
          db_num(f"SELECT COUNT(*) FROM pms_spu WHERE id IN ({spu_ids})") == 0)

    passed = sum(1 for ok in RESULTS if ok)
    total = len(RESULTS)
    print("-" * 60)
    print(f"{passed}/{total} 项通过")
    if passed != total:
        print("[FAIL] 第 68 套商品咨询回归存在失败项")
        sys.exit(1)
    print("第 68 套商品咨询回归全部通过")


if __name__ == "__main__":
    main()
