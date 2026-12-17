/** 订单状态（0 待支付 / 1 已支付 / 2 已发货 / 3 已完成 / 4 已取消）的文案与色点。 */
export const ORDER_STATUS_TEXT: Record<number, string> = {
  0: '待支付',
  1: '已支付',
  2: '已发货',
  3: '已完成',
  4: '已取消',
}

export const ORDER_STATUS_DOT: Record<number, string> = {
  0: 'amber',
  1: 'blue',
  2: 'purple',
  3: 'green',
  4: 'gray',
}

export function orderStatusText(status: number | null | undefined): string {
  return (status !== null && status !== undefined && ORDER_STATUS_TEXT[status]) || '未知'
}

export function orderStatusDot(status: number | null | undefined): string {
  return (status !== null && status !== undefined && ORDER_STATUS_DOT[status]) || 'gray'
}
