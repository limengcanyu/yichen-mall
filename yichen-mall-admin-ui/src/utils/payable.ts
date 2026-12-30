/**
 * 应付账期与付款登记（M71）的展示纯函数：状态标签、账龄五桶、到期/逾期文案、
 * 付款进度、登记付款的金额预检。
 *
 * <p>四条约定：
 * <ol>
 *   <li><b>空 ≠ 0</b>（M61/M68/M69 结论沿用）：{@code payableAmount / paidAmount / unpaidAmount /
 *       overdueAmount / unitPrice / lineAmount} 为 null 一律 {@code —}，走 {@link formatMoney}；
 *       绝不能用 {@code money.ts} 的 {@code formatAmount}，它把 null 渲染成 {@code 0.00}，
 *       会让「缺价待补」的单看起来像「应付 0 元」。</li>
 *   <li><b>金额待补（status 4）不能付款</b>：{@link canPayOf} 是页面与抽屉唯一的可付款判据，
 *       不要在模板里另写 {@code status !== 4}。</li>
 *   <li><b>到期当天不算逾期</b>：逾期与否只认后端给的 {@code overdue} 布尔，
 *       页面不自己比较日期（否则时区/当天边界会与后端不一致）。</li>
 *   <li><b>账龄五桶之和恒等于未付合计</b>：构成条宽度按金额占比算，
 *       后端保证 {@code notDue + d0to30 + d31to60 + d61to90 + d90plus = unpaidAmount}。</li>
 * </ol>
 */
import type { PayableAging, PayableRow } from '../api'
import { formatMoney } from './purchaseAmount'

/** 区间只有三档（与后端 PayableService.DAYS 同序）。 */
export const PAYABLE_DAY_OPTIONS = [30, 90, 180]

/** 应付状态（4 故意不连续：3 是历史退款单用过的值，本域不占）。 */
export const STATUS_UNPAID = 0
export const STATUS_PARTIAL = 1
export const STATUS_PAID = 2
export const STATUS_PENDING_COST = 4

export interface StatusOption {
  value: number | null
  label: string
}

/** 列表状态筛选：null = 全部。 */
export const PAYABLE_STATUS_OPTIONS: StatusOption[] = [
  { value: null, label: '全部' },
  { value: STATUS_UNPAID, label: '未付' },
  { value: STATUS_PARTIAL, label: '部分已付' },
  { value: STATUS_PAID, label: '已付清' },
  { value: STATUS_PENDING_COST, label: '金额待补' },
]

/** 列表状态的「全部」占位值：el-radio-button 不吃 null，页面用 -1 代表不限。 */
export const ALL_STATUS = -1

/** 状态筛选参数：-1 表示不限，不往接口传。 */
export function statusParamOf(value: number): number | undefined {
  return value === ALL_STATUS ? undefined : value
}

/** 付款方式：与后端 PayableViews.methodLabelOf 一一对应。 */
export const PAYMENT_METHOD_OPTIONS = [
  { value: 1, label: '银行转账' },
  { value: 2, label: '现金' },
  { value: 3, label: '其它' },
]

/** 「未指定供应商」在接口里的参数值（0 非合法供应商 ID）。 */
export const UNSPECIFIED_ID = 0

export function daysTextOf(days: number): string {
  return `近 ${days} 天`
}

/** 供应商筛选参数：null 与 0 都归「未指定」，不传表示不限。 */
export function supplierParamOf(supplierId: number | null | undefined): number | undefined {
  if (supplierId === null || supplierId === undefined) {
    return undefined
  }
  return supplierId
}

export function statusTextOf(status: number | null | undefined): string {
  if (status === STATUS_UNPAID) {
    return '未付'
  }
  if (status === STATUS_PARTIAL) {
    return '部分已付'
  }
  if (status === STATUS_PAID) {
    return '已付清'
  }
  if (status === STATUS_PENDING_COST) {
    return '金额待补'
  }
  return '未知'
}

/** 状态配色：未付红、部分已付黄、已付清绿、金额待补灰。 */
export function statusTagTypeOf(
  status: number | null | undefined,
): 'danger' | 'warning' | 'success' | 'info' {
  if (status === STATUS_UNPAID) {
    return 'danger'
  }
  if (status === STATUS_PARTIAL) {
    return 'warning'
  }
  if (status === STATUS_PAID) {
    return 'success'
  }
  return 'info'
}

