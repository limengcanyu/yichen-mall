/**
 * 订单开票（M78）的展示与本地前置校验纯函数。
 *
 * <p>五条口径：
 * <ol>
 *   <li><b>金额只认服务端</b>：可开票额 = 实付净额（`pay_amount − refunded_amount − refunded_freight`，含运费），
 *       前端不传金额、也不算金额，只把服务端给的快照与「此刻」值摆一起；</li>
 *   <li><b>变了就拦</b>：{@link amountChanged} 判断申请金额与此刻可开票额是否一致，不一致时开票按钮直接禁用并给出原因，
 *       不让用户点了才吃「请让买家撤销后重新申请」；</li>
 *   <li><b>状态各管一段</b>：只有 0 待开票能开票 / 驳回；买家侧只有 0 待开票能撤销，其余只读；</li>
 *   <li><b>抬头两套规则</b>：个人不要税号且只能普票，企业必填 15~20 位大写字母数字税号；</li>
 *   <li><b>前置一次说完</b>：{@link applyBlockedReason} / {@link issueBlockedReason} 把禁用原因一句话讲清。</li>
 * </ol>
 */
import type { OrderInvoiceRow, OrderInvoiceStatus } from '../api'

export const INVOICE_STATUS_PENDING = 0 as const
export const INVOICE_STATUS_ISSUED = 1 as const
export const INVOICE_STATUS_REJECTED = 2 as const
export const INVOICE_STATUS_CANCELED = 3 as const

export const TITLE_TYPE_PERSONAL = 1
export const TITLE_TYPE_COMPANY = 2

export const INVOICE_TYPE_NORMAL = 1
export const INVOICE_TYPE_SPECIAL = 2

/** 抬头 / 类型 / 状态的下拉与页签文案，和后端 `OrderInvoiceViews` 的 label 方法同口径。 */
export const STATUS_OPTIONS: { value: OrderInvoiceStatus; label: string }[] = [
  { value: INVOICE_STATUS_PENDING, label: '待开票' },
  { value: INVOICE_STATUS_ISSUED, label: '已开票' },
  { value: INVOICE_STATUS_REJECTED, label: '已驳回' },
  { value: INVOICE_STATUS_CANCELED, label: '已撤销' },
]

/** 状态标签色：待开票警示、已开票成功、已驳回危险、已撤销灰。 */
export function invoiceStatusTagType(
  status: number | null | undefined,
): 'warning' | 'success' | 'danger' | 'info' {
  switch (status) {
    case INVOICE_STATUS_PENDING:
      return 'warning'
    case INVOICE_STATUS_ISSUED:
      return 'success'
    case INVOICE_STATUS_REJECTED:
      return 'danger'
    default:
      return 'info'
  }
}

/** 只有待开票的申请可以开票或驳回。 */
export function canIssue(status: number | null | undefined): boolean {
  return status === INVOICE_STATUS_PENDING
}

/** 开票按钮的禁用原因（空串表示可点）。 */
export function issueBlockedReason(status: number | null | undefined): string {
  if (status === INVOICE_STATUS_PENDING) return ''
  if (status === INVOICE_STATUS_ISSUED) return '已开过票，不能重复开'
  if (status === INVOICE_STATUS_REJECTED) return '已驳回，需买家重新申请'
  return '已撤销，不能开票'
}

/** 申请金额与「此刻」可开票额是否已经不一致（单位元，按分比较避免浮点误差）。 */
export function amountChanged(amount: number | null | undefined, payable: number | null | undefined): boolean {
  return centsOf(amount) !== centsOf(payable)
}

/**
 * 开票前置校验：状态 + 金额是否还一致。
 *
 * <p>返回空串表示可以开票；否则是给用户看的一句话（页面也用它做按钮 title）。
 */
