/**
 * 供应商预付与付款冲抵（M84）、预付款退回（M85）的展示纯函数：状态标签、余额口径、
 * 可作废 / 可退回判据、付款抽屉的冲抵上限与现金支出、退回抽屉的校验。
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
 *   <li><b>退回不是作废</b>（M85）：作废是「假装没付过」，要求一分没冲抵也没退回；退回是「钱真的回来了」，
 *       被冲抵过的单照样能退回剩下的部分，退回额超可退余额由服务端条件 UPDATE 守住。</li>
 * </ol>
 */
import type { PrepaymentRow, PrepaymentTotals } from '../api'
import { moneyText } from './payable'

/** 预付状态：1 有效 / 2 已用完 / 3 已作废 / 4 已退回（与后端 Prepayment 常量一致）。 */
export const STATUS_ACTIVE = 1
export const STATUS_USED_UP = 2
export const STATUS_VOIDED = 3
export const STATUS_REFUNDED = 4

/** 退回单状态：0 有效 / 1 已撤销（与后端 PrepaymentRefund 常量一致）。 */
export const REFUND_STATUS_ACTIVE = 0
export const REFUND_STATUS_VOIDED = 1

/** 列表状态筛选的「全部」占位值（el-radio-button 不吃 null）。 */
export const ALL_STATUS = -1

export interface PrepayStatusTab {
  value: number
  label: string
}

/** 状态页签：顺序固定「全部 → 有效 → 已用完 → 已退回 → 已作废」。 */
export const PREPAYMENT_STATUS_TABS: PrepayStatusTab[] = [
  { value: ALL_STATUS, label: '全部' },
  { value: STATUS_ACTIVE, label: '有效' },
  { value: STATUS_USED_UP, label: '已用完' },
  { value: STATUS_REFUNDED, label: '已退回' },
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

/**
 * 状态标签色：有效绿、已用完灰、已退回蓝、已作废橙（橙=需要人看一眼为什么作废）。
 *
 * <p>「已退回」用蓝不用绿：钱是回来了，但这条预付挂在账上的用途已经结束，跟「还能用的有效」要区分开。
 */
export function statusTagTypeOf(
  status: number | null | undefined,
): 'success' | 'info' | 'warning' | 'primary' {
  if (status === STATUS_ACTIVE) {
    return 'success'
  }
  if (status === STATUS_USED_UP) {
    return 'info'
  }
  if (status === STATUS_REFUNDED) {
    return 'primary'
  }
  return 'warning'
}

/** 退回单状态文案与标签色：有效绿、已撤销灰。 */
export function refundStatusLabelOf(status: number | null | undefined): string {
  return status === REFUND_STATUS_VOIDED ? '已撤销' : '有效'
}

export function refundStatusTagTypeOf(
  status: number | null | undefined,
): 'success' | 'info' {
  return status === REFUND_STATUS_VOIDED ? 'info' : 'success'
}

/** 余额文案：作废单显示 0（作废后余额不再可用），其余走后端 balance（已扣已退回）。 */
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

/** 能不能作废：只有「从未冲抵、也没退回」的有效单可以（已作废幂等返回，不拦）。 */
export function canVoidOf(row: PrepaymentRow | null | undefined): boolean {
  if (!row) {
    return false
  }
  if (row.status === STATUS_VOIDED) {
    return false
  }
  return Math.round((row.usedAmount ?? 0) * 100) === 0
    && Math.round((row.refundedAmount ?? 0) * 100) === 0
}

/** 不能作废的原因（能作废返回 null），与后端报错同一句。 */
export function voidBlockReasonOf(row: PrepaymentRow | null | undefined): string | null {
  if (!row) {
    return '预付单不存在'
  }
  if (row.status === STATUS_VOIDED) {
    return '这张预付单已经作废'
  }
  if (Math.round((row.usedAmount ?? 0) * 100) !== 0) {
    return '这张预付单已经冲抵过付款，不能作废（请先撤销相关付款）'
  }
  if (Math.round((row.refundedAmount ?? 0) * 100) !== 0) {
    return '这张预付单已经登记过退回，不能作废（请先撤销退回）'
  }
  return null
}

/** 可退余额：作废单为 0（整笔作废，钱已回升），其余直接用后端 refundable。 */
export function refundableOf(row: PrepaymentRow | null | undefined): number {
  if (!row || row.status === STATUS_VOIDED) {
    return 0
  }
  return Math.max(0, Math.round((row.refundable ?? 0) * 100)) / 100
}

/** 能不能登记退回：有效/已用完且仍有钱可退；已退回与已作废都不能。 */
export function canRefundOf(row: PrepaymentRow | null | undefined): boolean {
  if (!row) {
    return false
  }
  if (row.status === STATUS_VOIDED || row.status === STATUS_REFUNDED) {
    return false
  }
  return Math.round(refundableOf(row) * 100) > 0
}

/** 不能登记退回的原因（能退回返回 null），与后端报错同一句。 */
export function refundBlockReasonOf(row: PrepaymentRow | null | undefined): string | null {
  if (!row) {
    return '预付单不存在'
  }
  if (row.status === STATUS_VOIDED) {
    return '这张预付单已作废，不能退回'
  }
  if (row.status === STATUS_REFUNDED) {
    return '这张预付单已经全部退回，没有可退余额'
  }
  if (!canRefundOf(row)) {
    return '这张预付单已全部冲抵，没有可退余额'
  }
  return null
}

/** 退回金额校验的第一层（服务端仍会再校验一次）；返回第一条错误或 null。 */
export function validateRefundOf(
  row: PrepaymentRow | null | undefined,
  amount: number | null | undefined,
  refundDate: string | null | undefined,
  today: string,
): string | null {
  if (!row) {
    return '预付单不存在'
  }
  const blocked = refundBlockReasonOf(row)
  if (blocked) {
    return blocked
  }
  const cents = Math.round((amount ?? 0) * 100)
  if (cents <= 0) {
    return '退回金额必须大于 0'
  }
  const cap = Math.round(refundableOf(row) * 100)
  if (cents > cap) {
    return `退回金额超过可退余额：「${row.prepayNo}」可退 ${moneyText(refundableOf(row))}，` +
      `本次退回 ${moneyText((amount ?? 0))}`
  }
  const date = (refundDate ?? '').slice(0, 10)
  if (!date) {
    return '请选择退回日期'
  }
  if (date > today) {
    return '退回日期不能晚于今天'
  }
  const payDate = (row.payDate ?? '').slice(0, 10)
  if (payDate && date < payDate) {
    return `退回日期不能早于预付日期 ${payDate}`
  }
  return null
}

/** 四格金额的「可退」说明：总额 − 已冲抵 − 已退回 = 可退，与后端同一算式。 */
export function refundMathTextOf(row: PrepaymentRow | null | undefined): string {
  if (!row) {
    return '—'
  }
  return `总额 ${moneyText(row.amount)} − 已冲抵 ${moneyText(row.usedAmount)} ` +
    `− 已退回 ${moneyText(row.refundedAmount)} = 可退 ${moneyText(refundableOf(row))}`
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

/** KPI 六数的展示值：总额 / 已冲抵 / 已退回 / 可用余额 / 有效单数 / 本月新增。 */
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
      key: 'refunded',
      label: '已退回',
      value: moneyText(t?.refundedAmount),
      sub: '供应商退回来的累计额（进账户余额）',
    },
    {
      key: 'balance',
      label: '可用余额',
      value: moneyText(t?.balance),
      sub: '付款时最多能抵这么多（也是可退上限）',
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
