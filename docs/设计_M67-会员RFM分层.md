# 设计 · M67 会员 RFM 分层（纯读 · 零建表零索引）

> 版本：v0.64.0（设计阶段 M67-0）
> 前置：M32 会员等级与积分（`ums_point_account.growth`、`MemberLevelService.levelOf` 现算等级）、M26 运营看板（`oms_order.idx_pay_time`、区间口径 `DashboardRange`）、M66 库存周转（`{30,90,180}` 三档窗口的既有惯例）
> 关联文档：`docs/设计_M32-会员等级与积分.md`、`docs/设计_M26-运营看板.md`、`docs/设计_M66-库存周转与呆滞分析.md`

## 一、为什么做

会员域现在有三块能力，但都在回答「这个会员积累了什么」，没有一个回答**「他还值不值得再花钱」**：

- **M32 会员等级只看成长值**：`growth` 是**累计值**，一次大额消费就能永久把会员推到 GOLD。它区分不了「半年前买过一单 3000 元」和「每月都买 300 元」——两者成长值可能接近，但一个是即将流失的大客、一个是稳定复购的中客。
- **M32 积分只看余额**：积分是「还没花掉的激励」，与购买活跃度无关；签到还能刷积分，所以积分高不代表消费高。
- **M34 签到只看活跃登录**：签到是「有没有来」，不是「有没有买」。
- **M26 看板只看流量**：GMV / 净 GMV / 热销 Top 5 / 新增会员都是**店铺整体**口径，答不出「这 500 个会员里，哪 20 个贡献了 60% 的净额、哪 200 个已经三个月没来了」。
- **M41 跨店看板是店铺维度**，不是客户维度。

`ums_member` 里其实已经躺着 `last_login_at`，但**「最近一次购买」这个最有价值的字段从来没被算过**——它必须从 `oms_order.pay_time` 推。

M67 补一层**会员 RFM 分层**：给定窗口（30 / 90 / 180 天），为每个会员算 R（最近一次购买距今天数）、F（窗口内有效购买笔数）、M（窗口内净消费金额），按店铺自身的中位数切成 8 个经典分群，外加一个「本期未消费」群，给出「这个群该做什么」。**纯读：零建表、零加列、零索引、零缓存。**

## 二、范围

做：

- 三个窗口 `days ∈ {30, 90, 180}`（非法值回落 90），窗口 `[now − days, now)` 按 `oms_order.pay_time` 归集。
- R / F / M 三值与**中位数阈值**（阈值随窗口内数据现算，并下发真实数值）。
- 经典 8 分群（重要价值 / 重要保持 / 重要发展 / 重要挽留 / 一般价值 / 一般保持 / 一般发展 / 一般挽留）+ **第 9 群「本期未消费」**。
- 3 个管理端只读端点：分群汇总、群内会员清单、单会员画像（含近 N 月净额与最近订单）。
- 管理端新页「会员分群」（`#/member-rfm`）+ 分群清单抽屉 + 单会员画像抽屉 + 纯函数与单测。

不做（明确不排期）：

- 自定义分群规则 / 标签体系 / 人群圈选与保存。
- 触达动作本身（发短信、发券、推送）——只给「建议动作」文案，不发送、不建任务。
- 1~5 分制 RFM 打分、雷达图、散点图、图表库。
- 分群迁移矩阵（本期群 vs 上期群）、历史快照与趋势。
- 流失概率预测、CLV 模型、机器学习。
- 导出（M52 导出中心未纳入本主题）。
- 跨租户客户汇总（子店客户是店内客户，同 M39）。
- 分群结果落表（不建 `mkt_member_segment`，全部现算）。
- 读缓存（加缓存会让「刚下单的会员不进群」成为新坑，同 M63/M66 结论）。

## 三、模块归属

放 `yichen-mall-server` 的新包 `com.yichen.mall.rfm`，理由与 M26 看板、M66 库存周转一致：

