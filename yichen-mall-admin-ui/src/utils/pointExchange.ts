/**
 * 积分兑券的纯函数（M35）：列表状态、券面文案、表单转换与校验，全部可单测。
 *
 * <p>口径与后端 `PointExchangeService` 对齐：配置 1 启用 / 0 停用，同一张券只允许一条配置，
 * 券停用/过期/被删时 `couponInvalid=true`；兑换价由运营定，不与 100 分 = 1 元强制对齐。
 */

export interface PointExchangeRowLike {
  id?: number
  couponId?: number
  couponName?: string
  name?: string
  points?: number | null
  sortNo?: number | null
  enabled?: number | null
  couponInvalid?: boolean
  remaining?: number | null
  totalCount?: number | null
  issuedCount?: number | null
  faceText?: string
  ruleText?: string
  expireAt?: string
  startTime?: string
  endTime?: string
}

export interface ExchangeForm {
  couponId: number | null
  points: number
  sortNo: number
  enabled: boolean
}

export interface CouponOption {
  id: number
  name?: string
  status?: number
  faceText?: string
  ruleText?: string
  totalCount?: number | null
  issuedCount?: number | null
}

export const MAX_POINTS = 100000
export const MAX_SORT_NO = 9999
const DEFAULT_SORT_NO = 10

export type TagTone = 'success' | 'info' | 'warning' | 'danger'

export interface StateLike {
  text: string
  tone: TagTone
}

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n : 0
}

/** 券名：优先 couponName，退回 name，再退回占位。 */
export function nameOf(row: PointExchangeRowLike): string {
  return row.couponName || row.name || '优惠券'
}

/** 券面主文案（后端已给 faceText，缺失时占位）。 */
export function faceOf(row: PointExchangeRowLike): string {
  return row.faceText || '—'
}

/** 门槛文案（后端已给 ruleText）。 */
export function ruleOf(row: PointExchangeRowLike): string {
  return row.ruleText || ''
}

/** 兑换价文案：500 积分。 */
export function pointsText(points: number | null | undefined): string {
  return `${num(points)} 积分`
}

/** 发放进度：已兑 3 / 100。 */
export function stockText(row: PointExchangeRowLike): string {
  return `已兑 ${num(row.issuedCount)} / ${num(row.totalCount)}`
}

/** 余量文案：还剩 97 张 / 已兑完。 */
export function remainingText(row: PointExchangeRowLike): string {
  const remaining = num(row.remaining)
  return remaining > 0 ? `还剩 ${remaining} 张` : '已兑完'
}

/** 列表状态：停用 > 券失效 > 已兑完 > 进行中（越靠前越影响可兑性）。 */
export function stateOf(row: PointExchangeRowLike): StateLike {
  if (row.enabled !== 1) return { text: '已停用', tone: 'info' }
  if (row.couponInvalid) return { text: '券已失效', tone: 'danger' }
  if (num(row.remaining) <= 0) return { text: '已兑完', tone: 'warning' }
  return { text: '进行中', tone: 'success' }
}

/** 有效期文案：截至 2027-01-21。 */
export function expireText(row: PointExchangeRowLike): string {
  const raw = row.expireAt || row.endTime || ''
  if (!raw) return '—'
  return `截至 ${raw.slice(0, 10)}`
}

/** 买家视角预览：「用 500 积分兑换「5 元无门槛券」（无门槛）」。 */
export function previewText(points: number | null | undefined, name: string, ruleText?: string): string {
  const base = `用 ${num(points)} 积分兑换「${name || '优惠券'}」`
  return ruleText ? `${base}（${ruleText}）` : base
}

/** 行 → 表单。 */
export function formOf(row: PointExchangeRowLike): ExchangeForm {
  return {
    couponId: row.couponId ?? null,
    points: num(row.points),
    sortNo: num(row.sortNo) || DEFAULT_SORT_NO,
    enabled: row.enabled === 1,
  }
}

/** 新建表单默认值。 */
export function emptyForm(): ExchangeForm {
  return { couponId: null, points: 500, sortNo: DEFAULT_SORT_NO, enabled: true }
}

/** 表单校验：返回错误文案数组，空数组才允许保存（新建时还要求选券）。 */
export function formErrors(form: ExchangeForm, needCoupon: boolean): string[] {
  const errors: string[] = []
  if (needCoupon && !form.couponId) {
    errors.push('请选择要兑换的优惠券')
  }
  const points = num(form.points)
  if (points < 1 || points > MAX_POINTS) {
    errors.push(`所需积分需在 1–${MAX_POINTS} 之间`)
  }
  const sortNo = num(form.sortNo)
  if (sortNo < 0 || sortNo > MAX_SORT_NO) {
    errors.push(`排序需在 0–${MAX_SORT_NO} 之间`)
  }
  return errors
}

/** 表单 → 请求体；couponId 只在新建时带（后端编辑换券会直接拒绝）。 */
export function payloadOf(form: ExchangeForm, withCoupon: boolean): Record<string, unknown> {
  const payload: Record<string, unknown> = {
    points: num(form.points),
    sortNo: num(form.sortNo),
    enabled: form.enabled ? 1 : 0,
  }
  if (withCoupon) {
    payload.couponId = form.couponId
  }
  return payload
}

/** 下拉候选：启用且未被其它配置占用的券（编辑时保留自身那张）。 */
export function selectableCoupons(
  coupons: CouponOption[],
  configs: PointExchangeRowLike[],
  editingCouponId?: number | null,
): CouponOption[] {
  const taken = new Set(
    configs.map(c => c.couponId).filter((id): id is number => typeof id === 'number'),
  )
  return coupons.filter(coupon => {
    if (coupon.status !== undefined && coupon.status !== 1) return false
    if (editingCouponId && coupon.id === editingCouponId) return true
    return !taken.has(coupon.id)
  })
}

/** 下拉项文案：「5 元无门槛券 · ¥5 · 无门槛」。 */
export function couponOptionText(coupon: CouponOption): string {
  const parts = [coupon.name || '优惠券']
  if (coupon.faceText) parts.push(coupon.faceText)
  if (coupon.ruleText) parts.push(coupon.ruleText)
  return parts.join(' · ')
}
