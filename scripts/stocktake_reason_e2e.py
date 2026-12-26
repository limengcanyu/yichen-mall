#!/usr/bin/env python3
"""M64 盘点差异归因（原因字典 + 逐行归类 + 归因汇总）回归（第 40 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（字典读写 / 启停 / 归因 / 汇总都拦住）
  字典   —— 编码 5 类校验（空、首位非字母、只有 1 位、含非法字符、超 32 位）与去空白转大写；
            名称 2~16 字（17 字走 DTO 400）；direction / sortNo 越界 400；缺省 3 / 10 / 启用；
            编码重复拒（大小写归一后同键）；改名不改码；按 direction 过滤（通用项恒在）；
            停用后仍是字典的一员（enabled=0），但不能再用于新归因
  归因   —— 只写 reason_code：空 items / 单不存在 / 已取消单 / 明细不属于该单 / 未盘行 /
            零差异行 / 盘盈行用盘亏码 / 盘亏行用盘盈码 / 未知编码 / 同一行重复 / 超 500 行，
            十一类拒绝都给中文文案；成功路径：已完成单可后补、盘点中单对已盘行可归、
            空串清空归 null、再归回原位；归因前后库存与流水不变、单据状态与完成时间不变
  汇总   —— months 非法回落 6、direction 非法回落 loss、months=12 照原样；
            与本套基线做差：loss 2 行 5 件、gain 1 行 3 件；
            清空一行后该行转入未归因（+1 行 1 件）、归回后未归因回基线；
            rows 件数降序；停用码仍显示原名；与 /trend 逐向交叉（同区间合计必然相等）
  清场   —— 删本套盘点单与明细、本套盘点流水、自建字典码、自建商品，
            汇总与本套基线（造数前快照）深度相等

口径：
  汇总与 M63 的 trend 共用一套计入条件（status=3 + counted_qty NOT NULL + 差异现算 +
  finished_at 区间左闭右开），本套用「同区间 loss/gain 合计相等」把两套口径钉在一起。
  字典只存 code、不落名称快照，所以改名/停用都会即时反映到统计里（与 M28 售后原因相反）。
  盘点中（status=1）与待审核（status=2）的单不进汇总，但允许对「已盘且有差异」的行归因。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V45（pms_stocktake_reason + pms_stocktake_item.reason_code）。
"""
import json
import os
import random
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
# TAG 必须定长 7 位：% 100000 补零，否则落到 3~4 位时手机号拼不满 11 位（v0.48.0 的坑）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
ADMIN = ""
_PHONE_SEQ = 0

