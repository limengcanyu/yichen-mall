# 易宸商城 YiChen Mall v0.63.0 · 库存周转与呆滞分析（库存 × 成本价 × 销量 第一次放在一起）

> 盘盘点这条线连着做了四版（M62 盘点单 / M63 差异趋势 / M64 差异归因 / M65 点差解释），
> 到 M65 已经饱和。可还有一张账没人算：**仓库里压了多少钱、压了多久**。
>
> M55 的补货建议只回答「该补什么」（只看缺货方向），M26 的看板只回答「卖了多少」（流量口径），
> M61 给了 `cost_price` 之后「库存金额」才第一次算得出来，却没有任何一页把
> **库存 × 成本价 × 销量** 放在一起。本版补上这一页：每个在售 SKU 压了多少钱、
> 按当前卖速还能卖多少天、处在「正常 / 慢销 / 呆滞 / 零动销 / 空仓」哪一档。

## 新增

- **零 DDL**（schema 停在 V46）—— 不建表、不加列、不预埋索引：
  先按 `oms_order.idx_pay_time(pay_time, status)` 圈订单，再用 `oms_order_item.idx_order(order_id)`
  关联明细，现有索引够用（论证见 `docs/设计_M66-库存周转与呆滞分析.md` 第四节）。
- **`GET /api/admin/inventory/turnover/summary?days=`** —— 区间汇总：`skuCount` / `stockQty`（可用库存件数）/
  `lockedQty`（锁定件，只展示不计价）/ `stockAmount`（库存金额，任一行缺价则 null）/ `missingCostCount` /
  `soldQty` / `turnoverDays`（整体周转） / `slowCount` / `deadCount` / `zeroCount` /
  `states`（五桶，顺序固定 NORMAL / SLOW / DEAD / ZERO / EMPTY，合计恒等于 `skuCount`）。
- **`GET /api/admin/inventory/turnover/skus?days=&state=&limit=`** —— SKU 排行：逐行
  `skuNo / skuName / spuName / stock / lockedStock / costPrice / stockAmount / soldQty / dailyAvg /
  turnoverDays / state / stateLabel`；排序 = 库存金额降序（缺价沉底）→ 库存件数降序 → SKU ID 升序。
- **`GET /api/admin/inventory/turnover/sku-history?skuId=&months=&days=`** —— 单 SKU 逐月销量：
  点集恒为 `months` 个（空月补 0），`months` 只认 3 / 6 / 12。
- **管理端「库存周转」页**（`views/InventoryTurnover.vue`）：30 / 90 / 180 天切换（记忆到
  `localStorage.yichen_turnover_days`）+ 刷新；4 张 KPI（库存金额 / 库存件数 + 锁定副行 / 慢销 SKU /
  零动销 SKU）；缺价提示条（有缺价才出现，点明「金额列显示 —，不等于 0 元」）；五段状态分布条 + 图例
  （0 个 SKU 的桶不出现）；`慢销 / 呆滞 / 零动销 / 全部` 四个页签 + 8 列表格 + 页尾口径说明。
- **管理端单 SKU 抽屉**（`InventoryTurnoverSkuDrawer.vue`，560px）：状态胶囊 + 三数卡
  （当前可用库存 / 周转天数 / 近 6 月销量）+ 6 个月 CSS 柱（全 0 时明说「这 6 个月一件没卖」）+ 三条口径说明。
- `utils/inventoryTurnover.ts` 13 个纯函数 + 12 例单测。

## 变更

- **销量 = 支付时间落 `[start, end)` 的明细件数，退款 / 取消 / 超时一律不回退** ——
  与 `pms_spu.sold_count` 同口径，所以**不能**与 M26 看板含退款的 GMV 互相校验（页面口径说明已写明）。
- **库存金额 = 可用库存 × 成本价**：锁定件只展示不计价（锁定的货还没出库，但已不属于可售；
  计价口径只认可用，避免「同一件货算两次钱」）；库存为 0 的行金额恒 `0.00`（没压钱，无需计价）；
  **缺价即 `null`、任一行缺价则汇总 `null` 并给 `missingCostCount`** —— 延续 M61 的「空 ≠ 0」，
  绝不把「没维护成本价」当「零成本」相加。
- **只统计在售 SKU（`status = 1`）**：下架的货还在仓里，但不参与周转（不再产生销量，混进来会把
  整体周转天数一路拉高）。页面口径说明写明，不做「包含下架」开关。
