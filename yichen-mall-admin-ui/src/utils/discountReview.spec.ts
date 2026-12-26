import { describe, expect, it } from 'vitest'
import type { DiscountBucket, DiscountPoint, DiscountSummary } from '../api'
import {
  LAYER_KEYS,
  amountOrDash,
  amountText,
  barHeights,
  daysTextOf,
  layerEmptyOf,
  layerRowsOf,
  layerStripsOf,
  liftText,
  percentText,
  pointTipOf,
  shareOf,
  sourceEmptyHint,
  sourceRowsOf,
  stackingRowsOf,
  typeLabelOf,
} from './discountReview'

function summary(over: Partial<DiscountSummary> = {}): DiscountSummary {
  return {
    days: 30,
    label: '近 30 天',
    start: '2026-11-26 18:30',
    end: '2026-12-26 18:30',
    orderCount: 42,
    originalAmount: 32800,
    goodsAmount: 30100,
    flashAmount: 2700,
    promotionAmount: 1600,
    couponAmount: 900,
    pointAmount: 260,
    discountAmount: 5460,
    discountRate: 16.65,
    freightAmount: 0,
    payAmount: 27340,
    netPayAmount: 26890,
    aov: 640.24,
    discountOrderCount: 31,
    discountOrderRate: 73.81,
    baseOrderCount: 11,
    baseAov: 480,
    goodsAov: 800.65,
    liftRate: 66.8,
    ...over,
  }
}

function point(over: Partial<DiscountPoint> = {}): DiscountPoint {
  return {
    date: '2026-12-26',
    label: '12-26',
    orderCount: 3,
    originalAmount: 2400,
    discountAmount: 400,
    discountRate: 16.67,
    ...over,
  }
}

function bucket(layers: number, over: Partial<DiscountBucket> = {}): DiscountBucket {
  return { layers, label: layers === 0 ? '无让利' : `${layers} 层`, orderCount: 0, rate: null, discountAmount: 0, ...over }
}

describe('discountReview 纯函数', () => {
  it('daysTextOf 只拼三档', () => {
    expect(daysTextOf(7)).toBe('近 7 天')
    expect(daysTextOf(90)).toBe('近 90 天')
  })

  it('layerRowsOf 按固定顺序给出四层金额与占原价的比例', () => {
    const rows = layerRowsOf(summary())
    expect(rows.map(row => row.key)).toEqual([...LAYER_KEYS])
    expect(rows[0].label).toBe('限时折扣')
    expect(rows[0].amount).toBe(2700)
    // 2700 / 32800 = 8.23%
    expect(rows[0].share).toBeCloseTo(8.23, 2)
    // 260 / 32800 = 0.79%
    expect(rows[3].share).toBeCloseTo(0.79, 2)
  })

  it('layerRowsOf 没有数据时返回空数组', () => {
    expect(layerRowsOf(null)).toEqual([])
  })

  it('shareOf 分母为 0 或空时返回 null 而不是 0', () => {
    expect(shareOf(100, 0)).toBeNull()
    expect(shareOf(null, 100)).toBeNull()
    expect(shareOf(100, null)).toBeNull()
    expect(shareOf(25, 100)).toBe(25)
  })

  it('layerEmptyOf 只有让利合计为 0 或没有数据时为真', () => {
    expect(layerEmptyOf(null)).toBe(true)
    expect(layerEmptyOf(summary({ discountAmount: 0 }))).toBe(true)
    expect(layerEmptyOf(summary())).toBe(false)
  })

  it('layerStripsOf 过滤掉 0 占比的段', () => {
    const strips = layerStripsOf(summary({ couponAmount: 0, pointAmount: 0 }))
    expect(strips.map(item => item.key)).toEqual(['flash', 'promotion'])
    expect(layerStripsOf(summary({ discountAmount: 0 }))).toEqual([])
  })

  it('barHeights 按最大让利率等比，全 0 时不画柱', () => {
    expect(barHeights([point({ discountRate: 10 }), point({ discountRate: 20 })])).toEqual([50, 100])
    expect(barHeights([point({ discountRate: 0 }), point({ discountRate: null })])).toEqual([0, 0])
    // 有值但极小的柱子保底 4，避免细到看不见
    expect(barHeights([point({ discountRate: 0.5 }), point({ discountRate: 50 })])).toEqual([4, 100])
  })

  it('stackingRowsOf 缺桶补 0 且恒 5 行', () => {
    const rows = stackingRowsOf([
      bucket(0, { orderCount: 11, rate: 28.21 }),
      bucket(1, { orderCount: 21, rate: 53.85 }),
    ])
    expect(rows).toHaveLength(5)
    expect(rows[0].label).toBe('无让利')
    expect(rows[1].label).toBe('1 层')
    expect(rows[3].orderCount).toBe(0)
    expect(rows[3].rate).toBeNull()
    expect(stackingRowsOf(undefined)).toHaveLength(5)
  })

  it('sourceRowsOf 容忍空返回值', () => {
    expect(sourceRowsOf(undefined)).toEqual([])
    expect(sourceRowsOf([])).toEqual([])
  })

  it('percentText / amountText / amountOrDash 对空值统一渲染 —', () => {
    expect(percentText(null)).toBe('—')
    expect(percentText(undefined)).toBe('—')
    expect(percentText(16.65)).toBe('16.65%')
    expect(amountText(null)).toBe('—')
    expect(amountText(5460)).toBe('5,460.00')
    expect(amountText(57082)).toBe('57,082.00')
    expect(amountOrDash(null)).toBe('—')
    expect(amountOrDash(0)).toBe('¥0.00')
    expect(amountOrDash(57082.5)).toBe('¥57,082.50')
  })

  it('liftText 正数带加号、负数原样、空值 —', () => {
    expect(liftText(66.8)).toBe('+66.80%')
    expect(liftText(-12.5)).toBe('-12.50%')
    expect(liftText(null)).toBe('—')
  })

  it('pointTipOf 把日期、让利率、让利额与单数拼成一句', () => {
    expect(pointTipOf(point())).toBe('2026-12-26 · 让利率 16.67% · 让 ¥400.00 · 3 单')
    expect(pointTipOf(point({ discountRate: null, orderCount: 0 }))).toContain('让利率 —')
  })

  it('typeLabelOf / sourceEmptyHint 覆盖四类并给未知值兜底', () => {
    expect(typeLabelOf('promotion')).toBe('满减活动')
    expect(typeLabelOf('unknown')).toBe('unknown')
    expect(sourceEmptyHint('coupon')).toBe('本期没有订单使用优惠券')
    expect(sourceEmptyHint('unknown')).toBe('本期没有该类让利')
  })
})
