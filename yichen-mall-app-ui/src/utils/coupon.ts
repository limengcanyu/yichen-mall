/**
 * 优惠券展示与计算的纯函数（M22）：券面、使用规则、状态标签、到期文案、结算选券排序。
 *
 * 服务端已返回 faceText / ruleText，前端仍保留一套兜底计算，便于本地试算与单测。
 */

export interface CouponLike {
  id?: number
  couponId?: number
  userCouponId?: number
  name?: string
  type?: number
  thresholdAmount?: number | string | null
  discountAmount?: number | string | null
  discountRate?: number | string | null
  discountCap?: number | string | null
  faceText?: string
  ruleText?: string
  expireAt?: string
  endTime?: string
  status?: number
  userStatus?: number
  usable?: boolean
  reason?: string
  discount?: number | string | null
}

export const COUPON_TYPE_AMOUNT = 1
export const COUPON_TYPE_RATE = 2

export const COUPON_UNUSED = 0
export const COUPON_USED = 1
export const COUPON_EXPIRED = 2

const DAY = 24 * 60 * 60 * 1000

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n : 0
}

/** 去掉小数末尾的 0：50.00 → 50，0.85*10 → 8.5。 */
export function trimNumber(value: number | string | null | undefined): string {
  const n = num(value)
  return String(Number(n.toFixed(2)))
}

/** 券面主文案：满减 ¥50、折扣 8.5 折。 */
export function faceOf(coupon: CouponLike): string {
  if (coupon.faceText) return coupon.faceText
  if (coupon.type === COUPON_TYPE_RATE) return `${trimNumber(num(coupon.discountRate) * 10)}折`
  return `¥${trimNumber(coupon.discountAmount)}`
}

/** 使用门槛文案：满 ¥500 可用 / 无门槛。 */
export function ruleOf(coupon: CouponLike): string {
  if (coupon.ruleText) return coupon.ruleText
  const threshold = num(coupon.thresholdAmount)
  return threshold > 0 ? `满 ¥${trimNumber(threshold)} 可用` : '无门槛'
}

/** 我的券状态标签（0 未使用 / 1 已使用 / 2 已过期）。 */
export function couponStatusMeta(status: number | undefined): { label: string; color: string } {
  switch (status) {
    case COUPON_UNUSED:
      return { label: '未使用', color: '#4f46e5' }
    case COUPON_USED:
      return { label: '已使用', color: '#9ca3af' }
    case COUPON_EXPIRED:
      return { label: '已过期', color: '#c4c8d4' }
    default:
      return { label: '未知', color: '#9ca3af' }
  }
}

/** 到期文案：已过期 / 今天到期 / 明天到期 / N 天后到期。 */
export function expireText(expireAt: string | undefined | null, now: number = Date.now()): string {
  if (!expireAt) return ''
  const ts = new Date(expireAt.replace(' ', 'T')).getTime()
  if (!Number.isFinite(ts)) return ''
  const diff = ts - now
  if (diff < 0) return '已过期'
  if (diff < DAY) return '今天到期'
  const days = Math.floor(diff / DAY)
  if (days === 1) return '明天到期'
  return `${days} 天后到期`
}

/**
 * 结算页选券排序：可用在前 → 优惠额大的在前 → 到期早的在前。
 * 不可用的券仍然保留在列表里，置灰展示「还差多少可用」。
 */
export function sortForCheckout(list: CouponLike[]): CouponLike[] {
  return [...list].sort((a, b) => {
    const usableDiff = Number(!!b.usable) - Number(!!a.usable)
    if (usableDiff !== 0) return usableDiff
    const discountDiff = num(b.discount) - num(a.discount)
    if (discountDiff !== 0) return discountDiff
    return String(a.expireAt || '').localeCompare(String(b.expireAt || ''))
  })
}

/** 实付金额：总额 - 优惠，最少 0.01 元（与服务端最低实付口径一致）。 */
export function payableAmount(total: number | string, discount: number | string | null | undefined): number {
  const rest = num(total) - num(discount)
  return Math.max(Number(rest.toFixed(2)), 0.01)
}

/** 优惠额展示：-¥10 / ¥0。 */
export function discountText(discount: number | string | null | undefined): string {
  const value = num(discount)
  return value > 0 ? `-¥${trimNumber(value)}` : '¥0'
}
