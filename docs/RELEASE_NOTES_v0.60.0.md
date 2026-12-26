# 易宸商城 YiChen Mall v0.60.0 · 盘点差异趋势与商品差异排行（纯读三视图）

> M62 让仓库「盘一次」有了单据，但盘完就只剩一张清单：这个月盘亏了多少、跟半年前比是好是坏、
> 哪个 SKU 总在少——都得自己一张张翻。本版只做**读**：把已完成盘点单按月份铺成趋势、
> 按 SKU 排成榜、按单个 SKU 串成历史。**零建表、零加列，只补一条索引。**

## 新增

- **`GET /api/admin/stocktakes/trend?months=3|6|12`** —— 月度趋势：每个自然月的 `finishedCount`
  （完成单数）/ `skuCount`（涉及 SKU 数）/ `countedLines`（已盘行）/ `diffLines`（有差异行）/
  `gainQty`（盘盈件数）/ `lossQty`（盘亏件数）/ `netQty`（净差异）。区间**左闭右开**、
  `from` 是月初、`to` 是次月 1 日；**点集恒为 `months` 个**，没盘过的月份补零（`label` 照给
  「N月」）。`months` 只认 3/6/12，其他值（含非数字）回落 6。
- **`GET /api/admin/stocktakes/sku-ranking?months=&direction=loss|gain&limit=1~20`** ——
  商品差异排行：区间内按 SKU 聚合，`times`（被盘次数，**含零差异行**）/ `gainQty` / `lossQty` /
  `netQty` / `lastDiff`（最近一次的差异）/ `lastFinishedAt`。`direction` 只决定 HAVING 与排序
  （只列该方向有量的 SKU，零差异不进榜），未知值回落 `loss`；`limit` 越界报
  「排行条数只能是 1~20 条」，非数字按默认 10。名称取当前主数据、缺失回退盘点快照。
- **`GET /api/admin/stocktakes/sku-history?skuId=&months=`** —— 单 SKU 差异历史：该 SKU 在区间内
  每张已完成单的 `stocktakeNo` / `finishedAt` / `bookQty`（账面快照）/ `countedQty` / `diffQty`，
  按完成时间**倒序**；`skuId` 缺失或 ≤0 报「请指定 SKU」，不存在的 SKU 返回**空点集 + 名称为 null**
  而不是报错。
- **`V44__stocktake_trend_index.sql`**：只加一条索引
  `idx_stocktake_finished(tenant_id, status, finished_at)`——三份视图都按
  「`status=3` + `finished_at` 区间」驱动，原 `idx_stocktake_status(tenant_id,status,id)` 不含
  `finished_at`，区间会回表全扫。
- **管理端「差异分析」抽屉**（`Stocktakes.vue` 页头入口，1160px）：近 3/6/12 个月切换 + 4 张区间
  合计（盘盈 / 盘亏 / 净差异 / 完成单数）+ **CSS 双色对称月度柱**（盘盈绿柱向上、盘亏红柱向下，
  共用「区间最大件数」等比、零线跨列对齐，0 件不出柱）+ 盘亏/盘盈双栏 TOP10（点一行展开该 SKU
  的历史表，最多铺 12 次）；`utils/stocktakeTrend.ts` 14 个纯函数（月份序列跨年、兜底补零并丢弃
  区间外月份、等比柱高、色调与符号、区间合计、各处文案）+ 14 例单测。

## 变更

- **三份视图与 M62 的 `summary` 同一字面**：`status=3` + `counted_qty IS NOT NULL` + `deleted=0` +
  按 `finished_at` 归集 + 差异现算 `counted − book`。**同一响应内 `netQty` 恒等于
  `gainQty − lossQty`**，e2e 逐点校验；本月 `summary` 与趋势本月点必须完全一致（两处不能两套数字）。
- **盘点中 / 待审核 / 已取消的单不进任何视图**：M62 的四个状态里只有「已完成」代表库存真被调过。
- **纯读、不加缓存**：三份查询都压在索引上，加缓存只会让「刚确认的单不出现在趋势里」变成新坑。
- **参数按字符串接、自己转数字**：`months` / `limit` 原来是 `Integer`，`?months=abc` 会因绑定失败
  抛 500「系统繁忙」——改成 `String` + `numberOrNull` 自行解析，分别回落 6 与默认 10
  （与 M60 `SupplierReconcileService.parseDate` 同一口径）。
- **踩坑（写进 `StocktakeItemMapper` 注释）**：
  1. `GROUP_CONCAT(x ORDER BY ...)` 被租户插件（JSqlParser 5.4）拒绝 → 最近一次差异改成
     `skuRecentDiffs` 一次 `IN` 查询 + Java 取首行；
  2. `DATE_FORMAT(finished_at, '%Y-%m')` 同样解析失败 → 换 `LEFT(finished_at, 7)` 分桶；
  3. **没有 `<script>` 包裹的注解 SQL 里 `&lt;` / `&gt;` 不会被解码**（只有 `<script>` 内容走 XML
     解析）→ 必须写**字面** `<>` / `>=` / `<`。

## 测试

- 后端 1454 → **1473** 单测（`StocktakeTrendServiceTest` 15、`StocktakeControllerTest` 10 → 13 +
  非数字参数 1 → 14），行覆盖 **85.69%** / 分支 **73.01%**，九个模块门槛与 `spotless:check` 全过。
- 管理端 494 → **508** 例 / **39** 个文件（`stocktakeTrend.spec.ts` 14 例）；lint / `vue-tsc --noEmit`
  / build 全绿。H5 291 不变（买家侧不涉及盘点）。
- 新增第 39 套 `scripts/stocktake_trend_e2e.py` **51 项**：权限 4、回落与边界 13（`months=5|0|abc → 6`、
  `3/12` 原样、`limit=0|21` 拒绝、`limit=abc` 按默认、`direction` 未知回 `loss`、`sku-history` 缺参/0/
  不存在 SKU）、区间 4、**造 4 张跨月完成单（SQL 挪 `finished_at`）与基线逐月做差**（5 月前桶
  `gain+2 loss+2 net 0`、上月桶 `loss+3`、本月桶单数 +2 但差异行只 +1）、排行 8（`times 3 / loss 5 /
  net -5`、最近一次取最新单、`months=3` 收敛）、历史 5（倒序 3 行 `0 / -3 / -2`、`months=3` 只回 2 行）、
  **盘点中/待审核/已取消三张单建完后趋势 12 个点逐点不变**、汇总交叉 1、清场 4（趋势与基线深度相等）。
  反向证明：把「本月盘亏 +1」故意改成 +2 → 50/51、退出码 1。
- e2e 合计 38 套 2568 项 → **39 套 2619 项**。
- schema 到 **V44**（`V44__stocktake_trend_index.sql`，只一条索引）。

## 不做

盘盈盘亏金额（`cost_price` 是采购侧口径、盘点没有成本快照）、部门 / 盘点人维度、分类维度排行、
差异趋势或分析结果的导出、预测与阈值告警、echarts 图表库、盘点的审批流与循环盘点计划。
