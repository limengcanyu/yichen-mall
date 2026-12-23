import { describe, expect, it } from 'vitest'
import type { ImportReport, ImportResult } from './importReport'
import {
  hasBlockingError,
  issueText,
  issuesByLine,
  previewCards,
  previewSentence,
  resultCards,
  resultSentence,
} from './importReport'

function report(patch: Partial<ImportReport> = {}): ImportReport {
  return {
    total: 3,
    valid: 3,
    invalid: 0,
    willCreateSpus: 1,
    willUpdateSpus: 0,
    willCreateSkus: 2,
    willUpdateSkus: 0,
    errors: [],
    warnings: [],
    ...patch,
  }
}

describe('previewCards', () => {
  it('按固定顺序输出四张计数卡', () => {
    const cards = previewCards(report())
    expect(cards.map(c => c.key)).toEqual(['spuNew', 'spuUpdate', 'skuNew', 'skuUpdate'])
    expect(cards.map(c => c.value)).toEqual([1, 0, 2, 0])
  })

  it('报告为空时全部归零，不渲染 undefined', () => {
    expect(previewCards(null).every(c => c.value === 0)).toBe(true)
  })
})

describe('resultCards', () => {
  it('映射执行结果', () => {
    const result: ImportResult = {
      createdSpus: 1,
      updatedSpus: 2,
      createdSkus: 3,
      updatedSkus: 4,
      skippedStockCells: 5,
    }
    expect(resultCards(result).map(c => c.value)).toEqual([1, 2, 3, 4])
    expect(resultCards(undefined).every(c => c.value === 0)).toBe(true)
  })
})

describe('hasBlockingError', () => {
  it('无错误可导入，有任一错误即拦截', () => {
    expect(hasBlockingError(report())).toBe(false)
    expect(hasBlockingError(report({ invalid: 1 }))).toBe(true)
    expect(hasBlockingError(report({ errors: [{ line: 2, field: 'price', message: 'x' }] }))).toBe(true)
  })

  it('没有报告（未上传）时视为不可导入', () => {
    expect(hasBlockingError(null)).toBe(true)
  })
})

describe('issuesByLine', () => {
  it('按行号升序聚合，同一行多条合并', () => {
    const groups = issuesByLine([
      { line: 5, field: 'price', message: '价格必须大于 0' },
      { line: 2, field: 'skuName', message: '必填' },
      { line: 5, field: 'stock', message: '必须是非负整数' },
    ])
    expect(groups.map(g => g.line)).toEqual([2, 5])
    expect(groups[1].items).toHaveLength(2)
  })

  it('空输入返回空数组', () => {
    expect(issuesByLine()).toEqual([])
  })
})

describe('issueText', () => {
  it('带字段名的拼成「字段：文案」，无字段名只出文案', () => {
    expect(
      issueText([
        { line: 1, field: 'price', message: '价格必须大于 0' },
        { line: 1, field: null, message: '整行不可用' },
      ]),
    ).toBe('price：价格必须大于 0；整行不可用')
  })
})

describe('previewSentence', () => {
  it('三种结论：空文件 / 有错 / 全部通过', () => {
    expect(previewSentence(null)).toContain('没有可导入的数据行')
    expect(previewSentence(report({ total: 0, valid: 0 }))).toContain('没有可导入的数据行')
    expect(previewSentence(report({ invalid: 1 }))).toBe('3 行中 1 行有问题，修好后再导入')
    expect(previewSentence(report())).toBe('3 行全部通过校验，确认后立即写入')
  })
})

describe('resultSentence', () => {
  it('只列有变化的项，库存忽略追加在末尾', () => {
    expect(
      resultSentence({
        createdSpus: 1,
        updatedSpus: 0,
        createdSkus: 2,
        updatedSkus: 0,
        skippedStockCells: 1,
      }),
    ).toBe('导入完成：新建 1 个商品、新建 2 个规格，忽略 1 处库存列')
  })

  it('全部为零时说明没有变化', () => {
    expect(
      resultSentence({ createdSpus: 0, updatedSpus: 0, createdSkus: 0, updatedSkus: 0, skippedStockCells: 0 }),
    ).toBe('导入完成，没有数据变化')
    expect(resultSentence(null)).toBe('导入完成')
  })
})