- 需要同时读**会员域**（`ums_member`）与**交易域**（`oms_order`、`oms_order_item` 不需要）。`yichen-mall-member` 依赖 `yichen-mall-trade`（`member → trade → product`），把跨域聚合塞进 member 会让「会员模块」反向承担交易报表职责；放 server 谁都不用改依赖方向（server 已依赖 member / trade / product / payment / comment）。
- 新增只读 Mapper `MemberRfmQueryMapper` 放 `yichen-mall-server/.../rfm/mapper/`，被 `MybatisPlusConfig` 的 `@MapperScan("com.yichen.mall.**.mapper")` 覆盖，无需改配置。
- Mapper 只读、零 UPDATE；租户条件由 `TenantLineInnerInterceptor` 自动追加（M43 R1：**禁止手写 tenant 条件**）。
- 会员等级的 `levelName` 复用 `MemberLevelService.levelOf(growth)`（trade），不另写一套档位判断；画像的 `growth/points` 复用 `PointService.view(memberId)`。

## 四、数据模型

### 4.1 无 DDL（schema 停在 V46）

不复用 `DashboardRange`（它只认 1/7/30，是本版之外的第三套档位）；RFM 自己的 `normalizeDays` 收 `String` 自解析，只在 `{30, 90, 180}` 内取值，其余（含 `abc`、`7`、空）回落 90。

查询形态与索引：

```sql
-- 一次窗口聚合（活跃会员的唯一数据源）
SELECT user_id, COUNT(*) AS order_count,
       SUM(pay_amount - refunded_amount) AS net_amount,
       MAX(pay_time) AS last_pay_time
FROM oms_order
WHERE deleted = 0 AND pay_time IS NOT NULL
  AND pay_time >= #{start} AND pay_time < #{end}
  AND (pay_amount - refunded_amount) > 0
GROUP BY user_id
```

- 走 `oms_order.idx_pay_time(pay_time, status)`（M26 `V20` 建）做范围扫，`user_id / pay_amount / refunded_amount` 回表后在临时表聚合。演示库与 10 万会员以内的单店量级完全够用，**本版不加索引**；若以后订单量级上去，再评估 `V47 (pay_time, user_id, pay_amount, refunded_amount)` 覆盖索引（届时必须补 EXPLAIN 证据，不预先埋）。
- 会员资料一次查全量 `SELECT id, phone, nickname, status, created_at FROM ums_member WHERE deleted = 0`（演示库几十行、单店几千行），与聚合结果在 Java 里 join，**不做逐会员 N+1**；群内清单再按上一步结果切片（内存），不再发第二条 SQL。
- 单会员画像的月净额分桶用 `LEFT(pay_time, 7)`（**不用 `DATE_FORMAT`**：M63 已踩过 `DATE_FORMAT(...,'%Y-%m')` 被租户插件判 500，`month` 还是 MySQL 关键字，别名统一 `monthKey`）。

### 4.2 统计口径（唯一算法，写在 `RfmService`）

**窗口**：`end = now`，`start = end.minusDays(days)`，左闭右开。

**有效订单**（计入 F 与 M 的唯一条件）：

```
deleted = 0
AND pay_time IS NOT NULL            -- 取消 / 超时单 pay_time 为空，天然排除
AND pay_time ∈ [start, end)
AND pay_amount - refunded_amount > 0 -- 净额 > 0 才算一次有效购买
```

- **为什么用「净额 > 0」而不是「status 白名单」**：状态枚举会随业务扩展（现在 1/2/3/5/6 都可能带 `pay_time`），而「净额 > 0」直接表达业务语义「这次购买真的留下了钱」。**全退款单**（`refunded_amount = pay_amount`）既不加 F 也不加 M；部分退款单按净额计入，F 记 1 笔。
- **M 含运费**：`pay_amount = total − promotion − coupon − points + freight`，所以净额与「订单实付」口径一致（运营直觉），本版不拆运费。与 M26 GMV 的差别只在「扣退款、按人分组」。
- **F/M 都只算窗口内**：窗口外买过的老客在本期就是 `LAPSED`，他的历史价值不在本期统计里（要看历史请换更长窗口，不叠加多窗口）。

**R**：`ChronoUnit.DAYS.between(lastPayTime.toLocalDate(), now.toLocalDate())`，即**自然日差**（今天买过 = 0，昨天买过 = 1）。不用「精确小时差」，否则「昨晚 23 点买」会在早上显示 0 天、晚上显示 1 天，运营看不懂。

**阈值（中位数，Java 现算）**：对**活跃会员集合**分别取 R / F / M 的中位数（偶数个取中间两个的平均，R 与 F 四舍五入到整数、M 保留 2 位）。