export function paymentStatusTextOf(status: number | null | undefined): string {
  return status === 1 ? '已撤销' : '有效'
}

export function paymentStatusTagTypeOf(status: number | null | undefined): 'success' | 'info' {
  return status === 1 ? 'info' : 'success'
}

/** 金额：缺价走 `—`，必须用 purchaseAmount 的 formatMoney（见文件头第 1 条）。 */
export function amountText(value: number | null | undefined): string {
  return formatMoney(value)
}

/** 金额 + 前导 ¥；null 只给 `—`（不写成「¥—」）。 */
export function moneyText(value: number | null | undefined): string {
  const text = formatMoney(value)
  return text === '—' ? text : `¥${text}`
}

/** 时间展示：去掉秒（接口给 `2026-12-20T10:12:00`）。空值走 `—`。 */
export function dateTimeText(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  return value.replace('T', ' ').slice(0, 16)
}

/** 日期展示：只取日（到期日 `2027-01-19` 已是纯日期，到货时间取前 10 位）。 */
export function dateText(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  return value.slice(0, 10)
}

/** 账期文案：0 天特别写「现结」，避免看成「没设置」。 */
export function paymentDaysTextOf(days: number | null | undefined): string {
  if (days === null || days === undefined) {
    return '—'
  }
  return days === 0 ? '现结' : `${days} 天`
}

/** 到期日文案：`2027-01-19 · 30 天`。 */
export function dueTextOf(
  row: Pick<PayableRow, 'dueDate' | 'paymentDays'> | null | undefined,
): string {
  if (!row) {
    return '—'
  }
  return `${row.dueDate} · ${paymentDaysTextOf(row.paymentDays)}`
}

/** 逾期文案：只认后端 `overdue` 布尔；未逾期走 `—`。 */
export function overdueTextOf(
  row: Pick<PayableRow, 'overdue' | 'overdueDays'> | null | undefined,
): string {
  if (!row || !row.overdue) {
    return '—'
  }
  return `逾期 ${row.overdueDays ?? 0} 天`
}

/** 天数的颜色档：0 未逾期、1 逾期 1~30、2 逾期 31~60、3 逾期 61~90、4 逾期 90+。 */
export function agingBucketOf(
  row: Pick<PayableRow, 'overdue' | 'overdueDays'> | null | undefined,
): number {
  if (!row || !row.overdue) {
    return 0
  }
  const days = row.overdueDays ?? 0
  if (days <= 30) {
    return 1
  }
  if (days <= 60) {
    return 2
  }
  if (days <= 90) {
    return 3
  }
  return 4
}

/** 付款进度（0~100）：应付为 null 或 0 时给 0，不画假进度。 */
export function payProgressOf(
  row: Pick<PayableRow, 'payableAmount' | 'paidAmount'> | null | undefined,
): number {
  if (!row || row.payableAmount === null || row.payableAmount <= 0) {
    return 0
  }
  const paid = row.paidAmount ?? 0
  return Math.min(100, Math.max(0, Math.round((paid / row.payableAmount) * 100)))
}

/** 能不能付款：唯一判据——金额齐全且有未付余额。 */
export function canPayOf(row: PayableRow | null | undefined): boolean {
  if (!row) {
    return false
  }
  if (row.status === STATUS_PENDING_COST) {
    return false
  }
  return (row.unpaidAmount ?? 0) > 0
}

/** 不能付款的原因（页面提示用）；可付款返回 null。 */
export function payBlockReasonOf(row: PayableRow | null | undefined): string | null {
  if (!row) {
    return null
  }
  if (row.status === STATUS_PENDING_COST) {
    return row.missingCostRows > 0
      ? `有 ${row.missingCostRows} 行入库缺成本价，先补成本价`
      : '有入库行缺成本价，先补成本价'
  }
  if ((row.unpaidAmount ?? 0) <= 0) {
    return '已付清'
  }
  return null
}

export interface AgingSegment {
  key: keyof PayableAging
  label: string
  amount: number
  /** 宽度百分比（按未付合计占比，五段之和 ≈ 100） */
  width: number
  text: string
  /** 逾期程度（用于配色）：notDue 中性，往后越深 */
  tone: 0 | 1 | 2 | 3 | 4
}

