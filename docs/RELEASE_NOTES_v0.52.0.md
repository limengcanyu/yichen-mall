# 易宸商城 YiChen Mall v0.52.0 · 库存预警与补货建议

## 一句话

工作台能告诉你「哪些 SKU 库存见底了」，但答不了「那该补多少」。本版补上这一环：给每个 SKU 配一个安全库存、覆盖天数与起订量，系统按最近 N 天的真实销量算出建议补货量，一键生成补货单。

## 为什么需要它

低库存提醒只解决「知道少了」，补货决策要回答的是**补多少件**。

- 只知道「库存 12 件、阈值 10」没有意义。12 件如果一天卖 10 件，后天就断货；如果一个月卖 1 件，够卖一年。
- 拍脑袋补货会踩两个坑：补少了过两天又缺，补多了压资金压仓。要有个能算的口径。
- 补货是**外部动作**（找供应商下采购单），系统内的补货单只是「意向单」，不该动库存——动了库存就会出现「货还没到但系统认为有了」的假账。

## 做了什么

1. **`V36__replenish.sql`** —— 三张表：`pms_replenish_rule`（一 SKU 一条：`safety_stock` 默认 5 / `cover_days` 默认 15 / `min_order_qty` 默认 1 / `enabled` / `remark`）、`pms_replenish_order`（`replenish_no` = `RP` + `yyyyMMdd` + 6 位 / `item_count` / `total_qty` / `status`(0 待下单 / 1 已下单 / 2 已取消) / `sales_days` / `created_by` / `ordered_by` / `ordered_at` / `remark`）、`pms_replenish_order_item`（逐 SKU 快照：`available_stock` / `daily_sales` / `cover_days` / `safety_stock` / `min_order_qty` / `suggest_qty`）。**均不建带 `deleted` 的唯一键**，「同 SKU 同时只允许一张待下单」由服务层现查。
2. **`ReplenishService`（唯一实现）** —— 规则 upsert 与校验、`preview`（实时算、不落库）、`createOrder`（服务端重算后落单）、列表 / 详情、`markOrdered` / `cancel` 状态流转、CSV 导出。算法只有 `suggestQty` 一份，预览与生成共用同一段代码。
3. **11 个管理端端点（`/api/admin/replenish`）** —— 规则四口（列表 / 批量保存 / 单条改 / 启停）、预览、补货单五口（生成 / 列表 / 详情 / 标记已下单 / 取消）、明细导出。
4. **管理端「补货建议」页** —— 4 张 KPI 卡（待下单 / 建议 SKU / 建议件数 / 未配规则低库存）+ 参数条（销售窗口 / 覆盖天数试算 / 只看缺货 / 关键词）+ 建议表（可勾选、行内试算）+ 补货单列表 + 规则抽屉（含试算结论句）+ 详情抽屉（明细 + 导出 CSV）。

## 算法

```
dailySales = 窗口内已付款件数 ÷ salesDays            （2 位 HALF_UP，pay_time ∈ [now − salesDays, now)）
target     = ceil(dailySales × coverDays) + safetyStock
raw        = target − (stock − locked_stock)          （可售 = 库存 − 锁定量）
suggestQty = raw <= 0 ? 0 : ceil(raw ÷ minOrderQty) × minOrderQty
```

| 变量 | 含义 | 边界 |
|---|---|---|
| `salesDays` | 销售窗口天数（看多久的销量） | 1~90，默认 30 |
| `coverDays` | 覆盖天数（要备够卖多少天） | 1~90，默认 15，预览可传值覆盖做试算 |
| `safetyStock` | 安全库存（保底层） | ≥ 0，默认 5 |
| `minOrderQty` | 起订量（供应商最小包装/起订） | ≥ 1，默认 1 |

**为什么安全库存与覆盖天数是两个变量而不是一个。** 覆盖天数回答「卖多少」，安全库存回答「留多少缓冲」。两者相加才是目标水位：日均 1 件 × 覆盖 30 天 + 安全 5 件 = 目标 35 件。合成一个「总目标」会让运营改一个数时不知道该调销售还是调缓冲。

**为什么按「可售」而不是「库存」算。** `stock` 里有已被订单锁定的部分，那部分货已经许给别人了。用 `stock − locked_stock` 才是真能拿来卖的货。

**为什么向上取整到起订量。** 供应商按整箱/整包发货，`37 件`这类「非起订量整数倍」的建议落不了地（起订量 10 时只能报 30 或 40）。取整到 `minOrderQty` 的整数倍才能直接变成采购单上的行。

## 三个设计取舍

**为什么补货单不改库存。** 补货单是「我准备去找供应商要货」的意向，货还没到。这时候加 `stock` 会造成「系统认为有货、实际没有」的假账，买家下单就会超卖。真正的入库走后台调库存（`SkuStockService.adjust`，写盘点流水 type=4），补货单全程只读库存、只写自己的快照表。e2e 已断言「生成/标记/取消任何状态都不改 `pms_sku.stock`、不写 `pms_stock_log`」。

**为什么建议量服务端重算。** 前端 `preview` 拿到的数字可能已经过期（别人刚下了一单），直接把前端传的值写进单子会落一份错数。`createOrder` 只接受 `skuIds`，逐 SKU 重算，不缺货的直接进 `skipped` 并说明原因（「库存充足，无需补货」）。前端传的数值一概不采信。

**为什么同 SKU 只允许一张待下单。** 两张待下单的单子会让采购重复下单（`RP...0001` 补 40 件、`RP...0002` 又补 40 件，实际只需要 40）。已有待下单时再勾选进 `skipped`（「已有待下单的补货单」），要重新算就先把旧单取消。

## 页面

三张验收截图在 `docs/screenshots/`：

- `admin-replenish.png` —— 页面全景：4 张 KPI 卡 + 参数条 + 建议表 + 补货单列表
- `admin-replenish-rule.png` —— 规则抽屉：安全库存 / 覆盖天数 / 起订量回填 + 试算结论句
- `admin-replenish-detail.png` —— 补货单详情抽屉：单头 + 逐 SKU 明细 + 导出按钮

## 已知边界

不做：自动采购单与供应商闭环、多仓与在途库存、销量预测模型（移动平均/季节因子）、安全库存自动调参、定时自动出建议、预警消息推送、反向改 `stock`。

## 升级说明

- 数据库：Flyway 自动执行 `V36__replenish.sql`，只加表、不改既有表，无需手工迁移。
- 兼容性：新增端点与页面，不改既有接口契约；不配规则的 SKU 不出建议，行为与升级前一致。
- 详细设计见 `docs/设计_M55-库存预警与补货建议.md`，接口清单见 `docs/ai/API.md`。
