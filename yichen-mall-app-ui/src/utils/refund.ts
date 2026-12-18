/** 退款单文案与申请原因（前端展示口径，状态码与后端 RefundStatus 一致）。 */
export interface RefundStatusMeta {
  label: string
  color: string
  tip: string
}

export const REFUND_STATUS_META: Record<number, RefundStatusMeta> = {
  0: { label: '待审核', color: '#8b5cf6', tip: '商家会尽快处理，期间可撤销申请' },
  1: { label: '已退款', color: '#12b76a', tip: '退款已通过原支付渠道退回' },
  2: { label: '已拒绝', color: '#ef4444', tip: '商家拒绝了本次退款，可联系客服协商' },
  3: { label: '已撤销', color: '#9aa0b4', tip: '你已撤销本次退款申请' },
}

export const UNKNOWN_REFUND_STATUS: RefundStatusMeta = { label: '未知', color: '#9aa0b4', tip: '' }

export function refundStatusMeta(status: number | null | undefined): RefundStatusMeta {
  if (status === null || status === undefined) return UNKNOWN_REFUND_STATUS
  return REFUND_STATUS_META[status] ?? UNKNOWN_REFUND_STATUS
}

/** 申请页可选原因：短句、互斥，够商家判断，不强制买家写小作文。 */
export const REFUND_REASONS = [
  '不想要了',
  '拍错了 / 信息填错',
  '商品与描述不符',
  '缺货 / 迟迟未发货',
  '协商一致退款',
  '其他原因',
]

/** 只有待审核（0）可以撤销。 */
export function canCancelRefund(status: number | null | undefined): boolean {
  return status === 0
}
