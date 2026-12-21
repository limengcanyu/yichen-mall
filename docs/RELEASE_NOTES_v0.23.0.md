# 易宸商城 YiChen Mall v0.23.0

发布日期：2026-12-21 · Tag：`v0.23.0`

> 主题：**阶梯满减活动** —— 店铺级活动，按商品额自动命中档位，无需领券；一单只命中一条活动的最高一档。

## 亮点

### 1. 两张表 + 订单快照三列

`V24__promotion.sql`：

| 表 | 列 | 说明 |
|----|----|------|
| `mkt_promotion` | `name / start_time / end_time / enabled / sort_no` | 店铺级活动，同租户不重名（Service 校验，不建带 `deleted` 的唯一键） |
| `mkt_promotion_tier` | `promotion_id / threshold_amount / discount_amount / sort_no` | 1~5 档阶梯，同一活动门槛不重复 |
| `oms_order` | `promotion_id / promotion_name / promotion_amount` | 下单快照：活动改名、改档都不回刷历史单 |

种子一条「演示满减」（`200 → 30`、`500 → 80`）但**默认 `enabled=0`**：升级后不参与任何算价，存量环境与既有 14 套回归的实付金额零变化；要演示在管理端打开开关即可。

### 2. 命中规则只有一处

`PromotionService.hit(totalAmount)`：

- 候选 = `enabled=1` 且 `start_time <= now < end_time`，按 `sort_no, id` 升序；
- 每条活动取「门槛不超过商品额的最高档」，多档同时满足**不累加**；
- **一单只命中一条活动的一档**，取减免额最大者；金额相同保留先出现的那条（`sort_no, id` 兜底）；
- 减免额自身以 `total − 0.01` 为上限，不会把商品额减成负数。

试算、下单、券额封顶全部调它，前端只展示接口返回值。

### 3. 金额口径：先活动、后券

```
券门槛      = 原始商品额（活动不影响）
券额上限    = total_amount − promotion_amount − 0.01
pay_amount  = total_amount − promotion_amount − coupon_amount + freight_amount
goodsPayable = pay_amount − freight_amount = total − promotion − coupon
```

- 活动减免**不占**售后额度吗？——占，`goodsPayable` 是实付扣运费，天然扣掉了活动额；售后侧**零新增逻辑**。
- 看板 GMV 口径未变（仍 `SUM(pay_amount)`），实付已经含活动与券的影响。
- `/api/coupons/usable` 新增可选 `promotionAmount`，结算页选券时折扣额按活动后金额封顶。

### 4. 接口

| 接口 | 权限 | 用途 |
|------|------|------|
| `GET /api/mall/promotions` | 公开 | 只出进行中的活动，带 `previewText`（`满 200 减 30 · 满 500 减 80`）与档位明细 |
| `GET /api/admin/promotions?enabled=&state=` | ADMIN | 列表 + 档位 + `stateText`（进行中 / 未开始 / 已结束 / 已停用） |
| `POST /api/admin/promotions` | ADMIN | 新建：`{name, startTime, endTime, enabled, sortNo?, tiers:[{thresholdAmount, discountAmount}]}` |
| `PUT /api/admin/promotions/{id}` | ADMIN | 编辑：档位整组覆盖（旧档位逻辑删），历史单金额是快照不受影响 |
| `PUT /api/admin/promotions/{id}/status` | ADMIN | 启停：`{enabled: 0|1}`，不删除 |

试算 `POST /api/orders/estimate` 与下单返回新增 `promotionId / promotionName / promotionAmount / promotionRule{promotionId, name, tierThreshold, discount, text}`；订单详情与列表返回同名字段。

校验（全部中文业务错误）：名称 1–32 字且不重名、时间窗必须晚于当前、档位 1~5 条、门槛与减免均 > 0、减免小于门槛、同活动门槛不重复、`enabled` 只收 0/1。

### 5. 三端体验

- **管理端**：新增「满减活动」页 —— 状态筛选 5 档（全部 / 进行中 / 未开始 / 已结束 / 已停用）、档位紫色胶囊、行内启停开关、抽屉表单（时间窗 + 立即启用 + 1~5 档增删 + 行内校验 + 买家视角预览卡）。订单列表实付下加「活动 −¥80.00」，详情抽屉加「活动优惠（活动名）」。
- **买家 H5**：结算页金额行在商品金额后插入活动行（`演示满减 · 满 500 减 80 · -¥80.00`），券行下加提示条 —— 已命中显示「已享满 500 减 80」，未命中但差一点显示「再买 ¥161 可享「满 200 减 30」」；提交栏「已省」改为活动 + 券合计。订单详情加「活动优惠（活动名）」行。

## 修复

- **管理端抽屉被压成半屏（M22 起就存在）**：`theme.css` 的 `.yc-fade` 用了 `animation: yc-fade .35s ease both`，动画结束后保留 identity matrix 的 `transform`，使它成为 `position: fixed` 子元素的包含块 —— 结果是**所有抽屉/弹窗只有半屏高**（实测新建活动抽屉仅 259px、表单在保存按钮下被截断）。改为不保留 `fill-mode` 后恢复 1080 全高。

## 数据库

- `V24__promotion.sql`：建 `mkt_promotion`（`idx_promotion_active(enabled, start_time, end_time)`、`sort_no`）与 `mkt_promotion_tier`（`idx_tier_promotion(promotion_id, threshold_amount)`），种子活动 + 两档；`oms_order` 加 `promotion_id`（可空）、`promotion_name`（≤64）、`promotion_amount`（`NOT NULL DEFAULT 0`），历史单不回填。
- 两表都带 `tenant_id` 与 `deleted`，走 MyBatis-Plus 租户插件与逻辑删除；**不建带 `deleted` 的唯一键**（逻辑删两次同名会撞键），唯一性由 Service 校验。

## 回归

- 后端单测 482 → **499**（`PromotionServiceTest` 13 条 + `OrderServiceTest` 2 条 + `CouponServiceTest` 2 条）。
- 管理端单测 106 → **118**，H5 172 → **180**。
- 新增 `scripts/promotion_e2e.py` **60 项**（公开列表只出进行中、管理端 12 类校验、四态筛选、门槛上下边界、多活动取最大、下单落库与快照、券与活动叠加与封顶、改名改档不回刷历史单、清理），并入 `ci-e2e.sh` 成为**第 15 套**，总计 **844 项**。

## 升级说明

- 迁移自动执行（`V24`），`oms_order` 三列历史单为 `NULL / 0`，历史订单金额不变。
- 演示活动默认停用，升级后买家视角无变化。
- 不做（留给后续）：限时折扣（单品促销价）、多件优惠、买赠、优惠码、商品/分类范围限定、人群包、限购。
