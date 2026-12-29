# 易宸商城 YiChen Mall v0.73.0 · 银行对账单与余额调节（钱到没到，对一次）

> M75 之后，账内终于有了「我认了这一期」的落点。但那个数字**没有任何外部对手方校验**：
> 日记账说期末 44,320，银行 App 说 44,500，差的 180 到底是我们少记了、还是银行那边还没到账？
> 以前只能去群里问。本版补上 ERP 里最标准的那张表——**银行存款余额调节表**：
> 把银行流水导进来、与账内资金流水逐笔勾对、两类未达账项各自从本侧期末里减掉，
> **调整后余额相等才算平**，平了才能定稿。

## 一、做了什么

- **`V53__bank_statement.sql`** —— 新建 `pms_bank_statement`（`batch_no` = `BD + yyyyMMdd + 6 位` / `account_id` + 账户编码与名称快照 / `period_from` / `period_to` 两端含 / `line_count` / `statement_balance` 银行期末 / `book_balance` 账面期末 / `bank_only_net` / `book_only_net` / `status`（1 对账中 / 2 已定稿）/ `settled_by` / `settled_at` / `remark`）+ `pms_bank_statement_line`（`txn_date` / `direction`（1 收 / 2 支）/ `amount` / `balance_after` / `counterparty` / `summary` / `bank_txn_no` / `match_source`（3 费用 / 5 采购付款 / 6 退款）/ `match_ref_id` / `match_type`（1 自动 / 2 手工）/ `matched_at` / `matched_by`），4 条索引；两表都**不建带 `deleted` 的唯一键**，撞号由 `nextNo` 现查顺延——同 M30 / M31 / M49 的坑。
- **调节表三算式只有 `BankReconcile` 一份** —— `调整后银行 = 银行期末 − 银有账无`、`调整后账面 = 账面期末 − 账有银无`、`variance = 调整后银行 − 调整后账面`。两个净额都是「收入 − 支出」的**带号净额**；`balanced` 只在 `variance = 0` 且银行期末非空时为真；五个数全部**现算不落冗余列**。
- **勾对只有 `BankMatchRules` 一份** —— 同账户 / 同方向 / 同金额 / 日期差 ≤3 天为可勾。自动勾对只勾**候选恰好 1 条**的行（0 条或 ≥2 条留手工），返回 `{matched, ambiguous, noCandidate, remain}`；`(account, source, refId)` **全局唯一**——同一笔账内流水不能被两个批次各勾一次，跨批次重叠区间也照样拦。
- **CSV 导入逐行校验不抛异常** —— 走 `valid = false + errors[]` 让前端逐行标红；只有文件级问题（空文件 / >2MB / 账户不存在）才报业务错误。12 类校验：7 列表头（顺序 / 大小写无关）、日期 ISO 或 `yyyy/MM/dd`、方向只 1/2、金额 `> 0` 且最多两位小数（**不四舍五入**）、`balanceAfter` 可空**可为负**、同文件 `bankTxnNo` 不得重复、≤2000 行、区间 ≤366 天、错误上限 20 条并带「第 N 行」。
- **12 端点** `/api/admin/bank-statements` —— `POST /preview`（只校验不落库）、`POST`（落库，任一行有错整批拒绝）、`GET`（`accountId` / `status` / `from` / `to` / 分页，区间按**重叠**语义过滤）、`GET /{id}`（批次 + 逐行 + 调节表 + **账有银无**段）、`POST /{id}/auto-match`、`GET /{id}/candidates?lineId`、`POST /lines/{lineId}/match`、`POST /lines/{lineId}/unmatch`、`POST /{id}/settle`、`POST /{id}/unsettle`、`DELETE /{id}`、`GET /{id}/export`（13 列 CSV + BOM，方向 / 来源 / 方式落中文，未勾行末三列留空）。
- **定稿是「认了这一期」，不改余额** —— 要求导入时带了银行期末余额、且差额为 0；定稿后自动勾对 / 手工勾对 / 取消勾对全部冻结，要改先取消定稿；删除只允许「未定稿 + 零勾对」；取消定稿幂等且不覆盖首次记录。
- **管理端「银行对账」独立页**（`#/bank-statements`）—— 4 张 KPI（对账批次 / 未定稿批次 / 待勾对行数 / 最近一期差额）+ 两态 banner + 区间·账户·状态三段筛选 + 8 列台账 + 分页 + 4 段脚注。
- **两个抽屉** —— 导入抽屉（640px：选账户 → 拖 CSV → 预览行数 / 区间 / 期末余额 / 错误与警告 / 前 10 行样表）；详情抽屉（1120px：批次头 + 4 个动作 + 三态 banner + **7 格调节表卡片** + 银行流水表 + 「账有银无」段）。
- **入口两处**：「期末结账」菜单后新增「银行对账」；「资金账户」页头加「银行对账」按钮。

