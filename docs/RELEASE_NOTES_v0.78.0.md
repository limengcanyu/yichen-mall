# 易宸商城 YiChen Mall v0.78.0 · 销项发票红冲（退款了，这张票冲掉多少）

> M78 让买家能申请销项发票、管理端能开票，但代码里留了一句「已开票的申请不因后续退款回滚（红冲不在本期）」。
> 留下的后果是：订单退了一半钱，票面还挂着全额，台账合计虚高，报表上「开出去的票」永远大于「实际该开的票」，
> 而且没有一个地方能登记「这张票被冲掉多少」。
> 本版补上这条线：**一个红冲单表**（`oms_order_invoice_red`）、**两个端点**、**一套派生状态**。
> 红冲只登记、不改票面、不改票状态、不动订单与资金——它是一张独立的红字凭证。

## 一、做了什么

- **`V58__order_invoice_red.sql`** —— 建 `oms_order_invoice_red`：`red_no`（`RC + yyyyMMdd + 6 位当日序号`）/ `invoice_id` / `order_id` / `order_no` / `invoice_no`（票面发票号快照）/ `amount` / `red_invoice_no`（红字发票号）/ `red_date` / `reason` / `created_by` + `tenant_id` + 时间戳 + `deleted`；两索引 `idx_invoice_red_invoice(tenant_id, invoice_id, created_at)`、`idx_invoice_red_no(tenant_id, red_no)`。按项目惯例**不建带 `deleted` 的唯一键**，单号唯一性由 `nextRedNo` 现查顺延。
- **额度算式只有一份** —— `OrderInvoiceViews.redCapOf(票面, 退款合计, 已红冲)` = `max(min(票面, 退款合计) − 已红冲, 0)`。取小的原因：退款少于票面时只能冲退掉的那部分（没退的钱不能凭空冲），票面小于退款时被票面封顶（票上没开的金额冲不出来）。退款合计 = `refunded_amount + refunded_freight`，与开票时「价税合计含运费」同口径。
- **红冲状态全部派生** —— `redStatus` 1 无需红冲（未开票 / 未退款）/ 2 待红冲（还有余额）/ 3 已红冲（冲满），`redStatusOf` / `redStatusLabelOf` 是唯一实现；SQL 侧 `OrderInvoiceQueryMapper.countPendingRed` 是同一口径的镜像（`LEAST(...)`），KPI 与行内状态不会各算一套。
- **前置条件从严** —— 只有 `status = 1 已开票` 且订单退款合计 > 0 才能冲；待开票 / 已驳回 / 已撤销一律 `只有已开票的发票可以登记红冲`；未退款 `该订单尚未发生退款，无需红冲`；余额为 0 `该发票已按退款金额全部红冲，无剩余可红冲额度`。
- **并发防双冲** —— `OrderInvoiceMapper.selectForUpdate` 在事务开头锁这张票的行（`SELECT … FOR UPDATE`），两个管理员同时按同一个余额各冲一次时，后一个拿到的是已扣减的余额，直接撞上限。
- **金额与单据校验** —— 金额 0 / 负 / 三位小数被拦（DTO `@Digits(12,2)` + `@DecimalMin 0.01`，服务层再判一次小数位）、超额 `可红冲 X 元，本次 Y 元`；红字发票号 2~64 字、红冲日期严格解析（`2026-02-30` → `红冲日期格式不正确`）且不晚于今天、原因 2~100 字。
- **新增 2 个端点** —— `POST /api/admin/order-invoices/{id}/red`（返回本次金额、累计红冲、剩余可冲、状态）、`GET /api/admin/order-invoices/{id}/reds`（倒序、最多 50 条）。
- **台账 / 详情 / KPI** —— 列表行加 `refundedTotal` / `redAmount` / `redRemain` / `redStatus` / `redStatusLabel`（退款合计与已红冲各一次 `IN` 批量装配，不给每行一次单查）；详情加 `refundedTotal` 与 `reds`；KPI 从 5 项扩到 7 项（加「待红冲」笔数与区间已红冲金额）。
- **导出 12 → 14 列** —— 票面金额后面紧跟「已红冲 / 剩余可红冲」，导出的合计不再是虚高的票面。
- **管理端** —— 台账金额列下挂红字小字、新增「红冲」tag 列（无需 / 待红冲 / 已红冲）与「红冲」按钮；`OrderInvoiceRedDrawer`（560px）先展示余额与上限提示，填金额 / 红字票号 / 日期 / 原因，超限与前置不满足时按钮直接禁用并给出可读原因；详情金额卡 4 → 6 格（加「退款合计」「已红冲」）、新增「红冲记录」小表。
- **买家 H5** —— 已开票卡片加「已红冲 / 待红冲」两行，并在全额冲完时提示「该发票已全额红冲，退款已冲抵票面」。

## 二、口径（这一版容易吵的地方都在这儿）

