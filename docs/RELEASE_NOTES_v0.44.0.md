# 易宸商城 YiChen Mall v0.44.0 · 管理端订单列表商品明细

## 一句话

「订单管理」列表终于能直接看到每单买了什么：订单号下方一行商品区（主图 + 首件名称 + 件数），与买家 H5 的订单卡片同一套字段、同一套口径。

## 做了什么

1. **后端补字段**：`GET /api/admin/orders` 的 `records[]` 增加 `items`（最多 3 行下单快照：`skuId/spuId/skuName/mainImage/quantity/skuPrice`）与 `lineCount`，复用买家列表已有的 `decorateItemsBrief`，两个接口完全同构。
2. **不重复查库**：`decoratePackagesBrief` 算件数之和时**优先复用**已下发的 `itemCount`，只有本页仍有订单缺该字段才查明细——管理端列表加明细后，`oms_order_item` 仍是**一次**查询（不处理会变两次）。
3. **管理端渲染**：订单信息列加商品区，34px 主图缩略 + 首件名称 + 件数徽标；无主图用商品名首字占位，不破版。文案规则抽成 `src/utils/orderGoods.ts` 纯函数（12 例单测）。

## 顺带修掉一个隐患

`decorateItemsBrief` 在明细 `spuId` 为空（历史脏数据）时会对不可变 `Map.of()` 调 `get(null)` 抛 NPE —— 这是 M47-0 买家列表里的存量代码，本次一并加了空值判断。

## 升级提示

- **无数据库变更**，无需迁移。
- 响应体是**纯新增字段**（`items` / `lineCount`），`itemCount` 口径不变（Σ quantity）；不消费新字段的调用方行为不变。
- 列表响应体略增大：每单最多附带 3 行明细（含 `mainImage` URL），单页 20 单时预计增加几 KB。

## 测试

- 后端单测 1095 → **1096**（`adminPageShipsItemBriefWithOneQuery` 锁住「明细只查一次」），`mvn -B clean verify` 全绿。
- 管理端 `npx vitest run` 295 → **307**（27 文件），`npm run build`（含 `vue-tsc --noEmit`）通过。
- `scripts/order_center_e2e.py` 42 → **45 项**全过。

## 文档

- 设计：`docs/设计_M47-1-管理端订单列表商品明细.md`
- 前置：`docs/设计_M47-0-订单列表商品明细.md`（买家侧，v0.40.0）
