/**
 * 买家端签到展示（M34）：规则文案、按钮文案、连签进度格、本月日历与提示，全部可单测。
 *
 * <p>口径以后端为准：`/api/member/sign-in` 已经算好 `todaySigned / continuousDays / nextPoints /
 * nextBonusDays / monthDates`，这里只做排版与提示，**不本地重算连续天数与奖励**。
 * 日历用后端给的 `today` 字符串（东八区自然日）作锚点，避免用 `new Date()` 吃到设备时区。
 */

export interface SignInRule {
  enabled?: boolean
  basePoints?: number | null
  cycleDays?: number | null
  cycleBonus?: number | null
  maxDailyPoints?: number | null
  text?: string | null
}

export interface SignInView {
  rule?: SignInRule | null
  today?: string | null
  todaySigned?: boolean | null
  continuousDays?: number | null
  totalDays?: number | null
  todayPoints?: number | null
  nextPoints?: number | null
  nextBonusDays?: number | null
  monthSignedCount?: number | null
  monthDates?: string[] | null
}

export interface ProgressCell {
  index: number
  signed: boolean
  today: boolean
  bonus: boolean
}

export interface MonthCell {
  key: string
  day: number
  date: string
  signed: boolean
  today: boolean
}

/** 顶部规则文案：停用或没配置时返回空串，页面隐藏提示条。 */
export function ruleTip(rule: SignInRule | null | undefined): string {
  if (!rule || rule.enabled === false) {
    return ''
  }
  return String(rule.text || '')
}

/** 签到按钮：已签展示结果，未签展示能拿多少。 */
export function signButtonText(view: SignInView | null | undefined): string {
  if (!view) {
    return '立即签到'
  }
  if (view.todaySigned) {
    const points = Number(view.todayPoints ?? 0)
    return points > 0 ? `今日已签 · +${points} 积分` : '今日已签到'
  }
  const next = Number(view.nextPoints ?? 0)
  return next > 0 ? `立即签到 · +${next} 积分` : '立即签到'
}

/** 页面副标题：连续天数与累计天数两句话。 */
export function streakText(view: SignInView | null | undefined): string {
  const continuous = Math.max(0, Number(view?.continuousDays ?? 0))
  const total = Math.max(0, Number(view?.totalDays ?? 0))
  if (continuous <= 0 && total <= 0) {
    return '今天开始连签吧'
  }
  return `已连签 ${continuous} 天 · 累计 ${total} 天`
}

/**
 * 连签进度格：长度取规则里的 `cycleDays`（1~30），已签天数从 1 开始涂实。
 *
 * <p>「已签」按 `continuousDays` 与当前周期取模判断：连续第 8 天（周期 7）时，
 * 第 1 格重新点亮表示新周期开始；周期最后一格带奖励角标。
 */
export function progressCells(view: SignInView | null | undefined): ProgressCell[] {
  const cycleDays = Math.min(30, Math.max(0, Number(view?.rule?.cycleDays ?? 0)))
  if (cycleDays <= 0) {
    return []
  }
  const continuous = Math.max(0, Number(view?.continuousDays ?? 0))
  const signedToday = Boolean(view?.todaySigned)
  // 今天已签时当前格是 continuous 对应位置；未签时是「已连签几天」，格子不前进
  const filled = continuous <= 0 ? 0 : signedToday ? ((continuous - 1) % cycleDays) + 1 : (continuous % cycleDays)
  return Array.from({ length: cycleDays }, (_, i) => {
    const index = i + 1
    return {
      index,
      signed: index <= filled,
      today: signedToday && index === filled,
      bonus: index === cycleDays,
    }
  })
}

/** 距下一次周期奖励：「再连签 N 天再 +C」；没有周期奖励或已无下次时返回空串。 */
export function nextBonusHint(view: SignInView | null | undefined): string {
  const bonus = Number(view?.rule?.cycleBonus ?? 0)
  const days = Number(view?.nextBonusDays ?? 0)
  if (bonus <= 0 || days <= 0) {
    return ''
  }
  return `再连签 ${days} 天再 +${bonus} 积分`
}

/** 把 `2026-12-22` 解析成本地零点的年月日，不做时区换算。 */
function parseDay(date: string | null | undefined): { year: number; month: number; day: number } | null {
  const raw = String(date || '')
  const matched = /^(\d{4})-(\d{2})-(\d{2})$/.exec(raw)
  if (!matched) {
    return null
  }
  return { year: Number(matched[1]), month: Number(matched[2]), day: Number(matched[3]) }
}

/**
 * 本月日历：按周一起排（中国习惯），前置空格子补齐，最多 31 天。
 *
 * <p>`today` 由后端给（东八区自然日）；缺失时返回空数组，页面隐藏日历。
 */
export function monthGrid(view: SignInView | null | undefined): MonthCell[] {
  const anchor = parseDay(view?.today)
  if (!anchor) {
    return []
  }
  const signed = new Set((view?.monthDates || []).map(String))
  const daysInMonth = new Date(anchor.year, anchor.month, 0).getDate()
  const firstWeekday = new Date(anchor.year, anchor.month - 1, 1).getDay()
  // getDay(): 周日 0，周一 1 → 周一开头的前置空格数
  const leading = (firstWeekday + 6) % 7
  const cells: MonthCell[] = []
  for (let i = 0; i < leading; i += 1) {
    cells.push({ key: `blank-${i}`, day: 0, date: '', signed: false, today: false })
  }
  for (let day = 1; day <= daysInMonth; day += 1) {
    const date = `${anchor.year}-${String(anchor.month).padStart(2, '0')}-${String(day).padStart(2, '0')}`
    cells.push({
      key: date,
      day,
      date,
      signed: signed.has(date),
      today: day === anchor.day,
    })
  }
  return cells
}

/** 本月汇总：「本月已签 3 天」。 */
export function monthSummaryText(view: SignInView | null | undefined): string {
  const count = Math.max(0, Number(view?.monthSignedCount ?? 0))
  return `本月已签 ${count} 天`
}

/** 签到成功提示：带周期奖励时要说清楚多拿的那部分。 */
export function signToastText(points: number | null | undefined, bonus: number | null | undefined): string {
  const total = Math.max(0, Number(points ?? 0))
  const extra = Math.max(0, Number(bonus ?? 0))
  if (total <= 0) {
    return '签到成功'
  }
  return extra > 0 ? `签到成功，+${total} 积分（含连签奖励 +${extra}）` : `签到成功，+${total} 积分`
}
