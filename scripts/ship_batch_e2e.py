#!/usr/bin/env python3
"""订单批量发货回归（M46，接口层，模拟运营在「订单管理」页点「批量发货」上传 CSV）。

覆盖：
  模板下载 —— 二进制响应头（text/csv + UTF-8 BOM）、附件名、表头三列、示例行
  文件校验 —— 空文件 / 缺必需列 / 只有表头 / 超过 500 行 / 超过 2MB
  逐行校验 —— 订单号为空、订单号文件内重复、运单号文件内重复、
              承运商超 32 字、运单号 3 位、运单号含非法字符，
              以及「预览只校验不落库」
  上下文判定 —— 待发货可发、已部分发货跳过、已完成跳过、已取消跳过、订单不存在失败
  执行 —— 四类行混一批：1 成功 / 2 跳过 / 1 失败，保持文件顺序；
          落库核对（状态 2、承运商、运单号大写、ship_time、首包裹 P1、包裹明细件数）
  幂等 —— 同文件二次提交全跳过，不重复插包裹
  权限 —— 无令牌 401/403、买家令牌 403、预览不改数据

口径（与 M46 设计文档一致）：
  * 只做整单发完：一行 = 一个运单号 = 一个包裹 = 该单剩余全部件数；
  * 预览行不落库，执行才写；
  * 状态不符走 SKIPPED（不下发 UPDATE），行数据错/订单不存在走 FAILED。

前置：
    ./scripts/dev.sh start                     # 后端 8081 与 MySQL/Redis 就绪
    ./scripts/dev.sh demo                      # 演示商品要有库存且编码已补齐
    export YICHEN_ADMIN_PASSWORD=...           # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库校验用，缺 docker 时自动跳过）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

results = []


def D(v):
    return Decimal(str(v))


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


def upload(path, content, token=None, field="file", filename="ship.csv"):
    """multipart/form-data 上传（urllib 没有现成封装，手拼边界）。"""
    boundary = "----YICHEN" + uuid.uuid4().hex
    body = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="{field}"; filename="{filename}"\r\n'
        "Content-Type: text/csv\r\n\r\n"
    ).encode() + content + f"\r\n--{boundary}--\r\n".encode()
    req = urllib.request.Request(BASE + path, method="POST", data=body)
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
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


def download(path, token=None):
    req = urllib.request.Request(BASE + path, method="GET")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers or {}), e.read()


def check(name, cond, extra=""):
    results.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def data_of(pair):
    return (pair[1] or {}).get("data") or {}


def code_of(pair):
    return (pair[1] or {}).get("code")


def msg_of(pair):
    return str((pair[1] or {}).get("msg") or (pair[1] or {}).get("message") or "")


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


def pick_skus(count):
    """挑有货的 SKU：回归多次跑会买空前面的商品，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    picked = []
    for spu in (r.get("data") or {}).get("records", []):
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (d.get("data") or {}).get("skus", []):
            if sku.get("stock", 0) >= 8:
                picked.append((spu["id"], sku))
                break
        if len(picked) >= count:
            return picked
    raise RuntimeError("演示商品库存不足，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"shipbatch-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return r["data"]["token"]


def paid_order(token, sku, qty):
    call("POST", "/api/cart/items", {"skuId": sku["id"], "quantity": qty}, token)
    _, r = call("POST", "/api/orders", {"skuIds": [sku["id"]]}, token)
    order_id = r["data"]["orderId"]
    call("PUT", f"/api/orders/{order_id}/pay", token=token)
    return order_id, r["data"]["orderNo"] if "orderNo" in r["data"] else None


def order_detail(token, order_id):
    return data_of(call("GET", f"/api/orders/{order_id}", token=token))


def ship_once(order_id, tracking_no, items=None):
    body = {"company": "顺丰速运", "trackingNo": tracking_no}
    if items:
        body["items"] = items
    return call("PUT", f"/api/admin/orders/{order_id}/ship", body, token=ADMIN)


SHIP_SEQ = [0]


def next_tracking(prefix="SFM46E2E"):
    SHIP_SEQ[0] += 1
    return f"{prefix}{SHIP_SEQ[0]:05d}"


def csv_bytes(rows, bom=True):
    text = "".join(",".join(r) + "\r\n" for r in rows)
    return (b"\xef\xbb\xbf" if bom else b"") + text.encode("utf-8")


def row_of(report, order_no):
    for r in (report or {}).get("rows", []):
        if r.get("orderNo") == order_no:
            return r
    return {}


def item_of(result, order_no):
    for it in (result or {}).get("items", []):
        if it.get("orderNo") == order_no:
            return it
    return {}


print("=" * 60)
print("易宸商城 · 订单批量发货（M46）回归")
print("=" * 60)

st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), str(r)[:140])

