# 易宸商城 YiChen Mall v0.26.0

发布日期：2026-12-22 · Tag：`v0.26.0`

> 主题：**评价激励** —— 买家写完评价当场得积分，带图再加；规则后台一处可改，发多少、发给谁、停不停都由运营决定。

## 亮点

### 1. 一张规则表 + 评价积分快照

`V27__comment_reward.sql`：

| 表 / 列 | 说明 |
|---------|------|
| `mkt_comment_reward_rule` | `name`（≤32，仅后台可见）/ `base_points`（文字奖励）/ `image_points`（带图额外）/ `sort_no` / `enabled` |
| `pms_comment.reward_points` | 本条评价实际发放的积分快照，`0` = 未奖励，历史评价不回填 |

种子「评价有礼 10 / 20 启用」，升级后即生效：会员写一条无图评价得 10 分，带图得 30 分。

### 2. 奖励口径只有一句话

```
reward = basePoints + (带图 ? imagePoints : 0)
```

- **只看有没有图，不看星级**：4 星和 5 星同样对待，规则简单到运营能一句话讲清；
- **只发给会员**：游客评价照常入库、照常展示，`rewardPoints` 返回 0；
- **一条明细只能评一次**，天然幂等，不需要额外的去重表；
- **隐藏 / 删除 / 整单退款都不回收**已发积分——奖励是「鼓励真实分享」，不是可撤销的账；
- 规则停用即刻不发、买家端也不再显示提示，已发的分留在账户里。

### 3. 发放不阻断评价

`CommentService.create` 落库后调 `PointService.grantCommentReward`：

```
评价落库 → 取当前启用规则算奖励 → ensureAccount → earn → 写 pms_comment.reward_points → 写 ums_point_log(type=5)
```

- 发放失败只 `warn`，评价照常成功（评价是主业务，积分是加分项）；
- 只加余额、**不加成长值**（成长值仍只由支付产生，等级口径不被评价稀释）；
- 积分流水新增 `type=5 评价奖励`，`orderNo` 记来源订单，`remark` 记「评价奖励」，H5 流水页可单独筛。

### 4. 三端一致性

| 端 | 改动 |
|----|------|
| 买家 H5 | 评价页顶部提示条「评价可得 10 积分，带图再 +20」、上传图片卡标题旁「带图可多 +20 积分」、提交成功 toast「评价成功，+10 积分」；「我的积分」流水筛选新增「评价奖励」胶囊（进账绿色） |
| 管理端 | 评价页口碑汇总下新增「评价奖励」规则卡（启用标签、当前摘要、文字/带图 chip、买家视角提示、启停开关、编辑入口）+ 规则抽屉（名称/文字奖励/带图奖励/排序/启用 + 买家视角预览 + 内联校验）；评价列表新增「奖励」列（`+10` / `—`） |
| 后端 | 公开 `GET /api/mall/comment-reward`、管理端 `GET/PUT /api/admin/comment-reward-rule`、`POST /api/comments` 返回 `{id, rewardPoints}`、`GET /api/admin/comments` 行新增 `rewardPoints` |

规则停用或奖励为 0 时公开接口 `enabled=false`、文案为空串，H5 整条提示自然消失，不需要前端再判一次。

## 接口

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/api/mall/comment-reward` | 公开提示：`{enabled, basePoints, imagePoints, maxPoints, text}`，无启用规则时各项 0、`text` 空 |
| GET | `/api/admin/comment-reward-rule` | 管理端详情：含停用项与 `previewText`，无记录时 `data: null` |
| PUT | `/api/admin/comment-reward-rule` | 保存（upsert）：`{name, basePoints, imagePoints, enabled, sortNo?}` |
| POST | `/api/comments` | 返回体由 `id` 改为 `{id, rewardPoints}` |
| GET | `/api/admin/comments` | 行新增 `rewardPoints` |
| GET | `/api/member/points/logs` | `type` 支持 `5`（评价奖励） |

校验：名称必填 1~32 字（保存时 trim）、两项奖励各自 0~10000 且不可同时为 0、排序 0~9999、`enabled` 只收 0/1。

## 测试

| 项目 | 变化 |
|------|------|
| 后端单测 | 552 → 578 |
| 管理端单测 | 154 → 172 |
| 买家 H5 单测 | 206 → 214 |
| e2e | 17 套 974 项 → **18 套 1035 项**（新增 `scripts/comment_reward_e2e.py` 61 项） |

新增回归覆盖：公开提示与权限边界、规则六类校验与三形态文案、名称 trim、会员无图/带图发放与余额、成长值不变、`pms_comment.reward_points` 快照、管理端回读、重复评价幂等、游客不发、隐藏不回收、停用不发与恢复后按新规则发放、按 `type=5` 筛选口径。

## 升级说明

- 自动迁移到 **V27**，无需手工操作；
- 升级后规则即为「评价有礼 10 / 20 启用」，如不希望发放，进管理端「评价管理」把右上开关关掉即可；
- 历史评价 `reward_points` 为 0，列表「奖励」列显示 `—`，不追溯补发。

## 不做（v2 或不做）

防刷风控、追评、按星级差异化奖励、评价送成长值、积分商城、隐藏/退款回收已发积分。

## 完整变更

见 [CHANGELOG.md](https://github.com/limengcanyu/yichen-mall/blob/main/CHANGELOG.md#0260---2026-12-22)。