- **周转天数 = 库存 /（销量 / days）**，1 位小数；`soldQty = 0` 为 `null`（不是无穷大）。
- **状态五分支顺序短路**：`stock = 0 → EMPTY` → `sold = 0 → ZERO` → 超 `dead-days(180) → DEAD` →
  超 `slow-days(60) → SLOW` → 其余 `NORMAL`；阈值走 `yichen.mall.inventory.slow-days/dead-days`，
  `<= 0` 用默认（不提供关闭）。
- **空桶不声称「0 元」**：某状态一个 SKU 都没有时，桶金额返回 `null` 而不是 `0.00`
  （没有行就没有金额，与「有行但缺价 → null」是两件事）。
- **抽屉与排行必须同一个 `days` 窗口** —— `sku-history` 加了 `days` 参数，周转天数与状态用
  `soldQtyBySku` 的窗口销量算，不再用 `months × 30` 折算。首轮截图就是在这里翻的车：
  同一个 SKU 页面行显示「慢销 160 天」、点开抽屉变成「呆滞 320 天」，两套分母各算一套，
  用户只会认为系统算错了。第 42 套 e2e 用 `days=90 → 75.0/SLOW` 与 `days=30 → 25.0/NORMAL`
  交叉断言钉死这一条。
- **聚合放在 `yichen-mall-server` 的 `com.yichen.mall.inventory`**：要同时读 `pms_sku`（product）与
  `oms_order(_item)`（trade），放 product 会造成反向依赖（同 `DashboardService` 的做法）。
- **不做**：库存金额时间序列 / 历史快照、ABC 分类 / 帕累托 / 安全库存公式、补货联动 / 一键建补货单、
  预测、导出、图表库、多仓 / 库位 / 批次、跨租户、「包含下架」开关。

## 测试

- 后端 1529 → **1550** 单测（`InventoryTurnoverServiceTest` 16 例 + `AdminInventoryTurnoverControllerTest` 5 例），
  行覆盖 **86.09%** / 分支 **73.61%**（门槛 行 ≥70% / 分支 ≥55%），`spotless:check` 0 violations。
- 管理端 535 → **547** 例 / **42** 个文件（`inventoryTurnover.spec.ts` 12 例）；
  lint / `vue-tsc --noEmit` / build 全绿。H5 291 不变（买家侧不涉及库存周转）。
- 新增第 42 套 `scripts/inventory_turnover_e2e.py` **69 项**：权限（三读口 401/403）→ 取基线 →
  自建 1 商品 5 SKU + 15 单支付把五个状态同时打满 → 按「与本套基线做差」核汇总五数与五桶 →
  排行行级口径逐项（库存 / 销量 / 日均 / 周转 / 状态 / 金额）→ 排序键整串比对 →
  `days` / `state` / `limit` 三处归一 → 逐月点集与「抽屉与排行同窗口」交叉断言 →
  订单改已退款销量不回退 → 下架不参与 → 缺价 null 不当 0 → 清场回基线。
  e2e 合计 41 套 2732 项 → **42 套 2802 项**。
- schema 到 **V46**（本版零 DDL）。

## 踩坑

1. **统计桶的空桶金额**：首版对没有行的状态桶返回 `0.00`，等于声称「没人缺价、金额就是零」，
   与「有行但缺价 → null」自相矛盾；已改成 `null`（没有行就没有金额）。
2. **图例把 0 个 SKU 的桶也画出来**：页面原先遍历整份 `states`，空仓 0 个时图例还挂着「无库存」；
   改成只渲染有 SKU 的桶。
3. **前端纯函数返回类型丢字段**：`legendOf` 首版返回 `{state, label?, count}` 的窄类型，
   `vue-tsc` 直接报 TS2339；改成 `legendOf<T extends StateBucketLike>` 泛型透传。
4. **截图点错行**：脚本首版点第一行（零动销商品），抽屉 6 根柱子全空，看起来像 bug；
   改成按 `skuNo` 定位有销量的那一行。
5. **CI 干净库把排序断言打红**：首版断言假设「首行金额最大、末行 SKU ID 最大」，
   可干净库里演示商品全都没维护成本价、25 行金额都是 null，全部沉底后首行是本套那 5 个 SKU
   里金额最大的一个，末行反而是 ID 最小的演示 SKU；改成照 `RANKING` 逐字复刻排序键、
   整串比较（缺价标记 → 金额 → 库存 → SKU ID），干净库重跑 69/69。
