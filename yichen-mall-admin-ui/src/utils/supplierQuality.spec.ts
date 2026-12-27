import { describe, expect, it } from 'vitest'
import type {
  SupplierQualityCompare,
  SupplierQualityLine,
  SupplierQualityMetrics,
  SupplierQualityMonthRow,
  SupplierQualityRow,
} from '../api'
import {
  MIN_GRADE_ARRIVED,
  QUALITY_DAY_OPTIONS,
  QUALITY_LIMIT_OPTIONS,
  UNSPECIFIED_ID,
  amountText,
  cGradeCountOf,
  compareTipOf,
  dateTimeText,
  daysTextOf,
  detailParamOf,
  gradeChangeTextOf,
  gradeRankOf,
  gradeTagTypeOf,
  gradeTextOf,
  monthBarsOf,
  monthTipOf,
  percentText,
  qtyText,
  rowNoteOf,
  rowToneOf,
  sampleHintOf,
  supplierKeyOf,
  threePartOf,
  trendClassOf,
  trendTextOf,
  watchReasonOf,
  worstTipOf,
} from './supplierQuality'

function metrics(over: Partial<SupplierQualityMetrics> = {}): SupplierQualityMetrics {
  return {
    arrivedQty: 100,
    qualifiedQty: 94,
    concededQty: 3,
    rejectedQty: 3,
    receivedQty: 97,
    returnedQty: 0,
    pendingReturnQty: 3,
    qualifiedRate: 94,
    concedeRate: 3,
    rejectRate: 3,
    receiveRate: 97,
    returnRate: 0,
    pendingReturnRate: 100,
    receivedAmount: 1000,
    missingCostRows: 0,
    ...over,
  }
}

function prev(over: Partial<SupplierQualityCompare> = {}): SupplierQualityCompare {
  return { arrivedQty: 120, rejectRate: 5.4, concedeRate: 2, rejectRateDelta: -2.4, ...over }
}

function row(over: Partial<SupplierQualityRow> = {}): SupplierQualityRow {
  return {
    supplierId: 1,
    code: 'SUP0001',
    name: '华东数码供应链',
    grade: 'A',
    metrics: metrics(),
    prev: prev(),
    trend: 1,
    gradeChange: 0,
    watch: false,
    ...over,
  }
}

function line(over: Partial<SupplierQualityLine> = {}): SupplierQualityLine {
  return {
    replenishNo: 'RP20261227000001',
    skuNo: 'SP000100-0001',
    skuName: '演示商品 A',
    arrivedAt: '2026-12-10T10:00:00',
    arrivedQty: 20,
    qualifiedQty: 20,
    concededQty: 0,
    rejectedQty: 0,
    returnedQty: 0,
    amount: 250,
    ...over,
  }
}

