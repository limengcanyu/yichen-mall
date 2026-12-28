/**
 * 资金账户与账户流水（M72）的展示纯函数。
 *
 * <p>四条口径：
 * <ol>
 *   <li><b>余额可为负</b>：负余额是「付超了期初」的既成事实，页面只标红不拦截，
 *       所以展示用 {@link formatBalance}（保留负号）而不是取绝对值；</li>
 *   <li><b>编码建后不可改</b>：{@link validateAccountCode} 只在新建抽屉用，
 *       编辑抽屉不渲染编码输入框；</li>
 *   <li><b>账户与付款方式两个维度</b>：{@link methodOfType} 只是「选中账户 → 默认带出方式」，
 *       用户仍可改，服务端不硬校验；</li>
 *   <li><b>未指定账户的付款不进任何账户</b>：{@link unassignedGap} 给出
 *       「全店已付 − 账户已付合计」的差额，页面拿它提示还有多少付款没归户。</li>
 * </ol>
 */
import type { PaymentAccountFlow, PaymentAccountRow } from '../api'
import { formatMoney } from './purchaseAmount'

export const ACCOUNT_TYPE_BANK = 1
export const ACCOUNT_TYPE_CASH = 2
export const ACCOUNT_TYPE_THIRD = 3

export const ACCOUNT_STATUS_ENABLED = 1
export const ACCOUNT_STATUS_DISABLED = 2

/** 区间三档（与后端 PaymentAccountService.normalizeDays 同序）。 */
export const ACCOUNT_DAY_OPTIONS = [30, 90, 180]

export interface Option {
  value: number
  label: string
}

export const ACCOUNT_TYPE_OPTIONS: Option[] = [
  { value: ACCOUNT_TYPE_BANK, label: '银行' },
  { value: ACCOUNT_TYPE_CASH, label: '现金' },
  { value: ACCOUNT_TYPE_THIRD, label: '第三方' },
]

export interface StatusOption {
  value: number | null
  label: string
}

/** 「全部状态」筛选值：0 不是合法账户状态，后端会归一成不筛。 */
export const ACCOUNT_ALL_STATUS = 0

export const ACCOUNT_STATUS_OPTIONS: StatusOption[] = [
  { value: ACCOUNT_ALL_STATUS, label: '全部' },
  { value: ACCOUNT_STATUS_ENABLED, label: '启用' },
  { value: ACCOUNT_STATUS_DISABLED, label: '停用' },
]

/** 编码规则文案（新建抽屉提示，与后端 PaymentAccountService 校验同一口径）。 */
export const ACCOUNT_CODE_RULE = '留空自动生成 AC0001 这样的编码；手填只能用字母、数字、下划线、短横线，且不能是 AC+数字。'

/** 类型文案（后端也会下发 typeLabel，这里是本地兜底）。 */
export function typeLabelOf(type: number | null | undefined): string {
  return ACCOUNT_TYPE_OPTIONS.find((x) => x.value === type)?.label ?? '未知'
}

/** 选中账户后默认带出的付款方式：银行→转账、现金→现金、第三方→其它。 */
export function methodOfType(type: number | null | undefined): number {
  if (type === ACCOUNT_TYPE_CASH) return 2
  if (type === ACCOUNT_TYPE_THIRD) return 3
  return 1
}

/** 编码录入归一：去首尾空白、转大写；空串返回 null（= 自动生成）。 */
export function normalizeAccountCode(input: string | null | undefined): string | null {
  const text = (input ?? '').trim()
  return text ? text.toUpperCase() : null
}

/** 编码本地校验：返回错误文案，合法（含留空）返回 null。 */
export function validateAccountCode(input: string | null | undefined): string | null {
  const code = normalizeAccountCode(input)
  if (code === null) return null
  if (/^AC\d+$/.test(code)) return '不能占用 AC+数字 自动号段（AC0001 这类留给系统生成）'
  if (code.length > 32) return '账户编码最多 32 字'
  if (!/^[A-Z0-9][A-Z0-9_-]{1,31}$/.test(code)) {
    return '只能用字母、数字、下划线、短横线，且至少 2 位'
  }
  return null
}

/** 账号脱敏预览：末四位前加 `**** `，空值返回 `—`。 */
export function maskAccountNo(accountNo: string | null | undefined): string {
  const text = (accountNo ?? '').trim()
  if (!text) return '—'
  if (text.length <= 4) return '****'
  return `**** ${text.slice(-4)}`
}

