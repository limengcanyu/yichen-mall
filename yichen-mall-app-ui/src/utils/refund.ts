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
  4: { label: '待买家退货', color: '#f59e0b', tip: '商家已同意，请尽快寄回商品并填写物流单号' },
  5: { label: '待商家收货', color: '#0ea5e9', tip: '已寄出，商家收货验货后会自动退款' },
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

/** 待审核（0）与待买家退货（4）可以撤销；待商家收货（5）货已寄出，只能等商家处理。 */
export function canCancelRefund(status: number | null | undefined): boolean {
  return status === 0 || status === 4
}

/* ---------------- 售后 v2：类型、退货物流、时间线、明细勾选 ---------------- */

export const REFUND_TYPE_ONLY = 1
export const REFUND_TYPE_RETURN = 2

export interface RefundTypeMeta {
  value: number
  label: string
  desc: string
}

/** 两种售后类型：未发货订单只允许仅退款，已发货/已完成两种都能选。 */
export const REFUND_TYPES: RefundTypeMeta[] = [
  {
    value: REFUND_TYPE_ONLY,
    label: '仅退款',
    desc: '未收到货或与商家协商好不用寄回，商家同意后直接原路退款',
  },
  {
    value: REFUND_TYPE_RETURN,
    label: '退货退款',
    desc: '已收到货需要寄回，商家确认收货并验货后退款，退回运费按协商',
  },
]

export function refundTypeLabel(type: number | null | undefined): string {
  return type === REFUND_TYPE_RETURN ? '退货退款' : '仅退款'
}

/** 退货物流公司：常用快递 + 其他，自填单号，不对接快递查询。 */
export const RETURN_COMPANIES = [
  '顺丰速运',
  '京东物流',
  '中通快递',
  '圆通速递',
  '韵达快递',
  '申通快递',
  '极兔速递',
  '邮政 EMS',
  '其他',
]

/** 退货物流必填校验：公司与运单号都不能为空。 */
export function returnLogisticsValid(
  company: string | null | undefined,
  trackingNo: string,
): boolean {
  return !!company && trackingNo.trim().length >= 4
}

/** 进行中的售后状态：待审核 / 待买家退货 / 待商家收货。 */
export const IN_PROGRESS_REFUND_STATUSES = [0, 4, 5]

export function hasInProgressRefund(refunds: any[] | null | undefined): boolean {
  return (refunds || []).some(r => IN_PROGRESS_REFUND_STATUSES.includes(r?.status))
}

/** 只有待买家退货（4）才需要填退货物流。 */
export function canReturnShip(status: number | null | undefined): boolean {
  return status === 4
}

export interface RefundTimelineStep {
  label: string
  time?: string
}

export interface RefundTimeline {
  steps: RefundTimelineStep[]
  active: number
}

/**
 * 售后进度时间线：仅退款三步（提交/审核/到账），退货退款五步（多寄回与收货）。
 * active 为已完成的步数，直接喂 van-steps。
 */
export function refundTimeline(refund: any): RefundTimeline {
  const isReturn = refund?.type === REFUND_TYPE_RETURN
  const steps: RefundTimelineStep[] = [
    { label: '提交申请', time: refund?.applyTime },
    { label: '商家审核', time: refund?.auditTime },
  ]
  if (isReturn) {
    steps.push({ label: '买家寄回', time: refund?.returnTime })
    steps.push({ label: '商家收货', time: refund?.receiveTime })
  }
  steps.push({ label: '退款到账', time: refund?.refundTime })

  const status = refund?.status
  if (status === 1) return { steps, active: steps.length }
  if (status === 4) return { steps, active: 2 }
  if (status === 5) return { steps, active: 3 }
  if (status === 2) return { steps, active: 1 }
  return { steps, active: 0 }
}

export interface RefundableItem {
  id: number
  skuName: string
  skuPrice: number
  quantity: number
  refundedQuantity: number
  remain: number
}

/**
 * 订单明细的剩余可退数量：已退款（status=1）的明细数量按 orderItemId 累加扣除。
 * 进行中的售后单不计入（后端同一时间只允许一张进行中售后单，前端会直接拦住再次申请）。
 */
