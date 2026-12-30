/**
 * 销项发票红冲（M81）的展示与前置校验纯函数。
 *
 * <p>三条口径：
 * <ol>
 *   <li><b>额度只认服务端</b>：可红冲 = {@code max(min(票面, 退款合计) − 已红冲, 0)}，前端只用服务端下发的
 *       {@code redRemain} 做默认值与「超额就先拦一次」，真正判定仍在服务层；</li>
 *   <li><b>金额按分算</b>：{@link redCapOf} 全部换成整数分，避免 `0.1 + 0.2` 这类浮点尾巴；</li>
 *   <li><b>状态派生</b>：{@link redStatusOf} 与后端 `OrderInvoiceViews.redStatusOf` 同口径，
 *       前端不落任何状态字段，只负责配色与文案。</li>
 * </ol>
 */
import type { OrderInvoiceRow } from '../api'

export const RED_NONE = 1 as const
export const RED_PENDING = 2 as const
export const RED_DONE = 3 as const

/** 红冲状态文案（与后端 `redStatusLabelOf` 同口径）。 */
export const RED_STATUS_OPTIONS: { value: number; label: string }[] = [
  { value: RED_NONE, label: '无需红冲' },
  { value: RED_PENDING, label: '待红冲' },
  { value: RED_DONE, label: '已红冲' },
]

export function redStatusLabelOf(status: number | null | undefined): string {
  const hit = RED_STATUS_OPTIONS.find((item) => item.value === status)
  return hit ? hit.label : ''
}

/** 红冲状态配色：无需灰、待红冲橙、已红冲绿。 */
export function redTagType(status: number | null | undefined): 'info' | 'warning' | 'success' {
  if (status === RED_PENDING) return 'warning'
  if (status === RED_DONE) return 'success'
  return 'info'
}

/**
 * 可红冲额度（唯一实现，单位元）：{@code max(min(票面, 退款合计) − 已红冲, 0)}。
 *
 * <p>取小的原因同后端：退款少于票面只能冲退掉的部分；票面小于退款被票面封顶。
 */
export function redCapOf(
  invoicedAmount: number | null | undefined,
  refundedTotal: number | null | undefined,
  redAmount: number | null | undefined,
): number {
  const cap = Math.min(centsOf(invoicedAmount), centsOf(refundedTotal)) - centsOf(redAmount)
  return Math.max(cap, 0) / 100
}

/** 票维度红冲状态（派生）：未开票 / 未退款 → 无需；还有余额 → 待红冲；冲满 → 已红冲。 */
export function redStatusOf(
  invoiceStatus: number | null | undefined,
  invoicedAmount: number | null | undefined,
  refundedTotal: number | null | undefined,
  redAmount: number | null | undefined,
): number {
  if (invoiceStatus !== 1) return RED_NONE
  if (centsOf(refundedTotal) <= 0) return RED_NONE
  return redCapOf(invoicedAmount, refundedTotal, redAmount) > 0 ? RED_PENDING : RED_DONE
}

/**
 * 台账「金额」列下的小字：已红冲 / 剩余。
 *
 * <p>未退款或未开票返回空串（不占行高）；开票但没冲过也返回空串，避免一行行都是 `¥0.00` 噪音。
 */
export function redTextOf(
  row: Pick<OrderInvoiceRow, 'redAmount' | 'redRemain' | 'redStatus'>,
): string {
  if (row.redStatus === RED_DONE) return `已全额红冲 ${money(row.redAmount)}`
  if (row.redStatus === RED_PENDING) {
    const red = centsOf(row.redAmount) > 0 ? `已红冲 ${money(row.redAmount)} · ` : ''
    return `${red}待冲 ${money(row.redRemain)}`
  }
  return ''
}

export interface RedDraft {
  amount: number | null
  redInvoiceNo: string
  redDate: string
  reason: string
  today: string
  cap: number
}

/** 登记红冲表单的前置校验：一次说完第一个挡住的问题（服务端仍会重判一次）。 */
export function redFormBlockedReason(draft: RedDraft): string {
  if (draft.amount === null || draft.amount === undefined || Number.isNaN(draft.amount)) {
    return '请填写红冲金额'
  }
  if (draft.amount <= 0) return '红冲金额必须大于 0'
  if (Math.abs(draft.amount * 100 - Math.round(draft.amount * 100)) > 1e-6) {
    return '红冲金额最多 2 位小数'
  }
  if (draft.amount > draft.cap) {
    return `可红冲 ${money(draft.cap)} 元，本次 ${money(draft.amount)} 元`
  }
  const no = draft.redInvoiceNo.trim()
  if (no.length < 2 || no.length > 64) return '红字发票号 2~64 字'
  if (draft.redDate !== '' && draft.redDate > draft.today) return '红冲日期不能晚于今天'
  const reason = draft.reason.trim()
  if (reason.length < 2) return '红冲原因至少 2 个字'
  if (reason.length > 100) return '红冲原因最多 100 字'
  return ''
}

/** 红冲按钮的禁用原因（空串表示可点）。 */
export function redBlockedReason(row: Pick<OrderInvoiceRow, 'status' | 'redStatus'> | null | undefined): string {
  if (!row) return '请选择一条开票申请'
  if (row.status !== 1) return '只有已开票的发票可以登记红冲'
  if (row.redStatus === RED_NONE) return '该订单尚未发生退款，无需红冲'
  if (row.redStatus === RED_DONE) return '该发票已按退款金额全部红冲'
  return ''
}

function centsOf(value: number | null | undefined): number {
  if (value === null || value === undefined || Number.isNaN(value)) return 0
  return Math.round(value * 100)
}

/** 金额文本：空 → `—`，否则两位小数（与 orderInvoice.money 同格式）。 */
export function money(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return value.toFixed(2)
}
