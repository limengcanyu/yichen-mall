/** 结算页纯函数（M51）：月份与区间的换算、金额与佣金展示、状态可操作性、前端预校验。 */

/** 'YYYY-MM' 解析：返回 { year, month }，非法返回 null。 */
export function parseMonth(month: string | null | undefined): { year: number; month: number } | null {
  const m = /^(\d{4})-(\d{2})$/.exec(String(month ?? '').trim())
  if (!m) {
    return null
  }
  const year = Number(m[1])
  const mon = Number(m[2])
  if (mon < 1 || mon > 12) {
    return null
  }
  return { year, month: mon }
}

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n)
}

/** 'YYYY-MM' 加减月份，仍是 'YYYY-MM'；非法输入返回空串。 */
export function addMonths(month: string, delta: number): string {
  const parsed = parseMonth(month)
  if (!parsed) {
    return ''
  }
  const total = parsed.year * 12 + (parsed.month - 1) + delta
  return `${Math.floor(total / 12)}-${pad2((total % 12) + 1)}`
}

/** 某月的闭开区间：{ start: 'YYYY-MM-01', end: '次月-01' }。 */
export function monthBounds(month: string): { start: string; end: string } {
  const parsed = parseMonth(month)
  if (!parsed) {
    return { start: '', end: '' }
  }
  return { start: `${month}-01`, end: `${addMonths(month, 1)}-01` }
}

/** 上一个月（不含当月），用于默认值：'2026-12-24' → '2026-11'。 */
export function lastMonth(today: string): string {
  return addMonths(String(today).slice(0, 7), -1)
}

/** 最近 count 个完整月（不含当月），新的在前。 */
export function recentMonths(today: string, count: number): string[] {
  const current = String(today).slice(0, 7)
  const list: string[] = []
  for (let i = 1; i <= Math.max(count, 0); i += 1) {
    const month = addMonths(current, -i)
    if (month) {
      list.push(month)
    }
  }
  return list
}

/** 'YYYY-MM-DD' 减一天（end 是次日的语义在展示上要落回最后一天）。 */
export function minusOneDay(date: string): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(date ?? '').trim())
  if (!m) {
    return ''
  }
  const d = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3])))
  d.setUTCDate(d.getUTCDate() - 1)
  return `${d.getUTCFullYear()}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())}`
}

/** 区间展示：2026-11-01 ~ 2026-11-30（end 存次日）。 */
export function periodText(start: string, end: string): string {
  if (!start || !end) {
    return '—'
  }
  return `${start} ~ ${minusOneDay(end)}`
}

/** 佣金率百分比：0.02 → '2.00'（不带 %，交给模板）。 */
export function ratePercent(rate: unknown): string {
  const n = typeof rate === 'number' ? rate : Number(rate)
  return Number.isFinite(n) ? (n * 100).toFixed(2) : '0.00'
}

export type SettlementStatus = 0 | 1 | 2

/** 状态文案：与后端 SettlementView.labelOf 同源。 */
export function statusLabel(status: unknown): string {
  if (status === 1) {
    return '已确认'
  }
  if (status === 2) {
    return '已作废'
  }
  return status === 0 ? '待确认' : '未知'
}

/** 状态配色令牌：warn / ok / muted。 */
export function statusTone(status: unknown): 'warn' | 'ok' | 'muted' {
  if (status === 1) {
    return 'ok'
  }
  if (status === 2) {
    return 'muted'
  }
  return 'warn'
}

/** 只有待确认的单可以确认或作废。 */
export function canTransit(status: unknown): boolean {
  return status === 0
}

export interface PeriodCheck {
  start: string
  end: string
  today: string
}

/** 前端预校验：与后端 SettlementService.validatePeriod 同口径，返回错误文案或空串。 */
export function validatePeriod({ start, end, today }: PeriodCheck): string {
  if (!start || !end) {
    return '请选择结算区间'
  }
  if (start >= end) {
    return '开始日期必须早于结束日期'
  }
  const span = daysBetween(start, end)
  if (span > 366) {
    return '结算区间最长 366 天'
  }
  if (end > addDays(today, 1)) {
    return '结束日期不能晚于明天'
  }
  return ''
}

