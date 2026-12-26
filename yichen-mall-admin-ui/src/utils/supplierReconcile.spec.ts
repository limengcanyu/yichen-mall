import { describe, expect, it } from 'vitest'
import {
  MAX_DAYS,
  UNSPECIFIED_ID,
  daysBetween,
  formatQty,
  monthRange,
  rejectRate,
  rejectRateText,
  sumRows,
  supplierParamOf,
  validateRange,
  ymd,
} from './supplierReconcile'

describe('supplierReconcile.monthRange', () => {
  it('本月取自然月首末', () => {
    expect(monthRange(0, new Date(2026, 11, 25))).toEqual({
      from: '2026-12-01',
      to: '2026-12-31',
    })
  })

  it('上月跨年安全', () => {
    expect(monthRange(-1, new Date(2026, 0, 15))).toEqual({
      from: '2025-12-01',
      to: '2025-12-31',
    })
  })

  it('闰年 2 月末取 29 日', () => {
    expect(monthRange(0, new Date(2024, 1, 10))).toEqual({
      from: '2024-02-01',
      to: '2024-02-29',
    })
  })

  it('平年 2 月末取 28 日', () => {
    expect(monthRange(-1, new Date(2026, 2, 5)).to).toBe('2026-02-28')
  })
})

describe('supplierReconcile.ymd', () => {
  it('月日补零且用本地时区（不能走 toISOString）', () => {
    expect(ymd(new Date(2026, 0, 5))).toBe('2026-01-05')
  })
})

describe('supplierReconcile.daysBetween', () => {
  it('闭区间：同一天为 1', () => {
    expect(daysBetween('2026-12-01', '2026-12-01')).toBe(1)
  })

  it('整月 31 天', () => {
    expect(daysBetween('2026-12-01', '2026-12-31')).toBe(31)
  })

  it('倒挂与空值返回 0', () => {
    expect(daysBetween('2026-12-31', '2026-12-01')).toBe(0)
    expect(daysBetween('', '2026-12-01')).toBe(0)
  })
})

describe('supplierReconcile.validateRange', () => {
  it('缺一端要求先选区间', () => {
    expect(validateRange('', '2026-12-31')).toBe('请选择统计区间')
  })

  it('倒挂报文案', () => {
    expect(validateRange('2026-12-31', '2026-12-01')).toBe('开始日期不能晚于结束日期')
  })

  it(`超过 ${MAX_DAYS} 天报文案`, () => {
    expect(validateRange('2025-01-01', '2026-01-02')).toBe(`统计区间最多 ${MAX_DAYS} 天`)
  })

  it('恰好 366 天放行', () => {
    expect(validateRange('2025-01-01', '2026-01-01')).toBeNull()
  })

  it('当月区间放行', () => {
    expect(validateRange('2026-12-01', '2026-12-31')).toBeNull()
  })
})

describe('supplierReconcile.sumRows', () => {
  it('八列逐项累加，缺失字段按 0', () => {
    expect(
      sumRows([
        { arrivedQty: 10, receivedQty: 6, rejectedQty: 4, returnedQty: 1, pendingReturnQty: 3 },
        { arrivedQty: 5, rejectedQty: 2, receiptCount: 2, orderCount: 1, skuCount: 3 },
      ]),
    ).toEqual({
      arrivedQty: 15,
      receivedQty: 6,
      rejectedQty: 6,
      returnedQty: 1,
      pendingReturnQty: 3,
      receiptCount: 2,
      orderCount: 1,
      skuCount: 3,
    })
  })

  it('空数组全 0', () => {
    expect(sumRows([]).arrivedQty).toBe(0)
  })
})

describe('supplierReconcile.rejectRate', () => {
  it('拒收 ÷ 到货，两位小数百分比', () => {
    expect(rejectRate(4, 10)).toBe(40)
    expect(rejectRate(1, 3)).toBe(33.33)
  })

  it('分母为 0 返回 null（页面显示破折号）', () => {
    expect(rejectRate(0, 0)).toBeNull()
    expect(rejectRateText(0, 0)).toBe('—')
  })

  it('零拒收是 0% 而不是破折号', () => {
    expect(rejectRateText(0, 12)).toBe('0.00%')
  })
})

describe('supplierReconcile.formatQty / supplierParamOf', () => {
  it('空值兜底 0', () => {
    expect(formatQty(null)).toBe('0')
    expect(formatQty(undefined)).toBe('0')
    expect(formatQty(7)).toBe('7')
  })

  it('未指定供应商映射为过滤值 0，其余原样', () => {
    expect(supplierParamOf(null)).toBe(UNSPECIFIED_ID)
    expect(supplierParamOf(undefined)).toBeUndefined()
    expect(supplierParamOf(1000)).toBe(1000)
  })
})
