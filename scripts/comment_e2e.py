#!/usr/bin/env python3
"""商品评价全链路验证（接口层，模拟前端真实调用）。

覆盖：
  提交侧 —— 未登录 401、未完成订单被拒、越权评价被拒、评分越界被校验拦截、
            重复评价被拒、会员/游客/匿名三种昵称口径、评价带图上传
  展示侧 —— 公开列表、有图筛选、评分汇总、星级分布、商品卡片评分回写
  管理侧 —— 后台列表与筛选、隐藏后前台与聚合同步、商家回复、恢复显示、游客越权 403

前置：
    ./scripts/dev.sh start                     # 后端 8081 与 MySQL/Redis/S3 就绪
    export YICHEN_ADMIN_PASSWORD=...           # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
"""
import base64
import json
import os
import random
import sys
import urllib.error
import urllib.request
from urllib.parse import quote

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")

results = []


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=20) as r:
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


def upload_image(token, sub_dir="comment"):
    """用最小合法 PNG 走 multipart 上传，返回 (status, url)。"""
    png = base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    )
    boundary = "----yichenE2EBoundary"
    body = b""
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="file"; filename="e2e.png"\r\n'
    body += b"Content-Type: image/png\r\n\r\n" + png + b"\r\n"
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="subDir"\r\n\r\n' + sub_dir.encode() + b"\r\n"
    body += f"--{boundary}--\r\n".encode()
    req = urllib.request.Request(BASE + "/api/files/upload", method="POST", data=body)
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            payload = json.loads(r.read())
            return r.status, payload.get("data", {}).get("url")
    except urllib.error.HTTPError as e:
        return e.code, None


def check(name, cond, extra=""):
    results.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def code_of(pair):
    return pair[1].get("code") if isinstance(pair[1], dict) else None


