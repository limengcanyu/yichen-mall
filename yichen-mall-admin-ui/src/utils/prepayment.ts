/**
 * 供应商预付与付款冲抵（M84）的展示纯函数：状态标签、余额口径、可作废判据、
 * 付款抽屉的冲抵上限与现金支出。
 *
 * <p>四条约定：
 * <ol>
 *   <li><b>余额一律用后端给的 {@code balance}</b>：前端不做 {@code amount − usedAmount} 减法，
 *       否则四舍五入位置不同会差一分（页面「总额 − 已冲抵 = 余额」三格必须与后端同一算式）。</li>
 *   <li><b>只有从未冲抵过才能作废</b>：{@link canVoidOf} 是页面与抽屉唯一的判据，
 *       文案由 {@link voidBlockReasonOf} 出，与后端 {@code PrepaymentService.voidOne} 同一口径。</li>
 *   <li><b>冲抵额度取两层上限的较小值</b>：{@link applyCapOf} = min(预付余额, 本次付款合计)，
 *       服务端还会再校验一次（预付余额靠条件 UPDATE 守），前端只是不让人白填。</li>
 *   <li><b>钱只出一次</b>：{@link cashAmountOf} = 付款合计 − 冲抵额，这是账户余额真正减少的数；
 *       页面必须同时显示「合计 / 冲抵 / 现金支出」三格，别只显示合计。</li>
 * </ol>
 */
import type { PrepaymentRow, PrepaymentTotals } from '../api'
import { moneyText } from './payable'

/** 预付状态：1 有效 / 2 已用完 / 3 已作废（与后端 Prepayment 常量一致）。 */
export const STATUS_ACTIVE = 1
export const STATUS_USED_UP = 2
export const STATUS_VOIDED = 3

/** 列表状态筛选的「全部」占位值（el-radio-button 不吃 null）。 */
export const ALL_STATUS = -1

export interface PrepayStatusTab {
  value: number
  label: string
}

/** 状态页签：顺序固定「全部 → 有效 → 已用完 → 已作废」。 */
export const PREPAYMENT_STATUS_TABS: PrepayStatusTab[] = [
  { value: ALL_STATUS, label: '全部' },
  { value: STATUS_ACTIVE, label: '有效' },
  { value: STATUS_USED_UP, label: '已用完' },
  { value: STATUS_VOIDED, label: '已作废' },
]

/** 付款方式：与后端 PrepaymentService.methodLabel 一一对应。 */
export const PREPAY_METHOD_OPTIONS = [
  { value: 1, label: '银行转账' },
  { value: 2, label: '现金' },
  { value: 3, label: '其它' },
]

/** 状态筛选参数：-1 表示不限，不往接口传。 */
export function statusParamOf(value: number): number | undefined {
  return value === ALL_STATUS ? undefined : value
}

/** 状态标签色：有效绿、已用完灰、已作废橙（橙=需要人看一眼为什么作废）。 */
export function statusTagTypeOf(status: number | null | undefined): 'success' | 'info' | 'warning' {
  if (status === STATUS_ACTIVE) {
    return 'success'
  }
  if (status === STATUS_USED_UP) {
    return 'info'
  }
  return 'warning'
}

/** 余额文案：作废单显示 0（作废后余额不再可用），其余走后端 balance。 */
export function balanceTextOf(row: PrepaymentRow | null | undefined): string {
  if (!row) {
    return '—'
  }
  if (row.status === STATUS_VOIDED) {
    return moneyText(0)
  }
  return moneyText(row.balance)
}

/** 已冲抵占总额的百分比（0~100，整数）：进度条用；总额 0 或作废单为 0。 */
export function usedPercentOf(row: PrepaymentRow | null | undefined): number {
  if (!row || row.status === STATUS_VOIDED) {
    return 0
  }
  const total = Math.round((row.amount ?? 0) * 100)
  if (total <= 0) {
    return 0
  }
  const used = Math.round((row.usedAmount ?? 0) * 100)
  return Math.min(100, Math.max(0, Math.round((used / total) * 100)))
}

/** 能不能作废：只有「从未冲抵过」的有效单可以（已作废幂等返回，不拦）。 */
export function canVoidOf(row: PrepaymentRow | null | undefined): boolean {
  if (!row) {
    return false
  }
  if (row.status === STATUS_VOIDED) {
    return false
  }
  return Math.round((row.usedAmount ?? 0) * 100) === 0
}

