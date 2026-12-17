import { describe, expect, it } from 'vitest'
import { formatSigned } from './number'

describe('formatSigned', () => {
  it('正数带加号、负数带减号、零不带符号', () => {
    expect(formatSigned(3)).toBe('+3')
    expect(formatSigned(-2)).toBe('-2')
    expect(formatSigned(0)).toBe('0')
  })

  it('接受数字字符串与小数（按整数截断）', () => {
    expect(formatSigned('-3')).toBe('-3')
    expect(formatSigned(2.7)).toBe('+2')
  })

  it('空值与非法值按 0', () => {
    expect(formatSigned(null)).toBe('0')
    expect(formatSigned(undefined)).toBe('0')
    expect(formatSigned('abc')).toBe('0')
    expect(formatSigned(Number.NaN)).toBe('0')
  })
})
