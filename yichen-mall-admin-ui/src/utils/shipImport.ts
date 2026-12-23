/**
 * 订单批量发货的展示口径（M46）。
 *
 * 后端只给事实（每行能不能发、为什么不能发、执行结果三分），前端只做汇总与文案。
 * 两个刻意的取舍：
 * - 预览行分「状态问题」与「数据问题」：后端 `orderId` 只在订单存在时才有值，
 *   所以 `orderId == null` 说明是订单号填错/不存在，得改表重传；有 `orderId`
 *   说明订单在、只是状态不对，运营点进详情看一眼就知道。
 * - 可发货为 0 时禁用执行按钮，但**只要有可发货行就允许执行**（其余行会被跳过），
 *   这与 M45 售后批量一致：不要求整份文件全绿。
 */

export type ShipResult = 'SUCCESS' | 'SKIPPED' | 'FAILED'

/** 与后端 ShipImportRow 对齐。 */
export interface ShipImportRow {
  line: number
  orderNo?: string | null
  company?: string | null
  trackingNo?: string | null
  valid: boolean
  message?: string | null
  orderId?: number | null
  orderStatus?: number | null
  statusText?: string | null
  itemCount?: number | null
  shippedItemCount?: number | null
}

/** 与后端 ShipImportReport 对齐。 */
export interface ShipImportReport {
  total: number
  valid: number
  invalid: number
  totalItems: number
  rows: ShipImportRow[]
}

/** 与后端 ShipImportItem 对齐。 */
export interface ShipImportItem {
  orderNo?: string | null
  orderId?: number | null
  result: ShipResult
  statusAfter?: number | null
  message?: string | null
}

/** 与后端 ShipImportResult 对齐。 */
export interface ShipImportResult {
  requested: number
  succeeded: number
  skipped: number
  failed: number
  items: ShipImportItem[]
}

export type ShipTone = 'new' | 'warn' | 'error' | 'neutral'

export interface ShipCard {
  key: string
  label: string
  value: string
  tone: ShipTone
}

/** 预览的 4 张卡：共 N 行 / 可发货 / 有问题 / 合计件数。 */
export function shipPreviewCards(report?: ShipImportReport | null): ShipCard[] {
  return [
    { key: 'total', label: '数据行', value: String(report?.total ?? 0), tone: 'neutral' },
    { key: 'valid', label: '可发货', value: String(report?.valid ?? 0), tone: 'new' },
    {
      key: 'invalid',
      label: '有问题',
      value: String(report?.invalid ?? 0),
      tone: (report?.invalid ?? 0) > 0 ? 'error' : 'neutral',
    },
    {
      key: 'items',
      label: '合计件数',
      value: String(report?.totalItems ?? 0),
      tone: 'neutral',
    },
  ]
}

/** 至少要有一行可发货才能执行；有问题的行会被跳过，不阻止执行。 */
export function shipCanExecute(report?: ShipImportReport | null): boolean {
  if (!report || report.total === 0) {
    return false
  }
  return (report.valid ?? 0) > 0
}

/** 行色调：可发货 / 状态问题（订单存在但状态不符）/ 数据问题（订单号填错或不存在）。 */
export function shipRowTone(row: { valid?: boolean; orderId?: number | null }): 'ok' | 'skip' | 'bad' {
  if (row.valid) {
    return 'ok'
  }
  return row.orderId == null ? 'bad' : 'skip'
}

/** 行结论文案：可发货时给「可发货」，否则原样给后端原因。 */
export function shipRowVerdict(row: { valid?: boolean; message?: string | null }): string {
  if (row.valid) {
    return '可发货'
  }
  return (row.message || '').trim() || '不可发货'
}

/** 件数展示：`3 件`；缺失给 `—`。 */
export function shipItemText(row: { itemCount?: number | null; shippedItemCount?: number | null }): string {
  if (row.itemCount == null && row.shippedItemCount == null) {
    return '—'
  }
  const total = row.itemCount ?? 0
  const shipped = row.shippedItemCount ?? 0
  if (shipped > 0) {
    return `${shipped}/${total} 件`
  }
  return `${total} 件`
}

/** 预览结论一句话。 */
export function shipPreviewSentence(report?: ShipImportReport | null): string {
  if (!report || report.total === 0) {
    return '文件里没有可发货的数据行'
  }
  if (report.valid === 0) {
    return `${report.total} 行都不满足发货条件，改好表格再上传`
  }
  if (report.invalid > 0) {
    return `${report.valid} 行可发货（共 ${report.totalItems} 件），另 ${report.invalid} 行会被跳过`
  }
  return `${report.total} 行全部可发货，共 ${report.totalItems} 件`
}

/** 执行按钮文案。 */
export function shipButtonText(report?: ShipImportReport | null): string {
  const count = report?.valid ?? 0
  return count > 0 ? `发货 ${count} 单` : '发货'
}

/** 执行结果的分项色调。 */
export function shipResultTone(result: ShipResult): ShipTone {
  if (result === 'SUCCESS') {
    return 'new'
  }
  return result === 'SKIPPED' ? 'warn' : 'error'
}

/** 执行结果的一行说明（入参放宽成可选字段：表格行是 DefaultRow，不保证带 result）。 */
export function shipResultMessage(
  item?: { result?: string | null; message?: string | null } | null,
): string {
  if (!item) {
    return '—'
  }
  return (item.message || '').trim() || item.result || '—'
}

/** 执行结果三分汇总。 */
export function shipResultCards(result?: ShipImportResult | null): ShipCard[] {
  return [
    { key: 'success', label: '已发货', value: String(result?.succeeded ?? 0), tone: 'new' },
    { key: 'skipped', label: '跳过', value: String(result?.skipped ?? 0), tone: 'warn' },
    { key: 'failed', label: '失败', value: String(result?.failed ?? 0), tone: 'error' },
  ]
}

/** 执行结论一句话（弹层标题下方）。 */
export function shipResultSentence(result?: ShipImportResult | null): string {
  if (!result) {
    return '发货完成'
  }
  const parts = [`${result.requested} 单中 ${result.succeeded} 单已发货`]
  if (result.skipped > 0) {
    parts.push(`${result.skipped} 单跳过`)
  }
  if (result.failed > 0) {
    parts.push(`${result.failed} 单失败`)
  }
  return parts.join('，')
}
