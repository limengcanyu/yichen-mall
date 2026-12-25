#!/usr/bin/env python3
"""M57 供应商主数据与补货拆单回归（第 33 套，接口层）。

覆盖：
  权限   —— 匿名 401、会员 403（列表 / 新建 / 启停）
  编码   —— 留空按 id 生成 SUP{id:04d}、手填转大写、下划线中划线可用、
            占用 SUP+数字 号段被拒、非法字符被拒、超 32 位被拒
  唯一性 —— 编码重复、名称重复（含编辑时与别人重名）都被拒
  校验   —— 名称空 / 1 字 / 65 字、电话非法、备注 201 字走 DTO 400
  编辑   —— 改名成功且编码不变、可空字段可清空（库里落 NULL）
  启停   —— 停用/再启用、enabled 非法值 400、不存在的 id 报「供应商不存在」
  列表   —— keyword 命中编码/名称/联系人、status 筛选、skuCount 与库内聚合一致、分页
  SKU 三态 —— 编辑商品 skus[].supplierId：正数设置、缺省不动、0 清空；
             不存在 id 报错且不落库、负数 400；详情 SKU 下发 supplierId/supplierName
  预览   —— 预览行带 supplierId/supplierName、未指定为 null、停用供应商 supplierInactive=true
  拆单   —— 3 个 SKU 分属 2 家 + 1 个未指定 → 3 张单；顺序 supplier_id 升序、未指定最后；
             单头 supplierId/supplierName 快照、itemCount/totalQty 与明细一致；
             顶层 orderId/replenishNo 为 null、created 仍是明细总行数、splitHint 指出未指定那 1 张；
             单供应商 → 1 张且顶层回填、splitHint 为 null；全是未指定 → 1 张且 supplierName 为 null
  列表/详情 —— 补货单列表与详情都带 supplierId/supplierName
  独立到货 —— 拆单后每张单各自登记到货（互不影响）、库存按各自单号入库
  停用     —— 供应商停用不阻断补货，仍按名字快照成单
  清场     —— 补货单/明细/到货/规则/流水清零、SKU 库存与主供应商还原、本次供应商硬删

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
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
from datetime import date

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
# TAG 必须定长 7 位：手机号取末 6 位拼满 11 位（AGENTS.md 里的历史坑）
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"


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
    if not MYSQL_CONTAINER:
        return None
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "--default-character-set=utf8mb4",
             "-N", "-B", "-e", sql],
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
        ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "--default-character-set=utf8mb4",
             "-B", "-e", sql],
        capture_output=True, text=True, timeout=30,
    )


def login():
    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"管理员登录失败：{r}")
    return token


def new_member(prefix):
    """自注册独享会员（手机号用 TAG 末 6 位拼满 11 位）。"""
    phone = f"139{TAG[-6:]}{random.randint(10, 99)}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"供应{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册供应商测试会员失败：{phone} -> {st} {r}")
    return token


ADMIN = login()
MEMBER = new_member("e2e")


# ------------------------------------------------------------------ 供应商接口
def suppliers(params="", token=None):
    # query 里可能有中文关键词（联系人），必须 URL 编码后再拼
    query = urllib.parse.quote(params, safe="?=&")
    return call("GET", f"/api/admin/suppliers{query}", None, token if token is not None else ADMIN)


def create_supplier(body, token=None):
    return call("POST", "/api/admin/suppliers", body, token if token is not None else ADMIN)


def update_supplier(sid, body):
    return call("PUT", f"/api/admin/suppliers/{sid}", body, ADMIN)


def set_supplier_status(sid, enabled):
    return call("PUT", f"/api/admin/suppliers/{sid}/status", {"enabled": enabled}, ADMIN)


def supplier_of(pair):
    return data_of(pair) or {}


# ------------------------------------------------------------------ 补货接口
def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def preview_rows():
    st, r = call("GET", "/api/admin/replenish/preview?salesDays=30&pageSize=100", token=ADMIN)
    return (data_of((st, r)) or {}).get("rows") or []


def create_order(sku_ids):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": sku_ids, "salesDays": 30}, ADMIN)


def mark_ordered(order_id):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", {}, ADMIN)


def cancel_order(order_id):
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/cancel", {}, ADMIN)


def receive(order_id, items):
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts", {"items": items}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def order_rows(status=None):
    query = f"?pageSize=100{'' if status is None else f'&status={status}'}"
    st, r = call("GET", f"/api/admin/replenish/orders{query}", token=ADMIN)
    return (data_of((st, r)) or {}).get("records") or []


# ------------------------------------------------------------------ 商品编辑（挂供应商）
def spu_detail(spu_id):
    return data_of(call("GET", f"/api/admin/spus/{spu_id}", token=ADMIN)) or {}


def edit_spu_suppliers(spu_id, mapping):
    """按 {skuId: value} 编辑商品的 SKU 主供应商；value 为 SKIP 时该行不传 supplierId 字段。"""
    detail = spu_detail(spu_id)
    skus = []
    for sku in detail.get("skus") or []:
        row = {
            "id": sku["id"],
            "name": sku["name"],
            "price": sku["price"],
            "stock": sku["stock"],
            "status": sku["status"],
        }
        value = mapping.get(sku["id"], SKIP)
        if value is not SKIP:
            row["supplierId"] = value
        skus.append(row)
    body = {
        "name": detail["name"],
        "subTitle": detail.get("subTitle"),
        "mainImage": detail.get("mainImage"),
        "categoryId": detail.get("categoryId"),
        "skus": skus,
    }
    return call("PUT", f"/api/admin/spus/{spu_id}", body, ADMIN)


class _Skip:
    def __repr__(self):
        return "SKIP"


SKIP = _Skip()


def sku_supplier_in_detail(spu_id, sku_id):
    for sku in spu_detail(spu_id).get("skus") or []:
        if sku["id"] == sku_id:
            return sku
    return {}


def main():
    # ---------- 0. 场景：3 个演示 SPU / 6 个 SKU，记原状态 ----------
    rows = db_rows(
        "select k.id, k.spu_id, k.sku_no, k.stock, ifnull(k.supplier_id, -1) "
        "from yichen_mall.pms_sku k where k.deleted=0 and k.status=1 and k.tenant_id=0 "
        "order by k.id;"
    )
    if not rows or len(rows) < 6:
        sys.exit("演示数据不足：请先 ./scripts/dev.sh start && bash ./scripts/dev.sh demo")
    by_id = {int(r[0]): r for r in rows}
    # spu 140 = 1021/1022（未指定），spu 141 = 1023/1024（未指定），spu 120 = 1012/1013/1014
    need = [1021, 1022, 1023, 1024, 1012, 1013]
    missing = [x for x in need if x not in by_id]
    if missing:
        sys.exit(f"演示 SKU 缺失：{missing}（请先跑 dev.sh demo）")
    sku_spu = {x: int(by_id[x][1]) for x in need}
    original_stock = {x: int(by_id[x][3]) for x in need}
    original_supplier = {x: (int(by_id[x][4]) if by_id[x][4] not in ('', '-1') else None)
                         for x in need}
    spu_ids = sorted(set(sku_spu.values()))

    sku_a, sku_b, sku_none = 1021, 1022, 1023
    sku_single_1, sku_single_2 = 1024, 1012
    sku_off = 1013

    # 上一次跑到中途崩溃可能留下 e2e 命名的供应商，先兜底清掉（只动本套件前缀）
    sql_exec("delete from yichen_mall.pms_supplier where name like 'e2e%' "
             "and id not in (select supplier_id from yichen_mall.pms_sku "
             "where supplier_id is not null);")

    created_suppliers = []
    created_orders = []
    created_rules = []
    created_nos = []

    # ---------- 1. 权限 ----------
    st, r = call("GET", "/api/admin/suppliers", None, None)
    check("匿名访问供应商列表 401", st == 401, f"{st} {r}")
    st, r = suppliers(token=MEMBER)
    check("会员访问供应商列表 403", st == 403, f"{st} {r}")
    st, r = create_supplier({"name": f"匿名 {TAG}"}, token="")
    check("匿名新建供应商 401", st == 401, f"{st} {r}")
    st, r = call("PUT", "/api/admin/suppliers/1/status", {"enabled": 0}, MEMBER)
    check("会员启停供应商 403", st == 403, f"{st} {r}")

    # ---------- 2. 编码与校验 ----------
    st, r = create_supplier({"name": f"e2e自动 {TAG}"})
    sup_auto = supplier_of((st, r))
    check("留空编码新建成功", code_of((st, r)) == 0 and sup_auto.get("id"), f"{st} {r}")
    created_suppliers.append(sup_auto.get("id"))
    check("留空编码按 id 生成 SUP{id:04d}",
          sup_auto.get("code") == f"SUP{int(sup_auto.get('id') or 0):04d}", sup_auto.get("code"))
    check("新建默认启用、skuCount 为 0",
          sup_auto.get("status") == 1 and sup_auto.get("skuCount") == 0, sup_auto)

    manual_code = f"e2e-{TAG}"
    st, r = create_supplier({"name": f"e2e手填 {TAG}", "code": manual_code,
                             "contact": "李四", "phone": "021-55660011",
                             "address": "上海市徐汇区 1 号", "remark": f"e2e-{TAG}"})
    sup_manual = supplier_of((st, r))
    check("手填编码新建成功且统一转大写",
          code_of((st, r)) == 0 and sup_manual.get("code") == manual_code.upper(), sup_manual)
    created_suppliers.append(sup_manual.get("id"))

    st, r = create_supplier({"name": f"e2e停用 {TAG}"})
    sup_off = supplier_of((st, r))
    created_suppliers.append(sup_off.get("id"))
    check("第三家供应商新建成功", code_of((st, r)) == 0 and sup_off.get("id"), f"{st} {r}")

    st, r = create_supplier({"name": f"e2e号段 {TAG}", "code": "SUP001"})
    check("手填占用 SUP+数字 号段被拒（SUP001 也算）",
          "自动号段" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = create_supplier({"name": f"e2e号段2 {TAG}", "code": "sup0012"})
    check("小写的 SUP+数字 同样被拒", "自动号段" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    st, r = create_supplier({"name": f"e2e非法 {TAG}", "code": "_E2E01"})
    check("编码以下划线开头被拒", "以字母或数字开头" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    st, r = create_supplier({"name": f"e2e非法2 {TAG}", "code": "华东01"})
    check("编码含中文被拒", code_of((st, r)) != 0, f"{st} {msg_of((st, r))}")
    st, r = create_supplier({"name": f"e2e超长 {TAG}", "code": "A" * 33})
    check("编码超 32 位被拒", code_of((st, r)) != 0, f"{st} {msg_of((st, r))}")

    st, r = create_supplier({"name": f"e2e重复码 {TAG}", "code": manual_code})
    check("编码重复被拒", "供应商编码已存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    st, r = create_supplier({"name": f"e2e自动 {TAG}"})
    check("名称重复被拒（与自动码那家同名）", "供应商名称已存在" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")

    st, r = create_supplier({"name": ""})
    check("名称不能为空", code_of((st, r)) == 400, f"{st} {r}")
    st, r = create_supplier({"name": "短"})
    check("名称 1 字被拒（2~64 字）", code_of((st, r)) == 400, f"{st} {r}")
    st, r = create_supplier({"name": "长" * 65})
    check("名称 65 字被拒", code_of((st, r)) == 400, f"{st} {r}")
    st, r = create_supplier({"name": f"e2e电话 {TAG}", "phone": "abc123"})
    check("电话格式非法被拒（只允许数字/加号/中划线/空格）", code_of((st, r)) == 400, f"{st} {r}")
    st, r = create_supplier({"name": f"e2e备注 {TAG}", "remark": "备" * 201})
    check("备注超 200 字被拒", code_of((st, r)) == 400, f"{st} {r}")

    kept = db_scalar(f"select count(*) from yichen_mall.pms_supplier where name like '%{TAG}%';")
    check("被拒的请求都没有落库（只剩 3 家成功的）", kept == "3", kept)

    # ---------- 3. 编辑 / 启停 ----------
    st, r = update_supplier(sup_manual["id"], {"name": f"e2e手填改名 {TAG}", "contact": "王五",
                                               "phone": "0755-83221199", "address": None,
                                               "remark": None})
    check("编辑改名成功且编码不变",
          code_of((st, r)) == 0 and supplier_of((st, r)).get("name") == f"e2e手填改名 {TAG}"
          and supplier_of((st, r)).get("code") == manual_code.upper(), f"{st} {r}")
    cleared = db_scalar(
        "select concat(ifnull(address,'NULL'),'/',ifnull(remark,'NULL')) "
        f"from yichen_mall.pms_supplier where id={sup_manual['id']};")
    check("编辑可空字段传 null 能清空（updateById 会跳过 null，故走 set）",
          cleared == "NULL/NULL", cleared)
    st, r = update_supplier(sup_manual["id"], {"name": f"e2e自动 {TAG}"})
    check("编辑时与别人重名被拒", "供应商名称已存在" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")
    st, r = update_supplier(99999999, {"name": f"e2e幽灵 {TAG}"})
    check("编辑不存在的供应商报中文错误", "供应商不存在" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")

    st, r = set_supplier_status(sup_off["id"], 0)
    check("停用成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
    check("停用后库里 status=0",
          db_scalar(f"select status from yichen_mall.pms_supplier where id={sup_off['id']};") == "0",
          sup_off["id"])
    st, r = set_supplier_status(sup_off["id"], 1)
    check("再启用成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
    st, r = set_supplier_status(sup_off["id"], 2)
    check("启停值非法（2）被拒", code_of((st, r)) == 400, f"{st} {r}")
    st, r = set_supplier_status(99999999, 1)
    check("启停不存在的供应商报中文错误", "供应商不存在" in msg_of((st, r)),
          f"{st} {msg_of((st, r))}")

    # ---------- 4. 列表 / 筛选 / skuCount ----------
    st, r = suppliers(f"?keyword={manual_code.upper()}")
    hit = (data_of((st, r)) or {}).get("records") or []
    check("keyword 按编码命中（小写入参也能查到）",
          len(hit) == 1 and hit[0]["id"] == sup_manual["id"], hit[:1])
    st, r = suppliers(f"?keyword={TAG}")
    hit = (data_of((st, r)) or {}).get("records") or []
    check("keyword 命中本次新建的 3 家", len(hit) == 3, [x.get("name") for x in hit])
    st, r = suppliers("?keyword=王五")
    hit = (data_of((st, r)) or {}).get("records") or []
    check("keyword 也匹配联系人",
          sup_manual["id"] in {x["id"] for x in hit},
          [x.get("name") for x in hit])
    st, r = suppliers("?status=0")
    off_rows = (data_of((st, r)) or {}).get("records") or []
    check("status=0 只出停用的", all(x["status"] == 0 for x in off_rows), off_rows[:3])
    st, r = suppliers("?pageNo=1&pageSize=2")
    page = data_of((st, r)) or {}
    check("分页 pageSize 生效且 total >= 首页条数",
          len(page.get("records") or []) == 2 and (page.get("total") or 0) >= 2, page)

    # ---------- 5. SKU 三态（spu 140: 1021 / 1022） ----------
    spu_140 = sku_spu[sku_a]
    st, r = edit_spu_suppliers(spu_140, {sku_a: sup_auto["id"]})
    check("编辑商品给 SKU 挂供应商成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
    row_a = sku_supplier_in_detail(spu_140, sku_a)
    row_b = sku_supplier_in_detail(spu_140, sku_b)
    check("详情 SKU 下发 supplierId/supplierName",
          row_a.get("supplierId") == sup_auto["id"]
          and row_a.get("supplierName") == f"e2e自动 {TAG}", row_a)
    check("同一商品里没传 supplierId 的行保持原值（未指定仍为 null）",
          row_b.get("supplierId") in (None, 0) and row_b.get("supplierName") in (None, ""), row_b)
    check("库里 1021 已挂到该供应商",
          db_scalar(f"select supplier_id from yichen_mall.pms_sku where id={sku_a};")
          == str(sup_auto["id"]), sku_a)

    st, r = edit_spu_suppliers(spu_140, {sku_a: 0, sku_b: sup_manual["id"]})
    row_a = sku_supplier_in_detail(spu_140, sku_a)
    row_b = sku_supplier_in_detail(spu_140, sku_b)
    check("传 0 清空主供应商", code_of((st, r)) == 0 and row_a.get("supplierId") in (None, 0), row_a)
    check("清空后库内 supplier_id 为 NULL",
          db_scalar(f"select ifnull(supplier_id,'NULL') from yichen_mall.pms_sku where id={sku_a};")
          == "NULL", sku_a)
    check("同一请求里另一行设置为手填那家", row_b.get("supplierId") == sup_manual["id"], row_b)

    st, r = edit_spu_suppliers(spu_140, {sku_a: 99999999})
    check("挂不存在的供应商被拒", "供应商不存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
    check("被拒后 1021 仍是 NULL（整单回滚）",
          db_scalar(f"select ifnull(supplier_id,'NULL') from yichen_mall.pms_sku where id={sku_a};")
          == "NULL", sku_a)
    st, r = edit_spu_suppliers(spu_140, {sku_a: -1})
    check("supplierId 负数被 DTO 拦（@Min(0)）", code_of((st, r)) == 400, f"{st} {r}")

    # 复位成拆单需要的形态：1021 → 自动码那家，1022 → 手填那家
    edit_spu_suppliers(spu_140, {sku_a: sup_auto["id"], sku_b: sup_manual["id"]})
    check("拆单前场景就绪：1021/1022 分属两家不同供应商",
          sku_supplier_in_detail(spu_140, sku_a).get("supplierId") == sup_auto["id"]
          and sku_supplier_in_detail(spu_140, sku_b).get("supplierId") == sup_manual["id"],
          [sku_supplier_in_detail(spu_140, sku_a), sku_supplier_in_detail(spu_140, sku_b)])

    # ---------- 6. 预览带供应商 ----------
    for sku_id in need:
        set_stock(sku_id, 0)
    rule_items = [{"skuId": s, "safetyStock": 40, "coverDays": 1, "minOrderQty": 5,
                   "remark": f"e2e-{TAG}"} for s in need]
    st, r = save_rules(rule_items)
    check("批量保存补货参数成功（6 个 SKU）", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
    created_rules.extend(need)

    rows_map = {row["skuId"]: row for row in preview_rows()}
    p_a, p_b, p_none = rows_map.get(sku_a), rows_map.get(sku_b), rows_map.get(sku_none)
    check("预览行带 supplierId/supplierName",
          p_a and p_a.get("supplierId") == sup_auto["id"]
          and p_a.get("supplierName") == f"e2e自动 {TAG}", p_a)
    check("预览未指定供应商的行是 null", p_none and p_none.get("supplierId") in (None, 0), p_none)
    check("预览供应商已启用时 supplierInactive=false",
          p_a and p_a.get("supplierInactive") is False, p_a)

    # 停用场景：把停用那家挂到 1013 上
    spu_120 = sku_spu[sku_off]
    set_supplier_status(sup_off["id"], 0)
    edit_spu_suppliers(spu_120, {sku_off: sup_off["id"]})
    rows_map = {row["skuId"]: row for row in preview_rows()}
    p_off = rows_map.get(sku_off)
    check("供应商停用后预览给 supplierInactive=true（只提示不阻断）",
          p_off and p_off.get("supplierInactive") is True
          and p_off.get("supplierName") == f"e2e停用 {TAG}", p_off)

    # ---------- 7. 按供应商拆单：3 个 SKU → 3 张单 ----------
    st, r = create_order([sku_a, sku_b, sku_none])
    created = data_of((st, r)) or {}
    check("生成成功", code_of((st, r)) == 0, f"{st} {msg_of((st, r))}")
    orders = created.get("orders") or []
    for item in orders:
        created_orders.append(item.get("orderId"))
        created_nos.append(item.get("replenishNo"))
    check("3 个 SKU 分属 2 家 + 1 个未指定 → 拆成 3 张单",
          created.get("orderCount") == 3 and len(orders) == 3, created)
    check("created 仍是明细总行数（M55 语义不变）", created.get("created") == 3, created)
    check("多张单时顶层 orderId / replenishNo 为 null",
          created.get("orderId") is None and created.get("replenishNo") is None, created)
    check("splitHint 指出拆成 3 张且其中 1 张未指定供应商",
          created.get("splitHint") == "按供应商拆成 3 张补货单（其中 1 张未指定供应商）",
          created.get("splitHint"))
    check("分组顺序：supplier_id 升序、未指定排最后",
          [x.get("supplierId") for x in orders] == [sup_auto["id"], sup_manual["id"], None],
          [x.get("supplierId") for x in orders])
    check("每张单都带供应商名字快照",
          [x.get("supplierName") for x in orders]
          == [f"e2e自动 {TAG}", f"e2e手填改名 {TAG}", None],
          [x.get("supplierName") for x in orders])
    check("各单明细行数之和 = created",
          sum(x.get("itemCount") or 0 for x in orders) == 3, [x.get("itemCount") for x in orders])
    check("各单件数之和 = totalQty，且建议量都 > 0",
          (created.get("totalQty") or 0) > 0
          and created.get("totalQty") == sum(x.get("totalQty") or 0 for x in orders),
          created.get("totalQty"))

    no_a = orders[0].get("replenishNo")
    detail_a = order_detail(orders[0]["orderId"])
    head_a = detail_a.get("order") or {}
    check("单头落 supplier_id / supplier_name 快照",
          head_a.get("supplierId") == sup_auto["id"]
          and head_a.get("supplierName") == f"e2e自动 {TAG}", head_a)
    items_a = detail_a.get("items") or []
    suggest_a = sum(x.get("suggestQty") or 0 for x in items_a)
    check("单头 itemCount / totalQty 与明细一致",
          head_a.get("itemCount") == len(items_a) == 1
          and head_a.get("totalQty") == suggest_a and suggest_a > 0, head_a)
    check("单号形如 RP+yyyyMMdd+6 位",
          bool(re.fullmatch(r"RP\d{14}", no_a or "")), no_a)

    list_rows = {row["replenishNo"]: row for row in order_rows()}
    check("补货单列表下发 supplierId/supplierName",
          list_rows.get(no_a, {}).get("supplierName") == f"e2e自动 {TAG}", list_rows.get(no_a))

    # ---------- 8. 单供应商 → 1 张且顶层回填 ----------
    spu_141 = sku_spu[sku_single_1]
    edit_spu_suppliers(spu_141, {sku_single_1: sup_auto["id"]})
    edit_spu_suppliers(spu_120, {sku_single_2: sup_auto["id"]})
    st, r = create_order([sku_single_1, sku_single_2])
    single = data_of((st, r)) or {}
    single_orders = single.get("orders") or []
    for item in single_orders:
        created_orders.append(item.get("orderId"))
        created_nos.append(item.get("replenishNo"))
    check("同一供应商的多个 SKU 只生成 1 张单",
          single.get("orderCount") == 1 and len(single_orders) == 1, single)
    check("单张单时顶层回填 orderId / replenishNo（兼容旧调用方）",
          single.get("orderId") == (single_orders[0].get("orderId") if single_orders else None)
          and single.get("replenishNo") == (single_orders[0].get("replenishNo") if single_orders else None),
          single)
    check("单张单时 splitHint 为 null", single.get("splitHint") is None, single.get("splitHint"))
    check("单张单的明细行数为 2", (single_orders[0].get("itemCount") if single_orders else 0) == 2,
          single_orders)

    # 同 SKU 已有待下单 → 再生成被 skipped（拆单不破坏该判定）
    st, r = create_order([sku_a])
    again = data_of((st, r)) or {}
    check("同 SKU 已有待下单时再生成被跳过（拆单不影响去重判定）",
          (again.get("orderCount") or 0) == 0 and (again.get("skipped") or []), again)

    # ---------- 9. 拆单后各单独立到货 ----------
    orders_3 = [order_detail(x) for x in created_orders[:3]]
    item_a = (orders_3[0].get("items") or [{}])[0]
    mark_ordered(created_orders[0])
    st, r = receive(created_orders[0], [{"orderItemId": item_a["id"],
                                        "arrivedQty": item_a.get("suggestQty")}])
    check("第 1 张单全额到货后状态 4", code_of((st, r)) == 0
          and (data_of((st, r)) or {}).get("order", {}).get("status") == 4,
          f"{st} {msg_of((st, r))}")
    check("第 2 张单仍是待下单（互不影响）",
          order_detail(created_orders[1]).get("order", {}).get("status") == 0,
          order_detail(created_orders[1]).get("order", {}))
    check("第 3 张单仍是待下单",
          order_detail(created_orders[2]).get("order", {}).get("status") == 0,
          order_detail(created_orders[2]).get("order", {}))
    check("第 1 张单入库把 1021 库存从 0 变成该行建议量",
          db_scalar(f"select stock from yichen_mall.pms_sku where id={sku_a};") == str(suggest_a),
          db_scalar(f"select stock from yichen_mall.pms_sku where id={sku_a};"))
    logs = db_rows("select order_no, change_qty, stock_after from yichen_mall.pms_stock_log "
                   f"where sku_id={sku_a} and change_type=8 order by id desc limit 1;")
    check("入库流水挂在第 1 张单的单号上，数量与结存都是建议量",
          logs and logs[0][0] == no_a and logs[0][1] == str(suggest_a)
          and logs[0][2] == str(suggest_a), logs)

    item_b = (order_detail(created_orders[1]).get("items") or [{}])[0]
    mark_ordered(created_orders[1])
    st, r = receive(created_orders[1], [{"orderItemId": item_b["id"], "arrivedQty": 10}])
    check("第 2 张单只到 10 件 → 状态 3（部分到货）",
          code_of((st, r)) == 0
          and (data_of((st, r)) or {}).get("order", {}).get("status") == 3,
          f"{st} {msg_of((st, r))}")
    check("第 2 张单的部分到货没影响第 3 张单",
          order_detail(created_orders[2]).get("order", {}).get("status") == 0,
          order_detail(created_orders[2]).get("order", {}))

    # ---------- 10. 停用供应商不阻断补货 ----------
    st, r = create_order([sku_off])
    off_created = data_of((st, r)) or {}
    off_orders = off_created.get("orders") or []
    for item in off_orders:
        created_orders.append(item.get("orderId"))
        created_nos.append(item.get("replenishNo"))
    check("供应商停用后仍能生成补货单（不阻断）",
          off_created.get("orderCount") == 1, off_created)
    check("停用供应商的单头仍按名字快照",
          (off_orders[0].get("supplierName") if off_orders else None) == f"e2e停用 {TAG}",
          off_orders)
    if off_orders:
        mark_ordered(off_orders[0]["orderId"])
        item_off = (order_detail(off_orders[0]["orderId"]).get("items") or [{}])[0]
        st, r = receive(off_orders[0]["orderId"],
                        [{"orderItemId": item_off["id"], "arrivedQty": item_off.get("suggestQty")}])
        check("停用供应商的补货单仍可正常登记到货",
              code_of((st, r)) == 0
              and (data_of((st, r)) or {}).get("order", {}).get("status") == 4,
              f"{st} {msg_of((st, r))}")

    # ---------- 11. supplierInactive 不影响其它行 ----------
    rows_map = {row["skuId"]: row for row in preview_rows()}
    check("同一份预览里启用与停用的 supplierInactive 各自独立",
          rows_map.get(sku_a, {}).get("supplierInactive") is False
          and rows_map.get(sku_off, {}).get("supplierInactive") is True,
          [rows_map.get(sku_a, {}).get("supplierInactive"),
           rows_map.get(sku_off, {}).get("supplierInactive")])

    # ---------- 11.5 全部未指定 → 仍合成 1 张单、supplierName 为 null ----------
    cancel_order(created_orders[2])       # 释放 1023
    cancel_order(single.get("orderId"))   # 释放 1024
    edit_spu_suppliers(sku_spu[sku_none], {sku_none: 0, sku_single_1: 0})
    st, r = create_order([sku_none, sku_single_1])
    none_only = data_of((st, r)) or {}
    none_orders = none_only.get("orders") or []
    for item in none_orders:
        created_orders.append(item.get("orderId"))
        created_nos.append(item.get("replenishNo"))
    check("全部未指定时仍合成 1 张单、supplierId / supplierName 都是 null",
          none_only.get("orderCount") == 1 and len(none_orders) == 1
          and none_orders[0].get("supplierId") is None
          and none_orders[0].get("supplierName") is None
          and none_only.get("splitHint") is None, none_only)
    check("未指定那 1 张单的明细行数为 2",
          (none_orders[0].get("itemCount") if none_orders else 0) == 2, none_orders)

    # ---------- 12. 清场 ----------
    ids = ",".join(str(x) for x in created_orders if x)
    sql_exec("delete from yichen_mall.pms_replenish_receipt_item where receipt_id in "
             f"(select id from yichen_mall.pms_replenish_receipt where order_id in ({ids}));")
    sql_exec(f"delete from yichen_mall.pms_replenish_receipt where order_id in ({ids});")
    sql_exec(f"delete from yichen_mall.pms_replenish_order_item where order_id in ({ids});")
    sql_exec(f"delete from yichen_mall.pms_replenish_order where id in ({ids});")
    sql_exec("delete from yichen_mall.pms_replenish_rule "
             f"where remark='e2e-{TAG}' and sku_id in ({','.join(str(x) for x in need)});")
    nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
    if nos:
        sql_exec(f"delete from yichen_mall.pms_stock_log where change_type=8 and order_no in ({nos});")
    for sku_id, supplier in original_supplier.items():
        sql_exec("update yichen_mall.pms_sku set supplier_id="
                 f"{'NULL' if supplier is None else supplier} where id={sku_id};")
    for sku_id, stock in original_stock.items():
        set_stock(sku_id, stock)
    sup_ids = ",".join(str(x) for x in created_suppliers if x)
    sql_exec(f"delete from yichen_mall.pms_supplier where id in ({sup_ids});")

    check("清场后本次补货单与到货单都没了",
          db_scalar(f"select count(*) from yichen_mall.pms_replenish_order where id in ({ids});") == "0"
          and db_scalar(f"select count(*) from yichen_mall.pms_replenish_receipt where order_id in ({ids});") == "0",
          ids)
    check("清场后本次供应商已删除",
          db_scalar(f"select count(*) from yichen_mall.pms_supplier where id in ({sup_ids});") == "0",
          sup_ids)
    check("清场后 8 类流水没有本次残余",
          db_scalar("select count(*) from yichen_mall.pms_stock_log where change_type=8"
                    + (f" and order_no in ({nos})" if nos else "") + ";") == "0",
          db_scalar("select count(*) from yichen_mall.pms_stock_log where change_type=8;"))
    check("清场后 SKU 库存已还原", all(int(db_scalar(
        f"select stock from yichen_mall.pms_sku where id={s};") or -1) == original_stock[s] for s in need),
        original_stock)
    check("清场后 SKU 主供应商已还原",
          all((db_scalar(f"select ifnull(supplier_id,'') from yichen_mall.pms_sku where id={s};") or "")
              == ("" if original_supplier[s] is None else str(original_supplier[s])) for s in need),
          original_supplier)
    check("清场后补货规则没有本次残余",
          db_scalar(f"select count(*) from yichen_mall.pms_replenish_rule where remark='e2e-{TAG}';") == "0",
          TAG)

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M57 供应商主数据与补货拆单全链路通过 ✅")


if __name__ == "__main__":
    main()
