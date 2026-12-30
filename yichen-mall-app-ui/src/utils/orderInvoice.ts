/**
 * 订单开票（M78）买家侧的纯函数。
 *
 * <p>四条口径：
 * <ol>
 *   <li><b>金额不由买家填</b>：可开票额 = 实付 − 已退商品额 − 已退运费（含运费），服务端算、服务端存；</li>
 *   <li><b>抬头两套规则</b>：个人不要税号且只能普票，企业必填 15~20 位大写字母数字税号；</li>
 *   <li><b>状态决定动作</b>：0 待开票可撤销，1 已开票只读，2 已驳回可重提（旧单本身不可动）；</li>
 *   <li><b>一句话讲清</b>：{@link applyBlockedReason} 返回第一个挡住的问题，页面据此禁用提交。</li>
 * </ol>
 */

export const INVOICE_STATUS_PENDING = 0
export const INVOICE_STATUS_ISSUED = 1
export const INVOICE_STATUS_REJECTED = 2
export const INVOICE_STATUS_CANCELED = 3

export const TITLE_TYPE_PERSONAL = 1
export const TITLE_TYPE_COMPANY = 2

export const INVOICE_TYPE_NORMAL = 1
export const INVOICE_TYPE_SPECIAL = 2

export interface InvoiceDraft {
  titleType: number
  title: string
  taxNo: string
  email: string
  invoiceType: number
  remark: string
}

/** 空白表单：默认个人 + 普票（最省事的路径）。 */
export function emptyDraft(): InvoiceDraft {
  return {
    titleType: TITLE_TYPE_PERSONAL,
    title: '',
    taxNo: '',
    email: '',
    invoiceType: INVOICE_TYPE_NORMAL,
    remark: '',
  }
}

/** 税号：15~20 位大写字母或数字（服务端会统一转大写再校验）。 */
export function isValidTaxNo(value: string): boolean {
  return /^[A-Z0-9]{15,20}$/.test(value.trim().toUpperCase())
}

/** 邮箱：宽松格式，与服务端同一条正则。 */
export function isValidEmail(value: string): boolean {
  return /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(value.trim())
}

/** 个人抬头不能开专票；切换抬头类型时用它把类型拉回普票。 */
export function invoiceTypeFor(titleType: number, invoiceType: number): number {
  if (titleType === TITLE_TYPE_PERSONAL) return INVOICE_TYPE_NORMAL
  return invoiceType === INVOICE_TYPE_SPECIAL ? INVOICE_TYPE_SPECIAL : INVOICE_TYPE_NORMAL
}

/** 提交前校验：返回空串表示可提交，否则是第一个问题。 */
export function applyBlockedReason(draft: InvoiceDraft): string {
  if (draft.titleType !== TITLE_TYPE_PERSONAL && draft.titleType !== TITLE_TYPE_COMPANY) {
    return '请选择抬头类型'
  }
  const title = draft.title.trim()
  if (title === '') return '请填写发票抬头'
  if (title.length > 64) return '发票抬头最多 64 字'
  const taxNo = draft.taxNo.trim()
  if (draft.titleType === TITLE_TYPE_COMPANY) {
    if (taxNo === '') return '企业抬头必须填写税号'
    if (!isValidTaxNo(taxNo)) return '税号格式不正确（15~20 位大写字母或数字）'
  } else if (taxNo !== '') {
    return '个人抬头不需要税号'
  }
  if (draft.email.trim() === '') return '请填写接收邮箱'
  if (!isValidEmail(draft.email)) return '邮箱格式不正确'
  if (draft.titleType === TITLE_TYPE_PERSONAL && draft.invoiceType === INVOICE_TYPE_SPECIAL) {
    return '个人抬头只能开电子普通发票'
  }
  if (draft.remark.trim().length > 200) return '备注最多 200 字'
  return ''
}

/** 提交体：税号按抬头类型给或不给，空串转 undefined（后端要「个人必须为空」）。 */
export function applyBodyOf(draft: InvoiceDraft) {
  const taxNo = draft.titleType === TITLE_TYPE_COMPANY ? draft.taxNo.trim().toUpperCase() : ''
  const remark = draft.remark.trim()
  return {
    titleType: draft.titleType,
    title: draft.title.trim(),
    taxNo: taxNo === '' ? undefined : taxNo,
    email: draft.email.trim(),
    invoiceType: invoiceTypeFor(draft.titleType, draft.invoiceType),
    remark: remark === '' ? undefined : remark,
  }
}

/** 只有待开票的申请能撤销。 */
export function canCancelInvoice(status: number | null | undefined): boolean {
  return status === INVOICE_STATUS_PENDING
}

/**
 * 发票卡片的展示态：
 * - `no-application` 还没申请（可提交）
 * - `pending` 已提交待开票（可撤销、可提醒）
 * - `issued` 已开票（只读，展示发票号）
 * - `rejected` 已驳回（展示原因，可重新申请）
 * - `canceled` 已撤销（可重新申请）
 */
export type InvoiceCardMode = 'no-application' | 'pending' | 'issued' | 'rejected' | 'canceled'

export function cardModeOf(status: number | null | undefined): InvoiceCardMode {
  switch (status) {
    case INVOICE_STATUS_PENDING:
      return 'pending'
    case INVOICE_STATUS_ISSUED:
      return 'issued'
    case INVOICE_STATUS_REJECTED:
      return 'rejected'
    case INVOICE_STATUS_CANCELED:
      return 'canceled'
    default:
      return 'no-application'
  }
}

/** 可开票额的展示文案：含运费口径，下界 0（不让买家看到负数）。 */
export function payableOf(
  payAmount: number | null | undefined,
  refundedAmount: number | null | undefined,
  refundedFreight: number | null | undefined,
): number {
  const pay = numberOrZero(payAmount)
  const refunded = numberOrZero(refundedAmount)
  const freight = numberOrZero(refundedFreight)
  return Math.max(Math.round((pay - refunded - freight) * 100) / 100, 0)
}

/** 订单是否可以申请开票：已支付 / 已发货 / 已完成，且净额 > 0。 */
export function canApplyInvoice(orderStatus: number | null | undefined, payable: number): boolean {
  const paid = orderStatus === 1 || orderStatus === 2 || orderStatus === 3
  return paid && payable > 0
}

/** 「已驳回」提示文案：带原因，原因缺失时给通用句。 */
export function rejectedText(reason: string | null | undefined): string {
  const text = (reason || '').trim()
  return text === '' ? '申请被驳回，可以按当前金额重新申请' : `申请被驳回：${text}`
}

function numberOrZero(value: number | null | undefined): number {
  if (value === null || value === undefined || Number.isNaN(value)) return 0
  return value
}