/** 余额展示：负数带负号（`-1,200.00`），空值 `—`。 */
export function formatBalance(value: number | null | undefined): string {
  if (value === null || value === undefined) return formatMoney(null)
  return formatMoney(value)
}

export type BalanceTone = 'positive' | 'zero' | 'negative'

/** 余额语气：负数标红、0 灰、正数常规（页面按这个加 class）。 */
export function balanceTone(value: number | null | undefined): BalanceTone {
  if (value === null || value === undefined || Number.isNaN(value)) return 'zero'
  if (value < 0) return 'negative'
  return value === 0 ? 'zero' : 'positive'
}

/** 银行类型必须填开户行；其它类型传了也会被服务端丢弃。 */
export function bankNameRequired(type: number | null | undefined): boolean {
  return type === ACCOUNT_TYPE_BANK
}

/** 期初日期提示：可空，空则流水从 1970-01-01 起。 */
export function openingDateHint(openingDate: string | null | undefined): string {
  return (openingDate ?? '').trim()
    ? '账户流水的默认起点就是这个日期'
    : '不填则流水默认从最早开始，余额仍按期初金额算'
}

/** 账户状态标签色：停用灰、启用绿。 */
export function accountStatusTagType(status: number | null | undefined): 'success' | 'info' {
  return status === ACCOUNT_STATUS_DISABLED ? 'info' : 'success'
}

/** 流水状态标签色：已撤销红、有效绿。 */
export function flowStatusTagType(status: number | null | undefined): 'success' | 'danger' {
  return status === 1 ? 'danger' : 'success'
}

/** 账龄区间文案（与后端 daysLabel 一致）。 */
export function daysLabel(days: number): string {
  if (days === 90) return '近 90 天'
  if (days === 180) return '近 180 天'
  return '近 30 天'
}

/** 全店已付中「没归到任何账户」的金额：全店已付 − 账户已付合计。 */
export function unassignedGap(shopPaid: number | null | undefined, accountPaid: number | null | undefined): number {
  const a = shopPaid ?? 0
  const b = accountPaid ?? 0
  const gap = Math.round((a - b) * 100) / 100
  return gap < 0 ? 0 : gap
}

/** 未归户提示文案：有差额才提示，差额为 0 返回空串。 */
export function unassignedHint(gap: number): string {
  return gap > 0 ? `另有 ${formatMoney(gap)} 付款未指定账户，不计入任何账户余额` : ''
}

/** 账户可下拉（付款登记只列启用账户）。 */
export function selectableAccounts(rows: PaymentAccountRow[] | null | undefined): PaymentAccountRow[] {
  return (rows ?? []).filter((x) => x.status === ACCOUNT_STATUS_ENABLED)
}

/** 下拉项文案：名称 + 余额（付超了带负号，让登记人当场看见）。 */
export function accountOptionLabel(row: PaymentAccountRow): string {
  return `${row.name}（余额 ${formatMoney(row.balance)}）`
}

/** 流水一行「冲了几张到货单」文案。 */
export function flowItemText(itemCount: number | null | undefined): string {
  const n = itemCount ?? 0
  return n > 0 ? `冲销 ${n} 张` : '—'
}

/** 付款记录里的账户列：未指定显示 `—`（不显示「现金」之类，避免误认已归户）。 */
export function accountCellText(accountName: string | null | undefined): string {
  const text = (accountName ?? '').trim()
  return text || '—'
}

/** 流水备注列：已撤销优先展示撤销原因（对账时最需要看的字段）。 */
export function flowRemarkText(row: PaymentAccountFlow): string {
  if (row.status === 1) {
    return (row.voidReason ?? '').trim() || '已撤销'
  }
  return (row.remark ?? '').trim() || '—'
}

/** 付款时间展示：只到分钟，空值 `—`。 */
export function formatPaidAt(paidAt: string | null | undefined): string {
  const text = (paidAt ?? '').trim()
  if (!text) return '—'
  return text.length >= 16 ? text.slice(0, 16).replace('T', ' ') : text
}

/** 流水区间回显：「2026-01-01 ~ 2026-12-28」。 */
export function rangeText(from: string | null | undefined, to: string | null | undefined): string {
  return `${(from ?? '').trim() || '—'} ~ ${(to ?? '').trim() || '—'}`
}
