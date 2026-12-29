# 易宸商城 YiChen Mall v0.74.0 · 采购发票登记与三单匹配（供应商开了多少票，一次看清）

> M61 知道「这批入库该付多少」、M71 知道「付了多少」、M76 知道「钱到没到」，
> 但月末审计问的两句一直没人答得上来：**已入库未开票（GR/IR）还有多少**、
> **这张到货单开的票，金额跟入库金额对得上吗**。
> 本版给发票一个落点：发票挂到到货单上，待开票额 = 入库金额 − 已开票额，
> 三单价差现算现看。对标 SAP `MIRO` / Oracle `AP Invoice` 的「发票是独立维度」。

## 一、做了什么

- **`V54__purchase_invoice.sql`** —— 新建 `pms_purchase_invoice`（`invoice_no` ≤32 / `supplier_id` + `supplier_name` 快照 / `invoice_date` 不许未来 / `amount` 不含税 / `tax_rate` / `tax_amount` / `total_amount` / `item_count` / `status`（1 有效 / 2 已作废）/ `created_by` / `created_at` / `void_reason` ≤100 / `voided_by` / `voided_at` / `remark` ≤255）+ `pms_purchase_invoice_item`（`receipt_id` + `receipt_no` 快照 / `invoice_amount` 本次开票额 / `sort_no`），4 条索引；两表都**不建带 `deleted` 的唯一键**（同号报警与一单多次开票都由 Service 现查）——同 M30 / M31 / M49 / M76 的坑。
- **发票是另一个维度** —— 不参与应付金额算式（应付仍是 M61 `Σ(合格+让步) × 成本价` 现算）、不改付款（M71 仍按到货单冲销）、不动库存、不写库存流水。「已入库未开票」由 `入库 − 有效票已开` 现算得出，不落冗余列。
- **金额唯一算式** —— `amount = Σ 明细`（服务端重算，不信前端）、`taxAmount = amount × taxRate / 100`（2 位 HALF_UP）、`totalAmount = amount + taxAmount`；税率只收 **0 / 6 / 9 / 13**；发票是快照，之后改成本价 / 补到货金额 / 改供应商名都不回刷。
- **待开票额度** —— `open = payable − invoiced`（`invoiced` 只算 `status = 1` 的有效票），容差 `yichen.mall.purchase.invoice-tolerance` 默认 1 分；超开拒绝并给出「「RRx」待开票 X 元，本次 Y 元」；**缺成本价的到货单不进清单、禁止开票**（`pendingCostCount` 计数提示）；**未指定供应商的到货单不许开**（发票必须有主体）。
- **一单可分多次开票** —— 先开一半再开剩余，待开票额逐次回落，开满即从「可开票清单」消失；明细**只存本次开票额、不存入库金额快照**（否则补价后两套数打架），开票当时的额度用 `openBefore` 现算回看，累计价差用 `diffAfter` 给。
- **作废只置状态** —— `1 → 2` 条件更新，写时间 / 人 / 原因，金额与明细不动；额度按状态过滤自动释放，同号可重登；重复作废幂等且不覆盖首次原因。
- **三单价差** —— `累计开票 − 入库金额`，欠开为负、超开为正；`summary` 给出 `diffReceiptCount` / `diffAmount`，台账 KPI 直接显示「还差多少没开 / 超开多少」。
- **7 端点** `/api/admin/purchase-invoices` —— `GET`（区间 / 供应商 / 状态 / 关键词 / 分页，含作废）、`/summary`（区间有效票三金额 + 全量待开票 + 价差）、`/open-receipts`（可开票清单，默认 50 上限 200）、`/{id}`（头 + 逐行 `openBefore` / `diffAfter`）、`POST`（登记，含并发二次校验）、`POST /{id}/void`、`/export`（12 列 CSV + BOM，>5000 行拒绝不截断）。
- **管理端「采购发票」独立页**（`#/purchase-invoices`，菜单挂「银行对账」之后）—— 4 张 KPI（区间有效票 / 不含税与价税 / 当前待开票 / 三单价差）+ 缺价 banner + 日期区间 · 供应商 · 状态 · 关键词四段筛选 + 9 列台账 + 分页 + 导出 + 四段口径脚注。
- **两个抽屉** —— 760px 登记抽屉（选供应商 → 拉可开票到货单 → 勾选 → 逐行金额默认取满可改小 → 实时预告不含税 / 税额 / 价税合计 → 有阻塞项禁用保存）；900px 详情抽屉（头 + 4 个金额卡 + 6 列明细 + 作废 alert + 作废按钮）。

## 二、口径（这一版的争议点都在这里）

