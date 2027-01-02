#!/usr/bin/env python3
"""M27 评价运营闭环回归（接口层，覆盖店铺汇总 / 多维筛选 / 回复联动 / 看板待回复卡 / H5 胶囊）。

覆盖：
  权限   —— 未登录与游客/会员访问 /api/admin/comments/** 被拒
  汇总   —— 字段齐全、total=visible+hidden、均分与好评率按显示中评价重算、
            星级分布五档、待回复+已回复=显示中、有图数与管理端 withImage 列表对齐
  注入   —— 新造一条 5 星带图评价后：总数/显示中/有图/待回复同步 +1，商品评分汇总同步
  筛选   —— status、score、replied、withImage、keyword、from/to、组合条件 AND
  校验   —— 评分越界与日期倒挂返回中文业务错误
  联动   —— 回复后待回复-1 / 已回复+1 且移出待回复列表；隐藏后显示中-1、已隐藏+1、
            均分下降、不再计入待回复；恢复后复原
  看板   —— todos.pendingReplyComments 与店铺汇总待回复数同口径
  买家端 —— filter=all/image/positive/negative、非法值回落 all、旧 withImage=true 等价 image

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis/S3 就绪
    bash scripts/dev.sh demo                    # 演示商品有库存、有种子评价
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
"""
import base64
import json
import os
import random
import sys
import time
import urllib.error
import urllib.request
from decimal import ROUND_HALF_UP, Decimal
from urllib.parse import quote

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

RESULTS = []
ONE = Decimal("0.1")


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
    return (pair[1] or {}).get("data") or {}


def code_of(pair):
    return (pair[1] or {}).get("code")


def one(value):
    return Decimal(str(value if value is not None else 0)).quantize(ONE, rounding=ROUND_HALF_UP)


def upload_image(token):
    """最小合法 PNG 走 multipart，返回图片 URL（失败返回 None）。"""
    png = base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    )
    boundary = "----yichenM27Boundary"
    body = b""
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="file"; filename="m27.png"\r\n'
    body += b"Content-Type: image/png\r\n\r\n" + png + b"\r\n"
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="subDir"\r\n\r\n' + b"comment\r\n"
    body += f"--{boundary}--\r\n".encode()
    req = urllib.request.Request(BASE + "/api/files/upload", method="POST", data=body)
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return (json.loads(r.read()).get("data") or {}).get("url")
    except urllib.error.HTTPError:
        return None


