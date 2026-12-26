/**
 * 盘点差异分析（M63）的前端纯函数：月份序列与补零、柱子比例、差异色调、排行与历史文案。
 *
 * <p>补零口径必须与后端 {@code StocktakeTrendService} 一致：返回 {@code months} 个点，
 * 前端这份只是兜底（接口已补零，跨月零点前后端不应该出现两套说法）。
 */
export interface TrendPointLike {
  month: string
  label: string
  finishedCount: number
  skuCount: number
  countedLines: number
  diffLines: number
  gainQty: number
  lossQty: number
  netQty: number
}

export interface RankingLike {
  skuId: number
  times: number
  gainQty: number
  lossQty: number
  netQty: number
  lastDiff: number
}

export interface HistoryLike {
  diffQty: number
}

/** 区间选项：只认 3 / 6 / 12 个月（与后端回落规则一致）。 */
export const TREND_MONTHS = [3, 6, 12] as const

export const DEFAULT_TREND_MONTHS = 6

/** 排行一栏最多展示 10 行（后端 limit 上限 20，页面只放 10）。 */
export const TREND_RANKING_LIMIT = 10

/** 单 SKU 历史最多展示 12 次（更早的按单号查）。 */
export const HISTORY_SHOW_LIMIT = 12

/** {@code 2026-12 → 12月}；格式不对返回空串（不抛错，前端展示不该炸）。 */
export function monthLabel(month: string): string {
  const matched = /^(\d{4})-(\d{2})$/.exec(month || '')
  if (!matched) return ''
  return `${Number(matched[2])}月`
}

/** 以 {@code endMonth}（默认当月）为终点，往前取 {@code months} 个自然月的键序列。 */
export function monthKeys(months: number, endMonth?: string): string[] {
  const end = parseMonth(endMonth)
  const keys: string[] = []
  for (let i = months - 1; i >= 0; i--) {
    const date = new Date(end.getFullYear(), end.getMonth() - i, 1)
    keys.push(`${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}`)
  }
  return keys
}

/** 空月点：盘盈盘亏全 0，`diffLines` 也是 0（该月没有盘点，不是「盘了没差异」）。 */
export function emptyPoint(month: string): TrendPointLike {
  return {
    month,
    label: monthLabel(month),
    finishedCount: 0,
    skuCount: 0,
    countedLines: 0,
    diffLines: 0,
    gainQty: 0,
    lossQty: 0,
    netQty: 0,
  }
}

/** 兜底补零：按月份序列取数，缺的月份补空点，多余的月份丢弃。 */
export function fillMonths(
  points: TrendPointLike[],
  months: number,
  endMonth?: string,
): TrendPointLike[] {
  const byMonth = new Map<string, TrendPointLike>()
  for (const point of points || []) {
    byMonth.set(point.month, point)
  }
  return monthKeys(months, endMonth).map(month => byMonth.get(month) ?? emptyPoint(month))
}

/** 柱子比例的基准值：盘盈/盘亏取最大，至少 1（避免除零）。 */
export function maxQty(points: TrendPointLike[]): number {
  let max = 1
  for (const point of points || []) {
    max = Math.max(max, point.gainQty || 0, point.lossQty || 0)
  }
  return max
}

/** 数量占基准的百分比（0~100 取整），负值按 0 处理。 */
export function barPct(qty: number, max: number): number {
  if (!max || max <= 0) return 0
  return Math.max(0, Math.min(100, Math.round(((qty || 0) / max) * 100)))
}

/** 净差异色调：正=盘盈（绿）、负=盘亏（红）、0=持平（灰）。 */
export function netTone(net: number): 'gain' | 'loss' | 'flat' {
  if (net > 0) return 'gain'
  if (net < 0) return 'loss'
  return 'flat'
}

/** 带符号件数：{@code +3 / -5 / 0}。 */
export function signedQty(qty: number): string {
  const value = qty || 0
  if (value > 0) return `+${value}`
  return String(value)
}

/** 区间合计：三合计 + 单数 + 差异行数。 */
export function trendTotals(points: TrendPointLike[]): {
  gain: number
  loss: number
  net: number
  finishedCount: number
  diffLines: number
} {
  let gain = 0
  let loss = 0
  let net = 0
  let finishedCount = 0
  let diffLines = 0
  for (const point of points || []) {
    gain += point.gainQty || 0
    loss += point.lossQty || 0
    net += point.netQty || 0
    finishedCount += point.finishedCount || 0
    diffLines += point.diffLines || 0
  }
  return { gain, loss, net, finishedCount, diffLines }
}

/** 柱子悬浮文案：{@code 2 张单 · 40 行已盘 · 5 行有差异}。 */
export function barTitle(point: TrendPointLike): string {
  if (!point || !point.finishedCount) return '这个月没有已完成的盘点单'
  return `${point.finishedCount} 张单 · ${point.countedLines} 行已盘 · ${point.diffLines} 行有差异`
}

/** 方向文案：{@code loss → 盘亏}、{@code gain → 盘盈}。 */
export function directionLabel(direction: string): string {
  return direction === 'gain' ? '盘盈' : '盘亏'
}

/** 排行行副标题：{@code 被盘 3 次 · 最近 -2}。 */
export function rankingSubtitle(row: RankingLike): string {
  return `被盘 ${row.times || 0} 次 · 最近 ${signedQty(row.lastDiff || 0)}`
}

/** 单 SKU 历史小结：{@code 共 3 次 · 累计 -8 件}（累计为 0 时说「无差异」）。 */
export function historySummary(points: HistoryLike[]): string {
  const list = points || []
  if (list.length === 0) return '区间内没有已完成的盘点记录'
  const total = list.reduce((sum, item) => sum + (item.diffQty || 0), 0)
  return `共 ${list.length} 次 · ${total === 0 ? '无差异' : `累计 ${signedQty(total)} 件`}`
}

/** 历史条数超上限时的提示；不超返回空串。 */
export function historyLimitText(total: number, shown: number): string {
  if (total <= shown) return ''
  return `仅显示最近 ${shown} 次，更早的记录请按单号查`
}

/** 当前月份键（{@code yyyy-MM}），用于补零对齐后端区间。 */
export function currentMonthKey(now?: Date): string {
  const date = now ?? new Date()
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}`
}

function parseMonth(month?: string): Date {
  const matched = /^(\d{4})-(\d{2})$/.exec(month || '')
  if (!matched) return new Date()
  return new Date(Number(matched[1]), Number(matched[2]) - 1, 1)
}
