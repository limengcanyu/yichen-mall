import { describe, expect, it } from 'vitest'
import type { PurchaseInvoiceLine } from '../api'
import {
  RED_FULL,
  RED_NONE,
  RED_PARTIAL,
  defaultRedLines,
  netAmountOf,
  overPaidOf,
  redCapOf,
  redBlockedReason,
  redDraftBlockedReason,
  redStatusTagType,
  redStatusText,
  sumRedAmounts,
} from './purchaseInvoiceRed'

function line(id: number, invoiceAmount: number, redAmount = 0): PurchaseInvoiceLine {
  return {
    id,
    receiptId: 30 + id,
    receiptNo: `RR2026122800000${id}`,
    invoiceAmount,
    payableAmount: invoiceAmount,
    invoicedAmount: invoiceAmount,
    openBefore: 0,
    diffAfter: 0,
    paidAmount: 0,
    redAmount,
    redCap: netAmountOf(invoiceAmount, redAmount),
  }
}

const base = {
  redInvoiceNo: 'HZ20261230001',
  redDate: '2026-12-30',
  today: '2026-12-30',
  invoiceDate: '2026-12-20',
  reason: '金额开错，重开',
}

describe('purchaseInvoiceRed 算式', () => {
  it('净票额扣已红冲并收敛到 0', () => {
    expect(netAmountOf(1200, 100)).toBe(1100)
    expect(netAmountOf(100, 120)).toBe(0)
    expect(netAmountOf(null, null)).toBe(0)
  })

  it('行可再冲 = 本行开票 − 已红冲', () => {
    expect(redCapOf(line(7, 600, 500))).toBe(100)
    expect(redCapOf(line(7, 600, 600))).toBe(0)
    expect(redCapOf(line(7, 600))).toBe(600)
  })

  it('超付只算已付超过净额的部分', () => {
    expect(overPaidOf(700, 600)).toBe(100)
    expect(overPaidOf(500, 600)).toBe(0)
    expect(overPaidOf(null, null)).toBe(0)
  })

  it('明细合计按分累加', () => {
    expect(sumRedAmounts([{ amount: 0.1 }, { amount: 0.2 }])).toBe(0.3)
    expect(sumRedAmounts([{ amount: null }, { amount: 50 }])).toBe(50)
  })

  it('默认行只列出还有额度的行、金额留空', () => {
    const rows = defaultRedLines([line(7, 600, 100), line(8, 50, 50)])
    expect(rows).toEqual([{ invoiceItemId: 7, amount: null }])
  })
})

describe('purchaseInvoiceRed 状态展示', () => {
  it('三态文案与配色', () => {
    expect(redStatusText(RED_NONE)).toBe('未红冲')
    expect(redStatusText(RED_PARTIAL)).toBe('部分红冲')
    expect(redStatusText(RED_FULL)).toBe('全额红冲')
    expect(redStatusText(null)).toBe('未红冲')
    expect(redStatusTagType(RED_FULL)).toBe('danger')
    expect(redStatusTagType(RED_PARTIAL)).toBe('warning')
    expect(redStatusTagType(RED_NONE)).toBe('info')
  })
  it('红冲按钮的禁用原因', () => {
    expect(redBlockedReason({ status: 1, netAmount: 100 })).toBe('')
    expect(redBlockedReason({ status: 2, netAmount: 100 })).toBe('已作废的发票不能登记红冲（额度已全额释放）')
    expect(redBlockedReason({ status: 1, netAmount: 0 })).toBe('这张票已全额红冲，没有可冲额度')
    expect(redBlockedReason({ status: 1, netAmount: null })).toBe('这张票已全额红冲，没有可冲额度')
  })
})

describe('purchaseInvoiceRed 前置校验', () => {
  it('通过时返回空串', () => {
    expect(redDraftBlockedReason({ ...base, lines: [{ invoiceItemId: 7, amount: 100, redCap: 600 }] })).toBe('')
  })

  it('红字发票号必填且 2~64 字', () => {
    expect(redDraftBlockedReason({ ...base, redInvoiceNo: '  ', lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('请填写红字发票号')
    expect(redDraftBlockedReason({ ...base, redInvoiceNo: 'H', lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('红字发票号 2~64 字')
    expect(redDraftBlockedReason({ ...base, redInvoiceNo: 'H'.repeat(65), lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('红字发票号 2~64 字')
  })

  it('日期不晚于今天、不早于原票开票日', () => {
    expect(redDraftBlockedReason({ ...base, redDate: '', lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('请选择红冲日期')
    expect(redDraftBlockedReason({ ...base, redDate: '2026-12-31', lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('红冲日期不能晚于今天')
    expect(redDraftBlockedReason({ ...base, redDate: '2026-12-19', lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('红冲日期不能早于原票开票日')
  })

  it('原因 2~100 字', () => {
    expect(redDraftBlockedReason({ ...base, reason: '错', lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('红冲原因至少 2 字')
    expect(redDraftBlockedReason({ ...base, reason: '错'.repeat(101), lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }] }))
      .toBe('红冲原因最多 100 字')
  })

  it('明细行数与逐行额度', () => {
    expect(redDraftBlockedReason({ ...base, lines: [] })).toBe('这张票已经没有可冲的额度')
    expect(redDraftBlockedReason({
      ...base,
      lines: [{ invoiceItemId: 7, amount: null, redCap: 6 }, { invoiceItemId: 8, amount: null, redCap: 6 }],
    })).toBe('请至少填写一行红冲额')
    expect(redDraftBlockedReason({
      ...base,
      lines: [{ invoiceItemId: 7, amount: null, redCap: 6 }, { invoiceItemId: 8, amount: 3, redCap: 6 }],
    })).toBe('')
    expect(redDraftBlockedReason({
      ...base,
      lines: Array.from({ length: 51 }, (_, i) => ({ invoiceItemId: i + 1, amount: 1, redCap: 6 })),
    })).toBe('一张红字发票最多冲 50 行')
    expect(redDraftBlockedReason({
      ...base,
      lines: [{ invoiceItemId: 7, amount: 1, redCap: 6 }, { invoiceItemId: 7, amount: 2, redCap: 6 }],
    })).toBe('同一行只能冲一次')
    expect(redDraftBlockedReason({ ...base, lines: [{ invoiceItemId: 7, amount: 0, redCap: 6 }] }))
      .toBe('每行红冲额必须大于 0')
    expect(redDraftBlockedReason({ ...base, lines: [{ invoiceItemId: 7, amount: 7, redCap: 6 }] }))
      .toBe('本行红冲额超过可冲额度 6.00')
  })
})
