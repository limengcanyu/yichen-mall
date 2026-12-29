import type { CashTransferRow, CashTransferTotals } from '../api'
import { formatSignedAmount, journalRangeOf } from './cashJournal'
import { formatBalance } from './paymentAccount'
import { formatMoney } from './purchaseAmount'

/**
 * 账户间转账（M74）的纯函数：金额 / 日期 / 同账户校验、余额预览、合计恒等式与文案。
 *
 * <p>这里只做「页面口径」——真正的判定在后端 `CashTransferService`，两边文案刻意保持一致，
 * 避免「前端过了后端拒」的落差。金额上限按转账口径（99999999.99），与费用单（12 位）不同。
 */

export const TRANSFER_STATUS_ACTIVE = 0
export const TRANSFER_STATUS_VOIDED = 1

/** 转账金额上限（后端 MAX_AMOUNT 同一口径，比费用单小两个数量级）。 */
export const TRANSFER_MAX_AMOUNT = 99999999.99

/** 转账状态标签色：已撤销灰、有效绿。 */
export function transferStatusTagType(status: number | null | undefined): 'success' | 'info' {
  return status === TRANSFER_STATUS_VOIDED ? 'info' : 'success'
}

/**
 * 转账金额校验：返回错误文案，合法返回 null。
 *
 * <p>两位小数是硬边界：超过两位后端直接拒绝而不四舍五入，这里同样不取整。
 */
export function validateTransferAmount(input: string | null | undefined): string | null {
  const text = (input ?? '').trim()
  if (!text) return '请填写转账金额'
  if (!/^\d+(\.\d{1,2})?$/.test(text)) return '转账金额最多两位小数'
  const value = Number(text)
  if (!Number.isFinite(value)) return '转账金额格式不正确'
  if (value <= 0) return '转账金额必须大于 0'
  if (value > TRANSFER_MAX_AMOUNT) return '转账金额不能大于 99999999.99'
  return null
}

/** 金额归一：合法才算数，非法返回 null。 */
export function normalizeTransferAmount(input: string | null | undefined): number | null {
  if (validateTransferAmount(input) !== null) return null
  return Math.round(Number((input ?? '').trim()) * 100) / 100
}

/** 转账日期校验：必填且不得晚于今天（后端同一口径）。 */
export function transferDateHint(transferDate: string | null | undefined, today: string): string {
  const text = (transferDate ?? '').trim()
  if (!text) return '请选择转账日期'
  if (today && text > today) return '转账日期不能晚于今天'
  return ''
}

/** 转出与转入不能是同一个账户；选不全或相同都返回错误文案。 */
export function transferAccountError(
  fromAccountId: number | null | undefined,
  toAccountId: number | null | undefined,
): string | null {
  if (!fromAccountId) return '请选择转出账户'
  if (!toAccountId) return '请选择转入账户'
  if (fromAccountId === toAccountId) return '转出账户与转入账户不能相同'
  return null
}

/** 转账方向文案：`微信零钱 → 招商银行基本户`（账户名是快照）。 */
export function transferPairText(row: CashTransferRow | null | undefined): string {
  if (!row) return '—'
  const from = (row.fromAccountName ?? '').trim() || '（账户已删）'
  const to = (row.toAccountName ?? '').trim() || '（账户已删）'
  return `${from} → ${to}`
}

/** 搬钱之后的账户余额：转出方减、转入方加（负数保留，提示用）。 */
export function balanceAfterTransfer(
  balance: number | null | undefined,
  amount: number | null | undefined,
  direction: 'out' | 'in',
): number {
  const base = Math.round((balance ?? 0) * 100)
  const delta = Math.round((amount ?? 0) * 100) * (direction === 'in' ? 1 : -1)
  return (base + delta) / 100
}

/**
 * 余额充足性提示：后端**不拦**余额不足（同 M72/M73），但页面要提前说清楚。
 * 返回空串表示够；返回文案表示搬完会变负。
 */
export function transferBalanceHint(
  fromBalance: number | null | undefined,
  amount: number | null | undefined,
): string {
  if (fromBalance === null || fromBalance === undefined) return ''
  const value = amount ?? 0
  if (value <= 0) return ''
  const after = balanceAfterTransfer(fromBalance, value, 'out')
  if (after >= 0) return ''
  return `转出后账户余额将变为 ${formatBalance(after)}（系统不拦余额不足，请自行确认）`
}

/**
 * 合计恒等式：区间转入 = 区间转出（搬钱不改变全店金额）。
 * 返回空串表示两侧相等；不等返回差异文案（真实数据里不该出现）。
 */
export function transferSidesMismatch(totals: CashTransferTotals | null | undefined): string {
  if (!totals) return ''
  const diff = Math.round(((totals.turnedIn ?? 0) - (totals.turnedOut ?? 0)) * 100) / 100
  if (diff === 0) return ''
  return `区间转入与转出相差 ${formatSignedAmount(diff)}：转账单只应双边等额记账`
}

/** 区间合计文案：`转入 = 转出 = 35,000.00 · 3 笔`。 */
export function transferTotalsText(totals: CashTransferTotals | null | undefined): string {
  if (!totals) return '—'
  return `转入 = 转出 = ${formatMoney(totals.turnedOut ?? 0)} · ${totals.transferCount ?? 0} 笔`
}

/** 默认查询区间：近 30 天（复用日记账的区间算法）。 */
export function transferDefaultRange(today: string): { from: string; to: string } {
  return journalRangeOf(30, today)
}

/** 行备注：已撤销优先展示撤销原因（对账最需要看的字段）。 */
export function transferRemarkText(row: CashTransferRow | null | undefined): string {
  if (!row) return '—'
  if (row.status === TRANSFER_STATUS_VOIDED) {
    return (row.voidReason ?? '').trim() || '已撤销'
  }
  return (row.remark ?? '').trim() || '—'
}
