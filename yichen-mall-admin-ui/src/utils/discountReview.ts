/**
 * 价格与让利复盘（M68）的展示纯函数：四层让利的名称与配色、构成条、趋势柱高、叠加分布行、
 * 空值 `—`、来源页签文案。
 *
 * <p>三条约定：
 * <ol>
 *   <li><b>空 ≠ 0</b>（M61 结论）：{@code discountRate / aov / baseAov / goodsAov / liftRate / share}
 *       为 null 时必须渲染 {@code —}，禁止走 {@code formatAmount} 或 {@code Number(null)}——那会把
 *       「算不出来」显示成 `0.00`，运营会以为「这个活动一分钱没让」。</li>
 *   <li><b>四层名称与配色只有这一份</b>：KPI 副行、构成条、图例、来源页签全部取同一处，
 *       避免同一个「积分抵扣」在两个地方颜色不同。</li>
 *   <li><b>构成条按「占原价商品额」画</b>（与后端 {@code discountRate} 同分母），所以四段之和
 *       等于让利率，不会出现「四段加起来 130%」的假图。</li>
 * </ol>
 */
import type { DiscountBucket, DiscountPoint, DiscountSourceItem, DiscountSummary } from '../api'

/** 窗口只有三档（与后端 DiscountService.DAYS 同序）。 */
export const DISCOUNT_DAY_OPTIONS = [7, 30, 90]

/** 四层让利固定顺序：明细级在最前（它是唯一不落在单据金额列上的一层）。 */
export const LAYER_KEYS = ['flash', 'promotion', 'coupon', 'point'] as const

export type LayerKey = (typeof LAYER_KEYS)[number]

/** 来源页签顺序（与四层同序，页面页签直接遍历它）。 */
export const SOURCE_TYPES = ['promotion', 'coupon', 'flash', 'point'] as const

/** 层名与配色唯一实现。 */
export const LAYER_META: Record<LayerKey, { label: string; color: string; hint: string }> = {
  flash: { label: '限时折扣', color: '#6366f1', hint: '明细级让利：原价 − 成交价' },
  promotion: { label: '满减活动', color: '#f59e0b', hint: '订单级的阶梯满减' },
  coupon: { label: '优惠券', color: '#10b981', hint: '订单级的券抵扣' },
  point: { label: '积分抵扣', color: '#0ea5e9', hint: '积分按 100 分 = 1 元折现' },
}

const SOURCE_LABELS: Record<string, string> = {
  promotion: '满减活动',
  coupon: '优惠券',
  flash: '限时折扣',
  point: '积分抵扣',
}

const SOURCE_EMPTY_HINTS: Record<string, string> = {
  promotion: '本期没有订单命中满减活动',
  coupon: '本期没有订单使用优惠券',
  flash: '本期没有订单买到限时折扣价',
  point: '本期没有会员用积分抵扣',
}

/** 一行四层让利（金额 + 占比），供构成条图例与明细表共用。 */
export interface LayerRow {
  key: LayerKey
  label: string
  color: string
  hint: string
  amount: number | null
  /** 占原价商品额的比例（%），原价额为 0 时为 null */
  share: number | null
}

/** 一档叠加层数。 */
export interface StackingRow {
  layers: number
  label: string
  orderCount: number
  rate: number | null
  discountAmount: number
}

export function daysTextOf(days: number): string {
  return `近 ${days} 天`
}

export function typeLabelOf(type: string): string {
  return SOURCE_LABELS[type] ?? type
}

export function sourceEmptyHint(type: string): string {
  return SOURCE_EMPTY_HINTS[type] ?? '本期没有该类让利'
}

/** 占比：分母为 0 或空时返回 null（「算不出」），绝不返回 0。 */
export function shareOf(amount: number | null, total: number | null): number | null {
  if (amount === null || total === null || total <= 0) {
    return null
  }
  return (amount / total) * 100
}

/** 四层行：金额缺失按 0 显示（这里确实是 0），占比例外走 null。 */
export function layerRowsOf(summary: DiscountSummary | null): LayerRow[] {
  if (!summary) {
    return []
  }
  const amounts: Record<LayerKey, number | null> = {
    flash: summary.flashAmount,
    promotion: summary.promotionAmount,
    coupon: summary.couponAmount,
    point: summary.pointAmount,
  }
  return LAYER_KEYS.map(key => ({
    key,
    label: LAYER_META[key].label,
    color: LAYER_META[key].color,
    hint: LAYER_META[key].hint,
    amount: amounts[key],
    share: shareOf(amounts[key], summary.originalAmount),
  }))
}

/** 四层全 0（含没有数据）：页面整条置灰并写「本期没有让利」。 */
export function layerEmptyOf(summary: DiscountSummary | null): boolean {
  if (!summary) {
    return true
  }
  return (summary.discountAmount ?? 0) <= 0
}

/** 构成条每段的宽度百分比（0 段不画，避免 0% 的细线把颜色串起来；全 0 时与 `本期没有让利` 同步为空）。 */
export function layerStripsOf(summary: DiscountSummary | null): { key: LayerKey; color: string; percent: number }[] {
  if (layerEmptyOf(summary)) {
    return []
  }
  return layerRowsOf(summary)
    .map(row => ({ key: row.key, color: row.color, percent: row.share ?? 0 }))
    .filter(item => item.percent > 0)
}

/** 趋势柱高：按区间最大让利率等比缩到 0~100；全 0 时一律 0（不画柱）。 */
export function barHeights(points: DiscountPoint[]): number[] {
  const max = points.reduce((acc, point) => Math.max(acc, point.discountRate ?? 0), 0)
  if (max <= 0) {
    return points.map(() => 0)
  }
  return points.map(point => {
    const rate = point.discountRate ?? 0
    return rate <= 0 ? 0 : Math.max(4, Math.round((rate / max) * 100))
  })
}

/** 叠加分布：后端固定回 5 桶，这里再兜一次（缺桶补 0、按层数升序）。 */
export function stackingRowsOf(buckets: DiscountBucket[] | undefined): StackingRow[] {
  const source = buckets ?? []
  const rows: StackingRow[] = []
  for (let layers = 0; layers <= 4; layers++) {
    const hit = source.find(bucket => bucket.layers === layers)
    rows.push({
      layers,
      label: hit?.label ?? (layers === 0 ? '无让利' : `${layers} 层`),
      orderCount: hit?.orderCount ?? 0,
      rate: hit?.rate ?? null,
      discountAmount: hit?.discountAmount ?? 0,
    })
  }
  return rows
}

/** 来源表格行：占比与提升率缺失时保持 null，交给渲染层显示 `—`。 */
export function sourceRowsOf(items: DiscountSourceItem[] | undefined): DiscountSourceItem[] {
  return items ?? []
}

export function percentText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `${value.toFixed(2)}%`
}

export function amountText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  const [int, decimal] = value.toFixed(2).split('.')
  return `${int.replace(/\B(?=(\d{3})+(?!\d))/g, ',')}.${decimal}`
}

export function amountOrDash(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `¥${amountText(value)}`
}

/** 提升率：正数带 `+`，负数原样（含 `-`），null 走 `—`。 */
export function liftText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  const text = `${value.toFixed(2)}%`
  return value > 0 ? `+${text}` : text
}

/** 趋势图悬停提示：日期 · 让利率 · 让利额 · 单数。 */
export function pointTipOf(point: DiscountPoint): string {
  const rate = point.discountRate === null ? '—' : `${point.discountRate.toFixed(2)}%`
  return `${point.date} · 让利率 ${rate} · 让 ¥${point.discountAmount.toFixed(2)} · ${point.orderCount} 单`
}
