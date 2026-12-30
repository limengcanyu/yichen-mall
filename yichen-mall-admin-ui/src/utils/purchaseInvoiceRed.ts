/**
 * 采购红字发票（M82）的展示与本地前置校验纯函数。
 *
 * <p>四条口径：
 * <ol>
 *   <li><b>逐行红冲</b>：红冲额必须落到蓝字明细行上（{@code invoiceItemId}），
 *       一行可再冲 {@code 本行开票 − 已红冲}，服务端按条件 UPDATE 守额度、不按比例摊分；</li>
 *   <li><b>按分计算</b>：合计先转整数分再加，避免浮点尾差让「头金额 = 明细合计」对不上；</li>
 *   <li><b>净票额与超付是派生值</b>：净额 = 票面 − 已红冲、超付 = max(已付 − 净额, 0)，
 *       与服务端 {@code PurchaseInvoiceViews.netAmountOf / overPaidOf} 同口径；</li>
 *   <li><b>前置一次说完</b>：{@link redDraftBlockedReason} 把红字票号 / 日期 / 原因 / 逐行额度一次说清，
 *       页面据此禁用保存，不必点了才吃服务端报错。</li>
 * </ol>
 */
import type { PurchaseInvoiceLine } from '../api'
import { INVOICE_STATUS_VOIDED } from './purchaseInvoice'
import { formatMoney } from './purchaseAmount'

/** 红冲状态（与后端 PurchaseInvoiceViews 同值）：1 未红冲 / 2 部分红冲 / 3 全额红冲。 */
export const RED_NONE = 1
export const RED_PARTIAL = 2
export const RED_FULL = 3

/** 红冲状态配色：未冲灰、部分黄、全额红（全额意味着这张票已经不能作为付款依据）。 */
export function redStatusTagType(redStatus: number | null | undefined): 'info' | 'warning' | 'danger' {
  if (redStatus === RED_FULL) return 'danger'
  return redStatus === RED_PARTIAL ? 'warning' : 'info'
}

/** 红冲状态文案（后端也下发 redStatusLabel，这里给本地兜底与测试用）。 */
export function redStatusText(redStatus: number | null | undefined): string {
  if (redStatus === RED_FULL) return '全额红冲'
  return redStatus === RED_PARTIAL ? '部分红冲' : '未红冲'
}

/** 金额转整数分（四舍五入），所有算术都走分。 */
function centsOf(value: number | null | undefined): number {
  if (value === null || value === undefined || Number.isNaN(value)) return 0
  return Math.round(value * 100)
}

/** 分转金额（两位小数）。 */
function yuanOf(cents: number): number {
  return Math.round(cents) / 100
}

/** 净票额 = 票面 − 已红冲，负数收敛为 0（与服务端 netAmountOf 同口径）。 */
export function netAmountOf(amount: number | null | undefined, redAmount: number | null | undefined): number {
  const rest = centsOf(amount) - centsOf(redAmount)
  return yuanOf(rest > 0 ? rest : 0)
}

/** 一行可再冲额 = 本行开票 − 已红冲（负数收敛为 0）。 */
export function redCapOf(line: Pick<PurchaseInvoiceLine, 'invoiceAmount' | 'redAmount'>): number {
  return netAmountOf(line.invoiceAmount, line.redAmount)
}

/** 已付超过净票额的部分 = max(已付 − 净额, 0)；红冲后才可能大于 0（付款不回退）。 */
export function overPaidOf(paid: number | null | undefined, netAmount: number | null | undefined): number {
  const over = centsOf(paid) - centsOf(netAmount)
  return yuanOf(over > 0 ? over : 0)
}

/** 红冲明细合计（只算填了金额的行）。 */
export function sumRedAmounts(lines: { amount: number | null | undefined }[]): number {
  let cents = 0
  for (const line of lines) cents += centsOf(line.amount)
  return yuanOf(cents)
}

/** 默认红冲行：只列出还有额度可冲的行，金额留空由人填（不预填满额，避免误冲）。 */
export function defaultRedLines(items: PurchaseInvoiceLine[]): { invoiceItemId: number; amount: number | null }[] {
  return items
    .filter(item => redCapOf(item) > 0)
    .map(item => ({ invoiceItemId: item.id, amount: null }))
}

/** 红冲按钮的禁用原因；空串表示可以登记红冲（与后端前置校验同口径）。 */
export function redBlockedReason(row: {
  status: number | null | undefined
  netAmount: number | null | undefined
}): string {
  if (row.status === INVOICE_STATUS_VOIDED) return '已作废的发票不能登记红冲（额度已全额释放）'
  if (centsOf(row.netAmount) <= 0) return '这张票已全额红冲，没有可冲额度'
  return ''
}

/** 红冲草稿的本地前置校验：返回第一条拦因，空串表示可提交。 */
export function redDraftBlockedReason(draft: {
  redInvoiceNo: string
  redDate: string
  today: string
  invoiceDate: string
  reason: string
  lines: { invoiceItemId: number; amount: number | null | undefined; redCap: number }[]
}): string {
  const redInvoiceNo = draft.redInvoiceNo.trim()
  if (redInvoiceNo === '') return '请填写红字发票号'
  if (redInvoiceNo.length < 2 || redInvoiceNo.length > 64) return '红字发票号 2~64 字'
  if (!draft.redDate) return '请选择红冲日期'
  if (draft.redDate > draft.today) return '红冲日期不能晚于今天'
  if (draft.invoiceDate && draft.redDate < draft.invoiceDate) return '红冲日期不能早于原票开票日'
  const reason = draft.reason.trim()
  if (reason.length < 2) return '红冲原因至少 2 字'
  if (reason.length > 100) return '红冲原因最多 100 字'
  if (draft.lines.length === 0) return '这张票已经没有可冲的额度'
  // 只冲填了金额的行；留空表示这次不冲这一行
  const filled = draft.lines.filter(line => line.amount !== null && line.amount !== undefined)
  if (filled.length === 0) return '请至少填写一行红冲额'
  if (filled.length > 50) return '一张红字发票最多冲 50 行'
  const seen = new Set<number>()
  for (const line of filled) {
    if (seen.has(line.invoiceItemId)) return '同一行只能冲一次'
    seen.add(line.invoiceItemId)
    if (centsOf(line.amount) <= 0) return '每行红冲额必须大于 0'
    if (centsOf(line.amount) > centsOf(line.redCap)) {
      return `本行红冲额超过可冲额度 ${formatMoney(line.redCap)}`
    }
  }
  return ''
}