const AGING_META: { key: keyof PayableAging; label: string; tone: 0 | 1 | 2 | 3 | 4 }[] = [
  { key: 'notDue', label: '未到期', tone: 0 },
  { key: 'd0to30', label: '逾期 1~30 天', tone: 1 },
  { key: 'd31to60', label: '逾期 31~60 天', tone: 2 },
  { key: 'd61to90', label: '逾期 61~90 天', tone: 3 },
  { key: 'd90plus', label: '逾期 90 天以上', tone: 4 },
]

/** 账龄五桶的构成条：按金额占比算宽度，全 0 时五段宽度都是 0。 */
export function agingSegmentsOf(aging: PayableAging | null | undefined): AgingSegment[] {
  const total = sumAgingOf(aging)
  return AGING_META.map(meta => {
    const amount = aging?.[meta.key] ?? 0
    return {
      key: meta.key,
      label: meta.label,
      amount,
      width: total <= 0 ? 0 : Math.round((amount / total) * 10000) / 100,
      text: moneyText(amount),
      tone: meta.tone,
    }
  })
}

/** 账龄五桶合计（恒等于未付合计，页面拿它和 KPI 对账）。 */
export function sumAgingOf(aging: PayableAging | null | undefined): number {
  if (!aging) {
    return 0
  }
  return (
    (aging.notDue ?? 0) +
    (aging.d0to30 ?? 0) +
    (aging.d31to60 ?? 0) +
    (aging.d61to90 ?? 0) +
    (aging.d90plus ?? 0)
  )
}

/** 逾期金额（不含未到期）：用于账龄块的副标题。 */
export function overdueAgingOf(aging: PayableAging | null | undefined): number {
  if (!aging) {
    return 0
  }
  return (aging.d0to30 ?? 0) + (aging.d31to60 ?? 0) + (aging.d61to90 ?? 0) + (aging.d90plus ?? 0)
}

/** 逾期单数占窗口应付单数的比例文案。 */
export function overdueRatioTextOf(overdueCount: number, receiptCount: number): string {
  if (!receiptCount) {
    return '—'
  }
  return `${Math.round((overdueCount / receiptCount) * 10000) / 100}%`
}

export interface PayItemDraft {
  receiptId: number
  receiptNo: string
  /** 应付金额（可能为 null） */
  payableAmount: number | null
  /** 已付 */
  paidAmount: number | null
  /** 未付（可付上限） */
  unpaidAmount: number | null
  /** 本次要付的金额（用户输入） */
  amount: number | null
  /** 已开票金额（不含税，M79）；null 表示金额待补 */
  invoicedAmount?: number | null
  /** 见票付款时的可付上限 = min(应付, 已开票) − 已付；开关关闭时等于未付 */
  payCap?: number | null
  status: number
}

/** 登记付款的可选行：金额齐全且有未付余额的到货单。 */
export function payableDraftsOf(rows: PayableRow[] | undefined, requiresInvoice = false): PayItemDraft[] {
  return (rows ?? [])
    .filter(row => canPayOf(row))
    .map(row => ({
      receiptId: row.receiptId,
      receiptNo: row.receiptNo,
      payableAmount: row.payableAmount,
      paidAmount: row.paidAmount,
      unpaidAmount: row.unpaidAmount,
      amount: null,
      invoicedAmount: row.invoicedAmount,
      payCap: requiresInvoice ? invoiceCapOf(row) : row.unpaidAmount,
      status: row.status,
    }))
}

/**
 * 见票付款（M79）的单行可付上限：{@code min(应付, 已开票) − 已付}，负数收敛为 0。
 *
 * <p>多开的票不放宽上限（与后端 {@code PurchasePaymentService.invoiceCapOf} 同口径）；
 * 金额待补（缺价）的行返回 0 —— 这种行本来也不在可付清单里。
 */
export function invoiceCapOf(row: {
  payableAmount: number | null
  paidAmount: number | null
  invoicedAmount?: number | null
}): number {
  if (row.payableAmount === null || row.payableAmount === undefined) {
    return 0
  }
  const invoiced = row.invoicedAmount ?? 0
  const paid = row.paidAmount ?? 0
  const cap = Math.min(row.payableAmount, invoiced) - paid
  return cap > 0 ? round2(cap) : 0
}

