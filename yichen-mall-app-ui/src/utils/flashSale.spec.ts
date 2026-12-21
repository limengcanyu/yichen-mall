import { describe, expect, it } from 'vitest'
import {
  countdownText,
  endingSoon,
  flashLinesOf,
  flashTitleOf,
  hasDiscount,
  remainingMs,
  savingLabel,
  savingOf,
} from './flashSale'

const NOW = new Date('2026-12-21T20:00:00').getTime()

describe('remainingMs', () => {
  it('按结束时间算剩余毫秒，已过期归零', () => {
    expect(remainingMs('2026-12-21T20:30:00', NOW)).toBe(30 * 60 * 1000)
    expect(remainingMs('2026-12-21T19:00:00', NOW)).toBe(0)
  })

  it('空值与非法值按已结束处理', () => {
    expect(remainingMs(null, NOW)).toBe(0)
    expect(remainingMs('not-a-date', NOW)).toBe(0)
  })

  it('兼容带空格的日期时间', () => {
    expect(remainingMs('2026-12-21 21:00:00', NOW)).toBe(60 * 60 * 1000)
  })
})

describe('countdownText', () => {
  it('超过一天显示天与小时', () => {
    expect(countdownText('2026-12-23T23:00:00', NOW)).toBe('距结束 2 天 3 小时')
  })

  it('小时级显示小时与分钟', () => {
    expect(countdownText('2026-12-21T23:12:00', NOW)).toBe('距结束 3 小时 12 分')
  })

  it('分钟级秒数补零', () => {
    expect(countdownText('2026-12-21T20:12:05', NOW)).toBe('距结束 12 分 05 秒')
  })

  it('超过 99 天的长期活动只显示进行中', () => {
    expect(countdownText('2099-12-31T23:59:59', NOW)).toBe('进行中')
  })

  it('结束时间已过显示已结束', () => {
    expect(countdownText('2026-12-21T19:59:59', NOW)).toBe('已结束')
  })
})

describe('endingSoon', () => {
  it('两小时内算即将结束', () => {
    expect(endingSoon('2026-12-21T21:00:00', NOW)).toBe(true)
    expect(endingSoon('2026-12-21T23:00:00', NOW)).toBe(false)
    expect(endingSoon('2026-12-21T19:00:00', NOW)).toBe(false)
  })
})

describe('hasDiscount / savingOf / savingLabel', () => {
  it('原价高于成交价才算折扣', () => {
    expect(hasDiscount(1499, 1299)).toBe(true)
    expect(hasDiscount(1499, 1499)).toBe(false)
    expect(hasDiscount(null, 1299)).toBe(false)
  })

  it('省额按两位小数并拒绝负数', () => {
    expect(savingOf(1499, 1299)).toBe(200)
    expect(savingOf(39, 29.9)).toBe(9.1)
    expect(savingOf(1299, 1499)).toBe(0)
  })

  it('已省文案，无折扣为空串', () => {
    expect(savingLabel(1499, 1299)).toBe('已省 ¥200')
    expect(savingLabel(1499, 1499)).toBe('')
  })
})

describe('flashLinesOf / flashTitleOf', () => {
  const sales = [
    {
      id: 2,
      name: '周末数码闪促',
      endTime: '2026-12-28T20:00:00',
      items: [
        { skuId: 1002, skuName: '晴空蓝', spuId: 101, spuName: '星辰 A3', originPrice: 1499, promoPrice: 1299 },
        { skuId: 1003, skuName: '午夜黑', spuId: 101, spuName: '星辰 A3', originPrice: 1699, promoPrice: 1699 },
      ],
    },
    {
      id: 3,
      name: '明日秒促',
      endTime: '2026-12-22T20:00:00',
      items: [{ skuId: 1023, skuName: '灰枣', spuId: 141, spuName: '蜜语灰枣', originPrice: 39, promoPrice: 29 }],
    },
  ]

  it('摊平明细、过滤同价与已结束，按结束时间升序', () => {
    const lines = flashLinesOf(sales, NOW)
    expect(lines.map(l => l.skuId)).toEqual([1023, 1002])
    expect(lines[1].saleName).toBe('周末数码闪促')
    expect(lines[0].endTime).toBe('2026-12-22T20:00:00')
  })

  it('已结束活动整体不出现', () => {
    const lines = flashLinesOf([{ id: 9, name: '过期', endTime: '2026-12-20T20:00:00', items: sales[1].items }], NOW)
    expect(lines).toEqual([])
  })

  it('标题取第一条活动名，空列表为空串', () => {
    expect(flashTitleOf(sales)).toBe('周末数码闪促')
    expect(flashTitleOf([])).toBe('')
  })
})
