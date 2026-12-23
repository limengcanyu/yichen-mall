import { describe, expect, it } from 'vitest'
import type { StockImportReport, StockImportRow } from './stockImport'
import {
  canExecute,
  modeText,
  netChange,
  previewCards,
  previewSentence,
  resultSentence,
  transitionText,
} from './stockImport'

function row(patch: Partial<StockImportRow> = {}): StockImportRow {
  return {
    line: 2,
    skuNo: 'SP000100-1000',
    spuNo: 'SP000100',
    skuName: '曜石黑 8GB+256GB',
    mode: 'DELTA',
    value: 20,
    stockBefore: 120,
    stockAfter: 140,
    valid: true,
    ...patch,
  }
}

function report(rows: StockImportRow[]): StockImportReport {
  return {
    total: rows.length,
    valid: rows.filter(r => r.valid).length,
    invalid: rows.filter(r => !r.valid).length,
    rows,
  }
}

describe('netChange', () => {
  it('只累加可执行行的前后差', () => {
    expect(netChange([row(), row({ stockBefore: 3, stockAfter: 35 })])).toBe(52)
  })

  it('跳过无效行与缺失目标值', () => {
    expect(netChange([row(), row({ valid: false, stockAfter: null })])).toBe(20)
    expect(netChange()).toBe(0)
  })

  it('SET 下调可为负', () => {
    expect(netChange([row({ mode: 'SET', stockBefore: 120, stockAfter: 35 })])).toBe(-85)
  })
})

describe('previewCards', () => {
  it('四张卡与净变化符号', () => {
    const cards = previewCards(report([row(), row({ stockBefore: 3, stockAfter: 35 })]))
    expect(cards.map(c => c.label)).toEqual(['数据行', '可执行', '不可执行', '库存净变化'])
    expect(cards[3].value).toBe('+52')
    expect(cards[2].tone).toBe('neutral')
  })

  it('有无效行时误差卡标红，净变化仍只算可执行行', () => {
    const cards = previewCards(report([row(), row({ valid: false, stockAfter: null })]))
    expect(cards[2].value).toBe('1')
    expect(cards[2].tone).toBe('error')
    expect(cards[3].value).toBe('+20')
  })

  it('空报告全部归零', () => {
    expect(previewCards(null).map(c => c.value)).toEqual(['0', '0', '0', '0'])
  })
})

describe('canExecute', () => {
  it('全部可执行才放行', () => {
    expect(canExecute(report([row()]))).toBe(true)
    expect(canExecute(report([row(), row({ valid: false })]))).toBe(false)
    expect(canExecute(report([]))).toBe(false)
    expect(canExecute(null)).toBe(false)
  })
})

describe('transitionText', () => {
  it('可执行给「当前 → 目标」', () => {
    expect(transitionText(row())).toBe('120 → 140')
  })

  it('无效行只有当前值', () => {
    expect(transitionText(row({ valid: false, stockAfter: null }))).toBe('120')
    expect(transitionText(row({ valid: false, stockBefore: null }))).toBe('—')
  })
})

describe('modeText', () => {
  it('SET/DELTA 中文与未知值', () => {
    expect(modeText('SET')).toBe('覆盖')
    expect(modeText('DELTA')).toBe('增减')
    expect(modeText(null)).toBe('—')
    expect(modeText('PLUS')).toBe('—')
  })
})

describe('previewSentence', () => {
  it('三种结论', () => {
    expect(previewSentence(null)).toContain('没有可调整的数据行')
    expect(previewSentence(report([row(), row({ valid: false })]))).toBe('2 行中 1 行不可执行，修好后再导入')
    expect(previewSentence(report([row()]))).toContain('确认后立即调整库存并写盘库流水')
  })
})

describe('resultSentence', () => {
  it('带符号的净变化', () => {
    expect(resultSentence({ adjusted: 2, netChange: 52 })).toBe('已调整 2 个规格，库存净变化 +52')
    expect(resultSentence({ adjusted: 1, netChange: -85 })).toBe('已调整 1 个规格，库存净变化 -85')
    expect(resultSentence(null)).toBe('调整完成')
  })
})
