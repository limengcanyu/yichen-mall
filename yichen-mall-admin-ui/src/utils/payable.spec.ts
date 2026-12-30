import { describe, expect, it } from 'vitest'
import type { PayableAging, PayableRow, PurchaseInvoicePaymentOption } from '../api'
import {
  ALL_STATUS,
  PAYABLE_DAY_OPTIONS,
  PAYABLE_STATUS_OPTIONS,
  PAYMENT_METHOD_OPTIONS,
  STATUS_PAID,
  STATUS_PARTIAL,
  STATUS_PENDING_COST,
  STATUS_UNPAID,
  agingBucketOf,
  agingSegmentsOf,
  amountText,
  canPayOf,
  clearAmountsOf,
  dateText,
  dateTimeText,
  daysTextOf,
  dueTextOf,
  fillTotalOf,
  fillUnpaidOf,
  filledCountOf,
  invoiceCapOf,
  itemErrorOf,
  lineToneOf,
  moneyText,
  overdueAgingOf,
  overdueRatioTextOf,
  overdueTextOf,
  payBlockReasonOf,
  payCapOf,
  payErrorsOf,
  payItemsOf,
  payProgressOf,
  payableDraftsOf,
  paymentDaysTextOf,
  paymentStatusTagTypeOf,
  paymentStatusTextOf,
  round2,
  statusParamOf,
  statusTagTypeOf,
  statusTextOf,
  sumAgingOf,
  fillTicketsOf,
  ticketCapOf,
  ticketDraftsOf,
  ticketErrorOf,
  ticketErrorsOf,
  ticketFilledCountOf,
  ticketGroupsOf,
  ticketItemsOf,
  unpaidInvoiceTextOf,
  supplierParamOf,
  supplierTipOf,
} from './payable'

function row(over: Partial<PayableRow> = {}): PayableRow {
  return {
    receiptId: 31,
    receiptNo: 'RR20261227000001',
    replenishNo: 'CG20261225000001',
    supplierId: 1,
    supplierName: '华东数码供应链',
    arrivedAt: '2026-12-20T10:12:00',
    paymentDays: 30,
    dueDate: '2027-01-19',
    payableAmount: 1180,
    paidAmount: 600,
    unpaidAmount: 580,
    overdue: false,
    overdueDays: null,
    status: STATUS_PARTIAL,
    statusLabel: '部分已付',
    missingCostRows: 0,
    invoicedAmount: 600,
    openInvoiceAmount: 580,
    invoiceStatus: 1,
    invoiceStatusLabel: '部分开票',
    invoiceNo: null,
    ...over,
  }
}

function aging(over: Partial<PayableAging> = {}): PayableAging {
  return {
    notDue: 3200,
    d0to30: 1200,
    d31to60: 460,
    d61to90: 0,
    d90plus: 0,
    ...over,
  }
}

describe('payable 口径常量', () => {
  it('takes three day windows in backend order', () => {
    expect(PAYABLE_DAY_OPTIONS).toEqual([30, 90, 180])
    expect(daysTextOf(90)).toBe('近 90 天')
  })

  it('keeps status 3 unused and lists five filter options', () => {
    expect(PAYABLE_STATUS_OPTIONS.map(option => option.value)).toEqual([null, 0, 1, 2, 4])
  })

  it('uses -1 for the all-status radio and strips it from the request', () => {
    expect(ALL_STATUS).toBe(-1)
    expect(statusParamOf(ALL_STATUS)).toBeUndefined()
    expect(statusParamOf(0)).toBe(0)
    expect(statusParamOf(4)).toBe(4)
  })

  it('maps three payment methods', () => {
    expect(PAYMENT_METHOD_OPTIONS.map(option => option.label)).toEqual(['银行转账', '现金', '其它'])
  })
})

