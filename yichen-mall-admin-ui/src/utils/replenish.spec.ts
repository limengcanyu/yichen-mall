import { describe, expect, it } from 'vitest'
import type { ReplenishPreviewRow } from '../api'
import {
  coverDaysHint,
  coverSentence,
  createSentence,
  formatDaily,
  noRuleLowSentence,
  parseCoverDays,
  rowSelectable,
  salesDaysHint,
  selectAllState,
  selectableSkuIds,
  selectedSummary,
  skippedSentence,
  statusTone,
  suggestQtyLocal,
} from './replenish'

function row(over: Partial<ReplenishPreviewRow> = {}): ReplenishPreviewRow {
  return {
    skuId: 1,
    skuNo: 'SKU-1',
    skuName: '规格1',
    spuName: '商品1',
    availableStock: 0,
    dailySales: 0,
    coverDays: 15,
    safetyStock: 5,
    minOrderQty: 1,
    suggestQty: 5,
    hasRule: true,
    ...over,
  }
}

describe('statusTone', () => {
  it('待下单要盯、已下单收尾、其余灰掉', () => {
    expect(statusTone(0)).toBe('warn')
    expect(statusTone(1)).toBe('ok')
    expect(statusTone(2)).toBe('muted')
    expect(statusTone(9)).toBe('muted')
  })
})

describe('formatDaily / salesDaysHint', () => {
  it('日均固定两位小数，空值当 0', () => {
    expect(formatDaily(1.2)).toBe('1.20')
    expect(formatDaily(null)).toBe('0.00')
    expect(formatDaily(undefined)).toBe('0.00')
  })

  it('文案写清窗口口径', () => {
    expect(salesDaysHint(30)).toContain('近 30 天已付款件数 ÷ 30')
  })
})

describe('suggestQtyLocal（与后端同口径）', () => {
  it('库存已覆盖目标时返回 0', () => {
    expect(suggestQtyLocal({ dailySales: 1, coverDays: 15, safetyStock: 5, availableStock: 100, minOrderQty: 1 })).toBe(0)
  })

  it('按起订量向上取整', () => {
    // 目标 ceil(1.2×15)+5=23，可售 8，缺 15，起订 6 → 18
    expect(suggestQtyLocal({ dailySales: 1.2, coverDays: 15, safetyStock: 5, availableStock: 8, minOrderQty: 6 })).toBe(18)
  })

  it('零销量兜底为安全库存', () => {
    expect(suggestQtyLocal({ dailySales: 0, coverDays: 15, safetyStock: 5, availableStock: 0, minOrderQty: 1 })).toBe(5)
  })

  it('非法入参兜底（覆盖天数 0 → 1 天、起订量 0 → 1）', () => {
    expect(suggestQtyLocal({ dailySales: 3, coverDays: 0, safetyStock: -9, availableStock: 0, minOrderQty: 0 })).toBe(3)
  })

  it('小数需求向上取整', () => {
    expect(suggestQtyLocal({ dailySales: 0.34, coverDays: 15, safetyStock: 0, availableStock: 0, minOrderQty: 1 })).toBe(6)
  })
})

describe('coverSentence', () => {
  it('缺货时给出算式', () => {
    const text = coverSentence({ dailySales: 1.2, coverDays: 15, safetyStock: 5, availableStock: 8, minOrderQty: 6, suggestQty: 18 })
    expect(text).toContain('目标 23 件')
    expect(text).toContain('= 15 件')
    expect(text).toContain('取整后 18 件')
  })

  it('不缺货时说明已覆盖', () => {
    const text = coverSentence({ dailySales: 0, coverDays: 15, safetyStock: 5, availableStock: 100, minOrderQty: 1, suggestQty: 0 })
    expect(text).toContain('不需要补货')
  })
})

describe('parseCoverDays / coverDaysHint', () => {
  it('留空为 null（按各 SKU 规则）', () => {
    expect(parseCoverDays('')).toBeNull()
    expect(parseCoverDays(null)).toBeNull()
    expect(coverDaysHint('')).toBeNull()
  })

  it('1~90 的整数通过', () => {
    expect(parseCoverDays('30')).toBe(30)
    expect(parseCoverDays(90)).toBe(90)
    expect(coverDaysHint('30')).toBeNull()
  })

  it('越界与小数给出提示', () => {
    expect(parseCoverDays('0')).toBeNull()
    expect(parseCoverDays('91')).toBeNull()
    expect(parseCoverDays('2.5')).toBeNull()
    expect(coverDaysHint('0')).toContain('1~90')
  })
})

describe('勾选逻辑', () => {
  it('只有「有规则且缺货」的行可勾选', () => {
    expect(rowSelectable(row())).toBe(true)
    expect(rowSelectable(row({ suggestQty: 0 }))).toBe(false)
    expect(rowSelectable(row({ hasRule: false }))).toBe(false)
    expect(selectableSkuIds([row({ skuId: 1 }), row({ skuId: 2, suggestQty: 0 }), row({ skuId: 3 })])).toEqual([1, 3])
  })

  it('全选三态', () => {
    const rows = [row({ skuId: 1 }), row({ skuId: 2 })]
    expect(selectAllState(rows, [])).toBe('none')
    expect(selectAllState(rows, [1])).toBe('part')
    expect(selectAllState(rows, [1, 2])).toBe('all')
    expect(selectAllState([row({ suggestQty: 0 })], [])).toBe('none')
  })

  it('合计件数只算实际勾选的', () => {
    const rows = [row({ skuId: 1, suggestQty: 40 }), row({ skuId: 2, suggestQty: 6 })]
    expect(selectedSummary(rows, [1])).toEqual({ count: 1, qty: 40 })
    expect(selectedSummary(rows, [1, 2])).toEqual({ count: 2, qty: 46 })
  })
})

describe('结论句', () => {
  it('全部被跳过时说明未生成', () => {
    expect(createSentence({ replenishNo: null, created: 0, totalQty: 0 })).toContain('未生成补货单')
  })

  it('生成成功时报单号与件数', () => {
    expect(createSentence({ replenishNo: 'RP20261225000001', created: 2, totalQty: 46 })).toBe(
      '已生成 RP20261225000001，2 个 SKU 共 46 件',
    )
  })

  it('跳过原因按原因归类', () => {
    const text = skippedSentence([
      { skuId: 1, reason: '库存充足，无需补货' },
      { skuId: 2, reason: '库存充足，无需补货' },
      { skuId: 3, reason: '已有待下单的补货单' },
    ])
    expect(text).toContain('3 个 SKU 未进单')
    expect(text).toContain('库存充足，无需补货 2 个')
    expect(skippedSentence([])).toBe('')
  })

  it('未配置规则的低库存提示', () => {
    expect(noRuleLowSentence(0)).toContain('没有')
    expect(noRuleLowSentence(3)).toContain('3 个 SKU')
  })
})
