# M83 设计：GR/IR 差额溯源（未开票余额逐单可解释）

- 版本：v0.80.0
- 日期：2026-12-31
- 前置：M77 采购发票（GR/IR 汇总）、M79 见票付款（付款上限）、M80 票级核销、M82 采购红字发票（净额）

## 1. 问题

M77 把 GR/IR 差额算了出来，M79 把它做成「付款上限」的闸门，M82 又把已开票额改成净额（票面 − 已红冲）。但**差额只有一个汇总数字**：

1. 应付台账的 GR/IR 卡只给「应付 12,860 / 已被票覆盖 8,000 / 未开票 4,860 / 未开满 3 张 / 超 30 天仍未开 1,200 / 1 张」六个数，答不出「这 4,860 是哪几张单、分别压了多久」。
2. **超开票被静默截断**：`invoicedAmount` 是逐单 `min(应付, 已开票)` 求和，票开多了的部分在汇总里直接消失。供应商多开 500 时，汇总看不出「多开了」，也没地方告诉采购「这张单已经开超了」。
3. **账龄只有一个 30 天门槛**：`over30Amount` 一个数，答不出「31~60 天多少、90 天以上多少」——而这是跟供应商催票的唯一排序依据。
4. **缺价单只有一个计数**：`pendingCostCount` 说「有 1 张金额待补」，但不说是哪张，财务只能逐单翻补货单去对成本价。

M83 只补**可解释性**：把 GR/IR 差额拆到**逐到货单**（票挂在到货单上，明细粒度就是到货单，不做伪造的行级拆分），把被截断的超开票捞回来单列，把账龄分成四档，并给出按供应商的小计。

## 2. 口径

### 2.1 数据源与粒度

- 骨架复用 M77/M79 的 `PayableQueryMapper.RECEIPT_FROM`（到货单 + 应付金额 `a.amount` + 缺价行数 `a.missing`），再挂 M77 的 `INVOICE_JOIN`（有效票净额）。
- **粒度 = 到货单**：`pms_purchase_invoice_item.receipt_id` 只到到货单级，发票不挂到「到货明细行」，所以本版不做行级拆分（同一到货单两行不同成本价也只有一个开票口径）。
- **纯读 · 零建表零加列**：不加索引（`idx_invoice_item_receipt(tenant_id, receipt_id)` 已够 join，区间过滤复用 M60 的 `idx_receipt_created`）。

### 2.2 五个金额（全部派生，不落列）

| 名称 | 定义 | 说明 |
|---|---|---|
| `payableAmount` | `a.amount` | 入库金额（M61 口径）；缺价行为 `null` |
| `invoicedAmount` | `f.invoiced` = `SUM(invoice_amount − red_amount)` | 有效票净额（M82 口径），**不截断** |
| `coveredAmount` | `min(payable, invoiced)` | 被票覆盖的部分（= M79 的 `invoicedAmount`） |
| `openAmount` | `max(payable − invoiced, 0)` | 未开票余额 |
| `overAmount` | `max(invoiced − payable, 0)` | **超开票**（本版新增可见性） |

两条恒等式（`GrIrTraceService` 单测与 e2e 都断言）：

- 逐单：`payable = covered + open`（`payable` 非空时）
- 逐单：`invoiced = covered + over`

### 2.3 状态（Java 派生，不落库）

| 值 | 名称 | 条件 |
|---|---|---|
| 0 | 未开票 | `payable` 非空、`invoiced = 0` |
| 1 | 部分开票 | `0 < invoiced < payable` |
| 2 | 已开满 | `payable` 非空、`invoiced = payable`（含 `payable = 0` 的全拒收单） |
| 3 | 超开票 | `invoiced > payable` |
| 4 | 金额待补 | `a.missing > 0`（有行缺成本价，`payable` 为 `null`），**优先级最高** |

### 2.4 账龄（只对未开票金额分桶）

`ageDays = today − DATE(arrived_at)`（到货当天为 0）。四档：

- `d0to30`（`ageDays ≤ 30`）/ `d31to60`（31~60）/ `d61to90`（61~90）/ `d90plus`（> 90）

自洽要求：`d0to30 + d31to60 + d61to90 + d90plus = openAmount`，且 `d31to60 + d61to90 + d90plus = M79 的 over30Amount`（同一口径的两个出口必须相等，e2e 断言）。

### 2.5 汇总 = 行累加

- summary 的 6 个金额与 5 个计数、账龄四档、逐供应商小计，**全部由逐到货单行在 Java 累加**（同 M60 纪律：不写第二条聚合 SQL，避免「合计 ≠ 行求和」）。
- 因此只有**一条** SQL：`selectGrIrRows`（全量行，不含 limit 也不含聚合）。
- `invoicedGross = Σ invoiced`（= `covered + over`），与 M79 的 `invoicedAmount`（= `covered`）分开命名，避免两个「已开票」混淆。

### 2.6 供应商小计

行按 `supplierId` 分组（`null` = 未指定供应商，一等分组、**恒排最后**，同 M60）。排序：`openAmount desc → overAmount desc → receiptCount desc → supplierId asc`（未指定最后）。

### 2.7 边界

