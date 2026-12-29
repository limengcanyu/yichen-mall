# 易宸商城 YiChen Mall v0.70.0 · 资金日记账与收支对账（钱进来、钱出去、余额三来源一个口径）

> M72 的账户余额只有一个减项：`余额 = 期初 − Σ(采购付款)`。
> 于是两个钱袋子在系统里没有落点——**订单回款**落在 `oms_pay_record`（有渠道、没账户），
> **非采购支出**（房租/水电/工资/物流/办公/营销）**根本没有表**。
> 店主看到「招商银行基本户 49,700」时答不出「这个月卖货收到的 8 万去哪了」。
> 本版把「资金账户」升级成**能当日记账用的现金日记账**：钱进来（回款归户）、钱出去（付款 + 费用）、余额与流水三来源一个口径，并给出按日的期初 / 流入 / 流出 / 期末。

## 一、做了什么

- **`V50__cash_journal.sql`** —— `pms_payment_account` 加 `channel_code`（+ `idx_account_channel`）；`oms_pay_record` 加 `account_id` / `account_name`（+ `idx_pay_record_account`）；新建 `pms_expense`（费用单，单号 `FX + yyyyMMdd + 6 位`）；演示账户绑渠道 `AC0001 = wechat`、`AC0003 = alipay`。
- **四来源余额（唯一算式）**：`余额 = 期初 + 回款净额 − 有效付款 − 有效费用`，三处聚合各自 `COALESCE(..., 0)`。
- **回款按净额归集**：`GREATEST(pay_record.amount − oms_order.refunded_amount, 0)`，只算 `status = 1`、按 `pay_time` 归集；**退款不生成单独流水行**。
- **`GET /{id}/journal?from=&to=`** —— 资金日记账：区间期初 / 流入 / 流出 / 净变动 / 期末 + 逐日 `opening/inflow/outflow/closing`；`from` 早于账户期初日**静默抬到 base**（不报错）、跨度上限 366 天、`to < from` 报中文业务错误。
- **费用域 5 端点** —— `GET /api/admin/expenses`（from / to / keyword / category / accountId / status / 分页 + 区间合计）、`POST`、`PUT /{id}`、**`POST /{id}/void`**（撤销只改状态、原因 ≤100 字、重复撤销幂等）、`GET /{id}`；科目内置 7 类（房租/水电/工资/物流/办公/营销/其他）。
- **`GET /{id}/flows` 加 `source`** —— `0 全部 / 1 付款 / 2 回款 / 3 费用`，行带 `source` / `sourceLabel`；撤销行仍在流水里（灰字 + 删除线 + 撤销原因）。
- **一渠道一账户** —— 账户绑 `channel_code`（mock / wechat / alipay），渠道留空 = 不接收回款；同渠道二次绑定被拒；没绑渠道的回款单列「**未归户回款**」，不计入任何账户余额。
- **归户走 SPI 解依赖方向** —— `yichen-mall-payment` 定义 `spi/PayAccountResolver`，`yichen-mall-server` 实现 `PaymentAccountChannelResolver`；payment 侧 `ObjectProvider` 注入、解析不到只 skip 不阻断支付，写库走自有 `PayRecordMapper.bindAccount`（`account_id IS NULL` 条件更新，重复调用幂等）。
- **管理端「费用支出」页**（`#/expenses`）—— 3 张 KPI（有效费用合计 / 有效笔数 / 已撤销笔数）+ 9 列台账（已撤销行灰字、撤销原因红字）+ 登记抽屉 560px + 撤销原因弹层。
- **资金账户页升级** —— KPI 3 → **6 张**、台账 9 → **10 列**（新增「收款渠道」「已收」「费用」）；详情抽屉重写为 **1240px 两页签**（资金流水 8 列 / 资金日记账逐日表 + 期末=余额红绿 banner）。

## 二、口径（这一版的争议点都在这里）

- **余额不落列、现算**：`余额 = 期初 + 回款净额 − 有效付款 − 有效费用`。撤销付款/费用、订单退款，余额**自动回算**——不写反向流水、不做负数红冲，也不存在「余额列与流水对不上」这种要人工核的账。
- **退款不单独成行**：渠道原路退回，账户账面不会出现退款流出。代价是**跨日退款会回溯历史日记账的期末**——所以日记账是「**当前状态重算**」而不是冻结快照，页尾与设计文档都写明。
- **日记账不锁期**：不引入日结快照表（留 M74），任何一天的数字都按当前状态现算；要「结账锁定」得先有快照。
- **账户余额不是银行余额**：只反映系统登记过的钱（回款已归户 + 付款 + 费用），线下收支没登记就不准。
- **费用合计是区间全店口径**：`totals` 不受 `accountId` / `category` / `status` / `keyword` 影响，页面用「· 全店口径」标注——避免「筛了一个账户却看到全店金额」的误解。
- **撤销不是删除**：行仍在列表里（灰字 + 撤销原因），不计入合计、不参与账户余额；重复撤销幂等返回当前单，不会重复回加。
- **账户名是快照**：费用单里存登记当时的账户名，账户改名不回刷历史单（对账要看当时的凭证）。
- **不动库存**：费用与货无关，既不写库存流水也不影响商品成本；采购到货的成本仍走应付与采购金额口径（M61）。
- **不做**：账户间转账（转账是双边流水，会牵动余额与日记账算法，留 M74）、日结快照与结账锁定、费用科目字典维护、多币种、资金报表导出、按账户的应收/应付勾稽。

