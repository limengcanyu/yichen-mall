# 易宸商城 YiChen Mall v0.27.0

发布日期：2026-12-22 · Tag：`v0.27.0`

> 主题：**会员签到** —— 每天点一下领积分，连签满一轮再拿额外奖励；规则后台一处可改，停不停、发多少都由运营决定。

## 亮点

### 1. 一张规则表 + 一张签到流水

`V28__member_sign_in.sql`：

| 表 | 说明 |
|----|------|
| `mkt_sign_in_rule` | `name`（≤32，仅后台可见）/ `base_points`（每日基础）/ `cycle_days`（连签周期 1~30）/ `cycle_bonus`（满一轮额外）/ `sort_no` / `enabled` |
| `ums_member_sign_in` | 每人每天一行，唯一键 `uk_sign_in_member_date(tenant_id, member_id, sign_date)`；落 `continuous_days` 与三个积分快照（`base_points` / `bonus_points` / `reward_points`） |

种子「每日签到 5 / 7 / 20 启用」，升级后即生效：每天签一次得 5 分，连签第 7 天再 +20。

### 2. 签到口径只有一句话

```
reward = basePoints + (continuousDays % cycleDays == 0 ? cycleBonus : 0)
```

- **自然日按东八区算**：`ZoneId.of("Asia/Shanghai")` 显式指定（配置键 `yichen.mall.sign-in.zone`），不跟随容器时区；
- **连续天数只查昨天一条**，有昨天就 `+1`、没有就从 1 重新开始，不需要扫全表；
- **只加积分余额，不加成长值**：签到是活跃奖励，不能用来刷等级；
- **重复签到由唯一键兜底**，同一天第二次直接拒绝并提示「今天已经签到过了」；
- **发放失败只 `warn`**：记录保留、快照收敛为 0，签到本身照常成功。

### 3. 三端同一套口径

- 公开规则：`GET /api/mall/sign-in/rule` → `{enabled, basePoints, cycleDays, cycleBonus, maxDailyPoints, text}`，停用时各项 0、`text` 为空，买家端整条提示自动消失；
- 买家面板：`GET /api/member/sign-in` → 规则 + `today`（东八区日期串）+ `todaySigned` + `continuousDays` + `totalDays` + `todayPoints` + `nextPoints` + `nextBonusDays` + `monthSignedCount` + `monthDates`；
- 签到：`POST /api/member/sign-in` → 本次实得积分与新的连续天数；
- 管理端：`GET/PUT /api/admin/sign-in-rule` → 规则全字段 + `maxDailyPoints` + `previewText` + `todayCount`（今日已签人数）。

文案只有一处实现（`SignInService.textOf`），管理端预览与买家端提示同源，三种形态：

| 配置 | 文案 |
|------|------|
| 双奖励 | 每天签到 +5 积分，连签 7 天再 +20 |
| 只有基础 | 每天签到 +6 积分 |
| 只有周期 | 连签 5 天可得 10 积分 |

### 4. 管理端：会员页顶部规则卡

在「会员」页顶部加一张「每日签到」卡：启用标签、摘要（单日最多 N 积分）、四枚 chip（每日基础 / 连签 N 天额外 +N / 买家看到文案 / 今日已签 N 人）、启停开关、编辑抽屉。

抽屉里改完即时预览买家看到的那句话，两项奖励都填 0 直接标红并禁用保存；保存后卡片立即刷新，不用重进页面。

### 5. 买家 H5：签到页 + 我的页入口

- `/sign-in` 页：规则提示条 → 签到大按钮（未签显示「+N 积分」、已签变灰显示实得分）→ 连签进度格（周期末格带奖励角标、当前格描边）→ 本月日历（已签实心靛蓝、今天内描边）→ 游客登录引导；
- 「我的」页菜单紧跟「全部订单」加「每日签到」入口，右侧显示「今日已签」或「+N 积分」；
- 「我的积分」流水筛选加「签到奖励」（`type=6`），签到流水一眼可筛。

日历与连签**全部按后端返回的 `today` 字符串锚定**，不用 `new Date()` 算今天，避免设备时区把日期算错一天。

## 接口变更

| 接口 | 说明 |
|------|------|
| `GET /api/mall/sign-in/rule` | 公开，规则与文案；停用时各项 0 |
| `GET /api/member/sign-in` | 会员，签到面板 |
| `POST /api/member/sign-in` | 会员，签到 |
| `GET /api/admin/sign-in-rule` | 管理端，规则 + 预览文案 + 今日人数 |
| `PUT /api/admin/sign-in-rule` | 管理端，保存规则（`enabled` 收 0/1） |

校验：名称 1~32 字、`basePoints` / `cycleBonus` 0~10000 且**不可同时为 0**、`cycleDays` 1~30、`sortNo` 0~9999。

## 升级说明

- 执行 `./scripts/dev.sh start` 后 Flyway 自动应用 `V28`，无需手工建表；
- 种子规则默认启用，升级后买家端立刻出现签到入口；不想开就在管理端把开关关掉；
- 历史无签到数据，`ums_member_sign_in` 从空开始，已有会员的连签从第一次签到重新计算。

## 测试

| 范围 | 结果 |
|------|------|
| 后端单测 | 578 → **595**（`SignInServiceTest` 17 条） |
| 管理端单测 | 172 → **193**（`signIn.spec.ts` 21 条） |
| 买家 H5 单测 | 214 → **238**（`signIn.spec.ts` 27 条） |
| 端到端回归 | **19 套 1113 项**（新增 `scripts/sign_in_e2e.py` 77 项） |

## 已知边界

不做：补签卡、签到排行榜、签到送券 / 送成长值、多阶梯周期奖励、签到提醒推送、作弊检测。这些等有真实运营诉求再加。
