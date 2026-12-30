/**
 * 采购发票（M77）的展示与本地前置校验纯函数。
 *
 * <p>五条口径：
 * <ol>
 *   <li><b>税额只认一个算式</b>：{@link invoiceTotals} 与服务端 `PurchaseInvoiceService.taxOf` 同口径
 *       （税额 = 不含税 × 税率 / 100，2 位四舍五入），前端算的只是「填的时候看到的预估」，落库以服务端为准；</li>
 *   <li><b>按分计算</b>：金额先转整数分再算，避免 `0.1 + 0.2` 这类浮点误差把预估差出 1 分；</li>
 *   <li><b>空不是 0</b>：入库金额缺价时是 `null`，{@link amountText} 渲染 `—` 而不是 `0.00`；</li>
 *   <li><b>价差带号</b>：累计开票 − 入库，超开为正（红）、欠开为负（黄）、为 0 灰；</li>
 *   <li><b>前置一次说完</b>：{@link draftBlockedReason} 把「没选供应商 / 没填发票号 / 日期未来 / 没选到货单 /
 *       金额超待开」一次说清，页面据此禁用保存，不让用户点了才吃报错。</li>
 * </ol>
 */
import type { PurchaseInvoiceOpenReceipt, PurchaseInvoiceStatus } from '../api'
import { formatMoney } from './purchaseAmount'

export const INVOICE_STATUS_ACTIVE = 1
export const INVOICE_STATUS_VOIDED = 2

/** 后端只收这四档税率（百分数）。 */
export const INVOICE_TAX_RATES = [0, 6, 9, 13] as const

/** 开票容差：与服务端 `yichen.mall.purchase.invoice-tolerance` 同口径（默认 1 分）。 */
export const INVOICE_TOLERANCE = 0.01

/** 票的付款状态（M80）：1 未付 / 2 部分付 / 3 已付清（与后端 PurchaseInvoiceViews 同值）。 */
export const PAY_STATUS_UNPAID = 1
export const PAY_STATUS_PARTIAL = 2
export const PAY_STATUS_PAID = 3

/** 付款状态配色：未付红、部分付黄、已付清绿（与应付台账的四态配色同族）。 */
export function invoicePayTagType(payStatus: number | null | undefined): 'danger' | 'warning' | 'success' {
  if (payStatus === PAY_STATUS_PAID) {
    return 'success'
  }
  return payStatus === PAY_STATUS_PARTIAL ? 'warning' : 'danger'
}

/** 已付 / 未付两行小字用的分组文案：作废票未付恒等于票额（后端已算好）。 */
export function paidUnpaidText(paid: number | null | undefined, unpaid: number | null | undefined): string {
  return `已付 ${formatMoney(paid ?? 0)} / 未付 ${formatMoney(unpaid ?? 0)}`
}

/** 状态标签色：有效绿、已作废灰（作废不是异常，只是额度释放）。 */
export function invoiceStatusTagType(status: number | null | undefined): 'success' | 'info' {
  return status === INVOICE_STATUS_VOIDED ? 'info' : 'success'
}

/** 金额转整数分（四舍五入），所有算术都走分。 */
function centsOf(value: number | null | undefined): number {
  if (value === null || value === undefined || Number.isNaN(value)) return 0
  return Math.round(value * 100)
}

/** 分转金额（两位小数），避免浮点尾差。 */
function yuanOf(cents: number): number {
  return Math.round(cents) / 100
}

/** 税额（元）= 不含税 × 税率 / 100，按分四舍五入；与服务端同口径。 */
export function taxAmountOf(amount: number, rate: number): number {
  return yuanOf(Math.round((centsOf(amount) * rate) / 100))
}

/** 一张发票的三个金额：不含税 / 税额 / 价税合计。 */
export function invoiceTotals(amount: number, rate: number): { amount: number; tax: number; total: number } {
  const cents = centsOf(amount)
  const tax = Math.round((cents * rate) / 100)
  return { amount: yuanOf(cents), tax: yuanOf(tax), total: yuanOf(cents + tax) }
}

/** 多行开票额合计（只算填了金额的行，空行当 0 但由 {@link draftBlockedReason} 拦）。 */
export function sumInvoiceAmounts(lines: { amount: number | null }[]): number {
  let cents = 0
  for (const line of lines) cents += centsOf(line.amount)
  return yuanOf(cents)
}

