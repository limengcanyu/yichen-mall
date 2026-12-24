import { describe, expect, it } from 'vitest'
import {
  canExecute,
  directionOf,
  directionSign,
  formatPrice,
  previewCards,
  previewSentence,
  resultSentence,
  rowTone,
  transitionText,
  type PriceImportReport,
} from './priceImport'

function report(rows: Array<Partial<PriceImportReport['rows'][number]>>, invalid = 0): PriceImportReport {
  const full = rows.map((row, i) => ({
    line: i + 2,
    skuNo: `SP000100-${1000 + i}`,
    valid: true,
    message: null,
    ...row,
  }))
  return { total: full.length, valid: full.filter(r => r.valid).length, invalid, rows: full }
}

describe('priceImport', () => {
  it('directionOf 判涨降未变', () => {
    expect(directionOf(100, 120)).toBe('up')
    expect(directionOf(100, 80)).toBe('down')
    expect(directionOf(100, 100)).toBe('same')
    expect(directionOf(null, 100)).toBe('none')
    expect(directionOf(100, undefined)).toBe('none')
  })

  it('directionSign 三种符号', () => {
    expect(directionSign('up')).toBe('↑')
    expect(directionSign('down')).toBe('↓')
    expect(directionSign('same')).toBe('=')
    expect(directionSign('none')).toBe('')
  })

  it('formatPrice 两位小数与千分位', () => {
    expect(formatPrice(1999)).toBe('1,999.00')
    expect(formatPrice(19.9)).toBe('19.90')
    expect(formatPrice(0)).toBe('0.00')
    expect(formatPrice(null)).toBe('—')
    expect(formatPrice(undefined)).toBe('—')
  })

  it('transitionText 有效行给箭头、无效行只给当前价', () => {
    expect(transitionText({ priceBefore: 2199, priceAfter: 1999, valid: true })).toBe('2,199.00 → 1,999.00')
    expect(transitionText({ priceBefore: 2199, priceAfter: null, valid: false })).toBe('2,199.00')
  })

  it('rowTone 无效行一律 none', () => {
    expect(rowTone({ priceBefore: 100, priceAfter: 120, valid: true })).toBe('up')
    expect(rowTone({ priceBefore: 100, priceAfter: 80, valid: true })).toBe('down')
    expect(rowTone({ priceBefore: 100, priceAfter: 100, valid: true })).toBe('same')
    expect(rowTone({ priceBefore: 100, priceAfter: 120, valid: false })).toBe('none')
  })

  it('previewCards 三张卡数字与档位', () => {
    const cards = previewCards(report([{ priceBefore: 1, priceAfter: 2 }], 1))
    expect(cards.map(c => c.key)).toEqual(['total', 'valid', 'invalid'])
    expect(cards[0].value).toBe('1')
    expect(cards[2].tone).toBe('error')
  })

  it('canExecute 要求有数据行且全部有效', () => {
    expect(canExecute(null)).toBe(false)
    expect(canExecute({ total: 0, valid: 0, invalid: 0, rows: [] })).toBe(false)
    expect(canExecute(report([{ priceBefore: 1, priceAfter: 2 }]))).toBe(true)
    expect(canExecute(report([{ priceBefore: 1, priceAfter: 2, valid: false }], 1))).toBe(false)
  })

  it('previewSentence 三态', () => {
    expect(previewSentence(null)).toBe('文件里没有可改价的数据行')
    expect(previewSentence(report([{ priceBefore: 1, priceAfter: 2, valid: false }], 1))).toContain('1 行不可执行')
    expect(previewSentence(report([{ priceBefore: 1, priceAfter: 2 }]))).toContain('全部通过校验')
  })

  it('resultSentence 报四个数', () => {
    expect(resultSentence(null)).toBe('改价完成')
    expect(resultSentence({ adjusted: 6, raised: 4, lowered: 1, unchanged: 1 })).toBe(
      '已改价 6 个规格：涨 4、降 1、未变 1',
    )
  })

  it('previewCards 没有报告时全 0', () => {
    const cards = previewCards(null)
    expect(cards.every(c => c.value === '0')).toBe(true)
    expect(cards[2].tone).toBe('neutral')
  })
})
