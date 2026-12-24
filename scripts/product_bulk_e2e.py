#!/usr/bin/env python3
"""M44 商品编码与批量维护回归（第 27 套 e2e，接口层覆盖编码 / 商品批量 CSV / 库存批量 CSV）。

设计意图：M44 的三个子能力都建立在 `spuNo` / `skuNo` 这两个业务编码上，且都走「二进制下载 +
multipart 上传」这条与 `R<T>` 不同的通道。本脚本按真实运营动作串一遍：
导出 → 改表 → 预览 → 导入 → 导出核对，顺带把「整批拒绝」「库存不跟着商品导入走」「编码不能改」
这些容易回归的口径钉住。

覆盖：
  编码      —— 列表/详情下发 spuNo、skuNo；精确筛选；新建自动编码；手填校验；占用自动号段拒绝；创建后不可改
  商品批量  —— 导出列头与 BOM、模板、预览 8 类错误与警告、执行导入（新建/更新）、整批回滚、导出→预览 round-trip
  库存批量  —— 导出列头、模板、预览 6 类错误、SET/DELTA 目标值、执行写盘点流水、有错整批拒绝、还原
  清理      —— 用例商品连同 SKU 与库存流水一起删掉，价格/库存回原值

前置：
    ./scripts/dev.sh start
    export YICHEN_ADMIN_PASSWORD=...          # 平台超管密码（不写入仓库）
可选：
    export YICHEN_API=http://localhost:8081
    export YICHEN_MYSQL_CONTAINER=yichen-mall-mysql-1（清理测试数据用，缺 docker 时跳过）
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("YICHEN_API", "http://localhost:8081")
ADMIN_USER = os.environ.get("YICHEN_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("YICHEN_ADMIN_PASSWORD")
MYSQL_CONTAINER = os.environ.get("YICHEN_MYSQL_CONTAINER", "yichen-mall-mysql-1")
if not ADMIN_PASSWORD:
    sys.exit("请设置环境变量 YICHEN_ADMIN_PASSWORD（平台超管密码）")

RESULTS = []
TAG = f"{int(time.time()) % 1000000:06d}"
# 用例商品统一用 spuNo 前缀打标，收尾按前缀删库
SPU_PREFIX = f"E2E{TAG}"
CATEGORY_ID = 141          # 演示数据「咖啡冲饮」
HEADER = "spuNo,spuName,subTitle,categoryId,mainImage,spuStatus,skuNo,skuName,price,stock,skuStatus"
STOCK_HEADER = "skuNo,mode,value"


def call(method, path, body=None, token=None, raw_response=False):
    # 中文 / 空格参数必须编码，否则 http.client 直接抛 InvalidURL
    url = BASE + urllib.parse.quote(path, safe="/?=&%:+,[]")
    req = urllib.request.Request(url, method=method)
    if body is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(req, data, timeout=30) as r:
            payload = r.read()
            if raw_response:
                return r.status, dict(r.headers), payload
            try:
                return r.status, json.loads(payload)
            except Exception:
                return r.status, {"raw": payload.decode("utf-8", "ignore")[:300]}
    except urllib.error.HTTPError as e:
        payload = e.read()
        try:
            return e.code, json.loads(payload)
        except Exception:
            return e.code, {"raw": payload.decode("utf-8", "ignore")[:300]}


def upload_csv(path, csv_text, token):
    """CSV 走 multipart 上传，返回 (status, json)。"""
    boundary = "----yichenM44Boundary"
    body = b""
    body += f"--{boundary}\r\n".encode()
    body += b'Content-Disposition: form-data; name="file"; filename="m44-e2e.csv"\r\n'
    body += b"Content-Type: text/csv\r\n\r\n" + csv_text.encode("utf-8") + b"\r\n"
    body += f"--{boundary}--\r\n".encode()
    req = urllib.request.Request(BASE + path, method="POST", data=body)
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        payload = e.read()
        try:
            return e.code, json.loads(payload)
        except Exception:
            return e.code, {"raw": payload.decode("utf-8", "ignore")[:300]}


def download(path, token):
    """二进制下载：返回 (status, headers, text)。"""
    st, headers, payload = call("GET", path, token=token, raw_response=True)
    return st, headers, payload.decode("utf-8-sig", "ignore")


def check(name, cond, extra=""):
    RESULTS.append(bool(cond))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + ("" if cond else f"  << {str(extra)[:240]}"))


def data_of(pair):
    st, body = pair
    if st != 200 or not isinstance(body, dict):
        return None
    return body.get("data")


def biz_error(pair):
    """业务错误的 code（HTTP 200/400 都算），无错误返回 None。"""
    st, body = pair
    if isinstance(body, dict) and body.get("code") not in (None, 0):
        return body.get("code"), body.get("msg")
    if st >= 400:
        return st, body
    return None


def mysql(sql):
    try:
        out = subprocess.run(
            ["docker", "exec", MYSQL_CONTAINER, "mysql", "-uroot", "--default-character-set=utf8mb4",
             "yichen_mall", "-N", "-B", "-e", sql],
            capture_output=True, text=True, timeout=30)
        return out.returncode == 0, (out.stdout or out.stderr).strip()
    except Exception as e:  # docker 不可用
        return False, str(e)


# ---------------------------------------------------------------- 准备

st, body = call("POST", "/api/auth/login", {"username": ADMIN_USER, "password": ADMIN_PASSWORD})
ADMIN = (data_of((st, body)) or {}).get("accessToken")
if not ADMIN:
    sys.exit(f"管理员登录失败：{body}")
print(f"[e2e] 已登录平台超管，TAG={TAG}")

st, body = call("GET", "/api/admin/spus?pageNo=1&pageSize=50", token=ADMIN)
PAGE = data_of((st, body)) or {}
RECORDS = PAGE.get("records") or []
check("商品列表可取到演示商品", len(RECORDS) > 0, PAGE)

# 选基准商品不能取列表第一条：列表按最新在前，脚本自己刚建的商品会排最前，别的套还可能留下
# 无 SKU 的直插商品（如收藏足迹套的「裁剪E2E」）。优先直查库拿「演示数据里带 ≥2 规格」的 id
# （库存批量的 SET 与 DELTA 都要有目标），查不到再退到列表里挑 spuNo 以 SP0001 开头的。
FIRST, DETAIL, SKUS = None, {}, []
_ok, _out = mysql(
    "SELECT s.id FROM yichen_mall.pms_spu s JOIN yichen_mall.pms_sku k ON k.spu_id = s.id "
    "WHERE s.tenant_id = 0 AND s.deleted = 0 AND k.deleted = 0 AND s.spu_no LIKE 'SP0001%' "
    "GROUP BY s.id HAVING COUNT(k.id) >= 2 ORDER BY s.id LIMIT 1")
if _ok and _out.strip().isdigit():
    st, body = call("GET", f"/api/admin/spus/{int(_out.strip())}", token=ADMIN)
    detail = data_of((st, body)) or {}
    if detail.get("id"):
        FIRST, DETAIL, SKUS = detail, detail, detail.get("skus") or []
if FIRST is None:
    DEMO_RECORDS = [r for r in RECORDS if (r.get("spuNo") or "").startswith("SP0001")]
    for candidate in DEMO_RECORDS[:8]:
        st, body = call("GET", f"/api/admin/spus/{candidate.get('id')}", token=ADMIN)
        detail = data_of((st, body)) or {}
        if len(detail.get("skus") or []) >= 2:
            FIRST, DETAIL, SKUS = candidate, detail, detail.get("skus") or []
            break
    if FIRST is None and RECORDS:
        # 兜底：演示数据没带编码（SQL 直插、未触发启动补齐）时仍取一个商品，
        # 让后面的断言给出可读失败而不是空指针。
        FIRST = DEMO_RECORDS[0] if DEMO_RECORDS else RECORDS[-1]
        st, body = call("GET", f"/api/admin/spus/{FIRST.get('id')}", token=ADMIN)
        DETAIL = data_of((st, body)) or {}
        SKUS = DETAIL.get("skus") or []
FIRST_NO = (FIRST or {}).get("spuNo") or ""
FIRST_ID = FIRST.get("id")
check("演示数据里能找到带两个规格的商品（库存批量前置）", len(SKUS) >= 2,
      [(s.get("id"), s.get("skuNo")) for s in SKUS])

# ---------------------------------------------------------------- A 商品编码

check("列表下发 spuNo 且形如 SP+6 位（演示数据为 SQL 直插，需重启应用触发启动补齐）",
      bool(FIRST_NO) and FIRST_NO.startswith("SP") and FIRST_NO[2:].isdigit(), FIRST_NO)

check("详情 SKU 下发 skuNo 且以 spuNo- 开头",
      bool(SKUS) and all((s.get("skuNo") or "").startswith(FIRST_NO + "-") for s in SKUS),
      [s.get("skuNo") for s in SKUS])
check("详情 SKU 带 lockedStock/status（内部字段）",
      bool(SKUS) and all("lockedStock" in s and "status" in s for s in SKUS), SKUS[:1])
FIRST_SKU_NO = (SKUS[0].get("skuNo") if SKUS else "") or ""
FIRST_SKU_STOCK = (SKUS[0].get("stock") if SKUS else None)
FIRST_SKU_ID = (SKUS[0].get("id") if SKUS else None)

st, body = call("GET", f"/api/admin/spus?pageNo=1&pageSize=10&spuNo={FIRST_NO.lower()}", token=ADMIN)
HIT = (data_of((st, body)) or {}).get("records") or []
check("编码筛选大小写不敏感、命中唯一", len(HIT) == 1 and HIT[0].get("spuNo") == FIRST_NO, HIT)

st, body = call("GET", "/api/admin/spus?pageNo=1&pageSize=10&spuNo=SP999999", token=ADMIN)
check("不存在的编码筛选返回 0 条",
      ((data_of((st, body)) or {}).get("records") or []) == [], body)

# 新建：自动编码
st, body = call("POST", "/api/admin/spus", {
    "name": f"M44 编码用例 {TAG}",
    "categoryId": CATEGORY_ID,
    "skus": [{"name": "标准款", "price": 19.90, "stock": 6}],
}, token=ADMIN)
AUTO_ID = data_of((st, body))
check("新建商品不填编码可落库", bool(AUTO_ID), body)
st, body = call("GET", f"/api/admin/spus/{AUTO_ID}", token=ADMIN)
AUTO = data_of((st, body)) or {}
AUTO_NO = AUTO.get("spuNo") or ""
AUTO_SKUS = AUTO.get("skus") or []
check("自动编码 = SP+6 位", AUTO_NO.startswith("SP") and AUTO_NO[2:].isdigit(), AUTO_NO)
check("自动规格编码 = {spuNo}-{4 位}",
      bool(AUTO_SKUS) and AUTO_SKUS[0].get("skuNo", "").startswith(AUTO_NO + "-")
      and AUTO_SKUS[0].get("skuNo", "")[len(AUTO_NO) + 1:].isdigit(), AUTO_SKUS)

# 新建：手填编码统一转大写
HAND_NO = f"{SPU_PREFIX}A"
st, body = call("POST", "/api/admin/spus", {
    "spuNo": HAND_NO.lower(),
    "name": f"M44 手填编码 {TAG}",
    "categoryId": CATEGORY_ID,
    "skus": [{"skuNo": f"{HAND_NO.lower()}-0001", "name": "礼盒款", "price": 29.90, "stock": 3}],
}, token=ADMIN)
HAND_ID = data_of((st, body))
check("手填编码（小写入参）可创建", bool(HAND_ID), body)
st, body = call("GET", f"/api/admin/spus/{HAND_ID}", token=ADMIN)
HAND = data_of((st, body)) or {}
check("手填编码保存后转大写", (HAND.get("spuNo") or "") == HAND_NO, HAND.get("spuNo"))
check("手填规格编码也转大写",
      (HAND.get("skus") or [{}])[0].get("skuNo") == f"{HAND_NO}-0001", (HAND.get("skus") or [{}])[0])

# 新建：占用自动号段被拒（SP+数字）
err = biz_error(call("POST", "/api/admin/spus", {
    "spuNo": "SP001", "name": f"M44 占号段 {TAG}", "categoryId": CATEGORY_ID,
    "skus": [{"name": "标准款", "price": 9.90, "stock": 1}],
}, token=ADMIN))
check("手填 SP+数字 占用自动号段被拒", err is not None and "自动号段" in str(err[1]), err)

# 新建：格式非法被拒
err = biz_error(call("POST", "/api/admin/spus", {
    "spuNo": "-bad", "name": f"M44 非法编码 {TAG}", "categoryId": CATEGORY_ID,
    "skus": [{"name": "标准款", "price": 9.90, "stock": 1}],
}, token=ADMIN))
check("手填编码首字符非法被拒", err is not None, err)

# 新建：SKU 编码前缀不符被拒
err = biz_error(call("POST", "/api/admin/spus", {
    "spuNo": f"{SPU_PREFIX}B", "name": f"M44 前缀不符 {TAG}", "categoryId": CATEGORY_ID,
    "skus": [{"skuNo": "OTHER-0001", "name": "标准款", "price": 9.90, "stock": 1}],
}, token=ADMIN))
check("SKU 编码必须以 spuNo- 开头", err is not None and "必须以" in str(err[1]), err)

# 编辑：不能改码
st, body = call("PUT", f"/api/admin/spus/{HAND_ID}", {
    "name": f"M44 手填编码改名 {TAG}", "categoryId": CATEGORY_ID,
    "skus": [{"id": (HAND.get("skus") or [{}])[0].get("id"),
              "skuNo": f"{SPU_PREFIX}Z-9999", "name": "礼盒款（新）", "price": 31.90}],
}, token=ADMIN)
check("编辑商品成功", data_of((st, body)) is not None or (st == 200 and (body or {}).get("code") == 0), body)
st, body = call("GET", f"/api/admin/spus/{HAND_ID}", token=ADMIN)
AFTER_EDIT = data_of((st, body)) or {}
check("编辑不改已有规格编码（skuNo 只对新增行生效）",
      (AFTER_EDIT.get("skus") or [{}])[0].get("skuNo") == f"{HAND_NO}-0001",
      (AFTER_EDIT.get("skus") or [{}])[0])

# ---------------------------------------------------------------- B 商品批量

st, headers, text = download("/api/admin/spus/export", ADMIN)
lines = [ln for ln in text.splitlines() if ln.strip()]
check("商品导出 HTTP 200 且 Content-Type 为 text/csv",
      st == 200 and "text/csv" in (headers.get("Content-Type") or ""), (st, headers.get("Content-Type")))
check("商品导出表头为固定 11 列", lines and lines[0] == HEADER, lines[:1])
check("商品导出按一行一个规格（行数 ≥ 商品数）", len(lines) >= len(RECORDS), (len(lines), len(RECORDS)))
check("商品导出带 UTF-8 BOM",
      call("GET", "/api/admin/spus/export", token=ADMIN, raw_response=True)[2][:3] == b"\xef\xbb\xbf", "")

st, headers, text = download(f"/api/admin/spus/export?categoryId={CATEGORY_ID}", ADMIN)
cat_rows = [ln for ln in text.splitlines()[1:] if ln.strip()]
check("商品导出按 categoryId 过滤（首行都属该类）",
      bool(cat_rows) and all(f",{CATEGORY_ID}," in ln for ln in cat_rows if ln.split(",")[0].strip()),
      cat_rows[:2])

st, headers, tpl = download("/api/admin/spus/import-template", ADMIN)
tpl_lines = [ln for ln in tpl.splitlines() if ln.strip()]
check("商品模板表头与导出一致", tpl_lines and tpl_lines[0] == HEADER, tpl_lines[:1])
check("商品模板带示例数据行", len(tpl_lines) >= 2, len(tpl_lines))
check("商品模板文件名固定", "spu-import-template.csv" in (headers.get("Content-Disposition") or ""),
      headers.get("Content-Disposition"))

GOOD_CSV = "\r\n".join([
    HEADER,
    f",M44 批量新建 {TAG},批量回归,{CATEGORY_ID},,1,,标准款,66.00,12,1",
    f",,,,,,,礼盒款,88.00,5,1",
]) + "\r\n"

st, body = upload_csv("/api/admin/spus/import/preview", GOOD_CSV, ADMIN)
REPORT = data_of((st, body)) or {}
check("商品预览：合法文件 0 错误", (REPORT.get("invalid") or 0) == 0 and not REPORT.get("errors"), REPORT)
check("商品预览：1 个新建商品 / 2 个新建规格",
      REPORT.get("willCreateSpus") == 1 and REPORT.get("willCreateSkus") == 2, REPORT)

BAD_CAT = "\r\n".join([HEADER,
                       f",M44 坏分类 {TAG},,99999,,1,,标准款,10.00,1,1"]) + "\r\n"
st, body = upload_csv("/api/admin/spus/import/preview", BAD_CAT, ADMIN)
REPORT = data_of((st, body)) or {}
check("商品预览：分类不存在报错且标行号",
      (REPORT.get("invalid") or 0) == 1
      and any(e.get("line") == 2 and "分类" in (e.get("message") or "") for e in REPORT.get("errors") or []),
      REPORT)
check("商品预览：组内有错则不计入将新建", (REPORT.get("willCreateSpus") or 0) == 0, REPORT)

BAD_PRICE = "\r\n".join([HEADER,
                         f",M44 坏价格 {TAG},,{CATEGORY_ID},,1,,标准款,0,1,1"]) + "\r\n"
st, body = upload_csv("/api/admin/spus/import/preview", BAD_PRICE, ADMIN)
check("商品预览：价格不大于 0 报错",
      any("价格" in (e.get("message") or "") for e in (data_of((st, body)) or {}).get("errors") or []), body)

DUP_NO = "\r\n".join([HEADER,
                      f"{SPU_PREFIX}F,M44 重复编码 {TAG},,{CATEGORY_ID},,1,,标准款,10.00,1,1",
                      f"{SPU_PREFIX}F,M44 重复编码 {TAG},,{CATEGORY_ID},,1,,礼盒款,20.00,1,1"]) + "\r\n"
st, body = upload_csv("/api/admin/spus/import/preview", DUP_NO, ADMIN)
check("商品预览：同文件 spuNo 重复（非续行）报错",
      any("重复" in (e.get("message") or "") for e in (data_of((st, body)) or {}).get("errors") or []), body)

NO_HEADER = "\r\n".join(["spuNo,spuName,categoryId",
                         f"{SPU_PREFIX}G,M44 缺表头 {TAG},{CATEGORY_ID}"]) + "\r\n"
err = biz_error(upload_csv("/api/admin/spus/import/preview", NO_HEADER, ADMIN))
check("商品预览：表头缺列直接业务错误", err is not None and "缺少必需列" in str(err[1]), err)

NEW_WITH_SKU_NO = "\r\n".join([
    HEADER,
    f",M44 新建填规格码 {TAG},,{CATEGORY_ID},,1,M44H-0001,标准款,10.00,1,1",
]) + "\r\n"
st, body = upload_csv("/api/admin/spus/import/preview", NEW_WITH_SKU_NO, ADMIN)
check("商品预览：新建商品禁填 skuNo",
      any("不能指定规格编码" in (e.get("message") or "")
          for e in (data_of((st, body)) or {}).get("errors") or []), body)

EXISTING_CSV = "\r\n".join([
    HEADER,
    f"{FIRST_NO},{DETAIL.get('name')},,{DETAIL.get('categoryId')},,{DETAIL.get('status')},"
    f"{FIRST_SKU_NO},{SKUS[0].get('name') if SKUS else ''},{SKUS[0].get('price') if SKUS else 1},"
    f"{int(FIRST_SKU_STOCK or 0) + 100},1",
]) + "\r\n"
st, body = upload_csv("/api/admin/spus/import/preview", EXISTING_CSV, ADMIN)
REPORT = data_of((st, body)) or {}
check("商品预览：已有规格的库存只给警告",
      (REPORT.get("invalid") or 0) == 0 and len(REPORT.get("warnings") or []) >= 1, REPORT)
check("商品预览：已有商品计入将更新",
      REPORT.get("willUpdateSpus") == 1 and REPORT.get("willUpdateSkus") == 1, REPORT)

# 导出→预览 round-trip：只导出一个演示商品（按 spuNo）。不拿全库导出做 round-trip——
# 别的套可能留下无 SKU / 分类已失效的直插商品，它们会让 round-trip 无辜变红。
st, headers, full_csv = download(f"/api/admin/spus/export?spuNo={FIRST_NO}", ADMIN)
st, body = upload_csv("/api/admin/spus/import/preview", full_csv, ADMIN)
RT = data_of((st, body)) or {}
check("导出再预览 round-trip 无错误", (RT.get("invalid") or 0) == 0 and not RT.get("errors"), RT)
check("导出再预览：全部商品都识别为已有（不新建）", (RT.get("willCreateSpus") or 0) == 0, RT)

# 执行导入（新建 1 商品 2 规格）
st, body = upload_csv("/api/admin/spus/import", GOOD_CSV, ADMIN)
RESULT = data_of((st, body)) or {}
check("商品导入：新建 1 商品 2 规格",
      RESULT.get("createdSpus") == 1 and RESULT.get("createdSkus") == 2, RESULT)
st, body = call("GET", f"/api/admin/spus?pageNo=1&pageSize=10&name=M44 批量新建 {TAG}", token=ADMIN)
NEW_SPU = ((data_of((st, body)) or {}).get("records") or [{}])[0]
NEW_ID = NEW_SPU.get("id")
check("商品导入：新建商品可用自动编码查到",
      (NEW_SPU.get("spuNo") or "").startswith("SP") and NEW_SPU.get("name") == f"M44 批量新建 {TAG}", NEW_SPU)
st, body = call("GET", f"/api/admin/spus/{NEW_ID}", token=ADMIN)
NEW_DETAIL = data_of((st, body)) or {}
check("商品导入：新商品 2 个规格、价格与库存按表落库",
      len(NEW_DETAIL.get("skus") or []) == 2
      and sorted(float(s.get("price")) for s in NEW_DETAIL.get("skus") or []) == [66.0, 88.0]
      and sorted(int(s.get("stock")) for s in NEW_DETAIL.get("skus") or []) == [5, 12], NEW_DETAIL.get("skus"))

# 执行导入（更新已有商品价格，库存忽略）
UPDATE_CSV = "\r\n".join([
    HEADER,
    f"{FIRST_NO},M44 改名核对 {TAG},,{DETAIL.get('categoryId')},,{DETAIL.get('status')},"
    f"{FIRST_SKU_NO},{SKUS[0].get('name') if SKUS else ''},{float(SKUS[0].get('price') if SKUS else 1) + 1:.2f},"
    f"{int(FIRST_SKU_STOCK or 0) + 100},1",
]) + "\r\n"
st, body = upload_csv("/api/admin/spus/import", UPDATE_CSV, ADMIN)
RESULT = data_of((st, body)) or {}
check("商品导入：更新 1 商品 1 规格", RESULT.get("updatedSpus") == 1 and RESULT.get("updatedSkus") == 1, RESULT)
check("商品导入：已有 SKU 库存单元格被跳过并计数",
      (RESULT.get("skippedStockCells") or 0) >= 1, RESULT)
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
UPDATED = data_of((st, body)) or {}
UPDATED_SKU = (UPDATED.get("skus") or [{}])[0]
check("商品导入：价格已更新", abs(float(UPDATED_SKU.get("price")) - (float(SKUS[0].get("price")) + 1)) < 0.001,
      UPDATED_SKU.get("price"))
check("商品导入：库存没跟着变", int(UPDATED_SKU.get("stock") or -1) == int(FIRST_SKU_STOCK or 0),
      UPDATED_SKU.get("stock"))

# 整批回滚：文件里夹一条坏行
st, body = call("GET", "/api/admin/spus?pageNo=1&pageSize=1", token=ADMIN)
BEFORE_TOTAL = (data_of((st, body)) or {}).get("total")
ROLLBACK_CSV = GOOD_CSV + f",M44 回滚坏行 {TAG},,99999,,1,,标准款,10.00,1,1\r\n"
err = biz_error(upload_csv("/api/admin/spus/import", ROLLBACK_CSV, ADMIN))
check("商品导入：有坏行整批拒绝", err is not None, err)
st, body = call("GET", "/api/admin/spus?pageNo=1&pageSize=1", token=ADMIN)
check("商品导入：整批拒绝后商品总数不变",
      (data_of((st, body)) or {}).get("total") == BEFORE_TOTAL,
      ((data_of((st, body)) or {}).get("total"), BEFORE_TOTAL))

# ---------------------------------------------------------------- C 库存批量

st, headers, text = download("/api/admin/skus/export", ADMIN)
sku_lines = [ln for ln in text.splitlines() if ln.strip()]
check("库存导出表头为固定 8 列",
      sku_lines and sku_lines[0] == "skuNo,spuNo,spuName,skuName,price,stock,lockedStock,status", sku_lines[:1])
check("库存导出行数与商品规格数一致（含用例商品）", len(sku_lines) - 1 >= len(RECORDS), len(sku_lines))

st, headers, text = download(f"/api/admin/skus/export?spuId={FIRST_ID}", ADMIN)
only_first = [ln for ln in text.splitlines()[1:] if ln.strip()]
check("库存导出按 spuId 过滤", only_first and all(ln.startswith(FIRST_NO + "-") for ln in only_first), only_first[:2])

st, headers, text = download(f"/api/admin/skus/export?keyword={FIRST_SKU_NO}", ADMIN)
kw_rows = [ln for ln in text.splitlines()[1:] if ln.strip()]
check("库存导出按 keyword（规格编码）过滤", len(kw_rows) == 1 and kw_rows[0].startswith(FIRST_SKU_NO), kw_rows)

st, headers, tpl = download("/api/admin/skus/stock/import-template", ADMIN)
tpl_lines = [ln for ln in tpl.splitlines() if ln.strip()]
check("库存模板表头为 skuNo,mode,value", tpl_lines and tpl_lines[0] == STOCK_HEADER, tpl_lines[:1])
check("库存模板文件名固定",
      "sku-stock-import-template.csv" in (headers.get("Content-Disposition") or ""),
      headers.get("Content-Disposition"))

BASE_STOCK = int(FIRST_SKU_STOCK or 0)
# 第二行用同商品的另一个真实规格（演示商品 100 有 1000/1001 两个规格）
SECOND_SKU = next((s for s in SKUS if s.get("skuNo") != FIRST_SKU_NO), {})
SECOND_SKU_NO = SECOND_SKU.get("skuNo") or ""
SECOND_STOCK = int(SECOND_SKU.get("stock") or 0)
PREVIEW_CSV = "\r\n".join([STOCK_HEADER,
                           f"{FIRST_SKU_NO},DELTA,20",
                           f"{SECOND_SKU_NO},SET,35"]) + "\r\n"

st, body = upload_csv("/api/admin/skus/stock/import/preview", PREVIEW_CSV, ADMIN)
SREPORT = data_of((st, body)) or {}
SROWS = SREPORT.get("rows") or []
check("库存预览：2 行全部可执行", SREPORT.get("total") == 2 and SREPORT.get("invalid") == 0, SREPORT)
check("库存预览：DELTA 目标 = 当前 + 增量",
      bool(SROWS) and SROWS[0].get("stockBefore") == BASE_STOCK
      and SROWS[0].get("stockAfter") == BASE_STOCK + 20, SROWS[:1])
check("库存预览：SET 目标 = 填的值",
      len(SROWS) > 1 and SROWS[1].get("stockAfter") == 35, SROWS[1:2])

BAD_ROWS = "\r\n".join([STOCK_HEADER,
                        "SP999999-9999,DELTA,5",
                        f"{FIRST_SKU_NO},PLUS,3",
                        "bad,DELTA,abc"]) + "\r\n"
st, body = upload_csv("/api/admin/skus/stock/import/preview", BAD_ROWS, ADMIN)
SBAD = data_of((st, body)) or {}
msgs = [(r.get("line"), r.get("message") or "") for r in SBAD.get("rows") or []]
check("库存预览：不存在的规格编码无效",
      any("不存在" in m for _, m in msgs), msgs)
check("库存预览：mode 非法无效", any("SET 或 DELTA" in m for _, m in msgs), msgs)
check("库存预览：无效行不给目标值",
      all(r.get("stockAfter") is None for r in SBAD.get("rows") or [] if not r.get("valid")), SBAD.get("rows"))

DUP_STOCK = "\r\n".join([STOCK_HEADER,
                         f"{FIRST_SKU_NO},DELTA,1",
                         f"{FIRST_SKU_NO},SET,2"]) + "\r\n"
st, body = upload_csv("/api/admin/skus/stock/import/preview", DUP_STOCK, ADMIN)
check("库存预览：同文件 skuNo 重复报错",
      any("重复" in (r.get("message") or "") for r in (data_of((st, body)) or {}).get("rows") or []), body)

NEG_STOCK = "\r\n".join([STOCK_HEADER, f"{FIRST_SKU_NO},DELTA,-{BASE_STOCK + 1}"]) + "\r\n"
st, body = upload_csv("/api/admin/skus/stock/import/preview", NEG_STOCK, ADMIN)
check("库存预览：DELTA 结果为负无效",
      any("库存不足" in (r.get("message") or "")
          for r in (data_of((st, body)) or {}).get("rows") or []), body)

err = biz_error(upload_csv("/api/admin/skus/stock/import/preview", "skuNo,mode\n%s,DELTA,1\r\n" % FIRST_SKU_NO, ADMIN))
check("库存预览：表头缺列直接业务错误", err is not None and "缺少必需列" in str(err[1]), err)

# 执行：有无效行整批拒绝，库存不变
err = biz_error(upload_csv("/api/admin/skus/stock/import", DUP_STOCK, ADMIN))
check("库存导入：有错行整批拒绝", err is not None, err)
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
check("库存导入：整批拒绝后库存不变",
      int((((data_of((st, body)) or {}).get("skus") or [{}])[0]).get("stock") or -1) == BASE_STOCK, body)

# 执行：2 行
st, body = upload_csv("/api/admin/skus/stock/import", PREVIEW_CSV, ADMIN)
SRESULT = data_of((st, body)) or {}
check("库存导入：调整 2 个规格", SRESULT.get("adjusted") == 2, SRESULT)
check("库存导入：净变化 = (+20) + (35 − 原值)",
      SRESULT.get("netChange") == 20 + 35 - SECOND_STOCK, SRESULT)
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
AFTER_STOCK = {s.get("skuNo"): int(s.get("stock") or 0)
               for s in ((data_of((st, body)) or {}).get("skus") or [])}
check("库存导入：DELTA 行库存已加",
      AFTER_STOCK.get(FIRST_SKU_NO) == BASE_STOCK + 20, AFTER_STOCK)
check("库存导入：SET 行库存已覆盖", AFTER_STOCK.get(SECOND_SKU_NO) == 35, AFTER_STOCK)

st, body = call("GET", f"/api/admin/stock-logs?skuId={FIRST_SKU_ID}&pageNo=1&pageSize=5&changeType=4",
                token=ADMIN)
LOGS = (data_of((st, body)) or {}).get("records") or []
check("库存导入：写入盘点流水（type=4 且数量为 +20）",
      bool(LOGS) and LOGS[0].get("changeQty") == 20 and LOGS[0].get("stockAfter") == BASE_STOCK + 20,
      LOGS[:1])

# 还原
RESTORE_CSV = "\r\n".join([STOCK_HEADER,
                           f"{FIRST_SKU_NO},SET,{BASE_STOCK}",
                           f"{SECOND_SKU_NO},SET,{SECOND_STOCK}"]) + "\r\n"
st, body = upload_csv("/api/admin/skus/stock/import", RESTORE_CSV, ADMIN)
SRESULT = data_of((st, body)) or {}
check("库存导入：还原两行成功", SRESULT.get("adjusted") == 2, SRESULT)
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
RESTORED = {s.get("skuNo"): int(s.get("stock") or 0)
            for s in ((data_of((st, body)) or {}).get("skus") or [])}
check("库存导入：还原后与原值一致",
      RESTORED.get(FIRST_SKU_NO) == BASE_STOCK and RESTORED.get(SECOND_SKU_NO) == SECOND_STOCK, RESTORED)

# ---------------------------------------------------------------- D 价格批量（M50）

PRICE_HEADER = "skuNo,price"

st, headers, tpl = download("/api/admin/skus/price/import-template", ADMIN)
ptpl = [ln for ln in tpl.splitlines() if ln.strip()]
check("改价模板表头为 skuNo,price", ptpl and ptpl[0] == PRICE_HEADER, ptpl[:1])
check("改价模板文件名固定",
      "sku-price-import-template.csv" in (headers.get("Content-Disposition") or ""),
      headers.get("Content-Disposition"))

st, headers, text = download(f"/api/admin/skus/export?spuId={FIRST_ID}", ADMIN)
export_head = ([ln for ln in text.splitlines() if ln.strip()][0].split(","))
check("改价不新增导出端点：库存导出表头已含 price 列", export_head[:2] == ["skuNo", "spuNo"] and "price" in export_head, export_head)

# 以「现场读到的价格」为准：前面的商品导入改过价格
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
CUR = {s.get("skuNo"): s for s in (data_of((st, body)) or {}).get("skus") or []}
P0 = float(CUR[FIRST_SKU_NO].get("price"))
P1 = float(CUR[SECOND_SKU_NO].get("price"))
UP, DOWN = round(P0 + 12.5, 2), round(P1 - 3.3, 2)
THIRD = (NEW_DETAIL.get("skus") or [{}])[0]
THIRD_SKU_NO, THIRD_PRICE = THIRD.get("skuNo") or "", float(THIRD.get("price") or 0)

PRICE_CSV = "\r\n".join([PRICE_HEADER,
                         f"{FIRST_SKU_NO},{UP:.2f}",
                         f"{SECOND_SKU_NO},{DOWN:.2f}",
                         f"{THIRD_SKU_NO},{THIRD_PRICE:.2f}"]) + "\r\n"
st, body = upload_csv("/api/admin/skus/price/import/preview", PRICE_CSV, ADMIN)
PREPORT = data_of((st, body)) or {}
PROWS = PREPORT.get("rows") or []
check("改价预览：3 行全部可执行", PREPORT.get("total") == 3 and PREPORT.get("invalid") == 0, PREPORT)
check("改价预览：逐行给当前价 → 目标价",
      len(PROWS) == 3
      and abs(float(PROWS[0].get("priceBefore")) - P0) < 0.001
      and abs(float(PROWS[0].get("priceAfter")) - UP) < 0.001, PROWS[:1])
check("改价预览：与当前价相同也算有效", len(PROWS) > 2 and PROWS[2].get("valid") is True
      and abs(float(PROWS[2].get("priceAfter")) - THIRD_PRICE) < 0.001, PROWS[2:3])

PRICE_BAD = "\r\n".join([PRICE_HEADER,
                         "SP999999-9999,10.00",
                         f"{FIRST_SKU_NO},0",
                         f"{THIRD_SKU_NO},1999.999"]) + "\r\n"
st, body = upload_csv("/api/admin/skus/price/import/preview", PRICE_BAD, ADMIN)
PBAD = data_of((st, body)) or {}
pmsgs = [(r.get("line"), r.get("message") or "") for r in PBAD.get("rows") or []]
check("改价预览：不存在的规格编码无效", any("不存在" in m for _, m in pmsgs), pmsgs)
check("改价预览：价格必须大于 0", any("大于 0" in m for _, m in pmsgs), pmsgs)
check("改价预览：三位小数直接拒绝（不四舍五入）", any("两位小数" in m for _, m in pmsgs), pmsgs)
check("改价预览：无效行不给目标价",
      all(r.get("priceAfter") is None for r in PBAD.get("rows") or [] if not r.get("valid")), PBAD.get("rows"))

st, body = upload_csv("/api/admin/skus/price/import/preview",
                      "\r\n".join([PRICE_HEADER, f"{FIRST_SKU_NO},1.00", f"{FIRST_SKU_NO},2.00"]) + "\r\n", ADMIN)
check("改价预览：同文件 skuNo 重复报错",
      any("重复" in (r.get("message") or "") for r in (data_of((st, body)) or {}).get("rows") or []), body)
err = biz_error(upload_csv("/api/admin/skus/price/import/preview",
                           "\r\n".join(["skuNo,mode,value", f"{FIRST_SKU_NO},SET,1"]) + "\r\n", ADMIN))
check("改价预览：表头缺列直接业务错误", err is not None and "缺少必需列" in str(err[1]), err)

# 执行：有无效行整批拒绝，价格不动
err = biz_error(upload_csv("/api/admin/skus/price/import", PRICE_BAD, ADMIN))
check("改价导入：有错行整批拒绝", err is not None and "不可执行" in str(err[1]), err)
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
after_reject = {s.get("skuNo"): float(s.get("price")) for s in (data_of((st, body)) or {}).get("skus") or []}
check("改价导入：整批拒绝后价格不变", after_reject.get(FIRST_SKU_NO) == P0, after_reject)

st, body = upload_csv("/api/admin/skus/price/import", PRICE_CSV, ADMIN)
PRESULT = data_of((st, body)) or {}
check("改价导入：改价 3 个规格", PRESULT.get("adjusted") == 3, PRESULT)
check("改价导入：涨 / 降 / 未变分开计数",
      PRESULT.get("raised") == 1 and PRESULT.get("lowered") == 1 and PRESULT.get("unchanged") == 1, PRESULT)
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
after_import = {s.get("skuNo"): float(s.get("price")) for s in (data_of((st, body)) or {}).get("skus") or []}
check("改价导入：涨价规格已落库", abs(after_import.get(FIRST_SKU_NO, 0) - UP) < 0.001, after_import)
check("改价导入：降价规格已落库", abs(after_import.get(SECOND_SKU_NO, 0) - DOWN) < 0.001, after_import)

# 重复执行同一文件：全部命中「未变」，天然幂等
st, body = upload_csv("/api/admin/skus/price/import", PRICE_CSV, ADMIN)
PREPEAT = data_of((st, body)) or {}
check("改价导入：重复执行天然幂等（全计入未变）",
      PREPEAT.get("adjusted") == 3 and PREPEAT.get("raised") == 0
      and PREPEAT.get("lowered") == 0 and PREPEAT.get("unchanged") == 3, PREPEAT)

# 单条改价端点
SKU_ID = CUR[FIRST_SKU_NO].get("id")
st, body = call("PUT", f"/api/admin/skus/{SKU_ID}/price", {"price": 1234.56}, token=ADMIN)
check("单条改价：返回改前改后", (body or {}).get("code") == 0
      and abs(float((data_of((st, body)) or {}).get("priceAfter") or 0) - 1234.56) < 0.001, body)
st, body = call("PUT", f"/api/admin/skus/{SKU_ID}/price", {"price": 0}, token=ADMIN)
check("单条改价：price=0 被参数校验拦下", (body or {}).get("code") == 400, body)

# 还原价格
st, body = upload_csv("/api/admin/skus/price/import",
                      "\r\n".join([PRICE_HEADER, f"{FIRST_SKU_NO},{P0:.2f}", f"{SECOND_SKU_NO},{P1:.2f}"]) + "\r\n", ADMIN)
st, body = call("GET", f"/api/admin/spus/{FIRST_ID}", token=ADMIN)
restored = {s.get("skuNo"): float(s.get("price")) for s in (data_of((st, body)) or {}).get("skus") or []}
check("改价导入：还原后与原价一致",
      abs(restored.get(FIRST_SKU_NO, 0) - P0) < 0.001 and abs(restored.get(SECOND_SKU_NO, 0) - P1) < 0.001,
      restored)

# 还原商品价格与名称（更新导入时改过）
st, body = call("PUT", f"/api/admin/spus/{FIRST_ID}", {
    "name": DETAIL.get("name"),
    "categoryId": DETAIL.get("categoryId"),
    "subTitle": DETAIL.get("subTitle"),
    "mainImage": DETAIL.get("mainImage"),
    "skus": [{"id": s.get("id"), "name": s.get("name"), "price": s.get("price"),
              "status": s.get("status")} for s in SKUS],
}, token=ADMIN)
check("还原被导入改过的商品名称与价格", (body or {}).get("code") == 0, body)

# ---------------------------------------------------------------- 清理

# 先查出用例商品的 id，再用明确的数字列表删：MySQL 不允许 DELETE 的子查询引用同表，
# 分步删也避免 @ 变量在多语句里失效（曾因此留下残留商品）。
IDS = [str(x) for x in (AUTO_ID, HAND_ID, NEW_ID) if x]
id_list = ",".join(IDS) or "0"
ok, out = mysql(
    f"SELECT id FROM pms_spu WHERE spu_no LIKE '{SPU_PREFIX}%' OR id IN ({id_list});")
if ok:
    ids = ",".join(x.strip() for x in out.splitlines() if x.strip().isdigit())
    if ids:
        mysql(f"DELETE FROM pms_stock_log WHERE sku_id IN (SELECT id FROM pms_sku WHERE spu_id IN ({ids}));")
        mysql(f"DELETE FROM pms_sku WHERE spu_id IN ({ids});")
        mysql(f"DELETE FROM pms_spu WHERE id IN ({ids});")
    for label, spu_id in (("自动编码", AUTO_ID), ("手填编码", HAND_ID), ("导入新建", NEW_ID)):
        if not spu_id:
            continue
        st, body = call("GET", f"/api/admin/spus/{spu_id}", token=ADMIN)
        check(f"清理后{label}用例商品已删除", biz_error((st, body)) is not None, body)
    st, body = call("GET", f"/api/admin/spus?pageNo=1&pageSize=50&spuNo={SPU_PREFIX}A", token=ADMIN)
    check("清理后列表按手填编码查不到用例商品",
          (((data_of((st, body)) or {}).get("records")) or []) == [], body)
else:
    print(f"[SKIP] 未连上 MySQL，用例商品需手工清理：{IDS} / {out}")

passed = sum(1 for x in RESULTS if x)
print("-" * 62)
print(f"通过 {passed}/{len(RESULTS)}")
sys.exit(0 if passed == len(RESULTS) else 1)
