/**
 * 资金日记账与四来源收支（M73）的展示纯函数。
 *
 * <p>五条口径：
 * <ol>
 *   <li><b>期末必须等于当前余额</b>：{@link journalMismatchHint} 只在这条不变量被破坏时返回文案，
 *       页面据此提示「有款项未经账户归集」而不是默默显示两套数字；</li>
 *   <li><b>无发生额的日子不隐藏</b>：{@link dayTone} 把「全 0 日」标灰，保证区间不断档、能对日；</li>
 *   <li><b>金额带符号</b>：流水按方向加 `+` / `-`，避免「流入流出混在一列看不出正负」；</li>
 *   <li><b>科目是内置 7 类</b>：不做字典，{@link EXPENSE_CATEGORY_OPTIONS} 与后端同一套码；</li>
 *   <li><b>渠道一账户一绑</b>：{@link CHANNEL_OPTIONS} 是后端白名单的同一份拷贝，提交前本地先拦。</li>
 * </ol>
 */
import type { JournalDay, PaymentAccountFlow, PaymentAccountJournal } from '../api'
import { formatMoney } from './purchaseAmount'

/** 日记账区间档位（天）：默认 30（与后端 journal 缺省一致）。 */
export const JOURNAL_DAY_OPTIONS = [7, 30, 90]

export interface Option {
  value: number
  label: string
}

export function journalDaysLabel(days: number): string {
  if (days === 7) return '近 7 天'
  if (days === 90) return '近 90 天'
  return '近 30 天'
}

/** 区间天数 → 起止日期文案（闭区间；含今天那一格）。 */
export function journalRangeOf(days: number, today: string): { from: string; to: string } {
  const text = (today ?? '').trim()
  if (!text) return { from: '', to: '' }
  const parts = text.split('-').map((x) => Number(x))
  if (parts.length !== 3 || parts.some((x) => Number.isNaN(x))) return { from: text, to: text }
  const base = new Date(Date.UTC(parts[0], parts[1] - 1, parts[2]))
  const offset = days > 0 ? days - 1 : 0
  base.setUTCDate(base.getUTCDate() - offset)
  return { from: isoOf(base), to: text }
}

