# 易宸商城 YiChen Mall v0.21.0

发布日期：2026-12-21 · Tag：`v0.21.0`

> 主题：**售后原因字典化** —— 售后原因从「前端写死 6 句」变成「后台可运营的字典」，单据落快照。

## 亮点

### 1. 字典是主数据，单据落快照

`V22__refund_reason.sql` 新建 `oms_refund_reason`，给 `oms_refund` 加可空 `reason_code`。

| 列 | 含义 | 说明 |
|----|------|------|
| `code` | 原因编码 | 唯一键，保存时统一转大写 |
| `name` | 买家可见名称 | 申请时**快照**写进 `oms_refund.reason`，改名不回刷历史单 |
| `type_scope` | 适用范围位掩码 | 1 仅退款 / 2 退货退款 / 4 换货，可多选 |
| `sort_no` | 排序 | 越小越靠前，默认 999 |
| `enabled` | 启停 | 只启停不删除，停用后买家下拉不再出现 |

种子 10 条沿用旧前端话术，并按业务补了「质量问题（破损 / 瑕疵）、运输破损、少件 / 发错货、尺寸 / 规格不合适」四条只给退货与换货；「缺货 / 迟迟未发货」只给仅退款；「其他原因」sortNo 999 兜底。

历史售后单（`reason_code` 为空）不回溯，在汇总里统一进「未分类」。

### 2. 三个接口 + 一个复用的申请通道

| 接口 | 权限 | 用途 |
|------|------|------|
| `GET /api/mall/refund-reasons?type=1\|2\|3` | 公开（游客可用） | 买家下拉：只出启用且适用的项，按 `sort_no` 升序，字段仅 `code/name/typeScope/sortNo` |
| `GET /api/admin/refund-reasons?enabled=&type=` | ADMIN | 字典列表：含停用项，带 `scopeLabels` 中文标签 |
| `POST` / `PUT /{id}` / `PUT /{id}/status` | ADMIN | 新增 / 编辑 / 启停，不提供删除 |
| `POST /api/orders/{id}/refunds` + `reasonCode` | 买家本人 | 传 code 走字典校验并落名称快照；不传则沿用自由文本（老通道不变） |

申请侧三道校验，四条中文错误：

- 未知编码 →「售后原因不存在，请刷新后重试」
- 已停用 →「该售后原因已停用，请重新选择」
- 类型不适用 →「该售后原因不适用于当前售后类型」
- 编码与文本都不传 →「请选择退款原因」

编码入参大小写不敏感（服务层转大写），`@Pattern` 同步放宽为 `^[A-Za-z0-9_]{2,32}$`，避免小写入参在校验层就被 400 拦掉。

### 3. 管理端：字典页 + 原因运营面板

- 新增「售后原因」页：编码 / 名称 / 适用范围彩色标签 / 排序 / 启停开关 / 抽屉表单；适用范围按 1/2/4 复选求和成 `typeScope`，停用前二次确认并提示「历史售后单不受影响」。
- 售后与退款页顶部加「售后原因分布」：4 张区间卡（售后单数 / 申请件数 / 申请金额 / 未分类）+ Top5 横条**点条即筛选、再点取消** + 近 7/30 天切换；汇总永远是全店口径，不随下方列表变化。
- 列表加原因下拉（含「未分类（历史单）」走 `reasonCode=UNCLASSIFIED`），列表行与详情抽屉展示 `reasonCode`。

### 4. 汇总与筛选接口

`GET /api/admin/refunds/summary?days=1|7|30`：

| 字段 | 含义 |
|------|------|
| `range` | `{days, start, end}`，按 `apply_time` 左闭右开 |
| `total` | `{count, quantity, amount}` |
| `byType[3]` | 三种售后类型的单数 / 件数 / 金额 / 份额，恒三项 |
| `byReason` | 按单数降序 Top 10，每行 `code/name/count/quantity/amount/share`，名称取字典当前名称 |
| `unclassified` | 无编码的历史单，明细同上 |

份额按**件数**计算（不是单数），`days` 非法回落 7 且不报错。`GET /api/admin/refunds` 新增 `reasonCode` 精确筛选，`UNCLASSIFIED` 筛无编码单。

### 5. 买家 H5

申请弹层原因改为字典驱动：进弹层按当前类型拉一次，切售后类型重拉并按可用性保留原选择；下拉顺序完全由后台 `sort_no` 决定（仅退款 6 条、退货退款与换货各 9 条）。接口失败或超时静默退回本地 6 条话术，兜底项提交 `reason` 自由文本，不阻断下单后申请。

## 数据变更

- 新增表 `oms_refund_reason`（含 `uk_refund_reason_code`、10 条种子）。
- `oms_refund` 新增可空列 `reason_code` + `idx_refund_reason_code`。
- 均为增量迁移，历史数据不需要回填；老库启动时 Flyway 自动到 `V22`。

## 兼容性

- 不传 `reasonCode` 的申请行为与 v0.20.0 完全一致（`reason` 自由文本、`reason_code` 落 `NULL`），`refund_v2_e2e.py` 200 项零改动通过。
- 管理端售后列表与详情只增字段，路径与参数向后兼容；新增 `summary` 与 `reasonCode` 都是增量。
- 买家 `GET /api/mall/refund-reasons` 是新公开接口，已加入 `PUBLIC_PATHS`。
- `/api/ping` 返回 `v0.21.0`。

## 测试

| 层 | 数量 | 变化 |
|----|------|------|
| 后端单测 | 465 | 451 → +14（`RefundReasonServiceTest` 12 + `RefundServiceTest` 2） |
| 管理端单测 | 97 | 87 → +10（`refundReason.spec.ts`） |
| H5 单测 | 166 | 156 → +10（`refundReason.spec.ts`） |
| e2e | 13 套 / 739 项 | 新增 `refund_reason_e2e.py` 52 项 |

`refund_reason_e2e.py` 覆盖：公开字典口径与字段集、管理端字典四类校验、停用联动（下拉消失 / 申请被拒 / 重新启用）、申请四条错误、小写编码与字典名快照、自由文本兼容、改名不回刷历史、区间汇总自洽（类型三项与总数、份额约 100、未分类对账）、原因筛选与状态 AND、结尾清理测试编码。

## 升级指引

```bash
git pull
./scripts/dev.sh start      # Flyway 自动迁移到 V22 并播种 10 条原因
./scripts/dev.sh demo       # 需要演示商品/评价时
```

想调整话术或适用范围：管理端「售后原因」页编辑即可，历史单据显示的是申请当时的名称。

## 已知边界

- 字典不提供删除，只有启停（避免历史单据指向不存在的编码）。
- 原因不做二级树、不驱动自动退款，也不参与金额与状态机。
- 汇总按 `apply_time` 归集，跨区间的售后单只统计在申请当天所在区间。
