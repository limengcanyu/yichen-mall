# 易宸商城 YiChen Mall v0.62.0 · 盘点点差解释（账面 → 当前 的期间流水对账）

> M62 起盘点按**差异量**（实盘 − 账面）调库存，不是「把库存 SET 成实盘」。
> 于是出现一个真实的追问：单子上写着「账面 50 / 实盘 50 / 差异 0」，
> 可这个 SKU 此刻只有 45 件 —— 中间那 5 件去哪了？
> 详情页只给一个孤零零的 `currentStock`，没有任何材料能回答。
>
> 本版把 `pms_stock_log` 按「**一张盘点单的视角**」串起来：账面快照之后，
> 这个 SKU 被卖了多少、补了多少、人工调了多少、别的盘点单调了多少，
> 每一类几笔几件，以及**还有多少件没有流水能解释**。

## 新增

- **`V46__stock_log_sku_time_index.sql`** —— 只加一条索引
  `idx_stock_log_sku_time(tenant_id, sku_id, created_at)`：点差按「单 SKU + 时间区间」读流水，
  原 `idx_stock_log_sku(sku_id, id)` 不含时间列，区间条件会回表。**零建表、零加列。**
- **`GET /api/admin/stocktakes/{id}/gaps`** —— 整单点差解释：单头（单号 / 名称 / 状态 /
  `startedAt` 区间起点 / `asOf` 查询时刻）+ 逐明细行的 `bookQty`（账面快照）、`countedQty`、
  `diffQty`、`currentStock`（实时）、`buckets[{type, label, lineCount, qty}]`、`sumChange`、
  `sumLocked`、`unexplainedQty`。明细超 500 行只返回前 500 行并置 `truncated`。
- **`GET /api/admin/stocktakes/{id}/gaps/{itemId}/logs?limit=`** —— 单行期间流水：
  `id / changeType(+label) / changeQty / lockedQty / stockAfter / lockedStockAfter /
  orderNo / operator / remark / createdAt`，**时间正序**（取最近 N 条后翻正），多取一条判 `truncated`。
- **管理端详情「点差」列**（`StocktakeDetailDrawer.vue` 1320 → **1400px**）：每行一个虚线下划线按钮，
  显示 `current − book`（盘亏红 / 盘盈绿 / 零灰，`currentStock` 为 null 显示 `—` 且不可点）。
- **管理端点差解释抽屉**（`StocktakeGapDrawer.vue`，720px）：三数卡（账面 / 期间变动 / 当前）+
  一句结论（「账面 120 −10 期间变动 = 当前 110，**已对平**」）+ 分类分桶表（含
  「本次盘点」胶囊标记）+ 期间流水表 + 「加载更多（最近 200 条）」。
  `utils/stocktakeGap.ts` 13 个纯函数 + 12 例单测。

## 变更

- **恒等式是唯一口径**：`currentStock = bookQty + sumChange + unexplainedQty`。
  差额 `unexplainedQty` **不修正、不回填** —— `pms_stock_log` 是旁路（写失败只 warn），
  差额就是「没有流水能解释的那部分」，如实露出来才有排查价值；为了好看去回填就是伪造账。
- **锁定库存单列、不进等式**：下单锁定是 `change −n / locked +n`，加进等式会重复计算。
  `sumLocked` 只做展示（本单期间锁定净增多少），支付扣减是 `change 0 / locked −n`，
  所以「支付后可用库存不变」在页面上是能看懂的。
- **差异量 ≠ 点差**：`diffQty`（数错了多少）与 `unexplainedQty`（流水解释不了的差额）是两个概念，
  页面与文档都用不同措辞，不混用「差异」二字。
- **区间只认 `started_at`**（与账面快照同一事务时点），退 `created_at`，再空取此刻；
  **纯读**：无事务、无缓存 —— 加缓存会让「刚卖出一单不出现在点差里」成为新坑（同 M63/M64 结论）。
  所有状态都可看：取消只是单据作废，库存变动照旧发生。
- **`limit` 只认 20 / 50 / 100 / 200**，其他（含非数字 `?limit=abc`）一律回落 100，不允许无上限。
- **踩坑一（秒精度）**：`started_at` 是 `DATETIME`（秒精度、小秒四舍五入）。建单与库存变动落在
  同一秒内时，建单时点可能被舍到更早的整秒，同秒内更早的流水就会被算进本单期间，
  而账面快照**已经含了它们的影响** → 凭空多出一笔差额。这是口径的固有精度边界（不是缺陷），
  e2e 用「建单后等过秒边界」规避。
- **踩坑二（e2e 造数静默失败）**：截断用例的 `insert ... select` 把源列写成 `sku_id`
  （`pms_sku` 只有 `id`），SQL 报 1054 但脚本没校验退出码，导致 5 项连带红。已给造数加自检断言。
- **不做**：自动补流水 / 修正差额、成本金额、跨单汇总页、自定义时间区间、导出、告警、
  锁定口径合并、跨租户。

## 测试

- 后端 1511 → **1529** 单测，行覆盖 **85.90%** / 分支 **73.36%**，九个模块门槛与 `spotless:check` 全过。
- 管理端 523 → **535** 例 / **41** 个文件（`stocktakeGap.spec.ts` 12 例）；
  lint / `vue-tsc --noEmit` / build 全绿。H5 291 不变（买家侧不涉及盘点）。
- 新增第 41 套 `scripts/stocktake_gap_e2e.py` **47 项**：权限（两读口 401/403）、单不存在、
  结构与纯读幂等、零变动、人工调整 +30、下单锁定 −2、支付扣减、取消回补 +1、跨单盘点调整 −3、
  已取消单可看、分桶顺序与类型文案、`limit` 四档归一、21 条截断、SKU 已删后 null、清场；
  **反向验证**：把区间起点改成 `now()`（区间取空）→ 19 项变红（28/47）、退出码 1，还原后 47/47。
  e2e 合计 40 套 2685 项 → **41 套 2732 项**。
- schema 到 **V46**。
