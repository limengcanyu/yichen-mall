/** 退款单状态文案与色点（0 待审核 / 1 已退款 / 2 已拒绝 / 3 已撤销）。 */
export const REFUND_STATUS_TEXT: Record<number, string> = {
  0: '待审核',
  1: '已退款',
  2: '已拒绝',
  3: '已撤销',
}

export const REFUND_STATUS_DOT: Record<number, string> = {
  0: 'amber',
  1: 'green',
  2: 'rose',
  3: 'gray',
}

export function refundStatusText(status: number | null | undefined): string {
  return (status !== null && status !== undefined && REFUND_STATUS_TEXT[status]) || '未知'
}

export function refundStatusDot(status: number | null | undefined): string {
  return (status !== null && status !== undefined && REFUND_STATUS_DOT[status]) || 'gray'
}

/** 只有待审核能同意 / 拒绝（与后端 RefundStatus.pending() 一致）。 */
export function canAuditRefund(status: number | null | undefined): boolean {
  return status === 0
}