- `MAX_ROWS = 20000`：全量行超过即报「到货单过多，请收窄区间或指定供应商」（三个端点同一闸门，同 M60 导出纪律）。
- 明细端点 `limit` 默认 500、上限 2000；`status` 筛选在 Java 侧做（`status` 本身是派生值），先过滤再截 `limit`，返回 `truncated` 标记。
- `from`/`to` 收 `String` 自解析（`LocalDate` 绑定非法值会被兜底成 HTTP 500）：区间左闭右开到货时间 `[from 00:00, to+1 00:00)`，`to` 早于 `from` 报「开始日期不能晚于结束日期」，格式非法一律「日期格式不正确」。
- `supplierId` 约定同 M71/M77：`null` 全部、`0` 只看未指定供应商。
- `keyword` 匹配到货单号 `receipt_no` 或供应商名，trim 后 ≤32 字。

## 3. 数据模型

**不新增表、不新增列、不新增索引。** 仅给 `PurchaseInvoiceQueryMapper.INVOICE_JOIN` 的派生表补两列（`red` 与 `inv_count`），让本版不必另写第二份「已开票」派生表：

```sql
LEFT JOIN (SELECT ii.receipt_id AS receipt_id,
                  SUM(ii.invoice_amount - ii.red_amount) AS invoiced,
                  SUM(ii.red_amount) AS red,
                  COUNT(DISTINCT ii.invoice_id) AS inv_count
           FROM pms_purchase_invoice_item ii
           JOIN pms_purchase_invoice inv ON inv.id = ii.invoice_id AND inv.deleted = 0 AND inv.status = 1
           WHERE ii.deleted = 0
           GROUP BY ii.receipt_id) f ON f.receipt_id = v.id
```

既有六处只读 `f.invoiced`，行为不变；`f.red` / `f.inv_count` 只给 M83 用。

## 4. 端点（3 个，全在 `/api/admin/purchase-invoices`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/gr-ir` | 汇总：五金额 + 五计数 + 账龄四档 + 逐供应商小计 |
| GET | `/gr-ir/rows` | 逐到货单明细：`from/to/supplierId/status/keyword/limit` |
| GET | `/gr-ir/export` | 明细 CSV 12 列，带 BOM；超 20000 行拒绝 |

`summary` 与 `rows` 共用 `GrIrTraceService.lines(from,to,supplierId,keyword)`。

## 5. 管理端

- **入口**：应付台账（`#/payables`）GR/IR 卡右下「差额溯源」按钮 → `GrIrTraceDrawer`（1180px）。
- **抽屉三段**：
  1. 五张金额卡（应付 / 已被票覆盖 / 未开票 / 超开票 / 缺价单）+ 账龄四档条（未开票金额分段，带占比）；
  2. 「按供应商」表（6 列：供应商 / 应付 / 未开票 / 超开票 / 单数 / 超 30 天未开）；
  3. 「逐到货单」表（10 列：到货单号 / 到货日 / 供应商 / 应付 / 净开票 / 未开票 / 超开 / 票数 / 已红冲 / 状态+账龄），状态筛选与导出在头部。
- `utils/grIrTrace.ts`：`statusLabelOf` / `statusTypeOf`（tag 配色）/ `ageBucketOf` / `agingPercentOf` / `csvHeaderOf` / `overOf` 等纯函数 + 单测。

## 6. 影响面清单

改动但语义不变：`PurchaseInvoiceQueryMapper.INVOICE_JOIN`（多两列）。

新增：`mapper/GrIrTraceRow.java`、`dto/GrIrTraceViews.java`、`service/GrIrTraceService.java`、`AdminPurchaseInvoiceController` 3 端点、`GrIrTraceServiceTest`、管理端 3 文件、第 58 套 e2e。

## 7. 测试与验收

- 后端：`GrIrTraceServiceTest` 覆盖两恒等式、五状态、四档账龄、缺价单不进合计、供应商小计与合计一致「未指定最后」、日期解析三类报错、行数超限、`limit` 与 `status` 过滤 + `truncated`。
- e2e 第 58 套 `scripts/gr_ir_trace_e2e.py`：造「未开票 / 部分开 / 已开满 / 超开 / 缺价」五类到货单 → 汇总六数、两恒等式、`over30` 与后三档相等 → 明细逐行状态与账龄 → 筛选（supplierId=0、status、keyword）→ 导出 12 列（缺价金额空串）→ 超限拒绝 → 权限（匿名 401 / 会员 403）→ 清场回基线。
- 管理端：`utils/grIrTrace.spec.ts`；四连（eslint / vitest / vue-tsc / build）。
- 全量 `mvn clean verify` + 全量 e2e 收口。

## 8. 不做

- 行级（到货明细行）拆分：发票不挂行，硬拆就是编数。
- 会计凭证 / GR-IR 科目余额 / 期末暂估入账：本版只做「差额可解释」，不做账务。
- 催票任务、提醒、邮件、供应商门户；账龄自定义门槛；多币种；按件的开票口径。
- 预付款 / 冲销已付（M80 的付款不回退，超开票只提示不阻断）。
- 修改 `open-receipts`（可开票清单）的行为：它继续只列「未开满」，本版是另一个视角，两者不合并。