/** 单行实际可填上限：见票付款取 {@code payCap}，否则取未付。 */
export function payCapOf(draft: PayItemDraft): number {
  if (draft.payCap !== null && draft.payCap !== undefined) {
    return draft.payCap
  }
  return draft.unpaidAmount ?? 0
}

/** 按可付上限填充（一次付清；见票付款时只填到已开票额）。 */
export function fillUnpaidOf(drafts: PayItemDraft[]): PayItemDraft[] {
  return drafts.map(draft => ({ ...draft, amount: payCapOf(draft) }))
}

/** 清空金额。 */
export function clearAmountsOf(drafts: PayItemDraft[]): PayItemDraft[] {
  return drafts.map(draft => ({ ...draft, amount: null }))
}

/** 本次付款合计：只算填了金额的行，null 视为 0（这里不是「缺价」，是「没填」）。 */
export function fillTotalOf(drafts: PayItemDraft[]): number {
  return round2(drafts.reduce((sum, draft) => sum + (draft.amount ?? 0), 0))
}

/** 已填行数。 */
export function filledCountOf(drafts: PayItemDraft[]): number {
  return drafts.filter(draft => (draft.amount ?? 0) > 0).length
}

/**
 * 逐行校验：返回该行的错误文案（空串 = 通过）。
 * 后端仍会按库里的实时未付额二次校验，这里只是提前给可读提示。
 */
export function itemErrorOf(draft: PayItemDraft): string {
  const amount = draft.amount
  if (amount === null || amount === undefined) {
    return ''
  }
  if (amount <= 0) {
    return '金额必须大于 0'
  }
  if (round2(amount) !== amount) {
    return '金额最多两位小数'
  }
  const cap = payCapOf(draft)
  if (amount > cap) {
    // 见票付款：上限低于未付时把「已开票」带上，让人知道是被票卡住了
    if (draft.payCap !== null && draft.payCap !== undefined && cap < (draft.unpaidAmount ?? 0)) {
      return `超出可付 ${moneyText(cap)}（见票付款：已开票 ${moneyText(draft.invoicedAmount)}）`
    }
    return `超出可付 ${moneyText(cap)}`
  }
  return ''
}

/** 整单校验：返回全部错误（含「一行都没填」）。 */
export function payErrorsOf(drafts: PayItemDraft[]): string[] {
  const errors = drafts.map(itemErrorOf).filter(text => text !== '')
  if (errors.length > 0) {
    return errors
  }
  if (filledCountOf(drafts) === 0) {
    return ['请至少填写一行付款金额']
  }
  return []
}

/** 提交体：只带填了金额的行。 */
export function payItemsOf(drafts: PayItemDraft[]): { receiptId: number; amount: number }[] {
  return drafts
    .filter(draft => (draft.amount ?? 0) > 0)
    .map(draft => ({ receiptId: draft.receiptId, amount: round2(draft.amount as number) }))
}

/** 两位小数（避免 0.1 + 0.2 这类浮点尾差进 JSON）。 */
export function round2(value: number): number {
  return Math.round(value * 100) / 100
}

/** 付款时间的默认值：当前本地时间（秒精度，后端 LocalDateTime 直接吃）。 */
export function nowText(): string {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return (
    `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}` +
    `T${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`
  )
}

/** 到货明细行的底色：有拒收淡红（拒收件不计应付）。 */
export function lineToneOf(line: { rejectedQty: number }): 'reject' | 'plain' {
  return (line.rejectedQty ?? 0) > 0 ? 'reject' : 'plain'
}

/** 供应商行悬停：把最长逾期天数说清楚。 */
export function supplierTipOf(line: {
  name: string
  receiptCount: number
  overdueCount: number
  maxOverdueDays: number | null
  pendingCostCount: number
}): string {
  const parts = [`${line.name} · 应付 ${line.receiptCount} 单`]
  if (line.overdueCount > 0) {
    parts.push(`逾期 ${line.overdueCount} 单（最长 ${line.maxOverdueDays ?? 0} 天）`)
  }
  if (line.pendingCostCount > 0) {
    parts.push(`金额待补 ${line.pendingCostCount} 单`)
  }
  return parts.join(' · ')
}
