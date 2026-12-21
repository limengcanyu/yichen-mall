import { describe, expect, it } from 'vitest'
import {
  nextTierOf,
  promotionNotice,
  promotionRowLabel,
  promotionTextOf,
  savedTextOf,
} from './promotion'

const PROMOTIONS = [
  {
    id: 1,
    name: '元旦满减',
    tiers: [
      { thresholdAmount: 200, discountAmount: 30, text: '满 200 减 30' },
      { thresholdAmount: 500, discountAmount: 80, text: '满 500 减 80' },
    ],
  },
]

describe('promotionTextOf / promotionRowLabel', () => {
  it('优先用服务端文案，缺失时按门槛与减免兜底', () => {
    expect(promotionTextOf({ text: '满 200 减 30' })).toBe('满 200 减 30')
    expect(promotionTextOf({ tierThreshold: '500.00', discount: 80 })).toBe('满 500 减 80')
    expect(promotionTextOf(null)).toBe('')
    expect(promotionTextOf({ tierThreshold: 500, discount: 0 })).toBe('')
  })

  it('金额行标签用活动名，缺省「满减活动」', () => {
    expect(promotionRowLabel({ name: '元旦满减' })).toBe('元旦满减')
    expect(promotionRowLabel(null)).toBe('满减活动')
  })
})

describe('nextTierOf / promotionNotice', () => {
  it('取「门槛大于商品额」的最低一档', () => {
    expect(nextTierOf(160, PROMOTIONS)).toEqual({ text: '满 200 减 30', threshold: 200, gap: 40 })
    expect(nextTierOf(260, PROMOTIONS)?.gap).toBe(240)
  })

  it('已过最高档或没有活动时不提示', () => {
    expect(nextTierOf(600, PROMOTIONS)).toBeNull()
    expect(nextTierOf(160, [])).toBeNull()
    expect(nextTierOf(160, null)).toBeNull()
  })

  it('命中档位时提示「已享…」', () => {
    expect(promotionNotice({ text: '满 200 减 30', discount: 30 }, 260, PROMOTIONS)).toBe(
      '已享满 200 减 30',
    )
  })

  it('未命中时提示「再买 ¥X 可享…」', () => {
    expect(promotionNotice(null, 160, PROMOTIONS)).toBe('再买 ¥40 可享「满 200 减 30」')
  })

  it('没有进行中的活动时不提示', () => {
    expect(promotionNotice(null, 160, [])).toBe('')
  })
})

describe('savedTextOf', () => {
  it('活动与券合计减免', () => {
    expect(savedTextOf(30, 10)).toBe('已省 ¥40')
    expect(savedTextOf('80.00', null)).toBe('已省 ¥80')
    expect(savedTextOf(30, 10, 20)).toBe('已省 ¥60')
    expect(savedTextOf(0, 0, 200)).toBe('已省 ¥200')
    expect(savedTextOf(0, 0)).toBe('')
  })
})