- **红冲不改票面**：`oms_order_invoice.amount` 是开票时的价税合计快照，红冲单是另一张凭证。要看「净额」用 `amount − redAmount`，要看「还能冲多少」用 `redRemain`。
- **红冲不改票状态、不改订单状态、不动资金账户、不动库存**：它不产生退款、不产生收款，只是把「票上多开的那部分」记下来。退款本身仍走 M11~M18 的售后链路。
- **已开票 + 未退款 = 无需红冲**（`redStatus = 1`），而不是「待红冲 0 元」——「没退钱」和「退了钱但已冲完」是两件事，状态文案必须分得开。
- **红冲单不可撤销、不可删除**：冲错了只能再开一张反向的红冲（本版不做负数红冲，见「明确不做」）。表上仍带 `deleted` 是为了与全库逻辑删除口径一致，业务上没有任何删除入口。
- **不做整单作废票**：票本身不因全额红冲变成「已作废」，它仍是「已开票」，只是净额为 0。作废是开票环节的事，红冲是退款环节的事。
- **明确不做**：自动红冲（退款审批通过就自动冲）/ 撤销红冲 / 税额拆分（价税分离按票面比例，不单独记税额）/ 按明细行红冲 / 红冲审批流 / 红字发票 PDF 归档 / 跨票合并红冲。

## 三、踩到的真缺陷

1. **`api.ts` 里同名函数定义了两遍**：`adminOrderInvoiceRed` / `adminOrderInvoiceReds` 被误插进采购发票区段，`vue-tsc` 报 `TS2323 Cannot redeclare exported variable`；同时把 `exportPurchaseInvoiceCsv` 的注释从「15 列」误改成「14 列」。已删掉重复定义并把注释改回。
2. **H5 发票卡模板先用了字段、脚本没定义**：`OrderInvoiceCard.vue` 模板读 `redAmount` / `redRemain`，`<script setup>` 里没有对应 computed——`vue-tsc` 直接失败。已补两个 computed（`invoice.value?.redAmount ?? 0`）。
3. **e2e 导出断言被 `call()` 截断骗了**：公共 `call()` 把非 JSON 响应 `raw` 截到 200 字，`lines[1].split(",")` 只有 5 段，报「导出行 14 列」失败而表头是对的。新增 `call_text` 读完整 CSV。
4. **`OrderInvoiceRow` 加必填字段后老 fixture 不满足**：`utils/orderInvoice.spec.ts` 的行工厂缺 `refundedTotal` 等 5 个字段，`vue-tsc` 报 `Type 'number | undefined' is not assignable to type 'number'`。已补齐（后端这三个字段恒下发，不设可选）。

## 四、验收证据

- **后端** 1994 → **2015** 单测（`OrderInvoiceServiceTest` 58 → 79 例：额度取小 6 / 状态派生 3 / 拒绝 10 / 部分冲与累计 / 二次冲满 / 冲满后再冲 / 记录倒序 / 详情带退款与记录 / 导出 14 列），`mvn clean verify` 全过：JaCoCo 行 **87.9%** / 分支 **74.5%**（`All coverage checks have been met`），checkstyle + spotless 通过。
- **管理端** vitest **55 文件 831 例**（新增 `utils/orderInvoiceRed.spec.ts`）、`vue-tsc --noEmit` 0 错、eslint `--max-warnings 0` 干净、`build` 通过（index 300.78 kB / gzip 107.01）。
- **H5** vitest **25 文件 306 例**、`vue-tsc --noEmit` 0 错、eslint 干净、`build` 通过。
- **第 56 套 `scripts/order_invoice_red_e2e.py` 60 项**：造三单 → 待开票的票不能冲 → 未退款不能冲（剩余 0 / 状态「无需红冲」）→ 开票后部分退款，额度 = min(票面, 退款合计) → 金额 0 / 负 / 三位小数 / 超额（文案逐字）→ 红字票号空、原因空与 1 字、未来日期、非法日期四项被拒且不落库 → 第一次部分冲（单号 `RC…` 16 位、剩余 = 额度 − 本次、仍待红冲）→ 不改票面与票状态 → 买家侧四字段 → 第二次退款额度变大 → 冲满转「已红冲」→ 再冲被拒 → 红冲记录两条且倒序 → 订单整退后转已退款 → 台账行三字段 → KPI 待红冲回基线、已红冲金额 +两次之和 → 导出 14 列且金额对得上 → 买家 / 匿名权限 → 清场后 KPI 七项深度回基线。
- **全量回归** 56 套 e2e **4070 项**（第 56 套 60 项新增，第 54 套同步把导出断言从 12 改 14 列）全绿。
- **真机**：演示订单开票 → 部分退款 → 红冲 ¥120.00（`RC20261230…`）→ 台账「待红冲」KPI 与「已红冲」小字、详情红冲记录一条、买家 H5 正常显示已红冲 ¥120.00 / 待红冲剩余。

## 五、截图

- `docs/screenshots/admin-order-invoices-red.png` —— 订单开票台账（红冲 tag 列 + 金额下红字小字 + 「待红冲」KPI 卡）
- `docs/screenshots/admin-order-invoice-red-drawer.png` —— 红冲登记抽屉（余额与上限提示 + 四字段表单）
- `docs/screenshots/admin-order-invoice-red-detail.png` —— 发票详情（6 格金额含退款合计 / 已红冲 + 红冲记录小表）
- `docs/screenshots/app-order-invoice-red.png` —— 买家 H5 已开票卡片（已红冲 / 待红冲剩余两行）

详见 `docs/设计_M81-销项发票红冲.md`。
