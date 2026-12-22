/**
 * 买家端积分兑券（M35）：卡片状态、差额提示、确认与成功文案，全部可单测。
 *
 * <p>口径与后端 `PointExchangeService` / `PointExchangeController` 对齐：列表只出启用且在期的券，
 * `owned` 表示已持有（含已用掉的，唯一键锁死每人每券 1 张），`soldOut` 表示券被领完；
 * 按钮状态优先级 fixed：已持有 > 已兑完 > 积分不足 > 立即兑换。
 */

export interface PointExchangeItem {
  id?: number
  couponId?: number
  couponName?: string
  name?: string
  type?: number
  faceText?: string
  ruleText?: string
  discountAmount?: number | string | null
  discountRate?: number | string | null
  thresholdAmount?: number | string | null
  points?: number | null
  expireAt?: string | null
  endTime?: string | null
  remaining?: number | null
  soldOut?: boolean
  owned?: boolean
  enabled?: number | null
}

export const COUPON_TYPE_RATE = 2

export type ButtonTone = 'primary' | 'muted'

export interface ButtonState {
  text: string
  disabled: boolean
  tone: ButtonTone
}

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n : 0
}

function trim(value: number | string | null | undefined): string {
  return String(Number(num(value).toFixed(2)))
}

/** 券名：couponName → name → 占位。 */
export function nameOf(item: PointExchangeItem): string {
  return item.couponName || item.name || '优惠券'
}

/** 券面：后端 faceText 优先，缺失时本地拼（¥5 / 8.5折）。 */
export function faceLabel(item: PointExchangeItem): string {
  if (item.faceText) return item.faceText
  if (item.type === COUPON_TYPE_RATE) return `${trim(num(item.discountRate) * 10)}折`
  return `¥${trim(item.discountAmount)}`
}

/** 门槛：后端 ruleText 优先，缺失按 thresholdAmount 推。 */
export function thresholdLabel(item: PointExchangeItem): string {
  if (item.ruleText) return item.ruleText
  const threshold = num(item.thresholdAmount)
  return threshold > 0 ? `满 ¥${trim(threshold)} 可用` : '无门槛'
}

/** 兑换价：500 积分。 */
export function pointsLabel(points: number | null | undefined): string {
  return `${num(points)} 积分`
}

/** 有效期：有效期至 2027-01-21（缺失给空串，不占行）。 */
export function expireLabel(item: PointExchangeItem): string {
  const raw = item.expireAt || item.endTime || ''
  return raw ? `有效期至 ${String(raw).slice(0, 10)}` : ''
}

/** 差额文案：还差 300 分（够时为「」，调用方据此判断）。 */
export function shortfallText(points: number | null | undefined, available: number | null | undefined): string {
  const gap = num(points) - num(available)
  return gap > 0 ? `还差 ${gap} 分` : ''
}

/** 按钮状态：已持有 > 已兑完 > 积分不足 > 立即兑换。 */
export function buttonState(item: PointExchangeItem, available: number | null | undefined): ButtonState {
  if (item.owned) return { text: '已持有', disabled: true, tone: 'muted' }
  if (item.soldOut || num(item.remaining) <= 0) return { text: '已兑完', disabled: true, tone: 'muted' }
  if (num(item.points) > num(available)) {
    return { text: `积分不足 · ${shortfallText(item.points, available)}`, disabled: true, tone: 'muted' }
  }
  return { text: '立即兑换', disabled: false, tone: 'primary' }
}

/** 兑换确认文案。 */
export function confirmText(item: PointExchangeItem): string {
  return `用 ${num(item.points)} 积分兑换「${nameOf(item)}」？兑换后不可退分`
}

/** 成功 toast。 */
export function successToast(item: PointExchangeItem): string {
  return `兑换成功，「${nameOf(item)}」已放入我的券`
}

/** 我的券角标：source=2 显示「积分兑换」，其余给空串（领取的券不加标）。 */
export function sourceLabel(source: number | null | undefined): string {
  return source === 2 ? '积分兑换' : ''
}

/** 顶部可用积分摘要。 */
export function availableSummary(available: number | null | undefined): string {
  return `可用 ${num(available)} 积分`
}