# 本套三个字典码（都带 TAG，不撞演示库那 8 条种子）
CODE_LOSS = f"L{TAG}"      # 盘亏专用
CODE_GAIN = f"G{TAG}"      # 盘盈专用
CODE_BOTH = f"B{TAG}"      # 两者通用
NAME_LOSS = f"盘亏-{TAG}"[:16]
NAME_GAIN = f"盘盈-{TAG}"[:16]
SUMMARY_KEYS = ("totalLines", "totalQty", "unclassifiedLines", "unclassifiedQty")
BAD_CODE_MSG = "原因编码必填：大写字母开头，可含数字与下划线，2~32 位"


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
    """自注册独享会员（TAG 定长 7 位，手机号拼满 11 位）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"归因{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册归因测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 月份工具 ----------
def month_key(offset=0):
    now = time.localtime()
    year, month = now.tm_year, now.tm_mon - offset
    while month <= 0:
        month += 12
        year -= 1
    while month > 12:
        month -= 12
        year += 1
    return f"{year:04d}-{month:02d}"


def month_day(offset, day=10):
    return f"{month_key(offset)}-{day:02d} 09:00:00"


# ---------- 商品与库存 ----------
def first_leaf_category_id():
    st, r = call("GET", "/api/admin/categories/tree", token=ADMIN)
    tree = data_of((st, r)) or []

    def walk(nodes):
        for node in nodes:
            kids = node.get("children") or []
            if not kids:
                return node.get("id")
            found = walk(kids)
            if found:
                return found
        return None

    cid = walk(tree)
    if not cid:
        sys.exit("演示库没有可用分类，先跑 scripts/dev.sh demo")
    return cid


def create_spu(category_id):
    body = {
        "name": f"归因样品-{TAG}",
        "categoryId": category_id,
        "skus": [
            {"name": "归因规格A", "price": 9.90, "stock": 30},
            {"name": "归因规格B", "price": 19.90, "stock": 40},
        ],
    }
    st, r = call("POST", "/api/admin/spus", body, ADMIN)
    spu_id = data_of((st, r))
    if not spu_id:
        sys.exit(f"建测试商品失败：{st} {r}")
    rows = db_rows(f"select id, sku_no from pms_sku where spu_id={spu_id} "
                   f"and deleted=0 order by id;") or []
    if len(rows) != 2:
        sys.exit(f"测试商品 SKU 数不对：{rows}")
    return spu_id, int(rows[0][0]), rows[0][1], int(rows[1][0]), rows[1][1]


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return None if value in (None, "NULL", "") else int(value)


# ---------- 盘点单 ----------
def create_stocktake(name, sku_ids):
    st, r = call("POST", "/api/admin/stocktakes",
                 {"name": f"{name}-{TAG}", "scope": 3, "skuIds": sku_ids}, ADMIN)
    created = data_of((st, r)) or {}
    st_id = created.get("id")
    if not st_id:
        sys.exit(f"建盘点单失败：{st} {r}")
    return st_id, created.get("stocktakeNo"), {
        int(item["skuId"]): int(item["id"])
        for item in ((data_of(call("GET", f"/api/admin/stocktakes/{st_id}", None, ADMIN)) or {})
                     .get("items") or [])
    }


def st_detail(st_id):
    return call("GET", f"/api/admin/stocktakes/{st_id}", None, ADMIN)


def st_item(st_id, item_id):
    for row in (data_of(st_detail(st_id)) or {}).get("items") or []:
        if int(row.get("id") or 0) == int(item_id):
            return row
    return None


def save_counts(st_id, items):
    return call("PUT", f"/api/admin/stocktakes/{st_id}/items", {"items": items}, ADMIN)


def finish_stocktake(name, counts_by_sku):
    """建单 → 填实盘 → 提交 → 确认，返回 (id, 单号, {skuId: 明细行 id})。"""
    st_id, no, items = create_stocktake(name, list(counts_by_sku.keys()))
    body = [{"itemId": items[sku], "countedQty": qty, "reason": "归因回归"}
            for sku, qty in counts_by_sku.items()]
    save_counts(st_id, body)
    call("POST", f"/api/admin/stocktakes/{st_id}/submit", {}, ADMIN)
    st, r = call("POST", f"/api/admin/stocktakes/{st_id}/confirm", {}, ADMIN)
    if code_of((st, r)) != 0:
        sys.exit(f"确认盘点单失败：{st} {r}")
    return st_id, no, items


def move_finished(st_id, finished_at):
    return sql_exec(f"update pms_stocktake set finished_at = '{finished_at}' where id = {st_id};")


# ---------- M64 三个读口 ----------
def reasons(direction=None, token="__admin__"):
    query = "" if direction is None else "?" + urllib.parse.urlencode({"direction": direction})
    return call("GET", "/api/admin/stocktake-reasons" + query, None,
                ADMIN if token == "__admin__" else token)


def reason_create(body, token="__admin__"):
    return call("POST", "/api/admin/stocktake-reasons", body,
                ADMIN if token == "__admin__" else token)


def reason_update(reason_id, body):
    return call("PUT", f"/api/admin/stocktake-reasons/{reason_id}", body, ADMIN)


def reason_status(reason_id, enabled, token="__admin__"):
    return call("PUT", f"/api/admin/stocktake-reasons/{reason_id}/status",
                {"enabled": enabled}, ADMIN if token == "__admin__" else token)


def save_reasons(st_id, items, token="__admin__"):
    return call("PUT", f"/api/admin/stocktakes/{st_id}/reasons", {"items": items},
                ADMIN if token == "__admin__" else token)


def reason_summary(months=None, direction=None, token="__admin__"):
    params = {}
    if months is not None:
        params["months"] = months
    if direction is not None:
        params["direction"] = direction
    query = ("?" + urllib.parse.urlencode(params)) if params else ""
    return call("GET", "/api/admin/stocktakes/reasons" + query, None,
                ADMIN if token == "__admin__" else token)


def trend(months=6):
    return call("GET", "/api/admin/stocktakes/trend?" + urllib.parse.urlencode({"months": months}),
                None, ADMIN)


def summary_delta(after, before):
    return {key: int((after or {}).get(key) or 0) - int((before or {}).get(key) or 0)
            for key in SUMMARY_KEYS}


def summary_row(view, code):
    for row in (view or {}).get("rows") or []:
        if row.get("reasonCode") == code:
            return row
    return None


def summary_rows_of(view):
    return [(row.get("reasonCode"), int(row.get("lines") or 0), int(row.get("qty") or 0))
            for row in (view or {}).get("rows") or []]


def unclassified_of(view):
    return ((view or {}).get("unclassified") or {})


def trend_total(view, key):
    return sum(int(point.get(key) or 0) for point in (view or {}).get("points") or [])


def main():
    global ADMIN
    ADMIN = login()
    member = new_member("会员")
    created_ids = []
    created_nos = []
    created_reason_ids = []
    sku_a = sku_b = 0
    base_loss = base_gain = None
    start_log_id = int(db_scalar("select coalesce(max(id), 0) from pms_stock_log;") or 0)

    try:
        # ---------- 权限 ----------
        st, r = call("GET", "/api/admin/stocktake-reasons")
        check("匿名查差异原因字典被拒（401）", st == 401, (st, r))
        st, r = reason_create({"code": f"X{TAG}", "name": "匿名"}, token=None)
        check("匿名新建差异原因被拒（401）", st == 401, (st, r))
        st, r = reasons(token=member)
        check("会员查差异原因字典被拒（403）", st == 403, (st, r))
        st, r = reason_status(1, 0, token=member)
        check("会员启停差异原因被拒（403）", st == 403, (st, r))
        st, r = save_reasons(1, [{"itemId": 1, "reasonCode": ""}], token=member)
        check("会员归因盘点明细被拒（403）", st == 403, (st, r))
        st, r = reason_summary(6, "loss", token=member)
        check("会员查归因汇总被拒（403）", st == 403, (st, r))

        # ---------- 字典：编码 / 名称 / 方向 / 排序校验 ----------
        st, r = reason_create({"code": "  ", "name": "空编码"})
        check("编码为空被拒（中文文案）", code_of((st, r)) == 1000
              and msg_of((st, r)) == BAD_CODE_MSG, (st, r))
        st, r = reason_create({"code": f"1{TAG}", "name": "数字开头"})
        check("编码首位不是字母被拒", msg_of((st, r)) == BAD_CODE_MSG, (st, r))
        st, r = reason_create({"code": "A", "name": "太短"})
        check("编码只有 1 位被拒（最少 2 位）", msg_of((st, r)) == BAD_CODE_MSG, (st, r))
        st, r = reason_create({"code": f"A-{TAG}", "name": "含横线"})
        check("编码含非法字符（横线）被拒", msg_of((st, r)) == BAD_CODE_MSG, (st, r))
        st, r = reason_create({"code": "A" * 33, "name": "超长"})
        check("编码 33 位被拒（DTO 先拦）", code_of((st, r)) == 400, (st, r))
        st, r = reason_create({"code": f"A{TAG}", "name": "一"})
        check("名称只有 1 字被拒（2~16 字）", msg_of((st, r)) == "原因名称必填，2~16 字", (st, r))
        st, r = reason_create({"code": f"A{TAG}", "name": "名" * 17})
        check("名称 17 字被拒（DTO @Size 400）",
              code_of((st, r)) == 400 and "16" in msg_of((st, r)), (st, r))
        st, r = reason_create({"code": f"A{TAG}", "name": "方向越界", "direction": 4})
        check("direction=4 被拒（只能 1/2/3）", code_of((st, r)) == 400, (st, r))
        st, r = reason_create({"code": f"A{TAG}", "name": "排序越界", "sortNo": 10000})
        check("sortNo=10000 被拒（0~9999）", code_of((st, r)) == 400, (st, r))

        # ---------- 字典：创建成功与缺省 ----------
        st, r = reason_create({"code": " " + CODE_LOSS.lower() + " ", "name": NAME_LOSS,
                               "direction": 2, "remark": f"归因回归 {TAG}"})
        loss_reason = data_of((st, r)) or {}
        loss_id = loss_reason.get("id")
        if loss_id:
            created_reason_ids.append(int(loss_id))
        check("新建盘亏原因成功且编码去空白转大写",
              code_of((st, r)) == 0 and loss_reason.get("code") == CODE_LOSS, (st, r))
        check("新建后默认启用、方向文案与备注落库",
              loss_reason.get("enabled") == 1 and loss_reason.get("direction") == 2
              and loss_reason.get("directionLabel") == "盘亏"
              and loss_reason.get("remark") == f"归因回归 {TAG}", loss_reason)
        st, r = reason_create({"code": CODE_GAIN, "name": NAME_GAIN, "direction": 1})
        gain_reason = data_of((st, r)) or {}
        gain_id = gain_reason.get("id")
        if gain_id:
            created_reason_ids.append(int(gain_id))
        check("新建盘盈原因成功", code_of((st, r)) == 0 and gain_reason.get("direction") == 1, (st, r))
        st, r = reason_create({"code": CODE_BOTH, "name": f"通用-{TAG}"[:16]})
        both_reason = data_of((st, r)) or {}
        both_id = both_reason.get("id")
        if both_id:
            created_reason_ids.append(int(both_id))
        check("direction 与 sortNo 缺省为 3 / 10 且默认启用",
              code_of((st, r)) == 0 and both_reason.get("direction") == 3
              and both_reason.get("sortNo") == 10 and both_reason.get("enabled") == 1, (st, r))
        st, r = reason_create({"code": CODE_LOSS, "name": "重复"})
        check("编码重复被拒（大小写归一后同键）",
              msg_of((st, r)) == f"原因编码已存在：{CODE_LOSS}", (st, r))

        # ---------- 字典：改名不改码 / 按方向过滤 / 启停 ----------
        st, r = reason_update(loss_id, {"code": "HACKED", "name": f"盘亏改-{TAG}"[:16],
                                        "direction": 3, "sortNo": 5})
        renamed = data_of((st, r)) or {}
        check("编辑不认新编码（改码等于历史统计换键）", renamed.get("code") == CODE_LOSS, renamed)
        check("编辑可改名称 / 方向 / 排序", renamed.get("name") == f"盘亏改-{TAG}"[:16]
              and renamed.get("direction") == 3 and renamed.get("sortNo") == 5, renamed)
        reason_update(loss_id, {"name": NAME_LOSS, "direction": 2, "sortNo": 10})
        loss_codes = [x.get("code") for x in (data_of(reasons(direction=2)) or [])]
        gain_codes = [x.get("code") for x in (data_of(reasons(direction=1)) or [])]
        check("direction=2 只出盘亏与通用项、direction=1 只出盘盈与通用项",
              CODE_LOSS in loss_codes and CODE_BOTH in loss_codes and CODE_GAIN not in loss_codes
              and CODE_GAIN in gain_codes and CODE_BOTH in gain_codes and CODE_LOSS not in gain_codes,
              (loss_codes, gain_codes))
        all_codes = [x.get("code") for x in (data_of(reasons()) or [])]
        check("不带 direction 返回全部（含停用项与三个自建码）",
              all(code in all_codes for code in (CODE_LOSS, CODE_GAIN, CODE_BOTH)), all_codes[:6])
        st, r = reason_status(both_id, 0)
        check("停用差异原因成功（PUT /status enabled=0）", code_of((st, r)) == 0, (st, r))
        disabled = [x for x in (data_of(reasons()) or []) if x.get("code") == CODE_BOTH]
        check("停用项仍在管理端字典里（只是 enabled=0）",
              len(disabled) == 1 and disabled[0].get("enabled") == 0, disabled)

        # ---------- 造数：自建商品 + 跨月完成单 + 盘点中单 + 零差异单 + 取消单 ----------
        spu_id, sku_a, sku_a_no, sku_b, sku_b_no = create_spu(first_leaf_category_id())
        base_loss = data_of(reason_summary(6, "loss")) or {}
        base_gain = data_of(reason_summary(6, "gain")) or {}

        # 上个月：A 30→26（盘亏 4）、B 40→43（盘盈 3）
        old_id, old_no, old_items = finish_stocktake("归因单上月", {sku_a: 26, sku_b: 43})
        created_ids.append(old_id)
        created_nos.append(old_no)
        move_finished(old_id, month_day(1, 10))
        # 本月：A 26→25（盘亏 1）
        now_id, now_no, now_items = finish_stocktake("归因单本月", {sku_a: 25})
        created_ids.append(now_id)
        created_nos.append(now_no)

        stock_a_after_confirm = stock_of(sku_a)
        log_count_after_confirm = int(db_scalar("select count(*) from pms_stock_log;") or 0)
        old_finished = db_scalar(f"select finished_at from pms_stocktake where id={old_id};")

        # ---------- 归因：十一类拒绝 ----------
        st, r = save_reasons(now_id, [])
        check("空 items 被拒（DTO 400：请至少选择一行归因）", code_of((st, r)) == 400, (st, r))
        st, r = save_reasons(99999999, [{"itemId": now_items[sku_a], "reasonCode": CODE_LOSS}])
        check("盘点单不存在被拒", code_of((st, r)) == 1000 and "不存在" in msg_of((st, r)), (st, r))
        canceled_id, canceled_no, canceled_items = create_stocktake("归因单取消", [sku_b])
        created_ids.append(canceled_id)
        created_nos.append(canceled_no)
        save_counts(canceled_id, [{"itemId": canceled_items[sku_b], "countedQty": 41,
                                   "reason": "取消"}])
        call("POST", f"/api/admin/stocktakes/{canceled_id}/cancel", {}, ADMIN)
        st, r = save_reasons(canceled_id,
                             [{"itemId": canceled_items[sku_b], "reasonCode": CODE_GAIN}])
        check("已取消的盘点单不能归因", msg_of((st, r)) == "已取消的盘点单不能归因", (st, r))
        st, r = save_reasons(now_id, [{"itemId": old_items[sku_a], "reasonCode": CODE_LOSS}])
        check("明细行不属于该单被拒（盘点明细不存在）",
              msg_of((st, r)) == f"盘点明细不存在：{old_items[sku_a]}", (st, r))
        counting_id, counting_no, counting_items = create_stocktake("归因单盘点中", [sku_b])
        created_ids.append(counting_id)
        created_nos.append(counting_no)
        st, r = save_reasons(counting_id,
                             [{"itemId": counting_items[sku_b], "reasonCode": CODE_GAIN}])
        check("未盘（实盘为空）的行不能归因", "还没盘，无法归因" in msg_of((st, r)), (st, r))
        zero_id, zero_no, zero_items = finish_stocktake("归因单零差异", {sku_b: 43})
        created_ids.append(zero_id)
        created_nos.append(zero_no)
        st, r = save_reasons(zero_id, [{"itemId": zero_items[sku_b], "reasonCode": CODE_GAIN}])
        check("零差异行不能归因（没有差异，无需归因）",
              "没有差异，无需归因" in msg_of((st, r)), (st, r))
        st, r = save_reasons(old_id, [{"itemId": old_items[sku_b], "reasonCode": CODE_LOSS}])
        check("盘盈行用盘亏专用码被拒（不适用于盘盈）",
              msg_of((st, r)) == "该差异原因不适用于盘盈，请重新选择", (st, r))
        st, r = save_reasons(old_id, [{"itemId": old_items[sku_a], "reasonCode": CODE_GAIN}])
        check("盘亏行用盘盈专用码被拒（不适用于盘亏）",
              msg_of((st, r)) == "该差异原因不适用于盘亏，请重新选择", (st, r))
        st, r = save_reasons(old_id, [{"itemId": old_items[sku_a], "reasonCode": "NOPE_X"}])
        check("未知编码被拒（差异原因不存在）",
              msg_of((st, r)) == "差异原因不存在，请刷新后重试", (st, r))
        st, r = save_reasons(old_id, [{"itemId": old_items[sku_a], "reasonCode": CODE_LOSS},
                                      {"itemId": old_items[sku_a], "reasonCode": CODE_BOTH}])
        check("同一明细行重复归因被拒",
              msg_of((st, r)) == f"同一明细行只能归因一次：{old_items[sku_a]}", (st, r))
        st, r = save_reasons(old_id, [{"itemId": old_items[sku_a], "reasonCode": CODE_LOSS}] * 501)
        check("一次超过 500 行被拒（DTO @Size 400）", code_of((st, r)) == 400, (st, r))

        # ---------- 归因：成功路径 ----------
        st, r = save_reasons(old_id, [{"itemId": old_items[sku_a], "reasonCode": CODE_LOSS},
                                      {"itemId": old_items[sku_b], "reasonCode": CODE_GAIN}])
        check("已完成单可后补归因（两行一起成功）", code_of((st, r)) == 0, (st, r))
        row_a = st_item(old_id, old_items[sku_a]) or {}
        row_b = st_item(old_id, old_items[sku_b]) or {}
        check("详情回写 reasonCode 且与差异方向匹配",
              row_a.get("reasonCode") == CODE_LOSS and row_b.get("reasonCode") == CODE_GAIN
              and row_a.get("diffQty") == -4 and row_b.get("diffQty") == 3, (row_a, row_b))
        check("归因不动库存、也不写库存流水",
              stock_of(sku_a) == stock_a_after_confirm
              and int(db_scalar("select count(*) from pms_stock_log;") or 0) == log_count_after_confirm,
              (stock_of(sku_a), stock_a_after_confirm))
        check("归因不改单据状态与完成时间",
              (data_of(st_detail(old_id)) or {}).get("status") == 3
              and db_scalar(f"select finished_at from pms_stocktake where id={old_id};") == old_finished,
              ((data_of(st_detail(old_id)) or {}).get("status"), old_finished))
        st, r = save_reasons(now_id, [{"itemId": now_items[sku_a], "reasonCode": CODE_LOSS}])
        check("本月单归因成功（盘亏 1 件）",
              code_of((st, r)) == 0
              and (st_item(now_id, now_items[sku_a]) or {}).get("reasonCode") == CODE_LOSS, (st, r))
        st, r = save_reasons(now_id, [{"itemId": now_items[sku_a], "reasonCode": ""}])
        check("reasonCode 传空串表示清空归类",
              code_of((st, r)) == 0
              and (st_item(now_id, now_items[sku_a]) or {}).get("reasonCode") in (None, ""), (st, r))
        mid_loss = data_of(reason_summary(6, "loss")) or {}
        mid_unclassified = unclassified_of(mid_loss)
        mid_row = summary_row(mid_loss, CODE_LOSS) or {}
        check("清空后那一行转入未归因（+1 行 1 件），该原因只剩 1 行 4 件",
              int(mid_unclassified.get("lines") or 0)
              - int(unclassified_of(base_loss).get("lines") or 0) == 1
              and int(mid_unclassified.get("qty") or 0)
              - int(unclassified_of(base_loss).get("qty") or 0) == 1
              and int(mid_row.get("lines") or 0) == 1 and int(mid_row.get("qty") or 0) == 4,
              (mid_unclassified, mid_row))
        st, r = save_reasons(now_id, [{"itemId": now_items[sku_a], "reasonCode": CODE_LOSS}])
        check("再归回原位成功（同一行可重复改归因）",
              code_of((st, r)) == 0
              and (st_item(now_id, now_items[sku_a]) or {}).get("reasonCode") == CODE_LOSS, (st, r))
        save_counts(counting_id, [{"itemId": counting_items[sku_b], "countedQty": 44,
                                   "reason": "盘点中"}])
        st, r = save_reasons(counting_id,
                             [{"itemId": counting_items[sku_b], "reasonCode": CODE_GAIN}])
        check("盘点中的单对已盘有差异行可归因（1/2/3 都能归）",
              code_of((st, r)) == 0
              and (st_item(counting_id, counting_items[sku_b]) or {}).get("reasonCode") == CODE_GAIN,
              (st, r))

        # ---------- 汇总：回落、增量、排序、停用留名 ----------
        st, r = reason_summary("abc", "xx")
        fallback = data_of((st, r)) or {}
        check("months=abc / direction=xx 回落成 6 / loss",
              code_of((st, r)) == 0 and fallback.get("months") == 6
              and fallback.get("direction") == "loss", (st, r))
        check("months=12 照原样回显", (data_of(reason_summary(12, "loss")) or {}).get("months") == 12)
        check("direction=gain 只统计盘盈行",
              (data_of(reason_summary(3, "gain")) or {}).get("direction") == "gain")

        loss_view = data_of(reason_summary(6, "loss")) or {}
        gain_view = data_of(reason_summary(6, "gain")) or {}
        loss_delta = summary_delta(loss_view, base_loss)
        gain_delta = summary_delta(gain_view, base_gain)
        # 上月单两行 + 本月单一行已归因；零差异单与盘点中单不进汇总
        check("loss 汇总增量 = 2 行 5 件（上月 -4 与本月 -1）",
              loss_delta["totalLines"] == 2 and loss_delta["totalQty"] == 5, loss_delta)
        check("gain 汇总增量 = 1 行 3 件（上月 +3，盘点中那张不算）",
              gain_delta["totalLines"] == 1 and gain_delta["totalQty"] == 3, gain_delta)
        check("归回后未归因回到基线（不再有本套的未归因行）",
              loss_delta["unclassifiedLines"] == 0 and loss_delta["unclassifiedQty"] == 0,
              loss_delta)
        loss_row = summary_row(loss_view, CODE_LOSS) or {}
        gain_row = summary_row(gain_view, CODE_GAIN) or {}
        check("loss 按原因分组：本套盘亏码 2 行 5 件、名称取当前字典",
              int(loss_row.get("lines") or 0) == 2 and int(loss_row.get("qty") or 0) == 5
              and loss_row.get("reasonName") == NAME_LOSS, loss_row)
        check("gain 按原因分组：本套盘盈码 1 行 3 件",
              int(gain_row.get("lines") or 0) == 1 and int(gain_row.get("qty") or 0) == 3
              and gain_row.get("reasonName") == NAME_GAIN, gain_row)
        row_qtys = [int(row.get("qty") or 0) for row in loss_view.get("rows") or []]
        check("汇总行按件数降序（同件数再按行数、编码）",
              row_qtys == sorted(row_qtys, reverse=True), row_qtys)

        reason_status(gain_id, 0)
        disabled_row = summary_row(data_of(reason_summary(6, "gain")) or {}, CODE_GAIN) or {}
        check("停用后历史归因仍按编码显示原名（统计不丢名称）",
              disabled_row.get("reasonName") == NAME_GAIN, disabled_row)
        st, r = save_reasons(now_id, [{"itemId": now_items[sku_a], "reasonCode": CODE_GAIN}])
        check("停用码不能再用于新归因（该差异原因已停用）",
              msg_of((st, r)) == "该差异原因已停用，请重新选择", (st, r))
        st, r = save_reasons(now_id, [{"itemId": now_items[sku_a], "reasonCode": CODE_LOSS}])
        reason_status(gain_id, 1)
        reason_status(both_id, 1)

        # ---------- 汇总与趋势交叉（同区间合计必须相等）----------
        trend_view = data_of(trend(6)) or {}
        check("loss 汇总合计 = trend 六个点的 lossQty 之和（同一套计入条件）",
              int(loss_view.get("totalQty") or 0) == trend_total(trend_view, "lossQty"),
              (loss_view.get("totalQty"), trend_total(trend_view, "lossQty")))
        check("gain 汇总合计 = trend 六个点的 gainQty 之和",
              int(gain_view.get("totalQty") or 0) == trend_total(trend_view, "gainQty"),
              (gain_view.get("totalQty"), trend_total(trend_view, "gainQty")))
        check("区间与 trend 同口径（from 是月初、to 是次月 1 日）",
              loss_view.get("from") == trend_view.get("from")
              and loss_view.get("to") == trend_view.get("to")
              and str(loss_view.get("to", ""))[8:] == "01",
              (loss_view.get("from"), loss_view.get("to")))

    finally:
        # ---------- 清场 ----------
        ids = ",".join(str(i) for i in created_ids if i) or "0"
        nos = ",".join(f"'{n}'" for n in created_nos if n) or "''"
        reason_ids = ",".join(str(i) for i in created_reason_ids if i) or "0"
        sql_exec(f"delete from pms_stocktake_item where stocktake_id in ({ids});")
        sql_exec(f"delete from pms_stocktake where id in ({ids});")
        sql_exec(f"delete from pms_stock_log where id > {start_log_id} and change_type = 9;")
        sql_exec(f"delete from pms_stocktake_reason where id in ({reason_ids});")
        sql_exec(f"delete from pms_sku where spu_id in "
                 f"(select id from (select id from pms_spu where name='归因样品-{TAG}') t);")
        sql_exec(f"delete from pms_spu where name='归因样品-{TAG}';")

        check("清场后本套盘点单与明细都没了",
              db_scalar(f"select count(*) from pms_stocktake where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_stocktake_item "
                            f"where stocktake_id in ({ids});") == "0", ids)
        check("清场后本套盘点调整流水已删（按单号）",
              db_scalar(f"select count(*) from pms_stock_log where order_no in ({nos});") == "0",
              nos)
        check("清场后自建原因字典已删",
              db_scalar(f"select count(*) from pms_stocktake_reason where id in ({reason_ids});")
              == "0", reason_ids)
        check("清场后自建商品与 SKU 已删",
              db_scalar(f"select count(*) from pms_spu where name='归因样品-{TAG}';") == "0"
              and db_scalar(f"select count(*) from pms_sku where id in ({sku_a}, {sku_b});") == "0",
              TAG)
        for direction, base in (("loss", base_loss), ("gain", base_gain)):
            after = data_of(reason_summary(6, direction)) or {}
            check(f"清场后 {direction} 汇总与本套基线深度相等（行数与合计逐项一致）",
                  base is not None and summary_rows_of(after) == summary_rows_of(base)
                  and summary_delta(after, base) == {key: 0 for key in SUMMARY_KEYS},
                  (summary_rows_of(base), summary_rows_of(after)))

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M64 盘点差异归因（原因字典 + 逐行归类 + 归因汇总）通过 ✅")


if __name__ == "__main__":
    main()