- R 判定：`rDays <= rThreshold` → **R 近**（1），否则 R 远（0）。
- F 判定：`orders >= fThreshold` → **F 高**（1），否则 F 低（0）。
- M 判定：`netAmount >= mThreshold` → **M 高**（1），否则 M 低（0）。
- 边界一律用 `<=` / `>=`（含等号），同一数值的会员落在同一侧，可复现。
- **小样本退化是刻意接受的**：若多数人只买过 1 单，`fThreshold` 会等于 1，于是所有活跃会员都算「F 高」——F 维度暂时无区分度。**不改成强制分位**（那会把小样本拍成 0 或 1 的假区分），而是把真实阈值下发到页面说明条，让运营看见「此刻高频线 = 1 单」。同一处理适用于 R（全员 R 相同）与 M（金额全相同）。

**分群映射**（R近/F高/M高 三位，顺序判定，无歧义）：

| code | 名称 | R | F | M | 建议动作（`actionOf` 唯一实现） |
|---|---|---|---|---|---|
| CHAMPION | 重要价值客户 | 近 | 高 | 高 | 重点维护：新品首发与专属权益优先给他 |
| LOYAL | 重要保持客户 | 远 | 高 | 高 | 该回访了：买得多但最近没来，发回归券 |
| POTENTIAL | 重要发展客户 | 近 | 低 | 高 | 提频：客单价高但只买一次，做搭配推荐 |
| AT_RISK | 重要挽留客户 | 远 | 低 | 高 | 优先挽留：大额客户正在流失，人工跟进 |
| VALUE | 一般价值客户 | 近 | 高 | 低 | 提客单：来得勤但买得便宜，做加价购 |
| KEEP | 一般保持客户 | 远 | 高 | 低 | 低成本唤醒：批量发券，不必人工 |
| DEVELOP | 一般发展客户 | 近 | 低 | 低 | 培养习惯：引导第二次购买 |
| HIBERNATE | 一般挽留客户 | 远 | 低 | 低 | 不投入：自然流失，仅纳入大促群发 |
| LAPSED | 本期未消费 | — | — | — | 唤醒：本期一单未下，按注册时间从新到旧触达 |

- `segments` 数组顺序**恒定**为上表顺序（CHAMPION → … → HIBERNATE → LAPSED），前端不排序、不猜。
- `LAPSED` 的 `rDays` 为 null、`orders = 0`、`netAmount = 0.00`，且**不参与中位数计算**（否则一堆 0 会把阈值拉到底）。

### 4.3 与既有口径的边界

- **与 M26 GMV**：GMV 含退款、按店铺汇总；RFM 的 M 扣退款、按人分组。两者**不可互校**，文档与页面都不做对数。
- **与 M32 成长值**：`growth` 是累计且整单退款才扣回；RFM 按窗口净额。一个会员可能 `growth` 很高但本期 `LAPSED`，这是正常且有意义的（页面不报警、不校验）。
- **与 M66 销量**：M66 明确「销量不回退」（同 `pms_spu.sold_count`）；RFM 的 F/M 扣退款。两者口径不同，各自页面写明，不合并成「一个销量口径」。
- **游客不算会员**：`oms_order.user_id` 为游客会话 id 的订单不进入任何会员的 RFM（游客没有 `ums_member` 行，聚合结果按会员表对齐时自然丢弃）。
- **禁用会员照常参与**：`status = 0` 的会员仍计入统计与清单（标出状态），否则「禁用一堆人」会让历史金额凭空消失。

## 五、流程与不变量

### 5.1 一次 summary 请求的数据流

1. `normalizeDays(days)` → `{30, 90, 180} → 自身`，其余 → 90。
2. 一次窗口聚合（4.1 的 SQL）拿到 `List<MemberOrderAgg(userId, orderCount, netAmount, lastPayTime)>`。
3. 一次全量会员资料查询（id / phone / nickname / status / created_at）。
4. Java 侧：活跃集合 = 聚合结果 ∩ 会员表（会员被逻辑删则丢弃）；算 R（自然日差）；算三阈值。
5. 逐会员分类 → 9 个桶计数与净额累加 → 组装 `segments`（含 `memberPercent / amountPercent / avgAmount / action`）。
6. `memberTotal / activeCount / lapsedCount / amountTotal / avgAmount` 一并算出，`avgAmount = amountTotal / activeCount`（无活跃会员时为 null，**不写 0.00**，同 M61「空 ≠ 0」）。

`members` 清单与 `profile` 走同一套 `snapshot(days)` 结果，**同一请求内不重复查询窗口聚合**；两个接口与 summary 各自独立调用（无跨请求缓存）。

