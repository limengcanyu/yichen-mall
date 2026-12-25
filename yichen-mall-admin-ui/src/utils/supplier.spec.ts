import { describe, expect, it } from 'vitest'
import {
  normalizeSupplierCode,
  skuSupplierText,
  skuSupplierWarn,
  splitSummary,
  supplierLabel,
  supplierOptionLabel,
  supplierSelectLabel,
  supplierStatusText,
  supplierTagType,
  validateSupplierCode,
} from './supplier'

describe('validateSupplierCode', () => {
  it('留空表示自动生成，不报错', () => {
    expect(validateSupplierCode('')).toBe('')
    expect(validateSupplierCode('   ')).toBe('')
    expect(validateSupplierCode(null)).toBe('')
  })

  it('手填正常编码通过（小写也通过，页面会先转大写）', () => {
    expect(validateSupplierCode('sup-east')).toBe('')
    expect(validateSupplierCode('EAST01')).toBe('')
  })

  it('非法字符与过短过长的编码被拦下', () => {
    expect(validateSupplierCode('S')).toContain('2~32')
    expect(validateSupplierCode('_EAST')).toContain('2~32')
    expect(validateSupplierCode('东区')).toContain('2~32')
    expect(validateSupplierCode('A'.repeat(33))).toContain('32')
  })

  it('不得占用 SUP+数字 自动号段', () => {
    expect(validateSupplierCode('SUP0001')).toContain('自动号段')
    expect(validateSupplierCode('sup12')).toContain('自动号段')
  })

  it('normalizeSupplierCode 去空白转大写', () => {
    expect(normalizeSupplierCode(' sup0001x ')).toBe('SUP0001X')
  })
})

describe('supplierLabel / 状态', () => {
  it('未指定统一文案', () => {
    expect(supplierLabel(null)).toBe('未指定供应商')
    expect(supplierLabel('  ')).toBe('未指定供应商')
    expect(supplierLabel('华东数码供应链')).toBe('华东数码供应链')
  })

  it('状态文案与标签色', () => {
    expect(supplierStatusText(1)).toBe('启用')
    expect(supplierStatusText(0)).toBe('停用')
    expect(supplierStatusText(undefined)).toBe('启用')
    expect(supplierTagType(0)).toBe('info')
    expect(supplierTagType(1)).toBe('success')
  })
})

describe('skuSupplierText / skuSupplierWarn', () => {
  it('未指定与停用的展示', () => {
    expect(skuSupplierText({ supplierName: '深圳优选电子' })).toBe('深圳优选电子')
    expect(skuSupplierText({ supplierName: null })).toBe('未指定供应商')
    expect(skuSupplierText({ supplierName: '深圳优选电子', supplierInactive: true })).toBe(
      '深圳优选电子 · 已停用',
    )
  })

  it('只有停用才给警告样式', () => {
    expect(skuSupplierWarn({ supplierInactive: true })).toBe(true)
    expect(skuSupplierWarn({ supplierInactive: false })).toBe(false)
    expect(skuSupplierWarn({})).toBe(false)
  })
})

describe('splitSummary', () => {
  it('一张单不占位', () => {
    expect(splitSummary([])).toBe('')
    expect(splitSummary(null)).toBe('')
    expect(
      splitSummary([{ orderId: 1, replenishNo: 'RP1', itemCount: 1, totalQty: 3 }]),
    ).toBe('')
  })

  it('多张单列出供应商名', () => {
    expect(
      splitSummary([
        { orderId: 1, replenishNo: 'RP1', supplierName: '华东数码供应链', itemCount: 2, totalQty: 8 },
        { orderId: 2, replenishNo: 'RP2', supplierName: null, itemCount: 1, totalQty: 4 },
      ]),
    ).toBe('2 张 · 华东数码供应链 / 未指定供应商')
  })
})

describe('supplierSelectLabel', () => {
  it('选中回填只显示名称', () => {
    expect(supplierSelectLabel({ name: '华东数码供应链', status: 1 })).toBe('华东数码供应链')
    expect(supplierSelectLabel({ name: '云栖自营仓', status: 0 })).toBe('云栖自营仓（已停用）')
  })
})

describe('supplierOptionLabel', () => {
  it('编码/名称/停用标记', () => {
    expect(supplierOptionLabel({ code: 'SUP0001', name: '华东数码供应链', status: 1 })).toBe(
      'SUP0001 · 华东数码供应链',
    )
    expect(supplierOptionLabel({ code: null, name: '云栖自营仓', status: 0 })).toBe(
      '云栖自营仓（已停用）',
    )
  })
})
