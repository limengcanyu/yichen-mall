import { describe, expect, it } from 'vitest'
import {
  monthGrid,
  monthSummaryText,
  nextBonusHint,
  progressCells,
  ruleTip,
  signButtonText,
  signToastText,
  streakText,
  type SignInView,
} from './signIn'

const rule = { enabled: true, basePoints: 5, cycleDays: 7, cycleBonus: 20, maxDailyPoints: 25, text: '每天签到 +5 积分，连签 7 天再 +20' }

function view(patch: Partial<SignInView> = {}): SignInView {
  return {
    rule,
    today: '2026-12-22',
    todaySigned: false,
    continuousDays: 0,
    totalDays: 0,
    todayPoints: 0,
    nextPoints: 5,
    nextBonusDays: 6,
    monthSignedCount: 0,
    monthDates: [],
    ...patch,
  }
}

describe('ruleTip', () => {
  it('有启用规则时返回后端文案', () => {
    expect(ruleTip(rule)).toBe('每天签到 +5 积分，连签 7 天再 +20')
  })

  it('停用或缺失返回空串', () => {
    expect(ruleTip({ ...rule, enabled: false })).toBe('')
    expect(ruleTip(null)).toBe('')
  })
})

describe('signButtonText', () => {
  it('未签时展示可得积分', () => {
    expect(signButtonText(view())).toBe('立即签到 · +5 积分')
  })

  it('已签时展示实发积分', () => {
    expect(signButtonText(view({ todaySigned: true, todayPoints: 25, continuousDays: 7 }))).toBe(
      '今日已签 · +25 积分',
    )
  })

  it('没有面板时给基础文案', () => {
    expect(signButtonText(null)).toBe('立即签到')
  })

  it('已签但积分为 0（积分关闭）', () => {
    expect(signButtonText(view({ todaySigned: true, todayPoints: 0 }))).toBe('今日已签到')
  })
})

describe('streakText', () => {
  it('没有记录时的引导', () => {
    expect(streakText(view())).toBe('今天开始连签吧')
  })

  it('有记录时展示连签与累计', () => {
    expect(streakText(view({ continuousDays: 3, totalDays: 8 }))).toBe('已连签 3 天 · 累计 8 天')
  })
})

describe('progressCells', () => {
  it('未签时按已连签天数涂实', () => {
    const cells = progressCells(view({ continuousDays: 3 }))
    expect(cells).toHaveLength(7)
    expect(cells.filter(c => c.signed)).toHaveLength(3)
    expect(cells[6].bonus).toBe(true)
    expect(cells.some(c => c.today)).toBe(false)
  })

  it('今天已签时当前格高亮', () => {
    const cells = progressCells(view({ todaySigned: true, continuousDays: 3 }))
    expect(cells.filter(c => c.signed)).toHaveLength(3)
    expect(cells[2].today).toBe(true)
  })

  it('满一轮时最后一格高亮', () => {
    const cells = progressCells(view({ todaySigned: true, continuousDays: 7 }))
    expect(cells[6].signed).toBe(true)
    expect(cells[6].today).toBe(true)
  })

  it('进入下一轮时从头点亮', () => {
    const cells = progressCells(view({ todaySigned: true, continuousDays: 8 }))
    expect(cells.filter(c => c.signed)).toHaveLength(1)
    expect(cells[0].today).toBe(true)
  })

  it('昨天刚满一轮、今天未签时本轮为空', () => {
    const cells = progressCells(view({ todaySigned: false, continuousDays: 7 }))
    expect(cells.filter(c => c.signed)).toHaveLength(0)
  })

  it('没有周期时返回空', () => {
    expect(progressCells(view({ rule: { ...rule, cycleDays: 0 } }))).toEqual([])
    expect(progressCells(null)).toEqual([])
  })

  it('周期上限 30 天', () => {
    expect(progressCells(view({ rule: { ...rule, cycleDays: 40 } }))).toHaveLength(30)
  })
})

describe('nextBonusHint', () => {
  it('有周期奖励时倒计时', () => {
    expect(nextBonusHint(view())).toBe('再连签 6 天再 +20 积分')
  })

  it('没有周期奖励返回空串', () => {
    expect(nextBonusHint(view({ rule: { ...rule, cycleBonus: 0 } }))).toBe('')
    expect(nextBonusHint(null)).toBe('')
  })
})

describe('monthGrid', () => {
  it('按周一起排，前置空格补齐', () => {
    // 2026-12-01 是周二 → 前面 1 个空格
    const cells = monthGrid(view({ today: '2026-12-22', monthDates: ['2026-12-01', '2026-12-22'] }))
    expect(cells[0].day).toBe(0)
    expect(cells[1].day).toBe(1)
    expect(cells[1].signed).toBe(true)
    const todayCell = cells.find(c => c.today)
    expect(todayCell?.day).toBe(22)
    expect(todayCell?.signed).toBe(true)
    expect(cells.filter(c => c.day > 0)).toHaveLength(31)
  })

  it('月末天数按月份算（2 月 28 天）', () => {
    const cells = monthGrid(view({ today: '2026-02-10', monthDates: [] }))
    expect(cells.filter(c => c.day > 0)).toHaveLength(28)
  })

  it('没有 today 时返回空数组', () => {
    expect(monthGrid(view({ today: null }))).toEqual([])
    expect(monthGrid(null)).toEqual([])
  })
})

describe('monthSummaryText', () => {
  it('本月已签天数', () => {
    expect(monthSummaryText(view({ monthSignedCount: 3 }))).toBe('本月已签 3 天')
    expect(monthSummaryText(null)).toBe('本月已签 0 天')
  })
})

describe('signToastText', () => {
  it('普通签到', () => {
    expect(signToastText(5, 0)).toBe('签到成功，+5 积分')
  })

  it('含连签奖励要说清楚', () => {
    expect(signToastText(25, 20)).toBe('签到成功，+25 积分（含连签奖励 +20）')
  })

  it('没发积分时只说签到成功', () => {
    expect(signToastText(0, 0)).toBe('签到成功')
  })
})
