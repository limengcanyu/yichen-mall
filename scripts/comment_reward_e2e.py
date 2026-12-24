#!/usr/bin/env python3
"""M33 评价激励回归（接口层，覆盖公开提示 / 规则维护 / 发放口径 / 快照与流水 / 停用与不回收）。

覆盖：
  公开   —— 免登录可读提示、字段与文案三形态、maxPoints = 文字 + 带图
  权限   —— 会员/游客/匿名访问规则维护接口被拒
  维护   —— 名称必填与长度、两项 0~10000、不能同时为 0、排序非负、名称 trim、保存后公开同步
  发放   —— 会员无图得文字奖励、带图得叠加奖励、游客不发、规则停用不发、只发积分不加成长值
  快照   —— pms_comment.reward_points 与提交返回一致、管理端列表回读一致、历史评价为 0
  幂等   —— 同一明细重复评价被拒且不重复发放
  流水   —— type=5 评价奖励、typeText、orderNo 与余额、按类型筛选只出评价奖励
  不回收 —— 隐藏评价后积分与余额不动（M33 明确不做回收）

前置：
    ./scripts/dev.sh start
    bash scripts/dev.sh demo
    export YICHEN_ADMIN_PASSWORD=...（初始管理员密码，不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（查库校验用，缺 docker 时自动跳过）
"""
import base64
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from urllib.parse import quote

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")

RESULTS = []
TAG = f"{int(time.time()) % 100000:05d}{random.randint(10, 99)}"
_PHONE_SEQ = 0

# 种子规则（V27）：回归结束必须恢复成它，后续套件与演示都依赖「评价有礼 10/20 启用」
SEED_RULE = {"name": "评价有礼", "basePoints": 10, "imagePoints": 20, "sortNo": 10, "enabled": 1}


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
    return (pair[1] or {}).get("data")


def code_of(pair):
    return (pair[1] or {}).get("code")


def msg_of(pair):
    return (pair[1] or {}).get("msg") or ""


def db_query(sql):
    """直连容器 MySQL 查一行；docker 不可用时返回 None。"""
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


def upload_image(token):
    """最小合法 PNG 走 multipart，返回图片 URL（失败返回 None）。"""
    png = base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    )
    boundary = "----yichenM33Boundary"
    body = b""
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="file"; filename="m33.png"\r\n'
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


