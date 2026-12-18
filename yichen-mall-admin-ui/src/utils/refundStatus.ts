/** 售后单状态文案与色点（0 待审核 / 1 已退款 / 2 已拒绝 / 3 已撤销 / 4 待买家退货 / 5 待商家收货）。 */
export const REFUND_STATUS_TEXT: Record<number, string> = {
  0: '待审核',
  1: '已退款',
  2: '已拒绝',
  3: '已撤销',
  4: '待买家退货',
  5: '待商家收货',
}

export const REFUND_STATUS_DOT: Record<number, string> = {
  0: 'amber',
  1: 'green',
  2: 'rose',
  3: 'gray',
  4: 'amber',
  5: 'blue',
}

export function refundStatusText(status: number | null | undefined): string {
  return (status !== null && status !== undefined && REFUND_STATUS_TEXT[status]) || '未知'
}

export function refundStatusDot(status: number | null | undefined): string {
  return (status !== null && status !== undefined && REFUND_STATUS_DOT[status]) || 'gray'
}

/** 售后类型：1 仅退款（不退货）、2 退货退款（买家寄回后商家收货）。 */
export const REFUND_TYPE_TEXT: Record<number, string> = {
  1: '仅退款',
  2: '退货退款',
}

export function refundTypeText(type: number | null | undefined): string {
  return (type !== null && type !== undefined && REFUND_TYPE_TEXT[type]) || '仅退款'
}

export function isReturnRefund(type: number | null | undefined): boolean {
  return type === 2
}

/** 只有待审核能同意 / 拒绝（与后端 RefundStatus.pending() 一致）。 */
export function canAuditRefund(status: number | null | undefined): boolean {
  return status === 0
}

/** 待商家收货才能确认收货（收货后才真正调渠道退款）。 */
export function canReceiveRefund(status: number | null | undefined): boolean {
  return status === 5
}

/** 待审核可审核拒绝，待商家收货可验货不符拒绝。 */
export function canRejectRefund(status: number | null | undefined): boolean {
  return status === 0 || status === 5
}

/** 售后单在途（尚未终态），用于列表里的「处理中」强调与订单页标签。 */
export function isRefundInProgress(status: number | null | undefined): boolean {
  return status === 0 || status === 4 || status === 5
}