### 5.2 不变量（e2e 逐条断言）

- `activeCount + lapsedCount = memberTotal`，且 `Σ segments[].memberCount = memberTotal`。
- `Σ segments[].netAmount = amountTotal`（分币级相等，两位小数）。
- 每个活跃会员恰好属于 1 个分群（8 群互斥且完备），`LAPSED` 与 8 群互斥。
- `amountPercent` / `memberPercent` 为 1 位小数，分母非 0；`amountTotal = 0` 时全部 `0.0`（不是 null）。
- `thresholds` 三项要么全有值（activeCount > 0），要么全为 null（activeCount = 0）。
- `rDays >= 0`；`orders >= 1`；`netAmount > 0`（活跃会员三条恒成立）。
- 群内清单的 `netAmount` 降序、同额按 `rDays` 升序、再按 `memberId` 升序（排序键整串可复刻，M66 的 e2e 教训）。

### 5.3 边界与幂等

- 纯读，重复调用结果一致（仅 `now` 前进会让 `rDays` 与窗口边界漂移，属预期；e2e 用「范围断言」而非精确天数值钉当天边界）。
- 空库 / 无任何已支付订单：`activeCount = 0`、`lapsedCount = memberTotal`、`amountTotal = 0.00`、`avgAmount = null`、`thresholds` 全 null、8 群 memberCount 全 0、`LAPSED` 独占 —— 接口 200，不报错。
- `days = abc / 7 / 0 / -1` → 90；`limit = 0 / 999 / abc` → 20，`limit > 50` 收 50。
- `segment` 未知或空 → `CHAMPION`（不报错，前端下拉不会传脏值）。
- `months` 只认 `{3, 6, 12}`，其余回落 12；点集**恒等于 months 个**（空月补 `0.00`）。
- 画像对不存在 / 已删会员 → 业务错误「会员不存在」；对本期内无购买的会员 → `segment = LAPSED`、`rDays = null`、`orders = 0`、`netAmount = 0.00`，**不报错**（运营要能从画像进到任何一个会员）。
- 权限：三个端点全 `/api/admin/**`（仅 ADMIN），无公开版本。

## 六、接口

三个端点，全部挂在新增的 `AdminMemberRfmController`（`/api/admin/members/rfm`，`@Tag(name = "管理端-会员分群")`，逐个 `@Operation` + `@Parameter` + DTO `@Schema`）。

### 6.1 `GET /api/admin/members/rfm/summary?days=90`

```
{
  "days": 90, "label": "近 90 天",
  "start": "2026-09-27T10:20:00", "end": "2026-12-26T10:20:00",
  "memberTotal": 521, "activeCount": 137, "lapsedCount": 384,
  "amountTotal": 128340.50, "avgAmount": 936.79,
  "thresholds": { "rDays": 23, "fOrders": 1, "mAmount": 268.00 },
  "segments": [
    { "code": "CHAMPION", "name": "重要价值客户", "memberCount": 12, "memberPercent": 8.8,
      "netAmount": 52310.00, "amountPercent": 40.8, "avgAmount": 4359.17,
      "action": "重点维护：新品首发与专属权益优先给他" },
    ...
    { "code": "LAPSED", "name": "本期未消费", "memberCount": 384, "memberPercent": 73.7,
      "netAmount": 0.00, "amountPercent": 0.0, "avgAmount": 0.00,
      "action": "唤醒：本期一单未下，按注册时间从新到旧触达" }
  ]
}
```

- `label` 由 `RfmService.label(days)` 唯一产出（「近 30 / 90 / 180 天」）。
- `thresholds` 全 null 表示无活跃会员（页面走空态文案，不显示 `0 天 / 0 单`）。

### 6.2 `GET /api/admin/members/rfm/members?segment=&days=&limit=`

```
{
  "segment": "AT_RISK", "days": 90,
  "items": [
    { "memberId": 12, "phone": "13900008888", "nickname": "演示会员", "status": 1,
      "levelName": "白银会员", "rDays": 71, "orders": 1, "netAmount": 3120.00,
      "lastPayTime": "2026-10-16T09:12:00" }
  ]
}
```