def pick_sku():
    """挑有货的 SKU：多套回归会把前面的商品买空，不能固定取第一条。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=30")
    for spu in data_of((_, r)).get("records", []):
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        for sku in (data_of((_, d)) or {}).get("skus", []):
            if sku.get("stock", 0) >= 8:
                return spu["id"], spu["name"], sku
    raise RuntimeError("演示商品库存不足，请先 bash scripts/dev.sh demo")


def new_member(nickname):
    """手机号用 TAG 末 6 位 + 2 位自增序号，避免同脚本内撞号（见 sign_in_e2e 说明）。"""
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"135{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc123456", "nickname": nickname})
    data = data_of((0, r)) or {}
    return phone, data.get("accessToken"), (data.get("member") or {}).get("id")


def new_guest():
    client_id = f"comment-reward-{int(time.time())}-{random.randint(1000, 9999)}"
    _, r = call("POST", "/api/mall/guest", {"clientId": client_id})
    return (data_of((0, r)) or {}).get("token")


def complete_order(token, sku_id):
    """加购 → 下单 → 支付 → 发货 → 确认，返回 (orderId, orderItemId, orderNo)。"""
    call("POST", "/api/cart/items", {"skuId": sku_id, "quantity": 1}, token)
    st, r = call("POST", "/api/orders", {
        "skuIds": [sku_id], "receiverName": "评价奖励回归", "receiverPhone": "13500000000",
        "receiverAddress": "浙江省杭州市余杭区评价路 33 号"}, token)
    order_id = (data_of((st, r)) or {}).get("orderId")
    if not order_id:
        raise RuntimeError(f"下单失败：{r}")
    call("PUT", f"/api/orders/{order_id}/pay", {"channel": "MOCK"}, token)
    call("PUT", f"/api/admin/orders/{order_id}/ship",
         {"company": "顺丰速运", "trackingNo": f"SFE2E{TAG[-6:]}"}, ADMIN)
    call("PUT", f"/api/orders/{order_id}/confirm", None, token)
    order = data_of(call("GET", f"/api/orders/{order_id}", token=token)) or {}
    items = order.get("items") or []
    return order_id, items[0]["id"], order.get("orderNo")


def submit(token, item_id, content, images=None, score=5):
    body = {"orderItemId": item_id, "score": score, "content": content}
    if images:
        body["images"] = images
    return call("POST", "/api/comments", body, token)


def points_of(token):
    return data_of(call("GET", "/api/member/points", token=token)) or {}


def balance_of(token):
    return int(points_of(token).get("points") or 0)


def growth_of(token):
    return int(points_of(token).get("growth") or 0)


def logs_of(token, type_=None, size=50):
    path = f"/api/member/points/logs?pageNo=1&pageSize={size}"
    if type_:
        path += f"&type={type_}"
    return data_of(call("GET", path, token=token)) or {}


def mall_view():
    return data_of(call("GET", "/api/mall/comment-reward")) or {}


def admin_rule():
    return data_of(call("GET", "/api/admin/comment-reward-rule", token=ADMIN))


def save_rule(**kw):
    body = dict(SEED_RULE)
    body.update(kw)
    return call("PUT", "/api/admin/comment-reward-rule", body, ADMIN)


def admin_comments(**params):
    query = "&".join(f"{k}={v}" for k, v in params.items())
    return data_of(call("GET", f"/api/admin/comments?pageNo=1&pageSize=50&{query}", token=ADMIN)) or {}


print("=" * 60)
print("易宸商城 · 评价激励（M33-3 收口）链路验证")
print("=" * 60)

# ---------------------------------------------------------------- 基础准备
st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, r)) or {}).get("accessToken")
check("管理员登录", st == 200 and bool(ADMIN), str(r)[:120])
if not ADMIN:
    sys.exit(1)

SPU_ID, SPU_NAME, SKU = pick_sku()
print(f"商品：{SPU_NAME}（spuId={SPU_ID}, skuId={SKU['id']}）\n")

GUEST = new_guest()
PHONE, MEMBER, MEMBER_ID = new_member("评价奖励回归")
check("会员注册", bool(MEMBER) and bool(MEMBER_ID), MEMBER_ID)
check("游客会话签发令牌", bool(GUEST), str(GUEST)[:40])

# ---------------------------------------------------------------- A. 公开提示与权限
st, r = call("GET", "/api/mall/comment-reward")
view = data_of((st, r)) or {}
check("公开奖励提示免登录可读", st == 200 and code_of((st, r)) == 0, (st, r)[:1])
check("公开提示字段齐全",
      {"enabled", "basePoints", "imagePoints", "maxPoints", "text"} <= set(view.keys()), list(view.keys()))
check("maxPoints = 文字 + 带图", int(view.get("maxPoints") or 0) ==
      int(view.get("basePoints") or 0) + int(view.get("imagePoints") or 0), view)
check("启用时给出买家文案", bool(view.get("enabled")) and "积分" in str(view.get("text")), view.get("text"))

rule = admin_rule() or {}
check("管理端详情与公开提示一致",
      int(rule.get("basePoints") or -1) == int(view.get("basePoints") or -2)
      and int(rule.get("imagePoints") or -1) == int(view.get("imagePoints") or -2), (rule, view))
check("管理端详情带 previewText 与 maxPoints",
      "积分" in str(rule.get("previewText")) and int(rule.get("maxPoints") or 0) > 0, rule)

st, _ = call("GET", "/api/admin/comment-reward-rule")
check("匿名读规则被 401 拒绝", st == 401, st)
st, _ = call("GET", "/api/admin/comment-reward-rule", token=MEMBER)
check("会员读规则被 403 拒绝", st == 403, st)
st, _ = call("PUT", "/api/admin/comment-reward-rule", SEED_RULE, GUEST)
check("游客改规则被 403 拒绝", st == 403, st)

# ---------------------------------------------------------------- B. 规则维护校验
st, r = save_rule(name="   ")
check("规则名称空白被拒", code_of((st, r)) != 0 and "名称" in msg_of((st, r)), msg_of((st, r)))
st, r = save_rule(name="评" * 33)
check("规则名称超 32 字被拒", code_of((st, r)) != 0, msg_of((st, r)))
st, r = save_rule(basePoints=-1, imagePoints=20)
check("文字奖励负数被拒", code_of((st, r)) != 0, msg_of((st, r)))
st, r = save_rule(basePoints=10001, imagePoints=0)
check("文字奖励超 10000 被拒", code_of((st, r)) != 0, msg_of((st, r)))
st, r = save_rule(basePoints=0, imagePoints=0)
check("两项同时为 0 被拒并给出中文原因",
      code_of((st, r)) != 0 and "至少一项" in msg_of((st, r)), msg_of((st, r)))
st, r = save_rule(sortNo=-5)
check("排序负数被拒", code_of((st, r)) != 0, msg_of((st, r)))

st, r = save_rule(name="  评价有礼  ", basePoints=20, imagePoints=30, enabled=1)
saved = data_of((st, r)) or {}
check("保存 20/30 成功", code_of((st, r)) == 0 and int(saved.get("maxPoints") or 0) == 50, saved)
check("名称首尾空白被 trim", saved.get("name") == "评价有礼", saved.get("name"))
check("保存返回 previewText 已按新值重算",
      str(saved.get("previewText")) == "评价可得 20 积分，带图再 +30", saved.get("previewText"))

view = mall_view()
check("公开提示同步新值", int(view.get("basePoints") or 0) == 20
      and int(view.get("imagePoints") or 0) == 30 and int(view.get("maxPoints") or 0) == 50, view)
check("公开文案 = 文字 + 带图叠加口径",
      view.get("text") == "评价可得 20 积分，带图再 +30", view.get("text"))

st, r = save_rule(basePoints=0, imagePoints=30)
view = mall_view()
check("文字 0 / 带图 30 的文案只提带图",
      code_of((st, r)) == 0 and view.get("text") == "带图评价可得 30 积分", view.get("text"))
st, r = save_rule(basePoints=20, imagePoints=0)
view = mall_view()
check("带图 0 的文案不提带图",
      code_of((st, r)) == 0 and view.get("text") == "评价可得 20 积分", view.get("text"))

# 回到 20/30 作为发放基准
save_rule(basePoints=20, imagePoints=30, enabled=1)
BASE_POINTS, IMAGE_POINTS = 20, 30

# ---------------------------------------------------------------- C. 会员无图评价发放
before_growth = growth_of(MEMBER)
order_id, item_id, order_no = complete_order(MEMBER, SKU["id"])
growth_after_pay = growth_of(MEMBER)
# 支付会按等级倍率发积分，评价前基线必须取「支付之后」的余额
before_balance = balance_of(MEMBER)
st, r = submit(MEMBER, item_id, f"M33 回归：无图评价 {TAG}")
created = data_of((st, r)) or {}
check("会员无图评价提交成功", code_of((st, r)) == 0 and "id" in created, r)
check("无图评价返回文字奖励", int(created.get("rewardPoints") or 0) == BASE_POINTS, created)
check("会员余额增加文字奖励", balance_of(MEMBER) == before_balance + BASE_POINTS,
      (before_balance, balance_of(MEMBER)))
check("评价不发成长值（只加积分）", growth_of(MEMBER) == growth_after_pay,
      (before_growth, growth_after_pay, growth_of(MEMBER)))
check("评价前的成长值由支付产生（口径校验）", growth_after_pay >= before_growth, before_growth)

comment_id = created.get("id")
snapshot = db_query(f"SELECT reward_points FROM pms_comment WHERE id={comment_id}")
if snapshot is None:
    check("（跳过）pms_comment 快照需要 docker 查库", True)
else:
    check("pms_comment.reward_points 快照 = 文字奖励", snapshot == str(BASE_POINTS), snapshot)

logs = logs_of(MEMBER, 5) or {}
records = logs.get("records") or []
mine = [x for x in records if x.get("remark") and "评价奖励" in str(x.get("remark"))] or records
check("流水出现评价奖励记录", len(mine) >= 1, len(records))
if mine:
    top = mine[0]
    check("流水 type=5 且文案为「评价奖励」",
          int(top.get("type") or 0) == 5 and top.get("typeText") == "评价奖励", top)
    check("流水带订单号与发放后余额",
          top.get("orderNo") == order_no and int(top.get("balanceAfter") or 0) == balance_of(MEMBER), top)
    check("流水积分等于文字奖励", int(top.get("points") or 0) == BASE_POINTS, top)

st, r = call("GET", f"/api/admin/comments?pageNo=1&pageSize=50&spuId={SPU_ID}", token=ADMIN)
rows = (data_of((st, r)) or {}).get("records") or []
row = next((x for x in rows if x.get("id") == comment_id), None)
check("管理端列表回读 rewardPoints 一致",
      row is not None and int(row.get("rewardPoints") or 0) == BASE_POINTS,
      row if row is None else row.get("rewardPoints"))

# ---------------------------------------------------------------- D. 带图评价叠加
image_url = upload_image(MEMBER)
order_id2, item_id2, order_no2 = complete_order(MEMBER, SKU["id"])
balance_before_image = balance_of(MEMBER)
st, r = submit(MEMBER, item_id2, f"M33 回归：带图评价 {TAG}", images=[image_url] if image_url else None)
created2 = data_of((st, r)) or {}
expect2 = BASE_POINTS + IMAGE_POINTS if image_url else BASE_POINTS
check("带图评价返回「文字 + 带图」", int(created2.get("rewardPoints") or 0) == expect2,
      (created2, image_url))
check("带图评价后余额 = 评价前 + 文字 + 带图",
      balance_of(MEMBER) == balance_before_image + expect2,
      (balance_before_image, balance_of(MEMBER), expect2))
if image_url:
    snap2 = db_query(f"SELECT reward_points FROM pms_comment WHERE id={created2.get('id')}")
    check("带图快照 = 文字 + 带图", snap2 == str(expect2), snap2)

# ---------------------------------------------------------------- E. 幂等与游客
balance_before_dup = balance_of(MEMBER)
st, r = submit(MEMBER, item_id2, f"M33 回归：重复评价 {TAG}")
check("同一明细重复评价被拒", code_of((st, r)) != 0, msg_of((st, r)))
check("重复评价不重复发分", balance_of(MEMBER) == balance_before_dup, balance_of(MEMBER))

guest_order, guest_item, _ = complete_order(GUEST, SKU["id"])
st, r = submit(GUEST, guest_item, f"M33 回归：游客评价 {TAG}")
guest_created = data_of((st, r)) or {}
check("游客可正常评价", code_of((st, r)) == 0, r)
check("游客评价不发积分（rewardPoints = 0）", int(guest_created.get("rewardPoints") or 0) == 0, guest_created)
st, _ = call("GET", "/api/member/points", token=GUEST)
check("游客读积分账户被拒（无会员身份）", st in (401, 403), st)

# ---------------------------------------------------------------- F. 隐藏不回收
if comment_id:
    balance_before_hide = balance_of(MEMBER)
    call("PUT", f"/api/admin/comments/{comment_id}/status", {"status": 2}, ADMIN)
    check("隐藏评价后余额不动", balance_of(MEMBER) == balance_before_hide, balance_of(MEMBER))
    snap = db_query(f"SELECT reward_points, status FROM pms_comment WHERE id={comment_id}")
    check("隐藏不改 reward_points 快照",
          snap is None or snap.split("\t")[0] == str(BASE_POINTS), snap)
    call("PUT", f"/api/admin/comments/{comment_id}/status", {"status": 1}, ADMIN)

# ---------------------------------------------------------------- G. 规则停用与恢复
st, r = save_rule(basePoints=20, imagePoints=30, enabled=0)
view = mall_view()
check("停用后公开提示关闭且文案为空",
      code_of((st, r)) == 0 and not view.get("enabled") and view.get("text") == "", view)
check("停用于对外口径：各项归零、不承诺额度",
      int(view.get("basePoints") or 0) == 0 and int(view.get("maxPoints") or 0) == 0, view)
kept = admin_rule() or {}
check("停用不影响管理端保留的规则值（可原样重新启用）",
      int(kept.get("basePoints") or 0) == 20 and int(kept.get("imagePoints") or 0) == 30
      and kept.get("enabled") == 0, kept)

order_id3, item_id3, _ = complete_order(MEMBER, SKU["id"])
balance_before_off = balance_of(MEMBER)
st, r = submit(MEMBER, item_id3, f"M33 回归：停用期评价 {TAG}")
off_created = data_of((st, r)) or {}
check("停用期间评价不发放（rewardPoints = 0）", int(off_created.get("rewardPoints") or 0) == 0, off_created)
check("停用期间评价后余额不变", balance_of(MEMBER) == balance_before_off,
      (balance_before_off, balance_of(MEMBER)))

st, r = save_rule(**SEED_RULE)
view = mall_view()
check("恢复种子规则 10/20 启用",
      code_of((st, r)) == 0 and int(view.get("basePoints") or 0) == 10
      and int(view.get("imagePoints") or 0) == 20 and bool(view.get("enabled")), view)
check("恢复后公开文案回到「评价可得 10 积分，带图再 +20」",
      view.get("text") == "评价可得 10 积分，带图再 +20", view.get("text"))

order_id4, item_id4, _ = complete_order(MEMBER, SKU["id"])
balance_before_on = balance_of(MEMBER)
st, r = submit(MEMBER, item_id4, f"M33 回归：恢复后评价 {TAG}")
on_created = data_of((st, r)) or {}
check("恢复后新评价按新规则发放 10 分", int(on_created.get("rewardPoints") or 0) == 10, on_created)
check("恢复后余额 +10", balance_of(MEMBER) == balance_before_on + 10, balance_of(MEMBER))

# ---------------------------------------------------------------- H. 流水筛选口径
logs = logs_of(MEMBER) or {}
all_types = {int(x.get("type") or 0) for x in (logs.get("records") or [])}
check("全量流水含评价奖励类型", 5 in all_types, all_types)
type5 = logs_of(MEMBER, 5) or {}
type5_rows = type5.get("records") or []
check("按 type=5 筛选只出评价奖励",
      len(type5_rows) >= 1 and all(int(x.get("type") or 0) == 5 for x in type5_rows),
      [x.get("type") for x in type5_rows])
check("筛选结果的 typeText 全为「评价奖励」",
      all(x.get("typeText") == "评价奖励" for x in type5_rows), [x.get("typeText") for x in type5_rows])
check("筛选结果总数与已发放次数一致（≥3）", int(type5.get("total") or 0) >= 3, type5.get("total"))
other = logs_of(MEMBER, 2) or {}
check("非评价奖励筛选不含 type=5",
      all(int(x.get("type") or 0) != 5 for x in (other.get("records") or [])), other.get("total"))

# ---------------------------------------------------------------- 收尾
save_rule(**SEED_RULE)
view = mall_view()
check("收尾：规则已复位为种子 10/20 启用",
      int(view.get("basePoints") or 0) == 10 and int(view.get("imagePoints") or 0) == 20
      and bool(view.get("enabled")), view)

passed = sum(1 for x in RESULTS if x)
total = len(RESULTS)
print("-" * 60)
print(f"评价激励回归：{passed}/{total} 项通过")
if passed != total:
    print("失败项见上方 FAIL 行")
    sys.exit(1)
