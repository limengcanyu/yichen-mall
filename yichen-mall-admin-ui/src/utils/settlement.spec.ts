import { describe, expect, it } from 'vitest'
import {
  addDays,
  addMonths,
  canTransit,
  daysBetween,
  formatDateTime,
  lastMonth,
  listStats,
  minusOneDay,
  monthBounds,
  parseMonth,
  partialHint,
  periodText,
  ratePercent,
  recentMonths,
  settlementSentence,
  statusLabel,
  statusTone,
  validatePeriod,
  type SettlementLike,
} from './settlement'

const view: SettlementLike = {
  periodStart: '2026-11-01',
  periodEnd: '2026-12-01',
  orderCount: 12,
  gmv: '35999.00',
  refundCount: 1,
  refundAmount: '3999.00',
  netGmv: '32000.00',
  commissionRate: '0.0200',
  commissionAmount: '640.00',
  settleAmount: '31360.00',
}

describe('settlement 月份与区间', () => {
  it('解析合法月份、拒绝非法', () => {
    expect(parseMonth('2026-11')).toEqual({ year: 2026, month: 11 })
    expect(parseMonth('2026-13')).toBeNull()
    expect(parseMonth('2026-1')).toBeNull()
    expect(parseMonth(null)).toBeNull()
  })

  it('月份加减跨年', () => {
    expect(addMonths('2026-12', 1)).toBe('2027-01')
    expect(addMonths('2026-01', -1)).toBe('2025-12')
    expect(addMonths('bad', 1)).toBe('')
  })

  it('整月闭开区间', () => {
    expect(monthBounds('2026-11')).toEqual({ start: '2026-11-01', end: '2026-12-01' })
    expect(monthBounds('2026-12')).toEqual({ start: '2026-12-01', end: '2027-01-01' })
    expect(monthBounds('2026-13')).toEqual({ start: '', end: '' })
  })

  it('默认上一个自然月与最近 N 个月', () => {
    expect(lastMonth('2026-12-24')).toBe('2026-11')
    expect(lastMonth('2026-01-05')).toBe('2025-12')
    expect(recentMonths('2026-12-24', 3)).toEqual(['2026-11', '2026-10', '2026-09'])
    expect(recentMonths('2026-12-24', 0)).toEqual([])
  })

  it('日期加减与区间展示', () => {
    expect(minusOneDay('2026-12-01')).toBe('2026-11-30')
    expect(minusOneDay('2026-01-01')).toBe('2025-12-31')
    expect(addDays('2026-11-30', 1)).toBe('2026-12-01')
    expect(periodText('2026-11-01', '2026-12-01')).toBe('2026-11-01 ~ 2026-11-30')
    expect(periodText('', '')).toBe('—')
    expect(daysBetween('2026-11-01', '2026-12-01')).toBe(30)
    expect(daysBetween('bad', '2026-12-01')).toBe(0)
  })
})

describe('settlement 展示与状态', () => {
  it('佣金率转百分比', () => {
    expect(ratePercent('0.0200')).toBe('2.00')
    expect(ratePercent(0)).toBe('0.00')
    expect(ratePercent('abc')).toBe('0.00')
  })

  it('状态文案与配色', () => {
    expect(statusLabel(0)).toBe('待确认')
    expect(statusLabel(1)).toBe('已确认')
    expect(statusLabel(2)).toBe('已作废')
    expect(statusLabel(9)).toBe('未知')
    expect(statusTone(0)).toBe('warn')
    expect(statusTone(1)).toBe('ok')
    expect(statusTone(2)).toBe('muted')
    expect(canTransit(0)).toBe(true)
    expect(canTransit(1)).toBe(false)
    expect(canTransit(2)).toBe(false)
  })

  it('一句话结论把五个数串起来', () => {
    const sentence = settlementSentence(view)
    expect(sentence).toContain('2026-11-01 ~ 2026-11-30')
    expect(sentence).toContain('共 12 单')
    expect(sentence).toContain('GMV ¥35,999.00')
    expect(sentence).toContain('退款 1 单 ¥3,999.00')
    expect(sentence).toContain('净额 ¥32,000.00')
    expect(sentence).toContain('2.00% 抽佣 ¥640.00')
    expect(sentence).toContain('应结 ¥31,360.00')
  })

  it('零佣金与无退款时换说法', () => {
    const sentence = settlementSentence({
      ...view,
      refundCount: 0,
      refundAmount: '0.00',
      commissionRate: '0.0000',
      commissionAmount: '0.00',
    })
    expect(sentence).toContain('无退款')
    expect(sentence).not.toContain('抽佣')
  })

  it('时间格式化：ISO 转日期 时:分', () => {
    expect(formatDateTime('2026-12-24T16:00:38')).toBe('2026-12-24 16:00')
    expect(formatDateTime('')).toBe('—')
    expect(formatDateTime(null)).toBe('—')
  })

  it('partial 才提示区间没走完', () => {
    expect(partialHint(view)).toBe('')
    expect(partialHint({ ...view, partial: true })).toContain('快照')
  })

  it('列表汇总只按传入行统计', () => {
    const stats = listStats([
      { ...view, id: 1, settleNo: 'ST1', status: 0, partial: true },
      { ...view, id: 2, settleNo: 'ST2', status: 1, settleAmount: '31360.00', settledAt: '2026-12-02 10:00:00' },
      { ...view, id: 3, settleNo: 'ST3', status: 1, settleAmount: '1000.00', settledAt: '2026-12-05 09:00:00' },
      { ...view, id: 4, settleNo: 'ST4', status: 2, settledAt: '2026-12-03 09:00:00' },
    ])
    expect(stats.count).toBe(4)
    expect(stats.pending).toBe(1)
    expect(stats.confirmed).toBe(2)
    expect(stats.voided).toBe(1)
    expect(stats.activeSettle).toBeCloseTo(63720, 2)
    expect(stats.partial).toBe(1)
    expect(stats.lastActionAt).toBe('2026-12-05 09:00:00')
  })
})

describe('settlement 前端预校验', () => {
  const today = '2026-12-24'

  it('正常区间放行', () => {
    expect(validatePeriod({ start: '2026-11-01', end: '2026-12-01', today })).toBe('')
  })

  it('空值、倒挂、过长、超出明天逐条拦下', () => {
    expect(validatePeriod({ start: '', end: '', today })).toBe('请选择结算区间')
    expect(validatePeriod({ start: '2026-12-01', end: '2026-12-01', today })).toBe(
      '开始日期必须早于结束日期',
    )
    expect(validatePeriod({ start: '2025-01-01', end: '2026-12-01', today })).toBe(
      '结算区间最长 366 天',
    )
    expect(validatePeriod({ start: '2026-12-01', end: '2026-12-26', today })).toBe(
      '结束日期不能晚于明天',
    )
    expect(validatePeriod({ start: '2026-12-01', end: '2026-12-25', today })).toBe('')
  })
})