describe('供应商质量分级展示纯函数', () => {
  it('区间与条数档位与后端同序', () => {
    expect(QUALITY_DAY_OPTIONS).toEqual([30, 90, 180])
    expect(QUALITY_LIMIT_OPTIONS).toEqual([5, 10, 20])
    expect(daysTextOf(90)).toBe('近 90 天')
    expect(UNSPECIFIED_ID).toBe(0)
    expect(MIN_GRADE_ARRIVED).toBe(100)
  })

  it('未指定供应商的 key 与请求参数都是 0', () => {
    expect(supplierKeyOf(null)).toBe(0)
    expect(supplierKeyOf(undefined)).toBe(0)
    expect(supplierKeyOf(7)).toBe(7)
    expect(detailParamOf(null)).toBe(0)
    expect(detailParamOf(7)).toBe(7)
  })

  it('比率两位小数，空值为破折号而不是 0%', () => {
    expect(percentText(94)).toBe('94.00%')
    expect(percentText(3.333)).toBe('3.33%')
    expect(percentText(null)).toBe('—')
    expect(percentText(undefined)).toBe('—')
    // 真 0% 照实显示：与「没有样本」必须区分
    expect(percentText(0)).toBe('0.00%')
  })

  it('金额走 formatMoney：缺价是破折号不是 0.00', () => {
    expect(amountText(null)).toBe('—')
    expect(amountText(undefined)).toBe('—')
    expect(amountText(0)).toBe('0.00')
    expect(amountText(1864)).toBe('1,864.00')
  })

  it('件数与时间展示', () => {
    expect(qtyText(180)).toBe('180 件')
    expect(qtyText(null)).toBe('—')
    expect(dateTimeText('2026-12-10T10:00:00')).toBe('2026-12-10 10:00')
    expect(dateTimeText(null)).toBe('—')
  })

  it('评级文案与配色：样本不足单列成灰', () => {
    expect(gradeTextOf('A')).toBe('A 稳定')
    expect(gradeTextOf('B')).toBe('B 观察')
    expect(gradeTextOf('C')).toBe('C 待整改')
    expect(gradeTextOf(null)).toBe('样本不足')
    expect(gradeTagTypeOf('A')).toBe('success')
    expect(gradeTagTypeOf('B')).toBe('warning')
    expect(gradeTagTypeOf('C')).toBe('danger')
    expect(gradeTagTypeOf(null)).toBe('info')
  })

  it('评级排序权重：C 最靠前、样本不足最后', () => {
    expect(gradeRankOf('C')).toBe(0)
    expect(gradeRankOf('B')).toBe(1)
    expect(gradeRankOf('A')).toBe(2)
    expect(gradeRankOf(null)).toBe(3)
  })

  it('样本不足提示只在到货不足 100 件时给', () => {
    expect(sampleHintOf(metrics({ arrivedQty: 60 }))).toBe('到货 60 / 需 100 件')
    expect(sampleHintOf(metrics({ arrivedQty: 99 }))).toBe('到货 99 / 需 100 件')
    expect(sampleHintOf(metrics({ arrivedQty: 100 }))).toBe('')
    expect(sampleHintOf(null)).toBe('到货 0 / 需 100 件')
  })

  it('环比文案四态与配色', () => {
    expect(trendTextOf(1)).toBe('↓ 改善')
    expect(trendTextOf(2)).toBe('↑ 恶化')
    expect(trendTextOf(0)).toBe('— 持平')
    expect(trendTextOf(null)).toBe('无上期')
    expect(trendClassOf(1)).toEqual({ improved: true, worse: false, muted: false })
    expect(trendClassOf(2)).toEqual({ improved: false, worse: true, muted: false })
    expect(trendClassOf(null)).toEqual({ improved: false, worse: false, muted: true })
  })

  it('环比悬停给出本期与上期值、百分点与上期到货件数', () => {
    expect(compareTipOf(metrics({ rejectRate: 3 }), prev({ rejectRate: 5.4, rejectRateDelta: -2.4 })))
      .toBe('本期拒收率 3.00% ← 上期 5.40%（-2.40 个百分点） · 上期到货 120 件')
    // 上期为 0 件：不能拿 null 去比，提示「无法比较」
    expect(compareTipOf(metrics(), prev({ rejectRate: null, arrivedQty: null, rejectRateDelta: null })))
      .toBe('本期拒收率 3.00% · 上一窗口无到货，无法比较')
    expect(compareTipOf(metrics(), null)).toContain('无法比较')
  })

  it('评级变化文案四态', () => {
    expect(gradeChangeTextOf(1)).toBe('升级')
    expect(gradeChangeTextOf(2)).toBe('降级')
    expect(gradeChangeTextOf(0)).toBe('不变')
    expect(gradeChangeTextOf(null)).toBe('—')
  })

  it('关注原因还原：C 档与拒收率恶化两条', () => {
    expect(watchReasonOf(row({ watch: false }))).toBeNull()
    expect(watchReasonOf(null)).toBeNull()
    expect(watchReasonOf(row({ watch: true, grade: 'C', trend: 0 })))
      .toBe('C 档待整改（拒收 3.00%）')
    expect(watchReasonOf(row({ watch: true, grade: 'A', trend: 2, prev: prev({ rejectRate: 1.2 }) })))
      .toBe('拒收率恶化 3.00% ← 上期 1.20%')
  })

  it('C 档家数只数 C，样本不足不算', () => {
    const rows = [row({ grade: 'C' }), row({ grade: 'A' }), row({ grade: null }), row({ grade: 'C' })]
    expect(cGradeCountOf(rows)).toBe(2)
    expect(cGradeCountOf([])).toBe(0)
    expect(cGradeCountOf(undefined)).toBe(0)
  })

  it('三分构成条按件数占比算宽度，三段之和恒 100', () => {
    const parts = threePartOf(metrics({ arrivedQty: 100, qualifiedQty: 94, concededQty: 3, rejectedQty: 3 }))
    expect(parts.map(part => part.key)).toEqual(['qualified', 'conceded', 'rejected'])
    expect(parts.map(part => part.width)).toEqual([94, 3, 3])
    expect(parts.reduce((acc, part) => acc + part.width, 0)).toBe(100)
    expect(parts[0].rate).toBe('94.00%')
    expect(parts[1].label).toBe('让步')
  })

  it('到货 0 件时三段宽度全 0（不画条）', () => {
    const parts = threePartOf(metrics({
      arrivedQty: 0, qualifiedQty: 0, concededQty: 0, rejectedQty: 0,
      qualifiedRate: null, concedeRate: null, rejectRate: null,
    }))
    expect(parts.map(part => part.width)).toEqual([0, 0, 0])
    expect(parts.map(part => part.rate)).toEqual(['—', '—', '—'])
  })

  it('让步段即使合格率高也要留出宽度（本页核心）', () => {
    const parts = threePartOf(metrics({ arrivedQty: 100, qualifiedQty: 80, concededQty: 15, rejectedQty: 5 }))
    const conceded = parts.find(part => part.key === 'conceded')
    expect(conceded?.width).toBe(15)
    expect(conceded?.qty).toBe(15)
  })

  it('分月双色柱共用比例尺，最大值为 100', () => {
    const months: SupplierQualityMonthRow[] = [
      { month: '2026-11', arrivedQty: 60, qualifiedQty: 50, concededQty: 6, rejectedQty: 4, rejectRate: 6.67, concedeRate: 10, returnedQty: 0 },
      { month: '2026-12', arrivedQty: 40, qualifiedQty: 38, concededQty: 1, rejectedQty: 1, rejectRate: 2.5, concedeRate: 2.5, returnedQty: 0 },
    ]
    const bars = monthBarsOf(months)
    expect(bars).toHaveLength(2)
    expect(bars[0].concedeHeight).toBe(100)
    expect(bars[0].rejectHeight).toBe(67)
    expect(bars[1].rejectHeight).toBe(25)
    expect(bars[1].month).toBe('2026-12')
  })

  it('分月都为 0 或空数组时不画柱', () => {
    expect(monthBarsOf([])).toEqual([])
    const bars = monthBarsOf([{ month: '2026-12', arrivedQty: 10, qualifiedQty: 10, concededQty: 0, rejectedQty: 0, rejectRate: 0, concedeRate: 0, returnedQty: 0 }])
    expect(bars[0].rejectHeight).toBe(0)
    expect(bars[0].concedeHeight).toBe(0)
    expect(monthBarsOf(undefined)).toEqual([])
  })

  it('分月悬停带三分件数与两个率', () => {
    const tip = monthTipOf({
      month: '2026-11', arrivedQty: 60, qualifiedQty: 50, concededQty: 6, rejectedQty: 4,
      rejectRate: 6.67, concedeRate: 10, returnedQty: 1,
    })
    expect(tip).toContain('到货 60 件')
    expect(tip).toContain('合格 50 / 让步 6 / 拒收 4')
    expect(tip).toContain('拒收率 6.67%')
    expect(tip).toContain('已退 1 件')
  })

  it('明细行底色：拒收淡红优先于让步淡黄', () => {
    expect(rowToneOf(line({ rejectedQty: 2 }))).toBe('reject')
    expect(rowToneOf(line({ rejectedQty: 2, concededQty: 3 }))).toBe('reject')
    expect(rowToneOf(line({ concededQty: 3 }))).toBe('concede')
    expect(rowToneOf(line())).toBe('plain')
  })

  it('明细行备注区分待退、已退与让步接收', () => {
    expect(rowNoteOf(line({ rejectedQty: 2 }))).toBe('待退')
    expect(rowNoteOf(line({ rejectedQty: 2, returnedQty: 2 }))).toBe('已退 2 件')
    expect(rowNoteOf(line({ concededQty: 5 }))).toBe('让步接收')
    expect(rowNoteOf(line())).toBe('—')
  })

  it('最差行悬停带单号、SKU 与拒收件数', () => {
    const tip = worstTipOf({
      replenishNo: 'RP20261227000005', skuNo: 'SP000103-1007', skuName: '演示商品 C',
      supplierName: '深圳优选电子', arrivedAt: '2026-12-20T10:00:00', arrivedQty: 20, rejectedQty: 2,
    })
    expect(tip).toContain('RP20261227000005')
    expect(tip).toContain('SP000103-1007 演示商品 C')
    expect(tip).toContain('拒收 2 / 20 件')
  })
})
