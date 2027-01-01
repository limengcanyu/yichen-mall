import { daysBetween, ymd } from './supplierReconcile'

/**
 * 售后归因的纯函数（M87）：区间、占比、供应商与差额文案、查询参数归一。
 *
 * 前端不做任何金额或件数推算：真实数字只来自 `/admin/refund-analysis/**`，
 * 这里只负责把它们排版成能看的样子（含「未分类」「未指定」「—」三种空值文案）。
 */

/** 统计区间上限（含首含尾 366 天），与后端 `RefundAnalysisService.MAX_SPAN_DAYS` 一致。 */
export const MAX_DAYS = 366

/** 「只查未分类」的保留字，与后端同名常量一致。 */
export const UNCLASSIFIED = 'UNCLASSIFIED'

/** 未分类的展示名（后端也会下发 `name: '未分类'`，这里兜底空值）。 */
export const UNCLASSIFIED_NAME = '未分类'

/** 未指定供应商的展示名（行内灰色 tag，不是 M60 的「未指定供应商」分组）。 */
export const UNSPECIFIED_SUPPLIER = '未指定'

/** 售后类型下拉的固定选项（与后端只收 1/2/3 一致）。 */
export const TYPE_OPTIONS: { value: number; label: string }[] = [
  { value: 1, label: '仅退款' },
  { value: 2, label: '退货退款' },
  { value: 3, label: '换货' },
]

/**
 * 近 N 天的闭区间（含今天）：`days = 30` → 今天往前 29 天到今天。
 *
 * `today` 可注入便于单测；`days <= 0` 按 1 天处理。
 */
export function rangeOfDays(days: number, today: Date = new Date()): { from: string; to: string } {
  const span = days > 0 ? days - 1 : 0
  const start = new Date(today.getFullYear(), today.getMonth(), today.getDate() - span)
  return { from: ymd(start), to: ymd(today) }
}

/** 区间校验：返回错误文案；合法返回 null（日期非法也在这里拦，避免打到一个 HTTP 500）。 */
export function validateRange(from: string, to: string): string | null {
  if (!from || !to) return '请选择统计区间'
  if (!/^\d{4}-\d{2}-\d{2}$/.test(from) || !/^\d{4}-\d{2}-\d{2}$/.test(to)) {
    return '日期格式不正确'
  }
  if (from > to) return '开始日期不能晚于结束日期'
  if (daysBetween(from, to) > MAX_DAYS) return `统计区间最多 ${MAX_DAYS} 天`
  return null
}

/** 主供应商：空值显示「未指定」（灰 tag），有值原样。 */
export function supplierText(name?: string | null): string {
  const value = (name || '').trim()
  return value || UNSPECIFIED_SUPPLIER
}

/** 原因名：未分类恒显示「未分类」；字典失效时后端会退回编码，这里原样透出。 */
export function reasonNameOf(reason: { code?: string; name?: string }): string {
  const name = (reason.name || '').trim()
  if (name) return name
  const code = (reason.code || '').trim()
  return code || UNCLASSIFIED_NAME
}

/** 占比：null（分母为 0，算不出）显示「—」，不显示 0.0%。 */
export function ratioText(ratio?: number | null): string {
  if (ratio === null || ratio === undefined) return '—'
  return `${Number(ratio).toFixed(1)}%`
}

/** 占比条宽度：0~100，非法或 null 一律 0（条不撑破单元格）。 */
export function barWidth(ratio?: number | null): number {
  if (ratio === null || ratio === undefined) return 0
  const value = Number(ratio)
  if (Number.isNaN(value) || value <= 0) return 0
  return Math.min(100, value)
}

/**
 * 金额差额文案：`skuAmount − refundAmount`，带符号。
 *
 * 差额来源是优惠/积分在单头与明细之间的分摊、换货 0 与历史手工单，页面要如实展示正负。
 */
export function gapText(gap?: number | null): string {
  const value = Number(gap ?? 0)
  if (!Number.isFinite(value) || value === 0) return '0.00'
  return `${value > 0 ? '+' : '-'}${Math.abs(value).toFixed(2)}`
}

/** 差额方向：正数（明细大于实退）`up`、负数 `down`、零 `zero`。 */
export function gapDirection(gap?: number | null): 'up' | 'down' | 'zero' {
  const value = Number(gap ?? 0)
  if (!Number.isFinite(value) || value === 0) return 'zero'
  return value > 0 ? 'up' : 'down'
}

/** 金额：空值显示「0.00」（与后端 money 兜底一致，不显示空串）。 */
export function moneyText(value?: number | null): string {
  const num = Number(value ?? 0)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

/** 归因接口的查询参数（全部字符串，空值已在 `filterParams` 里剔除）。 */
export interface RefundAnalysisFilterParams {
  from: string
  to: string
  type?: string
  reasonCode?: string
  keyword?: string
  limit?: string
}

/** 时间短格式：`2027-01-01T11:43:00` / `2027-01-01 11:43:00` → `01-01 11:43`；解析不出原样返回。 */
export function shortMoment(value?: string | null): string {
  const text = (value || '').trim()
  if (!text) return '—'
  const matched = text.replace('T', ' ').match(/^\d{4}-(\d{2}-\d{2} \d{2}:\d{2})/)
  return matched ? matched[1] : text
}

/** 查询参数归一：空串与 undefined 一律不下发（否则后端会把 `type=''` 当非法值）。 */
export function filterParams(input: {
  from: string
  to: string
  type?: number | string | null
  reasonCode?: string | null
  keyword?: string | null
  limit?: number | string | null
}): RefundAnalysisFilterParams {
  const params: RefundAnalysisFilterParams = { from: input.from, to: input.to }
  const type = input.type === null || input.type === undefined ? '' : String(input.type).trim()
  if (type) params.type = type
  const reasonCode = (input.reasonCode || '').trim()
  if (reasonCode) params.reasonCode = reasonCode
  const keyword = (input.keyword || '').trim()
  if (keyword) params.keyword = keyword
  const limit = input.limit === null || input.limit === undefined ? '' : String(input.limit).trim()
  if (limit) params.limit = limit
  return params
}
