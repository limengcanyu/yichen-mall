#!/usr/bin/env python3
"""M24 收藏与浏览足迹全链路验证（接口层，模拟买家 H5 的详情页收藏、我的收藏、浏览足迹）。

覆盖：
  权限 —— 游客收藏/取消/状态/列表/足迹上报/足迹列表/清空全部被拒（code 1000）
  收藏 —— 收藏成功与计数、重复收藏幂等、状态接口、列表倒序、列表价 = 最低 SKU 价、
          不存在商品被拒、取消收藏、重复取消、取消后重新收藏（唯一键带 deleted）、会员之间互相隔离
  足迹 —— 上报 recorded、重复浏览累加 viewCount、只记上架商品、列表倒序、列表价同口径、
          不存在商品 recorded=false、他人足迹隔离、清空返回条数且不影响收藏
  裁剪 —— SQL 直插 205 条后触发一次上报，按每人 200 条写时裁剪，最新那条留在首位
  数据 —— 库里收藏行 deleted 标记、足迹 view_count、有效行数与接口口径一致

前置：
    ./scripts/dev.sh start                      # 后端 8081 与 MySQL/Redis 就绪
    export YICHEN_ADMIN_PASSWORD=...            # 初始管理员密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（裁剪与查库校验用，缺 docker 时跳过该组）
"""
import json
import os
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from decimal import Decimal

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
RESULTS = []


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
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {extra}"))


def code(r):
    return r.get("code") if isinstance(r, dict) else None


def data(r):
    return r.get("data") if isinstance(r, dict) else None


def dec(v):
    return Decimal(str(v)) if v is not None else Decimal("0")


def db_query(sql):
    if not MYSQL_CONTAINER:
        return None
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "-N", "-B", "-e", sql],
            capture_output=True, text=True, timeout=30)
        if out.returncode != 0:
            return None
        return out.stdout.strip()
    except Exception:
        return None


def member(nickname):
    phone = "136%08d" % random.randint(0, 99999999)
    _, r = call("POST", "/api/member/auth/register",
                {"phone": phone, "password": "abc12345", "nickname": nickname})
    return data(r) or {}


def guest():
    _, r = call("POST", "/api/mall/guest", {})
    return (data(r) or {}).get("token")


def pick_spus(count=3):
    """挑若干上架商品，返回 [(spuId, price), ...]，price 取详情里的最低 SKU 价。"""
    _, r = call("GET", "/api/mall/spus?pageNo=1&pageSize=100")
    picked = []
    for spu in (data(r) or {}).get("records") or []:
        _, d = call("GET", f"/api/mall/spus/{spu['id']}")
        detail = data(d) or {}
        if not (detail.get("skus") or []):
            continue
        picked.append((spu["id"], dec(detail.get("price"))))
        if len(picked) >= count:
            break
    if len(picked) < count:
        raise SystemExit("上架商品不足 %d 个，请先 ./scripts/dev.sh demo" % count)
    return picked


print("M24 收藏与浏览足迹 e2e 开始 …")
guest_token = guest()
spus = pick_spus(3)
(spu1, price1), (spu2, price2), (spu3, price3) = spus
print(f"选用商品：{spu1} / {spu2} / {spu3}")

