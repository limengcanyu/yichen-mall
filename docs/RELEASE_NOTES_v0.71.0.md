# 易宸商城 YiChen Mall v0.71.0 · 账户间转账与资金调拨（自己的钱在自己账户之间搬）

> M73 之后，账户能收（订单回款归户）、能付（采购付款）、能记费用，余额和流水终于对得上。
> 但**自己的钱在自己账户之间搬**没有落点：提现到银行卡、从银行取现进备用金、把支付宝余额转回基本户——
> 以前只能「撤销后重登」，或者干脆不记，于是某个账户的余额永远差一截。
> 本版补上资金账户的**第五条腿**：一张转账单覆盖双边，全店余额合计不变，撤销只改状态、两侧自动回补。

## 一、做了什么

- **`V51__cash_transfer.sql`** —— 新建 `pms_cash_transfer`（`transfer_no` = `ZZ + yyyyMMdd + 6 位` / `from_account_id` + `from_account_name` 快照 / `to_account_id` + `to_account_name` 快照 / `amount` / `transfer_date` / `handler` / `status`（0 有效 / 1 已撤销）/ `void_reason` / `voided_at` / `remark` + `tenant_id` / `deleted`）+ 4 条索引；**不建带 `deleted` 的唯一键**，撞号由 `countNoOfPrefix` 现查顺延（上限 20 次）——同 M30 / M31 / M49 的坑。
- **六来源余额（仍是唯一算式）** —— `余额 = 期初 + 回款净额 − 有效付款 − 有效费用 − 有效转出 + 有效转入`。`PaymentAccountMapper` 的派生表加第四支 `UNION ALL` 两侧展开（转出侧 `CASE WHEN from_account_id = ? THEN amount ELSE 0 END AS transfer_out`，转入侧对称），`PaymentAccountRow` 17 → **19 参**，`AccountFlowRow.SOURCE_TRANSFER = 4`，三处聚合各自 `COALESCE(..., 0)`。
- **4 端点** —— `GET /api/admin/cash-transfers`（`from` / `to` / `keyword`（同时匹配单号·经办人·备注·两个账户名，≤32 字）/ `fromAccountId` / `toAccountId` / `status` / `pageNo` / `pageSize`，默认近 30 天、`pageSize` ≤100、区间 ≥366 天报「转账区间不能超过 366 天」、阶段合计**只算有效单**）、`POST`、`GET /{id}`（带 `fromBalance` / `toBalance`）、`POST /{id}/void`。
- **一张单覆盖双边 + 恒等式** —— `Totals` 除 `turnedOut` / `turnedIn` / `transferCount` / `voidedCount` 外，另下发 `windowTransferIn` / `windowTransferOut` 供账户页吃；「Σ转入 = Σ转出」且「全店余额合计不变」是硬不变量，管理端用绿/红 banner 实时校验。
- **管理端「账户转账」独立页**（`#/cash-transfers`）—— 3 张 KPI（区间转出 / 有效笔数 / 已撤销笔数）+ 恒等式 banner + 日期·账户·状态·关键词四维筛选 + 8 列台账（单号 / 方向 / 金额 / 日期 / 经办人 / 状态 / 备注 / 操作）+ 4 段脚注 + 撤销 prompt。
- **登记抽屉（560px）** —— 两侧账户下拉**互斥**（选了转出，转入列表自动排除它）、金额 / 日期 / 经办人 / 备注 + 「**搬完之后的余额**」预览（左右两条 `转出后 / 转入后` + 一行「余额合计不变」，余额不足给提示但不拦）。
- **账户页升级为六来源** —— 余额列下方小字「转入 X · 转出 Y」（**不增列**，避免 8 列塞不下）、第 6 张 KPI 改「区间净流量（含调拨）」、详情抽屉来源筛选加「账户调拨（4）」、区间合计拆转入/转出两支、脚注改六来源、页头加「账户转账」入口。

## 二、口径（这一版的争议点都在这里）

- **转账不是收入也不是支出**：它只改账户内部结构，**全店余额合计必须不变**。因此两个方向都用「有效单」现算，撤销后自动回补，不写反向流水、不做红冲。
- **一张单两边都记账**：转出侧算流出、转入侧算流入，`refNo` 是转账单号、`partyName` 是对方账户名——所以`GET /{id}/flows?source=4` 在两个账户里各出**一条方向相反的流水**，日记账也是各记一笔。
- **撤销不是删除**：`0 → 1` 条件更新，行仍在列表里（灰字 + 撤销原因），不计入合计、不参与余额；重复撤销幂等返回当前单，且**不改首次原因**（同 M73 费用撤销范式）。
- **不管银行同不同意，只管系统记没记**（同 M72 / M73 口径）：
  - **不拦余额不足**——钱已经转出去了，系统拦一笔真实发生的资金流动只会把账记得更假；负余额在页面上标红提醒。
  - **转账日期不许未来**——不做预约转账（没有定时任务、没有「到点自动生效」的语义）。
  - **手续费另登费用单**——不在转账上挂手续费，避免资金调拨域去写费用域。
- **账户名是快照**：账户改名不回刷历史转账单（对账要看当时的凭证）。
- **不做**：预约转账、批量调拨、手续费自动生成费用单、账户对账单、多币种。

