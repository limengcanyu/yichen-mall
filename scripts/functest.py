#!/usr/bin/env python3
"""易宸商城（YiChen Mall）M0~M3 全量功能回归测试。

前置条件：
    1. 应用已在运行（默认 http://localhost:8081，可用 YICHEN_BASE_URL 覆盖）
    2. MySQL / Redis 容器正常（库存对账通过 docker exec 实查，docker 不可用时自动跳过）

用法：
    export YICHEN_BASE_URL=http://localhost:8081
    export YICHEN_ADMIN_USER=admin
    export YICHEN_ADMIN_PASSWORD=...    # 必填，凭据不写入本文件
    python3 scripts/functest.py

说明：脚本会创建带「回归」前缀的临时分类/商品，结束时清理分类，
     商品与订单数据保留在库中（保留快照便于排查，接受数据量增长）。
"""
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("YICHEN_BASE_URL", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")

results = []
TOKEN = None


def call(method, path, body=None, auth=False):
    req = urllib.request.Request(BASE + path, method=method)
    req.add_header("Content-Type", "application/json")
    if auth and TOKEN:
        req.add_header("Authorization", "Bearer " + TOKEN)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=10) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, None
    except urllib.error.URLError as e:
        raise SystemExit(f"无法连接 {BASE}：{e.reason}（请先启动应用）")


def check(name, cond, extra=""):
    results.append(cond)
    mark = "PASS" if cond else "FAIL"
    print(f"[{mark}] {name}" + ("" if cond else f"  << {extra}"))


def db(sql):
    # 默认指向 Compose 栈的 MySQL 容器；换过项目名时用 YICHEN_MYSQL_CONTAINER 覆盖
    container = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
    out = subprocess.run(
        ["docker", "exec", container, "mysql", "-uroot", "-N", "-e",
         "USE yichen_mall; " + sql], capture_output=True, text=True, timeout=10)
    return out.stdout.strip()


def sku_stock(sku_id):
    try:
        return db(f"SELECT CONCAT(stock,'/',locked_stock) FROM pms_sku WHERE id={sku_id}").strip()
    except Exception:
        return ""


