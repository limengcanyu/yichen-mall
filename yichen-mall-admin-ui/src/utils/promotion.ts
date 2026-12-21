/**
 * 管理端满减活动的纯函数（M30）：档位文案、预览摘要、状态判定、行内校验、提交载荷。
 *
 * <p>文案口径与后端 {@code PromotionService.tierText} 一致，但页面不自己拼优惠金额——
 * 命中与实付一律看订单/试算接口返回值，这里只负责「买家会看到什么」。
 */

export interface TierLike {
  thresholdAmount?: number | string | null
  discountAmount?: number | string | null
  text?: string
}

export interface PromotionRowLike {
  id?: number
  name?: string
  startTime?: string
  endTime?: string
  enabled?: number
  sortNo?: number
  state?: string
  stateText?: string
  previewText?: string
  tiers?: TierLike[]
}

export type PromotionState = 'running' | 'upcoming' | 'ended' | 'disabled'

export const MAX_TIERS = 5
export const MIN_TIER_AMOUNT = 0.01

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n : 0
}

function ts(value: string | undefined): number {
  if (!value) return Number.NaN
  return new Date(value.replace(' ', 'T')).getTime()
}

/** 去尾 0：30.00 → 30，8.50 → 8.5。 */
export function trimNumber(value: number | string | null | undefined): string {
  return String(Number(num(value).toFixed(2)))
}

/** 单档文案：满 200 减 30。 */
export function tierTextOf(threshold: number | string | null | undefined, discount: number | string | null | undefined): string {
  return `满 ${trimNumber(threshold)} 减 ${trimNumber(discount)}`
}

/** 档位摘要：按门槛升序，用「 · 」拼接；空档位返回空串。 */
export function previewTextOf(tiers: TierLike[] | undefined): string {
  if (!tiers || tiers.length === 0) return ''
  return [...tiers]
    .sort((a, b) => num(a.thresholdAmount) - num(b.thresholdAmount))
    .map(t => t.text || tierTextOf(t.thresholdAmount, t.discountAmount))
    .join(' · ')
}

/** 行摘要：优先用服务端 previewText，缺档位时给占位文案。 */
export function summaryOf(row: PromotionRowLike): string {
  if (row.previewText) return row.previewText
  const text = previewTextOf(row.tiers)
  return text || '未配置档位'
}

/** 状态：停用优先于时间窗；时间缺失时按进行中兜底，避免把进行中误标成已结束。 */
export function promotionState(row: PromotionRowLike, now: number = Date.now()): PromotionState {
  if (row.state === 'running' || row.state === 'upcoming' || row.state === 'ended' || row.state === 'disabled') {
    return row.state
  }
  if (num(row.enabled) !== 1) return 'disabled'
  const start = ts(row.startTime)
  const end = ts(row.endTime)
  if (Number.isFinite(start) && now < start) return 'upcoming'
  if (Number.isFinite(end) && now >= end) return 'ended'
  return 'running'
}

export function promotionStateText(state: PromotionState): string {
  switch (state) {
    case 'running':
      return '进行中'
    case 'upcoming':
      return '未开始'
    case 'ended':
      return '已结束'
    default:
      return '已停用'
  }
}

/** 标签配色：进行中绿、未开始蓝、已结束灰、已停用告警色。 */
export function promotionTagType(state: PromotionState): 'success' | 'primary' | 'info' | 'warning' {
  switch (state) {
    case 'running':
      return 'success'
    case 'upcoming':
      return 'primary'
    case 'ended':
      return 'info'
    default:
      return 'warning'
  }
}

/**
 * 档位行内校验：返回第一条错误文案，全部合法返回空串。
 *
 * <p>与后端同口径：1~5 档、门槛与减免都大于 0、减免必须小于门槛（避免 0 元单）、门槛不可重复。
 */
export function tierErrors(tiers: TierLike[] | undefined): string {
  if (!tiers || tiers.length === 0) return '请至少配置一个档位'
  if (tiers.length > MAX_TIERS) return `最多配置 ${MAX_TIERS} 个档位`
  const thresholds = new Set<string>()
  for (let i = 0; i < tiers.length; i += 1) {
    const threshold = num(tiers[i].thresholdAmount)
    const discount = num(tiers[i].discountAmount)
    if (threshold < MIN_TIER_AMOUNT) return `第 ${i + 1} 档门槛需大于 0`
    if (discount < MIN_TIER_AMOUNT) return `第 ${i + 1} 档减免额需大于 0`
    if (discount >= threshold) return `第 ${i + 1} 档减免额需小于门槛`
    const key = threshold.toFixed(2)
    if (thresholds.has(key)) return `第 ${i + 1} 档门槛与前面重复`
    thresholds.add(key)
  }
  return ''
}

/** 提交载荷：名称去空白、档位只提交门槛与减免、时间原样（后端再校验时间窗）。 */
export function toPayload(form: {
  name: string
  startTime: string
  endTime: string
  enabled: boolean | number
  sortNo?: number
  tiers: TierLike[]
}): {
  name: string
  startTime: string
  endTime: string
  enabled: number
  sortNo?: number
  tiers: { thresholdAmount: number; discountAmount: number }[]
} {
  return {
    name: (form.name || '').trim(),
    startTime: form.startTime,
    endTime: form.endTime,
    enabled: form.enabled ? 1 : 0,
    sortNo: form.sortNo,
    tiers: (form.tiers || []).map(t => ({
      thresholdAmount: Number(num(t.thresholdAmount).toFixed(2)),
      discountAmount: Number(num(t.discountAmount).toFixed(2)),
    })),
  }
}
