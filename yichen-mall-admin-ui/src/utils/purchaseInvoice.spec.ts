import { describe, expect, it } from 'vitest'
import type { PurchaseInvoiceOpenReceipt } from '../api'
import {
  INVOICE_STATUS_ACTIVE,
  INVOICE_STATUS_VOIDED,
  amountText,
  canVoid,
  defaultAmounts,
  diffText,
  diffTone,
  draftBlockedReason,
  draftTotals,
  invoicePayTagType,
  paidUnpaidText,
  invoiceStatusTagType,
  invoiceStatusText,
  invoiceTotals,
  openReceiptLabel,
  remainingAmount,
  sumInvoiceAmounts,
  taxAmountOf,
  voidBlockedReason,
} from './purchaseInvoice'

function openRow(over: Partial<PurchaseInvoiceOpenReceipt> = {}): PurchaseInvoiceOpenReceipt {
  return {
    receiptId: 31,
    receiptNo: 'RR20261228000001',
    arrivedAt: '2026-12-28T09:00:00',
    supplierId: 1,
    supplierName: '华东数码供应链',
    payableAmount: 1200,
    invoicedAmount: 0,
    openAmount: 1200,
    ...over,
  }
}

const TODAY = '2026-12-29'

function draft(over: Partial<Parameters<typeof draftBlockedReason>[0]> = {}) {
  return {
    supplierId: 1 as number | null,
    invoiceNo: 'FP001',
    invoiceDate: TODAY,
    taxRate: 13,
    today: TODAY,
    lines: [{ receiptId: 31, amount: 1200, openAmount: 1200 }],
    ...over,
  }
}

describe('采购发票金额算式', () => {
  it('税额按分四舍五入，与后端 HALF_UP 同口径', () => {
    expect(taxAmountOf(1200, 13)).toBe(156)
    expect(taxAmountOf(100.05, 13)).toBe(13.01)
    expect(taxAmountOf(99.99, 0)).toBe(0)
    expect(taxAmountOf(1200, 6)).toBe(72)
    expect(taxAmountOf(1200, 9)).toBe(108)
  })

  it('三个金额恒等：total = amount + tax', () => {
    const totals = invoiceTotals(1200, 13)
    expect(totals).toEqual({ amount: 1200, tax: 156, total: 1356 })
    const zero = invoiceTotals(88.88, 0)
    expect(zero.total).toBe(zero.amount + zero.tax)
  })

  it('多行合计按分累加，不出浮点尾差', () => {
    expect(sumInvoiceAmounts([{ amount: 0.1 }, { amount: 0.2 }])).toBe(0.3)
    expect(sumInvoiceAmounts([{ amount: 600 }, { amount: 600 }])).toBe(1200)
    expect(sumInvoiceAmounts([{ amount: null }, { amount: 5 }])).toBe(5)
  })

  it('草稿合计带行数', () => {
    const totals = draftTotals([{ amount: 600 }, { amount: 600 }], 13)
    expect(totals).toEqual({ amount: 1200, tax: 156, total: 1356, count: 2 })
  })
})

describe('待开票与价差', () => {
  it('待开票额不为负（容差内超开显示 0）', () => {
    expect(remainingAmount(1200, 600)).toBe(600)
    expect(remainingAmount(1200, 1200.01)).toBe(0)
    expect(remainingAmount(null, 0)).toBe(0)
  })

  it('缺价金额渲染 — 而不是 0.00', () => {
    expect(amountText(null)).toBe('—')
    expect(amountText(undefined)).toBe('—')
    expect(amountText(1200)).toBe('1,200.00')
  })

  it('价差带符号与语气', () => {
    expect(diffText(null)).toBe('—')
    expect(diffText(0)).toBe('0.00')
    expect(diffText(0.02)).toBe('+0.02')
    expect(diffText(-600)).toBe('−600.00')
    expect(diffTone(null)).toBe('none')
    expect(diffTone(0)).toBe('zero')
    expect(diffTone(1)).toBe('plus')
    expect(diffTone(-1)).toBe('minus')
  })
})