# ---------- 1. 权限：仅 MEMBER ----------
st, r = call("POST", f"/api/favorites/{spu1}", None, guest_token)
check("游客无法收藏", code(r) not in (0, None), str(r)[:140])
st, r = call("GET", f"/api/favorites/status?spuId={spu1}", None, guest_token)
check("游客无法查收藏状态", code(r) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/favorites", None, guest_token)
check("游客无法看收藏列表", code(r) not in (0, None), str(r)[:140])
st, r = call("POST", f"/api/footprints/{spu1}", None, guest_token)
check("游客无法上报足迹", code(r) not in (0, None), str(r)[:140])
st, r = call("GET", "/api/footprints", None, guest_token)
check("游客无法看足迹列表", code(r) not in (0, None), str(r)[:140])
st, r = call("DELETE", "/api/footprints", None, guest_token)
check("游客无法清空足迹", code(r) not in (0, None), str(r)[:140])

# ---------- 2. 收藏 ----------
a = member("收藏A")
b = member("收藏B")
A, B = a.get("accessToken"), b.get("accessToken")
A_ID = (a.get("member") or {}).get("id")
check("注册会员 A/B 成功", bool(A) and bool(B))

st, r = call("POST", f"/api/favorites/{spu1}", None, A)
check("会员收藏成功", code(r) == 0 and (data(r) or {}).get("favorited") is True, str(r)[:160])
check("收藏计数为 1", (data(r) or {}).get("favoriteCount") == 1, str(data(r))[:120])

st, r = call("POST", f"/api/favorites/{spu1}", None, A)
check("重复收藏幂等不报错", code(r) == 0 and (data(r) or {}).get("favoriteCount") == 1, str(r)[:160])

st, r = call("GET", f"/api/favorites/status?spuId={spu1}", None, A)
check("状态接口返回已收藏", code(r) == 0 and (data(r) or {}).get("favorited") is True, str(r)[:160])

st, r = call("POST", f"/api/favorites/{spu2}", None, A)
check("收藏第二个商品计数为 2", code(r) == 0 and (data(r) or {}).get("favoriteCount") == 2, str(r)[:160])

st, r = call("GET", "/api/favorites?pageNo=1&pageSize=10", None, A)
fav = data(r) or {}
rows = fav.get("records") or []
check("收藏列表 total=2", fav.get("total") == 2, str(fav)[:140])
check("收藏列表按收藏时间倒序", len(rows) == 2 and rows[0]["spuId"] == spu2, str(rows)[:160])
check("收藏列表价 = 最低 SKU 价", dec(rows[0].get("price")) == price2, f"{rows[0].get('price')} vs {price2}")
check("收藏列表带 onSale", rows[0].get("onSale") is True, str(rows[0])[:120])

st, r = call("POST", "/api/favorites/99999999", None, A)
check("收藏不存在的商品被拒", code(r) not in (0, None), str(r)[:140])

st, r = call("DELETE", f"/api/favorites/{spu1}", None, A)
check("取消收藏成功", code(r) == 0 and (data(r) or {}).get("favorited") is False, str(r)[:160])
check("取消后计数为 1", (data(r) or {}).get("favoriteCount") == 1, str(data(r))[:120])

st, r = call("DELETE", f"/api/favorites/{spu1}", None, A)
check("重复取消不报错", code(r) == 0 and (data(r) or {}).get("favoriteCount") == 1, str(r)[:160])

st, r = call("GET", "/api/favorites", None, A)
check("取消后列表 total=1", (data(r) or {}).get("total") == 1, str(data(r))[:120])

st, r = call("POST", f"/api/favorites/{spu1}", None, A)
check("取消后可重新收藏（唯一键带 deleted）",
      code(r) == 0 and (data(r) or {}).get("favorited") is True and (data(r) or {}).get("favoriteCount") == 2,
      str(r)[:160])

st, r = call("GET", "/api/favorites", None, B)
check("会员之间收藏互相隔离", (data(r) or {}).get("total") == 0, str(data(r))[:120])

# ---------- 3. 足迹 ----------
st, r = call("POST", f"/api/footprints/{spu1}", None, A)
check("足迹上报 recorded=true", code(r) == 0 and (data(r) or {}).get("recorded") is True, str(r)[:160])
call("POST", f"/api/footprints/{spu1}", None, A)
st, r = call("POST", f"/api/footprints/{spu2}", None, A)
check("第二个商品足迹上报成功", code(r) == 0 and (data(r) or {}).get("recorded") is True, str(r)[:160])

st, r = call("GET", "/api/footprints?pageNo=1&pageSize=10", None, A)
fp = data(r) or {}
frows = fp.get("records") or []
check("足迹 total=2", fp.get("total") == 2, str(fp)[:140])
check("足迹按最近浏览倒序", frows and frows[0]["spuId"] == spu2, str(frows)[:160])
spu1_row = next((x for x in frows if x["spuId"] == spu1), None)
check("重复浏览累加 viewCount=2", bool(spu1_row) and spu1_row.get("viewCount") == 2, str(spu1_row)[:140])
check("足迹列表价 = 最低 SKU 价", dec(spu1_row.get("price")) == price1, f"{spu1_row.get('price')} vs {price1}")
check("足迹列表带 onSale", spu1_row.get("onSale") is True, str(spu1_row)[:120])

st, r = call("GET", "/api/footprints", None, B)
check("会员之间足迹互相隔离", (data(r) or {}).get("total") == 0, str(data(r))[:120])

st, r = call("POST", "/api/footprints/99999999", None, A)
check("不存在商品 recorded=false 不报错",
      code(r) == 0 and (data(r) or {}).get("recorded") is False, str(r)[:160])

# 下架不记录 + 已记录的保留置灰
off_row = db_query(f"UPDATE yichen_mall.pms_spu SET status=0 WHERE id={spu3}; SELECT 1;")
st, r = call("POST", f"/api/footprints/{spu3}", None, A)
check("下架商品不记录足迹", code(r) == 0 and (data(r) or {}).get("recorded") is False, str(r)[:160])

st, r = call("POST", f"/api/favorites/{spu3}", None, A)
fav3 = data(r) or {}
check("下架商品仍可收藏", code(r) == 0 and fav3.get("favorited") is True, str(r)[:160])
st, r = call("GET", "/api/favorites?pageNo=1&pageSize=10", None, A)
off_item = next((x for x in (data(r) or {}).get("records") or [] if x["spuId"] == spu3), None)
check("收藏列表保留下架商品并标记 onSale=false",
      bool(off_item) and off_item.get("onSale") is False and off_item.get("status") == 0, str(off_item)[:160])
db_query(f"UPDATE yichen_mall.pms_spu SET status=1 WHERE id={spu3};")

# ---------- 4. 清空 ----------
st, r = call("DELETE", "/api/footprints", None, A)
check("清空足迹返回条数", code(r) == 0 and (data(r) or {}).get("cleared") == 2, str(r)[:160])
st, r = call("GET", "/api/footprints", None, A)
check("清空后足迹为空", (data(r) or {}).get("total") == 0, str(data(r))[:120])
st, r = call("GET", "/api/favorites", None, A)
check("清空足迹不影响收藏", (data(r) or {}).get("total") == 3, str(data(r))[:120])

# ---------- 5. 写时裁剪 200 条 ----------
c = member("裁剪C")
C, C_ID = c.get("accessToken"), (c.get("member") or {}).get("id")
check("注册会员 C 成功", bool(C) and bool(C_ID))
if db_query("SELECT 1;") is not None:
    db_query("INSERT INTO yichen_mall.pms_spu (name,category_id,status,tenant_id) VALUES "
             + ",".join(["('裁剪E2E',1,0,0)"] * 205) + "; SELECT 1;")
    db_query(f"INSERT INTO yichen_mall.pms_footprint (user_id,spu_id,viewed_at,view_count,tenant_id,deleted) "
             f"SELECT {C_ID}, id, DATE_SUB(NOW(), INTERVAL id MINUTE), 1, 0, 0 "
             f"FROM yichen_mall.pms_spu WHERE name='裁剪E2E' LIMIT 205; SELECT 1;")
    before = db_query(f"SELECT COUNT(1) FROM yichen_mall.pms_footprint WHERE user_id={C_ID} AND deleted=0;")
    check("SQL 直插 205 条足迹生效", before == "205", str(before))
    st, r = call("POST", f"/api/footprints/{spu1}", None, C)
    check("上报一次触发写时裁剪", code(r) == 0 and (data(r) or {}).get("recorded") is True, str(r)[:160])
    after = db_query(f"SELECT COUNT(1) FROM yichen_mall.pms_footprint WHERE user_id={C_ID} AND deleted=0;")
    check("库里有效足迹裁到 200 条", after == "200", str(after))
    st, r = call("GET", "/api/footprints?pageNo=1&pageSize=5", None, C)
    crop = data(r) or {}
    check("裁剪后接口 total=200", crop.get("total") == 200, str(crop)[:140])
    check("最新上报的留在首位", (crop.get("records") or [{}])[0].get("spuId") == spu1,
          str((crop.get("records") or [{}])[0])[:140])
else:
    print("[SKIP] 未连上 MySQL 容器，跳过 205 条裁剪与查库校验")

# ---------- 5.1 清理：裁剪用例直插的 205 个商品 ----------
# 这 205 个商品是物理直插的（name='裁剪E2E'、category 1、无 SKU），留着会让后面的
# 「商品批量导出/导入」看到一批分类不存在的脏商品，所以跑完必须删干净。
if db_query("SELECT 1;") is not None:
    db_query(f"DELETE FROM yichen_mall.pms_footprint WHERE user_id={C_ID}; SELECT 1;")
    db_query("DELETE FROM yichen_mall.pms_spu WHERE name='裁剪E2E'; SELECT 1;")
    left = db_query("SELECT COUNT(1) FROM yichen_mall.pms_spu WHERE name='裁剪E2E';")
    check("裁剪用例直插的 205 个商品已清理", left == "0", str(left))

# ---------- 6. 数据侧 ----------
if db_query("SELECT 1;") is not None:
    row = db_query(f"SELECT COUNT(1) FROM yichen_mall.pms_favorite "
                   f"WHERE user_id={A_ID} AND deleted=0;")
    check("库里有效收藏 3 条（含重新收藏）", row == "3", str(row))
    row = db_query(f"SELECT deleted FROM yichen_mall.pms_favorite WHERE user_id={A_ID} AND spu_id={spu1};")
    check("取消过的收藏行已逻辑删除", "1" in (row or "").split("\n"), str(row))
    row = db_query(f"SELECT view_count FROM yichen_mall.pms_footprint "
                   f"WHERE user_id={A_ID} AND spu_id={spu1} AND deleted=1;")
    check("清空后足迹行逻辑删除但保留次数", row == "2", str(row))
else:
    print("[SKIP] 未连上 MySQL 容器，跳过查库校验")

total = len(RESULTS)
passed = sum(RESULTS)
print()
print(f"结果：{passed}/{total} 通过")
if passed != total:
    print("存在失败用例 ❌")
    sys.exit(1)
print("M24 收藏与浏览足迹全链路通过 ✅")