describe('statusTextOf / statusTagTypeOf', () => {
  it('labels four payable statuses', () => {
    expect(statusTextOf(STATUS_UNPAID)).toBe('未付')
    expect(statusTextOf(STATUS_PARTIAL)).toBe('部分已付')
    expect(statusTextOf(STATUS_PAID)).toBe('已付清')
    expect(statusTextOf(STATUS_PENDING_COST)).toBe('金额待补')
    expect(statusTextOf(99)).toBe('未知')
    expect(statusTextOf(null)).toBe('未知')
  })

  it('colors unpaid red and pending-cost grey', () => {
    expect(statusTagTypeOf(STATUS_UNPAID)).toBe('danger')
    expect(statusTagTypeOf(STATUS_PARTIAL)).toBe('warning')
    expect(statusTagTypeOf(STATUS_PAID)).toBe('success')
    expect(statusTagTypeOf(STATUS_PENDING_COST)).toBe('info')
    expect(statusTagTypeOf(undefined)).toBe('info')
  })

  it('labels payment records', () => {
    expect(paymentStatusTextOf(0)).toBe('有效')
    expect(paymentStatusTextOf(1)).toBe('已撤销')
    expect(paymentStatusTagTypeOf(1)).toBe('info')
    expect(paymentStatusTagTypeOf(0)).toBe('success')
  })
})

describe('金额与时间展示', () => {
  it('renders null amounts as dash, never as 0.00', () => {
    expect(amountText(null)).toBe('—')
    expect(moneyText(null)).toBe('—')
    expect(moneyText(1180)).toBe('¥1,180.00')
    expect(moneyText(0)).toBe('¥0.00')
  })

  it('drops seconds from timestamps', () => {
    expect(dateTimeText('2026-12-20T10:12:00')).toBe('2026-12-20 10:12')
    expect(dateTimeText(null)).toBe('—')
    expect(dateText('2027-01-19')).toBe('2027-01-19')
    expect(dateText('2026-12-20T10:12:00')).toBe('2026-12-20')
    expect(dateText(undefined)).toBe('—')
  })

  it('writes 0 days as cash on delivery', () => {
    expect(paymentDaysTextOf(0)).toBe('现结')
    expect(paymentDaysTextOf(30)).toBe('30 天')
    expect(paymentDaysTextOf(null)).toBe('—')
  })

  it('joins due date with term', () => {
    expect(dueTextOf(row())).toBe('2027-01-19 · 30 天')
    expect(dueTextOf(row({ paymentDays: 0 }))).toBe('2027-01-19 · 现结')
    expect(dueTextOf(null)).toBe('—')
  })
})

describe('逾期判定只认后端布尔', () => {
  it('shows dash when not overdue even with stale days', () => {
    expect(overdueTextOf(row({ overdue: false, overdueDays: 12 }))).toBe('—')
    expect(overdueTextOf(null)).toBe('—')
  })

  it('shows overdue days when flagged', () => {
    expect(overdueTextOf(row({ overdue: true, overdueDays: 12 }))).toBe('逾期 12 天')
    expect(overdueTextOf(row({ overdue: true, overdueDays: null }))).toBe('逾期 0 天')
  })

  it('buckets overdue days into five tones', () => {
    expect(agingBucketOf(row({ overdue: false }))).toBe(0)
    expect(agingBucketOf(row({ overdue: true, overdueDays: 1 }))).toBe(1)
    expect(agingBucketOf(row({ overdue: true, overdueDays: 30 }))).toBe(1)
    expect(agingBucketOf(row({ overdue: true, overdueDays: 31 }))).toBe(2)
    expect(agingBucketOf(row({ overdue: true, overdueDays: 61 }))).toBe(3)
    expect(agingBucketOf(row({ overdue: true, overdueDays: 91 }))).toBe(4)
  })
})

describe('付款进度与可付判据', () => {
  it('computes progress percent', () => {
    expect(payProgressOf(row())).toBe(51)
    expect(payProgressOf(row({ paidAmount: 0 }))).toBe(0)
    expect(payProgressOf(row({ paidAmount: 1180, payableAmount: 1180 }))).toBe(100)
  })

  it('never divides by missing amount', () => {
    expect(payProgressOf(row({ payableAmount: null, paidAmount: null }))).toBe(0)
    expect(payProgressOf(row({ payableAmount: 0, paidAmount: 0 }))).toBe(0)
    expect(payProgressOf(null)).toBe(0)
  })

  it('blocks pending-cost rows from paying', () => {
    const pending = row({
      status: STATUS_PENDING_COST,
      payableAmount: null,
      unpaidAmount: null,
      missingCostRows: 2,
    })
    expect(canPayOf(pending)).toBe(false)
    expect(payBlockReasonOf(pending)).toBe('有 2 行入库缺成本价，先补成本价')
  })

  it('blocks settled rows', () => {
    const paid = row({ status: STATUS_PAID, paidAmount: 1180, unpaidAmount: 0 })
    expect(canPayOf(paid)).toBe(false)
    expect(payBlockReasonOf(paid)).toBe('已付清')
  })

  it('allows partial rows and reports no block reason', () => {
    expect(canPayOf(row())).toBe(true)
    expect(payBlockReasonOf(row())).toBeNull()
    expect(canPayOf(null)).toBe(false)
    expect(payBlockReasonOf(null)).toBeNull()
  })
})

