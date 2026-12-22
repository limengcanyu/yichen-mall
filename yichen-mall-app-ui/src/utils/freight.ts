/**
 * 结算与订单运费展示（M29）：金额行、包邮提示与差额文案的纯函数。
 *
 * 口径以后端 `/api/orders/estimate` 为准：本文件只负责把接口返回值排版成四行金额，
 * **不做任何本地金额计算**（有运费与包邮门槛后，本地再算一遍必然和下单结果错位）。
 */

export interface FreightRuleView {
  name?: string | null
  freeThreshold?: number | string | null
  baseFee?: number | string | null
  freeShipping?: boolean
  freightText?: string
}

export interface EstimateView {
  totalAmount?: number | string | null
  /** 限时折扣合计（M31）：已含在 SKU 成交价里，仅用于展示「已省」 */
  discountAmount?: number | string | null
  promotionAmount?: number | string | null
  promotionRule?: {
    promotionId?: number | null
    name?: string | null
    tierThreshold?: number | string | null
    discount?: number | string | null
    text?: string | null
  } | null
  couponAmount?: number | string | null
  /** 积分抵扣金额（M32）：服务端返回值 */
  pointsAmount?: number | string | null
  /** 本单使用的积分数 */
  pointsUsed?: number | null
  freightAmount?: number | string | null
  payAmount?: number | string | null
  freightRule?: FreightRuleView | null
}

export interface AmountRow {
  key: 'goods' | 'flash' | 'promotion' | 'coupon' | 'points' | 'freight' | 'pay'
  label: string
  amount: number
  /** 优惠行的展示前缀由页面决定（-¥），这里只给出数值 */
  negative: boolean
  strong: boolean
  tag?: string
  hint?: string
}

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? Number(n.toFixed(2)) : 0
}

/**
 * 金额行：商品金额 →（有折扣时）限时折扣 →（有活动时）活动优惠 →（有券时）优惠券 →（用了积分时）积分抵扣 → 运费 → 实付。
 *
 * <p>M30 起优惠分成两层：活动是店铺规则（自动命中）、券是用户资产（主动使用），
 * 两者都只打商品额，运费最后另加；前端仍然不自己算实付。
 */
export function amountRows(estimate: EstimateView | null): AmountRow[] {
  const total = num(estimate?.totalAmount)
  const flash = num(estimate?.discountAmount)
  const promotion = num(estimate?.promotionAmount)
  const promotionRule = estimate?.promotionRule ?? null
  const coupon = num(estimate?.couponAmount)
  const points = num(estimate?.pointsAmount)
  const freight = num(estimate?.freightAmount)
  const rule = estimate?.freightRule ?? null
  const rows: AmountRow[] = [{ key: 'goods', label: '商品金额', amount: total, negative: false, strong: false }]
  if (flash > 0) {
    rows.push({ key: 'flash', label: '限时折扣', amount: flash, negative: true, strong: false })
  }
  if (promotion > 0) {
    rows.push({
      key: 'promotion',
      label: promotionRule?.name || '满减活动',
      amount: promotion,
      negative: true,
      strong: false,
      hint: promotionRule?.text || undefined,
    })
  }
  if (coupon > 0) {
    rows.push({ key: 'coupon', label: '优惠券', amount: coupon, negative: true, strong: false })
  }
  if (points > 0) {
    rows.push({
      key: 'points',
      label: '积分抵扣',
      amount: points,
      negative: true,
      strong: false,
      tag: Number(estimate?.pointsUsed) > 0 ? `${Number(estimate?.pointsUsed)} 积分` : undefined,
    })
  }
  rows.push({
    key: 'freight',
    label: '运费',
    amount: freight,
    negative: false,
    strong: false,
    tag: freightTagOf(rule, freight),
    hint: freightHintOf(rule, total, freight),
  })
  rows.push({ key: 'pay', label: '实付', amount: num(estimate?.payAmount), negative: false, strong: true })
  return rows
}

/** 运费标签：已包邮（门槛达成）/ 免运费（规则本身免）/ 收运费。 */
export function freightTagOf(rule: FreightRuleView | null, freight: number): string {
  if (freight <= 0) {
    const threshold = num(rule?.freeThreshold)
    return threshold > 0 ? '已包邮' : '免运费'
  }
  return '含运费'
}

/** 运费提示：达门槛给「已满 X 元包邮」，未达给「再买 ¥Y 可包邮」。 */
export function freightHintOf(rule: FreightRuleView | null, total: number, freight: number): string {
  const threshold = num(rule?.freeThreshold)
  if (threshold <= 0 || num(rule?.baseFee) <= 0) return '全店免运费'
  if (freight <= 0) return `已满 ${trim(threshold)} 元包邮`
  const gap = Number((threshold - total).toFixed(2))
  if (gap <= 0) return `已满 ${trim(threshold)} 元包邮`
  return `再买 ¥${trim(gap)} 可包邮`
}

/** 差额：离包邮还差多少，已达门槛或规则免运费时为 0。 */
export function gapToFree(rule: FreightRuleView | null, total: number | string): number {
  const threshold = num(rule?.freeThreshold)
  if (threshold <= 0 || num(rule?.baseFee) <= 0) return 0
  const gap = Number((threshold - num(total)).toFixed(2))
  return gap > 0 ? gap : 0
}

/** 订单详情「运费已退」文案：整单退款后展示在实付下方。 */
export function refundedFreightText(order: { refundedFreight?: number | string | null }): string {
  const value = num(order.refundedFreight)
  return value > 0 ? `运费已退 ¥${trim(value)}` : ''
}

function trim(value: number): string {
  return String(Number(value.toFixed(2)))
}
