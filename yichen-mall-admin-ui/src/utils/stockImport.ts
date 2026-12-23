/**
 * 库存批量调整的展示口径（M44-3）。
 *
 * 后端逐行给「当前 → 目标」，前端只做汇总与文案：可执行 = 全部行都 valid，
 * 净变化只算可执行行（无效行没有目标值，不能参与求和）。
 */

/** 与后端 StockImportRow 对齐。 */
export interface StockImportRow {
  line: number
  skuNo?: string | null
  spuNo?: string | null
  skuName?: string | null
  mode?: string | null
  value?: number | null
  stockBefore?: number | null
  stockAfter?: number | null
  valid: boolean
  message?: string | null
}

/** 与后端 StockImportReport 对齐。 */
export interface StockImportReport {
  total: number
  valid: number
  invalid: number
  rows: StockImportRow[]
}

/** 与后端 StockImportResult 对齐。 */
export interface StockImportResult {
  adjusted: number
  netChange: number
}

export interface StockCard {
  key: string
  label: string
  value: string
  tone: 'new' | 'update' | 'warn' | 'error' | 'neutral'
}

/** 可执行行的库存净变化（正数加库存、负数减库存）。 */
export function netChange(rows: StockImportRow[] = []): number {
  return rows
    .filter(row => row.valid && row.stockAfter != null && row.stockBefore != null)
    .reduce((sum, row) => sum + (row.stockAfter as number) - (row.stockBefore as number), 0)
}

/** 预览的 4 张卡：数据行 / 可执行 / 不可执行 / 库存净变化。 */
export function previewCards(report?: StockImportReport | null): StockCard[] {
  const rows = report?.rows ?? []
  const net = netChange(rows)
  return [
    { key: 'total', label: '数据行', value: String(report?.total ?? 0), tone: 'neutral' },
    { key: 'valid', label: '可执行', value: String(report?.valid ?? 0), tone: 'new' },
    { key: 'invalid', label: '不可执行', value: String(report?.invalid ?? 0), tone: report?.invalid ? 'error' : 'neutral' },
    { key: 'net', label: '库存净变化', value: net > 0 ? `+${net}` : String(net), tone: net === 0 ? 'neutral' : 'update' },
  ]
}

/** 有无效行（或没有数据行）就不能执行。 */
export function canExecute(report?: StockImportReport | null): boolean {
  if (!report || report.total === 0) {
    return false
  }
  return report.invalid === 0 && report.rows.every(row => row.valid)
}

/** 「当前 → 目标」展示串；无效行只显示当前值。入参放宽到可选字段，便于 el-table 作用域行直传。 */
export function transitionText(row: {
  stockBefore?: number | null
  stockAfter?: number | null
  valid?: boolean
}): string {
  const before = row.stockBefore == null ? '—' : String(row.stockBefore)
  if (!row.valid || row.stockAfter == null) {
    return before
  }
  return `${before} → ${row.stockAfter}`
}

/** 调整方式的中文说明：SET 覆盖 / DELTA 增减。 */
export function modeText(mode?: string | null): string {
  if (mode === 'SET') {
    return '覆盖'
  }
  if (mode === 'DELTA') {
    return '增减'
  }
  return '—'
}

/** 预览结论一句话。 */
export function previewSentence(report?: StockImportReport | null): string {
  if (!report || report.total === 0) {
    return '文件里没有可调整的数据行'
  }
  if (report.invalid > 0) {
    return `${report.total} 行中 ${report.invalid} 行不可执行，修好后再导入`
  }
  return `${report.total} 行全部通过校验，确认后立即调整库存并写盘库流水`
}

/** 执行结论一句话。 */
export function resultSentence(result?: StockImportResult | null): string {
  if (!result) {
    return '调整完成'
  }
  const net = result.netChange > 0 ? `+${result.netChange}` : String(result.netChange)
  return `已调整 ${result.adjusted} 个规格，库存净变化 ${net}`
}
