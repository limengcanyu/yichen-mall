/**
 * 订单状态文案与色点（0 待支付 / 1 已支付 / 2 已发货 / 3 已完成 / 4 已取消 / 5 退款中 / 6 已退款）。
 *
 * <p>管理端口径与买家端不同：1 叫「已支付」而不是「待发货」、2 叫「已发货」，
 * 因为运营看到的是资金与履约进度，不是买家视角的等待感。
 */
export const ORDER_STATUS_TEXT: Record<number, string> = {
  0: '待支付',
  1: '已支付',
  2: '已发货',
  3: '已完成',
  4: '已取消',
  5: '退款中',
  6: '已退款',
}

export const ORDER_STATUS_DOT: Record<number, string> = {
  0: 'amber',
  1: 'blue',
  2: 'purple',
  3: 'green',
  4: 'gray',
  5: 'rose',
  6: 'gray',
}

export function orderStatusText(status: number | null | undefined): string {
  return (status !== null && status !== undefined && ORDER_STATUS_TEXT[status]) || '未知'
}

export function orderStatusDot(status: number | null | undefined): string {
  return (status !== null && status !== undefined && ORDER_STATUS_DOT[status]) || 'gray'
}