export function refundableItems(
  orderItems: any[] | null | undefined,
  refunds: any[] | null | undefined,
): RefundableItem[] {
  const refunded = new Map<number, number>()
  for (const refund of refunds || []) {
    if (refund?.status !== 1) continue
    for (const row of refund.items || []) {
      refunded.set(
        row.orderItemId,
        (refunded.get(row.orderItemId) || 0) + (Number(row.quantity) || 0),
      )
    }
  }
  const rows: RefundableItem[] = []
  for (const item of orderItems || []) {
    const total = Number(item.quantity) || 0
    const done = refunded.get(item.id) || 0
    const remain = Math.max(0, total - done)
    if (remain <= 0) continue
    rows.push({
      id: item.id,
      skuName: item.skuName,
      skuPrice: Number(item.skuPrice) || 0,
      quantity: total,
      refundedQuantity: done,
      remain,
    })
  }
  return rows
}

/** 默认全选、数量取可退上限——大多数售后是「剩下的全退」，少点几次。 */
export function defaultRefundSelection(items: RefundableItem[]): Record<number, number> {
  const selection: Record<number, number> = {}
  for (const item of items) selection[item.id] = item.remain
  return selection
}

/** 本次申请金额 = Σ(成交单价 × 勾选数量)，与后端同口径，不做优惠/运费分摊。 */
export function refundSelectionAmount(
  items: RefundableItem[],
  selection: Record<number, number>,
): number {
  let total = 0
  for (const item of items) total += item.skuPrice * (selection[item.id] || 0)
  return Math.round(total * 100) / 100
}

/** 勾选的件数。 */
export function refundSelectionCount(selection: Record<number, number>): number {
  return Object.values(selection).reduce((sum, qty) => sum + (Number(qty) || 0), 0)
}

/** 是否覆盖订单剩余全部数量（后端据此把订单转「退款中」）。 */
export function selectionCoversOrder(
  items: RefundableItem[],
  selection: Record<number, number>,
): boolean {
  if (!items.length) return false
  return items.every(item => (selection[item.id] || 0) >= item.remain)
}

/** 转成接口入参：只保留数量大于 0 的明细。 */
export function toRefundPayload(selection: Record<number, number>) {
  return Object.entries(selection)
    .filter(([, quantity]) => quantity > 0)
    .map(([orderItemId, quantity]) => ({ orderItemId: Number(orderItemId), quantity }))
}

/* ---------------- 售后期限（M13） ---------------- */

/** 剩余天数不超过该值时用警示色，提醒尽快申请。 */
export const AFTER_SALE_WARN_DAYS = 3

export interface AfterSaleNotice {
  text: string
  warn: boolean
}

/**
 * 订单详情的售后期限提示：仅「已完成 + 后端给出剩余天数」时展示。
 * 已发货未确认收货没有期限（在途），返回 null 不打扰用户。
 */
export function afterSaleWindowNotice(order: any): AfterSaleNotice | null {
  if (!order || order.status !== 3) return null
  const days = order.afterSaleDaysLeft
  if (days === null || days === undefined) return null
  const windowDays = Number(order.afterSaleWindowDays) > 0 ? Number(order.afterSaleWindowDays) : 15
  if (order.afterSaleExpired) {
    return { text: `已超过售后期限（确认收货后 ${windowDays} 天），如有疑问请联系客服`, warn: true }
  }
  if (Number(days) <= 0) {
    return { text: '今天是售后申请的最后一天，请尽快提交', warn: true }
  }
  return {
    text: `确认收货后 ${windowDays} 天内可申请售后，剩余 ${days} 天`,
    warn: Number(days) <= AFTER_SALE_WARN_DAYS,
  }
}

/** 售后入口是否可用：状态可退、未超期、无进行中售后单（剩余数量由页面再判断）。 */
export function canApplyAfterSale(order: any): boolean {
  if (!order || order.afterSaleExpired) return false
  return order.status === 1 || order.status === 2 || order.status === 3
}