def pick_skus(count):
    """挑有货的 SKU（多套回归会买空前面的商品，不写死 ID）。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    # 门槛从高到低退让：前序套会买空一部分商品，干净库上库存本来就薄，
    # 只留「下了单就必然成功」的余量，宁可报「库存不足」也不要下单静默失败
    for floor in (8, 4, 1):
        picked = []
        for spu in data_of((_, r)).get("records", []):
            _, d = call("GET", f"/api/mall/spus/{spu['id']}")
            for sku in data_of((_, d)).get("skus", []):
                if sku.get("stock", 0) >= floor:
                    picked.append((spu["id"], sku))
                    break
            if len(picked) >= count:
                return picked
    raise SystemExit("演示商品库存不足，请先 ./scripts/dev.sh demo")


def new_guest():
    client_id = f"m27-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return data_of((_, r)).get("token")


def buy_and_complete(token, sku_id):
    """加购 → 下单 → 支付 → 发货 → 确认收货，返回 (orderId, firstItemId)。"""
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token)
    st, r = call("POST", "/api/orders", {"skuIds": [sku_id]}, token)
    order_id = data_of((st, r)).get("orderId")
    if not order_id:
        # 别让 KeyError 冒充「脚本崩了」：把服务端原话打出来（库存不足 / 限购 / 未登录都在这里）
        sys.exit(f"下单失败，无法继续评价闭环（skuId={sku_id}）：HTTP {st} {json.dumps(r, ensure_ascii=False)[:200]}")
    st, r = call("POST", "/api/payments", {"orderId": order_id, "channel": "mock"}, token)
    pay_no = data_of((st, r)).get("payNo")
    if not pay_no:
        sys.exit(f"创建支付单失败（orderId={order_id}）：HTTP {st} {json.dumps(r, ensure_ascii=False)[:200]}")
    call("POST", f"/api/payments/{pay_no}/confirm", None, token)
    call(
        "PUT",
        f"/api/admin/orders/{order_id}/ship",
        {"company": "顺丰速运", "trackingNo": f"SFM27{random.randint(100000, 999999)}"},
        ADMIN,
    )
    call("PUT", f"/api/orders/{order_id}/confirm", None, token)
    _, d = call("GET", f"/api/orders/{order_id}", token=token)
    return order_id, data_of((_, d))["items"][0]["id"]


def summary():
    return data_of(call("GET", "/api/admin/comments/summary", token=ADMIN))


def admin_page(**params):
    query = "&".join(f"{k}={quote(str(v))}" for k, v in params.items())
    return call("GET", f"/api/admin/comments?{query}", token=ADMIN)


print("=" * 60)
print("易宸商城 · 评价运营闭环（M27）回归")
print("=" * 60)

# ---------------------------------------------------------------- A. 权限
st, r = call("GET", "/api/admin/comments/summary")
check("未登录访问店铺汇总 401", st == 401, (st, r))
GUEST = new_guest()
st, r = call("GET", "/api/admin/comments/summary", token=GUEST)
check("游客访问店铺汇总被拒", st in (401, 403) or code_of((st, r)) != 0, (st, r))
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = data_of((st, r)).get("accessToken")
check("管理员登录成功", code_of((st, r)) == 0 and bool(ADMIN), r)

phone = "136%08d" % random.randint(0, 99999999)
_, r = call("POST", "/api/member/auth/register", {"phone": phone, "password": "abc12345", "nickname": "评价运营会员"})
MEMBER = data_of((_, r)).get("accessToken")
st, r = call("GET", "/api/admin/comments/summary", token=MEMBER)
check("会员访问店铺汇总被拒（仅 ADMIN）", st in (401, 403) or code_of((st, r)) != 0, (st, r))

# ---------------------------------------------------------------- B. 汇总结构
before = summary()
need = {"total", "visible", "hidden", "replied", "pendingReply", "withImage",
        "avgScore", "positiveRate", "dist", "last7Days"}
check("汇总字段齐全", need <= set(before.keys()), sorted(before.keys()))
check("total = visible + hidden",
      before["total"] == before["visible"] + before["hidden"], before)
check("星级分布五档齐全", set((before.get("dist") or {}).keys()) == {"star1", "star2", "star3", "star4", "star5"},
      before.get("dist"))
check("待回复 + 已回复 = 显示中",
      before["pendingReply"] + before["replied"] == before["visible"],
      (before["pendingReply"], before["replied"], before["visible"]))

dist = before.get("dist") or {}
weighted = sum(i * int(dist.get(f"star{i}", 0)) for i in range(1, 6))
expect_avg = one(Decimal(weighted) / Decimal(before["visible"])) if before["visible"] else Decimal("0.0")
check("均分 = 显示中各星级加权平均（1 位小数，HALF_UP）",
      one(before["avgScore"]) == expect_avg, (before["avgScore"], str(expect_avg)))
positive = int(dist.get("star5", 0)) + int(dist.get("star4", 0))
expect_rate = one(Decimal(positive) * 100 / Decimal(before["visible"])) if before["visible"] else Decimal("0.0")
check("好评率 = 4~5 星占显示中比例（1 位小数）",
      one(before["positiveRate"]) == expect_rate, (before["positiveRate"], str(expect_rate)))
st, r = admin_page(pageNo=1, pageSize=1, withImage="true")
check("汇总有图数 = 管理端 withImage 列表总数",
      before["withImage"] == data_of((st, r)).get("total"), (before["withImage"], data_of((st, r)).get("total")))

# ---------------------------------------------------------------- C. 造一条 5 星带图评价
SKU = pick_skus(1)[0]
SPU_ID, SKU_ROW = SKU
image_url = upload_image(GUEST)
order_id, item_id = buy_and_complete(GUEST, SKU_ROW["id"])
body = {"orderItemId": item_id, "score": 5, "content": "M27 运营闭环回归：五星带图评价"}
if image_url:
    body["images"] = [image_url]
st, r = call("POST", "/api/comments", body, GUEST)
check("新增 5 星（尽量带图）评价成功", code_of((st, r)) == 0, (st, r))
spu_summary = data_of(call("GET", f"/api/mall/spus/{SPU_ID}/comment-summary"))

after = summary()
check("总数与显示中各 +1",
      after["total"] == before["total"] + 1 and after["visible"] == before["visible"] + 1,
      (before["total"], after["total"], before["visible"], after["visible"]))
check("待回复 +1", after["pendingReply"] == before["pendingReply"] + 1,
      (before["pendingReply"], after["pendingReply"]))
if image_url:
    check("有图数 +1", after["withImage"] == before["withImage"] + 1,
          (before["withImage"], after["withImage"]))
check("商品评分汇总同步（star5 +1）",
      int(spu_summary.get("distribution", {}).get("star5", 0)) >= 1, spu_summary)

# ---------------------------------------------------------------- D. 管理端筛选
st, r = admin_page(pageNo=1, pageSize=100, status=2)
records = data_of((st, r)).get("records", [])
check("status=2 只返回已隐藏", all(c.get("status") == 2 for c in records), records[:1])
check("status=2 总数 = 汇总已隐藏数",
      data_of((st, r)).get("total") == after["hidden"], (data_of((st, r)).get("total"), after["hidden"]))

st, r = admin_page(pageNo=1, pageSize=100, score=5)
records = data_of((st, r)).get("records", [])
check("score=5 全部 5 星且非空", records and all(c.get("score") == 5 for c in records), records[:1])

st, r = admin_page(pageNo=1, pageSize=100, replied="false")
records = data_of((st, r)).get("records", [])
check("replied=false 全部回复为空",
      all(not (c.get("reply") or "").strip() for c in records), records[:1])
check("replied=false 总数 = 汇总待回复数",
      data_of((st, r)).get("total") == after["pendingReply"],
      (data_of((st, r)).get("total"), after["pendingReply"]))

st, r = admin_page(pageNo=1, pageSize=100, status=1, replied="false", score=5)
records = data_of((st, r)).get("records", [])
check("组合筛选（显示中 + 待回复 + 5 星）条件同时成立",
      records and all(c.get("status") == 1 and not (c.get("reply") or "").strip()
                      and c.get("score") == 5 for c in records), records[:1])

st, r = admin_page(pageNo=1, pageSize=100, keyword="M27 运营闭环")
records = data_of((st, r)).get("records", [])
check("keyword 命中评价内容",
      records and all("M27 运营闭环" in (c.get("content") or "") for c in records)
      and any(c.get("spuId") == SPU_ID for c in records), records[:2])

st, r = admin_page(pageNo=1, pageSize=5)
check("分页：records 不超过 pageSize 且 total 为全量",
      len(data_of((st, r)).get("records", [])) <= 5 and data_of((st, r)).get("total") == after["total"],
      data_of((st, r)).get("total"))

st, r = call("GET", "/api/admin/comments?from=2026-12-21&to=2026-12-01", token=ADMIN)
check("日期倒挂返回业务错误", code_of((st, r)) == 1000 and "开始日期不能晚于结束日期" in str(r.get("msg")),
      (st, r))
st, r = call("GET", "/api/admin/comments?score=6", token=ADMIN)
check("评分越界返回业务错误", code_of((st, r)) == 1000 and "评分只能是 1~5" in str(r.get("msg")), (st, r))

# ---------------------------------------------------------------- E. 回复 / 隐藏联动
st, r = admin_page(pageNo=1, pageSize=1, replied="false")
pending_records = data_of((st, r)).get("records", [])
target = pending_records[0] if pending_records else None
check("取到一条待回复评价", target is not None, pending_records[:1])

if target:
    st, r = call("PUT", f"/api/admin/comments/{target['id']}/reply",
                 {"reply": "M27 回归：感谢反馈，已记录。"}, ADMIN)
    check("商家回复成功", code_of((st, r)) == 0, (st, r))
    replied_summary = summary()
    check("回复后待回复 -1、已回复 +1",
          replied_summary["pendingReply"] == after["pendingReply"] - 1
          and replied_summary["replied"] == after["replied"] + 1,
          (replied_summary["pendingReply"], replied_summary["replied"]))
    st, r = admin_page(pageNo=1, pageSize=100, replied="true")
    ids = [c["id"] for c in data_of((st, r)).get("records", [])]
    check("已回复筛选命中该条", target["id"] in ids, ids[:5])
    st, r = admin_page(pageNo=1, pageSize=100, replied="false")
    ids = [c["id"] for c in data_of((st, r)).get("records", [])]
    check("待回复筛选不再包含该条", target["id"] not in ids, ids[:5])

    score_before = one(summary()["avgScore"])
    st, r = call("PUT", f"/api/admin/comments/{target['id']}/status", {"status": 2}, ADMIN)
    check("隐藏评价成功", code_of((st, r)) == 0, (st, r))
    hidden_summary = summary()
    check("隐藏后显示中 -1、已隐藏 +1",
          hidden_summary["visible"] == replied_summary["visible"] - 1
          and hidden_summary["hidden"] == replied_summary["hidden"] + 1,
          (hidden_summary["visible"], hidden_summary["hidden"]))
    check("隐藏的 5 星评价不计入均分（均分下降或持平）",
          one(hidden_summary["avgScore"]) <= score_before,
          (score_before, hidden_summary["avgScore"]))
    check("隐藏后不再计入已回复数",
          hidden_summary["replied"] == replied_summary["replied"] - 1,
          (replied_summary["replied"], hidden_summary["replied"]))

    call("PUT", f"/api/admin/comments/{target['id']}/status", {"status": 1}, ADMIN)
    restored = summary()
    check("恢复显示后汇总复原",
          restored["visible"] == replied_summary["visible"]
          and restored["hidden"] == replied_summary["hidden"]
          and one(restored["avgScore"]) == score_before,
          (restored["visible"], restored["hidden"], restored["avgScore"]))

# ---------------------------------------------------------------- F. 看板待回复卡
board = data_of(call("GET", "/api/admin/dashboard?days=7", token=ADMIN))
todos = board.get("todos") or {}
check("看板待办新增 pendingReplyComments 且与汇总同口径",
      todos.get("pendingReplyComments") == summary()["pendingReply"],
      (todos.get("pendingReplyComments"), summary()["pendingReply"]))
check("看板待办仍是 6 张（低库存在最后）",
      list(todos.keys()) == ["pendingShip", "pendingRefund", "pendingReship", "pendingDiffPay",
                             "pendingReplyComments", "lowStockCount"], list(todos.keys()))

# ---------------------------------------------------------------- G. 买家端筛选胶囊
def mall_comments(**params):
    query = "&".join(f"{k}={quote(str(v))}" for k, v in params.items())
    return call("GET", f"/api/mall/spus/{SPU_ID}/comments?{query}")


all_page = data_of(mall_comments(pageSize=50))
check("filter=all 返回该商品全部显示中评价",
      all_page.get("total") == spu_summary.get("total"), (all_page.get("total"), spu_summary.get("total")))

pos = data_of(mall_comments(pageSize=50, filter="positive"))
check("filter=positive 全部 >=4 星",
      pos.get("total", 0) >= 1 and all(c["score"] >= 4 for c in pos.get("records", [])), pos.get("records", [])[:1])

neg = data_of(mall_comments(pageSize=50, filter="negative"))
check("filter=negative 全部 <=2 星",
      all(c["score"] <= 2 for c in neg.get("records", [])), neg.get("records", [])[:1])

if image_url:
    img = data_of(mall_comments(pageSize=50, filter="image"))
    check("filter=image 全部有图且命中新评价",
          img.get("total", 0) >= 1 and all(c.get("images") for c in img.get("records", [])),
          img.get("records", [])[:1])
    legacy = data_of(mall_comments(pageSize=50, withImage="true"))
    check("旧参数 withImage=true 与 filter=image 等价",
          legacy.get("total") == img.get("total"), (legacy.get("total"), img.get("total")))

bogus = data_of(mall_comments(pageSize=50, filter="bogus"))
check("非法 filter 回落 all 不报错", bogus.get("total") == all_page.get("total"),
      (bogus.get("total"), all_page.get("total")))

# ---------------------------------------------------------------- 汇总
total = len(RESULTS)
passed = sum(1 for r in RESULTS if r)
print("-" * 60)
print(f"{passed}/{total} 项通过")
if passed != total:
    sys.exit(1)
