import { describe, expect, it } from 'vitest'
import {
  RETURN_CANCELED,
  RETURN_FINISHED,
  RETURN_PENDING,
  canCancel,
  canConfirm,
  defaultQty,
  detailTotalText,
  draftItems,
  lineReturnable,
  pickedLineCount,
  returnableLinesOf,
  returnableOf,
  rowSummaryText,
  statusCounts,
  statusTagType,
  statusText,
  sumReturnQty,
  tooLong,
  validateDraft,
  type DraftLine,
  type ReturnableLine,
} from './purchaseReturn'

function line(receiptItemId: number, rejected: number, returned = 0): ReturnableLine {
  return {
    receiptItemId,
    receiptNo: `RR2026122500000${receiptItemId}`,
    skuNo: `SP000100-${receiptItemId}`,
    rejectedQty: rejected,
    returnedQty: returned,
    returnableQty: Math.max(0, rejected - returned),
  }
}

describe('purchaseReturn', () => {
  it('statusText 覆盖三态与未知', () => {
    expect(statusText(RETURN_PENDING)).toBe('待退货')
    expect(statusText(RETURN_FINISHED)).toBe('已退货')
    expect(statusText(RETURN_CANCELED)).toBe('已取消')
    expect(statusText(9)).toBe('未知')
    expect(statusText(null)).toBe('—')
  })

  it('statusTagType 待退货橙、已退货绿、其余灰', () => {
    expect(statusTagType(RETURN_PENDING)).toBe('warning')
    expect(statusTagType(RETURN_FINISHED)).toBe('success')
    expect(statusTagType(RETURN_CANCELED)).toBe('info')
    expect(statusTagType(undefined)).toBe('info')
  })

  it('canConfirm / canCancel 只放行待退货', () => {
    expect(canConfirm(RETURN_PENDING)).toBe(true)
    expect(canConfirm(RETURN_FINISHED)).toBe(false)
    expect(canConfirm(RETURN_CANCELED)).toBe(false)
    expect(canCancel(RETURN_PENDING)).toBe(true)
    expect(canCancel(RETURN_FINISHED)).toBe(false)
  })

  it('returnableOf 拒收减已退，负值归零', () => {
    expect(returnableOf(8, 3)).toBe(5)
    expect(returnableOf(8, 8)).toBe(0)
    expect(returnableOf(3, 8)).toBe(0)
    expect(returnableOf(null, null)).toBe(0)
  })

  it('lineReturnable 优先用服务端 returnableQty，缺省时现算', () => {
    expect(
      lineReturnable({ receiptItemId: 1, returnableQty: 4, rejectedQty: 9, returnedQty: 1 }),
    ).toBe(4)
    expect(lineReturnable({ receiptItemId: 1, rejectedQty: 9, returnedQty: 1 })).toBe(8)
    expect(lineReturnable({ receiptItemId: 1, returnableQty: -2 })).toBe(0)
  })

  it('returnableLinesOf 拍平到货记录，只留可退 > 0 的行', () => {
    const rows = returnableLinesOf([
      {
        id: 9,
        receiptNo: 'RR0001',
        createdAt: '2026-12-25 10:00:00',
        items: [
          { receiptItemId: 31, orderItemId: 7, skuId: 1000, rejectedQty: 8, returnedQty: 5 },
          { receiptItemId: 32, orderItemId: 7, skuId: 1001, rejectedQty: 2, returnedQty: 2 },
        ],
      },
      {
        id: 10,
        receiptNo: 'RR0002',
        items: [{ receiptItemId: 40, rejectedQty: 1, returnedQty: 0 }],
      },
    ])
    expect(rows.map(r => r.receiptItemId)).toEqual([31, 40])
    expect(rows[0].returnableQty).toBe(3)
    expect(rows[0].receiptNo).toBe('RR0001')
    expect(returnableLinesOf(null)).toEqual([])
    expect(returnableLinesOf([{ id: 1, items: null }])).toEqual([])
  })

  it('returnableLinesOf 兼容到货行用 id 当 receiptItemId', () => {
    const rows = returnableLinesOf([{ id: 3, items: [{ id: 55, rejectedQty: 4 }] }])
    expect(rows).toHaveLength(1)
    expect(rows[0].receiptItemId).toBe(55)
  })

  it('defaultQty 勾选即填满可退', () => {
    expect(defaultQty(line(31, 8, 5))).toBe(3)
    expect(defaultQty(line(31, 8, 8))).toBe(0)
  })

  it('sumReturnQty / pickedLineCount 忽略空值与负数', () => {
    const draft: DraftLine[] = [
      { receiptItemId: 31, returnQty: 3 },
      { receiptItemId: 32, returnQty: null },
      { receiptItemId: 33, returnQty: -1 },
    ]
    expect(sumReturnQty(draft)).toBe(3)
    expect(pickedLineCount(draft)).toBe(1)
    expect(sumReturnQty(null)).toBe(0)
  })

  it('validateDraft 无可行时报错', () => {
    expect(validateDraft([], [])).toEqual({ ok: false, message: '这张补货单没有可退的拒收件' })
  })

  it('validateDraft 一行都没填时报错', () => {
    expect(validateDraft([{ receiptItemId: 31, returnQty: null }], [line(31, 8)]).message).toBe(
      '至少要退一行',
    )
    expect(validateDraft(null, [line(31, 8)]).message).toBe('至少要退一行')
  })

  it('validateDraft 件数非整数报错', () => {
    const result = validateDraft([{ receiptItemId: 31, returnQty: 1.5 }], [line(31, 8)])
    expect(result.ok).toBe(false)
    expect(result.message).toBe('退货件数必须填整数')
  })

  it('validateDraft 件数 < 1 报错', () => {
    expect(validateDraft([{ receiptItemId: 31, returnQty: 0 }], [line(31, 8)]).message).toBe(
      '退货件数至少 1 件',
    )
  })

  it('validateDraft 超可退报错并带 SKU 编码与两边数字', () => {
    const result = validateDraft([{ receiptItemId: 31, returnQty: 9 }], [line(31, 8)])
    expect(result.ok).toBe(false)
    expect(result.message).toBe('SP000100-31 可退 8 件，本次填了 9 件，请刷新后重试')
  })

  it('validateDraft 超 50 行报错', () => {
    const lines = Array.from({ length: 51 }, (_, i) => line(i + 1, 2))
    const draft = lines.map(l => ({ receiptItemId: l.receiptItemId, returnQty: 1 }))
    expect(validateDraft(draft, lines).message).toBe('一张单最多 50 行')
  })

  it('validateDraft 通过时 message 为空', () => {
    const lines = [line(31, 8, 5), line(32, 2)]
    const draft = [
      { receiptItemId: 31, returnQty: 3 },
      { receiptItemId: 32, returnQty: 2 },
    ]
    expect(validateDraft(draft, lines)).toEqual({ ok: true, message: '' })
  })

  it('draftItems 只提交件数 ≥1 的行并保持顺序', () => {
    const draft: DraftLine[] = [
      { receiptItemId: 32, returnQty: 2 },
      { receiptItemId: 31, returnQty: null },
      { receiptItemId: 33, returnQty: 1 },
    ]
    expect(draftItems(draft)).toEqual([
      { receiptItemId: 32, returnQty: 2 },
      { receiptItemId: 33, returnQty: 1 },
    ])
    expect(draftItems(undefined)).toEqual([])
  })

  it('statusCounts 按三态计数', () => {
    const counts = statusCounts([
      { status: RETURN_PENDING },
      { status: RETURN_PENDING },
      { status: RETURN_FINISHED },
      { status: RETURN_CANCELED },
      { status: null },
    ])
    expect(counts).toEqual({ pending: 2, finished: 1, canceled: 1 })
    expect(statusCounts(null)).toEqual({ pending: 0, finished: 0, canceled: 0 })
  })

  it('rowSummaryText 与 detailTotalText 的文案口径', () => {
    expect(rowSummaryText({ itemCount: 2, totalQty: 8 })).toBe('2 行 · 8 件')
    expect(rowSummaryText({})).toBe('0 行 · 0 件')
    expect(detailTotalText([{ returnQty: 3 }, { returnQty: 5 }])).toBe('共 8 件 · 2 行')
    expect(detailTotalText(null)).toBe('共 0 件 · 0 行')
  })

  it('tooLong 超过上限才算长', () => {
    expect(tooLong('a'.repeat(100), 100)).toBe(false)
    expect(tooLong('a'.repeat(101), 100)).toBe(true)
    expect(tooLong(null, 100)).toBe(false)
  })
})