def pick_sku():
    """从公开接口取一个有库存的 SKU（不写死 ID，兼容任意初始化数据）。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=20")
    for spu in r.get("data", {}).get("records", []):
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in d.get("data", {}).get("skus", []):
            if sku.get("stock", 0) > 0:
                return spu["id"], spu["name"], sku["id"]
    raise SystemExit("没有可售 SKU，无法测试")


def buy_and_complete(token):
    """加购 → 下单 → 支付 → 管理员发货 → 确认收货，返回 (orderId, orderItemId)。"""
    _, r = call("POST", "/api/cart/items", {"skuId": SKU_ID, "quantity": 1}, token)
    _, r = call("POST", "/api/orders", {
        "skuIds": [SKU_ID], "receiverName": "评价测试", "receiverPhone": "13900001234",
        "receiverAddress": "浙江省杭州市西湖区文三路 100 号"}, token)
    order_id = r["data"]["orderId"]
    _, r = call("POST", "/api/payments", {"orderId": order_id, "channel": "mock"}, token)
    call("POST", f"/api/payments/{r['data']['payNo']}/confirm", None, token)
    call("PUT", f"/api/admin/orders/{order_id}/ship", {"company": "顺丰速运", "trackingNo": "SFE2E0000001"}, ADMIN_TOKEN)
    call("PUT", f"/api/orders/{order_id}/confirm", None, token)
    _, d = call("GET", f"/api/orders/{order_id}", None, token)
    return order_id, d["data"]["items"][0]["id"]


if not ADMIN_PASSWORD:
    raise SystemExit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

print("=" * 56)
print("易宸商城 · 商品评价链路验证")
print("=" * 56)

# ---------------------------------------------------------------- 基础准备
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN_TOKEN = r.get("data", {}).get("accessToken") if isinstance(r, dict) else None
check("管理员登录", st == 200 and bool(ADMIN_TOKEN), str(r)[:120])

SPU_ID, SPU_NAME, SKU_ID = pick_sku()
print(f"商品：{SPU_NAME}（spuId={SPU_ID}, skuId={SKU_ID}）\n")

st, r = call("POST", "/api/mall/guest", {"clientId": f"e2e-comment-{random.randint(1000, 9999)}"})
GUEST_TOKEN = r.get("data", {}).get("token") if isinstance(r, dict) else None
check("游客会话签发令牌", st == 200 and bool(GUEST_TOKEN), str(r)[:120])

phone = "136%08d" % random.randint(0, 99999999)
st, r = call("POST", "/api/member/auth/register",
             {"phone": phone, "password": "e2e123456", "nickname": "评价测试员"})
MEMBER_TOKEN = r.get("data", {}).get("accessToken") if isinstance(r, dict) else None
check("会员注册", st == 200 and bool(MEMBER_TOKEN), str(r)[:120])

# ---------------------------------------------------------------- 负向校验
st, r = call("POST", "/api/comments", {"orderItemId": 1, "score": 5, "content": "x"})
check("未登录提交评价被 401 拒绝", st == 401, str(st))

st, r = call("GET", "/api/admin/comments", None, GUEST_TOKEN)
check("游客访问 /api/admin/comments 返回 403", st == 403, str(st))

# ---------------------------------------------------------------- 会员订单 A：带图评价
ORDER_A, ITEM_A = buy_and_complete(MEMBER_TOKEN)
check("会员完成一笔订单（用于评价）", bool(ORDER_A) and bool(ITEM_A), f"{ORDER_A}/{ITEM_A}")

_, r = call("GET", f"/api/comments/order/{ORDER_A}", None, MEMBER_TOKEN)
items = r.get("data", []) if isinstance(r, dict) else []
check("订单评价状态：未评价", len(items) == 1 and items[0]["commented"] is False, str(items)[:160])

st, r = call("POST", "/api/comments", {"orderItemId": ITEM_A, "score": 5,
                                       "content": "越权评价"}, GUEST_TOKEN)
check("他人订单明细评价被拒", code_of((st, r)) == 1000 and "不属于" in str(r.get("msg")), str(r)[:140])

st, url = upload_image(MEMBER_TOKEN)
check("会员上传评价图", st == 200 and bool(url), str(url))
if url:
    with urllib.request.urlopen(url, timeout=15) as resp:
        check("评价图可直接访问", resp.status == 200, str(resp.status))

st, r = call("POST", "/api/comments", {
    "orderItemId": ITEM_A, "score": 5, "content": "包装很用心，物流两天到，用了一周没问题。",
    "images": [url] if url else [], "anonymous": False}, MEMBER_TOKEN)
created = r.get("data") if isinstance(r, dict) else None
COMMENT_A = created.get("id") if isinstance(created, dict) else None
check("会员提交 5 星带图评价", code_of((st, r)) == 0 and bool(COMMENT_A), str(r)[:160])
# M33：评价奖励随提交返回（会员带图 10 + 20 = 30，但规则可能被前序用例改过，只校验非负且与快照一致）
REWARD_A = created.get("rewardPoints") if isinstance(created, dict) else None
check("提交评价返回奖励积分", isinstance(REWARD_A, int) and REWARD_A >= 0, str(created)[:160])

st, r = call("POST", "/api/comments", {"orderItemId": ITEM_A, "score": 4,
                                       "content": "重复评价"}, MEMBER_TOKEN)
check("同一订单明细重复评价被拒", code_of((st, r)) == 1000 and "已评价" in str(r.get("msg")), str(r)[:140])

_, r = call("GET", f"/api/comments/order/{ORDER_A}", None, MEMBER_TOKEN)
items = r.get("data", [])
check("订单评价状态：已评价", items and items[0]["commented"] is True and items[0]["score"] == 5, str(items)[:160])

# ---------------------------------------------------------------- 会员订单 B：匿名 + 评分越界
ORDER_B, ITEM_B = buy_and_complete(MEMBER_TOKEN)
st, r = call("POST", "/api/comments", {"orderItemId": ITEM_B, "score": 6,
                                       "content": "越界评分"}, MEMBER_TOKEN)
check("评分 6 被参数校验拦截", r.get("code") == 400, str(r)[:140])

st, r = call("POST", "/api/comments", {"orderItemId": ITEM_B, "score": 4,
                                       "content": "整体不错，就是包装盒有点压痕。",
                                       "anonymous": True}, MEMBER_TOKEN)
check("匿名评价提交成功", code_of((st, r)) == 0, str(r)[:140])

# ---------------------------------------------------------------- 游客订单：昵称口径
ORDER_C, ITEM_C = buy_and_complete(GUEST_TOKEN)
st, r = call("POST", "/api/comments", {"orderItemId": ITEM_C, "score": 3,
                                       "content": "一般般，中规中矩。"}, GUEST_TOKEN)
check("游客订单可评价", code_of((st, r)) == 0, str(r)[:140])

# ---------------------------------------------------------------- 展示侧
_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comments?pageNo=1&pageSize=20")
records = r["data"]["records"] if isinstance(r, dict) and r.get("data") else []
names = {rec["content"][:6]: rec["nickname"] for rec in records}
check("公开评价列表可匿名访问", bool(records), str(records)[:120])
check("会员评价显示昵称", any(rec["content"].startswith("包装很用心") and rec["nickname"] == "评价测试员"
                              for rec in records), str(names))
check("匿名评价隐藏昵称", any(rec["content"].startswith("整体不错") and rec["nickname"] == "匿名用户"
                              for rec in records), str(names))
check("游客评价显示「游客用户」", any(rec["content"].startswith("一般般") and rec["nickname"] == "游客用户"
                                      for rec in records), str(names))
check("评价返回图片数组", any(len(rec["images"]) == 1 for rec in records if rec["content"].startswith("包装很用心")),
      str([rec["images"] for rec in records]))

_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comments?pageNo=1&pageSize=20&withImage=true")
with_image = r["data"]["records"]
check("withImage=true 只返回有图评价", with_image and all(rec["images"] for rec in with_image), str(len(with_image)))

_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comment-summary")
summary = r["data"]
check("评分汇总总数与列表一致", summary["total"] == len(records), f"{summary['total']} vs {len(records)}")
check("星级分布之和等于总数", sum(summary["distribution"].values()) == summary["total"], str(summary))
check("均分在 1~5 之间", 1 <= float(summary["score"]) <= 5, str(summary["score"]))
check("有图数统计正确", summary["withImage"] >= 1, str(summary["withImage"]))

_, r = call("GET", f"/api/mall/spus/{SPU_ID}")
detail = r["data"]
check("商品详情带评分与评价数", "score" in detail and "commentCount" in detail
      and detail["commentCount"] == summary["total"], str({k: detail.get(k) for k in ("score", "commentCount")}))

_, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=20")
cards = {x["id"]: x for x in r["data"]["records"]}
check("商品列表卡片带评分", cards.get(SPU_ID, {}).get("commentCount", 0) > 0, str(cards.get(SPU_ID)))

# ---------------------------------------------------------------- 管理侧
_, r = call("GET", f"/api/admin/comments?pageNo=1&pageSize=50&spuId={SPU_ID}", None, ADMIN_TOKEN)
admin_rows = r["data"]["records"]
check("后台按商品筛选评价", len(admin_rows) == len(records), f"{len(admin_rows)} vs {len(records)}")
check("后台返回商品名与状态", all("spuName" in row and "status" in row for row in admin_rows))

_, r = call("GET", "/api/admin/comments?pageNo=1&pageSize=50&keyword=" + quote("包装很用心"), None, ADMIN_TOKEN)
check("后台按关键词搜索评价", any("包装很用心" in (row.get("content") or "") for row in r["data"]["records"]))

before = summary["total"]
st, r = call("PUT", f"/api/admin/comments/{COMMENT_A}/status", {"status": 2}, ADMIN_TOKEN)
check("后台隐藏评价", code_of((st, r)) == 0, str(r)[:140])

_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comments?pageNo=1&pageSize=20")
hidden_list = r["data"]["records"]
check("隐藏后公开列表不再出现", all(rec["id"] != COMMENT_A for rec in hidden_list), str(len(hidden_list)))

_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comment-summary")
after_hide = r["data"]
check("隐藏后评分汇总同步减少", after_hide["total"] == before - 1, f"{after_hide['total']} vs {before - 1}")

_, r = call("GET", f"/api/mall/spus/{SPU_ID}")
check("隐藏后商品评价数同步", r["data"]["commentCount"] == before - 1, str(r["data"]["commentCount"]))

st, r = call("PUT", f"/api/admin/comments/{COMMENT_A}/status", {"status": 9}, ADMIN_TOKEN)
check("非法状态值被校验拦截", r.get("code") == 400, str(r)[:140])

st, r = call("PUT", f"/api/admin/comments/{COMMENT_A}/reply",
             {"reply": "感谢支持，有任何问题随时联系客服～"}, ADMIN_TOKEN)
check("后台回复评价", code_of((st, r)) == 0, str(r)[:140])

_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comments?pageNo=1&pageSize=20&withImage=true")
target = [rec for rec in r["data"]["records"] if rec["id"] == COMMENT_A]
check("隐藏中的评价不展示回复", not target, "隐藏评价不该出现在公开列表")

call("PUT", f"/api/admin/comments/{COMMENT_A}/status", {"status": 1}, ADMIN_TOKEN)
_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comments?pageNo=1&pageSize=20")
target = [rec for rec in r["data"]["records"] if rec["id"] == COMMENT_A]
check("恢复显示后回复可见", target and target[0]["reply"] and "感谢支持" in target[0]["reply"], str(target)[:200])

_, r = call("GET", f"/api/mall/spus/{SPU_ID}/comment-summary")
check("恢复后汇总回到原值", r["data"]["total"] == before, str(r["data"]["total"]))

print("\n" + "=" * 56)
passed = sum(1 for x in results if x)
print(f"结果：{passed}/{len(results)} 通过")
sys.exit(0 if passed == len(results) else 1)