describe('账龄五桶', () => {
  it('sums five buckets into unpaid total', () => {
    expect(sumAgingOf(aging())).toBe(4860)
    expect(sumAgingOf(null)).toBe(0)
    expect(overdueAgingOf(aging())).toBe(1660)
    expect(overdueAgingOf(null)).toBe(0)
  })

  it('computes widths by amount share', () => {
    const segments = agingSegmentsOf(aging())
    expect(segments.map(s => s.label)).toEqual([
      '未到期',
      '逾期 1~30 天',
      '逾期 31~60 天',
      '逾期 61~90 天',
      '逾期 90 天以上',
    ])
    expect(segments[0].width).toBe(65.84)
    expect(segments.map(s => s.width).reduce((a, b) => a + b, 0)).toBeCloseTo(100, 1)
  })

  it('gives zero widths when nothing unpaid', () => {
    const segments = agingSegmentsOf(null)
    expect(segments.every(s => s.width === 0)).toBe(true)
    expect(segments.every(s => s.text === '¥0.00')).toBe(true)
  })

  it('renders overdue ratio text', () => {
    expect(overdueRatioTextOf(2, 9)).toBe('22.22%')
    expect(overdueRatioTextOf(0, 0)).toBe('—')
  })
})

describe('登记付款草稿', () => {
  const rows = [
    row({ receiptId: 1, receiptNo: 'RR1', unpaidAmount: 580 }),
    row({ receiptId: 2, receiptNo: 'RR2', unpaidAmount: 1000 }),
    row({
      receiptId: 3,
      receiptNo: 'RR3',
      status: STATUS_PENDING_COST,
      payableAmount: null,
      unpaidAmount: null,
    }),
    row({ receiptId: 4, receiptNo: 'RR4', status: STATUS_PAID, unpaidAmount: 0 }),
  ]

  it('keeps only payable rows', () => {
    expect(payableDraftsOf(rows).map(d => d.receiptId)).toEqual([1, 2])
    expect(payableDraftsOf(undefined)).toEqual([])
  })

  it('fills and clears amounts', () => {
    const filled = fillUnpaidOf(payableDraftsOf(rows))
    expect(filled.map(d => d.amount)).toEqual([580, 1000])
    expect(fillTotalOf(filled)).toBe(1580)
    expect(filledCountOf(filled)).toBe(2)
    expect(clearAmountsOf(filled).map(d => d.amount)).toEqual([null, null])
    expect(fillTotalOf(clearAmountsOf(filled))).toBe(0)
  })

  it('rejects non-positive, over-precise and over-limit amounts', () => {
    const base = payableDraftsOf(rows)
    expect(itemErrorOf({ ...base[0], amount: 0 })).toBe('金额必须大于 0')
    expect(itemErrorOf({ ...base[0], amount: 10.005 })).toBe('金额最多两位小数')
    expect(itemErrorOf({ ...base[0], amount: 580.01 })).toBe('超出可付 ¥580.00')
    expect(itemErrorOf({ ...base[0], amount: 580 })).toBe('')
    expect(itemErrorOf({ ...base[0], amount: null })).toBe('')
  })

  it('requires at least one filled row', () => {
    const drafts = payableDraftsOf(rows)
    expect(payErrorsOf(drafts)).toEqual(['请至少填写一行付款金额'])
    expect(payErrorsOf(fillUnpaidOf(drafts))).toEqual([])
    expect(payErrorsOf([{ ...drafts[0], amount: 999 }])).toEqual(['超出可付 ¥580.00'])
  })

  it('submits only filled rows with two decimals', () => {
    const drafts = payableDraftsOf(rows)
    drafts[0].amount = 100.456
    drafts[1].amount = 0
    expect(payItemsOf(drafts)).toEqual([{ receiptId: 1, amount: 100.46 }])
  })

  it('caps drafts at invoiced amount when supplier requires invoice', () => {
    const covidRows = [
      row({ receiptId: 11, receiptNo: 'RR11', payableAmount: 1180, paidAmount: 0, unpaidAmount: 1180, invoicedAmount: 600 }),
      row({ receiptId: 12, receiptNo: 'RR12', payableAmount: 1180, paidAmount: 0, unpaidAmount: 1180, invoicedAmount: 0 }),
      row({ receiptId: 13, receiptNo: 'RR13', payableAmount: 1180, paidAmount: 0, unpaidAmount: 1180, invoicedAmount: 2000 }),
    ]
    const drafts = payableDraftsOf(covidRows, true)
    expect(drafts.map(d => d.payCap)).toEqual([600, 0, 1180])
    expect(fillUnpaidOf(drafts).map(d => d.amount)).toEqual([600, 0, 1180])
    expect(itemErrorOf({ ...drafts[0], amount: 700 })).toBe('超出可付 ¥600.00（见票付款：已开票 ¥600.00）')
    expect(itemErrorOf({ ...drafts[0], amount: 600 })).toBe('')
    // 关掉开关就回到「未付为上限」的老口径
    expect(payableDraftsOf(covidRows).map(d => d.payCap)).toEqual([1180, 1180, 1180])
  })

  it('computes invoice cap as min(payable, invoiced) minus paid', () => {
    expect(invoiceCapOf({ payableAmount: 1180, paidAmount: 0, invoicedAmount: 0 })).toBe(0)
    expect(invoiceCapOf({ payableAmount: 1180, paidAmount: 200, invoicedAmount: 600 })).toBe(400)
    expect(invoiceCapOf({ payableAmount: 1180, paidAmount: 0, invoicedAmount: 2000 })).toBe(1180)
    expect(invoiceCapOf({ payableAmount: null, paidAmount: 0, invoicedAmount: 100 })).toBe(0)
    expect(payCapOf({ ...payableDraftsOf([row({ receiptId: 21, unpaidAmount: 90 })])[0] })).toBe(90)
  })

  it('rounds float noise in totals', () => {
    expect(round2(0.1 + 0.2)).toBe(0.3)
    expect(
      fillTotalOf([
        { ...payableDraftsOf(rows)[0], amount: 0.1 },
        { ...payableDraftsOf(rows)[1], amount: 0.2 },
      ]),
    ).toBe(0.3)
  })
})

