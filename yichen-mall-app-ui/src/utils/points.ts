/**
 * 买家端积分展示（M32）：抵扣换算、可用额度、开关提示、等级进度与流水文案，全部可单测。
 *
 * <p>口径以后端为准：`/api/orders/estimate` 的 `maxPoints` 已按「商品额 − 满减 − 券 − 0.01」和
 * 账户可用积分取小并取整到 rate 的整数倍；这里只做排版与提示，**不本地重算上限**。
 */

/** 100 积分抵 1 元（后端 `yichen.mall.points.rate` 默认值，接口会回 `rate`） */
export const DEFAULT_RATE = 100

export interface PointsView {
  points?: number | null
  lockedPoints?: number | null
  availablePoints?: number | null
  growth?: number | null
  rate?: number | null
  enabled?: boolean | null
  levelCode?: string | null
  levelName?: string | null
  pointRate?: number | string | null
  nextLevelCode?: string | null
  nextLevelName?: string | null
  nextGrowthMin?: number | null
  growthGap?: number | null
  progress?: number | null
}

export interface PointsEstimate {
  pointsUsed?: number | null
  pointsAmount?: number | string | null
  availablePoints?: number | null
  maxPoints?: number | null
}

export interface PointsLog {
  id?: number
  type?: number
  typeText?: string
  points?: number | null
  balanceAfter?: number | null
  orderNo?: string | null
  remark?: string | null
  createdAt?: string | null
}

/** 抵扣比例：接口没给或给 0 时回落默认的 100 分抵 1 元。 */
export function rateOf(view: { rate?: number | null } | null | undefined): number {
  const rate = Number(view?.rate ?? DEFAULT_RATE)
  return Number.isFinite(rate) && rate > 0 ? rate : DEFAULT_RATE
}

/** 积分能抵多少钱：按 rate 折算，保留两位（后端同样 scale 2 四舍五入）。 */
export function yuanOf(points: number | null | undefined, rate: number | null | undefined): number {
  const ratio = Number(rate ?? DEFAULT_RATE)
  const safeRate = Number.isFinite(ratio) && ratio > 0 ? ratio : DEFAULT_RATE
  const value = Number(points ?? 0)
  if (!Number.isFinite(value) || value <= 0) {
    return 0
  }
  return Number((value / safeRate).toFixed(2))
}

/**
 * 可用积分文案：有积分时给出「可用 X 积分 ≈ 抵 ¥Y」，没有时直说没有，
 * 避免结算页出现一个点了没反应的开关。
 */
export function availableText(view: PointsView | null | undefined): string {
  const available = Math.max(0, Number(view?.availablePoints ?? 0))
  if (!Number.isFinite(available) || available <= 0) {
    return '暂无可用积分'
  }
  return `可用 ${available} 积分 ≈ 抵 ¥${yuanOf(available, rateOf(view)).toFixed(2)}`
}

/** 结算页开关旁的短文案：一行放得下，不挤开关。 */
export function availableShortText(view: PointsView | null | undefined): string {
  const available = Math.max(0, Number(view?.availablePoints ?? 0))
  if (!Number.isFinite(available) || available <= 0) {
    return '暂无可用积分'
  }
  return `可用 ${available} 分 ≈ ¥${yuanOf(available, rateOf(view)).toFixed(2)}`
}

/**
 * 结算页开关提示：返回空串表示可以正常使用；否则给出禁用原因。
 *
 * <p>三种不可用：积分总开关关闭、账户没有可用积分、本单金额扣完满减与券后不足 1 元。
 */
export function switchTip(
  view: PointsView | null | undefined,
  estimate: PointsEstimate | null | undefined,
): string {
  if (view?.enabled === false) {
    return '积分功能未开启'
  }
  const available = Number(view?.availablePoints ?? estimate?.availablePoints ?? 0)
  if (!Number.isFinite(available) || available <= 0) {
    return '暂无可用积分'
  }
  const max = Number(estimate?.maxPoints ?? 0)
  if (!Number.isFinite(max) || max <= 0) {
    return '本单金额过低，不可使用积分'
  }
  return ''
}

