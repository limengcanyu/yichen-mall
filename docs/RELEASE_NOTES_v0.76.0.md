# 易宸商城 YiChen Mall v0.76.0 · 见票付款（钱和票，终于拴在一根绳上）

> M71 让钱能付：每张到货单一条应付、一笔付款按单冲销、付超了服务端拒。
> M77 让票能登：供应商发票挂到到货单，待开票额与三单价差现算现看。
> 但两者互不相干——钱可以先付光，票可以永不到；台账上也看不出「这张单开没开票、还压着多少票」。
> 本版只补两件事：**一条闸门**（这家供应商要求见票付款时，付款上限 = 已开票额 − 已付，而不是未付额）与**一处可见性**（应付台账每行的开票进度、最近一张有效票号、窗口 KPI「未开票」与 GR/IR 六数）。不新增任何单据。

## 一、做了什么

- **`V56__supplier_pay_requires_invoice.sql`** —— 只给供应商主数据加一列：`pms_supplier.pay_requires_invoice TINYINT NOT NULL DEFAULT 0`（`AFTER payment_days`）。开关放在**供应商**而不是全局配置：见票付款是「这家能不能赊」的商务条件，每家不一样，管理端要能维护、e2e 要能真切换。
- **开关语义是「不传即关闭」** —— `SupplierService.normalizePayRequiresInvoice` 把 `null` 视为 0 并用 `.set()` 写入；因为 `updateById` 会跳过 null，可空布尔一律显式 `set`（同 M39 的坑）。管理端表单总是整份提交，不受影响。
- **付款闸门** —— `PurchasePaymentService` 在原有「行金额 ≤ 应付 − 已付」校验之后，追加票额校验：`上限 = min(应付, 已开票) − 已付`。文案 `「RR…」已开启见票付款：应付 X 元、已开票 Y 元、已付 Z 元，本次最多可付 W 元`；事务内二次复核（并发抢付）同样校验票额，文案 `付款失败：有到货单已超出可付金额（可能刚被他人付款或发票已作废），请刷新后重试`。算式只有 `invoiceCapOf(payable, invoiced, paid)` 一份静态方法。
- **票额口径** —— 只认 `pms_purchase_invoice.status = 1` 的有效票，按 `pms_purchase_invoice_item.invoice_amount`（**不含税**，与应付同口径）汇总到 receipt。作废的票不占额度，作废后上限立刻回落。
- **票维度全部派生、不落列** —— 新增 `PurchaseInvoiceQueryMapper.selectReceiptInvoiceTotals`（窗口 KPI 五数 + GR/IR 六数）与 `selectReceiptInvoiceNos`（每张到货单最近一张有效票号，`receipt_id ASC, inv.id DESC, ii.id DESC` 取首条）。`PayableService` 一次 `IN` 装配，行级五个票字段（`invoicedAmount` / `openInvoiceAmount` / `invoiceStatus` / `invoiceStatusLabel` / `invoiceNo`）。
- **发票状态四态** —— 0 未开票 / 1 部分开票 / 2 已开满（含应付为 0 的全拒收单、含多开）/ 3 金额待补（有入库行缺成本价，开票额算不出来）。`openInvoiceOf` / `invoiceStatusOf` / `invoiceStatusLabelOf` 是唯一实现。
- **管理端应付台账** —— 第 5 张 KPI「未开票」（金额 + 「N 张未开满 · 超 30 天 X 元（M 单）」）；台账「发票」列（状态标签 + 最近票号，缺价行显示「缺成本价」）；「应付」列下挂一行紧凑票额 `已开 ¥X · 待开 ¥Y`（`shortMoneyText` 去尾零，窄列读得下）。列宽整体重排（到货单号 126 / 供应商 100 / 到货·到期 122 / 应付 132 / 已付·未付 104 / 进度 66 / 逾期 62 / 发票 134 / 状态 88 / 操作 112），**10 列 1046px 一次装进 1050px 表体**，不再把「操作」挤到横向滚动区外。
- **管理端供应商页** —— 列表新增「见票付款」标签列（开启 warning / 关闭 info）；新建 / 编辑抽屉加 `el-switch` 与说明（「开启后，付款登记只能冲销已开票（不含税）的金额；票没到就付不出去」），提交体带 `payRequiresInvoice`。
- **付款登记抽屉** —— 供应商要求见票时顶部黄条提示；每行「未付（上限）」列显示 `payCapOf`（被票卡住时红字「被票卡住」），`el-input-number` 的 `max` 与「全部按未付额填充」都按上限走；超限文案带「（见票付款：已开票 X）」。
- **演示数据与截图** —— 1 家「见票付款演示」供应商（开启开关）+ 4 张到货单（应付 500 / 100 / 80 / 100）+ 3 张发票（200 / 100 / 50）+ 1 笔 60 元付款，正好覆盖四态：部分开票 / 已开满且部分已付 / 部分开票 / 未开票。

## 二、口径（这一版容易吵的地方都在这儿）