- **发票不冲减应付是刻意的**：一旦让发票参与应付，就要回答暂估、冲回、价差分摊到存货还是当期损益，属于会计期逻辑。本版把不一致**显式暴露**成三单价差，而不是悄悄抹平。
- **明细不存入库金额快照**：入库金额是 M61 现算值，明细再存一份，补成本价后必然两套数打架；「当时还能开多少」用 `openBefore` 现算回看即可。
- **同号只在「同供应商 + 有效票」内唯一**：现实里不同供应商各自编号，跨供应商撞号是正常的；作废后同号可重登。
- **容差 1 分**：税额与不含税是两次 2 位四舍五入，允许 1 分误差，但**超开一律拒绝**并给出剩余可开额。
- **缺价即不可开**：`payable` 有一行缺成本价就是 null，开多少都是猜的；补上成本价后自动变可开，不需要迁移数据。
- **作废是整张**：不做部分作废，也不做红冲——要改就作废重开。
- **不做**：发票附件 / OCR / 进项抵扣台账 / 采购单（PO）级三单匹配 / 暂估与冲回 / 发票账龄 / 审批流。

## 三、踩到的真缺陷

1. **`openReceiptTotals` 空集 500**：`SUM(CASE WHEN a.amount IS NULL THEN 1 ELSE 0 END)` 映射到 `long`，干净库上「一张缺价单都没有」时返回 `NULL` → `ReflectionException` → 接口 500「系统繁忙」。与 M68 `DiscountQueryMapper` 完全同一个坑；修法补 `COALESCE(..., 0)`，第 53 套 e2e 的第一条汇总断言即时复现并守住。
2. **补货单创建返回不是 `{id}`**：真实结构是 `{orderId, replenishNo, created, orders[], skipped[]}`，e2e 拿 `data.id` 会把 `None` 拼进 URL，后端 `NumberFormatException` → 500。改从 `orders[0].orderId` 取。
3. **补货明细数量字段是 `suggestQty` 不是 `qty`**：拿错就传 `arrivedQty=0`，报「到货件数至少 1」。
4. **缺价必须「下单时就没成本价」**：`payable` 取**下单快照** `order_item.cost_price`，事后清 SKU 成本价不影响已下单的到货金额；造缺价数据要「先清成本价 → 下单 → 恢复成本价 → 到货」。
5. **`pms_replenish_receipt` 没有 `arrived_at`**：视图里的 `arrivedAt` 是 `created_at` 派生，e2e 直查要用 `created_at`。
6. **checkstyle `UnusedImports` 对静态 import 也生效**：`import static org.mockito.Mockito.times` 未用同样拦在 `verify`（定向 `-Dtest` 不跑 checkstyle，所以第一次全量才红）。

## 四、验收证据

- **后端** 1882 → **1914** 单测（`PurchaseInvoiceServiceTest` 32 例），九个模块 JaCoCo 门槛全过（整体行 **86.76%** / 分支 **74.31%**）+ checkstyle + spotless 全过；容器内 `V54` 应用成功（schema = 54）。
- **管理端** vitest 758 → **773** 例（53 文件，`utils/purchaseInvoice.spec.ts` 15 例）、`vue-tsc --noEmit` 0 错、eslint 干净、build 通过；H5 未改（291 例）。
- **第 53 套 `scripts/purchase_invoice_e2e.py` 89 项**并入 `scripts/ci-e2e.sh`（累计 **53 套**）：可开票清单 / 登记 13 类校验 / 金额口径 / 一单多次开 / 台账与汇总 / 导出 / 作废 / 三单价差 / 缺价 / 只读 / 权限 / 清场；清场按本套发票号前缀与补货单 id 删，汇总与基线做差。
- **真机**：3 张到货单（3,540 / 5,040 / 1,832）→ `FP20261228001`（3,540 × 13% = 460.20，价税 4,000.20）/ `FP20261228002`（先开一半 2,520）/ `FP20261228003`（1,832 × 6%，已作废「供应商重开，金额有误」）；台账 KPI 显示「区间有效 2 张、当前待开 4,352.00、三单价差 −4,352.00」。

## 五、截图

- `docs/screenshots/admin-purchase-invoices.png` —— 采购发票台账（4 张 KPI + 缺价 banner + 四段筛选 + 3 行台账含已作废 + 四段口径）
- `docs/screenshots/admin-purchase-invoice-create.png` —— 登记抽屉（760px，供应商已选 + 可开票到货单 + 逐行金额 + 不含税 / 税额 / 价税合计预告）
- `docs/screenshots/admin-purchase-invoice-detail.png` —— 发票详情抽屉（900px，4 个金额卡 + 6 列明细含开票前待开与累计价差）

详见 `docs/设计_M77-采购发票与三单匹配.md`。
