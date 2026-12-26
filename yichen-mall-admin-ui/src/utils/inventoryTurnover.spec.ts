import { describe, expect, it } from 'vitest'
import {
  amountOrDash,
  barHeights,
  dailyAvgText,
  daysLabel,
  legendOf,
  maxMonthSold,
  missingCostHint,
  statePercent,
  stateTagType,
  stateTextOf,
  stateTone,
  stockPairText,
  turnoverText,
  type MonthPointLike,
} from './inventoryTurnover'

function point(month: string, soldQty: number): MonthPointLike {
  return { month, label: `${Number(month.slice(5))}月`, soldQty }
}

describe('stateTone / stateTagType / stateTextOf', () => {
  it('五个状态各归各的色调，未知回落正常', () => {
    expect(stateTone('NORMAL')).toBe('normal')
    expect(stateTone('SLOW')).toBe('slow')
    expect(stateTone('DEAD')).toBe('dead')
    expect(stateTone('ZERO')).toBe('zero')
    expect(stateTone('EMPTY')).toBe('empty')
    expect(stateTone('')).toBe('normal')
    expect(stateTone(null)).toBe('normal')
    expect(stateTone('slow')).toBe('slow')
  })

  it('胶囊类型：呆滞与零动销为 danger，慢销 warning，无库存 info', () => {
    expect(stateTagType('NORMAL')).toBe('success')
    expect(stateTagType('SLOW')).toBe('warning')
    expect(stateTagType('DEAD')).toBe('danger')
    expect(stateTagType('ZERO')).toBe('danger')
    expect(stateTagType('EMPTY')).toBe('info')
  })

  it('文案优先用后端 stateLabel，缺失按状态码兜底', () => {
    expect(stateTextOf('DEAD', '呆滞')).toBe('呆滞')
    expect(stateTextOf('DEAD')).toBe('呆滞')
    expect(stateTextOf('ZERO')).toBe('零动销')
    expect(stateTextOf('EMPTY')).toBe('无库存')
    expect(stateTextOf('SLOW')).toBe('慢销')
    expect(stateTextOf('NORMAL')).toBe('正常')
  })
})

describe('amountOrDash', () => {
  it('缺价渲染 —，有价千分位两位小数，0 仍渲染 0.00', () => {
    expect(amountOrDash(null)).toBe('—')
    expect(amountOrDash(undefined)).toBe('—')
    expect(amountOrDash(0)).toBe('0.00')
    expect(amountOrDash(2178008.5)).toBe('2,178,008.50')
  })
})

describe('turnoverText', () => {
  it('null 为 —，超过 9999 天折叠，其余原样', () => {
    expect(turnoverText(null)).toBe('—')
    expect(turnoverText(undefined)).toBe('—')
    expect(turnoverText(30)).toBe('30 天')
    expect(turnoverText(45630.1)).toBe('9999+ 天')
    expect(turnoverText(Number.NaN)).toBe('—')
  })
})

describe('dailyAvgText / daysLabel', () => {
  it('日均保留 2 位，区间只认 30/90/180', () => {
    expect(dailyAvgText(0.0333)).toBe('0.03')
    expect(dailyAvgText(null)).toBe('0.00')
    expect(daysLabel(30)).toBe('近 30 天')
    expect(daysLabel(180)).toBe('近 180 天')
    expect(daysLabel(45)).toBe('近 90 天')
  })
})

describe('stockPairText / statePercent', () => {
  it('锁定为 0 只显示可用，占比按 1 位小数且不除零', () => {
    expect(stockPairText(595, 0)).toBe('595')
    expect(stockPairText(595, 2)).toBe('595 / 2')
    expect(stockPairText(null, null)).toBe('0')
    expect(statePercent(1, 4)).toBe(25)
    expect(statePercent(1, 3)).toBe(33.3)
    expect(statePercent(0, 0)).toBe(0)
  })
})

describe('maxMonthSold / barHeights', () => {
  it('全 0 时没有柱子（空态而不是一排 8%）', () => {
    const points = [point('2026-10', 0), point('2026-11', 0), point('2026-12', 0)]
    expect(maxMonthSold(points)).toBe(0)
    expect(barHeights(points)).toEqual([0, 0, 0])
  })

  it('有销量时最高柱 100%，小销量最低 8%，空月为 0', () => {
    const points = [point('2026-10', 0), point('2026-11', 1), point('2026-12', 50)]
    expect(maxMonthSold(points)).toBe(50)
    expect(barHeights(points)).toEqual([0, 8, 100])
  })

  it('非数字销量按 0 处理，不渲染 NaN 高度', () => {
    const points = [{ month: '2026-12', label: '12月', soldQty: Number.NaN }]
    expect(maxMonthSold(points)).toBe(0)
    expect(barHeights(points)).toEqual([0])
  })
})

describe('missingCostHint / legendOf', () => {
  it('0 个缺价不占位，否则给指引文案', () => {
    expect(missingCostHint(0)).toBe('')
    expect(missingCostHint(null)).toBe('')
    expect(missingCostHint(2)).toContain('2 个规格未维护成本价')
  })

  it('图例过滤 0 个 SKU 的桶', () => {
    expect(
      legendOf([
        { state: 'NORMAL', skuCount: 0 },
        { state: 'DEAD', skuCount: 4 },
        { state: 'ZERO', skuCount: 21 },
      ]).map(bucket => bucket.state),
    ).toEqual(['DEAD', 'ZERO'])
  })
})
