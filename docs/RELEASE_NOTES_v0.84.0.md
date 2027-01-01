# v0.84.0 · 售后退款归因（为什么退、谁退得凶、哪个供应商的货退得多）

> 易宸商城 v0.84.0 ｜ 2027-01-01 ｜ M87

## 一句话

`oms_refund.reason_code` 落库以来 Java 侧一次都没被读过——本版把它读起来，做成一页纯读的归因视图：**原因 × SKU × 主供应商**，零建表零加列，只补一条索引。

## 这个版本解决什么

M22 给售后加原因码时，`reason_code` 只是「填进表里」，管理端能看到的只有一张售后单自己的原因文本。经营上真正要回答的三个问题一直没答案：

- **为什么退**——各原因各占多少件、多少笔、多少钱？哪条原因是主要战场？
- **哪个 SKU 退得凶**——按件数排，哪些商品、哪几个规格最常被退？
- **哪个供应商的货退得多**——同一 SKU 的主供应商在退货排行里排第几？

看板只有一个整体 `refundRate`，回答不了上述任何一个。而数据其实全在库里：`oms_refund.reason_code`、`oms_refund_item.sku_id/quantity/amount`、`pms_sku.supplier_id`。

## 关键口径（只有一处实现）

| 项 | 口径 |
| --- | --- |
| 计入状态 | **0 待审核 / 1 已退款 / 4 待买家退货 / 5 待商家收货 / 6 待商家补发 / 7 换货完成 / 8 待买家补款**；2 已拒绝、3 已撤销、9 已超时关闭一律不计（售后没有成立） |
| 时间锚点 | `COALESCE(apply_time, created_at)`——按「问题什么时候被提出」归集，**与看板按 `refund_time` 归集不可直接对比** |
| 实退金额 | `refundAmount = Σ oms_refund.amount`（换货恒 0），用于概览与原因分布 |
| 商品金额 | `skuAmount = Σ CASE WHEN refund_type = 3 THEN 0 ELSE item.amount END`，用于 SKU 排行与导出 |
| 两套金额关系 | `amountGap = skuAmount − refundAmount` **如实下发、不做分摊**（优惠/积分分摊与换货是差额的两个成因） |
| 未分类 | 原因码为空**或字典里已不存在**（悬空码）一律在 SQL 层归一成「未分类」，恒排最后并计入合计 |
| 占比 | 按件数、四舍五入到 0.1%，分母为 0 时为 `null` |
| SKU 排序 | `件数 desc → 商品金额 desc → sku_id asc`（**件数是跨 1/2/3 型唯一可比指标**，只按金额排会把「尺码不合适换货」全沉底） |

为什么必须是两套金额：实测 86 张售后单里 **27 张** 单头金额 ≠ 明细金额之和——换货 22 张（单头 0.00 / 明细 39.00），走优惠或积分抵扣的 5 张被 `goodsPayable` 收敛（317/329、5269/5299、57/107、79/129）。任何「互相折算」都会引入第二套假账，所以两个数各自成立、差额单列。

为什么未分类要在 SQL 层归一：现网留有两个字典里已不存在的悬空码 `E2E_RENAME_72762` / `E2E_RENAME_75028`（各 1 张单、各 39.00）。若只在 Java 侧兜底，它们会与真正的空码分成两行「未分类」。

## 接口

```
GET /api/admin/refund-analysis/summary?from=&to=[&type=][&reasonCode=]
GET /api/admin/refund-analysis/skus?from=&to=[&type=][&reasonCode=][&keyword=][&limit=]
GET /api/admin/refund-analysis/export?from=&to=[&type=][&reasonCode=]
```

- `summary` 返回 `refundCount / refundQty / refundAmount / skuAmount / amountGap / skuCount / exchangeQty / unclassifiedCount` + `reasons[]`（`code/name/qty/amount/count/skuCount/ratio`）
- `skus` 返回 `rows[]`（`skuId/skuNo/skuName/spuName/supplierId/supplierName/qty/amount/count/topReason/topReasonName/lastApplyTime`）+ `total / truncated / amountTotal / limit`
- `export` 是 `text/csv;charset=UTF-8` + BOM + `attachment`，**9 列** `reasonCode,reasonName,skuNo,skuName,spuName,supplierName,qty,amount,count`，粒度是「原因 × SKU」聚合行；超 20000 行直接拒绝
- 参数边界：`limit` 默认 50 / 上限 200，区间上限 366 天，`keyword` ≤32 字，`reasonCode=UNCLASSIFIED` 只看未分类
- **`amountTotal` 是当天全量商品金额，不受 `keyword` / `limit` 影响**（页面「商品金额合计」是分母，不是当页小计）

## 管理端

新页 `#/refund-analysis`（售后归因）：两行筛选（7/30/90 天 + 自定义区间、售后类型、原因、关键字）+ 5 张 KPI（售后笔数 / 实退金额 / 售后件数含换货 / 涉及 SKU / 未分类笔数 warn 态）+ 商品金额与差额行 + 原因分布表（占比条）+ SKU 排行表（编码 / SKU·商品双行 / 主供应商 / 件数 / 金额 / 笔数 / 最常见原因 / 最近申请）+ 四段口径页脚。

## 顺手修掉的边界

`/api/admin/refund-analysis/{summary,skus,export}` 的 `from` / `to` 原本声明为 Spring 必填，缺参时抛 `MissingServletRequestParameterException` 被全局兜成 **HTTP 500「系统繁忙」**。现在两个参数改成 `required = false` 收 `String`，交给服务层自解析：缺参与非法格式一样返回 `code 1000 ·「日期格式不正确」`，与 M60 / M63 / M68 的既有约定一致。

## 验证

- 后端：`RefundAnalysisServiceTest` 17 例 + `AdminRefundAnalysisControllerTest` 5 例；全量 **2155** 例（v0.83.0 为 2133）
- 第 61 套 e2e `scripts/refund_analysis_e2e.py` **80 项**：自建夹具商品 + 三张售后单（仅退款 / 退货退款 / 换货各一张，原因码一为 `NOT_AS_DESCRIBED`、两为 `SIZE_NOT_FIT`），覆盖概览六项增量、三个恒等式、占比合计 100、原因降序与未分类置末、SKU 排行件数主排序（换货 0 元仍按件数排到第一）、最常见原因并列取件数多者、主供应商快照、`amountTotal` 不受 keyword 影响、时间锚点（把换货单 `apply_time` 前移 40 天后落出当天窗口）、导出 9 列与同 SKU 同原因聚一行、参数边界与匿名 401 / 会员 403、清场把库存与流水断回基线且概览回基线
- **反向验证**：把 `skuAmount` 的「换货归零」去掉后重跑，脚本红 2 条（商品金额增量、两套金额差额），恢复后 80/80 全绿
- 管理端 900 例 / 59 文件（v0.83.0 为 888 / 58），H5 306 例；e2e **61 套**
- schema 到 **V63**（单条索引）