## 二、口径（这一版的争议点都在这里）

- **调节表不是对账的替代品**：它只解释「账面期末」与「银行期末」之间的两类未达账项，不改任何余额、不写调整分录、不生成凭证。
- **调整后银行减「银有账无」、调整后账面减「账有银无」**：银行已记、账内没记的（手续费、银行代扣）要从银行侧减掉；账内已记、银行还没到的（在途汇款）要从账面侧减掉。方向写反会得出「明明平了却显示不平」。
- **净额带号**：`bankOnlyNet` / `bookOnlyNet` 是「收入 − 支出」的净额，可以为负，页面按黄 / 绿两态展示。
- **自动勾对只处理无歧义的**：候选恰好 1 条才勾；两条同金额同方向的流水绝不猜。
- **定稿不锁账户、不锁日期**：它只冻住这一个批次的勾对状态，账户仍可继续登付款 / 费用（账期锁定是 M75 的事，不在本版）。
- **不做**：银行流水自动抓取（真实银企直连）/ 多币种 / 手续费自动生成费用单 / 对账单与凭证联动 / 跨账户合并对账 / 定稿后导出审计底稿。

## 三、踩到的真缺陷

1. **必填 `@RequestParam` 缺失被兜成 HTTP 200 + `code 500 系统繁忙`**：`preview` / `create` 的 `accountId` 与 `file` 原为必填，Spring 抛 `MissingServletRequestParameterException` 后被全局兜底成业务 500，前端读不出人话。修法：改 `required = false` + 服务层文案（`请选择对账账户` / `请上传对账单文件`）。
2. **已勾行的 `candidates` 仍返回流水**：勾完再点候选还能列出一堆，误导成「没勾上」。修法：行已勾对直接返回空数组。
3. **`PaymentAccountMapper.selectFlows` 的 `limit` 是 `long`**：单测用 `anyInt()` 当匹配器导致 stub 永不命中，表现为 `matchRefNo` 恒 null、导出末列少单号——改 `anyLong()`。`BankStatementLineMapper.selectOpenFlows` 的 `limit` 仍是 `int`，那里继续用 `anyInt()`。
4. **管理端 9 列塞不进表体**：合计超约 1015px，操作列被挤出可视区。修法：「导入人 / 时间」并入批次号单元格第二行（省 120px），压回 8 列。
5. **e2e 把「两边都记了但没勾」当成不平**：两个净额互相抵消、差额本就是 0，是算术事实不是 bug。修法：改用「末行余额与流水不咬合」造 −99.78 的非零差额，断言才有意义。

## 四、验收证据

- **后端** 1827 → **1882** 单测（`BankMatchRulesTest` 9 / `BankReconcileTest` 7 / `BankStatementCsvTest` 17 / `BankStatementServiceTest` 22），九个模块 JaCoCo 门槛全过（整体行 **86.67%** / 分支 **74.42%**）+ checkstyle + spotless 全过；容器内 `V53` 应用成功（schema = 53）。
- **管理端** vitest 740 → **758** 例（52 文件，`utils/bankStatement.spec.ts` 18 例）、`vue-tsc --noEmit` 0 错、eslint 干净、build 通过；H5 未改（291 例）。
- **第 52 套 `scripts/bank_statement_e2e.py` 90 项**并入 `scripts/ci-e2e.sh`（累计 **52 套 3787 项**）：权限 3、预览 13（含 6 类文件级与逐行错误）、建批与恒等式 8、自动勾对 5、候选与手工勾对 9、取消勾对 2、定稿与冻结 11、删除 4、导出 6、列表 5、清场 5；清场按本套账户 id 删批次 · 行 · 费用 · 账户并与基线做差。
- **真机**：3 张费用单（1,234.56 / 88.00 / 100.00）+ 2 个对账批次——`BD20261229000001`（3 行，自动勾对 2 / 无候选 1 → 2/3 已勾，对账中，差额 −99.78）、`BD20261229000002`（1 行勾到费用 → 差额 0 → 已定稿）。

## 五、截图

- `docs/screenshots/admin-bank-statements.png` —— 银行对账列表（4 张 KPI + 两态 banner + 2 行批次台账 + 四段口径）
- `docs/screenshots/admin-bank-statement-detail.png` —— 批次详情抽屉（1120px，7 格调节表 + 3 行银行流水 + 待勾·选候选 + 「账有银无」段）
- `docs/screenshots/admin-bank-statement-upload.png` —— 导入抽屉（640px，账户下拉 + 拖拽区 + 备注）

详见 `docs/设计_M76-银行对账单与余额调节.md`。
