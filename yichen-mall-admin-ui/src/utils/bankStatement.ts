/**
 * 银行对账单与余额调节（M76）的展示纯函数。
 *
 * <p>六条口径：
 * <ol>
 *   <li><b>差额只认一个算式</b>：`variance` 由后端 `BankReconcile` 算出，这里只负责排版，
 *       0 显示「已平」，非 0 显示带符号金额，缺银行期末余额显示 `—`（不是 0，不能假装平了）；</li>
 *   <li><b>定稿前置先说清</b>：{@link settleBlockedReason} 把「缺余额 / 差额未平 / 已定稿」三种拦因
 *       一次说完，页面据此禁用按钮，不让用户点了才吃报错；</li>
 *   <li><b>勾对单元格一句话</b>：{@link matchCellText} 统一成「来源 单号 · 自动/手工」，
 *       未勾返回空串，表格里换成「待勾」按钮；</li>
 *   <li><b>自动勾对的四数守恒</b>：{@link autoMatchText} 直接复用后端 `AutoMatchResult` 四数，
 *       不在前端重算，避免「剩余」与列表「已勾 N/M」两套口径；</li>
 *   <li><b>删除两条前置</b>：已定稿或有勾对都不能删，{@link deleteBlockedReason} 与后端同文案；</li>
 *   <li><b>预览只复述后端</b>：{@link previewSummary} 只说行数 / 区间 / 期末余额，不做二次校验。</li>
 * </ol>
 */
import type {
  BankAutoMatchResult,
  BankStatementBatch,
  BankStatementLine,
  BankStatementPreview,
  BankStatementRow,
  BankStatementFlow,
  BankReconcileView,
} from '../api'
import { varianceText } from './accountClose'
import { formatMoney } from './purchaseAmount'

export const BANK_STATUS_OPEN = 1
export const BANK_STATUS_SETTLED = 2
export const BANK_MATCH_AUTO = 1
export const BANK_MATCH_MANUAL = 2
export const BANK_DIRECTION_IN = 1
export const BANK_DIRECTION_OUT = 2

/** 批次状态标签色：对账中黄、已定稿绿（定稿是「认了」，不是异常）。 */
export function bankStatusTagType(status: number | null | undefined): 'warning' | 'success' {
  return status === BANK_STATUS_SETTLED ? 'success' : 'warning'
}

/** 差额文案：`—`（缺银行期末）/`已平`/`+180.00`。 */
export function bankVarianceText(variance: number | null | undefined): string {
  if (variance === null || variance === undefined) return '—'
  return Math.round(variance * 100) === 0 ? '已平' : varianceText(variance)
}

/** 差额语气：0 绿、非 0 红、null 灰。银行侧的差额是真差错，没有「可以接受的黄」。 */
export function bankVarianceTone(variance: number | null | undefined): 'zero' | 'minus' | 'none' {
  if (variance === null || variance === undefined) return 'none'
  return Math.round(variance * 100) === 0 ? 'zero' : 'minus'
}

/** 收 / 支语气：收入绿、支出红。 */
export function directionTone(direction: number | null | undefined): 'in' | 'out' {
  return direction === BANK_DIRECTION_IN ? 'in' : 'out'
}

/** 勾对单元格：空串 = 待勾；否则「采购付款 PM20261205000001 · 自动」。 */
export function matchCellText(line: BankStatementLine | null | undefined): string {
  if (!line || line.matchSource === null || line.matchSource === undefined) return ''
  const source = line.matchSourceLabel || `来源 ${line.matchSource}`
  const ref = line.matchRefNo || '—'
  const way = line.matchTypeLabel || '—'
  return `${source} ${ref} · ${way}`
}

/** 勾对候选下拉的一行文案：`采购付款 PM01 · 2026-12-05 · 300.00`。 */
export function flowOptionLabel(flow: BankStatementFlow | null | undefined): string {
  if (!flow) return ''
  const day = flow.occurredOn || '—'
  return `${flow.sourceLabel} ${flow.refNo} · ${day} · ${formatMoney(flow.amount)}`
}

/** 自动勾对结果：四数守恒一句话。 */
export function autoMatchText(result: BankAutoMatchResult | null | undefined): string {
  if (!result) return ''
  return `自动勾上 ${result.matched} 行，${result.ambiguous} 行有多笔候选待手工，`
    + `${result.noCandidate} 行没有候选，勾完后仍剩 ${result.remain} 行`
}

/** 定稿拦因：空串表示可以定稿（按钮可用）。 */
export function settleBlockedReason(
  batch: BankStatementBatch | BankStatementRow | null | undefined,
  reconcile: BankReconcileView | null | undefined,
): string {
  if (!batch) return '批次不存在'
  if (batch.status === BANK_STATUS_SETTLED) return '已定稿'
  if (!reconcile) return '调节表还没算出来'
  if (reconcile.statementBalance === null || reconcile.statementBalance === undefined) {
    return '缺少银行期末余额，无法出具调节表'
  }
  if (Math.round((reconcile.variance ?? 0) * 100) !== 0) {
    return `本期仍有差额 ${varianceText(reconcile.variance)}，请先勾平再定稿`
  }
  return ''
}

/** 删除拦因：空串表示可以删。 */
export function deleteBlockedReason(
  batch: { status: number } | null | undefined,
  matchedCount: number | null | undefined,
): string {
  if (!batch) return '批次不存在'
  if (batch.status === BANK_STATUS_SETTLED) return '已定稿批次不能删除，请先取消定稿'
  if ((matchedCount ?? 0) > 0) return '批次已有勾对，请先取消勾对再删除批次'
  return ''
}

/** 待勾行数文案：`12 行待勾` / `全部勾平`。 */
export function pendingLinesText(pending: number | null | undefined): string {
  const count = Math.max(0, Math.round(pending ?? 0))
  return count === 0 ? '全部勾平' : `${count} 行待勾`
}

/** 预览摘要：`12 行 · 2026-12-01 → 2026-12-28 · 银行期末 44,500.00`。 */
export function previewSummary(preview: BankStatementPreview | null | undefined): string {
  if (!preview) return ''
  const from = preview.periodFrom || '—'
  const to = preview.periodTo || '—'
  const balance = preview.statementBalance === null || preview.statementBalance === undefined
    ? '银行期末未填'
    : `银行期末 ${formatMoney(preview.statementBalance)}`
  return `${preview.lineCount} 行 · ${from} → ${to} · ${balance}`
}

/** 已勾进度：`10 / 12 已勾`。 */
export function matchedProgressText(
  matched: number | null | undefined,
  total: number | null | undefined,
): string {
  const done = Math.max(0, Math.round(matched ?? 0))
  const all = Math.max(0, Math.round(total ?? 0))
  return `${done} / ${all} 已勾`
}
