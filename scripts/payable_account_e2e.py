#!/usr/bin/env python3
"""M72 付款账户与资金流水回归（第 48 套，接口层）。

覆盖：
  编码   —— 留空自动 AC+4 位（按 id 派生）、手填转大写、不得占用 AC+数字 号段、
           编码/名称同店唯一、建后不可改（编辑忽略 code）
  校验   —— 名称必填 ≤64、类型 1/2/3、银行必填开户行（现金/第三方传了也不留）、
           期初余额最多两位小数、期初日期不晚于今天、备注 ≤200、排序 0~9999
  列表   —— keyword 匹配编码与名称、status 1/2 过滤（其它值回落全部）、排序 sort_no,id、
           pageSize 上限 50、KPI 是全店口径（不受筛选影响）
  余额   —— 现算不落列：balance = 期初 − 有效付款；撤销自动回加；允许负余额（不拦余额不足）
  流水   —— 付款单粒度、含已撤销行、区间 [from, to+1)、from 缺省取期初日期、
           to 早于 from 报错、非法日期「日期格式不正确」、分页
  快照   —— 付款单落 account_name 快照：改账户名不回刷历史付款；账户停用不动历史统计
  归户   —— 未指定账户的付款只进全店已付（shopPaidTotal），不进账户余额与已付（差量 = 未归户）
  停用   —— 停用账户不能再挂新付款（「已停用，请换一个账户」）、重复停用幂等、历史流水照读
  只读   —— 账户三写之外的读端点与付款登记都不动库存、不写库存流水
  清场   —— 账户 / 付款 / 到货 / 补货 / 规则 / 自建供应商全删，SKU 供应商与成本价与库存还原，
           汇总六项与基线深度相等

口径：
  本套自建 4 个账户（自动码 / 手填码 / 现金 / 停用），再自建 1 家供应商、把 2 个演示 SKU 临时挂过去，
  金额全部由本套控制，所以账户行、KPI 一律「与本套基线做差」断言（CI 新库里前序套件会留数据）。

前置：
    ./scripts/dev.sh start && bash scripts/dev.sh rebuild app   # 需含 M72 表与端点
    bash scripts/dev.sh demo && bash scripts/demo-seed.sh
    export YICHEN_ADMIN_PASSWORD=...                # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1
"""
import datetime
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from decimal import Decimal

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

KPI_MONEY_KEYS = ["balanceTotal", "paidTotal", "shopPaidTotal", "windowPaid"]
KPI_INT_KEYS = ["accountCount", "enabledCount"]


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    # 金额一律用字符串传（默认 str 转换），BigDecimal 由 Jackson 按字符串精确解析
    data = json.dumps(body, default=str).encode() if body is not None else None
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
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"139{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    st, r = call("POST", "/api/member/auth/register",
                 {"phone": phone, "password": "abc123456", "nickname": f"资金{prefix}"})
    token = (data_of((st, r)) or {}).get("accessToken")
    if not token:
        sys.exit(f"注册资金账户测试会员失败：{phone} -> {st} {r}")
    return token


def money(value):
    return None if value is None else Decimal(str(value)).quantize(Decimal("0.01"))


def kpi_of(payload):
    totals = (payload or {}).get("totals") or {}
    snapshot = {key: money(totals.get(key) or 0) for key in KPI_MONEY_KEYS}
    snapshot.update({key: int(totals.get(key) or 0) for key in KPI_INT_KEYS})
    return snapshot


def row_of(payload, account_id):
    for row in (payload or {}).get("rows") or []:
        if row.get("id") == account_id:
            return row
    return None


# ---------- 账户端点 ----------
def account_list(days=None, keyword=None, status=None, page_no=None, page_size=None, token=None):
    query = {}
    if days is not None:
        query["days"] = days
    if keyword is not None:
        query["keyword"] = keyword
    if status is not None:
        query["status"] = status
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/payment-accounts"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def account_create(body, token=None):
    return call("POST", "/api/admin/payment-accounts", body, token if token is not None else ADMIN)


def account_update(account_id, body, token=None):
    return call("PUT", f"/api/admin/payment-accounts/{account_id}", body,
                token if token is not None else ADMIN)


def account_status(account_id, status, token=None):
    return call("PUT", f"/api/admin/payment-accounts/{account_id}/status", {"status": status},
                token if token is not None else ADMIN)


def account_detail(account_id, token=None):
    return call("GET", f"/api/admin/payment-accounts/{account_id}", None,
                token if token is not None else ADMIN)


def account_flows(account_id, date_from=None, date_to=None, page_no=None, page_size=None, token=None):
    query = {}
    if date_from is not None:
        query["from"] = date_from
    if date_to is not None:
        query["to"] = date_to
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = f"/api/admin/payment-accounts/{account_id}/flows"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


# ---------- 付款端点（M71，本套验归户与快照） ----------
def payment_list(keyword=None, supplier_id=None, page_no=None, page_size=None, token=None):
    query = {}
    if keyword is not None:
        query["keyword"] = keyword
    if supplier_id is not None:
        query["supplierId"] = supplier_id
    if page_no is not None:
        query["pageNo"] = page_no
    if page_size is not None:
        query["pageSize"] = page_size
    path = "/api/admin/payments"
    if query:
        path += "?" + urllib.parse.urlencode(query)
    return call("GET", path, None, token if token is not None else ADMIN)


def payment_create(supplier_id, paid_at, method, items, account_id=None, remark=None, token=None):
    body = {"supplierId": supplier_id, "paidAt": paid_at, "method": method, "items": items}
    if account_id is not None:
        body["accountId"] = account_id
    if remark is not None:
        body["remark"] = remark
    return call("POST", "/api/admin/payments", body, token if token is not None else ADMIN)


def payment_void(payment_id, reason, token=None):
    return call("POST", f"/api/admin/payments/{payment_id}/void", {"reason": reason},
                token if token is not None else ADMIN)


