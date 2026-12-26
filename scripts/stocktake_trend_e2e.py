#!/usr/bin/env python3
"""M63 盘点差异趋势与商品差异排行（纯读 · 零建表）回归（第 39 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（趋势 / 排行 / 历史三个读口都拦住）
  回落   —— months 只认 3/6/12（5、0、abc 一律回 6，12/3 照原样）；points 恒等于 months 个
  边界   —— limit 1~20（0 与 21 拒绝并给中文文案，1 与 20 放行）；direction 未知回落 loss
  校验   —— sku-history 缺 skuId / skuId<=0 报「请指定 SKU」；不存在的 SKU 返回空点集 + 名称 null
  区间   —— from 是月初、to 是次月 1 日（左闭右开），首尾月份键与 months 对得上
  口径   —— 只算 status=3 且 counted_qty 非空；盘点中 / 待审核 / 已取消都不进视图；
             空月补零（finishedCount=0 且 label 仍在）；净差异逐点恒等于盘盈 − 盘亏
  趋势   —— 造 4 张跨月完成单（5 个月前 / 1 个月前 / 两张本月），与本套基线逐月做差：
             5 月前桶 gain+2 loss+2 net 0 diffLines+2 skuCount 2；
             上月桶 loss+3 diffLines+1；本月桶 finishedCount+2 diffLines+1
  排行   —— loss 榜命中盘亏 SKU（times 3 / loss 5 / net -5），gain 榜命中盘盈 SKU；
             最近一次差异取最新单（本月零差异单 → lastDiff 0）；limit 生效
  历史   —— 单 SKU 按完成时间倒序 3 行、差异 0/-3/-2；months=3 只回 2 行；删单后回空
  清场   —— 删本套盘点单与明细、删本套库存流水、删自建商品，趋势与基线深度相等

口径：
  三份视图共用 M62 的同一字面：status=3 + counted_qty IS NOT NULL + deleted=0 +
  按 finished_at 区间归集（左闭右开）+ 差异现算 counted − book。
  本套自建商品与 SKU（名称带 TAG），不碰演示 SKU；清场物理删除。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V44（idx_stocktake_finished）+ 纯读零建表。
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

BUCKET_KEYS = (
    "finishedCount",
    "skuCount",
    "countedLines",
    "diffLines",
    "gainQty",
    "lossQty",
    "netQty",
)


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
                 {"phone": phone, "password": "abc123456", "nickname": f"趋势{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册趋势测试会员失败：{phone} -> {st} {r}")
    return token


# ---------- 月份工具 ----------
def month_key(offset=0):
    """本月往前 offset 个自然月的键（yyyy-MM）；offset 取负数即往后看（算次月 1 日）。"""
    now = time.localtime()
    year, month = now.tm_year, now.tm_mon - offset
    while month <= 0:
        month += 12
        year -= 1
    while month > 12:
        month -= 12
        year += 1
    return f"{year:04d}-{month:02d}"


def month_first_day(offset=0):
    return month_key(offset) + "-01"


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
        "name": f"趋势样品-{TAG}",
        "categoryId": category_id,
        "skus": [
            {"name": "趋势规格A", "price": 19.90, "stock": 20},
            {"name": "趋势规格B", "price": 29.90, "stock": 50},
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
    return spu_id, int(rows[0][0]), int(rows[1][0])


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return None if value in (None, "NULL", "") else int(value)


# ---------- 盘点单 ----------
def create_st(body):
    return call("POST", "/api/admin/stocktakes", body, ADMIN)


def st_detail(st_id):
    return call("GET", f"/api/admin/stocktakes/{st_id}", None, ADMIN)


def st_items(st_id):
    return (data_of(st_detail(st_id)) or {}).get("items") or []


def save_counts(st_id, items):
    return call("PUT", f"/api/admin/stocktakes/{st_id}/items", {"items": items}, ADMIN)


def st_submit(st_id):
    return call("POST", f"/api/admin/stocktakes/{st_id}/submit", {}, ADMIN)


def st_confirm(st_id):
    return call("POST", f"/api/admin/stocktakes/{st_id}/confirm", {}, ADMIN)


def st_cancel(st_id):
    return call("POST", f"/api/admin/stocktakes/{st_id}/cancel", {}, ADMIN)


def create_stocktake(name, sku_ids):
    """建一张手工选盘点单，返回 (id, 单号, {skuId: 明细行 id}）。"""
    st, r = create_st({"name": f"{name}-{TAG}", "scope": 3, "skuIds": sku_ids})
    created = data_of((st, r)) or {}
    st_id = created.get("id")
    if not st_id:
        sys.exit(f"建盘点单失败：{st} {r}")
    return st_id, created.get("stocktakeNo"), {
        int(item["skuId"]): int(item["id"]) for item in st_items(st_id)
    }


def finish_stocktake(name, sku_ids, counts_by_sku):
    """建单 → 填实盘 → 提交 → 确认，返回 (id, 单号)。"""
    st_id, no, items = create_stocktake(name, sku_ids)
    body = [{"itemId": items[sku], "countedQty": qty, "reason": "趋势回归"}
            for sku, qty in counts_by_sku.items()]
    save_counts(st_id, body)
    st_submit(st_id)
    st, r = st_confirm(st_id)
    if code_of((st, r)) != 0:
        sys.exit(f"确认盘点单失败：{st} {r}")
    return st_id, no


def move_finished(st_id, finished_at):
    """把完成时间挪到指定月份（趋势按 finished_at 归集，不挪只能全挤在本月）。"""
    return sql_exec(f"update pms_stocktake set finished_at = '{finished_at}' where id = {st_id};")


# ---------- M63 三个读口 ----------
def trend(months=None, token="__admin__"):
    query = "" if months is None else "?" + urllib.parse.urlencode({"months": months})
    return call("GET", "/api/admin/stocktakes/trend" + query, None,
                ADMIN if token == "__admin__" else token)


def ranking(months=None, direction=None, limit=None, token="__admin__"):
    params = {}
    if months is not None:
        params["months"] = months
    if direction is not None:
        params["direction"] = direction
    if limit is not None:
        params["limit"] = limit
    query = ("?" + urllib.parse.urlencode(params)) if params else ""
    return call("GET", "/api/admin/stocktakes/sku-ranking" + query, None,
                ADMIN if token == "__admin__" else token)


def history(sku_id=None, months=None, token="__admin__"):
    params = {}
    if sku_id is not None:
        params["skuId"] = sku_id
    if months is not None:
        params["months"] = months
    query = ("?" + urllib.parse.urlencode(params)) if params else ""
    return call("GET", "/api/admin/stocktakes/sku-history" + query, None,
                ADMIN if token == "__admin__" else token)


def points_of(view):
    return (view or {}).get("points") or []


def point_of(view, month):
    for point in points_of(view):
        if point.get("month") == month:
            return point
    return None


def bucket_delta(after, before, month):
    """某个自然月的桶做差（开发库有演示盘点单，绝对数字不可用，只认增量）。"""
    a = point_of(after, month) or {}
    b = point_of(before, month) or {}
    return {key: int(a.get(key) or 0) - int(b.get(key) or 0) for key in BUCKET_KEYS}


def ranking_row(view, sku_id):
    for row in (view or {}).get("items") or []:
        if int(row.get("skuId") or 0) == sku_id:
            return row
    return None


def ranking_ids(view):
    return [int(row.get("skuId") or 0) for row in (view or {}).get("items") or []]


def months_between(start, end):
    """yyyy-MM-dd 之间相差的自然月数（左闭右开区间的长度）。"""
    sy, sm = int(start[0:4]), int(start[5:7])
    ey, em = int(end[0:4]), int(end[5:7])
    return (ey - sy) * 12 + (em - sm)


def main():
    global ADMIN
    ADMIN = login()
    member = new_member("会员")
    sku_a = sku_b = 0
    created_ids = []
    created_nos = []
    start_log_id = int(db_scalar("select coalesce(max(id), 0) from pms_stock_log;") or 0)

    try:
        # ---------- 权限 ----------
        st, r = call("GET", "/api/admin/stocktakes/trend")
        check("匿名查差异趋势被拒（401）", st == 401, (st, r))
        st, r = call("GET", "/api/admin/stocktakes/sku-ranking", token=member)
        check("会员查商品排行被拒（403）", st == 403, (st, r))
        st, r = trend(token=member)
        check("会员查差异趋势被拒（403）", st == 403, (st, r))
        st, r = call("GET", "/api/admin/stocktakes/sku-history")
        check("匿名查单 SKU 历史被拒（401）", st == 401, (st, r))

        # ---------- 回落与边界（不依赖数据）----------
        base_view = data_of(trend(12)) or {}
        st, r = trend(5)
        five = data_of((st, r)) or {}
        check("months=5 回落成 6（回显 months=6、点集 6 个月）",
              code_of((st, r)) == 0 and five.get("months") == 6
              and len(points_of(five)) == 6, (st, r))
        st, r = trend("abc")
        check("months=abc（非数字）不报 500，回落成 6",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("months") == 6, (st, r))
        st, r = ranking(limit="abc")
        check("limit=abc 不报 500，按默认 10 条",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("limit") == 10, (st, r))
        st, r = trend(3)
        three = data_of((st, r)) or {}
        check("months=3 返 3 个点、months=12 返 12 个点",
              len(points_of(three)) == 3 and len(points_of(base_view)) == 12,
              (len(points_of(three)), len(points_of(base_view))))
        check("点集恒等于 months 个且每条都带「N月」显示名",
              all(point.get("label") == f"{int(point['month'][5:7])}月"
                  for point in points_of(five)), points_of(five)[:2])

        # 区间左闭右开：from 是月初、to 是次月 1 日
        six = data_of(trend(6)) or {}
        check("区间是「月初 → 次月 1 日」左闭右开且长度等于 months",
              str(six.get("from", ""))[8:] == "01" and str(six.get("to", ""))[8:] == "01"
              and months_between(str(six.get("from")), str(six.get("to"))) == 6,
              (six.get("from"), six.get("to")))
        check("区间首尾与本月对齐（to 恒是次月 1 日）",
              six.get("from") == month_first_day(5) and six.get("to") == month_first_day(-1),
              (six.get("from"), six.get("to"), month_first_day(5), month_first_day(-1)))

        st, r = ranking(limit=21)
        check("limit=21 越界报「排行条数只能是 1~20 条」",
              code_of((st, r)) == 1000
              and msg_of((st, r)) == "排行条数只能是 1~20 条", (st, r))
        st, r = ranking(limit=0)
        check("limit=0 同样被拒", code_of((st, r)) == 1000
              and msg_of((st, r)) == "排行条数只能是 1~20 条", (st, r))
        st, r = ranking(limit=1)
        one = data_of((st, r)) or {}
        check("limit=1 放行且只回 1 条", code_of((st, r)) == 0 and one.get("limit") == 1
              and len(one.get("items") or []) <= 1, (st, r))
        st, r = ranking(direction="xx", limit=20)
        fallback = data_of((st, r)) or {}
        st2, r2 = ranking(direction="loss", limit=20)
        direct = data_of((st2, r2)) or {}
        check("direction=xx 回落 loss（回显 loss 且结果与 loss 一致）",
              code_of((st, r)) == 0 and fallback.get("direction") == "loss"
              and ranking_ids(fallback) == ranking_ids(direct), (st, r))

        st, r = call("GET", "/api/admin/stocktakes/sku-history?months=6", None, ADMIN)
        check("sku-history 缺 skuId 报「请指定 SKU」",
              code_of((st, r)) == 1000 and msg_of((st, r)) == "请指定 SKU", (st, r))
        st, r = history(sku_id=0)
        check("sku-history 的 skuId=0 同样报「请指定 SKU」",
              code_of((st, r)) == 1000 and msg_of((st, r)) == "请指定 SKU", (st, r))
        st, r = history(sku_id=999999, months=6)
        missing = data_of((st, r)) or {}
        check("不存在的 SKU 返回空点集 + 名称为 null（不报错）",
              code_of((st, r)) == 0 and points_of(missing) == []
              and missing.get("skuName") is None and missing.get("skuNo") is None, (st, r))

        # ---------- 造自建商品 ----------
        category_id = first_leaf_category_id()
        spu_id, sku_a, sku_b = create_spu(category_id)
        check("自建测试商品两个 SKU 库存为 20 / 50",
              stock_of(sku_a) == 20 and stock_of(sku_b) == 50,
              (stock_of(sku_a), stock_of(sku_b)))
        sku_a_no = db_scalar(f"select sku_no from pms_sku where id={sku_a};")
        sku_b_no = db_scalar(f"select sku_no from pms_sku where id={sku_b};")

        # ---------- 造 4 张跨月完成单 ----------
        # A（5 个月前）：A 盘亏 2、B 盘盈 2 → 该月 gain 2 / loss 2 / net 0
        a_id, a_no = finish_stocktake("趋势A", [sku_a, sku_b], {sku_a: 18, sku_b: 52})
        created_ids.append(a_id)
        created_nos.append(a_no)
        move_finished(a_id, month_day(5, 12))
        # B（1 个月前）：A 再盘亏 3
        b_id, b_no = finish_stocktake("趋势B", [sku_a], {sku_a: 15})
        created_ids.append(b_id)
        created_nos.append(b_no)
        move_finished(b_id, month_day(1, 8))
        # C（本月，零差异）+ D（本月，B 盘亏 1）
        c_id, c_no = finish_stocktake("趋势C", [sku_a], {sku_a: 15})
        created_ids.append(c_id)
        created_nos.append(c_no)
        d_id, d_no = finish_stocktake("趋势D", [sku_b], {sku_b: 51})
        created_ids.append(d_id)
        created_nos.append(d_no)
        check("四张跨月完成单都落成已完成（状态 3）",
              all(str(db_scalar(f"select status from pms_stocktake where id={sid};")) == "3"
                  for sid in (a_id, b_id, c_id, d_id)),
              [db_scalar(f"select status from pms_stocktake where id={sid};")
               for sid in (a_id, b_id, c_id, d_id)])
        check("完成时间已挪到目标月（5 个月前 / 1 个月前 / 本月 / 本月）",
              [str(db_scalar(f"select left(finished_at, 7) from pms_stocktake where id={sid};"))
               for sid in (a_id, b_id, c_id, d_id)]
              == [month_key(5), month_key(1), month_key(0), month_key(0)],
              [str(db_scalar(f"select left(finished_at, 7) from pms_stocktake where id={sid};"))
               for sid in (a_id, b_id, c_id, d_id)])

        # ---------- 趋势：逐月做差 ----------
        view12 = data_of(trend(12)) or {}
        gain_loss_month = bucket_delta(view12, base_view, month_key(5))
        check("5 个月前桶：单数 +1、SKU +2、差异行 +2",
              gain_loss_month["finishedCount"] == 1 and gain_loss_month["skuCount"] == 2
              and gain_loss_month["diffLines"] == 2, gain_loss_month)
        check("5 个月前桶：盘盈 +2、盘亏 +2、净差 0（同月盈与亏同时存在）",
              gain_loss_month["gainQty"] == 2 and gain_loss_month["lossQty"] == 2
              and gain_loss_month["netQty"] == 0, gain_loss_month)
        loss_month = bucket_delta(view12, base_view, month_key(1))
        check("1 个月前桶：盘亏 +3、盘盈 0、净差 -3、差异行 +1",
              loss_month["lossQty"] == 3 and loss_month["gainQty"] == 0
              and loss_month["netQty"] == -3 and loss_month["diffLines"] == 1, loss_month)
        this_month = bucket_delta(view12, base_view, month_key(0))
        check("本月桶：两张单 +2、差异行只 +1（零差异单不贡献行）",
              this_month["finishedCount"] == 2 and this_month["diffLines"] == 1, this_month)
        check("本月桶：盘亏 +1、盘盈 0、净差 -1",
              this_month["lossQty"] == 1 and this_month["gainQty"] == 0
              and this_month["netQty"] == -1, this_month)
        check("净差异逐点恒等于「盘盈 − 盘亏」（12 个点）",
              all(int(p.get("netQty") or 0)
                  == int(p.get("gainQty") or 0) - int(p.get("lossQty") or 0)
                  for p in points_of(view12)), points_of(view12)[:2])
        empties = [p for p in points_of(view12) if int(p.get("finishedCount") or 0) == 0]
        check("空月补零：没有单的月份点还在且五项全是 0、显示名照旧",
              len(empties) >= 1 and all(
                  int(p.get("gainQty") or 0) == 0 and int(p.get("lossQty") or 0) == 0
                  and int(p.get("diffLines") or 0) == 0 and int(p.get("netQty") or 0) == 0
                  and p.get("label") for p in empties),
              [(p["month"], p["finishedCount"]) for p in empties])

        # months=3 的区间不含 5 个月前那张单
        view3 = data_of(trend(3)) or {}
        check("months=3 时点集只到上上月，5 个月前那个月根本不在点集里",
              month_key(5) not in [p.get("month") for p in points_of(view3)]
              and [p.get("month") for p in points_of(view3)]
              == [month_key(2), month_key(1), month_key(0)], view3.get("from"))

        # ---------- 排行 ----------
        loss_view = data_of(ranking(months=12, direction="loss", limit=20)) or {}
        row_a = ranking_row(loss_view, sku_a)
        check("loss 榜命中盘亏 SKU：被盘 3 次、盘亏 5、净 -5",
              row_a is not None and int(row_a.get("times") or 0) == 3
              and int(row_a.get("lossQty") or 0) == 5
              and int(row_a.get("netQty") or 0) == -5, row_a)
        check("loss 榜的 skuNo / skuName 取自主数据",
              row_a is not None and row_a.get("skuNo") == sku_a_no
              and str(row_a.get("spuName") or "").startswith("趋势样品-"),
              row_a)
        loss_ids = ranking_ids(loss_view)
        check("loss 榜里盘亏 5 的 SKU 排在盘亏 1 的前面",
              sku_a in loss_ids and sku_b in loss_ids
              and loss_ids.index(sku_a) < loss_ids.index(sku_b), loss_ids)
        gain_view = data_of(ranking(months=12, direction="gain", limit=20)) or {}
        row_b = ranking_row(gain_view, sku_b)
        check("gain 榜命中盘盈 SKU：盘盈 2、净 +1",
              row_b is not None and int(row_b.get("gainQty") or 0) == 2
              and int(row_b.get("netQty") or 0) == 1, row_b)
        check("gain 榜不含净额不为正的 SKU（盘亏 5 那个不在）",
              ranking_row(gain_view, sku_a) is None, ranking_ids(gain_view))
        check("最近一次差异取最新单：本月零差异那张 → lastDiff 0",
              row_a is not None and int(row_a.get("lastDiff") or 0) == 0
              and str(row_a.get("lastFinishedAt") or "").startswith(month_key(0)),
              ((row_a or {}).get("lastDiff"), (row_a or {}).get("lastFinishedAt")))
        check("盘盈 SKU 的最近一次差异是本月那张盘亏 1（lastDiff -1）",
              row_b is not None and int(row_b.get("lastDiff") or -99) == -1, row_b)
        view3_loss = data_of(ranking(months=3, direction="loss", limit=20)) or {}
        row_a3 = ranking_row(view3_loss, sku_a)
        check("months=3 时盘亏只剩上月那 3 件（5 个月前的不算）",
              row_a3 is not None and int(row_a3.get("lossQty") or 0) == 3
              and int(row_a3.get("times") or 0) == 2, row_a3)
        check("months=3 时盘盈榜查不到本套 SKU（盘盈发生在 5 个月前）",
              ranking_row(data_of(ranking(months=3, direction="gain", limit=20)) or {}, sku_b) is None,
              ranking_ids(data_of(ranking(months=3, direction="gain", limit=20)) or {}))

        # ---------- 单 SKU 历史 ----------
        hist = data_of(history(sku_id=sku_a, months=12)) or {}
        hist_points = points_of(hist)
        check("单 SKU 历史 months=12 回 3 行且按完成时间倒序",
              len(hist_points) == 3
              and [p.get("diffQty") for p in hist_points] == [0, -3, -2],
              hist_points)
        check("单 SKU 历史的单号命中本套三张单（本月 → 上月 → 5 个月前）",
              [p.get("stocktakeNo") for p in hist_points] == [c_no, b_no, a_no],
              [p.get("stocktakeNo") for p in hist_points])
        check("单 SKU 历史带回账面快照（15 / 18 / 20）与实盘（15 / 15 / 18）",
              [int(p.get("bookQty") or -1) for p in hist_points] == [15, 18, 20]
              and [int(p.get("countedQty") or -1) for p in hist_points] == [15, 15, 18],
              [(p.get("bookQty"), p.get("countedQty")) for p in hist_points])
        check("单 SKU 历史带 SKU 名称与编码",
              hist.get("skuNo") == sku_a_no and hist.get("skuName") == "趋势规格A"
              and str(hist.get("spuName") or "").startswith("趋势样品-"), hist)
        hist3 = data_of(history(sku_id=sku_a, months=3)) or {}
        check("单 SKU 历史 months=3 只回 2 行（5 个月前那张出区间）",
              len(points_of(hist3)) == 2, points_of(hist3))

        # ---------- 盘点中 / 待审核 / 已取消都不进视图 ----------
        pending_id, pending_no, pending_items = create_stocktake("趋势E", [sku_a])
        created_ids.append(pending_id)
        created_nos.append(pending_no)
        save_counts(pending_id, [{"itemId": pending_items[sku_a], "countedQty": 99,
                                  "reason": "待审核不算"}])
        st_submit(pending_id)
        counting_id, counting_no, counting_items = create_stocktake("趋势F", [sku_a, sku_b])
        created_ids.append(counting_id)
        created_nos.append(counting_no)
        save_counts(counting_id, [
            {"itemId": counting_items[sku_a], "countedQty": 1, "reason": "盘点中不算"},
            {"itemId": counting_items[sku_b], "countedQty": 1, "reason": "盘点中不算"},
        ])
        canceled_id, canceled_no, canceled_items = create_stocktake("趋势G", [sku_b])
        created_ids.append(canceled_id)
        created_nos.append(canceled_no)
        save_counts(canceled_id, [{"itemId": canceled_items[sku_b], "countedQty": 999,
                                   "reason": "已取消不算"}])
        st_cancel(canceled_id)
        view12_after = data_of(trend(12)) or {}
        check("待审核 / 盘点中 / 已取消三张单都不进趋势（12 个点逐点不变）",
              points_of(view12_after) == points_of(view12),
              [(p["month"], p["finishedCount"]) for p in points_of(view12_after)])
        loss_after = data_of(ranking(months=12, direction="loss", limit=20)) or {}
        row_a_after = ranking_row(loss_after, sku_a)
        check("非完成单不影响排行（盘亏仍是 5、次数仍是 3）",
              row_a_after is not None and int(row_a_after.get("lossQty") or 0) == 5
              and int(row_a_after.get("times") or 0) == 3, row_a_after)
        hist_after = data_of(history(sku_id=sku_a, months=12)) or {}
        check("非完成单不进单 SKU 历史（仍是 3 行）",
              len(points_of(hist_after)) == 3, points_of(hist_after))

        # ---------- 汇总交叉 ----------
        summary = data_of(call("GET", "/api/admin/stocktakes/summary", token=ADMIN)) or {}
        this_point = point_of(view12_after, month_key(0)) or {}
        check("本月汇总与趋势本月点一致（同一字面，两处数字不能两套）",
              int(summary.get("finishedThisMonth") or 0) == int(this_point.get("finishedCount") or 0)
              and int(summary.get("monthGainQty") or 0) == int(this_point.get("gainQty") or 0)
              and int(summary.get("monthLossQty") or 0) == int(this_point.get("lossQty") or 0),
              (summary, this_point))

    finally:
        # ---------- 清场 ----------
        ids = ",".join(str(i) for i in created_ids if i) or "0"
        nos = ",".join(f"'{n}'" for n in created_nos if n) or "''"
        sql_exec(f"delete from pms_stocktake_item where stocktake_id in ({ids});")
        sql_exec(f"delete from pms_stocktake where id in ({ids});")
        sql_exec(f"delete from pms_stock_log where id > {start_log_id} and change_type = 9;")
        sql_exec(f"delete from pms_sku where spu_id in "
                 f"(select id from (select id from pms_spu where name='趋势样品-{TAG}') t);")
        sql_exec(f"delete from pms_spu where name='趋势样品-{TAG}';")

        check("清场后本套盘点单与明细都没了",
              db_scalar(f"select count(*) from pms_stocktake where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_stocktake_item "
                            f"where stocktake_id in ({ids});") == "0", ids)
        check("清场后本套盘点调整流水已删（按单号）",
              db_scalar(f"select count(*) from pms_stock_log where order_no in ({nos});") == "0",
              nos)
        check("清场后自建商品与 SKU 已删",
              db_scalar(f"select count(*) from pms_spu where name='趋势样品-{TAG}';") == "0"
              and db_scalar(f"select count(*) from pms_sku where id in ({sku_a}, {sku_b});") == "0",
              TAG)
        check("清场后趋势与本套基线深度相等（12 个点逐点一致）",
              points_of(data_of(trend(12)) or {}) == points_of(base_view),
              points_of(data_of(trend(12)) or {}))

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M63 盘点差异趋势与商品差异排行（纯读三视图）通过 ✅")


if __name__ == "__main__":
    main()
