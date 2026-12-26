import { describe, expect, it } from 'vitest'
import { MONEY_DASH, amountOf, formatMoney, sumMoney } from './purchaseAmount'

describe('purchaseAmount', () => {
  it('formatMoney 把空值渲染成占位而不是 0.00', () => {
    expect(formatMoney(null)).toBe(MONEY_DASH)
    expect(formatMoney(undefined)).toBe(MONEY_DASH)
    expect(formatMoney('')).toBe(MONEY_DASH)
    expect(formatMoney('abc')).toBe(MONEY_DASH)
  })

  it('formatMoney 区分 0 元与无值', () => {
    expect(formatMoney(0)).toBe('0.00')
    expect(formatMoney('0')).toBe('0.00')
    expect(formatMoney(null)).not.toBe('0.00')
  })

  it('formatMoney 千分位并固定两位', () => {
    expect(formatMoney(1234.5)).toBe('1,234.50')
    expect(formatMoney('2640')).toBe('2,640.00')
    expect(formatMoney(0.01)).toBe('0.01')
  })

  it('sumMoney 全有价时求和', () => {
    expect(sumMoney([1.1, 2.2, 0])).toEqual({ total: 3.3, missing: 0, rows: 3 })
  })

  it('sumMoney 遇缺价整单不给部分和', () => {
    const sum = sumMoney([10, null, 5])
    expect(sum.total).toBeNull()
    expect(sum.missing).toBe(1)
    expect(sum.rows).toBe(3)
  })

  it('sumMoney 全缺价时 total 为空且计数到位', () => {
    expect(sumMoney([null, undefined])).toEqual({ total: null, missing: 2, rows: 2 })
  })

  it('sumMoney 空数组是 0 元而不是空', () => {
    expect(sumMoney([])).toEqual({ total: 0, missing: 0, rows: 0 })
  })

  it('sumMoney 规避浮点累加尾巴', () => {
    expect(sumMoney([0.1, 0.2]).total).toBe(0.3)
    expect(sumMoney([88.5, 88.5]).total).toBe(177)
  })

  it('amountOf 乘出两位小数，缺价即空', () => {
    expect(amountOf(5, 88.5)).toBe(442.5)
    expect(amountOf(3, 0.1)).toBe(0.3)
    expect(amountOf(5, null)).toBeNull()
    expect(amountOf(null, 88.5)).toBeNull()
    expect(amountOf(0, 88.5)).toBe(0)
  })
})
