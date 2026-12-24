/**
 * SKU 批量改价的展示口径（M50）。
 *
 * 后端逐行给「当前价 → 目标价」，前端只做方向判断、金额格式化与文案：
 * 可执行 = 全部行都 valid；涨/降按两位小数的数值比较，不做四舍五入。
 */
import type { StockCard } from './stockImport'

/** 与后端 PriceImportRow 对齐。 */
export interface PriceImportRow {
  line: number
  skuNo?: string | null
  spuNo?: string | null
  skuName?: string | null
  priceBefore?: number | null
  priceAfter?: number | null
  valid: boolean
  message?: string | null
}

/** 与后端 PriceImportReport 对齐。 */
export interface PriceImportReport {
  total: number
  valid: number
  invalid: number
  rows: PriceImportRow[]
}

/** 与后端 PriceImportResult 对齐。 */
export interface PriceImportResult {
  adjusted: number
  raised: number
  lowered: number
  unchanged: number
}

/** 价格方向：涨 / 降 / 未变 / 无法判断（无效行没有目标价）。 */
export type PriceDirection = 'up' | 'down' | 'same' | 'none'

/** 金额格式化：两位小数 + 千分位；空值给「—」。 */
export function formatPrice(value?: number | null): string {
  if (value === null || value === undefined || Number.isNaN(value)) {
    return '—'
  }
  return value.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

/** 方向：任意一侧缺失即 none；相等为 same。 */
export function directionOf(before?: number | null, after?: number | null): PriceDirection {
  if (before === null || before === undefined || after === null || after === undefined) {
    return 'none'
  }
  if (after > before) {
    return 'up'
  }
  if (after < before) {
    return 'down'
  }
  return 'same'
}

/** 方向符号：涨红 ↑ / 降绿 ↓ / 未变 =。颜色由样式按方向类给。 */
export function directionSign(direction: PriceDirection): string {
  if (direction === 'up') {
    return '↑'
  }
  if (direction === 'down') {
    return '↓'
  }
  if (direction === 'same') {
    return '='
  }
  return ''
}

/** 「当前价 → 目标价」；无效行只显示当前价。 */
export function transitionText(row: {
  priceBefore?: number | null
  priceAfter?: number | null
  valid?: boolean
}): string {
  const before = formatPrice(row.priceBefore)
  if (!row.valid || row.priceAfter === null || row.priceAfter === undefined) {
    return before
  }
  return `${before} → ${formatPrice(row.priceAfter)}`
}

/** 行的展示档位，供表格给颜色：涨 / 降 / 未变 / 无效。 */
export function rowTone(row: {
  priceBefore?: number | null
  priceAfter?: number | null
  valid?: boolean
}): PriceDirection {
  if (!row.valid) {
    return 'none'
  }
  return directionOf(row.priceBefore, row.priceAfter)
}

/** 预览的 3 张卡：数据行 / 可执行 / 不可执行。 */
export function previewCards(report?: PriceImportReport | null): StockCard[] {
  return [
    { key: 'total', label: '数据行', value: String(report?.total ?? 0), tone: 'neutral' },
    { key: 'valid', label: '可执行', value: String(report?.valid ?? 0), tone: 'new' },
    {
      key: 'invalid',
      label: '不可执行',
      value: String(report?.invalid ?? 0),
      tone: report?.invalid ? 'error' : 'neutral',
    },
  ]
}

/** 有无效行（或没有数据行）就不能执行。 */
export function canExecute(report?: PriceImportReport | null): boolean {
  if (!report || report.total === 0) {
    return false
  }
  return report.invalid === 0 && report.rows.every(row => row.valid)
}

/** 预览结论一句话。 */
export function previewSentence(report?: PriceImportReport | null): string {
  if (!report || report.total === 0) {
    return '文件里没有可改价的数据行'
  }
  if (report.invalid > 0) {
    return `${report.total} 行中 ${report.invalid} 行不可执行，修好后再导入`
  }
  return `${report.total} 行全部通过校验，确认后立即改价（已生成订单不受影响）`
}

/** 执行结论一句话：涨 / 降 / 未变分开报。 */
export function resultSentence(result?: PriceImportResult | null): string {
  if (!result) {
    return '改价完成'
  }
  return `已改价 ${result.adjusted} 个规格：涨 ${result.raised}、降 ${result.lowered}、未变 ${result.unchanged}`
}
