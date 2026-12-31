import { describe, expect, it } from 'vitest'
import type { GrIrTraceAging, GrIrTraceSummary, GrIrTraceSupplierLine } from '../api'
import {
  GR_IR_FULL,
  GR_IR_OVER,
  GR_IR_PARTIAL,
  GR_IR_PENDING_COST,
  GR_IR_UNINVOICED,
  GR_IR_UNSPECIFIED_NAME,
  ageBucketLabelOf,
  ageBucketOf,
  agingPercentOf,
  agingSegmentsOf,
  csvHeaderOf,
  identityGapOf,
  moneyText,
  rangeTextOf,
  statusLabelOf,
  statusParamOf,
  statusTagTypeOf,
  sumAgingOf,
  supplierGapOf,
  supplierParamOf,
  supplierTextOf,
} from './grIrTrace'

function aging(patch: Partial<GrIrTraceAging> = {}): GrIrTraceAging {
  return {
    d0to30: 100,
    d31to60: 50,
    d61to90: 30,
    d90plus: 20,
    over30: 100,
    ...patch,
  }
}

function supplierLine(patch: Partial<GrIrTraceSupplierLine> = {}): GrIrTraceSupplierLine {
  return {
    supplierId: 1,
    name: '深圳优选电子',
    payableAmount: 1000,
    invoicedAmount: 600,
    openAmount: 400,
    overAmount: 0,
    receiptCount: 2,
    pendingCostCount: 0,
    over30Amount: 0,
    ...patch,
  }
}

function summary(patch: Partial<GrIrTraceSummary> = {}): GrIrTraceSummary {
  return {
    from: null,
    to: null,
    payableAmount: 1000,
    invoicedAmount: 830,
    coveredAmount: 780,
    openAmount: 220,
    overAmount: 50,
    receiptCount: 5,
    openCount: 1,
    partialCount: 1,
    fullCount: 1,
    overCount: 1,
    pendingCostCount: 1,
    aging: aging(),
    suppliers: [supplierLine()],
    ...patch,
  }
}

describe('grIrTrace 状态', () => {
  it('statusLabelOf 覆盖五态并兜底未知', () => {
    expect(statusLabelOf(GR_IR_UNINVOICED)).toBe('未开票')
    expect(statusLabelOf(GR_IR_PARTIAL)).toBe('部分开票')
    expect(statusLabelOf(GR_IR_FULL)).toBe('已开满')
    expect(statusLabelOf(GR_IR_OVER)).toBe('超开票')
    expect(statusLabelOf(GR_IR_PENDING_COST)).toBe('金额待补')
    expect(statusLabelOf(9)).toBe('未知')
    expect(statusLabelOf(null)).toBe('未知')
  })

  it('statusTagTypeOf 已开满绿、超开与缺价红、未开票蓝', () => {
    expect(statusTagTypeOf(GR_IR_FULL)).toBe('success')
    expect(statusTagTypeOf(GR_IR_PARTIAL)).toBe('warning')
    expect(statusTagTypeOf(GR_IR_OVER)).toBe('danger')
    expect(statusTagTypeOf(GR_IR_PENDING_COST)).toBe('danger')
    expect(statusTagTypeOf(GR_IR_UNINVOICED)).toBe('info')
  })

  it('statusParamOf 把 -1 与空值折成 undefined，0 必须原样保留', () => {
    expect(statusParamOf(-1)).toBeUndefined()
    expect(statusParamOf(null)).toBeUndefined()
    expect(statusParamOf(GR_IR_UNINVOICED)).toBe(0)
    expect(statusParamOf(GR_IR_OVER)).toBe(3)
  })
})

