/**
 * 会员 RFM 分层（M67）的展示纯函数：分群文案/配色、阈值口径句、空值 `—`、月柱高度。
 *
 * <p>三条约定：
 * <ol>
 *   <li><b>空 ≠ 0</b>（M61 结论）：{@code avgAmount / rDays / lastPayTime} 为 null 时必须渲染 `—`，
 *       禁止走 {@code formatAmount}（它把 null 渲染成 `0.00`，等于告诉运营「这人本期花了 0 元」，
 *       而事实是「算不出来」）。</li>
 *   <li><b>九群顺序与配色只有这一份</b>：页面网格、抽屉头部、清单胶囊全部取同一函数，
 *       避免同一个群在两个地方颜色不同。</li>
 *   <li><b>阈值必须显示真实数字</b>：小样本下中位数会退化（{@code fOrders = 1} 时全员「高频」），
 *       页面不解释这一点就是误导，所以 {@code thresholdText} 把三个阈值原文写出来。</li>
 * </ol>
 */
import type { RfmMonthPoint, RfmSegmentRow, RfmThresholds } from '../api'
import { formatAmount } from './money'

/** 九群固定顺序（与后端 RfmService.SEGMENT_NAMES 同序，图例/网格都按它排）。 */
export const SEGMENT_ORDER = [
  'CHAMPION',
  'LOYAL',
  'POTENTIAL',
  'AT_RISK',
  'VALUE',
  'KEEP',
  'DEVELOP',
  'HIBERNATE',
  'LAPSED',
] as const

const SEGMENT_NAMES: Record<string, string> = {
  CHAMPION: '重要价值客户',
  LOYAL: '重要保持客户',
  POTENTIAL: '重要发展客户',
  AT_RISK: '重要挽留客户',
  VALUE: '一般价值客户',
  KEEP: '一般保持客户',
  DEVELOP: '一般发展客户',
  HIBERNATE: '一般挽留客户',
  LAPSED: '本期未消费',
}

const SEGMENT_HINTS: Record<string, string> = {
  CHAMPION: '重点维护：新品与专属权益优先给他',
  LOYAL: '该回访了：发回归券把人叫回来',
  POTENTIAL: '提频：客单高但只来一次，做搭配推荐',
  AT_RISK: '优先挽留：大额客户正在流失，人工跟进',
  VALUE: '提客单：来得勤但买得便宜，推加价购',
  KEEP: '低成本唤醒：批量发券即可，不必人工',
  DEVELOP: '培养习惯：引导第二次购买',
  HIBERNATE: '不投入：仅纳入大促群发',
  LAPSED: '唤醒：本期一单未下，按注册时间从新到旧触达',
}

/** 分群名（未知代码原样返回，后端新增群时不至于显示空白）。 */
export function segmentLabelOf(code: string | null | undefined): string {
  if (!code) {
    return '—'
  }
  return SEGMENT_NAMES[code] ?? code
}

/** 分群配色语义键，配合页面里 `.tone-{key}` 使用；LAPSED 恒为灰。 */
export function segmentTone(code: string | null | undefined): string {
  switch (code) {
    case 'CHAMPION':
      return 'champion'
    case 'LOYAL':
      return 'loyal'
    case 'POTENTIAL':
      return 'potential'
    case 'AT_RISK':
      return 'risk'
    case 'VALUE':
      return 'value'
    case 'KEEP':
      return 'keep'
    case 'DEVELOP':
      return 'develop'
    case 'HIBERNATE':
      return 'hibernate'
    case 'LAPSED':
      return 'lapsed'
    default:
      return 'lapsed'
  }
}

/** el-tag 的 type，保证「重要四群」比「一般四群」更醒目。 */
export function segmentTagType(code: string | null | undefined): 'success' | 'primary' | 'warning' | 'danger' | 'info' {
  switch (code) {
    case 'CHAMPION':
      return 'success'
    case 'LOYAL':
      return 'primary'
    case 'POTENTIAL':
      return 'primary'
    case 'AT_RISK':
      return 'danger'
    case 'VALUE':
      return 'primary'
    case 'KEEP':
      return 'warning'
    case 'DEVELOP':
      return 'info'
    case 'HIBERNATE':
      return 'info'
    default:
      return 'info'
  }
}

