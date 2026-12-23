/**
 * 商品导入报告（预览 + 执行结果）的展示口径（M44）。
 *
 * 后端 `ImportReport` 只给事实（计数 + 逐行错误/警告），文案与「能不能确认导入」由这里决定：
 * 有任一错误就不能导入——预览的 errors 非空即等于 invalid > 0，用 errors 长度兜底更稳。
 */

/** 单条问题：行号从 1 起（与 CSV 文件行号对齐，表头是第 1 行）。 */
export interface ImportIssue {
  line: number
  field?: string | null
  message: string
}

/** `POST /admin/spus/import/preview` 的返回体。 */
export interface ImportReport {
  total: number
  valid: number
  invalid: number
  willCreateSpus: number
  willUpdateSpus: number
  willCreateSkus: number
  willUpdateSkus: number
  errors: ImportIssue[]
  warnings: ImportIssue[]
}

/** `POST /admin/spus/import` 的返回体。 */
export interface ImportResult {
  createdSpus: number
  updatedSpus: number
  createdSkus: number
  updatedSkus: number
  skippedStockCells: number
}

export type CardTone = 'new' | 'update' | 'warn' | 'error' | 'neutral'

export interface SummaryCard {
  key: string
  label: string
  value: number
  tone: CardTone
}

/** 预览的 4 张计数卡（顺序固定：商品新建/更新、规格新建/更新）。 */
export function previewCards(report?: ImportReport | null): SummaryCard[] {
  return [
    { key: 'spuNew', label: '新建商品', value: report?.willCreateSpus ?? 0, tone: 'new' },
    { key: 'spuUpdate', label: '更新商品', value: report?.willUpdateSpus ?? 0, tone: 'update' },
    { key: 'skuNew', label: '新建规格', value: report?.willCreateSkus ?? 0, tone: 'new' },
    { key: 'skuUpdate', label: '更新规格', value: report?.willUpdateSkus ?? 0, tone: 'update' },
  ]
}

/** 执行结果的 4 张计数卡（与预览卡同位，方便前后对照）。 */
export function resultCards(result?: ImportResult | null): SummaryCard[] {
  return [
    { key: 'spuCreated', label: '已新建商品', value: result?.createdSpus ?? 0, tone: 'new' },
    { key: 'spuUpdated', label: '已更新商品', value: result?.updatedSpus ?? 0, tone: 'update' },
    { key: 'skuCreated', label: '已新建规格', value: result?.createdSkus ?? 0, tone: 'new' },
    { key: 'skuUpdated', label: '已更新规格', value: result?.updatedSkus ?? 0, tone: 'update' },
  ]
}

/** 有错误就不能点「确认导入」。 */
export function hasBlockingError(report?: ImportReport | null): boolean {
  if (!report) {
    return true
  }
  return report.invalid > 0 || report.errors.length > 0
}

/** 错误/警告按行号升序聚合，表格一行展示该行全部问题。 */
export function issuesByLine(issues: ImportIssue[] = []): { line: number; items: ImportIssue[] }[] {
  const map = new Map<number, ImportIssue[]>()
  for (const issue of issues) {
    const list = map.get(issue.line) || []
    list.push(issue)
    map.set(issue.line, list)
  }
  return [...map.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([line, items]) => ({ line, items }))
}

/** 行内问题的合并文案：`price：价格必须大于 0；skuName：必填`。 */
export function issueText(items: ImportIssue[] = []): string {
  return items
    .map(item => (item.field ? `${item.field}：${item.message}` : item.message))
    .join('；')
}

/** 预览结论一句话，放在预览卡下方做「将发生什么」的说明。 */
export function previewSentence(report?: ImportReport | null): string {
  if (!report || report.total === 0) {
    return '文件里没有可导入的数据行'
  }
  if (hasBlockingError(report)) {
    return `${report.total} 行中 ${report.invalid} 行有问题，修好后再导入`
  }
  return `${report.total} 行全部通过校验，确认后立即写入`
}

/** 执行结论一句话。 */
export function resultSentence(result?: ImportResult | null): string {
  if (!result) {
    return '导入完成'
  }
  const parts = [
    result.createdSpus ? `新建 ${result.createdSpus} 个商品` : '',
    result.updatedSpus ? `更新 ${result.updatedSpus} 个商品` : '',
    result.createdSkus ? `新建 ${result.createdSkus} 个规格` : '',
    result.updatedSkus ? `更新 ${result.updatedSkus} 个规格` : '',
  ].filter(Boolean)
  const skipped = result.skippedStockCells ? `，忽略 ${result.skippedStockCells} 处库存列` : ''
  return parts.length ? `导入完成：${parts.join('、')}${skipped}` : '导入完成，没有数据变化'
}