- 排序：`AT_RISK` 等 8 群按 `netAmount desc → rDays asc → memberId asc`；`LAPSED` 按 `createdAt desc → memberId desc`（新注册未买的优先触达）。
- `levelName` 由 `MemberLevelService.levelOf(growth)` 现算，growth 从 `ums_point_account` 左连接（无账户行按 0 = 普通会员）。

### 6.3 `GET /api/admin/members/rfm/members/{id}/profile?days=90&months=12`

```
{
  "memberId": 12, "phone": "13900008888", "nickname": "演示会员", "status": 1,
  "levelName": "白银会员", "growth": 3120, "points": 420,
  "segment": "AT_RISK", "segmentName": "重要挽留客户",
  "rDays": 71, "orders": 1, "netAmount": 3120.00,
  "thresholds": { "rDays": 23, "fOrders": 1, "mAmount": 268.00 },
  "months": [ { "month": "2026-01", "netAmount": 0.00 }, ... 恒 12 个 ],
  "recentOrders": [
    { "orderNo": "SO202612260001", "payTime": "2026-12-26T09:00:00",
      "payAmount": 120.00, "refundedAmount": 0.00, "status": 3, "statusLabel": "已完成" }
  ]
}
```

- `recentOrders` 最近 **10** 单，`pay_time desc → id desc`，**含已退款单**（让运营看到退款事实），`statusLabel` 取 `OrderStatus.getLabel()`（管理端口径，同 M46 结论），不另写映射。
- 月点集用 `LEFT(pay_time, 7)` 分桶，只统计净额 > 0 的订单（与 F/M 同一口径），点集恒 `months` 个。

## 七、管理端

### 7.1 新页「会员分群」`views/MemberRfm.vue`（`#/member-rfm`，路由挂在 `member-levels` 之后）

- 页头：30 / 90 / 180 三档胶囊（记忆 `localStorage.yichen_rfm_days`）+ 刷新按钮。
- 4 张 KPI：会员总数 / 本期有消费 / 本期净额 / 人均消费（`avgAmount` 为 null 显示 `—`）。
- 阈值说明条 `.rfm-threshold`：`近 = 最近 {rDays} 天内买过 · 高频 ≥ {fOrders} 单 · 高价值 ≥ ¥{mAmount}`；无活跃会员时整条显示「本期暂无消费数据，阈值不可算」。
- 9 张分群卡（3×3 网格）：群名 + `memberCount`（占比）+ `netAmount`（占比）+ `action` 一行文案；卡片左侧色条按群语义着色（`segmentTone`），`LAPSED` 灰色。点卡 → 分群清单抽屉。
- 页尾口径说明四行：窗口按支付时间、净额扣退款且含运费、阈值取中位数、量小则阈值退化。

### 7.2 分群清单抽屉 `components/MemberRfmSegmentDrawer.vue`（720px）

- 头部：群名 + 「{n} 人 · 净额 ¥{x}（{p}%）」+ 建议动作。
- 表格 7 列：手机号 / 昵称 / 等级 / R（天）/ 单数 / 净额 / 最近购买；`LAPSED` 的 R 列显示 `—`、时间列显示注册时间并标注「未消费」。
- 点行 → 打开画像抽屉（先关清单抽屉再开画像，避免叠加，同 M56 `openReceipt` 结论）。

### 7.3 画像抽屉 `components/MemberRfmProfileDrawer.vue`（620px）

- 头部：昵称 + 手机 + 状态胶囊 + 分群胶囊 + 等级名。
- 三数卡：R（`rDays` 天，附「阈值 {rDays}」对照）/ F（`orders` 单）/ M（`netAmount`，缺值 `—`）。
- 12 月 CSS 柱（复用 M66 的 `barHeights` / `maxMonthAmount` 思路，全 0 显示「近 12 个月没有消费」）。
- 最近 10 单表：单号 / 支付时间 / 实付 / 已退 / 状态（已退 > 0 的金额标红）。

### 7.4 纯函数 `utils/memberRfm.ts`（约 12 个）+ `memberRfm.spec.ts`（12 例）

`segmentLabelOf` / `segmentTone` / `segmentTagType` / `percentText` / `amountOrDash` / `rDaysText`（null → `—`）/ `thresholdText`（null → 空态句）/ `segmentSummaryText` / `maxMonthAmount` / `barHeights` / `profileOrderHint`（给出「该做什么」的一句话）/ `segmentGridOrder`（保证 3×3 顺序恒定）。

