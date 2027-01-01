import { formatPrice } from './money'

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
  6: { label: '待商家补发', color: '#0ea5e9', tip: '商家已收到退回商品，正在补发所选规格' },
  7: { label: '换货完成', color: '#12b76a', tip: '商家已补发，可在「补发物流」查看单号' },
  8: {
    label: '待买家补款',
    color: '#f59e0b',
    tip: '商家已收到退回商品，补完差价后立即补发所选规格',
  },
  // M86：待买家退货超过时限未寄回，由后台任务或商家手动关闭，名额与额度已释放。
  9: {
    label: '已超时关闭',
    color: '#9aa0b4',
    tip: '本次售后已结束，售后名额与额度都已释放，同一件商品可以重新申请',
  },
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

/** 换货已经收到货，不该出现「缺货 / 迟迟未发货」这种未发货才有的话术。 */
export const EXCHANGE_UNSUITABLE_REASON = '缺货 / 迟迟未发货'

export function refundReasonsFor(type: number | null | undefined): string[] {
  if (type === REFUND_TYPE_EXCHANGE) {
    return REFUND_REASONS.filter(r => r !== EXCHANGE_UNSUITABLE_REASON)
  }
  return REFUND_REASONS
}

/** 待审核（0）与待买家退货（4）可以撤销；待商家收货（5）货已寄出，只能等商家处理。 */
export function canCancelRefund(status: number | null | undefined): boolean {
  return status === 0 || status === 4
}

/* ---------------- 售后 v2：类型、退货物流、时间线、明细勾选 ---------------- */

export const REFUND_TYPE_ONLY = 1
export const REFUND_TYPE_RETURN = 2
export const REFUND_TYPE_EXCHANGE = 3

export interface RefundTypeMeta {
  value: number
  label: string
  desc: string
}

/** 三种售后类型：未发货订单只允许仅退款，已发货/已完成三种都能选。 */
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
  {
    value: REFUND_TYPE_EXCHANGE,
    label: '换货',
    desc: '已收到货但尺码/颜色不合适，寄回后补发所选规格；更便宜的退差价，更贵的补差价',
  },
]

export function refundTypeLabel(type: number | null | undefined): string {
  if (type === REFUND_TYPE_RETURN) return '退货退款'
  if (type === REFUND_TYPE_EXCHANGE) return '换货'
  return '仅退款'
}

