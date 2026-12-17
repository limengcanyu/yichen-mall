import { describe, expect, it } from 'vitest'
import { formatPrice } from './money'

describe('formatPrice', () => {
  it('固定两位小数且不加千分位（价签整数与小数分开渲染）', () => {
    expect(formatPrice(12)).toBe('12.00')
    expect(formatPrice(1234.5)).toBe('1234.50')
    expect(formatPrice(0)).toBe('0.00')
  })

  it('接受数字字符串', () => {
    expect(formatPrice('12.3')).toBe('12.30')
  })

  it('空值与非法值按 0.00 处理，不渲染 NaN', () => {
    expect(formatPrice(null)).toBe('0.00')
    expect(formatPrice(undefined)).toBe('0.00')
    expect(formatPrice('')).toBe('0.00')
    expect(formatPrice('abc')).toBe('0.00')
    expect(formatPrice(Number.NaN)).toBe('0.00')
  })

  it('保留负号', () => {
    expect(formatPrice(-3)).toBe('-3.00')
  })
})