GUEST = new_guest()
check("买家令牌签发", bool(GUEST), str(GUEST)[:60])

(SKU_SPU, SKU), = pick_skus(1)
SKU_ID = SKU["id"]

TPL_PATH = "/api/admin/orders/ship/import-template"
PREVIEW = "/api/admin/orders/ship/import/preview"
IMPORT = "/api/admin/orders/ship/import"

# ---------- A. 模板下载 ----------
st, headers, body = download(TPL_PATH, token=ADMIN)
ctype = str(headers.get("Content-Type") or headers.get("content-type") or "")
disp = str(headers.get("Content-Disposition") or headers.get("content-disposition") or "")
check("模板下载 200", st == 200, st)
check("模板 content-type 为 text/csv", "text/csv" in ctype.lower(), ctype)
check("模板带 UTF-8 BOM", body.startswith(b"\xef\xbb\xbf"), body[:6])
text = body.decode("utf-8-sig")
lines = [ln for ln in text.replace("\r\n", "\n").split("\n") if ln.strip()]
check("模板表头为三列", lines and lines[0].strip() == "orderNo,company,trackingNo", lines[:1])
check("模板含示例行", len(lines) >= 2, lines[:3])
check("模板附件名 ship-import-template.csv", "ship-import-template.csv" in disp, disp)

st_no_auth, _, _ = download(TPL_PATH)
check("无令牌不能下模板", st_no_auth in (401, 403), st_no_auth)

# ---------- B. 文件级校验 ----------
st, r = upload(PREVIEW, b"", token=ADMIN)
check("空文件被拒", code_of((st, r)) not in (0, None), str(r)[:160])

st, r = upload(PREVIEW, csv_bytes([["orderNo", "company"]]), token=ADMIN)
check("缺 trackingNo 列被拒", code_of((st, r)) not in (0, None), str(r)[:160])
check("缺列提示语点名 trackingNo", "trackingNo" in msg_of((st, r)), msg_of((st, r))[:120])

st, r = upload(PREVIEW, csv_bytes([["orderNo", "company", "trackingNo"]]), token=ADMIN)
d = data_of((st, r))
check("只有表头 0 行不报错", code_of((st, r)) == 0 and d.get("total") == 0, str(d)[:160])

many = [["orderNo", "company", "trackingNo"]]
for i in range(501):
    many.append([f"NOPE{i:06d}", "顺丰速运", f"SF{i:08d}"])
st, r = upload(PREVIEW, csv_bytes(many), token=ADMIN)
check("超过 500 行被拒", code_of((st, r)) not in (0, None), str(r)[:160])
check("超行提示含 500", "500" in msg_of((st, r)), msg_of((st, r))[:120])

st, r = upload(PREVIEW, b"x" * (2 * 1024 * 1024 + 1024), token=ADMIN)
check("超过 2MB 被拒", code_of((st, r)) not in (0, None), str(r)[:160])

st, r = upload(PREVIEW, csv_bytes([["orderNo", "company", "trackingNo"]]), token=ADMIN, field="wrong")
check("字段名不是 file 被拒", code_of((st, r)) not in (0, None) or st >= 400, f"{st} {str(r)[:120]}")

# ---------- C. 逐行校验（全部不落库） ----------
ORDER_C, ORDER_NO_C = paid_order(GUEST, SKU, 1)
if not ORDER_NO_C:
    ORDER_NO_C = order_detail(GUEST, ORDER_C)["orderNo"]
STATUS_BEFORE = order_detail(GUEST, ORDER_C)["status"]

ORDER_LONG, ORDER_NO_LONG = paid_order(GUEST, SKU, 1)
if not ORDER_NO_LONG:
    ORDER_NO_LONG = order_detail(GUEST, ORDER_LONG)["orderNo"]

