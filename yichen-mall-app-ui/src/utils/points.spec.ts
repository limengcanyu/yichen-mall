import { describe, expect, it } from 'vitest'
import {
  availableShortText,
  availableText,
  clampPoints,
  growthGapText,
  levelProgress,
  logAmountText,
  logTone,
  LOG_FILTERS,
  normalizePoints,
  pointsWriteOffText,
  rateLabel,
  rateOf,
  switchTip,
  yuanOf,
} from './points'

const view = (patch = {}) => ({
  points: 5000,
  lockedPoints: 0,
  availablePoints: 5000,
  growth: 3000,
  rate: 100,
  enabled: true,
  levelCode: 'SILVER',
  levelName: '银卡会员',
  pointRate: '1.2',
  nextGrowthMin: 5000,
  nextLevelName: '金卡会员',
  ...patch,
})

describe('points 换算', () => {
  it('比率缺失时回落 100 分抵 1 元', () => {
    expect(rateOf(null)).toBe(100)
    expect(rateOf({ rate: 0 })).toBe(100)
    expect(yuanOf(1000, 100)).toBe(10)
    expect(yuanOf(1250, 100)).toBe(12.5)
    expect(yuanOf(0, 100)).toBe(0)
  })

  it('可用积分文案带抵扣金额', () => {
    expect(availableText(view())).toBe('可用 5000 积分 ≈ 抵 ¥50.00')
    expect(availableText(view({ availablePoints: 0 }))).toBe('暂无可用积分')
    expect(availableShortText(view())).toBe('可用 5000 分 ≈ ¥50.00')
    expect(availableShortText(view({ availablePoints: null }))).toBe('暂无可用积分')
  })

  it('积分取整到 ratio 的整数倍', () => {
    expect(normalizePoints(1250, 100)).toBe(1200)
    expect(normalizePoints(99, 100)).toBe(0)
    expect(normalizePoints(null, 100)).toBe(0)
    expect(clampPoints(9999, 5000, 100)).toBe(5000)
    expect(clampPoints(1200, 5000, 100)).toBe(1200)
    expect(clampPoints(1200, 0, 100)).toBe(0)
  })

  it('抵扣行文案', () => {
    expect(pointsWriteOffText(1000, 100)).toBe('1000 积分抵 ¥10.00')
    expect(pointsWriteOffText(0, 100)).toBe('')
  })
})

describe('points 开关提示', () => {
  it('可用时无提示', () => {
    expect(switchTip(view(), { maxPoints: 5000 })).toBe('')
  })

  it('关闭 / 无积分 / 上限为 0 各有文案', () => {
    expect(switchTip(view({ enabled: false }), { maxPoints: 5000 })).toBe('积分功能未开启')
    expect(switchTip(view({ availablePoints: 0 }), { maxPoints: 0 })).toBe('暂无可用积分')
    expect(switchTip(view(), { maxPoints: 0 })).toBe('本单金额过低，不可使用积分')
  })
})

describe('points 等级与流水', () => {
  it('进度按本档到下一档计算', () => {
    expect(levelProgress(3000, 1000, 5000)).toBe(50)
    expect(levelProgress(0, 0, 1000)).toBe(0)
    expect(levelProgress(30000, 20000, null)).toBe(100)
  })

  it('升档缺口文案', () => {
    expect(growthGapText(3000, 5000, '金卡会员')).toBe('再获得 2000 成长值升级「金卡会员」')
    expect(growthGapText(6000, null, null)).toBe('')
  })

  it('倍率与流水金额', () => {
    expect(rateLabel('1.20')).toBe('1.2 倍')
    expect(logAmountText(3989)).toBe('+3989')
    expect(logAmountText(-1000)).toBe('-1000')
    expect(logAmountText(0)).toBe('0')
  })

  it('进账/出账色调与筛选胶囊', () => {
    expect(logTone(1)).toBe('in')
    expect(logTone(3)).toBe('in')
    expect(logTone(5)).toBe('in')
    expect(logTone(6)).toBe('in')
    expect(logTone(2)).toBe('out')
    expect(logTone(7)).toBe('out')
    expect(logTone(4)).toBe('out')
    expect(LOG_FILTERS.map(f => f.label)).toEqual([
      '全部',
      '获取',
      '评价奖励',
      '签到奖励',
      '积分兑换',
      '抵扣',
      '退回',
      '扣回',
    ])
  })
})
