/**
 * 管理端优惠券展示的纯函数（M22）：券面、周期状态、发放进度、折扣率换算。
 */

export interface CouponRowLike {
  id?: number
  name?: string
  type?: number
  thresholdAmount?: number | string | null
  discountAmount?: number | string | null
  discountRate?: number | string | null
  discountCap?: number | string | null
  totalCount?: number | null
  issuedCount?: number | null
  startTime?: string
  endTime?: string
  status?: number
  faceText?: string
  ruleText?: string
}

export const COUPON_TYPE_AMOUNT = 1
export const COUPON_TYPE_RATE = 2

export type PeriodState = '未开始' | '领取中' | '已结束'

const DAY = 24 * 60 * 60 * 1000

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n : 0
}

function ts(value: string | undefined): number {
  if (!value) return Number.NaN
  return new Date(value.replace(' ', 'T')).getTime()
}

/** 去尾 0：50.00 → 50，8.50 → 8.5。 */
export function trimNumber(value: number | string | null | undefined): string {
  return String(Number(num(value).toFixed(2)))
}

/** 券面主文案：¥50 / 8.5折。 */
export function faceOf(coupon: CouponRowLike): string {
  if (coupon.faceText) return coupon.faceText
  if (coupon.type === COUPON_TYPE_RATE) return `${trimNumber(num(coupon.discountRate) * 10)}折`
  return `¥${trimNumber(coupon.discountAmount)}`
}

/** 使用门槛：满 ¥500 可用 / 无门槛。 */
export function ruleOf(coupon: CouponRowLike): string {
  if (coupon.ruleText) return coupon.ruleText
  const threshold = num(coupon.thresholdAmount)
  return threshold > 0 ? `满 ¥${trimNumber(threshold)} 可用` : '无门槛'
}

/** 有效期状态：未开始 / 领取中 / 已结束（时间缺失时按领取中兜底，避免误标停发）。 */
export function periodState(
  startTime: string | undefined,
  endTime: string | undefined,
  now: number = Date.now(),
): PeriodState {
  const start = ts(startTime)
  const end = ts(endTime)
  if (Number.isFinite(start) && now < start) return '未开始'
  if (Number.isFinite(end) && now > end) return '已结束'
  return '领取中'
}

/** 发放进度百分比（0–100，向上取整，避免「已领 1 张显示 0%」）。 */
export function claimedPercent(issued: number | null | undefined, total: number | null | undefined): number {
  const totalCount = num(total)
  if (totalCount <= 0) return 0
  const value = (num(issued) / totalCount) * 100
  return Math.min(100, Math.ceil(value))
}

/** 橙/绿/灰标签配色：未开始蓝、领取中绿、已结束灰。 */
export function periodTagType(state: PeriodState): 'success' | 'info' | 'primary' {
  if (state === '领取中') return 'success'
  if (state === '已结束') return 'info'
  return 'primary'
}

/** 有效期文案：2026-12-21 00:00 ~ 2027-01-31 23:59。 */
export function periodText(startTime?: string, endTime?: string): string {
  const fmt = (raw?: string) => (raw ? raw.replace('T', ' ').slice(0, 16) : '—')
  return `${fmt(startTime)} ~ ${fmt(endTime)}`
}

/** 折扣率输入校验：0 < rate < 1（0.85 表示 85 折）。 */
export function validDiscountRate(rate: number | string | null | undefined): boolean {
  const value = num(rate)
  return value > 0 && value < 1
}

/** 距结束剩余天数（管理端提示用）：<=0 表示已结束。 */
export function daysLeft(endTime?: string, now: number = Date.now()): number {
  const end = ts(endTime)
  if (!Number.isFinite(end)) return 0
  return Math.ceil((end - now) / DAY)
}