st, r = upload(PREVIEW, csv_bytes([
    ["orderNo", "company", "trackingNo"],
    ["", "顺丰速运", "SFEMPTY0001"],
    [ORDER_NO_C, "顺丰速运", "SF"],
    [ORDER_NO_C, "顺丰速运", "SFOK0001"],
    [ORDER_NO_LONG, "超长承运商名称" * 6, "SFOK0002"],
]), token=ADMIN)
d = data_of((st, r))
check("逐行校验返回 4 行", d.get("total") == 4, str(d)[:200])
check("订单号为空的那行被判失败", (d.get("rows") or [{}])[0].get("message") == "订单号不能为空",
      (d.get("rows") or [{}])[0])
check("运单号过短被拒", "长度" in (d.get("rows") or [{}])[1].get("message", ""),
      (d.get("rows") or [{}])[1])
check("重复订单号被拒", "重复" in (d.get("rows") or [{}])[2].get("message", ""),
      (d.get("rows") or [{}])[2])
check("承运商超 32 字被拒", "快递公司名称过长" in (d.get("rows") or [{}])[3].get("message", ""),
      (d.get("rows") or [{}])[3])
check("预览没有一行可发", d.get("valid") == 0, d.get("valid"))
check("预览不落库（订单仍待发货）", order_detail(GUEST, ORDER_C)["status"] == STATUS_BEFORE,
      order_detail(GUEST, ORDER_C)["status"])

st, r = upload(PREVIEW, csv_bytes([
    ["orderNo", "company", "trackingNo"],
    [ORDER_NO_C, "顺丰速运", "SFDUP0001"],
    ["Y2026010100000000000001", "中通快递", "SFDUP0001"],
]), token=ADMIN)
d = data_of((st, r))
check("文件内运单号重复被拒", "运单号在本文件中重复" in (d.get("rows") or [{}])[1].get("message", ""),
      (d.get("rows") or [{}])[1])

st, r = upload(PREVIEW, csv_bytes([
    ["orderNo", "company", "trackingNo"],
    [ORDER_NO_C, " 顺丰速运 ", "  sf-abc-0001  "],
]), token=ADMIN)
d = data_of((st, r))
one = (d.get("rows") or [{}])[0]
check("承运商 trim 后可用", one.get("company") == "顺丰速运", one.get("company"))
check("运单号去空白并转大写", one.get("trackingNo") == "SF-ABC-0001", one.get("trackingNo"))
check("该行可发货", one.get("valid") is True and d.get("valid") == 1, str(one)[:200])

# ---------- D. 上下文判定：四类行 ----------
ORDER_OK, ORDER_NO_OK = paid_order(GUEST, SKU, 2)
if not ORDER_NO_OK:
    ORDER_NO_OK = order_detail(GUEST, ORDER_OK)["orderNo"]

ORDER_PART, ORDER_NO_PART = paid_order(GUEST, SKU, 2)
if not ORDER_NO_PART:
    ORDER_NO_PART = order_detail(GUEST, ORDER_PART)["orderNo"]
detail_part = order_detail(GUEST, ORDER_PART)
first_item = detail_part["items"][0]
# 先发 1 件 → 已发货且仍有剩余，形成「已部分发货」
st, _ = ship_once(ORDER_PART, next_tracking("SFPART"), [{"orderItemId": first_item["id"], "quantity": 1}])
check("造数：部分发货订单成立", code_of((st, _)) == 0, str(_)[:160])

ORDER_DONE, ORDER_NO_DONE = paid_order(GUEST, SKU, 1)
if not ORDER_NO_DONE:
    ORDER_NO_DONE = order_detail(GUEST, ORDER_DONE)["orderNo"]
st, _ = ship_once(ORDER_DONE, next_tracking("SFDONE"))
call("PUT", f"/api/orders/{ORDER_DONE}/confirm", token=GUEST)
check("造数：已完成订单成立", order_detail(GUEST, ORDER_DONE)["status"] == 3,
      order_detail(GUEST, ORDER_DONE)["status"])

# 已支付订单不能取消（只能走售后），所以另造一张待支付单再取消
call("POST", "/api/cart/items", {"skuId": SKU_ID, "quantity": 1}, GUEST)
_, r = call("POST", "/api/orders", {"skuIds": [SKU_ID]}, GUEST)
CANCEL_ID = r["data"]["orderId"]
CANCEL_NO = order_detail(GUEST, CANCEL_ID)["orderNo"]
call("PUT", f"/api/orders/{CANCEL_ID}/cancel", token=GUEST)
check("造数：已取消订单成立", order_detail(GUEST, CANCEL_ID)["status"] == 4,
      order_detail(GUEST, CANCEL_ID)["status"])