## 三、管理端（这一版的坑在列宽和栅格上）

- **列宽按 1280 视口重算**：账户台账 1034 → **926**、费用表 1074 → **980**（超宽会把右侧「详情/编辑/停用」横向滚出可视区，同 M46「7 列塞 672px」的教训）。
- **`.kpi-grid` 从 `repeat(6, minmax(0, 1fr))` 改 `auto-fit minmax(320px, 1fr)`**：原来 6 张硬排一行，第 5、6 张在 1280 布局下被挤出可视区；改后 3 列 2 行。
- **「资金日记账」页签**：5 数卡 + **期末=余额一致**的绿 banner（不一致转红并提示「有未归户/未登记的进出」）+ 逐日 6 列表（无发生额日灰字，区间内没发生额的日子也占一行，保证「日末 = 日初 + 流入 − 流出」严格累加）。
- **费用 KPI 副标题**：空区间兜底为「按筛选区间」，删掉与分页重复的「共 N 条」。

## 四、踩到的三个真缺陷

1. **`Period.getDays()` 是「天数余数」不是总天数**：`from.until(to).getDays() >= MAX_DAYS` 几乎永不触发（`LocalDate.MAX` 转 `Period` 会溢出，压根到不了那步）。`PaymentAccountService.journal` 与 `ExpenseService.assertRange` 两处改 `ChronoUnit.DAYS.between(from, to)`——是单测抓出来的。
2. **注解 SQL 的 `<` 转义分两种，写错哪边都炸**：带 `<script>` 前缀（含 `<if>`）的 `@Select` 走 XML 解析，裸 `<` 会让**应用启动直接 `SAXParseException`**；**不带 `<script>` 的必须写裸 `<`**，写成 `&lt;` 会字面进 SQL 变 `paid_at & lt`，报 `Parameter index out of range`。最终只有 `selectFlows/countFlows/selectRows/countRows` 与 `ExpenseMapper` 两处 `<script>` 块保留 `&lt;`。
3. **撤销端点契约漂移**：前端 `POST /{id}/void`、后端首版写成 `@PutMapping`，真机点出 `405 请求方法不支持` 才发现，已统一为 POST。

## 五、验收证据

- **后端** 1722 → **1765** 单测（`PaymentAccountServiceTest` 33 / `PaymentAccountJournalTest` 9 / `ExpenseServiceTest` 24 / `PaymentAccountBindTest` 4 / `PaymentModuleIsolationTest` 2），九个模块 JaCoCo 门槛 + checkstyle + spotless 全过；`dev.sh rebuild app` 后 Flyway `V50 success=1`。
- **管理端** vitest 675 → **707** 例（49 文件，`utils/cashJournal.spec.ts` 32 例）、`vue-tsc --noEmit` 0 错、eslint 干净、build 通过；H5 未改（291 例）。
- **第 49 套 `scripts/cash_journal_e2e.py` 113 项**并入 `ci-e2e.sh`（累计 **49 套 3411 项**），连跑两次 113/113；第 48 套 `payable_account_e2e.py` 仍 101/101（`Flow` 保留 `paymentId`/`supplierName` 别名，未改断言即绿）。
- **真机**：登记房租 3,000（FX20261229000002）→ 账户余额 50,000 → 47,000 → 日记账期末 47,000 且绿 banner 一致 → 撤销「租金重复登记」→ 余额与期末都回 50,000。

## 六、截图

- `docs/screenshots/admin-payment-accounts.png` —— 6 张 KPI + 10 列台账 + 未归户双段 banner + 五段口径
- `docs/screenshots/admin-payment-accounts-ledger.png` —— 台账特写（收款渠道 / 已收 / 已付 / 费用 / 余额）
- `docs/screenshots/admin-payment-create-account.png` —— 新建账户（含「收款渠道」字段与新余额公式提示）
- `docs/screenshots/admin-payment-accounts-detail.png` —— 详情抽屉「资金流水」（费用行 + 撤销行灰字）
- `docs/screenshots/admin-payment-accounts-journal.png` —— 详情抽屉「资金日记账」（5 数 + 期末一致 banner + 逐日表）
- `docs/screenshots/admin-expenses.png` —— 费用支出页（3 KPI + 9 列 + 已撤销行）

详见 `docs/设计_M73-资金日记账与收支对账.md`。
