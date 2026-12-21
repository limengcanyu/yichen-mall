import { describe, expect, it } from 'vitest'
import {
  claimedPercent,
  daysLeft,
  faceOf,
  periodState,
  periodTagType,
  periodText,
  ruleOf,
  trimNumber,
  validDiscountRate,
} from './couponAdmin'

const NOW = new Date('2026-12-21T10:00:00').getTime()
const DAY = 24 * 60 * 60 * 1000

describe('trimNumber / faceOf / ruleOf', () => {
  it('去尾 0', () => {
    expect(trimNumber('50.00')).toBe('50')
    expect(trimNumber(8.5)).toBe('8.5')
    expect(trimNumber(null)).toBe('0')
  })

  it('优先用服务端文案，本地兜底', () => {
    expect(faceOf({ type: 1, faceText: '¥10' })).toBe('¥10')
    expect(faceOf({ type: 1, discountAmount: 50 })).toBe('¥50')
    expect(faceOf({ type: 2, discountRate: 0.85 })).toBe('8.5折')
    expect(ruleOf({ thresholdAmount: 500 })).toBe('满 ¥500 可用')
    expect(ruleOf({ thresholdAmount: 0 })).toBe('无门槛')
  })
})

describe('periodState', () => {
  it('按时间判定三种状态', () => {
    expect(periodState(new Date(NOW + DAY).toISOString(), new Date(NOW + 5 * DAY).toISOString(), NOW)).toBe(
      '未开始',
    )
    expect(periodState(new Date(NOW - DAY).toISOString(), new Date(NOW + DAY).toISOString(), NOW)).toBe(
      '领取中',
    )
    expect(periodState(new Date(NOW - 5 * DAY).toISOString(), new Date(NOW - DAY).toISOString(), NOW)).toBe(
      '已结束',
    )
  })

  it('时间缺失时按领取中兜底', () => {
    expect(periodState(undefined, undefined, NOW)).toBe('领取中')
  })

  it('兼容后端 yyyy-MM-dd HH:mm:ss', () => {
    expect(periodState('2026-12-01 00:00:00', '2026-12-31 23:59:59', NOW)).toBe('领取中')
  })
})

describe('claimedPercent', () => {
  it('向上取整且不超过 100', () => {
    expect(claimedPercent(0, 1000)).toBe(0)
    expect(claimedPercent(1, 1000)).toBe(1)
    expect(claimedPercent(999, 1000)).toBe(100)
    expect(claimedPercent(1200, 1000)).toBe(100)
    expect(claimedPercent(5, 0)).toBe(0)
  })
})

describe('periodTagType / periodText', () => {
  it('标签配色随状态', () => {
    expect(periodTagType('领取中')).toBe('success')
    expect(periodTagType('已结束')).toBe('info')
    expect(periodTagType('未开始')).toBe('primary')
  })

  it('区间文案压缩到分钟', () => {
    expect(periodText('2026-12-21T00:00:00', '2027-01-31T23:59:59')).toBe(
      '2026-12-21 00:00 ~ 2027-01-31 23:59',
    )
    expect(periodText()).toBe('— ~ —')
  })
})

describe('validDiscountRate / daysLeft', () => {
  it('折扣率必须严格在 0 和 1 之间', () => {
    expect(validDiscountRate(0.85)).toBe(true)
    expect(validDiscountRate(1)).toBe(false)
    expect(validDiscountRate(0)).toBe(false)
    expect(validDiscountRate(null)).toBe(false)
  })

  it('剩余天数按天向上取整', () => {
    expect(daysLeft(new Date(NOW + DAY / 2).toISOString(), NOW)).toBe(1)
    expect(daysLeft(new Date(NOW + 3 * DAY).toISOString(), NOW)).toBe(3)
    expect(daysLeft(new Date(NOW - DAY).toISOString(), NOW)).toBeLessThanOrEqual(0)
  })
})