function isoOf(date: Date): string {
  const y = date.getUTCFullYear()
  const m = String(date.getUTCMonth() + 1).padStart(2, '0')
  const d = String(date.getUTCDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

/** 金额绝对值文案（`1,200.00`），空值 `—`。 */
export function formatAmount(value: number | null | undefined): string {
  return formatMoney(value)
}

/** 带符号金额：流入 `+`、流出 `-`、0 不带号。 */
export function formatSignedAmount(value: number | null | undefined): string {
  const n = value ?? 0
  if (n === 0) return formatMoney(0)
  return `${n > 0 ? '+' : '-'}${formatMoney(Math.abs(n))}`
}

export type AmountTone = 'in' | 'out' | 'zero'

/** 金额语气：正流入绿、负流出红、0 灰。 */
export function amountTone(value: number | null | undefined): AmountTone {
  const n = value ?? 0
  if (n > 0) return 'in'
  if (n < 0) return 'out'
  return 'zero'
}

/** 日记账一行是否有发生额（全 0 行标灰）。 */
export function dayTone(day: JournalDay | null | undefined): 'active' | 'idle' {
  if (!day) return 'idle'
  const inflow = day.inflow ?? 0
  const outflow = day.outflow ?? 0
  return inflow === 0 && outflow === 0 ? 'idle' : 'active'
}

/** 期末与当前余额是否一致（容忍 0.01 的分位误差）。 */
export function endBalanceMatches(
  endBalance: number | null | undefined,
  balance: number | null | undefined,
): boolean {
  const a = Math.round((endBalance ?? 0) * 100)
  const b = Math.round((balance ?? 0) * 100)
  return a === b
}

/**
 * 期末校验提示：一致返回空串；不一致说明「区间外还有未归户的款项」。
 *
 * <p>不变量 I1 的页面投影：日记账只能解释「归到本账户」的流水，
 * 全店口径里没归户的那部分不会出现在逐日累计里。
 */
export function journalMismatchHint(
  endBalance: number | null | undefined,
  balance: number | null | undefined,
): string {
  if (endBalanceMatches(endBalance, balance)) return ''
  const diff = Math.round(((balance ?? 0) - (endBalance ?? 0)) * 100) / 100
  return `日记账期末与账户当前余额差 ${formatMoney(diff)}：区间外还有未归户的款项，`
    + '或期初日期晚于首笔流水，请核对账户绑定与期初设置'
}

/** 逐日行的流向文案（一行两条腿时用 `流入 + 流出` 拼）。 */
export function dayFlowText(day: JournalDay | null | undefined): string {
  if (!day) return '—'
  const inflow = day.inflow ?? 0
  const outflow = day.outflow ?? 0
  if (inflow === 0 && outflow === 0) return '无发生额'
  const parts: string[] = []
  if (inflow !== 0) parts.push(`流入 ${formatMoney(inflow)}`)
  if (outflow !== 0) parts.push(`流出 ${formatMoney(outflow)}`)
  return parts.join(' · ')
}

/** 前端自算区间合计（与后端 inflowTotal / outflowTotal 对账用）。 */
export function journalTotalsOf(rows: JournalDay[] | null | undefined): {
  inflowTotal: number
  outflowTotal: number
  netChange: number
} {
  let inflowTotal = 0
  let outflowTotal = 0
  for (const day of rows ?? []) {
    inflowTotal += day.inflow ?? 0
    outflowTotal += day.outflow ?? 0
  }
  inflowTotal = Math.round(inflowTotal * 100) / 100
  outflowTotal = Math.round(outflowTotal * 100) / 100
  return {
    inflowTotal,
    outflowTotal,
    netChange: Math.round((inflowTotal - outflowTotal) * 100) / 100,
  }
}

/**
 * 日记账结构体检：逐日 closing 必须等于「前一日 closing + 当日流入 − 当日流出」，
 * 且首日 opening 必须等于区间期初。返回问题列表（空 = 通过）。
 */
export function journalIssues(journal: PaymentAccountJournal | null | undefined): string[] {
  if (!journal) return []
  const issues: string[] = []
  const rows = journal.rows ?? []
  if (rows.length === 0) return issues
  let previous = Math.round((journal.openingBalance ?? 0) * 100)
  // 已结账区间的末日之后，日初以快照期末为准（M75）；此时「日初 = 上一日末」不再成立
  let anchor: number | null = null
  for (const day of rows) {
    const opening = Math.round((day.opening ?? 0) * 100)
    const inflow = Math.round((day.inflow ?? 0) * 100)
    const outflow = Math.round((day.outflow ?? 0) * 100)
    const closing = Math.round((day.closing ?? 0) * 100)
    if (anchor !== null) {
      if (opening !== anchor) {
        issues.push(`${day.day} 日初应从快照期末 ${formatMoney(anchor / 100)} 起算，实际 ${formatMoney(opening / 100)}`)
      }
    } else if (opening !== previous) {
      issues.push(`${day.day} 日初 ${formatMoney(opening / 100)} 与上一日末 ${formatMoney(previous / 100)} 不等`)
    }
    if (closing !== opening + inflow - outflow) {
      issues.push(`${day.day} 日末不等于「日初 + 流入 − 流出」`)
    }
    previous = closing
    anchor = day.snapshotClosing === null || day.snapshotClosing === undefined
      ? null
      : Math.round(day.snapshotClosing * 100)
  }
  if (previous !== Math.round((journal.endBalance ?? 0) * 100)) {
    issues.push('末日累计与区间期末不等')
  }
  return issues
}

/** 流水来源标签色：回款绿、退回蓝、付款橙、费用与撤销灰。 */
export function flowSourceTagType(
  source: number | null | undefined,
): 'success' | 'warning' | 'info' | 'primary' {
  if (source === 1) return 'success'
  if (source === 7) return 'primary'
  if (source === 3) return 'info'
  return 'warning'
}

/** 流水摘要：单号 + 关联方（费用行没有单号时退化到科目文案）。 */
export function flowSummaryText(flow: PaymentAccountFlow | null | undefined): string {
  if (!flow) return '—'
  const no = (flow.refNo ?? '').trim()
  const party = (flow.partyName ?? '').trim()
  if (no && party) return `${no} · ${party}`
  return no || party || '—'
}

/** 流水金额：按方向带正负号（回款 +，付款/费用 −）。 */
export function flowAmountOf(flow: PaymentAccountFlow | null | undefined): number {
  if (!flow) return 0
  const amount = Math.abs(flow.amount ?? 0)
  return flow.direction === 2 ? -amount : amount
}

/** 流水时间：优先 occurredAt，退化到 M72 的 paidAt，只到分钟。 */
export function flowTimeText(flow: PaymentAccountFlow | null | undefined): string {
  const text = ((flow?.occurredAt ?? flow?.paidAt) ?? '').trim()
  if (!text) return '—'
  return text.length >= 16 ? text.slice(0, 16).replace('T', ' ') : text
}

/** 流水分类文案：付款方式 / 费用科目 / 回款渠道，空值 `—`。 */
export function flowMethodText(flow: PaymentAccountFlow | null | undefined): string {
  if (!flow) return '—'
  const label = (flow.methodLabel ?? '').trim()
  return label || '—'
}

// ---------- 费用科目 ----------

export const EXPENSE_CATEGORY_RENT = 1
export const EXPENSE_CATEGORY_UTILITY = 2
export const EXPENSE_CATEGORY_SALARY = 3
export const EXPENSE_CATEGORY_LOGISTICS = 4
export const EXPENSE_CATEGORY_OFFICE = 5
export const EXPENSE_CATEGORY_MARKETING = 6
export const EXPENSE_CATEGORY_OTHER = 9

/** 内置 7 类科目（与后端 Expense.categoryLabelOf 同码，不做字典）。 */
export const EXPENSE_CATEGORY_OPTIONS: Option[] = [
  { value: EXPENSE_CATEGORY_RENT, label: '房租' },
  { value: EXPENSE_CATEGORY_UTILITY, label: '水电' },
  { value: EXPENSE_CATEGORY_SALARY, label: '工资' },
  { value: EXPENSE_CATEGORY_LOGISTICS, label: '物流' },
  { value: EXPENSE_CATEGORY_OFFICE, label: '办公' },
  { value: EXPENSE_CATEGORY_MARKETING, label: '营销' },
  { value: EXPENSE_CATEGORY_OTHER, label: '其他' },
]

export function expenseCategoryLabel(category: number | null | undefined): string {
  return EXPENSE_CATEGORY_OPTIONS.find((x) => x.value === category)?.label ?? '其他'
}

export const EXPENSE_STATUS_ACTIVE = 0
export const EXPENSE_STATUS_VOIDED = 1

/** 费用状态标签色：已撤销灰、有效绿。 */
export function expenseStatusTagType(status: number | null | undefined): 'success' | 'info' {
  return status === EXPENSE_STATUS_VOIDED ? 'info' : 'success'
}

/**
 * 金额录入校验：返回错误文案，合法返回 null。
 *
 * <p>「两位小数」是硬边界——后端会直接拒绝超过两位的输入而不四舍五入，
 * 所以这里也不做取整，避免「页面显示 12.34 实际提交 12.345 被拒」。
 */
export function validateExpenseAmount(input: string | null | undefined): string | null {
  const text = (input ?? '').trim()
  if (!text) return '请填写支出金额'
  if (!/^\d+(\.\d{1,2})?$/.test(text)) return '金额只能是数字，最多两位小数'
  const value = Number(text)
  if (!Number.isFinite(value)) return '金额格式不正确'
  if (value <= 0) return '支出金额必须大于 0'
  if (value > 999999999999.99) return '支出金额超出上限'
  return null
}

/** 金额归一：合法才算数，非法返回 null。 */
export function normalizeExpenseAmount(input: string | null | undefined): number | null {
  if (validateExpenseAmount(input) !== null) return null
  return Math.round(Number((input ?? '').trim()) * 100) / 100
}

/** 费用日期提示：不得晚于今天（后端同一口径）。 */
export function expenseDateHint(expenseDate: string | null | undefined, today: string): string {
  const text = (expenseDate ?? '').trim()
  if (!text) return '请选择费用发生日期'
  if (today && text > today) return '费用日期不得晚于今天'
  return ''
}

// ---------- 收款渠道 ----------

export const CHANNEL_MOCK = 'mock'
export const CHANNEL_WECHAT = 'wechat'
export const CHANNEL_ALIPAY = 'alipay'

/** 渠道白名单（后端 PaymentAccountService.CHANNELS 同一份）。 */
export const CHANNEL_OPTIONS: { value: string; label: string }[] = [
  { value: CHANNEL_MOCK, label: '模拟支付' },
  { value: CHANNEL_WECHAT, label: '微信支付' },
  { value: CHANNEL_ALIPAY, label: '支付宝' },
]

/** 渠道文案：空 = 不接收回款（显示 `—`）。 */
export function channelLabelOf(channelCode: string | null | undefined): string {
  const text = (channelCode ?? '').trim().toLowerCase()
  if (!text) return '—'
  return CHANNEL_OPTIONS.find((x) => x.value === text)?.label ?? text
}

/** 渠道录入归一：去空白、转小写；空串返回 null（= 解绑）。 */
export function normalizeChannel(input: string | null | undefined): string | null {
  const text = (input ?? '').trim().toLowerCase()
  return text ? text : null
}

/** 渠道本地校验：返回错误文案，合法（含留空）返回 null。 */
export function validateChannel(input: string | null | undefined): string | null {
  const channel = normalizeChannel(input)
  if (channel === null) return null
  return CHANNEL_OPTIONS.some((x) => x.value === channel)
    ? null
    : '收款渠道只能是模拟支付 / 微信支付 / 支付宝'
}

/** 未归户回款：全店已收 − 账户已收（负数按 0）。 */
export function unassignedReceivedGap(
  shopReceived: number | null | undefined,
  accountReceived: number | null | undefined,
): number {
  const gap = Math.round(((shopReceived ?? 0) - (accountReceived ?? 0)) * 100) / 100
  return gap < 0 ? 0 : gap
}

/** 未归户回款提示：有差额才提示。 */
export function unassignedReceivedHint(gap: number): string {
  return gap > 0
    ? `另有 ${formatMoney(gap)} 回款未归到任何账户（渠道没绑账户），不计入账户余额`
    : ''
}
