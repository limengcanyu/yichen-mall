/**
 * 资金结账（M75）的展示纯函数。
 *
 * <p>五条口径：
 * <ol>
 *   <li><b>区间两端都含</b>：{@link closeRangeDays} 与后端 {@code DAYS.between + 1} 同口径，
 *       默认区间是「上个月整月」，因为月末结账是常态；</li>
 *   <li><b>规则先在前端拦</b>：{@link closeRangeError} 的文案与后端 {@code AccountCloseService} 一字不差，
 *       拦不住的（区间重叠）才走后端；</li>
 *   <li><b>差异只提示不处置</b>：{@link varianceTone} 把「快照 = 实时」判绿、跨期退款判黄，
 *       不提供任何自动调整入口（那等于引入借贷记账）；</li>
 *   <li><b>结账是「认了这一期」</b>：{@link closedUntilText} 给「已结账至 X / 未结账」两种话术，
 *       账户页与结账页共用；</li>
 *   <li><b>日记账 banner 三态</b>：一致（绿）/ 有跨期差异（黄）/ 期末与余额不等（红），
 *       见 {@link journalCloseBanner}。</li>
 * </ol>
 */
import type { PaymentAccountJournal } from '../api'
import { formatMoney } from './purchaseAmount'

export const CLOSE_STATUS_CLOSED = 1
export const CLOSE_STATUS_REOPENED = 2
export const CLOSE_SCOPE_SINGLE = 1
export const CLOSE_SCOPE_ALL = 2

/** 区间上限（天）：与后端 {@code MAX_RANGE_DAYS = 366} 同值。 */
export const CLOSE_MAX_DAYS = 366

export function closeStatusTagType(status: number | null | undefined): 'success' | 'info' {
  return status === CLOSE_STATUS_REOPENED ? 'info' : 'success'
}

/** 区间天数（含两端）。日期不合法返回 0。 */
export function closeRangeDays(from: string | null | undefined, to: string | null | undefined): number {
  const a = parseDay(from)
  const b = parseDay(to)
  if (a === null || b === null) return 0
  return Math.round((b - a) / 86400000) + 1
}

function parseDay(text: string | null | undefined): number | null {
  const value = (text ?? '').trim()
  if (value === '') return null
  const parts = value.split('-').map((x) => Number(x))
  if (parts.length !== 3 || parts.some((x) => Number.isNaN(x))) return null
  return Date.UTC(parts[0], parts[1] - 1, parts[2])
}

/**
 * 默认结账区间：上个月 1 日 ~ 上个月最后一天。
 * `today` 为 `YYYY-MM-DD`；不可解析时退回空串（页面不预填）。
 */
export function defaultCloseRange(today: string | null | undefined): { from: string; to: string } {
  const value = (today ?? '').trim()
  const parts = value.split('-').map((x) => Number(x))
  if (parts.length !== 3 || parts.some((x) => Number.isNaN(x))) {
    return { from: '', to: '' }
  }
  const firstOfThisMonth = Date.UTC(parts[0], parts[1] - 1, 1)
  const lastOfPrevMonth = firstOfThisMonth - 86400000
  const prev = new Date(lastOfPrevMonth)
  const firstOfPrevMonth = Date.UTC(prev.getUTCFullYear(), prev.getUTCMonth(), 1)
  return { from: isoOf(new Date(firstOfPrevMonth)), to: isoOf(prev) }
}