/** 占比文案：保留一位小数（后端已算好 1 位），非法值按 0.0%。 */
export function percentText(value: number | null | undefined): string {
  const n = typeof value === 'number' && Number.isFinite(value) ? value : 0
  return `${n.toFixed(1)}%`
}

/** 金额或 `—`：null / undefined 一律 `—`，不走 formatAmount（它会把空值渲染成 0.00）。 */
export function amountOrDash(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) {
    return '—'
  }
  return formatAmount(value)
}

/** R 值文案：null（本期未消费）→ `—`，否则 `N 天`。 */
export function rDaysText(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) {
    return '—'
  }
  return `${value} 天`
}

/** 阈值口径句：三项全 null（无活跃会员）走空态句，不显示「0 天 / 0 单」。 */
export function thresholdText(thresholds: RfmThresholds | null | undefined): string {
  if (!thresholds || thresholds.rDays === null || thresholds.rDays === undefined) {
    return '本期暂无消费数据，阈值不可算'
  }
  const orders = thresholds.fOrders === null || thresholds.fOrders === undefined ? '—' : thresholds.fOrders
  const amount = thresholds.mAmount === null || thresholds.mAmount === undefined ? '—' : formatAmount(thresholds.mAmount)
  return `近 = 最近 ${thresholds.rDays} 天内买过 · 高频 ≥ ${orders} 单 · 高价值 ≥ ¥${amount}`
}

/** 分群摘要句：`12 人 · 净额 ¥52,310.00（40.8%）`。 */
export function segmentSummaryText(row: RfmSegmentRow | null | undefined): string {
  if (!row) {
    return '—'
  }
  return `${row.memberCount} 人 · 净额 ¥${formatAmount(row.netAmount)}（${percentText(row.amountPercent)}）`
}

/** 月点集最大值（全 0 返回 0，供空态判断）。 */
export function maxMonthAmount(points: RfmMonthPoint[] | null | undefined): number {
  if (!points || points.length === 0) {
    return 0
  }
  let max = 0
  for (const point of points) {
    const n = Number(point.netAmount)
    if (Number.isFinite(n) && n > max) {
      max = n
    }
  }
  return max
}

/**
 * 月柱高度百分比（0~100，保留一位小数）：全 0 时全部返回 0（页面据此显示空态，
 * 不要给一个「每根 2px 的假柱子」）。
 */
export function barHeights(points: RfmMonthPoint[] | null | undefined): number[] {
  if (!points || points.length === 0) {
    return []
  }
  const max = maxMonthAmount(points)
  return points.map((point) => {
    if (max <= 0) {
      return 0
    }
    const n = Number(point.netAmount)
    const safe = Number.isFinite(n) && n > 0 ? n : 0
    return Math.round((safe / max) * 1000) / 10
  })
}

/** 画像抽屉的建议动作：每个群一句「该做什么」，与后端 action 同义但更短（抽屉空间小）。 */
export function profileOrderHint(segment: string | null | undefined): string {
  if (!segment) {
    return '—'
  }
  return SEGMENT_HINTS[segment] ?? '—'
}

/** 网格顺序：按九群固定顺序重排后端返回的 segments（缺群不补，避免造假行）。 */
export function segmentGridOrder(segments: RfmSegmentRow[] | null | undefined): RfmSegmentRow[] {
  if (!segments || segments.length === 0) {
    return []
  }
  const byCode = new Map(segments.map((row) => [row.code, row]))
  const ordered: RfmSegmentRow[] = []
  for (const code of SEGMENT_ORDER) {
    const row = byCode.get(code)
    if (row) {
      ordered.push(row)
    }
  }
  return ordered
}
