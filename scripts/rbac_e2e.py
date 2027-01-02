#!/usr/bin/env python3
"""M91 管理端 RBAC（角色—权限点）回归（第 65 套，接口层 + 独立 SQL 核对）。

覆盖：
  权限点目录 —— 11 组 26 点、code 唯一且是「模块:动作」两段式、每点有中文名、组名非空
  超管       —— super_admin=1 直接放行：me/permissions 26 点、roles 为空、不受缓存影响
  角色校验   —— 空/单字符/中文/超长编码、空名/超 64 名/超 255 备注一律中文业务错误且不落库
  编码规范化 —— 大写自动转小写（创建后编码不可改，编辑传不同 code 被忽略）
  角色写入   —— 新建/详情/列表计数、重复编码拒绝、逻辑删后同编码可重建
  权限配置   —— 整组覆盖、去重保序、未知编码整单拒绝且不落库、空数组清空
  管理员     —— 整组覆盖、重复分配幂等、未知角色拒绝、清空即收权
  权限生效   —— 非超管按点放行/403、文案带「中文名（code）」、白名单 me/permissions 与 permissions
  特例映射   —— orders/{id}/ship 落 order:ship、skus/{id}/stock 落 stock:adjust（读→写不同点）
  并集与停用 —— 多角色取并集去重、停用角色不参与并集也不出现在 roles、绑了停用即零权限
  安全保护   —— 不能改自己、超管不参与分配、内置角色不可删、有绑定不可删、不误报「最后一名」
  账号停用   —— status=0 即便拿着未过期令牌也是零权限
  兜底与鉴权 —— 未登记资源段兜底 rbac:manage、无令牌 401、会员令牌 403
  清场       —— 解绑/删角色/删用户，断言三张 RBAC 表与 sys_user 行数回基线

口径：
  * 权限 = 所绑「启用」角色的权限点并集；超管是 sys_user 上的标记，不落角色、不进缓存。
  * RBAC 三张表只物理删；sys_role 逻辑删（因此删掉后同一编码可以重建，编码唯一性只算未删行）。
  * 拦截器文案固定：「无权执行「中文名」（code），请联系店铺管理员分配权限」，HTTP 403。
  * 「不能撤销最后一个 rbac:manage」在平台自营（admin 是超管）下永不触发，该分支由
    RbacRoleServiceTest 的单测锁定，本套只断言「还有别人持有时不误报」。

前置：
    ./scripts/dev.sh start && ./scripts/dev.sh rebuild app   # 需含 V67 RBAC 表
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

ROLE_A = f"e2e-a-{TAG}"
ROLE_B = f"e2e-b-{TAG}"
ROLE_C = f"e2e-c-{TAG}"
ROLE_CAPS = f"e2e-caps-{TAG}"
USER_1 = f"e2e_rbac_{TAG}_1"
USER_2 = f"e2e_rbac_{TAG}_2"
USER_3 = f"e2e_rbac_{TAG}_3"
PASSWORD_HASH = ""
BASE_COUNT = {"roles": 0, "role_perms": 0, "user_roles": 0, "users": 0}
Created = {"roles": [], "users": []}
Seq = {"phone": 0}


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


def num(value):
    try:
        return int(value or 0)
    except Exception:
        return 0


def count_of(table):
    return num(db_scalar(f"SELECT COUNT(*) FROM {table}"))


# ---------- 造数 ----------
def ins_admin_user(username, nickname, super_admin=0, status=1):
    sql_exec(
        "INSERT INTO sys_user(username,password,nickname,status,super_admin,tenant_id,deleted) "
        f"VALUES('{username}','{PASSWORD_HASH}','{nickname}',{status},{super_admin},0,0)"
    )
    uid = num(db_scalar(f"SELECT id FROM sys_user WHERE username='{username}' AND deleted=0"))
    if uid:
        Created["users"].append(uid)
    return uid


def create_role(code, name, sort_no=None, status=None, remark=None):
    body = {"code": code, "name": name}
    if sort_no is not None:
        body["sortNo"] = sort_no
    if status is not None:
        body["status"] = status
    if remark is not None:
        body["remark"] = remark
    st, r = call("POST", "/api/admin/roles", body, token=ADMIN)
    role = ((data_of((st, r)) or {}).get("role") or {})
    rid = role.get("id")
    if rid:
        Created["roles"].append(rid)
    return (st, r), rid


def set_perms(role_id, perms):
    return call("PUT", f"/api/admin/roles/{role_id}/permissions", {"perms": perms}, token=ADMIN)


def assign(user_id, role_ids):
    return call("PUT", f"/api/admin/users/{user_id}/roles", {"roleIds": role_ids}, token=ADMIN)


def perms_of(token):
    st, r = call("GET", "/api/admin/me/permissions", token=token)
    return data_of((st, r)) or {}


def perms_set(token):
    return set(perms_of(token).get("perms") or [])


# ---------- 主流程 ----------
def main():
    global ADMIN, PASSWORD_HASH
    ADMIN = login(ADMIN_USER, ADMIN_PASSWORD)
    check("管理员登录成功", bool(ADMIN), "登录失败，检查 YICHEN_ADMIN_PASSWORD")
    if not ADMIN:
        return finish()

    PASSWORD_HASH = str(db_scalar(f"SELECT password FROM sys_user WHERE username='{ADMIN_USER}'"))
    check("取到 admin 密码哈希（造非超管管理员用）",
          isinstance(PASSWORD_HASH, str) and PASSWORD_HASH.startswith("$2"), PASSWORD_HASH[:12])
    BASE_COUNT["roles"] = count_of("sys_role")
    BASE_COUNT["role_perms"] = count_of("sys_role_permission")
    BASE_COUNT["user_roles"] = count_of("sys_user_role")
    BASE_COUNT["users"] = count_of("sys_user")
    print(f"基线：{BASE_COUNT}")

    # ===== A 权限点目录 =====
    st, r = call("GET", "/api/admin/permissions", token=ADMIN)
    groups = data_of((st, r)) or []
    all_perms = [p for g in groups for p in (g.get("perms") or [])]
    codes = [p.get("code") for p in all_perms]
    check("权限点清单 code=0 且 11 个分组", code_of((st, r)) == 0 and len(groups) == 11, len(groups))
    check("权限点共 26 个", len(all_perms) == 26, len(all_perms))
    check("权限点编码唯一", len(set(codes)) == 26, len(set(codes)))
    check("权限点编码都是「模块:动作」两段式",
          all(isinstance(c, str) and c.count(":") == 1 for c in codes), codes[:3])
    check("每个权限点都有中文名", all((p.get("name") or "").strip() for p in all_perms))
    check("每个分组都有名称", all((g.get("group") or "").strip() for g in groups))

    mine = perms_of(ADMIN)
    check("超管 me/permissions 标 superAdmin=true", mine.get("superAdmin") is True, mine)
    check("超管拿到全部 26 个权限点", set(mine.get("perms") or []) == set(codes), len(mine.get("perms") or []))
    check("超管不落角色（roles 为空）", (mine.get("roles") or []) == [])
    st, r = call("GET", "/api/admin/roles", token=ADMIN)
    check("超管可读角色列表", code_of((st, r)) == 0)

    # ===== B 角色创建校验 =====
    long_code = "a" * 33
    cases = [
        ("空编码", {"code": "  ", "name": "X"}, "角色编码不能为空"),
        ("单字符编码", {"code": "a", "name": "X"}, "角色编码须为"),
        ("中文编码", {"code": "仓储", "name": "X"}, "角色编码须为"),
        ("超 32 位编码", {"code": long_code, "name": "X"}, "角色编码须为"),
        ("空名称", {"code": f"e2e-x-{TAG}", "name": "   "}, "角色名称不能为空"),
        ("名称超 64 字", {"code": f"e2e-x-{TAG}", "name": "名" * 65}, "角色名称不能超过 64 字"),
        ("备注超 255 字", {"code": f"e2e-x-{TAG}", "name": "X", "remark": "备" * 256},
         "备注不能超过 255 字"),
    ]
    for name, body, expect in cases:
        st, r = call("POST", "/api/admin/roles", body, token=ADMIN)
        check(f"新增角色：{name} 被拒", code_of((st, r)) != 0 and expect in msg_of((st, r)),
              msg_of((st, r)))
    check("以上校验失败均未落库", count_of("sys_role") == BASE_COUNT["roles"], count_of("sys_role"))

    # 编码规范化：大写自动转小写
    (st, r), rid_caps = create_role(ROLE_CAPS.upper(), f"E2E 大写编码 {TAG}")
    check("大写编码创建成功并被转成小写", code_of((st, r)) == 0
          and ((data_of((st, r)) or {}).get("role") or {}).get("code") == ROLE_CAPS,
          msg_of((st, r)))

    (st, r), role_a = create_role(ROLE_A, f"E2E 仓储 {TAG}", sort_no=901, status=1, remark="第65套")
    view_a = ((data_of((st, r)) or {}).get("role") or {})
    check("新建角色返回 RoleDetail", bool(role_a), msg_of((st, r)))
    check("新角色 builtIn=false、status=1、sortNo=901",
          view_a.get("builtIn") is False and view_a.get("status") == 1 and view_a.get("sortNo") == 901,
          view_a)
    check("新角色权限点与管理员数都是 0",
          view_a.get("permCount") == 0 and view_a.get("userCount") == 0, view_a)

    st, r = call("POST", "/api/admin/roles", {"code": ROLE_A, "name": "重复"}, token=ADMIN)
    check("重复编码被拒且提示已存在", msg_of((st, r)) == "角色编码已存在" or "已存在" in msg_of((st, r)),
          msg_of((st, r)))

    st, r = call("GET", f"/api/admin/roles/{role_a}", token=ADMIN)
    detail = data_of((st, r)) or {}
    check("角色详情返回权限点与管理员两个空数组",
          detail.get("perms") == [] and detail.get("users") == [], detail)
    st, r = call("GET", "/api/admin/roles", token=ADMIN)
    rows = data_of((st, r)) or []
    mine_row = [x for x in rows if x.get("code") == ROLE_A]
    check("角色列表包含新角色且计数为 0",
          len(mine_row) == 1 and mine_row[0].get("permCount") == 0, mine_row)

    # 编辑：编码不可改
    st, r = call("PUT", f"/api/admin/roles/{role_a}",
                 {"code": "changed-code", "name": f"E2E 仓储改名 {TAG}", "sortNo": 902}, token=ADMIN)
    edited = ((data_of((st, r)) or {}).get("role") or {})
    check("编辑角色：改了名称与排序", code_of((st, r)) == 0 and edited.get("name", "").endswith("改名 " + TAG),
          edited)
    check("编辑角色：编码保持不变", edited.get("code") == ROLE_A, edited.get("code"))

    # ===== C 权限配置 =====
    st, r = set_perms(role_a, ["order:view", "order:ship"])
    detail = data_of((st, r)) or {}
    check("配置 2 个权限点成功", code_of((st, r)) == 0 and len(detail.get("perms") or []) == 2,
          detail.get("perms"))
    check("权限行落库 2 行",
          num(db_scalar(f"SELECT COUNT(*) FROM sys_role_permission WHERE role_id={role_a}")) == 2)
    st, r = call("GET", "/api/admin/roles", token=ADMIN)
    row = [x for x in (data_of((st, r)) or []) if x.get("id") == role_a][0]
    check("列表 permCount 现算为 2", row.get("permCount") == 2, row)

    st, r = set_perms(role_a, ["order:view", "order:view", "order:ship"])
    check("重复权限点去重（仍是 2 个）",
          len((data_of((st, r)) or {}).get("perms") or []) == 2,
          (data_of((st, r)) or {}).get("perms"))

    st, r = set_perms(role_a, ["order:view", "foo:bar"])
    check("未知权限点整单拒绝", code_of((st, r)) != 0 and "未知权限点：foo:bar" in msg_of((st, r)),
          msg_of((st, r)))
    check("未知权限点未破坏已有配置（仍 2 行）",
          num(db_scalar(f"SELECT COUNT(*) FROM sys_role_permission WHERE role_id={role_a}")) == 2)

    st, r = set_perms(role_a, [])
    check("空数组清空权限点", code_of((st, r)) == 0
          and num(db_scalar(f"SELECT COUNT(*) FROM sys_role_permission WHERE role_id={role_a}")) == 0,
          msg_of((st, r)))

    st, r = set_perms(role_a, ["order:view", "order:ship", "stock:view"])
    check("重新配置 3 个权限点", code_of((st, r)) == 0
          and set((data_of((st, r)) or {}).get("perms") or []) == {"order:view", "order:ship", "stock:view"},
          (data_of((st, r)) or {}).get("perms"))

    # ===== D 管理员与角色 =====
    user_1 = ins_admin_user(USER_1, f"E2E 仓储员 {TAG}")
    user_2 = ins_admin_user(USER_2, f"E2E 财务员 {TAG}")
    check("造出两个非超管管理员", bool(user_1) and bool(user_2), f"{user_1},{user_2}")

    st, r = call("GET", "/api/admin/users", token=ADMIN)
    users = data_of((st, r)) or []
    u1_row = [x for x in users if x.get("id") == user_1]
    check("管理员列表包含新账号且类型为普通管理员",
          len(u1_row) == 1 and u1_row[0].get("superAdmin") is False, u1_row)
    check("新账号初始没有角色", u1_row and u1_row[0].get("roles") == [], u1_row and u1_row[0].get("roles"))

    st, r = assign(user_1, [role_a])
    back = data_of((st, r)) or {}
    check("分配角色成功且回参加 1 个角色",
          code_of((st, r)) == 0 and [x.get("code") for x in (back.get("roles") or [])] == [ROLE_A],
          back.get("roles"))
    check("绑定行落库 1 行", num(db_scalar(f"SELECT COUNT(*) FROM sys_user_role WHERE user_id={user_1}")) == 1)

    st, r = assign(user_1, [role_a])
    check("重复分配同一角色幂等（仍 1 行）",
          code_of((st, r)) == 0 and num(db_scalar(
              f"SELECT COUNT(*) FROM sys_user_role WHERE user_id={user_1}")) == 1)

    st, r = assign(user_1, [role_a, 999999])
    check("分配不存在的角色被拒", code_of((st, r)) != 0 and "角色不存在" in msg_of((st, r)),
          msg_of((st, r)))
    check("被拒时不破坏已有绑定（仍 1 行）",
          num(db_scalar(f"SELECT COUNT(*) FROM sys_user_role WHERE user_id={user_1}")) == 1)

    st, r = assign(user_1, [])
    check("空数组即收回全部角色",
          code_of((st, r)) == 0 and num(db_scalar(
              f"SELECT COUNT(*) FROM sys_user_role WHERE user_id={user_1}")) == 0)
    assign(user_1, [role_a])

    # ===== E 非超管权限生效 =====
    token_1 = login(USER_1, ADMIN_PASSWORD)
    check("非超管用同一密码可登录（角色不影响登录）", bool(token_1))
    mine1 = perms_of(token_1)
    check("非超管 me/permissions superAdmin=false", mine1.get("superAdmin") is False, mine1)
    check("非超管权限点等于角色配置的 3 个",
          set(mine1.get("perms") or []) == {"order:view", "order:ship", "stock:view"},
          mine1.get("perms"))
    check("非超管 roles 带 1 个启用角色",
          [x.get("code") for x in (mine1.get("roles") or [])] == [ROLE_A], mine1.get("roles"))

    st, r = call("GET", "/api/admin/orders", token=token_1)
    check("有 order:view 时订单列表 200", st == 200 and code_of((st, r)) == 0, msg_of((st, r)))

    st, r = call("GET", "/api/admin/payables", token=token_1)
    check("没有 finance:view 时应付账期 403", st == 403, st)
    check("403 文案含「查看财务」与 finance:view",
          "查看财务" in msg_of((st, r)) and "finance:view" in msg_of((st, r)), msg_of((st, r)))

    st, r = call("GET", "/api/admin/roles", token=token_1)
    check("没有 rbac:manage 时角色列表 403", st == 403 and "rbac:manage" in msg_of((st, r)),
          msg_of((st, r)))

    st, r = call("GET", "/api/admin/me/permissions", token=token_1)
    check("白名单 me/permissions 无需权限点", st == 200 and code_of((st, r)) == 0)
    st, r = call("GET", "/api/admin/permissions", token=token_1)
    check("白名单 permissions（权限点清单）无需权限点", st == 200 and code_of((st, r)) == 0)

    # 特例映射：同一资源段读写落不同点
    set_perms(role_a, ["order:view"])
    st, r = call("PUT", "/api/admin/orders/1/ship", {"company": "SF", "trackingNo": "SF1234"}, token=token_1)
    check("只有 order:view 时发货 403（落 order:ship）",
          st == 403 and "order:ship" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    set_perms(role_a, ["order:view", "order:ship"])
    st, r = call("PUT", "/api/admin/orders/1/ship", {"company": "SF", "trackingNo": "SF1234"}, token=token_1)
    check("补 order:ship 后发货不再是权限错", st != 403, f"{st} {msg_of((st, r))}")

    set_perms(role_a, ["order:view", "order:ship", "stock:view"])
    st, r = call("PUT", "/api/admin/skus/1/stock", {"stock": 10}, token=token_1)
    check("只有 stock:view 时调库存 403（落 stock:adjust）",
          st == 403 and "stock:adjust" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    set_perms(role_a, ["order:view", "order:ship", "stock:view", "stock:adjust"])
    st, r = call("PUT", "/api/admin/skus/1/stock", {"stock": 10}, token=token_1)
    check("补 stock:adjust 后调库存不再是权限错", st != 403, f"{st} {msg_of((st, r))}")
    set_perms(role_a, ["order:view", "order:ship", "stock:view"])

    # ===== F 并集与停用 =====
    (st, r), role_b = create_role(ROLE_B, f"E2E 财务 {TAG}", sort_no=902)
    check("建出第二个角色", bool(role_b), msg_of((st, r)))
    set_perms(role_b, ["finance:view"])
    assign(user_1, [role_a, role_b])
    mine1 = perms_of(token_1)
    check("两角色并存时权限取并集并去重",
          set(mine1.get("perms") or []) == {"order:view", "order:ship", "stock:view", "finance:view"},
          mine1.get("perms"))
    check("两角色并存时 roles 有 2 个", len(mine1.get("roles") or []) == 2, mine1.get("roles"))
    st, r = call("GET", "/api/admin/payables", token=token_1)
    check("并集里的 finance:view 立刻生效（应付账期 200）", st == 200, st)

    st, r = call("PUT", f"/api/admin/roles/{role_b}", {"name": f"E2E 财务 {TAG}", "status": 0}, token=ADMIN)
    check("停用第二个角色", code_of((st, r)) == 0, msg_of((st, r)))
    mine1 = perms_of(token_1)
    check("停用角色不参与并集（回到 3 点）",
          set(mine1.get("perms") or []) == {"order:view", "order:ship", "stock:view"}, mine1.get("perms"))
    check("停用角色不出现在 roles 里",
          [x.get("code") for x in (mine1.get("roles") or [])] == [ROLE_A], mine1.get("roles"))
    st, r = call("GET", "/api/admin/payables", token=token_1)
    check("停用后 finance:view 立即失效（403）", st == 403, st)

    st, r = assign(user_2, [role_b])
    check("停用角色仍可绑定（绑定不校验状态）", code_of((st, r)) == 0, msg_of((st, r)))
    token_2 = login(USER_2, ADMIN_PASSWORD)
    check("绑了停用角色等于零权限", set(perms_of(token_2).get("perms") or []) == set(),
          perms_of(token_2).get("perms"))
    st, r = call("PUT", f"/api/admin/roles/{role_b}",
                 {"name": f"E2E 财务 {TAG}", "status": 1}, token=ADMIN)
    check("重新启用角色", code_of((st, r)) == 0, msg_of((st, r)))
    check("启用后权限立刻回来", perms_set(token_2) == {"finance:view"}, perms_set(token_2))

    # ===== G 安全保护 =====
    admin_id = num(db_scalar(f"SELECT id FROM sys_user WHERE username='{ADMIN_USER}'"))
    st, r = assign(admin_id, [role_a])
    check("不能修改自己的角色", code_of((st, r)) != 0 and "不能修改自己的角色" in msg_of((st, r)),
          msg_of((st, r)))

    user_3 = ins_admin_user(USER_3, f"E2E 超管 {TAG}", super_admin=1)
    st, r = assign(user_3, [role_a])
    check("超级管理员不参与角色分配",
          code_of((st, r)) != 0 and "不参与角色分配" in msg_of((st, r)), msg_of((st, r)))
    check("超管账号不接受绑定（0 行）",
          num(db_scalar(f"SELECT COUNT(*) FROM sys_user_role WHERE user_id={user_3}")) == 0)

    st, r = assign(user_1, [role_a, role_b])
    check("还有别人能管权限时不误报（分配成功）", code_of((st, r)) == 0, msg_of((st, r)))

    st, r = call("DELETE", f"/api/admin/roles/{role_b}", token=ADMIN)
    check("有管理员绑定的角色不可删",
          code_of((st, r)) != 0 and "请先解除绑定再删除" in msg_of((st, r)), msg_of((st, r)))

    (st, r), role_c = create_role(ROLE_C, f"E2E 待删 {TAG}", sort_no=903)
    set_perms(role_c, ["system:view"])
    sql_exec(f"UPDATE sys_role SET built_in=1 WHERE id={role_c}")
    st, r = call("DELETE", f"/api/admin/roles/{role_c}", token=ADMIN)
    check("内置角色不可删除", code_of((st, r)) != 0 and "内置角色不可删除" in msg_of((st, r)),
          msg_of((st, r)))
    sql_exec(f"UPDATE sys_role SET built_in=0 WHERE id={role_c}")

    st, r = call("DELETE", f"/api/admin/roles/{role_c}", token=ADMIN)
    check("无绑定的普通角色可删", code_of((st, r)) == 0, msg_of((st, r)))
    check("删除角色后权限点行被物理清掉",
          num(db_scalar(f"SELECT COUNT(*) FROM sys_role_permission WHERE role_id={role_c}")) == 0)
    check("删除角色后行还在但 deleted=1（逻辑删）",
          num(db_scalar(f"SELECT deleted FROM sys_role WHERE id={role_c}")) == 1)
    st, r = call("GET", "/api/admin/roles", token=ADMIN)
    check("列表不再返回已删角色",
          not [x for x in (data_of((st, r)) or []) if x.get("id") == role_c])

    (st, r), role_c2 = create_role(ROLE_C, f"E2E 重建 {TAG}", sort_no=903)
    check("逻辑删后同一编码可以重建（未删行才算占用）",
          code_of((st, r)) == 0 and role_c2 and role_c2 != role_c, msg_of((st, r)))

    # ===== H 账号停用 =====
    sql_exec(f"UPDATE sys_user SET status=0 WHERE id={user_2}")
    check("停用账号即便拿着旧令牌也是零权限",
          perms_set(token_2) == set(), perms_set(token_2))
    sql_exec(f"UPDATE sys_user SET status=1 WHERE id={user_2}")

    # ===== I 兜底与鉴权 =====
    st, r = call("GET", "/api/admin/foobar", token=token_1)
    check("未登记资源段兜底到 rbac:manage（非超管 403）",
          st == 403 and "rbac:manage" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = call("GET", "/api/admin/foobar", token=ADMIN)
    check("超管访问未登记资源段不是 403", st != 403, f"{st} {msg_of((st, r))}")

    st, r = call("GET", "/api/admin/roles")
    check("无令牌访问管理端 401", st == 401, st)

    phone = f"139{TAG[-6:]}{Seq['phone']:02d}"[:11]
    Seq["phone"] += 1
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": ADMIN_PASSWORD, "nickname": "E2E 会员"})
    member = None
    if code_of((st, r)) == 0:
        member = (data_of((st, r)) or {}).get("accessToken")
    if member:
        st, r = call("GET", "/api/admin/roles", token=member)
        check("会员令牌访问管理端 403", st == 403, st)
    else:
        check("会员令牌访问管理端 403", False, f"会员注册失败：{msg_of((st, r))}")

    finish()


# ---------- 清场 ----------
def finish():
    for uid in Created["users"]:
        sql_exec(f"DELETE FROM sys_user_role WHERE user_id={uid}")
        sql_exec(f"DELETE FROM sys_user WHERE id={uid}")
    for rid in Created["roles"]:
        sql_exec(f"DELETE FROM sys_role_permission WHERE role_id={rid}")
        sql_exec(f"DELETE FROM sys_user_role WHERE role_id={rid}")
        sql_exec(f"DELETE FROM sys_role WHERE id={rid}")

    check("清场后 sys_user 回基线", count_of("sys_user") == BASE_COUNT["users"], count_of("sys_user"))
    check("清场后 sys_role 回基线", count_of("sys_role") == BASE_COUNT["roles"], count_of("sys_role"))
    check("清场后 sys_role_permission 回基线",
          count_of("sys_role_permission") == BASE_COUNT["role_perms"], count_of("sys_role_permission"))
    check("清场后 sys_user_role 回基线",
          count_of("sys_user_role") == BASE_COUNT["user_roles"], count_of("sys_user_role"))

    passed = sum(1 for ok in RESULTS if ok)
    total = len(RESULTS)
    print(f"\n===== 第 65 套 RBAC：{passed}/{total} 通过 =====")
    return 0 if passed == total else 1


if __name__ == "__main__":
    sys.exit(main())