/** 草稿合计：不含税合计 + 按税率算的税额 + 价税合计。 */
export function draftTotals(
  lines: { amount: number | null }[],
  rate: number,
): { amount: number; tax: number; total: number; count: number } {
  const amount = sumInvoiceAmounts(lines)
  const totals = invoiceTotals(amount, rate)
  return { ...totals, count: lines.length }
}

/** 到货单待开票额 = 入库 − 已开（负数收敛到 0，容差内的超开不显示负待开）。 */
export function remainingAmount(payable: number | null | undefined, invoiced: number | null | undefined): number {
  const rest = centsOf(payable) - centsOf(invoiced)
  return yuanOf(rest > 0 ? rest : 0)
}

/** 金额文案：null / undefined 显示 `—`（缺价不是 0）。 */
export function amountText(value: number | null | undefined): string {
  if (value === null || value === undefined) return '—'
  return formatMoney(value)
}

/** 价差文案：null 显示 `—`，0 显示 `0.00`，其余带正负号。 */
export function diffText(value: number | null | undefined): string {
  if (value === null || value === undefined) return '—'
  const cents = centsOf(value)
  if (cents === 0) return '0.00'
  return `${cents > 0 ? '+' : '−'}${formatMoney(Math.abs(yuanOf(cents)))}`
}

/** 价差语气：0 灰、超开红、欠开黄、缺价灰。 */
export function diffTone(value: number | null | undefined): 'zero' | 'plus' | 'minus' | 'none' {
  if (value === null || value === undefined) return 'none'
  const cents = centsOf(value)
  if (cents === 0) return 'zero'
  return cents > 0 ? 'plus' : 'minus'
}

/** 已作废的发票不能再次作废（后端幂等，前端不给按钮）。 */
export function canVoid(status: PurchaseInvoiceStatus | number | null | undefined): boolean {
  return status !== INVOICE_STATUS_VOIDED
}

/** 作废按钮的禁用原因；空串表示可作废。 */
export function voidBlockedReason(status: PurchaseInvoiceStatus | number | null | undefined): string {
  return status === INVOICE_STATUS_VOIDED ? '这张发票已作废（作废不可撤销，要改请重新登记）' : ''
}

/** 可开票行的一句话：入库 / 已开 / 待开。 */
export function openReceiptLabel(row: PurchaseInvoiceOpenReceipt): string {
  return `入库 ${formatMoney(row.payableAmount)} · 已开 ${formatMoney(row.invoicedAmount)} · 待开 ${formatMoney(row.openAmount)}`
}

/** 登记草稿的本地前置校验：返回第一条拦因，空串表示可提交。 */
export function draftBlockedReason(draft: {
  supplierId: number | null
  invoiceNo: string
  invoiceDate: string
  taxRate: number
  today: string
  lines: { receiptId: number; amount: number | null; openAmount: number }[]
}): string {
  if (!draft.supplierId) return '请先选择供应商'
  if (draft.invoiceNo.trim() === '') return '请填写供应商发票号'
  if (draft.invoiceNo.trim().length > 32) return '发票号最多 32 字'
  if (!draft.invoiceDate) return '请选择开票日期'
  if (draft.invoiceDate > draft.today) return '开票日期不能晚于今天'
  if (!(INVOICE_TAX_RATES as readonly number[]).includes(draft.taxRate)) return '税率只能是 0 / 6 / 9 / 13'
  if (draft.lines.length === 0) return '请至少勾选一张到货单'
  if (draft.lines.length > 50) return '一张发票最多开 50 张到货单'
  const seen = new Set<number>()
  for (const line of draft.lines) {
    if (seen.has(line.receiptId)) return '同一张到货单只能填一次'
    seen.add(line.receiptId)
    if (line.amount === null || centsOf(line.amount) <= 0) return '每行开票金额必须大于 0'
    if (centsOf(line.amount) > centsOf(line.openAmount) + centsOf(INVOICE_TOLERANCE)) {
      return `本次开票金额超过该单待开票额 ${formatMoney(line.openAmount)}`
    }
  }
  return ''
}

/** 选中若干到货单后的默认开票额（按待开票额全额开）。 */
export function defaultAmounts(rows: PurchaseInvoiceOpenReceipt[]): { receiptId: number; amount: number }[] {
  return rows.map(row => ({ receiptId: row.receiptId, amount: row.openAmount }))
}

/** 发票状态文案（后端也下发 statusLabel，这里只给本地兜底与测试用）。 */
export function invoiceStatusText(status: number | null | undefined): string {
  return status === INVOICE_STATUS_VOIDED ? '已作废' : '有效'
}