- **上限是「已开票额 − 已付」，不是「未付额」**。见票付款要求先有票再付钱，所以可付额度由票决定：票只开了 200，那怕应付 500，最多也付 200。多开票**不放宽**上限（M77 本身就禁止超出待开票额）。
- **不含税**：票额取 `invoice_amount`（不含税），与应付 `Σ(合格+让步) × 成本价` 同口径；含税总额（`total_amount`）不参与闸门，否则税率一变就要改应付，那是另一个域。
- **只认有效票**：作废票不占额度，作废后上限回落；票是快照，改成本价 / 补到货金额都不回刷历史（同 M61 / M77）。
- **缺价单本来就付不出去**：M71 已拒绝「入库行缺成本价」的付款，所以「金额待补」状态只影响台账展示（票额算不出来），不影响闸门。
- **开关只影响之后的付款登记**：打开不回滚已付，关掉立即恢复老规则（「行金额 ≤ 应付 − 已付」）；e2e 第 24 / 40 条钉住这两条。
- **票维度全部派生**：没有 `invoiced_amount` 列、没有 `open_invoice_amount` 列。一张到货单可能被多张票覆盖，凡是落列就得维护，派生永远和有效票一致。
- **不动库存、不动订单、不动资金账户**：付款仍走 M71 / M73 的既有链路，只多一道校验。
- **不做**：票到期提醒 / 三单匹配的价差自动拦截（M77 只登记差异，不阻断）/ 预付冲销 / 供应商授信额度 / 付款审批流 / 按票付款（仍按到货单冲销）/ 红字票与折让。

## 三、踩到的真缺陷

1. **`SUM(CASE …)` 映射到基本类型，空集是 NULL**：`selectReceiptInvoiceTotals` 的 `openCount` / `over30Count` 声明为 `int`，窗口内没有未开票单时 MySQL 返回 NULL，MyBatis 往 `int` 塞 null 直接抛 `ReflectionException`，`/payables/summary` 整页 500。这是 AGENTS 里「只读聚合映射基本类型必须 `COALESCE`」条目第五次被踩，已给两列补 `COALESCE(SUM(CASE …), 0)`。
2. **Mockito 连续 `thenReturn(a, b)` 在 LENIENT 类级桩下会失效**：`createRechecksInvoiceOnSecondPass` 想让第一次复核读到 `ZERO`、第二次读到 `1180`，类级 `anyLong()` 桩把连续返回值吃掉了，断言一直落在第一次。改单值 + 单独指定参数匹配后通过。
3. **checkstyle `UnusedImports` 在定向跑里不触发**：`PayableServiceTest` 里 `ReceiptInvoiceNoRow` 先 import 后没用，`-Dtest=…` 不会跑 `spotless:check`，只有收口全量 `verify` 才红；补了使用它的 `listCarriesLatestInvoiceNoPerReceipt` 才过——这也正好补上「票号取最新」的单测。
4. **改 hash 路由不会重新加载 JS bundle**：`dev.sh rebuild web` 之后只改 `#/payables`，页面仍在用旧 chunk，台账看起来「布局没生效」。必须 `goto(?query)` + `reload()` 才拿到新产物（截图链路已记）。

## 四、验收证据

- **后端** 1972 → **1988** 单测（`SupplierServiceTest` 17、`PayableServiceTest` 25、`PurchasePaymentServiceTest` 25、`PurchaseInvoiceServiceTest` 32、`ReplenishReceiptServiceTest` 37），`mvn clean verify` 全过：JaCoCo 行 **86.8%** / 分支 **74.6%**（`All coverage checks have been met`），checkstyle + spotless 通过。
- **管理端** vitest **54 文件 797 例**（`utils/payable.spec.ts` 34 例，新增「见票上限按已开票额封顶」「`min(应付, 已开票) − 已付`」两组）、`vue-tsc --noEmit` 0 错、eslint 干净、`build` 通过。
- **第 55 套 `scripts/pay_requires_invoice_e2e.py` 49 项**并入 `scripts/ci-e2e.sh`（累计 **55 套 3979 项**）：开关三态语义 → 台账票字段（含缺价 3 状态、无票 0.00）→ 开关开且无票一分付不出（整单回滚、库存流水不变）→ 开关关照付 → 开局上限 200（300.01 被拒并校验文案）→ 付 200 → 再付 0.01 被拒（上限 0）→ 补开 300 后「已开满」且票号取最新 → 付 300 付清 → 付清后再付走老规则 → 作废 300 后票额回落 → 重复作废幂等 → 两张票全作废回「未开票」→ 关开关立即按未付放行 → 再打开不回滚已付 → 缺价单不能开票 → 事后补成本价不回刷历史 → GR/IR 六数自洽 → 权限 403 → 清场后汇总（含 grIr）与基线深度相等。
- **真机**：`见票付款演示`（SUP0012）4 张应付合计 **¥780 / 已付 ¥60 / 未付 ¥720 / 未开票 ¥430（3 张未开满）**，GR/IR `{应付 780, 已开票 350, 未开 430, 未开满 3 张, 超 30 天 0 元 / 0 单}`；台账四行状态依次 部分开票（`FP2026123000001`）/ 已开满且部分已付（`FP2026123000002`）/ 部分开票（`FP2026123000003`）/ 未开票；付款抽屉里 RR…0001 未付 ¥500 但上限被卡在 ¥200。

## 五、截图

- `docs/screenshots/admin-payables-invoice.png` —— 应付台账（10 列含「发票」状态与票号、应付列挂「已开 / 待开」、四行覆盖四态 + 分页）
- `docs/screenshots/admin-payment-invoice-cap.png` —— 付款登记抽屉（见票黄条 + 每行「未付（上限）」与「被票卡住」红字 + 本次付款按上限预填）
- `docs/screenshots/admin-suppliers-invoice-gate.png` —— 供应商列表（「见票付款」标签列：1 家开启、3 家关闭）
- `docs/screenshots/admin-supplier-invoice-switch.png` —— 供应商编辑抽屉（见票付款开关与说明文案）

详见 `docs/设计_M79-见票付款.md`。