/** 'YYYY-MM-DD' 之间的整天数（UTC，避免夏令时干扰）。 */
export function daysBetween(start: string, end: string): number {
  const a = Date.parse(`${start}T00:00:00Z`)
  const b = Date.parse(`${end}T00:00:00Z`)
  if (Number.isNaN(a) || Number.isNaN(b)) {
    return 0
  }
  return Math.round((b - a) / 86400000)
}

/** 'YYYY-MM-DD' 加天数。 */
export function addDays(date: string, days: number): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(date ?? '').trim())
  if (!m) {
    return ''
  }
  const d = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3])))
  d.setUTCDate(d.getUTCDate() + days)
  return `${d.getUTCFullYear()}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())}`
}

export interface SettlementLike {
  periodStart: string
  periodEnd: string
  orderCount: number
  gmv: string | number
  refundCount: number
  refundAmount: string | number
  netGmv: string | number
  commissionRate: string | number
  commissionAmount: string | number
  settleAmount: string | number
  partial?: boolean
}

function yuan(value: unknown): string {
  const n = typeof value === 'number' ? value : Number(value)
  const safe = Number.isFinite(n) ? n : 0
  return safe.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

/** 时间展示：后端返回 ISO（2026-12-24T16:00:38），页面上按「日期 时:分」显示，空值给「—」。 */
export function formatDateTime(value: unknown): string {
  const text = String(value ?? '').trim()
  if (!text) {
    return '—'
  }
  return text.replace('T', ' ').slice(0, 16)
}

/** 一句话结论：把一张单的 5 个数串成能直接念给人听的句子。 */
export function settlementSentence(view: SettlementLike): string {
  const range = periodText(view.periodStart, view.periodEnd)
  const rate = ratePercent(view.commissionRate)
  const commission = Number(view.commissionRate) > 0 ? `，按 ${rate}% 抽佣 ¥${yuan(view.commissionAmount)}` : ''
  const refund =
    view.refundCount > 0
      ? `，退款 ${view.refundCount} 单 ¥${yuan(view.refundAmount)}`
      : '，无退款'
  return `${range} 共 ${view.orderCount} 单、GMV ¥${yuan(view.gmv)}${refund}，净额 ¥${yuan(
    view.netGmv,
  )}${commission}，应结 ¥${yuan(view.settleAmount)}`
}
/** 区间未走完的提示：今天还在产生订单与退款，这张单的金额只是当下快照。 */
export function partialHint(view: SettlementLike): string {
  return view.partial ? '区间还没走完（含今天或未来），金额只是当下快照，别拿它对账' : ''
}

export interface SettlementRow extends SettlementLike {
  id: number
  settleNo: string
  status: number
  settledAt?: string | null
}

export interface ListStats {
  /** 当前页条数 */
  count: number
  pending: number
  confirmed: number
  voided: number
  /** 非作废单的应结合计（当前页） */
  activeSettle: number
  /** 区间未走完的单数（当前页） */
  partial: number
  /** 最近一次确认/作废时间（当前页，空串表示没有） */
  lastActionAt: string
}

/** 页面顶部汇总：只按当前页数据统计，页面上要写清楚口径，别让人当成全量。 */
export function listStats(rows: SettlementRow[]): ListStats {
  let pending = 0
  let confirmed = 0
  let voided = 0
  let activeSettle = 0
  let partial = 0
  let lastActionAt = ''
  for (const row of rows) {
    if (row.status === 0) {
      pending += 1
    } else if (row.status === 1) {
      confirmed += 1
    } else if (row.status === 2) {
      voided += 1
    }
    if (row.status !== 2) {
      const amount = Number(row.settleAmount)
      activeSettle += Number.isFinite(amount) ? amount : 0
    }
    if (row.partial) {
      partial += 1
    }
    const at = row.settledAt ? String(row.settledAt) : ''
    if (at > lastActionAt) {
      lastActionAt = at
    }
  }
  return { count: rows.length, pending, confirmed, voided, activeSettle, partial, lastActionAt }
}