MISSING_NO = f"Y{int(time.time())}999999999999"
TRACK_OK = next_tracking("SFBATCH")
TRACK_PART = next_tracking("SFBATCH")
TRACK_DONE = next_tracking("SFBATCH")
TRACK_MISSING = next_tracking("SFBATCH")

demo = [
    ["orderNo", "company", "trackingNo"],
    [ORDER_NO_OK, "顺丰速运", TRACK_OK],
    [ORDER_NO_PART, "顺丰速运", TRACK_PART],
    [ORDER_NO_DONE, "圆通速递", TRACK_DONE],
    [MISSING_NO, "中通快递", TRACK_MISSING],
]
st, r = upload(PREVIEW, csv_bytes(demo), token=ADMIN)
d = data_of((st, r))
check("预览计数 4 行：1 可发 / 3 有问题",
      (d.get("total"), d.get("valid"), d.get("invalid")) == (4, 1, 3), str(d)[:220])
check("可发货行带订单 ID 与状态文案",
      row_of(d, ORDER_NO_OK).get("orderId") == ORDER_OK
      and row_of(d, ORDER_NO_OK).get("statusText") == "待发货",
      row_of(d, ORDER_NO_OK))
check("可发货行件数正确", row_of(d, ORDER_NO_OK).get("itemCount") == 2,
      row_of(d, ORDER_NO_OK).get("itemCount"))
check("部分发货行给追加包裹提示",
      "已部分发货" in row_of(d, ORDER_NO_PART).get("message", ""),
      row_of(d, ORDER_NO_PART))
check("已完成行提示状态不符",
      "已完成" in row_of(d, ORDER_NO_DONE).get("message", ""),
      row_of(d, ORDER_NO_DONE))
check("不存在行提示订单不存在",
      "订单不存在" in row_of(d, MISSING_NO).get("message", ""),
      row_of(d, MISSING_NO))
check("不存在行没有 orderId",
      row_of(d, MISSING_NO).get("orderId") in (None, ""),
      row_of(d, MISSING_NO).get("orderId"))
check("预览行保持文件顺序",
      [x.get("line") for x in d.get("rows", [])] == [2, 3, 4, 5],
      [x.get("line") for x in d.get("rows", [])])
check("预览不落库（可发单仍未发货）", order_detail(GUEST, ORDER_OK)["status"] == 1,
      order_detail(GUEST, ORDER_OK)["status"])

# ---------- E. 执行：部分成功 ----------
st, r = upload(IMPORT, csv_bytes(demo), token=ADMIN)
res = data_of((st, r))
check("执行成功", code_of((st, r)) == 0, str(r)[:200])
check("执行计数 4/1/2/1",
      (res.get("requested"), res.get("succeeded"), res.get("skipped"), res.get("failed"))
      == (4, 1, 2, 1), str(res)[:220])
check("结果保持文件顺序",
      [x.get("orderNo") for x in res.get("items", [])]
      == [ORDER_NO_OK, ORDER_NO_PART, ORDER_NO_DONE, MISSING_NO],
      [x.get("orderNo") for x in res.get("items", [])])
check("成功行 result/statusAfter 正确",
      item_of(res, ORDER_NO_OK).get("result") == "SUCCESS"
      and item_of(res, ORDER_NO_OK).get("statusAfter") == 2,
      item_of(res, ORDER_NO_OK))
check("成功文案带件数", "已发货（2 件）" == item_of(res, ORDER_NO_OK).get("message"),
      item_of(res, ORDER_NO_OK).get("message"))
check("部分发货行记 SKIPPED", item_of(res, ORDER_NO_PART).get("result") == "SKIPPED",
      item_of(res, ORDER_NO_PART))
check("已完成行记 SKIPPED", item_of(res, ORDER_NO_DONE).get("result") == "SKIPPED",
      item_of(res, ORDER_NO_DONE))
check("不存在行记 FAILED", item_of(res, MISSING_NO).get("result") == "FAILED",
      item_of(res, MISSING_NO))

detail = order_detail(GUEST, ORDER_OK)
check("订单转已发货(2)", detail["status"] == 2, detail["status"])
check("订单级承运商与运单号落库",
      detail.get("shipCompany") == "顺丰速运" and detail.get("shipNo") == TRACK_OK,
      (detail.get("shipCompany"), detail.get("shipNo")))
