/** 售后单状态文案与色点（6 待商家补发 / 7 换货完成，仅换货单会出现）。 */
export const REFUND_STATUS_TEXT: Record<number, string> = {
  0: '待审核',
  1: '已退款',
  2: '已拒绝',
  3: '已撤销',
  4: '待买家退货',
  5: '待商家收货',
  6: '待商家补发',
  7: '换货完成',
}

export const REFUND_STATUS_DOT: Record<number, string> = {
  0: 'amber',
  1: 'green',
  2: 'rose',
  3: 'gray',
  4: 'amber',
  5: 'blue',
  6: 'amber',
  7: 'green',
}

export function refundStatusText(status: number | null | undefined): string {
  return (status !== null && status !== undefined && REFUND_STATUS_TEXT[status]) || '未知'
}

export function refundStatusDot(status: number | null | undefined): string {
  return (status !== null && status !== undefined && REFUND_STATUS_DOT[status]) || 'gray'
}

/** 售后类型：1 仅退款（不退货）、2 退货退款、3 换货（寄回后补发，无退款）。 */
export const REFUND_TYPE_TEXT: Record<number, string> = {
  1: '仅退款',
  2: '退货退款',
  3: '换货',
}

export function refundTypeText(type: number | null | undefined): string {
  return (type !== null && type !== undefined && REFUND_TYPE_TEXT[type]) || '仅退款'
}

/** 需要买家寄回商品：退货退款与换货都走「寄回 → 商家收货」。 */
export function isReturnRefund(type: number | null | undefined): boolean {
  return type === 2 || type === 3
}

export function isExchangeRefund(type: number | null | undefined): boolean {
  return type === 3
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

/** 待商家补发：换货收货后由商家填补发物流，完成即换货结束。 */
export function canReshipRefund(status: number | null | undefined): boolean {
  return status === 6
}

/** 售后单在途（尚未终态），用于列表里的「处理中」强调与订单页标签。 */
export function isRefundInProgress(status: number | null | undefined): boolean {
  return status === 0 || status === 4 || status === 5 || status === 6
}

/** 换货目标规格：明细行没指定就是原样换（M15 老单据同样落到这里）。 */
export function exchangeTargetText(
  item:
    | {
        exchangeSkuName?: string | null
      }
    | null
    | undefined,
): string {
  return item?.exchangeSkuName || '—'
}

/**
 * 补发清单：「黑色 L × 1、灰色 XL × 2」，多行换不同规格时一行写清。
 * 全部原样换时返回提示语，避免商家以为漏了什么。
 */
export function reshipSummary(items: any[] | null | undefined): string {
  const lines = (items || []).filter(it => it?.exchangeSkuName)
  if (!lines.length) return '同款同规格（与退回商品一致）'
  return lines.map(it => `${it.exchangeSkuName} × ${it.quantity}`).join('、')
}

/** 单行退差价：成交单价 − 目标现价，乘件数；原样换或同价为 0。 */
export function itemDiffAmount(item: any): number {
  if (!item || item.exchangeSkuPrice === null || item.exchangeSkuPrice === undefined) return 0
  const deal = Number(item.skuPrice) || 0
  const target = Number(item.exchangeSkuPrice) || 0
  const quantity = Number(item.quantity) || 0
  return (Math.round((deal - target) * 100) * quantity) / 100
}

/** 整单预计退差价：补发完成后原路退回（M17 只做退差价）。 */
export function reshipDiffAmount(items: any[] | null | undefined): number {
  const cents = (items || []).reduce((sum, it) => sum + Math.round(itemDiffAmount(it) * 100), 0)
  return cents / 100
}

/** 补发弹层提示：「退差价 ¥600.00」；无差价返回空串，不打扰商家。 */
export function reshipDiffText(items: any[] | null | undefined): string {
  const amount = reshipDiffAmount(items)
  return amount > 0 ? `退差价 ¥${amount.toFixed(2)}` : ''
}

/**
 * 差价退款状态：无差价「—」；已退「已退 ¥600.00 · MRF…」；未退「待补发后退回」。
 * 管理端靠这行区分「还没退」和「早就退完了」，避免重复操作。
 */
export function diffRefundText(refund: any): string {
  const amount = Number(refund?.diffAmount) || 0
  if (amount <= 0) return '—'
  if (refund?.diffRefundNo) return `已退 ¥${amount.toFixed(2)} · ${refund.diffRefundNo}`
  return '待补发后退回'
}
