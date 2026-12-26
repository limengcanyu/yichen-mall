import { describe, expect, it } from 'vitest'
import {
  barPct,
  barTitle,
  currentMonthKey,
  directionLabel,
  emptyPoint,
  fillMonths,
  historyLimitText,
  historySummary,
  maxQty,
  monthKeys,
  monthLabel,
  netTone,
  rankingSubtitle,
  signedQty,
  trendTotals,
  type TrendPointLike,
} from './stocktakeTrend'

function point(month: string, patch: Partial<TrendPointLike> = {}): TrendPointLike {
  return { ...emptyPoint(month), ...patch }
}

describe('stocktakeTrend', () => {
  it('monthLabel 把 yyyy-MM 转成 N月，非法格式返回空串', () => {
    expect(monthLabel('2026-01')).toBe('1月')
    expect(monthLabel('2026-12')).toBe('12月')
    expect(monthLabel('2026-1')).toBe('')
    expect(monthLabel('')).toBe('')
  })

  it('monthKeys 以终点月往前取满，跨年正确', () => {
    expect(monthKeys(3, '2026-01')).toEqual(['2025-11', '2025-12', '2026-01'])
    expect(monthKeys(6, '2026-12')).toEqual([
      '2026-07',
      '2026-08',
      '2026-09',
      '2026-10',
      '2026-11',
      '2026-12',
    ])
    expect(monthKeys(12, '2026-12')).toHaveLength(12)
  })

  it('currentMonthKey 按传入时钟取当月', () => {
    expect(currentMonthKey(new Date(2026, 0, 15))).toBe('2026-01')
    expect(currentMonthKey(new Date(2026, 11, 1))).toBe('2026-12')
  })

  it('emptyPoint 全 0 且带月份显示名', () => {
    const empty = emptyPoint('2026-03')
    expect(empty.month).toBe('2026-03')
    expect(empty.label).toBe('3月')
    expect(empty.finishedCount).toBe(0)
    expect(empty.netQty).toBe(0)
  })

  it('fillMonths 补空月并按序列排序', () => {
    const filled = fillMonths(
      [point('2026-12', { finishedCount: 2, gainQty: 9, lossQty: 4, netQty: 5 })],
      3,
      '2026-12',
    )
    expect(filled.map(item => item.month)).toEqual(['2026-10', '2026-11', '2026-12'])
    expect(filled[0].finishedCount).toBe(0)
    expect(filled[2].gainQty).toBe(9)
    expect(filled[2].netQty).toBe(5)
  })

  it('fillMonths 丢弃区间外的月份', () => {
    const filled = fillMonths([point('2026-01'), point('2026-12')], 1, '2026-12')
    expect(filled).toHaveLength(1)
    expect(filled[0].month).toBe('2026-12')
  })

  it('maxQty 至少为 1，并取盈/亏最大值', () => {
    expect(maxQty([])).toBe(1)
    expect(maxQty([point('2026-12', { gainQty: 4, lossQty: 11 })])).toBe(11)
    expect(maxQty([point('2026-12', { gainQty: 0, lossQty: 0 })])).toBe(1)
  })

  it('barPct 按基准换算成 0~100 的整数', () => {
    expect(barPct(11, 11)).toBe(100)
    expect(barPct(3, 11)).toBe(27)
    expect(barPct(0, 11)).toBe(0)
    expect(barPct(-2, 11)).toBe(0)
    expect(barPct(5, 0)).toBe(0)
  })

  it('netTone 与 signedQty', () => {
    expect(netTone(3)).toBe('gain')
    expect(netTone(-3)).toBe('loss')
    expect(netTone(0)).toBe('flat')
    expect(signedQty(3)).toBe('+3')
    expect(signedQty(-5)).toBe('-5')
    expect(signedQty(0)).toBe('0')
  })

  it('trendTotals 汇总三合计、单数与差异行', () => {
    const totals = trendTotals([
      point('2026-11', { gainQty: 5, lossQty: 5, netQty: 0, finishedCount: 1, diffLines: 2 }),
      point('2026-12', { gainQty: 0, lossQty: 3, netQty: -3, finishedCount: 2, diffLines: 1 }),
    ])
    expect(totals).toEqual({ gain: 5, loss: 8, net: -3, finishedCount: 3, diffLines: 3 })
  })

  it('barTitle 对空月给明确文案', () => {
    expect(barTitle(emptyPoint('2026-09'))).toBe('这个月没有已完成的盘点单')
    expect(barTitle(point('2026-12', { finishedCount: 2, countedLines: 40, diffLines: 5 }))).toBe(
      '2 张单 · 40 行已盘 · 5 行有差异',
    )
  })

  it('directionLabel 与 rankingSubtitle', () => {
    expect(directionLabel('loss')).toBe('盘亏')
    expect(directionLabel('gain')).toBe('盘盈')
    expect(
      rankingSubtitle({ skuId: 1, times: 3, gainQty: 0, lossQty: 8, netQty: -8, lastDiff: -2 }),
    ).toBe('被盘 3 次 · 最近 -2')
  })

  it('historySummary 区分无记录、无差异、有累计', () => {
    expect(historySummary([])).toBe('区间内没有已完成的盘点记录')
    expect(historySummary([{ diffQty: 0 }])).toBe('共 1 次 · 无差异')
    expect(historySummary([{ diffQty: -5 }, { diffQty: -3 }])).toBe('共 2 次 · 累计 -8 件')
    expect(historySummary([{ diffQty: 3 }])).toBe('共 1 次 · 累计 +3 件')
  })

  it('historyLimitText 只有超上限才给提示', () => {
    expect(historyLimitText(3, 12)).toBe('')
    expect(historyLimitText(20, 12)).toBe('仅显示最近 12 次，更早的记录请按单号查')
  })
})