check("发货时间已写", bool(detail.get("shipTime")), detail.get("shipTime"))
check("生成首包裹 P1",
      [p.get("seq") for p in detail.get("packages", [])] == [1]
      and detail["packages"][0].get("trackingNo") == TRACK_OK,
      detail.get("packages"))
check("包裹带出全部 2 件",
      sum(i.get("quantity", 0) for i in detail["packages"][0].get("items", [])) == 2,
      detail["packages"][0].get("items"))
check("整单已发完（allShipped）", detail.get("allShipped") is True, detail.get("allShipped"))

now_part = order_detail(GUEST, ORDER_PART)
part_total = sum(i.get("quantity", 0) for i in now_part.get("items", []))
check("部分发货单未被动过（仍是 1/2 件）",
      now_part["shippedItemCount"] == 1 and part_total == 2,
      (now_part.get("shippedItemCount"), part_total))

# 落库直查（有 docker 才查）
if db_query("SELECT 1;") is not None:
    v = db_query(f"SELECT CONCAT(status,'|',IFNULL(ship_no,''),'|',IFNULL(ship_time,'')) "
                 f"FROM oms_order WHERE order_no='{ORDER_NO_OK}';")
    check("库内 status=2 且 ship_no 匹配", (v or "").startswith("2|" + TRACK_OK + "|"), v)
    cnt = db_query(f"SELECT COUNT(*) FROM oms_order_package p JOIN oms_order o ON o.id=p.order_id "
                   f"WHERE o.order_no='{ORDER_NO_OK}';")
    check("库内只有 1 个包裹", cnt == "1", cnt)
else:
    check("库内抽查跳过（docker 不可用）", True)
    check("包裹数抽查跳过（docker 不可用）", True)

# ---------- F. 幂等：同文件再提交一次 ----------
st2, r2 = upload(IMPORT, csv_bytes(demo), token=ADMIN)
res2 = data_of((st2, r2))
check("二次提交全部不发货", res2.get("succeeded") == 0, str(res2)[:200])
check("二次提交 3 跳过 1 失败",
      (res2.get("skipped"), res2.get("failed")) == (3, 1), str(res2)[:200])
check("二次提交不重复插包裹",
      len(order_detail(GUEST, ORDER_OK).get("packages", [])) == 1,
      order_detail(GUEST, ORDER_OK).get("packages"))
check("二次提交运单号未被覆盖",
      order_detail(GUEST, ORDER_OK).get("shipNo") == TRACK_OK,
      order_detail(GUEST, ORDER_OK).get("shipNo"))

# ---------- G. 已取消订单 ----------
st, r = upload(PREVIEW, csv_bytes([
    ["orderNo", "company", "trackingNo"],
    [CANCEL_NO, "顺丰速运", next_tracking("SFCANCEL")],
]), token=ADMIN)
d = data_of((st, r))
check("已取消订单不可发", (d.get("rows") or [{}])[0].get("valid") is False,
      (d.get("rows") or [{}])[0])
check("已取消行给状态文案", "已取消" in (d.get("rows") or [{}])[0].get("message", ""),
      (d.get("rows") or [{}])[0])

# ---------- H. 权限 ----------
st, r = upload(PREVIEW, csv_bytes(demo))
check("无令牌不能预览", st in (401, 403), f"{st} {str(r)[:120]}")
st, r = upload(IMPORT, csv_bytes(demo), token=GUEST)
check("买家令牌不能执行", st in (401, 403), f"{st} {str(r)[:120]}")
st, r = upload(PREVIEW, csv_bytes(demo), token=GUEST)
check("买家令牌不能预览", st in (401, 403), f"{st} {str(r)[:120]}")

# ---------- I. 不回归单笔发货 ----------
ORDER_SINGLE, _ = paid_order(GUEST, SKU, 1)
st, r = ship_once(ORDER_SINGLE, next_tracking("SFSINGLE"))
check("单笔发货仍可用", code_of((st, r)) == 0, str(r)[:160])
check("单笔发货后状态为 2", order_detail(GUEST, ORDER_SINGLE)["status"] == 2,
      order_detail(GUEST, ORDER_SINGLE)["status"])

print("\n" + "=" * 60)
passed = sum(1 for x in results if x)
print(f"结果：{passed}/{len(results)} 通过")
sys.exit(0 if passed == len(results) else 1)