export function issueGuardReason(
  row: Pick<OrderInvoiceRow, 'status' | 'amount'> | null | undefined,
  payable: number | null | undefined,
): string {
  if (!row) return '请选择一条开票申请'
  const blocked = issueBlockedReason(row.status)
  if (blocked !== '') return blocked
  if (amountChanged(row.amount, payable)) return '订单已发生退款，可开票额已变，请让买家撤销后重新申请'
  return ''
}

function centsOf(value: number | null | undefined): number {
  if (value === null || value === undefined || Number.isNaN(value)) return 0
  return Math.round(value * 100)
}

/** 税号：15~20 位大写字母或数字（前端只做即时提示，服务端再校验一遍）。 */
export function isValidTaxNo(value: string): boolean {
  return /^[A-Z0-9]{15,20}$/.test(value.trim().toUpperCase())
}

/** 邮箱：宽松格式，和服务端同一条正则。 */
export function isValidEmail(value: string): boolean {
  return /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(value.trim())
}

export interface ApplyDraft {
  titleType: number
  title: string
  taxNo: string
  email: string
  invoiceType: number
}

/** 买家申请表单的前置校验：一次说完第一个挡住的问题。 */
export function applyBlockedReason(draft: ApplyDraft): string {
  const title = draft.title.trim()
  if (draft.titleType !== TITLE_TYPE_PERSONAL && draft.titleType !== TITLE_TYPE_COMPANY) {
    return '请选择抬头类型'
  }
  if (title === '') return '请填写发票抬头'
  if (title.length > 64) return '发票抬头最多 64 字'
  const taxNo = draft.taxNo.trim()
  if (draft.titleType === TITLE_TYPE_COMPANY) {
    if (taxNo === '') return '企业抬头必须填写税号'
    if (!isValidTaxNo(taxNo)) return '税号格式不正确（15~20 位大写字母或数字）'
  } else if (taxNo !== '') {
    return '个人抬头不需要税号'
  }
  const email = draft.email.trim()
  if (email === '') return '请填写接收邮箱'
  if (!isValidEmail(email)) return '邮箱格式不正确'
  if (draft.invoiceType !== INVOICE_TYPE_NORMAL && draft.invoiceType !== INVOICE_TYPE_SPECIAL) {
    return '请选择发票类型'
  }
  if (draft.titleType === TITLE_TYPE_PERSONAL && draft.invoiceType === INVOICE_TYPE_SPECIAL) {
    return '个人抬头只能开电子普通发票'
  }
  return ''
}

/** 管理端开票抽屉的前置校验：发票号必填、日期不能晚于今天、链接要带 http(s)。 */
export function issueFormBlockedReason(form: {
  invoiceNo: string
  issuedAt: string
  invoiceUrl: string
  today: string
}): string {
  const invoiceNo = form.invoiceNo.trim()
  if (invoiceNo === '') return '请填写发票号'
  if (invoiceNo.length > 64) return '发票号最多 64 字'
  if (form.issuedAt !== '' && form.issuedAt > form.today) return '开票日期不能晚于今天'
  const url = form.invoiceUrl.trim()
  if (url !== '' && !url.startsWith('http://') && !url.startsWith('https://')) {
    return '发票链接必须以 http:// 或 https:// 开头'
  }
  if (url.length > 512) return '发票链接最多 512 字'
  return ''
}

/** 买家侧撤销按钮的禁用原因（空串表示可点）。 */
export function cancelBlockedReason(status: number | null | undefined): string {
  return status === INVOICE_STATUS_PENDING ? '' : '只有待开票的申请可以撤销'
}

/** 详情里「申请金额 vs 此刻可开票额」的提示行（一致时返回空串）。 */
export function amountHint(row: Pick<OrderInvoiceRow, 'amount'>, payable: number | null | undefined): string {
  if (!amountChanged(row.amount, payable)) return ''
  return `申请时金额 ${money(row.amount)} 元，此刻可开票 ${money(payable)} 元 —— 退款后金额已变，直接开票会被拒`
}

/** 金额文本：空 → `—`，否则两位小数（不千分位，配表格右对齐更整齐）。 */
export function money(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return value.toFixed(2)
}
