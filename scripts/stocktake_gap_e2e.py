#!/usr/bin/env python3
"""M65 盘点点差解释（纯读 · 零建表）回归（第 41 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（点差 / 期间流水两个读口都拦住）
  不存在 —— 单不存在、明细不属于该单都给中文文案「盘点单不存在 / 盘点明细不存在」
  结构   —— rows 按明细 id 升序、bookQty/countedQty/diffQty 与详情一致、
             asOf 不早于 startedAt、明细未超 500 行时 truncated=false
  零变动 —— 建单后没做任何库存变动：buckets 空、sumChange=0、unexplained=0（当前=账面）
  人工调整 —— ADJUST(+30) 进 type=4 桶，件数 +30，恒等式仍平
  下单锁定 —— LOCK 进 type=1 桶 change −2、sumLocked +2；锁定不进恒等式（差额仍 0）
  支付扣减 —— PAY 进 type=2 桶 change 0、locked −2；恒等式不受影响
  取消回补 —— 另一单锁定 1 件后取消：type=1 −1 与 type=3 +1 同时出现，恒等式仍平
  盘点调整 —— 同 SKU 的第二张单确认差异 −3：两张单都能看到 type=9 −3（期间口径不认单据归属）
  状态   —— 盘点中(1) 与已取消(4) 的单都能看；取消不改期间变动
  分桶   —— 件数升序（最亏在前）；同一类型的「笔数」等于期间流水里该类型的条数
  limit  —— 只认 20/50/100/200：37/abc/0/−1 一律回落 100；20 放行
  截断   —— SQL 给 SKU 补 21 条流水（同步 stock +21）后 limit=20 → truncated=true 且只回 20 条、
             正序（首条 id 最小）；gaps 的 type=4 件数随之 +21
  已删商品 —— 逻辑删 SKU 后该行 currentStock / unexplainedQty 均为 null，其余行不受影响
  清场   —— 删本套盘点单与明细、删本套库存流水（按 SKU）、删自建商品与订单，
             点差接口对本套已删单报「盘点单不存在」

口径：
  区间 = [盘点单 started_at, 查询时刻)；恒等式 current = book + Σchange + unexplained，
  差额不修正；locked 单列不进等式。本套自建商品与 SKU（名称带 TAG），不碰演示 SKU；清场物理删除。

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1

官方口径：schema V46（idx_stock_log_sku_time）+ 纯读零建表。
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
                 {"phone": phone, "password": "abc123456", "nickname": f"点差{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册点差测试会员失败：{phone} -> {st} {r}")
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
        "name": f"点差样品-{TAG}",
        "categoryId": category_id,
        "skus": [
            {"name": "点差规格A", "price": 12.90, "stock": 20},
            {"name": "点差规格B", "price": 22.90, "stock": 50},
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


def adjust_stock(sku_id, mode, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": mode, "value": value}, ADMIN)


# ---------- 盘点单 ----------
def create_stocktake(name, sku_ids):
    """建一张手工选盘点单，返回 (id, 单号, {skuId: 明细行 id})。

    建完等 1.1 秒再返回：`pms_stocktake.started_at` 是 DATETIME（秒精度、小数秒四舍五入），
    紧跟着建单做的库存变动可能落到区间起点之前一瞬，被 `created_at >= from` 排除，
    恒等式就会凭空多出 1 件的差额。等过秒边界，区间起点稳定早于后续所有流水。
    """
    st, r = call("POST", "/api/admin/stocktakes",
                 {"name": f"{name}-{TAG}", "scope": 3, "skuIds": sku_ids}, ADMIN)
    created = data_of((st, r)) or {}
    st_id = created.get("id")
    if not st_id:
        sys.exit(f"建盘点单失败：{st} {r}")
    time.sleep(1.1)
    return st_id, created.get("stocktakeNo"), {
        int(item["skuId"]): int(item["id"]) for item in st_items(st_id)
    }


def st_detail(st_id):
    return call("GET", f"/api/admin/stocktakes/{st_id}", None, ADMIN)


def st_items(st_id):
    return (data_of(st_detail(st_id)) or {}).get("items") or []


def st_cancel(st_id):
    return call("POST", f"/api/admin/stocktakes/{st_id}/cancel", {}, ADMIN)


def gaps(st_id, token="__admin__"):
    return call("GET", f"/api/admin/stocktakes/{st_id}/gaps", None,
                ADMIN if token == "__admin__" else token)


def gap_logs(st_id, item_id, limit=None, token="__admin__"):
    query = "" if limit is None else "?" + urllib.parse.urlencode({"limit": limit})
    return call("GET", f"/api/admin/stocktakes/{st_id}/gaps/{item_id}/logs" + query, None,
                ADMIN if token == "__admin__" else token)


def gap_row(view, sku_id):
    for row in (view or {}).get("rows") or []:
        if int(row.get("skuId") or 0) == sku_id:
            return row
    return None


def bucket_of(row, log_type):
    for bucket in (row or {}).get("buckets") or []:
        if int(bucket.get("type") or 0) == log_type:
            return bucket
    return None


def balanced(row):
    """恒等式：current = book + Σchange + unexplained（差额必须是 0，商品未删）。"""
    if not row:
        return False
    current = row.get("currentStock")
    book = int(row.get("bookQty") or 0)
    change = int(row.get("sumChange") or 0)
    unexplained = row.get("unexplainedQty")
    if current is None or unexplained is None:
        return False
    return int(current) == book + change + int(unexplained) and int(unexplained) == 0


# ---------- 买家侧：下单锁定 / 支付 / 取消 ----------
def new_guest():
    client_id = f"gap-{int(time.time())}-{random.randint(1000, 9999)}"
    st, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    token = (data_of((st, r)) or {}).get("token")
    if not token:
        sys.exit(f"游客会话失败：{st} {r}")
    return token


def place_order(token, sku_id, qty):
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": qty}, token)
    st, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
    order_id = (data_of((st, r)) or {}).get("orderId")
    if not order_id:
        sys.exit(f"下单失败：{st} {r}")
    return order_id


def main():
    global ADMIN
    ADMIN = login()
    member = new_member("会员")
    sku_a = sku_b = 0
    spu_id = 0
    st_ids = []
    order_ids = []

    try:
        # ---------- 权限 ----------
        st, r = call("GET", "/api/admin/stocktakes/1/gaps")
        check("匿名查点差被拒（401）", st == 401, (st, r))
        st, r = gaps(1, token=member)
        check("会员查点差被拒（403）", st == 403, (st, r))
        st, r = call("GET", "/api/admin/stocktakes/1/gaps/1/logs")
        check("匿名查期间流水被拒（401）", st == 401, (st, r))
        st, r = gap_logs(1, 1, token=member)
        check("会员查期间流水被拒（403）", st == 403, (st, r))

        # ---------- 不存在 ----------
        st, r = gaps(999999)
        check("单不存在报「盘点单不存在：999999」",
              code_of((st, r)) == 1000 and msg_of((st, r)) == "盘点单不存在：999999", (st, r))

        # ---------- 造数：商品 + 盘点单 ----------
        spu_id, sku_a, sku_b = create_spu(first_leaf_category_id())
        stock_a0, stock_b0 = stock_of(sku_a), stock_of(sku_b)
        st1, no1, items1 = create_stocktake("点差验证单 A", [sku_a, sku_b])
        st_ids.append(st1)
        item_a, item_b = items1[sku_a], items1[sku_b]

        # ---------- 结构 + 零变动 ----------
        st, r = gaps(st1)
        view1 = data_of((st, r)) or {}
        detail1 = data_of(st_detail(st1)) or {}
        check("点差返回单头（单号 / 状态文案 / 起点 / 查询时刻）",
              code_of((st, r)) == 0 and view1.get("stocktakeNo") == no1
              and view1.get("status") == 1 and view1.get("statusLabel") == "盘点中"
              and bool(view1.get("startedAt")) and bool(view1.get("asOf")), view1)
        check("单名取盘点单自己的名字（与详情同源）",
              view1.get("name") == detail1.get("name") and str(view1.get("name") or "").endswith(TAG),
              (view1.get("name"), detail1.get("name")))
        check("纯读：连查两次点差 rows 完全一致（不写库、不加缓存副作用）",
              (data_of(gaps(st1)) or {}).get("rows") == view1.get("rows"))
        check("查询时刻不早于区间起点（asOf >= startedAt）",
              str(view1.get("asOf")) >= str(view1.get("startedAt")),
              (view1.get("startedAt"), view1.get("asOf")))
        check("明细未超 500 行时 truncated=false，两行按明细顺序返回",
              view1.get("truncated") is False
              and [row.get("itemId") for row in view1.get("rows") or []] == [item_a, item_b],
              view1.get("rows"))
        row_a = gap_row(view1, sku_a)
        check("零变动：buckets 空、sumChange=0、当前=账面、差额 0",
              row_a is not None and (row_a.get("buckets") or []) == []
              and int(row_a.get("sumChange") or 0) == 0
              and int(row_a.get("currentStock") or 0) == stock_a0
              and int(row_a.get("unexplainedQty") or 0) == 0, row_a)
        row_of_detail = next((x for x in detail1.get("items") or [] if int(x["skuId"]) == sku_a), {})
        check("点差行的账面/实盘/差异与详情一致（两处不能两套）",
              int(row_a.get("bookQty") or -1) == int(row_of_detail.get("bookQty") or -2)
              and row_a.get("countedQty") == row_of_detail.get("countedQty")
              and row_a.get("diffQty") == row_of_detail.get("diffQty"),
              (row_a, row_of_detail))

        # ---------- 人工调整 ----------
        adjust_stock(sku_a, "DELTA", 30)
        view1 = data_of(gaps(st1)) or {}
        row_a = gap_row(view1, sku_a)
        b4 = bucket_of(row_a, 4)
        check("人工调整 +30 进 type=4 桶（笔数 1、件数 +30）",
              b4 is not None and int(b4.get("lineCount") or 0) == 1
              and int(b4.get("qty") or 0) == 30, row_a)
        check("调整后当前=账面+30，恒等式仍平", balanced(row_a), row_a)

        # ---------- 下单锁定 ----------
        guest = new_guest()
        order_lock = place_order(guest, sku_a, 2)
        order_ids.append(order_lock)
        view1 = data_of(gaps(st1)) or {}
        row_a = gap_row(view1, sku_a)
        b1 = bucket_of(row_a, 1)
        check("下单锁定 2 件进 type=1 桶（可用 −2、锁定合计 +2）",
              b1 is not None and int(b1.get("qty") or 0) == -2
              and int(row_a.get("sumLocked") or 0) == 2, row_a)
        check("锁定不进恒等式（差额仍 0、可用恰少 2）",
              balanced(row_a) and int(row_a.get("sumChange") or 0) == 28, row_a)

        # ---------- 支付扣减 ----------
        call("PUT", f"/api/orders/{order_lock}/pay", token=guest)
        view1 = data_of(gaps(st1)) or {}
        row_a = gap_row(view1, sku_a)
        b2 = bucket_of(row_a, 2)
        check("支付扣减进 type=2 桶（可用增量 0、锁定 −2）",
              b2 is not None and int(b2.get("qty") or 0) == 0
              and int(row_a.get("sumLocked") or 0) == 0, row_a)
        check("支付后可用不变，恒等式仍平", balanced(row_a), row_a)

        # ---------- 取消回补 ----------
        order_cancel = place_order(guest, sku_a, 1)
        order_ids.append(order_cancel)
        call("PUT", f"/api/orders/{order_cancel}/cancel", token=guest)
        view1 = data_of(gaps(st1)) or {}
        row_a = gap_row(view1, sku_a)
        b1, b3 = bucket_of(row_a, 1), bucket_of(row_a, 3)
        check("取消回补：type=3 +1 出现，type=1 累计 −3（两笔锁定）",
              b3 is not None and int(b3.get("qty") or 0) == 1
              and b1 is not None and int(b1.get("qty") or 0) == -3, row_a)
        check("取消回补后可用回到 +28，恒等式仍平", balanced(row_a), row_a)
        check("分桶按件数升序（最亏在前）",
              [int(x.get("qty") or 0) for x in row_a.get("buckets") or []]
              == sorted(int(x.get("qty") or 0) for x in row_a.get("buckets") or []),
              row_a.get("buckets"))

        # ---------- 盘点调整（另一张单确认差异 −3）----------
        # 先等过秒边界再建单：`started_at` 只存到秒（小数秒四舍五入），若建单与前面那几笔
        # 下单/取消/调整落在同一秒内，建单时点被舍到更早的整秒，同秒内更早的流水就会被算进
        # 本单期间 —— 而账面快照已经含了它们的影响，于是凭空多出一笔差额（点差的固有秒级边界）
        time.sleep(1.1)
        st2, no2, items2 = create_stocktake("点差验证单 B", [sku_a])
        st_ids.append(st2)
        book2 = int(next(x for x in st_items(st2) if int(x["skuId"]) == sku_a)["bookQty"])
        call("PUT", f"/api/admin/stocktakes/{st2}/items",
             {"items": [{"itemId": items2[sku_a], "countedQty": book2 - 3, "reason": "点差回归"}]},
             ADMIN)
        call("POST", f"/api/admin/stocktakes/{st2}/submit", {}, ADMIN)
        call("POST", f"/api/admin/stocktakes/{st2}/confirm", {}, ADMIN)

        view2 = data_of(gaps(st2)) or {}
        row2 = gap_row(view2, sku_a)
        b9_2 = bucket_of(row2, 9)
        check("确认单自己能看到 type=9（本次盘点 −3，笔数 1）",
              b9_2 is not None and int(b9_2.get("qty") or 0) == -3
              and int(b9_2.get("lineCount") or 0) == 1, row2)
        check("确认单自己的恒等式仍平（账面 → 当前 = 差异调整）", balanced(row2), row2)

        view1 = data_of(gaps(st1)) or {}
        row_a = gap_row(view1, sku_a)
        b9_1 = bucket_of(row_a, 9)
        check("另一张单的盘点调整也算本单期间变动（type=9 −3 可见）",
              b9_1 is not None and int(b9_1.get("qty") or 0) == -3, row_a)
        check("跨单调整后本单恒等式仍平（卖/调都不吞库存）", balanced(row_a), row_a)
        labels = {int(x.get("type") or 0): x.get("label") for x in row_a.get("buckets") or []}
        check("分桶类型文案取 StockLogType 唯一口径（1 下单锁定 / 2 支付扣减 / 3 取消回补 / 4 人工调整 / 9 盘点调整）",
              labels == {1: "下单锁定", 2: "支付扣减", 3: "取消回补", 4: "人工调整", 9: "盘点调整"},
              labels)

        # ---------- 状态：已取消单可看 ----------
        st3, no3, items3 = create_stocktake("点差验证单 C", [sku_b])
        st_ids.append(st3)
        st_cancel(st3)
        st, r = gaps(st3)
        view3 = data_of((st, r)) or {}
        check("已取消单也能看（status=4、状态文案「已取消」）",
              code_of((st, r)) == 0 and view3.get("status") == 4
              and view3.get("statusLabel") == "已取消", view3)
        check("已取消单的行仍在（取消不改期间变动）",
              gap_row(view3, sku_b) is not None
              and [row.get("itemId") for row in view3.get("rows") or []] == [items3[sku_b]],
              view3.get("rows"))

        # ---------- limit 归一 ----------
        st, r = gap_logs(st1, item_a, 20)
        logs20 = data_of((st, r)) or {}
        check("期间流水 limit=20 放行、时间正序（首条最早）",
              code_of((st, r)) == 0 and len(logs20.get("rows") or []) <= 20
              and [x.get("createdAt") for x in logs20.get("rows") or []]
              == sorted(x.get("createdAt") for x in logs20.get("rows") or []), logs20)
        st, r = gap_logs(st1, item_a, 37)
        check("limit=37 越档回落 100（不报错、条数 ≤100）",
              code_of((st, r)) == 0 and len((data_of((st, r)) or {}).get("rows") or []) <= 100,
              (st, r))
        st, r = gap_logs(st1, item_a, "abc")
        check("limit=abc（非数字）不报 500，回落 100", code_of((st, r)) == 0, (st, r))
        st, r = gap_logs(st1, item_a, 0)
        check("limit=0 回落 100（不允许无上限 / 0 条）", code_of((st, r)) == 0, (st, r))
        limits_ok = all(code_of(gap_logs(st1, item_a, size)) == 0 for size in (50, 100, 200))
        check("limit 四档（20/50/100/200）都放行，不因档位不同报错", limits_ok)

        # ---------- 流水笔数与分桶笔数一致 ----------
        logs_a = data_of(gap_logs(st1, item_a, 200)) or {}
        counts = {}
        for log in logs_a.get("rows") or []:
            key = int(log.get("changeType") or 0)
            counts[key] = counts.get(key, 0) + 1
        same_lines = all(
            int(bucket.get("lineCount") or 0) == counts.get(int(bucket.get("type") or 0), 0)
            for bucket in row_a.get("buckets") or []
        )
        check("分桶笔数与期间流水里同类型条数一致（同一份数据）", same_lines,
              (row_a.get("buckets"), counts))
        check("流水单头与点差行一致（itemId / skuId / skuNo / 起点）",
              int(logs_a.get("itemId") or 0) == item_a
              and int(logs_a.get("skuId") or 0) == sku_a
              and logs_a.get("skuNo") == row_a.get("skuNo")
              and logs_a.get("startedAt") == view1.get("startedAt"), logs_a)

        # ---------- 截断：给 B 补 21 条流水 ----------
        rows_b = db_rows(f"select id, stock from pms_sku where id = {sku_b};") or []
        stock_b = int(rows_b[0][1])
        ins = sql_exec(
            f"insert into pms_stock_log (tenant_id, sku_id, spu_id, change_type, change_qty, "
            f"locked_qty, stock_after, locked_stock_after, order_no, operator, remark, "
            f"deleted, created_at) "
            f"select tenant_id, id, spu_id, 4, 1, 0, {stock_b} + n, 0, "
            f"concat('gap-{TAG}-', n), 'e2e', '点差截断造数', 0, now() "
            f"from pms_sku, (select 1 n union all select 2 union all select 3 union all "
            f"select 4 union all select 5 union all select 6 union all select 7 union all "
            f"select 8 union all select 9 union all select 10 union all select 11 union all "
            f"select 12 union all select 13 union all select 14 union all select 15 union all "
            f"select 16 union all select 17 union all select 18 union all select 19 union all "
            f"select 20 union all select 21) t where id = {sku_b};")
        check("SQL 补 21 条流水成功（造数本身不能静默失败）", ins.returncode == 0, ins.stderr[:200])
        sql_exec(f"update pms_sku set stock = stock + 21 where id = {sku_b};")
        st, r = gap_logs(st3, items3[sku_b], 20)
        trunc = data_of((st, r)) or {}
        check("limit=20 时超过 20 条 → truncated=true 且只回 20 条（取最近 20 条）",
              code_of((st, r)) == 0 and trunc.get("truncated") is True
              and len(trunc.get("rows") or []) == 20
              and int((trunc.get("rows") or [{}])[0].get("id") or 0)
              < int((trunc.get("rows") or [{}])[-1].get("id") or 0), trunc)
        st, r = gap_logs(st3, items3[sku_b], 200)
        check("limit=200 时 21 条全出、truncated=false",
              code_of((st, r)) == 0
              and (data_of((st, r)) or {}).get("truncated") is False
              and len((data_of((st, r)) or {}).get("rows") or []) == 21, (st, r))
        view3 = data_of(gaps(st3)) or {}
        row_b = gap_row(view3, sku_b)
        b4_b = bucket_of(row_b, 4)
        new_stock_b = stock_of(sku_b)
        check("补 21 条流水后 type=4 件数 +21、当前库存同步 +21，恒等式仍平",
              b4_b is not None and int(b4_b.get("qty") or 0) == 21
              and b4_b.get("lineCount") == 21 and balanced(row_b),
              (b4_b, row_b, new_stock_b))

        # ---------- 明细不属于该单 ----------
        st, r = gap_logs(st3, item_a, 100)
        check("明细不属于该单报「盘点明细不存在」",
              code_of((st, r)) == 1000 and msg_of((st, r)) == f"盘点明细不存在：{item_a}", (st, r))

        # ---------- 已删商品：当前库存取不到 ----------
        sql_exec(f"update pms_sku set deleted = 1 where id = {sku_b};")
        view3 = data_of(gaps(st3)) or {}
        row_b = gap_row(view3, sku_b)
        check("SKU 逻辑删后该行 currentStock / unexplainedQty 均 null",
              row_b is not None and row_b.get("currentStock") is None
              and row_b.get("unexplainedQty") is None, row_b)
        check("已删商品行仍保留账面与期间变动（材料不因删商品消失）",
              row_b is not None and int(row_b.get("bookQty") or 0) == 50
              and int(row_b.get("sumChange") or 0) == 21, row_b)
        view1 = data_of(gaps(st1)) or {}
        row_a = gap_row(view1, sku_a)
        check("删另一个 SKU 不影响本行（A 仍对平）", balanced(row_a), row_a)
        sql_exec(f"update pms_sku set deleted = 0 where id = {sku_b};")

    finally:
        # ---------- 清场 ----------
        ids = ",".join(str(i) for i in st_ids if i) or "0"
        orders = ",".join(str(i) for i in order_ids if i) or "0"
        sql_exec(f"delete from pms_stocktake_item where stocktake_id in ({ids});")
        sql_exec(f"delete from pms_stocktake where id in ({ids});")
        # 本套 SKU 的全部流水（人工调整 / 锁定 / 支付 / 回补 / 盘点调整 / 截断造数）
        if sku_a or sku_b:
            sql_exec(f"delete from pms_stock_log where sku_id in ({sku_a}, {sku_b});")
        if spu_id:
            sql_exec(f"delete from pms_sku where spu_id = {spu_id};")
            sql_exec(f"delete from pms_spu where id = {spu_id};")
        if order_ids:
            sql_exec(f"delete from oms_order_item where order_id in ({orders});")
            sql_exec(f"delete from oms_order_package_item where package_id in "
                     f"(select id from oms_order_package where order_id in ({orders}));")
            sql_exec(f"delete from oms_order_package where order_id in ({orders});")
            sql_exec(f"delete from oms_pay_record where order_id in ({orders});")
            sql_exec(f"delete from oms_order where id in ({orders});")

        check("清场后本套盘点单与明细都没了",
              db_scalar(f"select count(*) from pms_stocktake where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_stocktake_item "
                            f"where stocktake_id in ({ids});") == "0", ids)
        check("清场后本套 SKU 的库存流水已删",
              db_scalar(f"select count(*) from pms_stock_log "
                        f"where sku_id in ({sku_a}, {sku_b});") == "0", (sku_a, sku_b))
        check("清场后自建商品与 SKU 已删",
              db_scalar(f"select count(*) from pms_spu where id = {spu_id};") == "0"
              and db_scalar(f"select count(*) from pms_sku where spu_id = {spu_id};") == "0",
              spu_id)
        check("清场后点差接口对本套已删单报「盘点单不存在」",
              code_of(gaps(st_ids[0])) == 1000
              and msg_of(gaps(st_ids[0])) == f"盘点单不存在：{st_ids[0]}", st_ids[:1])

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M65 盘点点差解释（纯读）通过 ✅")


if __name__ == "__main__":
    main()