/** 需要使用的积分数取整到 rate 的整数倍（向下），0 表示不使用。 */
export function normalizePoints(
  requested: number | null | undefined,
  rate: number | null | undefined,
): number {
  const ratio = rateOf({ rate })
  const value = Math.floor(Number(requested ?? 0))
  if (!Number.isFinite(value) || value <= 0) {
    return 0
  }
  return Math.floor(value / ratio) * ratio
}

/** 把「想用多少」收敛到本单上限，并保持整数倍；上限为 0 时返回 0。 */
export function clampPoints(
  requested: number | null | undefined,
  maxPoints: number | null | undefined,
  rate: number | null | undefined,
): number {
  const ratio = rateOf({ rate })
  const max = normalizePoints(maxPoints, ratio)
  const wanted = normalizePoints(requested, ratio)
  if (max <= 0 || wanted <= 0) {
    return 0
  }
  return Math.min(wanted, max)
}

/** 抵扣行文案：「1000 积分抵 ¥10.00」。 */
export function pointsWriteOffText(
  points: number | null | undefined,
  rate: number | null | undefined,
): string {
  const used = Number(points ?? 0)
  if (!Number.isFinite(used) || used <= 0) {
    return ''
  }
  return `${used} 积分抵 ¥${yuanOf(used, rate).toFixed(2)}`
}

/** 等级进度：本档门槛到下一档门槛之间的完成度，无下一档直接 100。 */
export function levelProgress(
  growth: number | null | undefined,
  growthMin: number | null | undefined,
  nextGrowthMin: number | null | undefined,
): number {
  const g = Number(growth ?? 0)
  const from = Number(growthMin ?? 0)
  const to = nextGrowthMin === null || nextGrowthMin === undefined ? null : Number(nextGrowthMin)
  if (to === null || !Number.isFinite(to) || to <= from) {
    return 100
  }
  if (!Number.isFinite(g) || g <= from) {
    return 0
  }
  if (g >= to) {
    return 100
  }
  return Math.round(((g - from) / (to - from)) * 100)
}

/** 升档提示：已是最高档返回空串，页面隐藏这一行。 */
export function growthGapText(
  growth: number | null | undefined,
  nextGrowthMin: number | null | undefined,
  nextLevelName: string | null | undefined,
): string {
  if (nextGrowthMin === null || nextGrowthMin === undefined || !nextLevelName) {
    return ''
  }
  const gap = Number(nextGrowthMin) - Number(growth ?? 0)
  if (!Number.isFinite(gap) || gap <= 0) {
    return ''
  }
  return `再获得 ${gap} 成长值升级「${nextLevelName}」`
}

/** 倍率展示：1 → 「1 倍」，1.2 → 「1.2 倍」。 */
export function rateLabel(rate: number | string | null | undefined): string {
  if (rate === null || rate === undefined || rate === '') {
    return '—'
  }
  const n = typeof rate === 'number' ? rate : Number(rate)
  if (!Number.isFinite(n)) {
    return '—'
  }
  return `${Number(n.toFixed(2))} 倍`
}

/** 流水金额展示：获取为正带 +，抵扣/扣回为负。 */
export function logAmountText(points: number | null | undefined): string {
  const value = Number(points ?? 0)
  if (!Number.isFinite(value) || value === 0) {
    return '0'
  }
  return value > 0 ? `+${value}` : String(value)
}

/** 流水筛选胶囊：与后端 `type`（1 获取 / 2 抵扣 / 3 退回 / 4 扣回 / 5 评价奖励）一一对应。 */
export const LOG_FILTERS: { label: string; value: number | null }[] = [
  { label: '全部', value: null },
  { label: '获取', value: 1 },
  { label: '评价奖励', value: 5 },
  { label: '签到奖励', value: 6 },
  { label: '积分兑换', value: 7 },
  { label: '抵扣', value: 2 },
  { label: '退回', value: 3 },
  { label: '扣回', value: 4 },
]

/** 流水类型对应的色调：获取/退回/评价奖励/签到奖励是进账（绿），抵扣/扣回/兑换是出账（红）。 */
export function logTone(type: number | null | undefined): 'in' | 'out' {
  return type === 1 || type === 3 || type === 5 || type === 6 ? 'in' : 'out'
}
