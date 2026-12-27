/**
 * 供应商交付绩效（M69）的展示纯函数：区间档位、比率/件数/周期的空值文案、
 * 准时率条形宽度、关注原因、分月柱高、单据时间与「未约定交期」。
 *
 * <p>三条约定：
 * <ol>
 *   <li><b>空 ≠ 0</b>（M61/M68 结论）：{@code onTimeRate / coverRate / rejectRate / returnRate /
 *       p50Days / avgLateDays / receivedAmount} 为 null 时一律渲染 {@code —}，禁止走
 *       {@code formatAmount} 或 {@code Number(null)}——那会把「没有样本」显示成 0%，
 *       运营会以为「这家供应商准时率 0」。</li>
 *   <li><b>准时率的 0% 是真 0%</b>：分母（约定了交期的单）为 0 时后端给 null；分母不为 0
 *       而一单没准时，后端给 0，页面照实显示 {@code 0.00%}，两者不能混。</li>
 *   <li><b>未指定供应商用 0 传参</b>：后端约定 {@code supplierId=0} 表示「未指定供应商」组，
 *       但行里 {@code supplierId} 是 null——前端统一走 {@link supplierKeyOf} 转 key，
 *       禁止直接 {@code row.supplierId ?? 0} 混着用。</li>
 * </ol>
 */
import type { SupplierEvalLateItem, SupplierEvalMetrics, SupplierEvalMonthRow } from '../api'

/** 区间只有三档（与后端 SupplierEvalService.DAYS 同序）。 */
export const EVAL_DAY_OPTIONS = [30, 90, 180]

/** 超期排行可选条数（后端只认 1~20）。 */
export const EVAL_LIMIT_OPTIONS = [5, 10, 20]

/** 「未指定供应商」在接口里的参数值（0 非合法供应商 ID）。 */
export const UNSPECIFIED_ID = 0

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

/** 天数类指标（P50/P90/超期天数）：null 走 `—`，整数不带小数。 */
export function dayText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `${value.toFixed(value % 1 === 0 ? 0 : 1)} 天`
}

export function qtyText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `${value} 件`
}

/** 准时率条形宽度：0~100 截断，null/负值一律 0（不画条）。 */
export function rateWidth(rate: number | null | undefined): number {
  if (rate === null || rate === undefined || Number.isNaN(rate)) {
    return 0
  }
  return Math.min(100, Math.max(0, Math.round(rate)))
}

/**
 * 关注原因：后端只给一个布尔，原因在这里还原（与后端 watchOf 同一判据：
 * 有超期单，或拒收率 > 5% 且到货 ≥ 100 件）。不关注返回 null。
 */
export function watchReasonOf(metrics: SupplierEvalMetrics | null | undefined): string | null {
  if (!metrics) {
    return null
  }
  const reasons: string[] = []
  const late = metrics.lateOrders ?? 0
  if (late > 0) {
    reasons.push(`超期 ${late} 单`)
  }
  const reject = metrics.rejectRate
  if (reject !== null && reject !== undefined && reject > 5 && (metrics.arrivedQty ?? 0) >= 100) {
    reasons.push(`拒收 ${reject.toFixed(2)}%`)
  }
  return reasons.length === 0 ? null : reasons.join(' · ')
}

/** 交期覆盖率的副文案：多少单真的约定了交期。 */
export function coverHintOf(metrics: SupplierEvalMetrics | null | undefined): string {
  if (!metrics) {
    return '—'
  }
  return `${metrics.withDueOrders ?? 0} / ${metrics.deliveredOrders ?? 0} 单约定了交期`
}

/** 超期副文案：平均与最长（只统计超期单）。 */
export function lateHintOf(metrics: SupplierEvalMetrics | null | undefined): string {
  if (!metrics || (metrics.lateOrders ?? 0) <= 0) {
    return '没有超期单'
  }
  return `平均 ${dayText(metrics.avgLateDays)} · 最长 ${dayText(metrics.maxLateDays)}`
}

/** 件数副文案：入库 / 拒收 / 待退。 */
export function qtyHintOf(metrics: SupplierEvalMetrics | null | undefined): string {
  if (!metrics) {
    return '—'
  }
  return `入库 ${metrics.receivedQty ?? 0} 件 · 拒收 ${metrics.rejectedQty ?? 0} 件`
}

/** 交付周期副文案。 */
export function cycleHintOf(metrics: SupplierEvalMetrics | null | undefined): string {
  if (!metrics) {
    return '—'
  }
  return `P90 ${dayText(metrics.p90Days)}`
}

export function p50TextOf(metrics: SupplierEvalMetrics | null | undefined): string {
  if (!metrics) {
    return '—'
  }
  return dayText(metrics.p50Days)
}

/** 分月柱：高度按区间最大单数等比（0~100），单数为 0 的月份不画柱。 */
export function monthBarsOf(months: SupplierEvalMonthRow[] | undefined): { month: string; height: number }[] {
  const rows = months ?? []
  const max = rows.reduce((acc, row) => Math.max(acc, row.deliveredOrders ?? 0), 0)
  return rows.map(row => {
    const count = row.deliveredOrders ?? 0
    if (max <= 0 || count <= 0) {
      return { month: row.month, height: 0 }
    }
    return { month: row.month, height: Math.max(6, Math.round((count / max) * 100)) }
  })
}

/** 时间展示：去掉秒（接口给 `2026-12-01T09:00:00`）。空值走 `—`。 */
export function dateTimeText(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  return value.replace('T', ' ').slice(0, 16)
}

/** 日期展示：空值走 `未约定`（这是业务事实，不是算不出来）。 */
export function dueText(value: string | null | undefined): string {
  return value ? value : '未约定'
}

/** 超期天数展示：0 显示 `—`（准时不是「超期 0 天」）。 */
export function lateDaysText(days: number | null | undefined): string {
  if (!days || days <= 0) {
    return '—'
  }
  return `${days} 天`
}

/** 超期排行每行的悬停提示。 */
export function lateTipOf(item: SupplierEvalLateItem): string {
  return `${item.replenishNo} · ${item.supplierName} · 约定 ${dueText(item.expectedDate)}`
    + ` · 首到货 ${dateTimeText(item.firstArrivedAt)} · 超期 ${item.lateDays} 天`
}