# ---------- 采购链路（造到货单） ----------
def set_stock(sku_id, value):
    return call("PUT", f"/api/admin/skus/{sku_id}/stock", {"mode": "SET", "value": value}, ADMIN)


def set_cost(sku_id, cost):
    return call("PUT", f"/api/admin/skus/{sku_id}/cost-price", {"costPrice": cost}, ADMIN)


def save_rules(items):
    return call("POST", "/api/admin/replenish/rules", {"items": items}, ADMIN)


def create_supplier(name, payment_days):
    return call("POST", "/api/admin/suppliers", {"name": name, "paymentDays": payment_days}, ADMIN)


def create_order(sku_ids):
    return call("POST", "/api/admin/replenish/orders", {"skuIds": sku_ids, "salesDays": 30}, ADMIN)


def mark_ordered(order_id, remark=None):
    body = {"remark": remark} if remark else {}
    return call("PUT", f"/api/admin/replenish/orders/{order_id}/markOrdered", body, ADMIN)


def receive(order_id, order_item_id, arrived, qualified, conceded, rejected):
    """需检规则必须传三数（M58：三者之和 = 实到件数）。"""
    return call("POST", f"/api/admin/replenish/orders/{order_id}/receipts",
                {"items": [{"orderItemId": order_item_id, "arrivedQty": arrived,
                            "qualifiedQty": qualified, "concededQty": conceded,
                            "rejectedQty": rejected}]}, ADMIN)


def order_detail(order_id):
    return data_of(call("GET", f"/api/admin/replenish/orders/{order_id}", token=ADMIN)) or {}


def stock_of(sku_id):
    value = db_scalar(f"select stock from pms_sku where id={sku_id};")
    return int(value) if value is not None else None


def stock_log_count():
    value = db_scalar("select count(*) from pms_stock_log;")
    return int(value) if value is not None else None


def receipt_id_of(order_id):
    value = db_scalar(f"select id from pms_replenish_receipt where order_id = {order_id} "
                      "order by id desc limit 1;")
    return int(value) if value else None


def stamp(minutes_ago):
    """付款时间以服务端（MySQL 容器，TZ=Asia/Shanghai）时钟为基准。

    CI runner 是 UTC、容器是 +08，两边各自取「现在」会在 UTC 00:00~00:30（北京 08:00~08:30）
    这段跨日窗口里差一天：脚本 stamp(30) 落到容器里的「昨天」，本套「流水区间只看昨天 0 行」
    就会查到 2 笔付款（run 52866824466 即如此红）。统一走 DB 时钟彻底消除 runner 时区差异。
    """
    return db_scalar(f"select date_format(now() - interval {minutes_ago} minute, '%Y-%m-%dT%H:%i:%s');")


def make_order(sku_id, remark):
    """建一张单 SKU 的补货单并标记已下单；返回 (orderId, orderItemId, replenishNo)。"""
    st, r = create_order([sku_id])
    orders = (data_of((st, r)) or {}).get("orders") or []
    if not orders:
        sys.exit(f"生成补货单失败（SKU {sku_id}）：{st} {r}")
    oid = orders[0].get("orderId")
    st, r = mark_ordered(oid, remark)
    if code_of((st, r)) != 0:
        sys.exit(f"标记已下单失败（{oid}）：{st} {r}")
    head = order_detail(oid)
    items = head.get("items") or []
    if not items:
        sys.exit(f"补货单 {oid} 没有明细")
    return oid, items[0].get("id"), (head.get("order") or {}).get("replenishNo") or ""


def save_body(name, type_, code=None, bank=None, account_no=None, opening=None,
              opening_date=None, sort_no=None, remark=None):
    body = {"name": name, "type": type_}
    if code is not None:
        body["code"] = code
    if bank is not None:
        body["bankName"] = bank
    if account_no is not None:
        body["accountNo"] = account_no
    if opening is not None:
        body["openingBalance"] = opening
    if opening_date is not None:
        body["openingDate"] = opening_date
    if sort_no is not None:
        body["sortNo"] = sort_no
    if remark is not None:
        body["remark"] = remark
    return body