describe('供应商与明细展示', () => {
  it('passes supplier id through and maps null to undefined', () => {
    expect(supplierParamOf(1)).toBe(1)
    expect(supplierParamOf(0)).toBe(0)
    expect(supplierParamOf(null)).toBeUndefined()
  })

  it('marks rejected lines', () => {
    expect(lineToneOf({ rejectedQty: 2 })).toBe('reject')
    expect(lineToneOf({ rejectedQty: 0 })).toBe('plain')
  })

  it('describes supplier row in tooltip', () => {
    const tip = supplierTipOf({
      name: '华东数码供应链',
      receiptCount: 4,
      overdueCount: 2,
      maxOverdueDays: 12,
      pendingCostCount: 1,
    })
    expect(tip).toBe('华东数码供应链 · 应付 4 单 · 逾期 2 单（最长 12 天） · 金额待补 1 单')
    expect(
      supplierTipOf({
        name: '未指定供应商',
        receiptCount: 1,
        overdueCount: 0,
        maxOverdueDays: null,
        pendingCostCount: 0,
      }),
    ).toBe('未指定供应商 · 应付 1 单')
  })
})

describe('票级付款核销（M80）', () => {
  const option = (
    override: Partial<PurchaseInvoicePaymentOption> = {},
  ): PurchaseInvoicePaymentOption => ({
    receiptId: 31,
    receiptNo: 'RR20261228000001',
    arrivedAt: '2026-12-28T09:00:00',
    supplierId: 12,
    supplierName: '华东数码供应链',
    invoiceId: 3,
    invoiceNo: 'FP20261228001',
    invoiceDate: '2026-12-28',
    invoiceAmount: 600,
    paidAmount: 200,
    invoiceOpenAmount: 400,
    payableNow: 400,
    ...override,
  })

  it('票对起草行：键按发票+到货单、金额留空、cap 直接取后端 payableNow', () => {
    const drafts = ticketDraftsOf([option()])
    expect(drafts).toHaveLength(1)
    expect(drafts[0].key).toBe('3-31')
    expect(drafts[0].amount).toBeNull()
    expect(ticketCapOf(drafts[0])).toBe(400)
    expect(
      ticketDraftsOf([
        option({ receiptId: 32, receiptNo: 'RR20261228000002', invoiceId: 4 }),
        option({ receiptId: 33, receiptNo: 'RR20261228000003', payableNow: 0 }),
      ]),
    ).toHaveLength(1)
    expect(ticketDraftsOf(null)).toEqual([])
  })

  it('按发票分组：组头是票额/已付/剩余合计，行上带 flat 下标', () => {
    const drafts = ticketDraftsOf([
      option({ receiptId: 31, invoiceAmount: 300, paidAmount: 100, invoiceOpenAmount: 200, payableNow: 200 }),
      option({ receiptId: 32, invoiceAmount: 300, paidAmount: 100, invoiceOpenAmount: 200, payableNow: 200 }),
      option({ receiptId: 33, invoiceId: 4, invoiceNo: 'FP20261228002', invoiceAmount: 80,
        paidAmount: 0, invoiceOpenAmount: 80, payableNow: 80 }),
    ])
    const groups = ticketGroupsOf(drafts)
    expect(groups).toHaveLength(2)
    expect(groups[0].invoiceNo).toBe('FP20261228001')
    expect(groups[0].invoiceAmount).toBe(600)
    expect(groups[0].paidAmount).toBe(200)
    expect(groups[0].openAmount).toBe(400)
    expect(groups[0].capSum).toBe(400)
    expect(groups[0].rows.map(row => row.index)).toEqual([0, 1])
    expect(groups[1].capSum).toBe(80)
  })

  it('按票填充填到每行上限，清空复用同一函数', () => {
    const drafts = ticketDraftsOf([option(), option({ receiptId: 32, payableNow: 50 })])
    const filled = fillTicketsOf(drafts)
    expect(filled.map(draft => draft.amount)).toEqual([400, 50])
    expect(fillTotalOf(filled)).toBe(450)
    expect(ticketFilledCountOf(filled)).toBe(2)
    expect(clearAmountsOf(filled).map(draft => draft.amount)).toEqual([null, null])
  })

  it('票级行校验：超可付带上票级剩余，非两位小数与 0 都拦', () => {
    const draft = ticketDraftsOf([option({ invoiceOpenAmount: 400, payableNow: 400 })])[0]
    expect(ticketErrorOf({ ...draft, amount: 400 })).toBe('')
    expect(ticketErrorOf({ ...draft, amount: 400.01 })).toBe('超出可付 ¥400.00（票级剩余 ¥400.00）')
    expect(ticketErrorOf({ ...draft, amount: 1.005 })).toBe('金额最多两位小数')
    expect(ticketErrorOf({ ...draft, amount: 0 })).toBe('金额必须大于 0')
    expect(ticketErrorOf(draft)).toBe('')
    expect(ticketErrorsOf([draft])).toEqual(['请至少填写一行付款金额'])
    expect(ticketErrorsOf([{ ...draft, amount: 400.5 }])[0]).toContain('超出可付')
  })

  it('提交体每行都带 invoiceId，只提交填了金额的行', () => {
    const drafts = ticketDraftsOf([option(), option({ receiptId: 32, invoiceId: 4, payableNow: 0.1 })])
    const filled = [{ ...drafts[0], amount: 400 }, { ...drafts[1], amount: null }]
    expect(ticketItemsOf(filled)).toEqual([{ receiptId: 31, invoiceId: 3, amount: 400 }])
  })

  it('台账未付清小字：0 张不占行', () => {
    expect(unpaidInvoiceTextOf({ unpaidInvoiceCount: 2 })).toBe('2 张票未付清')
    expect(unpaidInvoiceTextOf({ unpaidInvoiceCount: 0 })).toBe('')
    expect(unpaidInvoiceTextOf(null)).toBe('')
  })
})
