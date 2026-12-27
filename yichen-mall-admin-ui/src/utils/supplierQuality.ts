/**
 * 供应商质量分级（M70）的展示纯函数：评级标签、环比率值文案、三分构成条、分月双色柱、
 * 明细行底色、关注原因与样本不足提示。
 *
 * <p>三条约定：
 * <ol>
 *   <li><b>「样本不足」不是「B」</b>：后端在到货 &lt; 100 件时给 {@code grade = null}，页面必须渲染灰标签
 *       「样本不足」而不是空或 B——把「不知道」读成「合格」是这一页最容易犯的错。</li>
 *   <li><b>空 ≠ 0</b>（M61/M68/M69 结论）：{@code qualifiedRate / concedeRate / rejectRate / returnRate /
 *       receivedAmount} 为 null 一律 {@code —}。</li>
 *   <li><b>三分之和恒 100</b>：构成条的宽度按<b>件数</b>占比算（不是按三个率相加），
 *       因为三率各自两位小数四舍五入后相加可能是 99.99 或 100.01，按件数算宽度则恒等。</li>
 * </ol>
 */
import type {
  SupplierQualityCompare,
  SupplierQualityLine,
  SupplierQualityMetrics,
  SupplierQualityMonthRow,
  SupplierQualityRow,
} from '../api'
import { formatMoney } from './purchaseAmount'

/** 区间只有三档（与后端 SupplierQualityService.DAYS 同序）。 */
export const QUALITY_DAY_OPTIONS = [30, 90, 180]

/** 质量最差排行可选条数（后端只认 1~20）。 */
export const QUALITY_LIMIT_OPTIONS = [5, 10, 20]

/** 「未指定供应商」在接口里的参数值（0 非合法供应商 ID）。 */
export const UNSPECIFIED_ID = 0

/** 评级样本门槛（与后端 MIN_GRADE_ARRIVED 同一常量值，只用于文案）。 */
export const MIN_GRADE_ARRIVED = 100

export function daysTextOf(days: number): string {
  return `近 ${days} 天`
}

/** 供应商行/明细的稳定 key：null 与 0 都归「未指定」。 */
export function supplierKeyOf(supplierId: number | null | undefined): number {
  return supplierId ?? UNSPECIFIED_ID
}

/** 明细抽屉请求参数：null → 0。 */
export function detailParamOf(supplierId: number | null | undefined): number {
  return supplierKeyOf(supplierId)
}

export function percentText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `${value.toFixed(2)}%`
}

export function qtyText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `${value} 件`
}

/**
 * 金额：缺价走 `—`。这里必须用 `formatMoney`（`purchaseAmount.ts`），
 * 不能用 `money.ts` 的 `formatAmount`——后者把 null 渲染成 `0.00`，会变成「免费采购」。
 */
export function amountText(value: number | null | undefined): string {
  return formatMoney(value)
}

/** 时间展示：去掉秒（接口给 `2026-12-01T09:00:00`）。空值走 `—`。 */
export function dateTimeText(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  return value.replace('T', ' ').slice(0, 16)
}

/** 评级文案：A 稳定 / B 观察 / C 待整改；样本不足单列。 */
export function gradeTextOf(grade: string | null | undefined): string {
  if (grade === 'A') {
    return 'A 稳定'
  }
  if (grade === 'B') {
    return 'B 观察'
  }
  if (grade === 'C') {
    return 'C 待整改'
  }
  return '样本不足'
}

/** 评级标签配色：A 绿 / B 黄 / C 红 / 样本不足 灰。 */
export function gradeTagTypeOf(grade: string | null | undefined): 'success' | 'warning' | 'danger' | 'info' {
  if (grade === 'A') {
    return 'success'
  }
  if (grade === 'B') {
    return 'warning'
  }
  if (grade === 'C') {
    return 'danger'
  }
  return 'info'
}

