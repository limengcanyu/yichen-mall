# 易宸商城 YiChen Mall v0.25.0

发布日期：2026-12-22 · Tag：`v0.25.0`

> 主题：**会员等级与积分** —— 成长值自动升档、按等级倍率发积分、下单可用积分抵现；等级模板可配置、积分流水全程可查，退款整单自动退回并扣回。

## 亮点

### 1. 三张表 + 订单积分快照

`V26__member_points.sql`：

| 表 / 列 | 说明 |
|---------|------|
| `ums_member_level` | `code`（≤32，Service 校验唯一）/ `name` / `growth_min` / `point_rate`（0,10] / `sort_no` / `enabled` |
| `ums_point_account` | 一人一行，`points` / `locked_points`（下单冻结）/ `growth`，`uk_point_account_member(member_id)` |
| `ums_point_log` | `type`（1 获取 / 2 抵扣 / 3 退回 / 4 扣回）/ `points`（带符号）/ `balance_after` / `order_no` / `remark` |
| `oms_order` | `points_used` / `points_amount` / `earned_points`：下单与结算快照，历史单默认 0 |

种子 4 档等级：普通 0 / 1.00 倍、银卡 1000 / 1.20、金卡 5000 / 1.50、钻石 20000 / 2.00。**不预置积分**：升级后人人 0 分、普通会员，存量环境金额与既有回归零变化。

### 2. 等级不落库，按成长值现算

`MemberLevelService` 是唯一的等级来源：

```
level = 启用档位中 growth_min <= growth 的最高一档
next  = 下一档（用于「还差多少升级」与档内进度）
rate  = 命中的 point_rate（无档位回落 1.00）
```

- 等级、进度、下一档全部现算，会员表不加冗余等级列；
- 改倍率、改名、启停立即对新单生效，历史订单金额不动；
- 档位停用后该档成员自动回落到下一档，成长值不受影响。

### 3. 金额链路

```
pay_amount   = total_amount − promotion_amount − coupon_amount − points_amount + freight_amount
points_amount = points_used / rate（100 积分 = 1 元）
points_used  恒为 rate 的整数倍，上限 = min((商品额 − 满减 − 券 − 0.01) 取整, 可用积分)
goodsPayable = pay_amount − freight_amount
```

- 积分在满减与券之后抵扣，抵扣后实付至少 0.01；
- 发放：`earned = FLOOR((pay − freight) × 当时等级倍率)`，成长值 `growth += FLOOR(pay − freight)`；
- 售后额度天然扣掉积分，**售后侧零新增逻辑**。

### 4. 积分生命周期

| 时点 | 动作 |
|------|------|
| 下单 | 只冻结：`locked_points += points_used`（可用不足拒绝，整单回滚），不写流水 |
| 支付成功 | 冻结转扣减（写「下单抵扣 −N」）+ 按倍率发放积分与成长值（写「消费获得 +N」），回写 `earned_points` |
| 取消 / 超时 | 释放冻结，不落流水 |
| 整单退款 | 退回 `points_used`（写「退回 +N」）、扣回 `earned_points` 与成长值（写「扣回 −N」），余额 `GREATEST(0, …)` 不为负 |
| 部分退款 / 换货 | 积分完全不动 |

所有变动都是条件 UPDATE，只有影响行数 1 才算成功；积分结算失败只 warn 不阻断支付（与库存流水同一取舍）。

### 5. 三端一致

- **管理端**：新增「会员等级」页（档位阶梯 + 列表 + 抽屉表单 + 买家视角权益预览 + 启停）与「会员」页（手机号/等级筛选、详情抽屉：资料、等级进度、积分卡片、最近 20 条流水）；订单详情补「积分抵扣 −¥X」与「本单获得 N 积分」。
- **买家 H5**：「我的」页头像卡下等级徽章 + 积分徽章与「我的积分」入口；「我的积分」页（可用/累计/冻结、本档进度与升档缺口、类型筛选、分页流水）；结算页积分抵扣开关（默认关、顶格使用、实付与「已省」随试算刷新）；订单详情积分抵扣行与「本单获得 N 积分」。
- **接口**：公开 `GET /api/mall/member-levels`；会员 `GET /api/member/points`、`GET /api/member/points/logs`；管理端 `GET/POST /api/admin/member-levels`、`PUT /{id}`、`PUT /{id}/status`、`GET /api/admin/members`、`GET /api/admin/members/{id}`；`POST /api/orders/estimate` 与 `POST /api/orders` 新增可选 `pointsUsed`。

### 6. 顺手修掉的历史缺陷

带满减/券/积分的订单一旦整单退款会永远卡在「超出可退金额」：明细按成交单价×件数汇总，原本永远小于实付。现在改为 `remain = goodsPayable − refunded`，超额度时**仅当本次申请覆盖剩余全部件数**才收敛为 `remain`（差额是未分摊优惠，由这笔退款吸收），部分退款超额度仍拒绝。`RefundServiceTest` 已补 5 条用例。

### 7. 校验与边界

编码字母数字下划线且保存转大写、成长门槛不可重复且不可为负、倍率 (0,10]、名称 ≤32 字、`enabled` 只收 0/1；游客带积分试算/下单直接拒绝并提示登录；积分不足以拒绝下单而非静默降级。**不做**等级折扣价（会破坏 M31 唯一取价）、积分商城、签到、生日礼、积分过期（归 v2）。

## 测试

| 层 | 数量 |
|----|------|
| 后端单测 | 517 → **552** |
| 管理端 vitest | 140 → **154** |
| 买家 H5 vitest | 196 → **206** |
| e2e | 16 套 901 项 → **17 套 974 项**（新增 `scripts/points_e2e.py` 73 项） |

新增 `points_e2e.py` 覆盖：等级 CRUD 与 6 类校验、公开列表只出启用、会员列表/详情、试算上限与 `base−0.01` 取整、非整数倍收敛、冻结不写流水、冻结期重复下单收敛、取消释放、支付扣减与按倍率发放、成长升档当单按旧倍率、整单退款退回与扣回、部分退款不动积分、三端金额与字段一致。

## 升级提示

- 迁移自动执行到 `V26`，历史订单三个积分列默认 0，金额口径与 v0.24.0 完全一致；
- 等级四档已就绪但无积分余额，属「能看不能用」的干净起点；
- 设计文档：`docs/设计_M32-会员等级与积分.md`。