describe('状态与按钮', () => {
  it('有效绿、作废灰', () => {
    expect(invoiceStatusTagType(INVOICE_STATUS_ACTIVE)).toBe('success')
    expect(invoiceStatusTagType(INVOICE_STATUS_VOIDED)).toBe('info')
    expect(invoiceStatusText(INVOICE_STATUS_ACTIVE)).toBe('有效')
    expect(invoiceStatusText(INVOICE_STATUS_VOIDED)).toBe('已作废')
  })

  it('已作废不能再次作废', () => {
    expect(canVoid(INVOICE_STATUS_ACTIVE)).toBe(true)
    expect(canVoid(INVOICE_STATUS_VOIDED)).toBe(false)
    expect(voidBlockedReason(INVOICE_STATUS_VOIDED)).toContain('已作废')
    expect(voidBlockedReason(INVOICE_STATUS_ACTIVE)).toBe('')
  })
})

describe('可开票行文案与默认金额', () => {
  it('一句话说清入库 / 已开 / 待开', () => {
    expect(openReceiptLabel(openRow({ invoicedAmount: 600, openAmount: 600 })))
      .toBe('入库 1,200.00 · 已开 600.00 · 待开 600.00')
  })

  it('默认按待开票额全额开', () => {
    expect(defaultAmounts([openRow(), openRow({ receiptId: 32, openAmount: 88.5 })]))
      .toEqual([{ receiptId: 31, amount: 1200 }, { receiptId: 32, amount: 88.5 }])
  })
})

describe('登记草稿前置校验', () => {
  it('合法草稿不拦', () => {
    expect(draftBlockedReason(draft())).toBe('')
  })

  it('按顺序给出第一条拦因', () => {
    expect(draftBlockedReason(draft({ supplierId: null }))).toBe('请先选择供应商')
    expect(draftBlockedReason(draft({ invoiceNo: '  ' }))).toBe('请填写供应商发票号')
    expect(draftBlockedReason(draft({ invoiceNo: 'x'.repeat(33) }))).toBe('发票号最多 32 字')
    expect(draftBlockedReason(draft({ invoiceDate: '' }))).toBe('请选择开票日期')
    expect(draftBlockedReason(draft({ invoiceDate: '2026-12-30' }))).toBe('开票日期不能晚于今天')
    expect(draftBlockedReason(draft({ taxRate: 3 }))).toBe('税率只能是 0 / 6 / 9 / 13')
    expect(draftBlockedReason(draft({ lines: [] }))).toBe('请至少勾选一张到货单')
  })

  it('同一到货单重复、金额为零、超待开都拦', () => {
    expect(draftBlockedReason(draft({
      lines: [
        { receiptId: 31, amount: 100, openAmount: 1200 },
        { receiptId: 31, amount: 100, openAmount: 1200 },
      ],
    }))).toBe('同一张到货单只能填一次')
    expect(draftBlockedReason(draft({ lines: [{ receiptId: 31, amount: 0, openAmount: 1200 }] })))
      .toBe('每行开票金额必须大于 0')
    expect(draftBlockedReason(draft({ lines: [{ receiptId: 31, amount: 1200.02, openAmount: 1200 }] })))
      .toContain('超过该单待开票额')
  })

  it('容差 1 分内允许', () => {
    expect(draftBlockedReason(draft({ lines: [{ receiptId: 31, amount: 1200.01, openAmount: 1200 }] })))
      .toBe('')
  })
})

describe('票的付款状态（M80）', () => {
  it('三态配色：未付红、部分付黄、已付清绿（未知按未付）', () => {
    expect(invoicePayTagType(1)).toBe('danger')
    expect(invoicePayTagType(2)).toBe('warning')
    expect(invoicePayTagType(3)).toBe('success')
    expect(invoicePayTagType(undefined)).toBe('danger')
  })

  it('已付 / 未付一行文案，空值按 0 写（票额 0 也成立）', () => {
    expect(paidUnpaidText(200, 400)).toBe('已付 200.00 / 未付 400.00')
    expect(paidUnpaidText(null, undefined)).toBe('已付 0.00 / 未付 0.00')
  })
})