/** 评级排序权重（越小越靠前），只用于前端二次排序兜底。 */
export function gradeRankOf(grade: string | null | undefined): number {
  if (grade === 'C') {
    return 0
  }
  if (grade === 'B') {
    return 1
  }
  if (grade === 'A') {
    return 2
  }
  return 3
}

/** 样本不足时的提示：还差多少件才能评级。 */
export function sampleHintOf(metrics: SupplierQualityMetrics | null | undefined): string {
  const arrived = metrics?.arrivedQty ?? 0
  if (arrived >= MIN_GRADE_ARRIVED) {
    return ''
  }
  return `到货 ${arrived} / 需 ${MIN_GRADE_ARRIVED} 件`
}

/**
 * 环比文案：`↓ 改善` / `↑ 恶化` / `— 持平` / `无上期`。
 * 后端只给方向码（1 / 2 / 0 / null），具体差多少在 hover 里给。
 */
export function trendTextOf(trend: number | null | undefined): string {
  if (trend === 1) {
    return '↓ 改善'
  }
  if (trend === 2) {
    return '↑ 恶化'
  }
  if (trend === 0) {
    return '— 持平'
  }
  return '无上期'
}

export function trendClassOf(trend: number | null | undefined): Record<string, boolean> {
  return { improved: trend === 1, worse: trend === 2, muted: trend === null || trend === undefined }
}

/** 环比悬停：`拒收率 3.20% ← 上期 5.40%（-2.20 个百分点）`。 */
export function compareTipOf(
  metrics: SupplierQualityMetrics | null | undefined,
  prev: SupplierQualityCompare | null | undefined,
): string {
  const current = percentText(metrics?.rejectRate)
  if (!prev || prev.rejectRate === null || prev.rejectRate === undefined) {
    return `本期拒收率 ${current} · 上一窗口无到货，无法比较`
  }
  const delta = prev.rejectRateDelta
  const deltaText = delta === null || delta === undefined ? '—' : `${delta > 0 ? '+' : ''}${delta.toFixed(2)} 个百分点`
  return `本期拒收率 ${current} ← 上期 ${percentText(prev.rejectRate)}（${deltaText}）`
    + ` · 上期到货 ${qtyText(prev.arrivedQty)}`
}

/** 评级变化文案。 */
export function gradeChangeTextOf(change: number | null | undefined): string {
  if (change === 1) {
    return '升级'
  }
  if (change === 2) {
    return '降级'
  }
  if (change === 0) {
    return '不变'
  }
  return '—'
}

/**
 * 关注原因：后端只给一个布尔，原因在这里还原（与后端同一判据：
 * 评级 C，或拒收率趋势恶化）。不关注返回 null。
 */
export function watchReasonOf(row: SupplierQualityRow | null | undefined): string | null {
  if (!row || !row.watch) {
    return null
  }
  const reasons: string[] = []
  if (row.grade === 'C') {
    reasons.push(`C 档待整改（拒收 ${percentText(row.metrics.rejectRate)}）`)
  }
  if (row.trend === 2) {
    reasons.push(`拒收率恶化 ${percentText(row.metrics.rejectRate)} ← 上期 ${percentText(row.prev.rejectRate)}`)
  }
  return reasons.length === 0 ? '需关注' : reasons.join(' · ')
}

/** C 档家数（KPI 用）。 */
export function cGradeCountOf(rows: SupplierQualityRow[] | undefined): number {
  return (rows ?? []).filter(row => row.grade === 'C').length
}

export interface ThreePartSegment {
  key: 'qualified' | 'conceded' | 'rejected'
  label: string
  qty: number
  /** 宽度百分比（按件数占比，三段之和恒 100；到货 0 件时全 0） */
  width: number
  rate: string
}

/**
 * 三分构成条：宽度按件数占比，标签给件数与比率。
 * 到货 0 件时三段宽度全 0（不画条），而不是各占 1/3。
 */