## 三、管理端（这一版的坑在 headless 和列宽上）

- **列宽按 1280 视口算**：转账表 8 列合计约 1000px，「单号 148 / 方向 min240 / 金额 104 / 日期 96 / 经办人 84 / 状态 76 / 备注 min168 / 操作 60」；备注是唯一的弹性列，窄视口先压它。
- **已撤销行的「撤销」按钮是 `:disabled` 而不是隐藏**：与 M73 `Expenses.vue` 同一范式（保留列宽稳定，不让操作列忽宽忽窄）；截图里看着仍是红的，是 disabled 样式。
- **浏览器验收的两个坑（headless 专用）**：`.yc-fade` 进场动画在 headless 里永远停在 `opacity: 0`（AX 有内容、视觉全空），`el-drawer` 的 transition 不推进会停在 `translateX(560px)`——都要靠注入一段「禁动画 + 强制 overlay/drawer 可见」的样式才能截图。

## 四、踩到的真缺陷

1. **停用账户的状态值是 `2` 不是 `0`**（M73 口径 `1 启用 / 2 停用`）：第 50 套 e2e 首跑传 `0` 被 DTO 拦掉，「已停用应被拒」这条用例反而**真建出两张 1.00 的单**，把后面十几项余额断言全部串红——是「用例通过但库里脏了」的典型，靠 77/124 才暴露。
2. **e2e helper 的 `token=None` 会被兜成管理员**（`token if token is not None else ADMIN`）：验「未登录 401」必须传**空串**，传 `None` 测出来是管理员身份。
3. **流水行的 `id` 是流水表主键，不是转账 ID**：要用 `refNo == transferNo` 匹配，按 `id` 找永远取不到。
4. **`PaymentAccountViews.Detail` 的账户行字段名是 `account` 不是 `row`**：用 `row` 取到的是 `null`，不报错、静默通过——脚本里最难发现的一类坑。
5. **自建账户会抬高 `balanceTotal`**：「搬钱不改合计」不能拿建账户之前的基线比，必须在账户建好之后另取一次快照。
6. **`PaymentAccountRow` 17 → 19 参牵动既有测试**，且 Mockito 对 `long` 形参用 `any()` 会 **null 拆箱 NPE 并污染后续用例**，必须 `anyLong()`；`CashTransferServiceTest` 两例撤销用例要先 stub `selectById` 返回 `ACTIVE` 的实体。

## 五、验收证据

- **后端** 1765 → **1797** 单测（`CashTransferServiceTest` 24 / `PaymentAccountTransferTest` 6 / `CashTransferModuleIsolationTest` 2），九个模块 JaCoCo 门槛 + checkstyle + spotless 全过（首跑红在 checkstyle `UnusedImports`——它只在 `verify` 阶段报，`-DskipTests` 与定向 `-Dtest` 都不报）；容器内 `V51` `success=1`。
- **管理端** vitest 707 → **720** 例（50 文件，`utils/cashTransfer.spec.ts` 13 例）、`vue-tsc --noEmit` 0 错、eslint 干净、build 通过；H5 未改（291 例）。
- **第 50 套 `scripts/cash_transfer_e2e.py` 127 项**并入 `scripts/ci-e2e.sh`（累计 **50 套 3538 项**）：权限 4 项、建单校验 15 项（同账户 / 停用 / 不存在 / 0 元 / 负数 / 超两位小数 / 超上限 / 未来日期 / 经办人空与超长 / 备注超长）、双边余额与流水方向、日记账交叉验（两侧期末 = 各自当前余额）、撤销幂等与「不删行不写反向流水」、KPI 只算有效单、改名不回刷名称快照、余额不足不拦、366 天与 `to < from` 报错；连跑三次 127/127，反向把一条期望值改错即 126/127 变红并 exit 1。
- **真机**：基本户 → 支付宝备用金 5,000 登记成功（`ZZ20261229000001`）→ 账户 1 `47,000 → 42,000`、账户 3 `5,000 → 10,000`、`balanceTotal` 恒 **54,000.00**；再登记现金备用金 → 支付宝 100（`ZZ20261229000002`）后撤销，两侧余额回补、合计不变、日记账期末回 10,000、流水里改名行标「已撤销」。

## 六、截图

- `docs/screenshots/admin-cash-transfers.png` —— 账户转账页（3 张 KPI + 恒等式绿 banner + 2 行台账 + 四段口径）
- `docs/screenshots/admin-cash-transfer-drawer.png` —— 登记转账抽屉（560px，两侧互斥下拉 + 「搬完之后的余额」预览）
- `docs/screenshots/admin-payment-accounts.png` —— 资金账户页升级为六来源（6 张 KPI + 3 行台账 + 页头「账户转账」入口）
- `docs/screenshots/admin-payment-accounts-flows.png` —— 支付宝账户「资金流水」里的两条「账户调拨」（+100 已撤销 / +5,000 有效）
- `docs/screenshots/admin-payment-accounts-journal.png` —— 同账户「资金日记账」（期初 5,000 / 流入 +5,000 / 期末 10,000 + 绿条「与当前余额一致」）

详见 `docs/设计_M74-账户间转账与资金调拨.md`。
