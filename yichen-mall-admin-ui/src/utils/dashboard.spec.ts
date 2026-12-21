import { describe, expect, it } from 'vitest'
import {
  changeClass,
  changeText,
  dayLabel,
  formatRate,
  normalizeDays,
  rankClass,
  stockClass,
  trendBarHeight,
} from './dashboard'

describe('normalizeDays', () => {
  it('只接受 1/7/30', () => {
    expect(normalizeDays(1)).toBe(1)
    expect(normalizeDays(7)).toBe(7)
    expect(normalizeDays(30)).toBe(30)
    expect(normalizeDays('30')).toBe(30)
  })

  it('非法值回落 7', () => {
    expect(normalizeDays(5)).toBe(7)
    expect(normalizeDays(0)).toBe(7)
    expect(normalizeDays(null)).toBe(7)
    expect(normalizeDays(undefined)).toBe(7)
    expect(normalizeDays('abc')).toBe(7)
  })
})

describe('changeText / changeClass', () => {
  it('上期为 0 显示破折号', () => {
    expect(changeText(null)).toBe('—')
    expect(changeText(undefined)).toBe('—')
    expect(changeText(Number.NaN)).toBe('—')
    expect(changeClass(null)).toBe('flat')
  })

  it('正负号与一位小数', () => {
    expect(changeText(12.5)).toBe('+12.5%')
    expect(changeText(-4.2)).toBe('-4.2%')
    expect(changeText(0)).toBe('0.0%')
  })

  it('配色按涨跌', () => {
    expect(changeClass(1)).toBe('up')
    expect(changeClass(-1)).toBe('down')
    expect(changeClass(0)).toBe('flat')
  })
})

describe('formatRate', () => {
  it('保留一位小数并补百分号', () => {
    expect(formatRate(81.3)).toBe('81.3%')
    expect(formatRate(0)).toBe('0.0%')
    expect(formatRate('12.34')).toBe('12.3%')
    expect(formatRate(null)).toBe('0.0%')
  })
})

describe('trendBarHeight', () => {
  it('按最大值归一', () => {
    expect(trendBarHeight(50, 100)).toBe('50%')
    expect(trendBarHeight(100, 100)).toBe('100%')
  })

  it('空数据留 2% 基线，超过上限截到 100%', () => {
    expect(trendBarHeight(0, 100)).toBe('2%')
    expect(trendBarHeight(10, 0)).toBe('2%')
    expect(trendBarHeight(200, 100)).toBe('100%')
    expect(trendBarHeight(null, null)).toBe('2%')
  })
})

describe('dayLabel', () => {
  it('今天特殊处理，其余月/日', () => {
    expect(dayLabel('2026-12-21', '2026-12-21')).toBe('今天')
    expect(dayLabel('2026-12-20', '2026-12-21')).toBe('12/20')
    expect(dayLabel('', '2026-12-21')).toBe('')
  })
})

describe('rankClass', () => {
  it('前三名有专属配色', () => {
    expect(rankClass(0)).toBe('gold')
    expect(rankClass(1)).toBe('silver')
    expect(rankClass(2)).toBe('bronze')
    expect(rankClass(3)).toBe('')
  })
})

describe('stockClass', () => {
  it('断货 / 紧张 / 其余', () => {
    expect(stockClass(0)).toBe('out')
    expect(stockClass(-1)).toBe('out')
    expect(stockClass(3)).toBe('low')
    expect(stockClass(10)).toBe('warn')
    expect(stockClass('x')).toBe('out')
  })
})