金额格式化走 `money.ts` 的 `formatAmount`，缺失值必须先判 null 再渲染 `—`（M61 的 `formatMoney` 教训：`formatAmount` 会把 null 渲染成 `0.00`）。

### 7.5 `src/api.ts` 追加

`RfmThreshold` / `RfmSegmentRow` / `RfmSummary` / `RfmMemberRow` / `RfmMemberList` / `RfmMonthPoint` / `RfmRecentOrder` / `RfmProfile` 八个类型 + `adminMemberRfmSummary(days)` / `adminMemberRfmMembers({segment, days, limit})` / `adminMemberRfmProfile(memberId, days, months)` 三个方法。

## 八、测试与验收

目标：

- **后端单测**：`RfmServiceTest` 约 18 例（`normalizeDays` 三档与回落、窗口边界左闭右开、净额 0 全退单不计入 F/M、自然日差 R（今天 0、昨天 1）、中位数奇数/偶数、阈值含等号、8 群映射全覆盖 + LAPSED 互斥、空数据全 null 阈值、`avgAmount` 分母 0 为 null、月点集恒 months 且补 0、清单三种排序键、`segment` 未知回落 CHAMPION、`limit` 归一、`label` 文案）；`AdminMemberRfmControllerTest` 约 5 例（权限、参数自解析、`profile` 三参传递、不存在会员报「会员不存在」、OpenAPI 注解存在）。
- **管理端**：`memberRfm.spec.ts` 12 例；`npx vitest run` 全绿、`npm run lint`、`npx vue-tsc --noEmit`、`npm run build` 四项通过。
- **第 43 套 e2e** `scripts/member_rfm_e2e.py` 约 65 项：自建 5 个会员（R近F高M高 / R远F高M高 / R近F低M高 / R远F低M高 / R近F低M低），逐会员走真实下单→支付，SQL 前移 `pay_time` 把 R 打进「近 / 远」两侧 → 断言五个人分别落在预期群（阈值可预期：5 个会员中位数第 3 个）→ 汇总恒等式（`active + lapsed = total`、`Σ群人数 = total`、`Σ群净额 = total`）→ 阈值含等号边界 → 全退单不进 F/M（造一单退款验证 F 不增、净额不增）→ 部分退款按净额计（断言净额 = 实付 − 已退）→ `days` / `segment` / `limit` / `months` 四处归一 → 清单排序键整串复刻 → 画像月点集与最近订单 → 权限（三读口 401/403）→ 清场（删订单链 / 会员 / 积分账户），断言汇总回本套基线。
- **反向证明**：把「净额 > 0」临时改成「净额 >= 0」，全退单被计入 F → 该条断言必红（退出码 1）；把 `<=` 改成 `<` 让阈值边界会员换群 → 分群断言必红。
- 全量 `mvn -B clean verify` + 管理端四连 + H5 三连（本版不碰 H5）+ 全量 **43 套** e2e + docs-site build + 截图两张（分群页 + 画像抽屉）。

预估规模：后端 **5 个文件**（新 5：`MemberRfmRows`（聚合行） / `MemberRfmViews`（响应 DTO） / `MemberRfmQueryMapper` / `RfmService` / `AdminMemberRfmController`）+ 2 个测试文件；管理端 **5 个文件**（新 4：`MemberRfm.vue` / `MemberRfmSegmentDrawer.vue` / `MemberRfmProfileDrawer.vue` / `memberRfm.ts` + `memberRfm.spec.ts`；改 2：`api.ts` / `router.ts`）；e2e 1 脚本 + `ci-e2e.sh` 3 处（注释「四十三套」、`开始 43 套`、`run "会员分群"`）；**零 DDL**（schema 停在 V46）。

### 落地实况（v0.64.0，与预估的偏差）