export function threePartOf(metrics: SupplierQualityMetrics | null | undefined): ThreePartSegment[] {
  const arrived = metrics?.arrivedQty ?? 0
  const parts: { key: ThreePartSegment['key']; label: string; qty: number; rate: number | null | undefined }[] = [
    { key: 'qualified', label: '合格', qty: metrics?.qualifiedQty ?? 0, rate: metrics?.qualifiedRate },
    { key: 'conceded', label: '让步', qty: metrics?.concededQty ?? 0, rate: metrics?.concedeRate },
    { key: 'rejected', label: '拒收', qty: metrics?.rejectedQty ?? 0, rate: metrics?.rejectRate },
  ]
  return parts.map(part => ({
    key: part.key,
    label: part.label,
    qty: part.qty,
    width: arrived <= 0 ? 0 : Math.round((part.qty / arrived) * 10000) / 100,
    rate: percentText(part.rate),
  }))
}

export interface MonthBar {
  month: string
  /** 拒收率柱高（按区间最大拒收率等比，0~100） */
  rejectHeight: number
  /** 让步率柱高（同一比例尺，便于两色柱对比） */
  concedeHeight: number
  arrivedQty: number
  rejectedQty: number
  concededQty: number
}

/**
 * 分月双色柱：拒收率（红）与让步率（黄）共用同一比例尺，
 * 比例尺取两列里的最大值（都按百分数，量级相同）。
 */
export function monthBarsOf(months: SupplierQualityMonthRow[] | undefined): MonthBar[] {
  const rows = months ?? []
  const max = rows.reduce((acc, row) => {
    return Math.max(acc, row.rejectRate ?? 0, row.concedeRate ?? 0)
  }, 0)
  const heightOf = (value: number | null): number => {
    if (max <= 0 || value === null || value <= 0) {
      return 0
    }
    return Math.max(6, Math.round((value / max) * 100))
  }
  return rows.map(row => ({
    month: row.month,
    rejectHeight: heightOf(row.rejectRate),
    concedeHeight: heightOf(row.concedeRate),
    arrivedQty: row.arrivedQty,
    rejectedQty: row.rejectedQty,
    concededQty: row.concededQty,
  }))
}

export function monthTipOf(row: SupplierQualityMonthRow): string {
  return `${row.month} · 到货 ${row.arrivedQty} 件（合格 ${row.qualifiedQty} / 让步 ${row.concededQty}`
    + ` / 拒收 ${row.rejectedQty}） · 拒收率 ${percentText(row.rejectRate)}`
    + ` · 让步率 ${percentText(row.concedeRate)} · 已退 ${row.returnedQty} 件`
}

/** 明细行底色：有拒收淡红、只有让步淡黄、全合格无色。 */
export function rowToneOf(line: SupplierQualityLine): 'reject' | 'concede' | 'plain' {
  if ((line.rejectedQty ?? 0) > 0) {
    return 'reject'
  }
  if ((line.concededQty ?? 0) > 0) {
    return 'concede'
  }
  return 'plain'
}

/** 明细行备注：让步行要显式标出来（这正是本页要暴露的东西）。 */
export function rowNoteOf(line: SupplierQualityLine): string {
  if ((line.rejectedQty ?? 0) > 0 && (line.returnedQty ?? 0) > 0) {
    return `已退 ${line.returnedQty} 件`
  }
  if ((line.rejectedQty ?? 0) > 0) {
    return '待退'
  }
  if ((line.concededQty ?? 0) > 0) {
    return '让步接收'
  }
  return '—'
}

/** 质量最差排行每行的悬停提示。 */
export function worstTipOf(item: {
  replenishNo: string
  skuNo: string
  skuName: string
  supplierName: string
  arrivedAt: string | null
  arrivedQty: number
  rejectedQty: number
}): string {
  return `${item.replenishNo} · ${item.skuNo} ${item.skuName} · ${item.supplierName}`
    + ` · 到货 ${dateTimeText(item.arrivedAt)} · 拒收 ${item.rejectedQty} / ${item.arrivedQty} 件`
}
