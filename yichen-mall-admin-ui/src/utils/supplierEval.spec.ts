import { describe, expect, it } from 'vitest'
import type { SupplierEvalMetrics, SupplierEvalMonthRow } from '../api'
import {
  EVAL_DAY_OPTIONS,
  detailParamOf,
  coverHintOf,
  cycleHintOf,
  dateTimeText,
  dayText,
  daysTextOf,
  dueText,
  lateDaysText,
  lateHintOf,
  lateTipOf,
  monthBarsOf,
  p50TextOf,
  percentText,
  qtyHintOf,
  qtyText,
  rateWidth,
  supplierKeyOf,
  watchReasonOf,
} from './supplierEval'

function metrics(over: Partial<SupplierEvalMetrics> = {}): SupplierEvalMetrics {
  return {
    deliveredOrders: 4,
    pendingOrders: 0,
    withDueOrders: 3,
    onTimeOrders: 2,
    onTimeRate: 66.67,
    coverRate: 75,
    lateOrders: 1,
    avgLateDays: 3.5,
    maxLateDays: 5,
    p50Days: 7,
    p90Days: 15,
    arrivedQty: 120,
    receivedQty: 110,
    rejectedQty: 10,
    returnedQty: 6,
    pendingReturnQty: 4,
    rejectRate: 8.33,
    receiveRate: 91.67,
    returnRate: 60,
    receivedAmount: 9680,
    missingCostRows: 0,
    ...over,
  }
}

describe('supplierEval', () => {
  it('区间只有 30/90/180 三档', () => {
    expect(EVAL_DAY_OPTIONS).toEqual([30, 90, 180])
  })

  it('比率空值走 —，真 0 显示 0.00%', () => {
    expect(percentText(null)).toBe('—')
    expect(percentText(undefined)).toBe('—')
    expect(percentText(0)).toBe('0.00%')
    expect(percentText(66.666)).toBe('66.67%')
  })

  it('天数指标：null 走 —，整数不带小数', () => {
    expect(dayText(null)).toBe('—')
    expect(dayText(7)).toBe('7 天')
    expect(dayText(3.56)).toBe('3.6 天')
  })

  it('件数文案', () => {
    expect(qtyText(null)).toBe('—')
    expect(qtyText(0)).toBe('0 件')
    expect(qtyText(120)).toBe('120 件')
  })

  it('准时率条宽截断到 0~100', () => {
    expect(rateWidth(null)).toBe(0)
    expect(rateWidth(-5)).toBe(0)
    expect(rateWidth(66.67)).toBe(67)
    expect(rateWidth(180)).toBe(100)
    expect(rateWidth(Number.NaN)).toBe(0)
  })

  it('未指定供应商 key 归一为 0', () => {
    expect(supplierKeyOf(null)).toBe(0)
    expect(supplierKeyOf(undefined)).toBe(0)
    expect(supplierKeyOf(7)).toBe(7)
    expect(detailParamOf(null)).toBe(0)
    expect(detailParamOf(7)).toBe(7)
  })

  it('关注原因：有超期单（拒收未超阈值时不并入）', () => {
    expect(watchReasonOf(metrics({ rejectRate: 5 }))).toBe('超期 1 单')
  })

  it('关注原因：拒收率 > 5% 且到货 >= 100 件', () => {
    expect(watchReasonOf(metrics({ lateOrders: 0 }))).toBe('拒收 8.33%')
  })

  it('关注原因：小样本拒收不构成关注', () => {
    expect(watchReasonOf(metrics({ lateOrders: 0, arrivedQty: 99 }))).toBeNull()
  })

  it('关注原因：两种情况合并显示', () => {
    expect(watchReasonOf(metrics({ rejectRate: 12, arrivedQty: 200 }))).toBe('超期 1 单 · 拒收 12.00%')
  })

  it('关注判断不依赖后端的 watch 字段（口径与后端一致）', () => {
    expect(watchReasonOf(metrics({ lateOrders: 0, rejectRate: 5 }))).toBeNull()
    expect(watchReasonOf(null)).toBeNull()
  })

  it('覆盖率副文案', () => {
    expect(coverHintOf(metrics())).toBe('3 / 4 单约定了交期')
    expect(coverHintOf(null)).toBe('—')
  })

  it('超期副文案：无超期写「没有超期单」', () => {
    expect(lateHintOf(metrics())).toBe('平均 3.5 天 · 最长 5 天')
    expect(lateHintOf(metrics({ lateOrders: 0 }))).toBe('没有超期单')
  })

  it('件数与周期副文案', () => {
    expect(qtyHintOf(metrics())).toBe('入库 110 件 · 拒收 10 件')
    expect(cycleHintOf(metrics())).toBe('P90 15 天')
    expect(cycleHintOf(metrics({ p90Days: null }))).toBe('P90 —')
    expect(p50TextOf(null)).toBe('—')
    expect(p50TextOf(metrics())).toBe('7 天')
  })

  it('分月柱高按最大单数等比，0 单不画柱', () => {
    const months: SupplierEvalMonthRow[] = [
      { month: '2026-10', deliveredOrders: 0, onTimeOrders: 0, lateOrders: 0, rejectRate: null, receivedAmount: null },
      { month: '2026-11', deliveredOrders: 2, onTimeOrders: 2, lateOrders: 0, rejectRate: 0, receivedAmount: 200 },
      { month: '2026-12', deliveredOrders: 8, onTimeOrders: 6, lateOrders: 2, rejectRate: 5, receivedAmount: 800 },
    ]
    expect(monthBarsOf(months)).toEqual([
      { month: '2026-10', height: 0 },
      { month: '2026-11', height: 25 },
      { month: '2026-12', height: 100 },
    ])
  })

  it('分月为空或全 0 时全部不画柱', () => {
    expect(monthBarsOf(undefined)).toEqual([])
    expect(
      monthBarsOf([
        { month: '2026-12', deliveredOrders: 0, onTimeOrders: 0, lateOrders: 0, rejectRate: null, receivedAmount: null },
      ]),
    ).toEqual([{ month: '2026-12', height: 0 }])
  })

  it('时间去掉秒，日期空值写「未约定」', () => {
    expect(dateTimeText('2026-12-01T09:00:00')).toBe('2026-12-01 09:00')
    expect(dateTimeText(null)).toBe('—')
    expect(dueText('2026-12-10')).toBe('2026-12-10')
    expect(dueText(null)).toBe('未约定')
  })

  it('超期天数 0 显示 —（准时不是超期 0 天）', () => {
    expect(lateDaysText(0)).toBe('—')
    expect(lateDaysText(null)).toBe('—')
    expect(lateDaysText(3)).toBe('3 天')
  })

  it('超期排行悬停提示', () => {
    expect(
      lateTipOf({
        replenishNo: 'RP20261201000001',
        supplierId: null,
        supplierName: '未指定供应商',
        expectedDate: null,
        firstArrivedAt: '2026-12-05T10:30:00',
        lateDays: 4,
      }),
    ).toBe('RP20261201000001 · 未指定供应商 · 约定 未约定 · 首到货 2026-12-05 10:30 · 超期 4 天')
  })

  it('区间文案', () => {
    expect(daysTextOf(90)).toBe('近 90 天')
  })
})