- **后端 5 文件 + 2 测试文件**：`rfm/dto/MemberRfmRows`（4 个位置映射 record）/ `rfm/dto/MemberRfmViews`（8 个响应 record，全字段 `@Schema`）/ `rfm/mapper/MemberRfmQueryMapper`（5 个只读 `@Select`）/ `rfm/service/RfmService` / `rfm/controller/AdminMemberRfmController`；单测 **25 例**（Service 20 + Controller 5），全绿、`spotless:check` 0 violations。
- **M67-1b 补了一个设计漏掉的字段**：§7.2 要求「未消费会员在时间列显示注册时间」，但 `MemberRowView` 初版只有 `lastPayTime`，LAPSED 群时间列全空。补 `createdAt` + 私有 `timeTextOf(LocalDateTime)`，`viewOf` 与 `lapsed` 两处构造点填 `timeTextOf(member.createdAt())`。教训：**「列要显示什么」要在设计阶段落到字段级**，否则前端只能拿空值凑。
- **管理端 9 文件**：`utils/memberRfm.ts`（13 纯函数）+ `memberRfm.spec.ts`（13 例）+ `views/MemberRfm.vue` + `components/MemberRfmSegmentDrawer.vue`（720px）+ `components/MemberRfmProfileDrawer.vue`（620px），改 `api.ts`（8 类型 + 3 方法）/ `router.ts` / **`views/Layout.vue`（手写 `menus` 数组，不是路由生成）**；管理端全量 **43 文件 560 例**全绿，lint / `vue-tsc --noEmit` / build 通过；4 张截图（页面 / 清单 / 画像 / LAPSED）。
- **第 43 套 e2e 62 项**（预估约 65 → 实际 62，但覆盖面更宽）：会员从预估的 5 个扩到 **9 个**（8 个分别买单 + 1 个不消费），否则九群只覆盖 3~4 个、阈值又会因样本太少退化成「全员同群」。实际落点：CHAMPION / LOYAL / POTENTIAL / AT_RISK / KEEP / DEVELOP / HIBERNATE / LAPSED **8 群同时有样本**，`VALUE` 本套无（阈值组合决定，不强凑）。
- **金额断言从「按单价算」改成「按 mapper 同口径 SQL 现算」**：演示数据里「满减」活动是启用的（满 500 减 80），自建 SKU 单价 1000 的订单实付 **920**，首版按 `1000 × 件数` 断言，四处金额全红。改成先按 mapper 同一条口径用 SQL 现算该会员的 F / M / R，再与接口逐项比 —— 既躲开满减干扰，也真正咬住了「全退不进 F、部分退款按净额」这两条主口径（对比：`B` 会员实付 100 退 70 → 净额 30 且仍计一次 F）。
- **反向证明**：把 `orderAggBetween` 的 `(pay_amount - COALESCE(refunded_amount, 0)) > 0` 临时改成 `>= 0`（让全退单混进 F），脚本立刻红 4 条（基线阈值复刻、8 人口径、全退不计 F、阈值中位数），回滚后 62/62 —— 说明断言咬的是口径，不是数字巧合。
- 全量验收：`mvn -B clean verify`（**1575 单测 / 行 86.34% / 分支 73.96%**）+ 管理端四连（560 例）+ H5 291 不碰 + **43 套 2864 项** e2e 全绿 + 4 张截图。

## 九、边界与风险

- **中位数在小样本下退化**：`fThreshold = 1` 时全员 F 高，分群实际只由 R 与 M 决定。这不是 bug，但页面必须显示真实阈值，否则同一个「重要价值客户」在不同店、不同窗口含义完全不同。
- **阈值随窗口漂移，分群不可跨窗口比较**：30 天窗口的「重要价值客户」和 180 天窗口的不是同一批人。页面切换窗口时**整页重算**，不保留上一窗口的群名对照，也不做迁移提示。
- **R 以 `now` 为基准**：跨零点会让同一会员 `R` 从 0 变 1，属预期；e2e 不断言精确天数值，只断言「落在阈值哪一侧」，并对同一响应内的 `rDays` 与阈值做关系断言（`rDays <= rThreshold` 等价于分群里的「R 近」）。
- **`pay_amount − refunded_amount` 依赖退款回写及时**：退款金额只在退款完成时写 `refunded_amount`（M11/M12 既有逻辑），所以「退款中」的单在本版仍算全额有效。这是刻意的（钱还没退），页面口径句要写明。
- **演示库几乎全是 LAPSED**：现有演示会员很少、订单集中在 1 个会员，页面会大量落在「本期未消费」。M67 收口要做演示造数（多会员 × 跨窗口订单），否则截图与验收没有说服力。
- **性能**：一次 `GROUP BY user_id` 加两次全表读（会员表、积分账户表），单店 10 万会员内可接受；**不加缓存**，因为运营刚下单就想在页面上看到这个人，缓存会制造「数据不对」的错觉（同 M63/M66 结论）。
- **隐私**：清单只下发手机号与昵称（管理端本来就有），不导 CSV、不下发收货地址；游客订单不进本版任何统计。