function isoOf(date: Date): string {
  const y = date.getUTCFullYear()
  const m = String(date.getUTCMonth() + 1).padStart(2, '0')
  const d = String(date.getUTCDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

/** 区间校验：空 → 请选择；倒挂、未来、超 366 天分别给后端同一句话。返回空串表示通过。 */
export function closeRangeError(
  from: string | null | undefined,
  to: string | null | undefined,
  today: string | null | undefined,
): string {
  if (!from || !to) return '请选择结账区间'
  const a = parseDay(from)
  const b = parseDay(to)
  const now = parseDay(today)
  if (a === null || b === null) return '日期格式不正确'
  if (b < a) return '结束日期不能早于开始日期'
  if (now !== null && b > now) return '不能结未来的账'
  if (closeRangeDays(from, to) > CLOSE_MAX_DAYS) return `结账区间不能超过 ${CLOSE_MAX_DAYS} 天`
  return ''
}

/** 差异语气：0 一致（绿）、正数跨期退款（黄）、负数（红）。null 灰。 */
export function varianceTone(variance: number | null | undefined): 'zero' | 'plus' | 'minus' | 'none' {
  if (variance === null || variance === undefined) return 'none'
  const cents = Math.round(variance * 100)
  if (cents === 0) return 'zero'
  return cents > 0 ? 'plus' : 'minus'
}

/** 差异文案：`—` / `一致` / `+50.00` / `-12.30`。 */
export function varianceText(variance: number | null | undefined): string {
  if (variance === null || variance === undefined) return '—'
  const cents = Math.round(variance * 100)
  if (cents === 0) return '一致'
  return `${cents > 0 ? '+' : '-'}${formatMoney(Math.abs(cents) / 100)}`
}

/** 覆盖截止日文案：`已结账至 2026-12-31` / `未结账`。 */
export function closedUntilText(closedUntil: string | null | undefined): string {
  const value = (closedUntil ?? '').trim()
  return value === '' ? '未结账' : `已结账至 ${value}`
}

/** 结账抽屉里的账户备注：`余额 X · 已结账至 Y`（未结账只给余额）。 */
export function accountCloseHint(
  balance: number | null | undefined,
  closedUntil: string | null | undefined,
): string {
  const money = `余额 ${formatMoney(balance)}`
  const value = (closedUntil ?? '').trim()
  return value === '' ? `${money} · 未结账` : `${money} · 已结账至 ${value}`
}

export interface JournalBanner {
  type: 'ok' | 'variance' | 'warn'
  text: string
}

/**
 * 日记账 banner 三态：
 * <ul>
 *   <li>区间内有已结账日（`snapshotClosing` 非空）：按差异给绿 / 黄两态——结账后历史以快照为准，
 *       实时期末与快照不等是「跨期退款」，不再当异常；</li>
 *   <li>没结过账：沿用 M73 的「期末 = 当前余额」校验，不等就是有未归户款项（红）；</li>
 *   <li>没有数据：空文案。</li>
 * </ul>
 */
export function journalCloseBanner(
  journal: PaymentAccountJournal | null | undefined,
  balance: number | null | undefined,
): JournalBanner {
  if (!journal) return { type: 'ok', text: '' }
  if (journal.snapshotClosing !== null && journal.snapshotClosing !== undefined) {
    const variance = journal.closingVariance ?? 0
    if (varianceTone(variance) === 'zero') {
      return {
        type: 'ok',
        text: `本期已结账：快照期末 ${formatMoney(journal.snapshotClosing)} 与实时期末一致`,
      }
    }
    // 「实时」= 快照 − 差异，不能拿 endBalance 代替：已结账末日之后的日初会切到快照锚点，
    // endBalance 已经是「按快照重算」的数，与快照相等，写出来会变成「44,520 − 44,520」这种自相矛盾的组合。
    return {
      type: 'variance',
      text: `本期已结账，但出现了跨期差异 ${varianceText(variance)}（快照 ${formatMoney(journal.snapshotClosing)}`
        + ` − 实时 ${formatMoney(journal.snapshotClosing - variance)}）：快照不回写，差异只提示`,
    }
  }
  const end = Math.round((journal.endBalance ?? 0) * 100)
  const live = Math.round((balance ?? 0) * 100)
  if (end === live) {
    return {
      type: 'ok',
      text: `区间期末 ${formatMoney(journal.endBalance)} 与账户当前余额一致 —— 这段区间内的每一笔进出都归到了本账户`,
    }
  }
  const diff = (live - end) / 100
  return {
    type: 'warn',
    text: `日记账期末与账户当前余额差 ${formatMoney(diff)}：区间外还有未归户的款项，或期初日期晚于首笔流水`,
  }
}

/** 某一天是否显示「已结账」小字（只有落在已结账区间内的日子才显示）。 */
export function isClosedDay(closed: boolean | null | undefined): boolean {
  return closed === true
}