/** 换货没有退款金额，详情里不展示 ¥0.00 免得像「退了 0 元」。 */
export function isExchangeRefund(type: number | null | undefined): boolean {
  return type === REFUND_TYPE_EXCHANGE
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

/** 进行中的售后状态：待审核 / 待买家退货 / 待商家收货 / 待商家补发 / 待买家补款。 */
export const IN_PROGRESS_REFUND_STATUSES = [0, 4, 5, 6, 8]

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
 * 售后进度时间线：仅退款三步（提交/审核/到账），退货退款五步（多寄回与收货），
 * 换货七步（多寄回、收货、补款、补发，末端是「换货完成」而不是退款到账）。
 * active 为已完成的步数，直接喂 van-steps。
 */
export function refundTimeline(refund: any): RefundTimeline {
  const status = refund?.status
  if (refund?.type === REFUND_TYPE_EXCHANGE) {
    const steps: RefundTimelineStep[] = [
      { label: '提交申请', time: refund?.applyTime },
      { label: '商家审核', time: refund?.auditTime },
      { label: '买家寄回', time: refund?.returnTime },
      { label: '商家收货', time: refund?.receiveTime },
      { label: '买家补款', time: refund?.diffPayTime },
      { label: '商家补发', time: refund?.reshipTime },
      { label: '换货完成' },
    ]
    if (status === 7) return { steps, active: steps.length }
    if (status === 6) return { steps, active: 5 }
    if (status === 8) return { steps, active: 4 }
    if (status === 5) return { steps, active: 3 }
    if (status === 4) return { steps, active: 2 }
    if (status === 9) return { steps, active: 1 }
    if (status === 2) return { steps, active: 1 }
    return { steps, active: 0 }
  }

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

  if (status === 1) return { steps, active: steps.length }
  if (status === 4) return { steps, active: 2 }
  if (status === 5) return { steps, active: 3 }
  if (status === 9) return { steps, active: 1 }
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
 * 订单明细的剩余可售后数量：已退款（status=1）与换货完成（type=3, status=7）
 * 的明细数量按 orderItemId 累加扣除——换出去的件同样占掉售后名额。
 * 进行中的售后单不计入（后端同一时间只允许一张进行中售后单，前端会直接拦住再次申请）。
 */
export function refundableItems(
  orderItems: any[] | null | undefined,
  refunds: any[] | null | undefined,
): RefundableItem[] {
  const refunded = new Map<number, number>()
  for (const refund of refunds || []) {
    const consumed =
      refund?.status === 1 || (refund?.type === REFUND_TYPE_EXCHANGE && refund?.status === 7)
    if (!consumed) continue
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

/** 转成接口入参：只保留数量大于 0 的明细；换货时带上目标规格。 */
export function toRefundPayload(
  selection: Record<number, number>,
  exchangeTargets: Record<number, number> = {},
) {
  return Object.entries(selection)
    .filter(([, quantity]) => quantity > 0)
    .map(([orderItemId, quantity]) => {
      const row: Record<string, number> = { orderItemId: Number(orderItemId), quantity }
      const exchangeSkuId = exchangeTargets[Number(orderItemId)]
      if (exchangeSkuId) row.exchangeSkuId = exchangeSkuId
      return row
    })
}

/* ---------------- 换规格（M16 同价，M17 退差价）：同 SPU 的目标规格 ---------------- */

export interface ExchangeTargetOption {
  skuId: number
  name: string
  price: number
  stock: number
  /** 成交价 − 目标现价：> 0 补发完成后退差价，< 0 需买家先补差价（M18） */
  diffAmount: number
  /** 可选：在售且有货（更贵也能选，收货后补款） */
  available: boolean
  /** 比成交价贵：需要补差价，界面用警示色 */
  expensive: boolean
}

/**
 * 可换的目标规格：同 SPU、已上架、不是原规格。
 *
 * <p>比成交价便宜 → `diffAmount` 为可退差价（M17，补发完成后原路退回）；
 * 同价 → 差价为 0；更贵 → `diffAmount` 为负、需先补差价再补发（M18）。
 * 三种都可选，只有库存为 0 才禁用，让买家知道有这款、只是暂时没货。
 */
export function exchangeTargetOptions(
  skus: any[] | null | undefined,
  item: { skuId: number; skuPrice: number } | null | undefined,
): ExchangeTargetOption[] {
  if (!item) return []
  const dealCents = Math.round((Number(item.skuPrice) || 0) * 100)
  return (skus || [])
    .filter(s => s && Number(s.id) !== Number(item.skuId))
    .filter(s => Number(s.status ?? 1) === 1)
    .map(s => {
      const price = Number(s.price) || 0
      const stock = Number(s.stock) || 0
      const diffCents = dealCents - Math.round(price * 100)
      return {
        skuId: Number(s.id),
        name: s.name || '',
        price,
        stock,
        diffAmount: diffCents / 100,
        available: stock > 0,
        expensive: diffCents < 0,
      }
    })
}

/** 选中的目标规格文案：没选就是原样换。 */
export function exchangeTargetLabel(
  target: ExchangeTargetOption | null | undefined,
): string {
  return target ? target.name : '同款同规格'
}

/** 规格旁的差价文案：同价「同价」、更便宜「退差价 ¥30」、更贵「补差价 ¥10」。 */
export function exchangeDiffLabel(target: ExchangeTargetOption | null | undefined): string {
  if (!target || !target.diffAmount) return target ? '同价' : ''
  if (target.diffAmount > 0) return `退差价 ¥${formatPrice(target.diffAmount)}`
  return `补差价 ¥${formatPrice(-target.diffAmount)}`
}

/**
 * 勾选组合的预计退差价：只算选了目标规格的明细，差价 × 件数求和。
 * 申请弹层用它在提交前把「换完能退多少」说清楚。
 */
export function exchangeSelectionDiff(
  targets: Record<number, ExchangeTargetOption | undefined>,
  selection: Record<number, number>,
): number {
  let cents = 0
  for (const [id, target] of Object.entries(targets)) {
    if (!target || target.diffAmount <= 0) continue
    const quantity = Number(selection[Number(id)]) || 0
    cents += Math.round(target.diffAmount * 100) * quantity
  }
  return cents / 100
}

/**
 * 本次组合的预计补差价：只算选了「更贵规格」的明细，|差价| × 件数求和（M18）。
 * 与退差价互斥，混选由后端拒绝。
 */
export function exchangeSelectionSupplement(
  targets: Record<number, ExchangeTargetOption | undefined>,
  selection: Record<number, number>,
): number {
  let cents = 0
  for (const [id, target] of Object.entries(targets)) {
    if (!target || target.diffAmount >= 0) continue
    const quantity = Number(selection[Number(id)]) || 0
    cents += Math.round(-target.diffAmount * 100) * quantity
  }
  return cents / 100
}

/* ---------------- 换货补款（M18） ---------------- */

/** 该售后单是否正等买家补差价：换货 + 状态 8 + 补收方向。 */
export function needsDiffPay(refund: any): boolean {
  return (
    refund?.type === REFUND_TYPE_EXCHANGE &&
    refund?.status === 8 &&
    refund?.diffDirection === 2 &&
    Number(refund?.diffAmount) > 0
  )
}

/** 补款单状态文案。 */
export function diffPayStatusText(pay: any): string {
  if (!pay) return '待发起'
  if (pay.status === 1) return '已到账'
  return '待支付'
}

/**
 * 补款截止提示：后端只给截止时间、不自动关单，所以过期文案是「仍可补款」而不是「已失效」。
 */
export function diffPayDeadlineText(
  deadline?: string | null,
  now: Date = new Date(),
): string {
  if (!deadline) return ''
  const at = new Date(deadline)
  if (Number.isNaN(at.getTime())) return ''
  const pad = (n: number) => String(n).padStart(2, '0')
  const stamp = `${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(at.getHours())}:${pad(
    at.getMinutes(),
  )}`
  if (at.getTime() <= now.getTime()) {
    return `建议补款时间已过（${stamp}），仍可补款或联系客服`
  }
  return `请在 ${stamp} 前完成补款`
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

/** 售后类型是否可选：未发货（1）只能仅退款，已发货/已完成三种类型都能选。 */
export function refundTypeAllowed(type: number, orderStatus: number | null | undefined): boolean {
  if (type === REFUND_TYPE_ONLY) return true
  return orderStatus === 2 || orderStatus === 3
}

/** 售后入口是否可用：状态可退、未超期、无进行中售后单（剩余数量由页面再判断）。 */
export function canApplyAfterSale(order: any): boolean {
  if (!order || order.afterSaleExpired) return false
  return order.status === 1 || order.status === 2 || order.status === 3
}
