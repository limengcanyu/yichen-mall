import { describe, expect, it } from 'vitest'
import { formatAmount } from './money'

describe('formatAmount', () => {
  it('固定两位小数并加千分位', () => {
    expect(formatAmount(1234.5)).toBe('1,234.50')
    expect(formatAmount(1234567.891)).toBe('1,234,567.89')
    expect(formatAmount(0)).toBe('0.00')
  })

  it('接受数字字符串（后端 DECIMAL 有时按字符串返回）', () => {
    expect(formatAmount('12.3')).toBe('12.30')
    expect(formatAmount('0.005')).toBe('0.01')
  })

  it('空值与非法值按 0.00 处理，不渲染 NaN', () => {
    expect(formatAmount(null)).toBe('0.00')
    expect(formatAmount(undefined)).toBe('0.00')
    expect(formatAmount('')).toBe('0.00')
    expect(formatAmount('abc')).toBe('0.00')
    expect(formatAmount(Number.NaN)).toBe('0.00')
    expect(formatAmount(Number.POSITIVE_INFINITY)).toBe('0.00')
  })

  it('保留负号', () => {
    expect(formatAmount(-3)).toBe('-3.00')
    expect(formatAmount('-3.5')).toBe('-3.50')
  })
})
