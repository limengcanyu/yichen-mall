import { describe, expect, it } from 'vitest'
import type { ReplenishPreviewRow } from '../api'
import {
  STATUS_OPTIONS,
  arrivalProgressText,
  canReceive,
  canSubmitReceipt,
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
  receiptDefaults,
  receiptPayload,
  receiptTotal,
  receiveQtyError,
  receiveSentence,
  skippedSentence,
  statusTone,
  supplierGroupCount,
  suggestQtyLocal,
  type ReceiptDraft,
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

describe('拆单分组数（M57）', () => {
  it('未勾选返回 0', () => {
    expect(supplierGroupCount([row({ skuId: 1, supplierId: 1 })], [])).toBe(0)
  })

  it('同一供应商的多行算一组，未指定单独一组', () => {
    const rows = [
      row({ skuId: 1, supplierId: 1 }),
      row({ skuId: 2, supplierId: 1 }),
      row({ skuId: 3, supplierId: null }),
      row({ skuId: 4, supplierId: 2 }),
    ]
    expect(supplierGroupCount(rows, [1, 2])).toBe(1)
    expect(supplierGroupCount(rows, [1, 2, 3])).toBe(2)
    expect(supplierGroupCount(rows, [1, 2, 3, 4])).toBe(3)
    // 勾选里没出现在预览行的 id 不参与
    expect(supplierGroupCount(rows, [99])).toBe(0)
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

  it('按供应商拆成多张时点出张数与供应商（M57）', () => {
    expect(
      createSentence({
        replenishNo: null,
        created: 3,
        totalQty: 40,
        orderCount: 2,
        orders: [{ supplierName: '华东数码供应链' }, { supplierName: null }],
      }),
    ).toBe('按供应商拆成 2 张补货单（华东数码供应链、未指定供应商），3 个 SKU 共 40 件')
  })

  it('只有一张单时不提拆单', () => {
    expect(
      createSentence({
        replenishNo: 'RP20261225000002',
        created: 2,
        totalQty: 20,
        orderCount: 1,
        orders: [{ supplierName: '云栖自营仓' }],
      }),
    ).toBe('已生成 RP20261225000002，2 个 SKU 共 20 件')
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

  // ---------- M56 到货回填 ----------

  it('状态筛选项覆盖 0~4 五种状态', () => {
    expect(STATUS_OPTIONS.map(o => o.value)).toEqual([-1, 0, 1, 3, 4, 2])
  })

  it('状态色：待下单与部分到货要盯，已到货算收尾', () => {
    expect(statusTone(0)).toBe('warn')
    expect(statusTone(3)).toBe('warn')
    expect(statusTone(1)).toBe('ok')
    expect(statusTone(4)).toBe('ok')
    expect(statusTone(2)).toBe('muted')
  })

  it('只有已下单与部分到货能登记到货', () => {
    expect(canReceive(0)).toBe(false)
    expect(canReceive(1)).toBe(true)
    expect(canReceive(2)).toBe(false)
    expect(canReceive(3)).toBe(true)
    expect(canReceive(4)).toBe(false)
    expect(canReceive(null)).toBe(false)
  })

  it('到货进度文案带上剩余量', () => {
    expect(arrivalProgressText({ arrivedQty: 20, totalQty: 40 })).toBe('已到 20 / 40 件 · 剩 20 件')
    expect(arrivalProgressText({ arrivedQty: 0, totalQty: 10 })).toContain('剩 10 件')
    expect(arrivalProgressText({ arrivedQty: null, totalQty: null })).toBe('—')
  })

  it('草稿默认填满剩余量，已到齐的行不出现', () => {
    const rows = receiptDefaults([
      { id: 1, skuNo: 'SP1-01', skuName: '红 L', suggestQty: 10, arrivedQty: 4, remainQty: 6 },
      { id: 2, skuNo: 'SP1-02', skuName: '蓝 M', suggestQty: 5, arrivedQty: 5, remainQty: 0 },
    ])
    expect(rows).toHaveLength(1)
    expect(rows[0]).toMatchObject({ orderItemId: 1, remainQty: 6, qty: '6' })
  })

  it('草稿在缺 remainQty 时按 suggest-arrived 现算', () => {
    const rows = receiptDefaults([{ id: 7, suggestQty: 9, arrivedQty: 2 } as any])
    expect(rows[0].remainQty).toBe(7)
    expect(rows[0].qty).toBe('7')
    expect(rows[0].skuNo).toBe('')
  })

  it('单行校验：空行不算错，超收与非法字符报错', () => {
    const base: ReceiptDraft = {
      orderItemId: 1,
      skuNo: 'SP1-01',
      skuName: '红 L',
      suggestQty: 10,
      arrivedQty: 0,
      remainQty: 4,
      qty: '',
    }
    expect(receiveQtyError(base)).toBeNull()
    expect(receiveQtyError({ ...base, qty: '3' })).toBeNull()
    expect(receiveQtyError({ ...base, qty: '5' })).toContain('最多 4 件')
    expect(receiveQtyError({ ...base, qty: '0' })).toContain('至少 1 件')
    expect(receiveQtyError({ ...base, qty: '1.5' })).toContain('正整数')
    expect(receiveQtyError({ ...base, qty: 'abc' })).toContain('正整数')
  })

  it('合计与提交只算填好的合法行', () => {
    const rows: ReceiptDraft[] = [
      { orderItemId: 1, skuNo: 'A', skuName: 'a', suggestQty: 10, arrivedQty: 0, remainQty: 10, qty: '6' },
      { orderItemId: 2, skuNo: 'B', skuName: 'b', suggestQty: 8, arrivedQty: 0, remainQty: 8, qty: '' },
      { orderItemId: 3, skuNo: 'C', skuName: 'c', suggestQty: 4, arrivedQty: 0, remainQty: 4, qty: '9' },
    ]
    expect(receiptTotal(rows)).toBe(6)
    expect(receiptPayload(rows)).toEqual([{ orderItemId: 1, arrivedQty: 6 }])
    expect(canSubmitReceipt(rows)).toBe(false)
    expect(canSubmitReceipt([rows[0], rows[1]])).toBe(true)
    expect(canSubmitReceipt([rows[1]])).toBe(false)
  })

  it('登记结果结论句带状态与进度', () => {
    const text = receiveSentence({
      receiptNo: 'RR20261225000001',
      arrivedQty: 20,
      order: { statusLabel: '部分到货', arrivedQty: 20, totalQty: 40 },
    })
    expect(text).toContain('RR20261225000001 已入库 20 件')
    expect(text).toContain('部分到货（20 / 40 件）')
    expect(receiveSentence({})).toBe('到货已登记')
  })
})