/** 不能作废的原因（能作废返回 null），与后端报错同一句。 */
export function voidBlockReasonOf(row: PrepaymentRow | null | undefined): string | null {
  if (!row) {
    return '预付单不存在'
  }
  if (row.status === STATUS_VOIDED) {
    return '这张预付单已经作废'
  }
  if (!canVoidOf(row)) {
    return '这张预付单已经冲抵过付款，不能作废（请先撤销相关付款）'
  }
  return null
}

/** 选项文案：`PP20261231000001 · 余额 ¥500.00（2026-12-31）`。 */
export function optionLabelOf(row: PrepaymentRow): string {
  const date = (row.payDate ?? '').slice(0, 10)
  return `${row.prepayNo} · 余额 ${moneyText(row.balance)}（${date}）`
}

/**
 * 本次能冲抵的上限：min(预付余额, 付款合计)，向下取到分。
 *
 * <p>取小的原因是两个额度都不能破：预付余额是资产上限，付款合计是「这笔付款总共要付多少」。
 */
export function applyCapOf(prepayment: PrepaymentRow | null | undefined, payTotal: number): number {
  const total = Math.max(0, Math.round((payTotal ?? 0) * 100))
  if (!prepayment || prepayment.status === STATUS_VOIDED) {
    return Math.min(total, 0) / 100
  }
  const balance = Math.max(0, Math.round((prepayment.balance ?? 0) * 100))
  return Math.min(balance, total) / 100
}

/** 现金支出 = 付款合计 − 冲抵额（账户余额只减这个数）。 */
export function cashAmountOf(payTotal: number, prepaidAmount: number | null | undefined): number {
  const total = Math.round((payTotal ?? 0) * 100)
  const prepaid = Math.max(0, Math.round((prepaidAmount ?? 0) * 100))
  return Math.max(0, total - prepaid) / 100
}

/** 冲抵输入框的第一层校验（服务端仍会再校验）；返回第一条错误或 null。 */
export function applyErrorOf(
  prepayment: PrepaymentRow | null | undefined,
  prepaidAmount: number | null | undefined,
  payTotal: number,
): string | null {
  const amount = Math.round((prepaidAmount ?? 0) * 100)
  if (amount < 0) {
    return '冲抵金额不能为负'
  }
  if (amount === 0) {
    return null
  }
  if (!prepayment) {
    return '请先选择要冲抵的预付单'
  }
  if (prepayment.status === STATUS_VOIDED) {
    return '这张预付单已作废，不能用于冲抵'
  }
  const balance = Math.round((prepayment.balance ?? 0) * 100)
  if (amount > balance) {
    return `冲抵金额超过该预付单可用余额 ${moneyText(prepayment.balance)}`
  }
  const total = Math.round((payTotal ?? 0) * 100)
  if (amount > total) {
    return `冲抵金额不能超过本次付款合计 ${moneyText(payTotal)}`
  }
  return null
}

/** 冲抵区提示：一句说清「钱只出一次」，冲抵为 0 时提示怎么用。 */
export function applyHintOf(
  prepayment: PrepaymentRow | null | undefined,
  prepaidAmount: number | null | undefined,
  payTotal: number,
): string {
  const prepaid = Math.round((prepaidAmount ?? 0) * 100) / 100
  if (!prepayment || prepaid <= 0) {
    return `不冲抵则现金支出 = 本次合计 ${moneyText(payTotal)}，账户余额减这么多`
  }
  return `本次合计 ${moneyText(payTotal)}，其中冲抵预付 ${moneyText(prepaid)}，` +
    `现金支出 ${moneyText(cashAmountOf(payTotal, prepaid))}（账户余额只减现金支出）`
}

/** KPI 五数的展示值：总额 / 已冲抵 / 可用余额 / 有效单数 / 本月新增。 */
export interface PrepayKpi {
  key: string
  label: string
  value: string
  sub: string
}

export function kpiCardsOf(totals: PrepaymentTotals | null | undefined): PrepayKpi[] {
  const t = totals
  return [
    {
      key: 'total',
      label: '有效预付总额',
      value: moneyText(t?.totalAmount),
      sub: '含已用完，作废不计',
    },
    {
      key: 'used',
      label: '已冲抵',
      value: moneyText(t?.usedAmount),
      sub: '抵到付款单上的累计额',
    },
    {
      key: 'balance',
      label: '可用余额',
      value: moneyText(t?.balance),
      sub: '付款时最多能抵这么多',
    },
    {
      key: 'count',
      label: '有效预付单',
      value: `${t?.activeCount ?? 0} 张`,
      sub: '状态为「有效 / 已用完」',
    },
    {
      key: 'month',
      label: '本月新增',
      value: moneyText(t?.monthAmount),
      sub: '按付款业务日期统计',
    },
  ]
}