describe('grIrTrace 账龄', () => {
  it('ageBucketOf 四档边界（30/31/60/61/90/91）', () => {
    expect(ageBucketOf(0)).toBe('d0to30')
    expect(ageBucketOf(30)).toBe('d0to30')
    expect(ageBucketOf(31)).toBe('d31to60')
    expect(ageBucketOf(60)).toBe('d31to60')
    expect(ageBucketOf(61)).toBe('d61to90')
    expect(ageBucketOf(90)).toBe('d61to90')
    expect(ageBucketOf(91)).toBe('d90plus')
  })

  it('ageBucketOf 负值与空值落到第一档（时钟回拨）', () => {
    expect(ageBucketOf(-3)).toBe('d0to30')
    expect(ageBucketOf(null)).toBe('d0to30')
    expect(ageBucketOf(Number.NaN)).toBe('d0to30')
  })

  it('ageBucketLabelOf 文案与桶一致', () => {
    expect(ageBucketLabelOf(12)).toBe('≤30 天')
    expect(ageBucketLabelOf(45)).toBe('31~60 天')
    expect(ageBucketLabelOf(75)).toBe('61~90 天')
    expect(ageBucketLabelOf(120)).toBe('90 天以上')
  })

  it('sumAgingOf 四档之和，空对象兜 0', () => {
    expect(sumAgingOf(aging())).toBe(200)
    expect(sumAgingOf(null)).toBe(0)
    expect(sumAgingOf({ d0to30: null, d31to60: null, d61to90: null, d90plus: null, over30: null })).toBe(0)
  })

  it('agingPercentOf 分母为 0 时返回 0 而不是 NaN', () => {
    expect(agingPercentOf(50, 200)).toBe(25)
    expect(agingPercentOf(1, 3)).toBe(33.33)
    expect(agingPercentOf(50, 0)).toBe(0)
    expect(agingPercentOf(null, null)).toBe(0)
  })

  it('agingSegmentsOf 段序固定、占比和 ≈ 100、零段保留', () => {
    const segs = agingSegmentsOf(aging({ d90plus: 0, over30: 80 }))
    expect(segs.map(s => s.key)).toEqual(['d0to30', 'd31to60', 'd61to90', 'd90plus'])
    expect(segs[0].text).toBe('¥100.00')
    expect(segs[0].percent).toBe(55.56)
    expect(segs[3].percent).toBe(0)
    expect(segs.reduce((acc, s) => acc + s.percent, 0)).toBeCloseTo(100, 1)
  })

  it('后三档之和必须等于 over30（同一口径的页面自检）', () => {
    const a = aging()
    expect((a.d31to60 ?? 0) + (a.d61to90 ?? 0) + (a.d90plus ?? 0)).toBe(a.over30)
  })
})

describe('grIrTrace 金额与供应商', () => {
  it('moneyText 空值是「—」，不是 0.00', () => {
    expect(moneyText(null)).toBe('—')
    expect(moneyText(undefined)).toBe('—')
    expect(moneyText(0)).toBe('¥0.00')
    expect(moneyText(1234.5)).toBe('¥1,234.50')
  })

  it('supplierTextOf 未指定恒「未指定供应商」，名字为空回落「—」', () => {
    expect(supplierTextOf({ supplierId: null, supplierName: '没有' })).toBe(GR_IR_UNSPECIFIED_NAME)
    expect(supplierTextOf({ supplierId: 2, supplierName: '  ' })).toBe('—')
    expect(supplierTextOf({ supplierId: 2, supplierName: '甲' })).toBe('甲')
    expect(supplierTextOf(null)).toBe(GR_IR_UNSPECIFIED_NAME)
  })

  it('supplierParamOf 保留 0（未指定）并丢掉空值', () => {
    expect(supplierParamOf(null)).toBeUndefined()
    expect(supplierParamOf(undefined)).toBeUndefined()
    expect(supplierParamOf(0)).toBe(0)
    expect(supplierParamOf(7)).toBe(7)
  })
})

describe('grIrTrace 对账', () => {
  it('identityGapOf 两恒等式成立时返回 [0, 0]', () => {
    expect(identityGapOf(summary())).toEqual([0, 0])
  })

  it('identityGapOf 抓得出少算的未开票与多算的超开', () => {
    expect(identityGapOf(summary({ openAmount: 200 }))).toEqual([20, 0])
    expect(identityGapOf(summary({ overAmount: 30 }))).toEqual([0, 20])
    expect(identityGapOf(null)).toEqual([0, 0])
  })

  it('supplierGapOf 三金额与合计一致时返回 [0,0,0]', () => {
    const s = summary({
      suppliers: [
        supplierLine({ openAmount: 120, overAmount: 30 }),
        supplierLine({ supplierId: null, name: GR_IR_UNSPECIFIED_NAME, payableAmount: 300, openAmount: 100 }),
      ],
      payableAmount: 1300,
      openAmount: 220,
      overAmount: 30,
    })
    expect(supplierGapOf(s)).toEqual([0, 0, 0])
    expect(supplierGapOf(summary({ openAmount: 999 }))).toEqual([0, 599, 50])
  })

  it('csvHeaderOf 12 列且与后端导出严格同序', () => {
    const cols = csvHeaderOf().split(',')
    expect(cols).toHaveLength(12)
    expect(cols[0]).toBe('receiptNo')
    expect(cols[7]).toBe('invoiceCount')
    expect(cols[11]).toBe('statusLabel')
  })

  it('rangeTextOf 三种写法', () => {
    expect(rangeTextOf(null, null)).toBe('不限到货时间')
    expect(rangeTextOf('2026-12-01', '2026-12-31')).toBe('2026-12-01 ~ 2026-12-31')
    expect(rangeTextOf('2026-12-01', null)).toBe('2026-12-01 起')
    expect(rangeTextOf(null, '2026-12-31')).toBe('截至 2026-12-31')
  })
})
