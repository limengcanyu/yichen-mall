# 易宸商城 YiChen Mall v0.24.0

发布日期：2026-12-21 · Tag：`v0.24.0`

> 主题：**限时折扣（单品促销价）** —— 活动时间窗内的规格按促销价成交，原价划线、倒计时与「已省」全链路可见；与满减、券按「折扣价 → 满减 → 券 → 运费」叠加。

## 亮点

### 1. 两张表 + 订单行快照

`V25__flash_sale.sql`：

| 表 / 列 | 说明 |
|---------|------|
| `mkt_flash_sale` | `name`（≤32）/ `start_time` / `end_time` / `enabled` / `sort_no`，`idx_flash_sale_active(enabled,start_time,end_time)` |
| `mkt_flash_sale_item` | `sale_id` / `sku_id` / `promo_price` / `sort_no`，一条活动 1~50 个规格 |
| `oms_order_item` | `origin_price` / `flash_sale_id` / `flash_sale_name`：下单快照，历史行回填 `origin_price = sku_price` |

种子一条「演示限时折扣」（`sku 1002` 原价 1499 → 1299）但**默认 `enabled=0`**：升级后不参与任何算价，存量环境与既有 15 套回归金额零变化。

### 2. 唯一取价入口

`FlashSaleService` 是成交价的唯一来源：

```
成交价 effectivePrice = MIN(生效促销价, sku.price)
生效条件 enabled=1 且 start_time <= now < end_time
促销价 >= 原价 → 不视为命中（不出「原价 = 现价」的假划线）
```

- 同一 SKU 同时只允许一条**生效**活动：新建/编辑时校验时间窗不重叠，报文带冲突活动名与时间段；
- 列表价、价格区间筛选、价格排序、购物车、试算、下单、收藏/足迹列表全部走同一 SQL 表达式（`MIN(LEAST(...))`），不存在第二套算法。

### 3. 金额链路

```
pay_amount   = total_amount（成交价） − promotion_amount − coupon_amount + freight_amount
goodsPayable = pay_amount − freight_amount
```

- 满减门槛、包邮门槛都按**成交额**判断；
- `discountAmount` 是现算的展示字段（= Σ (原价 − 成交价) × 件数），不落订单列；
- 售后额度天然扣掉折扣，**售后侧零新增逻辑**；看板 GMV 仍按 `SUM(pay_amount)`。

### 4. 三端一致

- **管理端**：新增「限时折扣」页（状态 5 档筛选、活动表格、680px 抽屉：SPU 远程搜索 → 勾选规格 → 行内促销价与校验 → 买家视角预览与倒计时）；订单详情补「限时折扣 −¥X」与明细划线原价。
- **买家 H5**：首页横条（活动名 + 倒计时 + 折扣规格，无活动整条不渲染）、商品详情（促销价 + 原价划线 + 折扣标 + 已省 + 每秒倒计时，含活动名）、购物车与结算行内划线价、结算「限时折扣 −¥X」在活动行之前、订单详情折扣行。
- **接口**：公开 `GET /api/mall/flash-sales`（只出进行中，带明细），管理端 `GET /api/admin/flash-sales?enabled=&state=`、`POST`、`PUT /{id}`、`PUT /{id}/status`。

### 5. 校验与边界

活动名 1–32 字且不重名、结束时间晚于开始与当前时间、明细 1~50 条、促销价 ≥ 0.01 且低于原价、同活动规格不重复、规格必须存在且在售、`enabled` 只收 0/1、重叠时间窗拒绝。**不做**每人限购、秒杀库存池、折扣率、SPU/分类整体打折（归 v2）。

## 测试

| 层 | 数量 |
|----|------|
| 后端单测 | 499 → **517** |
| 管理端 vitest | 118 → **140** |
| 买家 H5 vitest | 180 → **196** |
| e2e | 15 套 844 项 → **16 套 901 项**（新增 `scripts/flash_sale_e2e.py` 57 项） |

新增 `flash_sale_e2e.py` 覆盖：公开列表只出进行中、管理端权限与 12 类校验、四态筛选、价格区间与排序口径、购物车划线价、试算/下单/详情折扣快照、折扣 + 满减 + 券三层叠加、同 SKU 时间窗重叠拒绝、改价后历史单不回刷、停用后价回落。

## 升级提示

- 迁移自动执行到 `V25`；`oms_order_item.origin_price` 由迁移回填为当时的 `sku_price`，历史单不会被当成折扣单；
- 演示活动默认停用，开箱行为与 v0.23.0 完全一致；
- 设计文档：`docs/设计_M31-限时折扣.md`。