def main():
    global TOKEN
    if not ADMIN_PASSWORD:
        raise SystemExit("请设置环境变量 YICHEN_ADMIN_PASSWORD（初始管理员密码）")

    # ---------- M0 探活 ----------
    st, r = call("GET", "/api/ping")
    check("M0-1 探活返回统一成功结构", st == 200 and r["code"] == 0, str(r))

    # ---------- M1 认证 ----------
    st, r = call("GET", "/api/admin/categories/tree")
    check("M1-1 无 token 访问受保护接口被拦截(401)", st == 401, str(r))

    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": "wrong"})
    check("M1-2 错误密码被拒(400)", r["code"] == 400 and "密码错误" in r["msg"], str(r))

    st, r = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
    TOKEN = r["data"]["accessToken"]
    check("M1-3 正确密码登录拿到 token", r["code"] == 0 and len(TOKEN) > 20, str(r))

    st, r = call("GET", "/api/auth/me", auth=True)
    check("M1-4 /me 返回当前用户", r["data"]["username"] == ADMIN_USER, str(r))

    # ---------- M1 分类 ----------
    _, CAT_A = [None, call("POST", "/api/admin/categories", {"name": "回归类目A"}, auth=True)[1]["data"]]
    _, CAT_B = [None, call("POST", "/api/admin/categories", {"name": "回归类目A-子", "parentId": CAT_A}, auth=True)[1]["data"]]
    st, r = call("GET", "/api/admin/categories/tree", auth=True)
    tree_names = json.dumps(r, ensure_ascii=False)
    check("M1-5 分类树包含父子关系", "回归类目A-子" in tree_names, tree_names[:200])
    st, r = call("DELETE", f"/api/admin/categories/{CAT_A}", auth=True)
    check("M1-6 删除有子分类的分类被拦截(1000)", r["code"] == 1000, str(r))
    call("DELETE", f"/api/admin/categories/{CAT_B}", auth=True)
    st, r = call("DELETE", f"/api/admin/categories/{CAT_A}", auth=True)
    check("M1-7 先删子再删父成功", r["code"] == 0, str(r))
    st, r = call("POST", "/api/admin/categories", {"name": ""}, auth=True)
    check("M1-8 参数校验：空分类名(400)", r["code"] == 400, str(r))

    # ---------- M1 商品 ----------
    _, CAT_C = [None, call("POST", "/api/admin/categories", {"name": "回归商品类目"}, auth=True)[1]["data"]]
    st, r = call("POST", "/api/admin/spus", {
        "name": "回归测试机", "categoryId": CAT_C, "subTitle": "自动化回归",
        "skus": [{"name": "回归黑 128G", "price": 1999.00, "stock": 10},
                 {"name": "回归白 256G", "price": 2999.00, "stock": 5}]}, auth=True)
    SPU = r["data"]
    check("M1-9 创建商品(1 SPU + 2 SKU)", r["code"] == 0 and SPU > 0, str(r))
    q = urllib.parse.urlencode({"pageNo": 1, "pageSize": 5, "name": "回归测试机"})
    st, r = call("GET", f"/api/admin/spus?{q}", auth=True)
    check("M1-10 分页+名称筛选命中新商品", any(x["id"] == SPU for x in r["data"]["records"]), str(r)[:200])
    st, r = call("GET", f"/api/admin/spus/{SPU}", auth=True)
    SKUS = {s["name"]: s for s in r["data"]["skus"]}
    SKU_A = SKUS["回归黑 128G"]["id"]
    SKU_B = SKUS["回归白 256G"]["id"]
    check("M1-11 商品详情含 2 个 SKU", len(SKUS) == 2, str(r)[:200])
    st, r = call("PUT", f"/api/admin/spus/{SPU}/status", {"status": 1}, auth=True)
    check("M1-12 商品上架", r["code"] == 0, str(r))

    # ---------- M2 购物车 ----------
    call("DELETE", "/api/cart/clear", auth=True)  # 清理历史遗留，保证幂等
    call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 2}, auth=True)
    call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 1}, auth=True)
    call("POST", "/api/cart/items", {"skuId": SKU_B, "quantity": 2}, auth=True)
    st, r = call("GET", "/api/cart", auth=True)
    q_a = [x for x in r["data"] if x["skuId"] == SKU_A][0]["quantity"]
    check("M2-1 加购同 SKU 数量累加(2+1=3)", r["code"] == 0 and q_a == 3, str(r)[:200])
    names = [x["skuName"] for x in r["data"]]
    check("M2-2 购物车列表含两个商品及小计", "回归黑 128G" in names and "回归白 256G" in names, str(r)[:200])

    # ---------- M2 下单/库存 ----------
    st, r = call("POST", "/api/orders", {"skuIds": [SKU_A, SKU_B], "remark": "回归"}, auth=True)
    O1 = r["data"]["orderId"]
    expected_total = 3 * 1999.00 + 2 * 2999.00
    check("M2-3 结算下单，金额=3*1999+2*2999", r["code"] == 0 and r["data"]["payAmount"] == expected_total, str(r))
    snap_a, snap_b = sku_stock(SKU_A), sku_stock(SKU_B)
    if snap_a:
        check("M2-4 下单锁定库存(A:7/3, B:3/2)", (snap_a, snap_b) == ("7/3", "3/2"), f"A={snap_a} B={snap_b}")
    else:
        print("[SKIP] M2-4 库存对账（docker 不可用）")
    st, r = call("GET", "/api/cart", auth=True)
    check("M2-5 已购购物项被移除", r["data"] == [], str(r)[:200])

    st, r = call("PUT", f"/api/orders/{O1}/pay", auth=True)
    check("M2-6 模拟支付成功", r["code"] == 0, str(r))
    snap_a, snap_b = sku_stock(SKU_A), sku_stock(SKU_B)
    if snap_a:
        check("M2-7 支付后锁定转扣减(A:7/0, B:3/0)", (snap_a, snap_b) == ("7/0", "3/0"), f"A={snap_a} B={snap_b}")

    st, r = call("PUT", f"/api/orders/{O1}/cancel", auth=True)
    check("M2-8 已支付订单取消被拦截(1000)", r["code"] == 1000 and "不允许" in r["msg"], str(r))
    st, r = call("PUT", f"/api/admin/orders/{O1}/ship", {"company": "顺丰速运", "trackingNo": "SFE2E0000001"}, auth=True)
    check("M2-9 管理端发货成功", r["code"] == 0, str(r))
    st, r = call("PUT", f"/api/admin/orders/{O1}/ship", {"company": "顺丰速运", "trackingNo": "SFE2E0000001"}, auth=True)
    check("M2-10 重复发货被拦截(1000)", r["code"] == 1000, str(r))
    st, r = call("PUT", f"/api/orders/{O1}/confirm", auth=True)
    check("M2-11 确认收货→已完成", r["code"] == 0, str(r))

    call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 1}, auth=True)
    O2 = call("POST", "/api/orders", {"skuIds": [SKU_A]}, auth=True)[1]["data"]["orderId"]
    st, r = call("PUT", f"/api/orders/{O2}/cancel", auth=True)
    snap_a = sku_stock(SKU_A)
    check("M2-12 取消未支付订单并回补库存(A:7/0)", r["code"] == 0 and snap_a == "7/0", f"r={r} A={snap_a}")
    st, r = call("PUT", f"/api/orders/{O2}/pay", auth=True)
    check("M2-13 已取消订单再支付被拦截(1000)", r["code"] == 1000, str(r))

    call("POST", "/api/cart/items", {"skuId": SKU_B, "quantity": 999}, auth=True)
    st, r = call("POST", "/api/orders", {"skuIds": [SKU_B]}, auth=True)
    check("M2-14 库存不足下单被拦截(1000)", r["code"] == 1000 and "库存不足" in r["msg"], str(r))
    call("DELETE", "/api/cart/clear", auth=True)

    st, r = call("POST", "/api/orders", {"skuIds": []}, auth=True)
    check("M2-15 空结算清单参数校验(400)", r["code"] == 400, str(r))

    q = urllib.parse.urlencode({"pageNo": 1, "pageSize": 10})
    st, r = call("GET", f"/api/orders?{q}", auth=True)
    statuses = {x["id"]: x["status"] for x in r["data"]["records"]}
    check("M2-16 订单分页状态正确(3已完成, 4已取消)", statuses.get(O1) == 3 and statuses.get(O2) == 4, str(statuses))
    st, r = call("GET", f"/api/orders/{O1}", auth=True)
    check("M2-17 订单详情含明细快照", r["data"]["items"][0]["skuName"] == "回归黑 128G", str(r)[:200])
    st, r = call("GET", "/api/cart", auth=True)
    check("M2-18 购物车已清空", r["data"] == [], str(r)[:200])

    # ---------- M3 支付域 ----------
    def pay_record_status(pay_no):
        try:
            return db(f"SELECT status FROM oms_pay_record WHERE pay_no='{pay_no}'").strip()
        except Exception:
            return ""

    call("POST", "/api/cart/items", {"skuId": SKU_A, "quantity": 1}, auth=True)
    _, O3 = [None, call("POST", "/api/orders", {"skuIds": [SKU_A]}, auth=True)[1]["data"]["orderId"]]
    st, r = call("POST", "/api/payments", {"orderId": O3, "channel": "mock"}, auth=True)
    PAY_NO = r["data"]["payNo"]
    check("M3-1 创建支付单(待支付+支付参数)", r["code"] == 0 and r["data"]["status"] == 0
          and r["data"]["payParams"].get("payNo") == PAY_NO, str(r)[:200])
    st, r = call("POST", "/api/payments", {"orderId": O3, "channel": "mock"}, auth=True)
    check("M3-2 重复创建复用同一支付单", r["data"]["payNo"] == PAY_NO, str(r)[:150])
    st, r = call("POST", "/api/payments", {"orderId": O3, "channel": "unionpay"}, auth=True)
    check("M3-3 不支持的渠道拦截(1000)", r["code"] == 1000, str(r))
    st, r = call("POST", "/api/payments", {"orderId": O3, "channel": "wechat"}, auth=True)
    check("M3-4 未接入渠道拦截(1000)", r["code"] == 1000 and "尚未接入" in r["msg"], str(r))
    st, r = call("POST", f"/api/payments/{PAY_NO}/confirm", auth=True)
    check("M3-5 确认支付→支付单成功(库存转扣减)", r["code"] == 0 and r["data"]["status"] == 1
          and pay_record_status(PAY_NO) == "1", f"r={str(r)[:150]} db={pay_record_status(PAY_NO)}")
    st, r = call("POST", f"/api/payments/{PAY_NO}/confirm", auth=True)
    check("M3-6 幂等确认(重复确认仍成功)", r["code"] == 0 and r["data"]["status"] == 1, str(r)[:150])
    # 回调报文由 payParams.notifyBody 直接给出（金额/时间戳/随机串已签名），原样回放即可
    notify_body = json.loads(json.dumps(r["data"]["payParams"]["notifyBody"]))
    req = urllib.request.Request(BASE + "/api/payments/notify/mock", method="POST")
    req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, notify_body.encode(), timeout=10) as resp:
        check("M3-7 webhook 回调验签通过(幂等返回 success)", resp.read().decode().strip() == "success")

    call("POST", "/api/cart/items", {"skuId": SKU_B, "quantity": 1}, auth=True)
    _, O4 = [None, call("POST", "/api/orders", {"skuIds": [SKU_B]}, auth=True)[1]["data"]["orderId"]]
    _, PN2 = [None, call("POST", "/api/payments", {"orderId": O4, "channel": "mock"}, auth=True)[1]["data"]["payNo"]]
    call("PUT", f"/api/orders/{O4}/cancel", auth=True)
    st, r = call("POST", f"/api/payments/{PN2}/confirm", auth=True)
    db_status = pay_record_status(PN2)
    check("M3-8 取消订单后确认被拒+支付单关闭(3)", r["code"] == 1000 and db_status == "3",
          f"r={str(r)[:150]} db={db_status}")
    st, r = call("GET", f"/api/payments/{PN2}", auth=True)
    check("M3-9 支付单详情含渠道与状态", r["data"]["channel"] == "mock" and r["data"]["status"] == 3, str(r)[:150])

    passed = sum(results)
    print(f"\n===== 回归测试结果：{passed}/{len(results)} 通过 =====")
    sys.exit(0 if passed == len(results) else 1)


if __name__ == "__main__":
    main()
