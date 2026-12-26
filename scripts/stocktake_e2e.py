#!/usr/bin/env python3
"""M62 库存盘点单（账面快照 → 实盘 → 审核 → 按差异调整）回归（第 38 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（列表 / 建单 / 详情都拦住）
  建单   —— 名称 2~64、范围 1/2/3 各自的必填与文案、分类不存在、SKU 不存在、
             一次最多 500 个 SKU、备注 255、范围只能 1/2/3、全量/按分类/手工选三种都能建
  快照   —— book_qty = 生成时 pms_sku.stock；之后改库存不回刷；
             详情 currentStock 是实时值（与 book 不同正是「点差」）
  填数   —— 负数 / 过大 / 缺值 / 空数组 / 重复行 / 别单的明细行 / 原因 100 字
  提交流程 —— 缺盘拒绝 + 文案里的行数；提交后改数被拒；重复提交幂等；
             从盘点中直接确认被拒；已完成再取消被拒；已取消再确认被拒
  确认   —— **按差异量 DELTA 调整**（不是 SET 到实盘）：账面 50、期间卖到 45、
             实盘也填 50 → 确认后仍是 45；盘亏行 20 → 18
  零差异 —— diff=0 的行不进库存、不写流水（只写有差异的那一条 change_type=9）
  盘亏不足 —— 整单拒绝：文案带当前件数与盘亏件数，同单另一行的盘盈也不落地
  列表   —— status 筛选、keyword 命中单号与名称、关键词 32 字、分页、不存在单号
  汇总   —— counting / pending / finishedThisMonth / monthGain / monthLoss 随本套变化
  导出   —— 7 列表头、BOM、行数、diff 现算、未盘两列留空、文件名带单号
  清场   —— 删本套盘点单与明细、删本套库存流水、还原库存、删自建商品，
             且断言汇总与本套基线深度相等

口径：
  盘点单不改库存，只有「确认」写 pms_sku.stock 与 pms_stock_log(type=9)。
  本套自建商品与 SKU（名称带 TAG），不碰演示 SKU；清场物理删除。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V43（pms_stocktake / pms_stocktake_item）+ 差异现算 + DELTA 调整。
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

CSV_HEADER = ["stocktakeNo", "skuNo", "skuName", "spuName", "bookQty", "countedQty", "diffQty"]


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


def get_raw(path, token=None):
    """二进制下载：拿状态码、响应头与原始字节（导出走 text/csv，不能按 JSON 解）。"""
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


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
                 {"phone": phone, "password": "abc123456", "nickname": f"盘点{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册盘点测试会员失败：{phone} -> {st} {r}")
    return token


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
        "name": f"盘点样品-{TAG}",
        "categoryId": category_id,
        "skus": [
            {"name": "盘点规格A", "price": 19.90, "stock": 20},
            {"name": "盘点规格B", "price": 29.90, "stock": 50},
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


def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


# ---------- 盘点单 ----------
def create_st(body):
    return call("POST", "/api/admin/stocktakes", body, ADMIN)


def st_detail(st_id, token="__admin__"):
    return call("GET", f"/api/admin/stocktakes/{st_id}", None,
                ADMIN if token == "__admin__" else token)


def st_items(st_id):
    detail = data_of(st_detail(st_id)) or {}
    return detail.get("items") or []


def save_counts(st_id, items):
    return call("PUT", f"/api/admin/stocktakes/{st_id}/items", {"items": items}, ADMIN)


def st_submit(st_id):
    return call("POST", f"/api/admin/stocktakes/{st_id}/submit", {}, ADMIN)


def st_confirm(st_id):
    return call("POST", f"/api/admin/stocktakes/{st_id}/confirm", {}, ADMIN)


def st_cancel(st_id):
    return call("POST", f"/api/admin/stocktakes/{st_id}/cancel", {}, ADMIN)


def st_list(**query):
    params = {"pageNo": 1, "pageSize": 100}
    params.update({k: v for k, v in query.items() if v is not None})
    return call("GET", "/api/admin/stocktakes?" + urllib.parse.urlencode(params), None, ADMIN)


def st_summary():
    return data_of(call("GET", "/api/admin/stocktakes/summary", token=ADMIN)) or {}


def export_st(st_id):
    return get_raw(f"/api/admin/stocktakes/{st_id}/export", ADMIN)


def rows_of(pair):
    return (data_of(pair) or {}).get("records") or []


def summary_nums(summary):
    return tuple(int(summary.get(key) or 0) for key in
                 ("counting", "pending", "finishedThisMonth", "monthGainQty", "monthLossQty"))


def main():
    global ADMIN
    ADMIN = login()
    member = new_member("会员")
    created_ids = []
    created_nos = []
    start_log_id = int(db_scalar("select coalesce(max(id), 0) from pms_stock_log;") or 0)
    base_summary = st_summary()
    base_nums = summary_nums(base_summary)

    try:
        # ---------- 权限 ----------
        st, r = call("GET", "/api/admin/stocktakes")
        check("匿名查盘点列表被拒（401）", st == 401, (st, r))
        st, r = call("GET", "/api/admin/stocktakes", token=member)
        check("会员查盘点列表被拒（403）", st == 403, (st, r))
        st, r = call("POST", "/api/admin/stocktakes", {"name": "匿名盘点", "scope": 1})
        check("匿名建盘点单被拒（401）", st == 401, (st, r))
        st, r = call("POST", "/api/admin/stocktakes", {"name": "会员盘点", "scope": 1}, member)
        check("会员建盘点单被拒（403）", st == 403, (st, r))

        # ---------- 建单校验 ----------
        st, r = create_st({"name": "", "scope": 1})
        check("名称为空报「盘点名称必填，2~64 字」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "盘点名称必填，2~64 字", (st, r))
        st, r = create_st({"name": "A", "scope": 1})
        check("名称只有 1 个字同样被拒", code_of((st, r)) == 1000
              and msg_of((st, r)) == "盘点名称必填，2~64 字", (st, r))
        st, r = create_st({"name": "盘" * 65, "scope": 1})
        check("名称 65 字报「盘点名称最多 64 字」", code_of((st, r)) == 400
              and msg_of((st, r)) == "name 盘点名称最多 64 字", (st, r))
        st, r = create_st({"name": "分类盘点", "scope": 2})
        check("按分类不给分类报「请选择分类」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "请选择分类", (st, r))
        st, r = create_st({"name": "分类盘点", "scope": 2, "categoryId": 999999})
        check("分类不存在报「分类不存在：999999」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "分类不存在：999999", (st, r))
        st, r = create_st({"name": "手工盘点", "scope": 3, "skuIds": []})
        check("手工选不给 SKU 报「请选择至少一个 SKU」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "请选择至少一个 SKU", (st, r))
        st, r = create_st({"name": "手工盘点", "scope": 3, "skuIds": list(range(1, 502))})
        check("501 个 SKU 报「一次最多选择 500 个 SKU」", code_of((st, r)) == 400
              and msg_of((st, r)) == "skuIds 一次最多选择 500 个 SKU", (st, r))
        st, r = create_st({"name": "手工盘点", "scope": 3, "skuIds": [999999]})
        check("SKU 不存在报「SKU 不存在：999999」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "SKU 不存在：999999", (st, r))
        st, r = create_st({"name": "备注盘点", "scope": 1, "remark": "备" * 256})
        check("备注 256 字报「备注最多 255 字」", code_of((st, r)) == 400
              and msg_of((st, r)) == "remark 备注最多 255 字", (st, r))
        st, r = create_st({"name": "范围盘点", "scope": 4})
        check("范围 4 报「盘点范围只能是 1/2/3」", code_of((st, r)) == 400
              and msg_of((st, r)) == "scope 盘点范围只能是 1/2/3", (st, r))
        st, r = call("GET", "/api/admin/stocktakes?" + urllib.parse.urlencode(
            {"keyword": "盘" * 33}), None, ADMIN)
        check("列表关键词 33 字报「关键词最多 32 字」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "关键词最多 32 字", (st, r))

        # ---------- 造自建商品 ----------
        category_id = first_leaf_category_id()
        spu_id, sku_a, sku_b = create_spu(category_id)
        check("自建测试商品两个 SKU 库存为 20 / 50",
              stock_of(sku_a) == 20 and stock_of(sku_b) == 50,
              (stock_of(sku_a), stock_of(sku_b)))

        # ---------- 建单：手工选（快照） ----------
        st, r = create_st({"name": f"抽盘-{TAG}", "scope": 3, "skuIds": [sku_a, sku_b],
                           "remark": f"e2e-{TAG} 点差与差异"})
        first = data_of((st, r)) or {}
        first_id = first.get("id")
        check("手工选建单成功（盘点中 + 单号 PC 前缀）",
              code_of((st, r)) == 0 and first.get("status") == 1
              and str(first.get("stocktakeNo", "")).startswith("PC")
              and len(str(first.get("stocktakeNo", ""))) == 16,
              (st, r))
        check("建单 itemCount = 2、状态文案「盘点中」",
              first.get("itemCount") == 2 and first.get("statusLabel") == "盘点中", first)
        if first_id:
            created_ids.append(first_id)
            created_nos.append(first.get("stocktakeNo"))
        items = st_items(first_id)
        check("快照取的是生成时库存（账面 20 / 50）",
              [int(i["bookQty"]) for i in items] == [20, 50], items)
        detail = data_of(st_detail(first_id)) or {}
        check("手工选范围摘要「手工选 2 个 SKU」", detail.get("scopeRef") == "手工选 2 个 SKU",
              detail.get("scopeRef"))
        check("未填实盘时 countedQty / diffQty 都是 null",
              all(i.get("countedQty") is None and i.get("diffQty") is None for i in items), items)
        st, r = st_list(keyword=first.get("stocktakeNo"))
        listed = rows_of((st, r))
        check("列表按单号能搜到这张单且差异为零",
              len(listed) == 1 and listed[0]["countedCount"] == 0
              and listed[0]["diffCount"] == 0 and listed[0]["gainQty"] == 0, listed)

        # 账面是快照：改库存不回刷 book_qty，但 currentStock 跟着变
        set_stock(sku_b, 45)
        items = st_items(first_id)
        by_sku = {int(i["skuId"]): i for i in items}
        check("生成后改 B 的库存：账面仍 50、当前库存变 45",
              int(by_sku[sku_b]["bookQty"]) == 50 and int(by_sku[sku_b]["currentStock"]) == 45,
              by_sku.get(sku_b))

        # ---------- 填实盘校验 ----------
        item_a = int(by_sku[sku_a]["id"])
        item_b = int(by_sku[sku_b]["id"])
        st, r = save_counts(first_id, [])
        check("空 items 报「请至少填写一行实盘」", code_of((st, r)) == 400
              and msg_of((st, r)) == "items 请至少填写一行实盘", (st, r))
        st, r = save_counts(first_id, [{"itemId": item_a, "countedQty": -1}])
        check("实盘填负数报「实盘件数不能为负数」", code_of((st, r)) == 400
              and msg_of((st, r)) == "items[0].countedQty 实盘件数不能为负数", (st, r))
        st, r = save_counts(first_id, [{"itemId": item_a, "countedQty": 1000000}])
        check("实盘超上限报「实盘件数过大」", code_of((st, r)) == 400
              and msg_of((st, r)) == "items[0].countedQty 实盘件数过大", (st, r))
        st, r = save_counts(first_id, [{"itemId": item_a}])
        check("实盘缺值报「实盘件数不能为空」", code_of((st, r)) == 400
              and msg_of((st, r)) == "items[0].countedQty 实盘件数不能为空", (st, r))
        st, r = save_counts(first_id, [{"itemId": item_a, "countedQty": 1},
                                       {"itemId": item_a, "countedQty": 2}])
        check("同一明细行填两次被拒", code_of((st, r)) == 1000
              and msg_of((st, r)) == f"同一明细行只能填一次：{item_a}", (st, r))
        st, r = save_counts(first_id, [{"itemId": 999999, "countedQty": 1}])
        check("不存在的明细行报「盘点明细不存在：999999」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "盘点明细不存在：999999", (st, r))
        st, r = save_counts(first_id, [{"itemId": item_a, "countedQty": 18, "reason": "因" * 101}])
        check("差异原因 101 字报「差异原因最多 100 字」", code_of((st, r)) == 400
              and msg_of((st, r)) == "items[0].reason 差异原因最多 100 字", (st, r))

        # ---------- 填数 + 提交 ----------
        st, r = save_counts(first_id, [
            {"itemId": item_a, "countedQty": 18, "reason": "拆机演示损耗"},
            {"itemId": item_b, "countedQty": 50},
        ])
        saved = data_of((st, r)) or {}
        check("填完两行：已盘 2 行、差异 1 行、盘亏 2 件、盘盈 0 件",
              code_of((st, r)) == 0 and saved.get("countedCount") == 2
              and saved.get("diffCount") == 1 and saved.get("lossQty") == 2
              and saved.get("gainQty") == 0, saved)

        # 另一张单：缺盘不能提交
        st, r = create_st({"name": f"缺盘-{TAG}", "scope": 3, "skuIds": [sku_a]})
        partial = data_of((st, r)) or {}
        partial_id = partial.get("id")
        if partial_id:
            created_ids.append(partial_id)
            created_nos.append(partial.get("stocktakeNo"))
        st, r = st_submit(partial_id)
        check("有一行没实盘就提交报「还有 1 行没有实盘，请填完再提交」",
              code_of((st, r)) == 1000
              and msg_of((st, r)) == "还有 1 行没有实盘，请填完再提交", (st, r))

        st, r = st_submit(first_id)
        check("填完提交进入待审核", code_of((st, r)) == 0
              and (data_of((st, r)) or {}).get("status") == 2, (st, r))
        st, r = save_counts(first_id, [{"itemId": item_a, "countedQty": 19}])
        check("待审核再改实盘被拒「只有盘点中的单据可以修改实盘，当前状态：待审核」",
              code_of((st, r)) == 1000
              and msg_of((st, r)) == "只有盘点中的单据可以修改实盘，当前状态：待审核", (st, r))
        st, r = st_submit(first_id)
        check("重复提交幂等（仍待审核，不报错）", code_of((st, r)) == 0
              and (data_of((st, r)) or {}).get("status") == 2, (st, r))

        # 盘点中直接确认被拒（用缺盘那张单）
        st, r = st_confirm(partial_id)
        check("盘点中的单直接确认被拒「只有待审核的单据可以确认」",
              code_of((st, r)) == 1000
              and msg_of((st, r)) == "只有待审核的单据可以确认，当前状态：盘点中", (st, r))
        st, r = st_cancel(partial_id)
        check("盘点中的缺盘单可以取消，不影响库存",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 4
              and stock_of(sku_a) == 20 and stock_of(sku_b) == 45, (st, r))

        # ---------- 确认：按差异量 DELTA ----------
        st, r = st_confirm(first_id)
        check("待审核确认成功（已完成）", code_of((st, r)) == 0
              and (data_of((st, r)) or {}).get("status") == 3, (st, r))
        check("确认后 A 20 → 18（盘亏 2 落地）", stock_of(sku_a) == 18, stock_of(sku_a))
        check("确认后 B 保持 45：实盘填 50 ≠ SET 到 50（点差被保住）",
              stock_of(sku_b) == 45, stock_of(sku_b))
        logs = db_rows(f"select change_type, change_qty, order_no from pms_stock_log "
                       f"where order_no='{first.get('stocktakeNo')}' order by id;") or []
        check("只给有差异的 A 写了 1 条盘点调整流水（type=9 / -2）",
              len(logs) == 1 and logs[0][0] == "9" and logs[0][1] == "-2"
              and logs[0][2] == first.get("stocktakeNo"), logs)
        after = data_of(st_detail(first_id)) or {}
        after_items = {int(i["skuId"]): i for i in (after.get("items") or [])}
        check("确认后账面仍是快照（20 / 50），差异仍是 -2 / 0",
              int(after_items[sku_a]["bookQty"]) == 20 and int(after_items[sku_b]["bookQty"]) == 50
              and after_items[sku_a]["diffQty"] == -2 and after_items[sku_b]["diffQty"] == 0,
              after_items)
        st, r = st_confirm(first_id)
        check("重复确认幂等（仍已完成，不重复调库存）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 3
              and stock_of(sku_a) == 18, (st, r))
        st, r = st_cancel(first_id)
        check("已完成的单不能取消「只有盘点中或待审核的单据可以取消」",
              code_of((st, r)) == 1000
              and msg_of((st, r)) == "只有盘点中或待审核的单据可以取消，当前状态：已完成", (st, r))

        # ---------- 零差异单：确认不动库存、不写流水 ----------
        st, r = create_st({"name": f"零差异-{TAG}", "scope": 3, "skuIds": [sku_a, sku_b]})
        zero = data_of((st, r)) or {}
        zero_id = zero.get("id")
        if zero_id:
            created_ids.append(zero_id)
            created_nos.append(zero.get("stocktakeNo"))
        zero_items = {int(i["skuId"]): int(i["id"]) for i in st_items(zero_id)}
        save_counts(zero_id, [
            {"itemId": zero_items[sku_a], "countedQty": 18},
            {"itemId": zero_items[sku_b], "countedQty": 45},
        ])
        st_submit(zero_id)
        log_before = int(db_scalar("select count(*) from pms_stock_log where change_type=9;") or 0)
        st, r = st_confirm(zero_id)
        log_after = int(db_scalar("select count(*) from pms_stock_log where change_type=9;") or 0)
        check("零差异单确认成功且库存不变（18 / 45）",
              code_of((st, r)) == 0 and stock_of(sku_a) == 18 and stock_of(sku_b) == 45,
              (st, r))
        check("零差异确认不写盘点调整流水（0 件不落流水）", log_after == log_before,
              (log_before, log_after))

        # ---------- 盘亏不足：整单拒绝 ----------
        st, r = create_st({"name": f"亏不足-{TAG}", "scope": 3, "skuIds": [sku_a, sku_b]})
        lack = data_of((st, r)) or {}
        lack_id = lack.get("id")
        if lack_id:
            created_ids.append(lack_id)
            created_nos.append(lack.get("stocktakeNo"))
        lack_items = {int(i["skuId"]): int(i["id"]) for i in st_items(lack_id)}
        save_counts(lack_id, [
            {"itemId": lack_items[sku_a], "countedQty": 0, "reason": "全丢"},
            {"itemId": lack_items[sku_b], "countedQty": 55, "reason": "多出来"},
        ])
        st_submit(lack_id)
        set_stock(sku_a, 10)
        st, r = st_confirm(lack_id)
        expect_lack = f"盘亏后可用库存不足：「{db_scalar(f'select sku_no from pms_sku where id={sku_a};')}」 当前 10 件，盘亏 18 件"
        check("盘亏超出可用库存整单拒绝且文案带当前件数与盘亏件数",
              code_of((st, r)) == 1000 and msg_of((st, r)) == expect_lack, (st, r))
        check("整单拒绝后同单另一行的盘盈也没落地（B 仍 45）",
              stock_of(sku_b) == 45, stock_of(sku_b))
        check("整单拒绝后单据仍是待审核（状态没被抢走）",
              (data_of(st_detail(lack_id)) or {}).get("status") == 2,
              (data_of(st_detail(lack_id)) or {}).get("status"))
        st, r = st_cancel(lack_id)
        check("待审核的单可以取消，库存不动（A 仍 10）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 4
              and stock_of(sku_a) == 10, (st, r))
        st, r = st_confirm(lack_id)
        check("已取消的单再确认被拒「只有待审核的单据可以确认，当前状态：已取消」",
              code_of((st, r)) == 1000
              and msg_of((st, r)) == "只有待审核的单据可以确认，当前状态：已取消", (st, r))
        st, r = st_cancel(lack_id)
        check("重复取消幂等（仍已取消）", code_of((st, r)) == 0
              and (data_of((st, r)) or {}).get("status") == 4, (st, r))
        set_stock(sku_a, 18)

        # ---------- 取消单（盘点中取消） + 未盘导出 ----------
        st, r = create_st({"name": f"未盘-{TAG}", "scope": 3, "skuIds": [sku_a, sku_b]})
        blank = data_of((st, r)) or {}
        blank_id = blank.get("id")
        if blank_id:
            created_ids.append(blank_id)
            created_nos.append(blank.get("stocktakeNo"))
        status_code, headers, body = export_st(blank_id)
        text = body.decode("utf-8-sig")
        lines = [line for line in text.splitlines() if line.strip()]
        check("未盘单导出仍是 7 列表头", text.splitlines()[0].split(",") == CSV_HEADER,
              text.splitlines()[:1])
        check("未盘行导出 countedQty / diffQty 留空（不写 0）",
              len(lines) == 3 and all(
                  line.split(",")[5] == "" and line.split(",")[6] == "" for line in lines[1:]),
              lines)
        st, r = st_cancel(blank_id)
        check("盘点中的单可以取消（状态 4、已盘 0 行）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 4
              and (data_of((st, r)) or {}).get("countedCount") == 0, (st, r))

        # ---------- 全量与按分类范围 ----------
        all_count = int(db_scalar("select count(*) from pms_sku where deleted=0 and status=1;") or 0)
        st, r = create_st({"name": f"全量-{TAG}", "scope": 1})
        whole = data_of((st, r)) or {}
        whole_id = whole.get("id")
        if whole_id:
            created_ids.append(whole_id)
            created_nos.append(whole.get("stocktakeNo"))
        check("全量范围建单：明细行数 = 全部启用 SKU 数",
              code_of((st, r)) == 0 and whole.get("itemCount") == all_count,
              (whole.get("itemCount"), all_count))
        check("全量范围摘要「全部启用 SKU」",
              (data_of(st_detail(whole_id)) or {}).get("scopeRef") == "全部启用 SKU",
              (data_of(st_detail(whole_id)) or {}).get("scopeRef"))
        st_cancel(whole_id)

        st, r = create_st({"name": f"分类盘-{TAG}", "scope": 2, "categoryId": category_id})
        by_cat = data_of((st, r)) or {}
        by_cat_id = by_cat.get("id")
        if by_cat_id:
            created_ids.append(by_cat_id)
            created_nos.append(by_cat.get("stocktakeNo"))
        cat_nos = db_rows(f"select s.sku_no from pms_sku s join pms_spu p on p.id=s.spu_id "
                          f"where p.category_id={category_id} and s.deleted=0 and s.status=1 "
                          f"order by s.spu_id, s.id;") or []
        check("按分类建单：明细行数 = 该分类（含子分类）下的启用 SKU 数",
              code_of((st, r)) == 0 and by_cat.get("itemCount") == len(cat_nos),
              (by_cat.get("itemCount"), len(cat_nos)))
        check("按分类范围摘要带分类与子分类数",
              str((data_of(st_detail(by_cat_id)) or {}).get("scopeRef", "")).startswith(
                  f"分类 #{category_id}（"), (data_of(st_detail(by_cat_id)) or {}).get("scopeRef"))
        st_cancel(by_cat_id)

        # ---------- 列表与汇总 ----------
        st, r = st_list(status=3, keyword=TAG)
        finished = rows_of((st, r))
        check("按状态=已完成 + 关键词筛出本套两张已完成单",
              len(finished) == 2 and all(row["status"] == 3 for row in finished),
              [row["stocktakeNo"] for row in finished])
        st, r = st_list(status=4, keyword=TAG)
        canceled = rows_of((st, r))
        check("按状态=已取消筛出本套五张已取消单", len(canceled) == 5, len(canceled))
        st, r = st_list(keyword=f"抽盘-{TAG}")
        check("关键词命中名称（不是只匹配单号）", len(rows_of((st, r))) == 1,
              [row["name"] for row in rows_of((st, r))])
        st, r = call("GET", "/api/admin/stocktakes/999999", None, ADMIN)
        check("不存在的盘点单报「盘点单不存在：999999」", code_of((st, r)) == 1000
              and msg_of((st, r)) == "盘点单不存在：999999", (st, r))
        now_summary = st_summary()
        check("本套收尾后盘点中与待审核都回到基线",
              int(now_summary.get("counting") or 0) == base_nums[0]
              and int(now_summary.get("pending") or 0) == base_nums[1], (base_summary, now_summary))
        check("本月已完成张数比基线多 2",
              int(now_summary.get("finishedThisMonth") or 0)
              == base_nums[2] + 2, (base_summary, now_summary))
        check("本月盘亏件数比基线多 2、盘盈不变",
              int(now_summary.get("monthLossQty") or 0) == base_nums[4] + 2
              and int(now_summary.get("monthGainQty") or 0) == base_nums[3],
              (base_summary, now_summary))

        # ---------- 导出（已完成单） ----------
        status_code, headers, body = export_st(first_id)
        raw_text = body.decode("utf-8-sig")
        csv_lines = [line for line in raw_text.splitlines() if line.strip()]
        check("导出返回 200 + text/csv",
              status_code == 200
              and "text/csv" in str(headers.get("Content-Type", "")).lower(),
              (status_code, headers.get("Content-Type")))
        check("导出带 UTF-8 BOM", body[:3] == b"\xef\xbb\xbf", body[:3])
        check("导出文件名带盘点单号",
              first.get("stocktakeNo") in str(headers.get("Content-Disposition", "")),
              headers.get("Content-Disposition"))
        check("导出表头就是 7 列", csv_lines[0].split(",") == CSV_HEADER, csv_lines[:1])
        check("导出明细行数 = 2（表头之外）", len(csv_lines) == 3, len(csv_lines))
        body_rows = {line.split(",")[1]: line.split(",") for line in csv_lines[1:]}
        sku_a_no = db_scalar(f"select sku_no from pms_sku where id={sku_a};")
        sku_b_no = db_scalar(f"select sku_no from pms_sku where id={sku_b};")
        check("导出里 A 行 账面 20 / 实盘 18 / 差异 -2",
              body_rows.get(sku_a_no, [None] * 7)[4:7] == ["20", "18", "-2"],
              body_rows.get(sku_a_no))
        check("导出里 B 行 差异现算为 0",
              body_rows.get(sku_b_no, [None] * 7)[6] == "0", body_rows.get(sku_b_no))

    finally:
        # ---------- 清场 ----------
        ids = ",".join(str(i) for i in created_ids if i) or "0"
        nos = ",".join(f"'{n}'" for n in created_nos if n) or "''"
        sql_exec(f"delete from pms_stocktake_item where stocktake_id in ({ids});")
        sql_exec(f"delete from pms_stocktake where id in ({ids});")
        sql_exec(f"delete from pms_stock_log where id > {start_log_id} "
                 f"and change_type in (4, 9);")
        sql_exec(f"delete from pms_sku where spu_id in "
                 f"(select id from (select id from pms_spu where name='盘点样品-{TAG}') t);")
        sql_exec(f"delete from pms_spu where name='盘点样品-{TAG}';")

        check("清场后本套盘点单与明细都没了",
              db_scalar(f"select count(*) from pms_stocktake where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_stocktake_item "
                            f"where stocktake_id in ({ids});") == "0", ids)
        check("清场后本套盘点调整流水已删（按单号与 id 区间）",
              db_scalar(f"select count(*) from pms_stock_log where order_no in ({nos});") == "0",
              nos)
        check("清场后自建商品与 SKU 已删",
              db_scalar(f"select count(*) from pms_spu where name='盘点样品-{TAG}';") == "0",
              TAG)
        check("清场后汇总与本套基线深度相等",
              summary_nums(st_summary()) == base_nums, (base_nums, st_summary()))

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M62 库存盘点单（快照 → 实盘 → 审核 → 按差异调整）全链路通过 ✅")


if __name__ == "__main__":
    main()