def main():
    global ADMIN
    ADMIN = login()
    today = datetime.date.fromisoformat(db_scalar("select curdate();"))
    opening_date = str(today - datetime.timedelta(days=30))

    # ---------- 0. 两个可挂供应商的在售 SKU + 基线 KPI ----------
    s = db_rows("select id, sku_no, supplier_id, cost_price, stock from pms_sku "
                "where deleted=0 and status=1 and supplier_id is not null order by id limit 2;")
    if not s or len(s) < 2:
        sys.exit("演示数据不足：需要至少 2 个带供应商的在售 SKU，"
                 "请先 ./scripts/dev.sh start && bash scripts/dev.sh demo")
    skus = [{"id": int(row[0]), "no": row[1], "old_supplier": int(row[2]), "old_cost": row[3],
             "old_stock": int(row[4])} for row in s[:2]]
    print(f"场景：SKU {[x['no'] for x in skus]} 挂自建供应商，4 个自建账户，TAG={TAG}")

    st, r = account_list()
    base = data_of((st, r)) or {}
    base_kpi = kpi_of(base)
    check("基线账户列表可读：默认 days=30、label「近 30 天」、KPI 六项齐全",
          st == 200 and (base.get("totals") or {}).get("days") == 30
          and (base.get("totals") or {}).get("label") == "近 30 天"
          and all(key in (base.get("totals") or {}) for key in KPI_MONEY_KEYS + KPI_INT_KEYS),
          base.get("totals"))
    check("基线 rows 条数 = total（演示种子账户都回来了）",
          len(base.get("rows") or []) == int(base.get("total") or 0)
          and int(base.get("total") or 0) >= 3, (base.get("total"), len(base.get("rows") or [])))

    created_orders = []
    created_nos = []
    payments = []
    account_ids = []
    supplier_ids = []
    try:
        # ---------- 1. 新建账户：自动编码 / 手填编码 / 现金 / 第三方 ----------
        st, r = account_create(save_body(f"资金e2e甲 {TAG}", 1, bank="招商银行上海分行",
                                         account_no="6225880012345678", opening=Decimal("1000.00"),
                                         opening_date=opening_date, sort_no=20,
                                         remark=f"e2e-{TAG}"))
        acc1 = data_of((st, r)) or {}
        check("自动编码：留空建出来是 AC+4 位（按 id 派生）",
              code_of((st, r)) == 0 and acc1.get("code") == f"AC{int(acc1.get('id') or 0):04d}",
              (code_of((st, r)), acc1.get("code"), msg_of((st, r))))
        check("新建默认启用、类型文案「银行」、期初 1000.00、已付 0、余额 1000.00、0 笔",
              acc1.get("status") == 1 and acc1.get("statusLabel") == "启用"
              and acc1.get("type") == 1 and acc1.get("typeLabel") == "银行"
              and money(acc1.get("openingBalance")) == Decimal("1000.00")
              and money(acc1.get("paidAmount")) == Decimal("0.00")
              and money(acc1.get("balance")) == Decimal("1000.00")
              and acc1.get("paymentCount") == 0, acc1)
        check("账号只回末四位（**** 5678）",
              acc1.get("accountNoMasked") == "**** 5678", acc1.get("accountNoMasked"))
        check("期初日期与排序回显",
              str(acc1.get("openingDate")) == opening_date and acc1.get("sortNo") == 20,
              (acc1.get("openingDate"), acc1.get("sortNo")))
        if acc1.get("id"):
            account_ids.append(acc1["id"])

        manual = f"e2e-{TAG}"
        st, r = account_create(save_body(f"资金e2e乙 {TAG}", 2, code=manual, sort_no=10,
                                         opening=Decimal("0.00"), bank="不该留下的开户行",
                                         opening_date=opening_date))
        acc2 = data_of((st, r)) or {}
        check("手填编码转大写（e2e-xxx → E2E-XXX）",
              code_of((st, r)) == 0 and acc2.get("code") == manual.upper(),
              (code_of((st, r)), acc2.get("code"), msg_of((st, r))))
        check("现金账户传开户行也不留（避免「现金账户写着某银行」）",
              acc2.get("type") == 2 and acc2.get("typeLabel") == "现金" and acc2.get("bankName") is None,
              acc2)
        if acc2.get("id"):
            account_ids.append(acc2["id"])

        st, r = account_create(save_body(f"资金e2e丙 {TAG}", 3, sort_no=30,
                                         opening=Decimal("100.00"), opening_date=opening_date))
        acc3 = data_of((st, r)) or {}
        check("第三方账户建出来：类型文案「第三方」、余额 100.00",
              code_of((st, r)) == 0 and acc3.get("typeLabel") == "第三方"
              and money(acc3.get("balance")) == Decimal("100.00"),
              (code_of((st, r)), acc3, msg_of((st, r))))
        if acc3.get("id"):
            account_ids.append(acc3["id"])

        st, r = account_create(save_body(f"资金e2e丁 {TAG}", 1, bank="工商银行北京分行", sort_no=40,
                                         opening=Decimal("0.00"), opening_date=opening_date))
        acc4 = data_of((st, r)) or {}
        check("第 4 个账户（银行）建出来",
              code_of((st, r)) == 0 and money(acc4.get("balance")) == Decimal("0.00"),
              (code_of((st, r)), acc4, msg_of((st, r))))
        if acc4.get("id"):
            account_ids.append(acc4["id"])
        check("4 个自建账户都落库（DB 直查）",
              db_scalar("select count(*) from pms_payment_account where deleted=0 and name like "
                        f"'%{TAG}%';") == "4", account_ids)

        # ---------- 2. 新建校验（负向） ----------
        st, r = account_create(save_body(f"资金e2e甲 {TAG}", 1, bank="招商银行上海分行"))
        check("账户名称同店唯一（重复报「账户名称已存在」）",
              code_of((st, r)) == 400 and "账户名称已存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e戊 {TAG}", 1, code=manual.upper(), bank="某银行"))
        check("手填编码重复报「账户编码已存在」",
              code_of((st, r)) == 400 and "账户编码已存在" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e己 {TAG}", 1, code="AC0009", bank="某银行"))
        check("手填编码占 AC+数字 自动号段被拒",
              code_of((st, r)) == 400 and "不能占用 AC+数字 自动号段" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e庚 {TAG}", 1, code="$$bad", bank="某银行"))
        check("手填编码非法字符被 DTO 拦住",
              code_of((st, r)) == 400 and "账户编码只能用字母、数字、下划线和短横线" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = account_create({"name": "  ", "type": 1, "bankName": "某银行"})
        check("名称为空报「请填写账户名称」",
              code_of((st, r)) == 400 and "请填写账户名称" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body("资" * 65, 1, bank="某银行"))
        check("名称超过 64 字被拒",
              code_of((st, r)) == 400 and "账户名称最多 64 字" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = account_create({"name": f"资金e2e辛 {TAG}", "type": 4, "bankName": "某银行"})
        check("类型 4 被拒（账户类型只能是 1 / 2 / 3）",
              code_of((st, r)) == 400 and "账户类型只能是 1 / 2 / 3" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = account_create({"name": f"资金e2e壬 {TAG}"})
        check("类型缺失报「请选择账户类型」",
              code_of((st, r)) == 400 and "请选择账户类型" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e癸 {TAG}", 1))
        check("银行类型不填开户行报「银行账户请填写开户行」",
              code_of((st, r)) == 400 and "银行账户请填写开户行" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e子 {TAG}", 1, bank="某银行",
                                         opening_date=str(today + datetime.timedelta(days=1))))
        check("期初日期晚于今天被拒",
              code_of((st, r)) == 400 and "期初日期不能晚于今天" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e丑 {TAG}", 1, bank="某银行",
                                         opening=Decimal("10.001")))
        check("期初余额三位小数被拒（不四舍五入）",
              code_of((st, r)) == 400 and "期初余额最多两位小数" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e寅 {TAG}", 1, bank="某银行", remark="备" * 201))
        check("备注超过 200 字被拒",
              code_of((st, r)) == 400 and "备注最多 200 字" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        st, r = account_create(save_body(f"资金e2e卯 {TAG}", 1, bank="某银行", sort_no=10000))
        check("排序 10000 被拒（排序不能大于 9999）",
              code_of((st, r)) == 400 and "排序不能大于 9999" in msg_of((st, r)), f"{st} {msg_of((st, r))}")
        check("负向用例一条都没落库",
              db_scalar("select count(*) from pms_payment_account where deleted=0 and name like "
                        f"'%资金e2e%{TAG}%';") == "4", account_ids)

        # ---------- 3. 列表：排序 / 筛选 / 关键词 / 分页 / 参数 ----------
        st, r = account_list(keyword=TAG, page_size=50)
        page = data_of((st, r)) or {}
        labels = [(x.get("name") or "")[5:6] for x in page.get("rows") or []]
        check("keyword 命中本套 4 个、按 sort_no 升序（乙10 → 甲20 → 丙30 → 丁40）",
              page.get("total") == 4 and labels == ["乙", "甲", "丙", "丁"], (page.get("total"), labels))
        st, r = account_list(keyword=TAG, status=1, page_size=50)
        check("status=1 启用过滤：本套 4 个都启用 → 4 条",
              (data_of((st, r)) or {}).get("total") == 4, data_of((st, r)).get("total"))
        st, r = account_list(keyword=TAG, status=2, page_size=50)
        check("status=2 停用过滤：还没停用 → 0 条",
              (data_of((st, r)) or {}).get("total") == 0, data_of((st, r)).get("total"))
        st, r = account_list(keyword=TAG, status="abc", page_size=50)
        check("status=abc 回落「全部」而不是报错",
              (data_of((st, r)) or {}).get("total") == 4, data_of((st, r)).get("total"))
        st, r = account_list(keyword=acc2.get("code"), page_size=50)
        check("keyword 按编码命中 1 条",
              (data_of((st, r)) or {}).get("total") == 1, data_of((st, r)).get("total"))
        st, r = account_list(keyword=TAG, page_size=2, page_no=1)
        check("分页：pageSize=2 首页 2 条、total 仍 4",
              len((data_of((st, r)) or {}).get("rows") or []) == 2
              and (data_of((st, r)) or {}).get("total") == 4, data_of((st, r)))
        st, r = account_list(keyword=TAG, page_size=2, page_no=2)
        check("分页：第二页 2 条", len((data_of((st, r)) or {}).get("rows") or []) == 2,
              data_of((st, r)))
        st, r = account_list(page_size=100, keyword=TAG)
        check("pageSize 上限 50（超过按 50 返回）",
              (data_of((st, r)) or {}).get("pageSize") == 50, (data_of((st, r)) or {}).get("pageSize"))
        st, r = account_list(keyword="x" * 33)
        check("关键词超过 32 字报业务文案",
              code_of((st, r)) == 400 and "关键词最多 32 字" in msg_of((st, r)), f"{st} {r}")
        st, r = account_list(days=180)
        check("days=180 回显「近 180 天」",
              (data_of((st, r)) or {}).get("totals", {}).get("days") == 180
              and (data_of((st, r)) or {}).get("totals", {}).get("label") == "近 180 天",
              (data_of((st, r)) or {}).get("totals"))
        st, r = account_list(days="abc")
        check("days=abc 回落 30 而不是 code 500 系统繁忙",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("totals", {}).get("days") == 30,
              f"{st} {r}")

        # KPI：全店口径，不受筛选影响
        kpi = kpi_of(data_of(account_list(keyword=TAG, page_size=50)) or {})
        check("KPI 是全店口径：keyword 只命中本套 4 个，accountCount 仍是基线 +4",
              kpi["accountCount"] == base_kpi["accountCount"] + 4
              and kpi["enabledCount"] == base_kpi["enabledCount"] + 4,
              (kpi, base_kpi))
        check("新账户期初合计 1100.00 进「余额合计」（差量 = 1100.00）",
              kpi["balanceTotal"] - base_kpi["balanceTotal"] == Decimal("1100.00"),
              (kpi["balanceTotal"], base_kpi["balanceTotal"]))
        check("还没有付款：已付合计与全店已付、区间流出都等于基线",
              kpi["paidTotal"] == base_kpi["paidTotal"]
              and kpi["shopPaidTotal"] == base_kpi["shopPaidTotal"]
              and kpi["windowPaid"] == base_kpi["windowPaid"], (kpi, base_kpi))

        # ---------- 4. 详情 ----------
        st, r = account_detail(acc1["id"])
        detail = data_of((st, r)) or {}
        head = detail.get("account") or {}
        check("详情：账户行带余额 1000.00、最近流水 0 条",
              money(head.get("balance")) == Decimal("1000.00")
              and (detail.get("recentFlows") or []) == [], (head, detail.get("recentFlows")))
        st, r = account_detail(999999999)
        check("不存在的账户报「付款账户不存在，请刷新后重试」",
              code_of((st, r)) == 1000 and "付款账户不存在，请刷新后重试" in msg_of((st, r)),
              f"{st} {r}")
        st, r = account_flows(999999999)
        check("不存在的账户查流水同样报「付款账户不存在」",
              code_of((st, r)) == 1000 and "付款账户不存在" in msg_of((st, r)), f"{st} {r}")

        # ---------- 5. 造到货：A 500.00（40 × 12.50）/ B 800.00（100 × 8.00） ----------
        st, r = create_supplier(f"资金e2e供应商 {TAG}", 30)
        sup = (data_of((st, r)) or {}).get("id")
        if not sup:
            sys.exit(f"自建供应商失败：{st} {r}")
        supplier_ids = [sup]
        cost_of = {skus[0]["id"]: "12.50", skus[1]["id"]: "8.00"}
        for sku in skus:
            sql_exec(f"update pms_sku set supplier_id={sup} where id={sku['id']};")
            set_cost(sku["id"], cost_of[sku["id"]])
            set_stock(sku["id"], 0)
        st, r = save_rules([
            {"skuId": sku["id"], "safetyStock": 120, "coverDays": 1, "minOrderQty": 5,
             "inspectRequired": 1, "remark": f"e2e-{TAG}"} for sku in skus
        ])
        check("2 条需检规则保存", data_of((st, r)) == 2, f"{st} {r}")
        plan = [(skus[0], 40, "A"), (skus[1], 100, "B")]
        receipts = {}
        for sku, qty, key in plan:
            oid, item_id, no = make_order(sku["id"], f"资金{key} {TAG}")
            created_orders.append(oid)
            created_nos.append(no)
            st, r = receive(oid, item_id, qty, qty, 0, 0)
            if code_of((st, r)) != 0:
                sys.exit(f"到货失败（{key}）：{st} {msg_of((st, r))}")
            receipts[key] = {"orderId": oid, "receiptId": receipt_id_of(oid),
                             "amount": money((data_of((st, r)) or {}).get("receivedAmount"))}
        check("两张到货单金额 500.00 / 800.00（付款额度就位）",
              receipts["A"]["amount"] == Decimal("500.00")
              and receipts["B"]["amount"] == Decimal("800.00"),
              {k: v["amount"] for k, v in receipts.items()})

        # ---------- 6. 付款挂账户：余额现算 ----------
        st, r = payment_create(sup, stamp(30), 1, [{"receiptId": receipts["A"]["receiptId"],
                                                   "amount": Decimal("300.00")}],
                               account_id=acc1["id"], remark=f"挂甲账户 {TAG}")
        p1 = data_of((st, r)) or {}
        check("甲账户付 A 300.00 成功",
              code_of((st, r)) == 0 and money(p1.get("amount")) == Decimal("300.00"),
              (code_of((st, r)), p1, msg_of((st, r))))
        if p1.get("paymentId"):
            payments.append(p1["paymentId"])
        st, r = payment_create(sup, stamp(20), 1, [{"receiptId": receipts["A"]["receiptId"],
                                                   "amount": Decimal("200.00")}],
                               account_id=acc1["id"])
        p2 = data_of((st, r)) or {}
        check("甲账户再付 A 200.00 成功（A 付清）",
              code_of((st, r)) == 0 and money(p2.get("amount")) == Decimal("200.00"),
              (code_of((st, r)), p2, msg_of((st, r))))
        if p2.get("paymentId"):
            payments.append(p2["paymentId"])

        st, r = account_detail(acc1["id"])
        head1 = (data_of((st, r)) or {}).get("account") or {}
        check("甲账户：已付 500.00、余额 500.00（期初 1000 − 500）、2 笔",
              money(head1.get("paidAmount")) == Decimal("500.00")
              and money(head1.get("balance")) == Decimal("500.00")
              and head1.get("paymentCount") == 2, head1)

        st, r = payment_create(sup, stamp(10), 2, [{"receiptId": receipts["B"]["receiptId"],
                                                   "amount": Decimal("500.00")}],
                               account_id=acc3["id"], remark=f"挂丙账户 {TAG}")
        p3 = data_of((st, r)) or {}
        check("丙账户（期初 100）付 B 500.00 成功——余额不足不拦",
              code_of((st, r)) == 0 and money(p3.get("amount")) == Decimal("500.00"),
              (code_of((st, r)), p3, msg_of((st, r))))
        if p3.get("paymentId"):
            payments.append(p3["paymentId"])
        st, r = account_detail(acc3["id"])
        head3 = (data_of((st, r)) or {}).get("account") or {}
        check("丙账户余额变 -400.00（负数照算，不拦不截断）",
              money(head3.get("balance")) == Decimal("-400.00")
              and head3.get("status") == 1, head3)

        st, r = payment_create(sup, stamp(5), 3, [{"receiptId": receipts["B"]["receiptId"],
                                                  "amount": Decimal("100.00")}],
                               remark=f"未归户 {TAG}")
        p4 = data_of((st, r)) or {}
        check("不选账户登记付款成功（未指定账户）",
              code_of((st, r)) == 0 and money(p4.get("amount")) == Decimal("100.00"),
              (code_of((st, r)), p4, msg_of((st, r))))
        if p4.get("paymentId"):
            payments.append(p4["paymentId"])

        # 付款记录：快照与账户列
        st, r = payment_list(keyword=TAG, page_size=50)
        pay_page = data_of((st, r)) or {}
        rows = pay_page.get("records") or []
        row_p1 = next((x for x in rows if x.get("id") == p1.get("paymentId")), {})
        row_p4 = next((x for x in rows if x.get("id") == p4.get("paymentId")), {})
        check("付款记录带账户快照：P1 accountId/accountName 指向甲账户",
              row_p1.get("accountId") == acc1["id"]
              and row_p1.get("accountName") == f"资金e2e甲 {TAG}", row_p1)
        check("未指定账户的付款 accountId/accountName 均为空",
              row_p4.get("accountId") is None and row_p4.get("accountName") is None, row_p4)
        check("DB 里 account_id 与 account_name 快照都落库",
              db_scalar(f"select account_id from pms_payment where id={p1.get('paymentId')};")
              == str(acc1["id"])
              and db_scalar(f"select account_name from pms_payment where id={p1.get('paymentId')};")
              == f"资金e2e甲 {TAG}", p1.get("paymentId"))

        # ---------- 7. 流水：区间 / 排序 / 已撤销行 / 分页 / 参数 ----------
        st, r = account_flows(acc1["id"], page_size=50)
        flows = data_of((st, r)) or {}
        flow_rows = flows.get("rows") or []
        check("甲账户流水默认区间起点 = 期初日期、终点 = 今天",
              str(flows.get("from")) == opening_date and str(flows.get("to")) == str(today),
              (flows.get("from"), flows.get("to")))
        check("流水 2 行、按付款时间倒序（200 那笔在前）、每行带方式/状态/明细数",
              flows.get("total") == 2 and len(flow_rows) == 2
              and flow_rows[0].get("paymentId") == p2.get("paymentId")
              and money(flow_rows[1].get("amount")) == Decimal("300.00")
              and flow_rows[1].get("methodLabel") == "银行转账"
              and flow_rows[1].get("status") == 0 and flow_rows[1].get("statusLabel") == "有效"
              and flow_rows[1].get("itemCount") == 1
              and flow_rows[1].get("supplierName") == f"资金e2e供应商 {TAG}", flow_rows)
        check("流水页头带当前余额 500.00 与已付 500.00（不受区间影响）",
              money(flows.get("balance")) == Decimal("500.00")
              and money(flows.get("paidTotal")) == Decimal("500.00"), flows)
        st, r = account_flows(acc1["id"], page_size=1)
        paged = data_of((st, r)) or {}
        check("流水分页：pageSize=1 首页 1 行、total 仍 2",
              len(paged.get("rows") or []) == 1 and paged.get("total") == 2, paged)
        tomorrow = str(today + datetime.timedelta(days=1))
        st, r = account_flows(acc1["id"], date_from=tomorrow, date_to=tomorrow, page_size=50)
        check("流水区间 [明天, 明天] 内 0 行（左闭右开，付款都在今天之前）",
              (data_of((st, r)) or {}).get("total") == 0, data_of((st, r)))
        yesterday = str(today - datetime.timedelta(days=1))
        st, r = account_flows(acc1["id"], date_from=yesterday, date_to=yesterday)
        check("流水区间只看昨天 0 行", (data_of((st, r)) or {}).get("total") == 0, data_of((st, r)))
        st, r = account_flows(acc1["id"], date_from="abc")
        check("流水非法日期报「日期格式不正确」而不是 500 系统繁忙",
              code_of((st, r)) == 400 and "日期格式不正确" in msg_of((st, r)), f"{st} {r}")
        st, r = account_flows(acc1["id"], date_from=str(today), date_to=yesterday)
        check("to 早于 from 报「结束日期不能早于开始日期」",
              code_of((st, r)) == 400 and "结束日期不能早于开始日期" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")

        # ---------- 8. KPI：归户 / 未归户差量 ----------
        kpi2 = kpi_of(data_of(account_list(keyword=TAG, page_size=50)) or {})
        check("已付合计差量 = 1000.00（甲 500 + 丙 500）",
              kpi2["paidTotal"] - base_kpi["paidTotal"] == Decimal("1000.00"),
              (kpi2["paidTotal"], base_kpi["paidTotal"]))
        check("全店已付差量 = 1100.00（含未归户 100）、与账户已付之差 = 未归户 100.00",
              kpi2["shopPaidTotal"] - base_kpi["shopPaidTotal"] == Decimal("1100.00")
              and (kpi2["shopPaidTotal"] - kpi2["paidTotal"])
              - (base_kpi["shopPaidTotal"] - base_kpi["paidTotal"]) == Decimal("100.00"),
              (kpi2, base_kpi))
        check("余额合计差量 = 100.00（1100 期初 − 1000 已付，负数账户照算）",
              kpi2["balanceTotal"] - base_kpi["balanceTotal"] == Decimal("100.00"),
              (kpi2["balanceTotal"], base_kpi["balanceTotal"]))
        check("区间流出（近 30 天）差量 = 1100.00（含未归户）",
              kpi2["windowPaid"] - base_kpi["windowPaid"] == Decimal("1100.00"),
              (kpi2["windowPaid"], base_kpi["windowPaid"]))
        st, r = account_list(keyword=TAG, page_size=50)
        row1 = row_of(data_of((st, r)) or {}, acc1["id"]) or {}
        row3 = row_of(data_of((st, r)) or {}, acc3["id"]) or {}
        check("列表行余额与详情一致：甲 500.00 / 丙 -400.00",
              money(row1.get("balance")) == Decimal("500.00")
              and money(row3.get("balance")) == Decimal("-400.00"), (row1.get("balance"), row3.get("balance")))

        # ---------- 9. 停用：不能再挂新付款、历史照读、幂等 ----------
        st, r = account_status(acc4["id"], 2)
        disabled = data_of((st, r)) or {}
        check("停用账户：状态 2、文案「停用」",
              code_of((st, r)) == 0 and disabled.get("status") == 2
              and disabled.get("statusLabel") == "停用", (code_of((st, r)), disabled))
        st, r = account_status(acc4["id"], 2)
        check("重复停用幂等：仍返回停用行",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 2, f"{st} {r}")
        st, r = account_list(keyword=TAG, status=2, page_size=50)
        check("status=2 过滤：本套 1 条（丁）",
              (data_of((st, r)) or {}).get("total") == 1, data_of((st, r)).get("total"))
        st, r = payment_create(sup, stamp(1), 1, [{"receiptId": receipts["B"]["receiptId"],
                                                  "amount": Decimal("10.00")}],
                               account_id=acc4["id"])
        check("停用账户不能挂新付款（「已停用，请换一个账户」）",
              code_of((st, r)) == 1000 and "已停用，请换一个账户" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        st, r = payment_create(sup, stamp(1), 1, [{"receiptId": receipts["B"]["receiptId"],
                                                  "amount": Decimal("10.00")}],
                               account_id=999999999)
        check("不存在的账户不能挂付款（「付款账户不存在」）",
              code_of((st, r)) == 1000 and "付款账户不存在" in msg_of((st, r)),
              f"{st} {msg_of((st, r))}")
        check("两个被拒的付款登记都没落库（本套付款仍 4 笔）",
              db_scalar("select count(*) from pms_payment where supplier_id in ("
                        + ",".join(str(x) for x in supplier_ids) + ");") == "4", payments)
        st, r = account_detail(acc3["id"])
        check("停用别人的账户不影响已挂该账户的余额与流水（丙 -400.00 / 1 笔）",
              money(((data_of((st, r)) or {}).get("account") or {}).get("balance")) == Decimal("-400.00")
              and ((data_of((st, r)) or {}).get("account") or {}).get("paymentCount") == 1,
              data_of((st, r)))
        st, r = account_status(acc4["id"], 1)
        check("再启用回 1（随后为 KPI 断言再停用）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1, f"{st} {r}")
        st, r = account_status(acc4["id"], 2)
        check("再停用回 2", code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 2,
              f"{st} {r}")
        kpi3 = kpi_of(data_of(account_list(page_size=50)) or {})
        check("停用只影响「启用数」：账户数仍基线 +4、启用数基线 +3",
              kpi3["accountCount"] == base_kpi["accountCount"] + 4
              and kpi3["enabledCount"] == base_kpi["enabledCount"] + 3, (kpi3, base_kpi))

        # ---------- 10. 撤销：余额自动回加、流水保留已撤销行 ----------
        st, r = payment_void(p2.get("paymentId"), f"金额登记错 {TAG}")
        check("撤销甲账户第二笔（原因留痕）",
              code_of((st, r)) == 0 and (data_of((st, r)) or {}).get("status") == 1, f"{st} {r}")
        st, r = account_detail(acc1["id"])
        head_void = (data_of((st, r)) or {}).get("account") or {}
        check("撤销后甲账户余额自动回加：已付 300.00 / 余额 700.00 / 1 笔",
              money(head_void.get("paidAmount")) == Decimal("300.00")
              and money(head_void.get("balance")) == Decimal("700.00")
              and head_void.get("paymentCount") == 1, head_void)
        st, r = account_flows(acc1["id"], page_size=50)
        void_rows = (data_of((st, r)) or {}).get("rows") or []
        check("流水仍 2 行（含已撤销）、撤销行带状态 1 与撤销原因",
              len(void_rows) == 2
              and void_rows[0].get("status") == 1 and void_rows[0].get("statusLabel") == "已撤销"
              and void_rows[0].get("voidReason") == f"金额登记错 {TAG}"
              and void_rows[0].get("voidedAt") is not None, void_rows)
        kpi4 = kpi_of(data_of(account_list(page_size=50)) or {})
        check("撤销后已付合计差量回 800.00、余额合计差量回 300.00",
              kpi4["paidTotal"] - base_kpi["paidTotal"] == Decimal("800.00")
              and kpi4["balanceTotal"] - base_kpi["balanceTotal"] == Decimal("300.00"),
              (kpi4, base_kpi))
        check("撤销后全店已付差量回 900.00（撤销的 200 自动剔除）",
              kpi4["shopPaidTotal"] - base_kpi["shopPaidTotal"] == Decimal("900.00"),
              (kpi4["shopPaidTotal"], base_kpi["shopPaidTotal"]))

        # ---------- 11. 编辑：编码不可改、名称可改且不回刷快照、期初可改 ----------
        st, r = account_update(acc1["id"], save_body(f"资金e2e甲改名 {TAG}", 1,
                                                    code="NEWCODE1",
                                                    bank="招商银行上海分行",
                                                    account_no="6225880012345678",
                                                    opening=Decimal("1500.00"),
                                                    opening_date=opening_date, sort_no=20))
        updated = data_of((st, r)) or {}
        check("编辑忽略请求里的 code（建后不可改码）",
              code_of((st, r)) == 0 and updated.get("code") == acc1.get("code")
              and updated.get("code") != "NEWCODE1", (code_of((st, r)), updated.get("code")))
        check("改期初余额 1500.00 后余额 = 1200.00（已付 300 不变）",
              money(updated.get("openingBalance")) == Decimal("1500.00")
              and money(updated.get("balance")) == Decimal("1200.00")
              and money(updated.get("paidAmount")) == Decimal("300.00"), updated)
        st, r = payment_list(keyword=TAG, page_size=50)
        row_after = next((x for x in ((data_of((st, r)) or {}).get("records") or [])
                          if x.get("id") == p1.get("paymentId")), {})
        check("改账户名不回刷历史付款的 account_name 快照",
              row_after.get("accountName") == f"资金e2e甲 {TAG}"
              and db_scalar(f"select account_name from pms_payment where id={p1.get('paymentId')};")
              == f"资金e2e甲 {TAG}", row_after.get("accountName"))
        st, r = account_update(acc2["id"], save_body(f"资金e2e乙 {TAG}", 2, bank="新开户行",
                                                    opening=Decimal("0.00")))
        cleared = data_of((st, r)) or {}
        check("编辑清空期初日期 / 开户行（现金类型）能写进去",
              code_of((st, r)) == 0 and cleared.get("openingDate") is None
              and cleared.get("bankName") is None, (code_of((st, r)), cleared))
        st, r = account_update(999999999, save_body(f"资金e2e不存在 {TAG}", 1, bank="某银行"))
        check("编辑不存在的账户报「付款账户不存在」",
              code_of((st, r)) == 1000 and "付款账户不存在" in msg_of((st, r)), f"{st} {r}")

        # ---------- 12. 只读：账户端点与付款登记都不动库存 ----------
        sku_ids = [x["id"] for x in skus]
        stock_before = {sid: stock_of(sid) for sid in sku_ids}
        logs_before = stock_log_count()
        account_list()
        account_detail(acc1["id"])
        account_flows(acc1["id"])
        account_detail(acc3["id"])
        check("账户列表 / 详情 / 流水都是纯读：库存与库存流水条数不变",
              {sid: stock_of(sid) for sid in sku_ids} == stock_before
              and stock_log_count() == logs_before, (stock_before, logs_before, stock_log_count()))

        # ---------- 13. 权限 ----------
        st, r = account_list(token="")
        check("匿名读账户列表 401", st == 401, f"{st} {r}")
        st, r = account_detail(acc1["id"], token="")
        check("匿名读账户详情 401", st == 401, f"{st} {r}")
        st, r = account_flows(acc1["id"], token="")
        check("匿名读账户流水 401", st == 401, f"{st} {r}")
        st, r = account_create(save_body(f"资金e2e匿名 {TAG}", 1, bank="某银行"), token="")
        check("匿名建账户 401", st == 401, f"{st} {r}")
        member = new_member("权限")
        st, r = account_list(token=member)
        check("会员读账户列表 403", st == 403, f"{st} {r}")
        st, r = account_detail(acc1["id"], token=member)
        check("会员读账户详情 403", st == 403, f"{st} {r}")
        st, r = account_create(save_body(f"资金e2e会员 {TAG}", 1, bank="某银行"), token=member)
        check("会员建账户 403", st == 403, f"{st} {r}")
        st, r = account_status(acc1["id"], 2, token=member)
        check("会员启停账户 403", st == 403, f"{st} {r}")
        check("会员/匿名负向用例没落库",
              db_scalar("select count(*) from pms_payment_account where deleted=0 and name like "
                        f"'%{TAG}%';") == "4", account_ids)

    finally:
        # ---------- 14. 清场（只锁本套的账户 / 付款 / 到货 / 补货 / 规则 / 供应商） ----------
        ids = ",".join(str(x) for x in created_orders if x) or "0"
        pay_ids = ",".join(str(x) for x in payments if x) or "0"
        sup_ids = ",".join(str(x) for x in supplier_ids) or "0"
        sql_exec("delete from pms_payment_item where payment_id in "
                 f"(select id from pms_payment where supplier_id in ({sup_ids}));")
        sql_exec(f"delete from pms_payment where supplier_id in ({sup_ids});")
        sql_exec(f"delete from pms_payment_item where payment_id in ({pay_ids});")
        sql_exec(f"delete from pms_payment where id in ({pay_ids});")
        sql_exec(f"delete from pms_payment_account where name like '%{TAG}%';")
        sql_exec("delete from pms_replenish_receipt_item where receipt_id in "
                 f"(select id from pms_replenish_receipt where order_id in ({ids}));")
        sql_exec(f"delete from pms_replenish_receipt where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order_item where order_id in ({ids});")
        sql_exec(f"delete from pms_replenish_order where id in ({ids});")
        sql_exec(f"delete from pms_replenish_rule where remark='e2e-{TAG}';")
        nos = ",".join(f"'{x}'" for x in [n for n in created_nos if n])
        if nos:
            sql_exec(f"delete from pms_stock_log where change_type=8 and order_no in ({nos});")
        for sku in skus:
            sql_exec(f"update pms_sku set supplier_id={sku['old_supplier']} where id={sku['id']};")
            set_cost(sku["id"], None if sku["old_cost"] in (None, "", "NULL") else str(sku["old_cost"]))
            set_stock(sku["id"], sku["old_stock"])
        if supplier_ids:
            sql_exec("delete from pms_supplier where id in ("
                     + ",".join(str(x) for x in supplier_ids) + ");")
        check("清场后本套账户 / 付款 / 到货 / 补货单都没了",
              db_scalar("select count(*) from pms_payment_account where deleted=0 and name like "
                        f"'%{TAG}%';") == "0"
              and db_scalar(f"select count(*) from pms_payment where id in ({pay_ids});") == "0"
              and db_scalar(f"select count(*) from pms_payment_item where payment_id in ({pay_ids});")
              == "0"
              and db_scalar(f"select count(*) from pms_replenish_order where id in ({ids});") == "0"
              and db_scalar(f"select count(*) from pms_replenish_receipt where order_id in ({ids});")
              == "0", (account_ids, pay_ids, ids))
        check("清场后自建供应商与规则没留残余",
              all(db_scalar(f"select count(*) from pms_supplier where id={sid};") == "0"
                  for sid in supplier_ids)
              and db_scalar(f"select count(*) from pms_replenish_rule where remark='e2e-{TAG}';")
              == "0", supplier_ids)
        check("清场后 SKU 供应商与库存已还原",
              all(db_scalar(f"select supplier_id from pms_sku where id={sku['id']};")
                  == str(sku["old_supplier"]) and stock_of(sku["id"]) == sku["old_stock"]
                  for sku in skus), [sku["old_supplier"] for sku in skus])
        st, r = account_list()
        restored = data_of((st, r)) or {}
        restored_kpi = kpi_of(restored)
        check("清场后 KPI 六项与基线深度相等（清场干净且没误伤别的数据）",
              restored_kpi == base_kpi, (restored_kpi, base_kpi))
        check("清场后账户总数回到基线（本套 4 个都删了）",
              int(restored.get("total") or 0) == int(base.get("total") or 0),
              (restored.get("total"), base.get("total")))

    total = len(RESULTS)
    passed = sum(RESULTS)
    print()
    print(f"结果：{passed}/{total} 通过")
    if passed != total:
        print("存在失败用例 ❌")
        sys.exit(1)
    print("M72 付款账户与资金流水全链路通过 ✅")


if __name__ == "__main__":
    main()
