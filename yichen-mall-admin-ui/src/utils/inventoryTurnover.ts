/**
 * 库存周转与呆滞分析（M66）的纯函数。
 *
 * <p>三条口径在页面上必须写明白，函数命名也按这个区分：
 * - **销量**只看「已付款」，退款 / 取消 / 超时都不回退（同商品 `sold_count`），所以**不能**与看板 GMV 对照；
 * - **库存金额**按可用库存 × 成本价，锁定件只展示不计价；
 * - **空 ≠ 0**：`costPrice` 为空即未维护，该行金额是 `null`（渲染 `—`），汇总也是 `null`。
 */

import { formatAmount } from './money'

export type TurnoverTone = 'normal' | 'slow' | 'dead' | 'zero' | 'empty'

export interface StateBucketLike {
  state: string
  skuCount: number
}

export interface MonthPointLike {
  month: string
  label: string
  soldQty: number
}

/** 状态 → 色调（页面胶囊与分布条共用）。未知值按正常处理，避免渲染出空白。 */
export function stateTone(state?: string | null): TurnoverTone {
  switch ((state || '').toUpperCase()) {
    case 'SLOW':
      return 'slow'
    case 'DEAD':
      return 'dead'
    case 'ZERO':
      return 'zero'
    case 'EMPTY':
      return 'empty'
    default:
      return 'normal'
  }
}

/** 状态 → el-tag 的 type；呆滞/零动销用 danger，慢销用 warning，正常用 success。 */
export function stateTagType(state?: string | null): 'success' | 'warning' | 'danger' | 'info' {
  switch (stateTone(state)) {
    case 'slow':
      return 'warning'
    case 'dead':
    case 'zero':
      return 'danger'
    case 'empty':
      return 'info'
    default:
      return 'success'
  }
}

/** 状态文案：优先用后端下发的 `stateLabel`，缺失时按状态码兜底。 */
export function stateTextOf(state?: string | null, label?: string | null): string {
  if (label) return label
  switch (stateTone(state)) {
    case 'slow':
      return '慢销'
    case 'dead':
      return '呆滞'
    case 'zero':
      return '零动销'
    case 'empty':
      return '无库存'
    default:
      return '正常'
  }
}

/** 金额展示：`null`（缺成本价）→ `—`，其余千分位两位小数。<b>不许把缺价渲染成 0.00</b>。 */
export function amountOrDash(amount?: number | null): string {
  if (amount === null || amount === undefined) return '—'
  return formatAmount(amount)
}

/** 周转天数：`null` → `—`；超过 9999 天显示 `9999+`（再大的数字对运营没有意义）。 */
export function turnoverText(days?: number | null): string {
  if (days === null || days === undefined) return '—'
  const n = Number(days)
  if (!Number.isFinite(n)) return '—'
  if (n > 9999) return '9999+ 天'
  return `${n} 天`
}

/** 日均销量：保留 2 位（后端给 4 位，页面不需要那么多）。 */
export function dailyAvgText(avg?: number | null): string {
  const n = Number(avg ?? 0)
  if (!Number.isFinite(n)) return '0'
  return n.toFixed(2)
}

/** 区间标签：只认 30/90/180，其它回落 90（与后端 `normalizeDays` 同口径）。 */
export function daysLabel(days?: number | null): string {
  const n = Number(days)
  return `近 ${[30, 90, 180].includes(n) ? n : 90} 天`
}

/** 可用 / 锁定：`595 / 2`，锁定为 0 时只显示可用件数（少一个视觉噪音）。 */
export function stockPairText(stock?: number | null, locked?: number | null): string {
  const s = Number(stock ?? 0) || 0
  const l = Number(locked ?? 0) || 0
  return l > 0 ? `${s} / ${l}` : String(s)
}

/** 状态占比（%，1 位小数）；`total <= 0` 时为 0，避免除零。 */
export function statePercent(count: number, total: number): number {
  if (!total || total <= 0) return 0
  return Math.round((count / total) * 1000) / 10
}

/** 月份柱的最大值：全 0 时返回 0（调用方据此画「无销量」态）。 */
export function maxMonthSold(points: MonthPointLike[]): number {
  let max = 0
  for (const point of points) {
    const n = Number(point.soldQty ?? 0)
    if (Number.isFinite(n) && n > max) max = n
  }
  return max
}

/**
 * 月份柱高度百分比：
 * - 有销量的柱子最低 8%，否则销量小的月份几乎看不见；
 * - 全 0（`maxMonthSold = 0`）时全部返回 0，页面画空态而不是一排 8% 的假柱。
 */
export function barHeights(points: MonthPointLike[]): number[] {
  const max = maxMonthSold(points)
  if (max <= 0) return points.map(() => 0)
  return points.map(point => {
    const n = Number(point.soldQty ?? 0)
    if (!Number.isFinite(n) || n <= 0) return 0
    return Math.max(8, Math.round((n / max) * 100))
  })
}

/** 缺价提示：0 个缺价返回空串（不占位），否则给一句人话 + 去补成本价的指引。 */
export function missingCostHint(count?: number | null): string {
  const n = Number(count ?? 0) || 0
  if (n <= 0) return ''
  return `${n} 个规格未维护成本价，库存金额无法合计（去「商品管理」补成本价）`
}

/** 状态分布条的图例项：过滤掉 0 个 SKU 的桶，避免图例里出现一堆 0（保留原对象，不改字段）。 */
export function legendOf<T extends StateBucketLike>(buckets: T[]): T[] {
  return buckets.filter(bucket => Number(bucket.skuCount ?? 0) > 0)
}
