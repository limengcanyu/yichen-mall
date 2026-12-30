import { describe, expect, it } from 'vitest'
import type { OrderInvoiceRow } from '../api'
import {
  INVOICE_STATUS_CANCELED,
  INVOICE_STATUS_ISSUED,
  INVOICE_STATUS_PENDING,
  INVOICE_STATUS_REJECTED,
  INVOICE_TYPE_NORMAL,
  INVOICE_TYPE_SPECIAL,
  TITLE_TYPE_COMPANY,
  TITLE_TYPE_PERSONAL,
  amountChanged,
  amountHint,
  applyBlockedReason,
  canIssue,
  cancelBlockedReason,
  invoiceStatusTagType,
  issueBlockedReason,
  issueFormBlockedReason,
  issueGuardReason,
  isValidEmail,
  isValidTaxNo,
  money,
} from './orderInvoice'

function row(over: Partial<OrderInvoiceRow> = {}): OrderInvoiceRow {
  return {
    id: 31,
    orderId: 21,
    orderNo: 'YC20261230000001',
    titleType: TITLE_TYPE_COMPANY,
    titleTypeLabel: '企业',
    title: '杭州易宸科技有限公司',
    taxNo: '91330100MA2AB3CD4E',
    email: 'fin@yichen.dev',
    invoiceType: INVOICE_TYPE_NORMAL,
    invoiceTypeLabel: '电子普通发票',
    amount: 100,
    status: INVOICE_STATUS_PENDING,
    statusLabel: '待开票',
    invoiceNo: null,
    invoiceUrl: null,
    issuedAt: null,
    issuedBy: null,
    rejectReason: null,
    rejectedAt: null,
    rejectedBy: null,
    canceledAt: null,
    remark: null,
    createdAt: '2026-12-30T10:00:00',
    refundedTotal: 0,
    redAmount: 0,
    redRemain: 100,
    redStatus: 1,
    redStatusLabel: '无需红冲',
    ...over,
  }
}

const draft = (over: Partial<Parameters<typeof applyBlockedReason>[0]> = {}) => ({
  titleType: TITLE_TYPE_COMPANY,
  title: '杭州易宸科技有限公司',
  taxNo: '91330100MA2AB3CD4E',
  email: 'fin@yichen.dev',
  invoiceType: INVOICE_TYPE_NORMAL,
  ...over,
})

describe('orderInvoice status', () => {
  it('tags four statuses', () => {
    expect(invoiceStatusTagType(INVOICE_STATUS_PENDING)).toBe('warning')
    expect(invoiceStatusTagType(INVOICE_STATUS_ISSUED)).toBe('success')
    expect(invoiceStatusTagType(INVOICE_STATUS_REJECTED)).toBe('danger')
    expect(invoiceStatusTagType(INVOICE_STATUS_CANCELED)).toBe('info')
    expect(invoiceStatusTagType(null)).toBe('info')
  })

  it('only pending can be issued', () => {
    expect(canIssue(INVOICE_STATUS_PENDING)).toBe(true)
    expect(canIssue(INVOICE_STATUS_ISSUED)).toBe(false)
    expect(canIssue(null)).toBe(false)
  })

  it('explains why issue is blocked', () => {
    expect(issueBlockedReason(INVOICE_STATUS_PENDING)).toBe('')
    expect(issueBlockedReason(INVOICE_STATUS_ISSUED)).toBe('已开过票，不能重复开')
    expect(issueBlockedReason(INVOICE_STATUS_REJECTED)).toBe('已驳回，需买家重新申请')
    expect(issueBlockedReason(INVOICE_STATUS_CANCELED)).toBe('已撤销，不能开票')
  })

  it('only pending can be canceled', () => {
    expect(cancelBlockedReason(INVOICE_STATUS_PENDING)).toBe('')
    expect(cancelBlockedReason(INVOICE_STATUS_ISSUED)).toBe('只有待开票的申请可以撤销')
  })
})

describe('orderInvoice amount guard', () => {
  it('compares amounts by cent', () => {
    expect(amountChanged(100, 100)).toBe(false)
    expect(amountChanged(100, 90)).toBe(true)
    expect(amountChanged(null, 0)).toBe(false)
    expect(amountChanged(0.1 + 0.2, 0.3)).toBe(false)
  })

  it('blocks issue when amount drifted after refund', () => {
    expect(issueGuardReason(row(), 100)).toBe('')
    expect(issueGuardReason(row({ amount: 100 }), 70))
      .toBe('订单已发生退款，可开票额已变，请让买家撤销后重新申请')
    expect(issueGuardReason(null, 100)).toBe('请选择一条开票申请')
  })

  it('prints both amounts in detail hint', () => {
    expect(amountHint(row({ amount: 100 }), 100)).toBe('')
    expect(amountHint(row({ amount: 100 }), 70)).toContain('100.00')
    expect(amountHint(row({ amount: 100 }), 70)).toContain('70.00')
  })

  it('formats money with dash for empty', () => {
    expect(money(100)).toBe('100.00')
    expect(money(null)).toBe('—')
    expect(money(undefined)).toBe('—')
  })

})

describe('orderInvoice apply form', () => {
  it('accepts a valid company draft', () => {
    expect(applyBlockedReason(draft())).toBe('')
  })

  it('accepts a valid personal draft', () => {
    expect(applyBlockedReason(draft({ titleType: TITLE_TYPE_PERSONAL, title: '张三', taxNo: '' }))).toBe('')
  })

  it('rejects blank title', () => {
    expect(applyBlockedReason(draft({ title: '  ' }))).toBe('请填写发票抬头')
  })

  it('rejects too long title', () => {
    expect(applyBlockedReason(draft({ title: '名'.repeat(65) }))).toBe('发票抬头最多 64 字')
  })

  it('requires tax no for company', () => {
    expect(applyBlockedReason(draft({ taxNo: '' }))).toBe('企业抬头必须填写税号')
  })

  it('rejects bad tax no', () => {
    expect(applyBlockedReason(draft({ taxNo: '12345' }))).toBe('税号格式不正确（15~20 位大写字母或数字）')
  })

  it('rejects tax no for personal', () => {
    expect(applyBlockedReason(draft({ titleType: TITLE_TYPE_PERSONAL, taxNo: '91330100MA2AB3CD4E' })))
      .toBe('个人抬头不需要税号')
  })

  it('rejects blank and bad email', () => {
    expect(applyBlockedReason(draft({ email: ' ' }))).toBe('请填写接收邮箱')
    expect(applyBlockedReason(draft({ email: 'a-b.com' }))).toBe('邮箱格式不正确')
  })

  it('rejects special invoice for personal', () => {
    expect(applyBlockedReason(draft({ titleType: TITLE_TYPE_PERSONAL, title: '张三', taxNo: '',
      invoiceType: INVOICE_TYPE_SPECIAL }))).toBe('个人抬头只能开电子普通发票')
  })

  it('validates tax no and email helpers', () => {
    expect(isValidTaxNo('91330100ma2ab3cd4e')).toBe(true)
    expect(isValidTaxNo('12345')).toBe(false)
    expect(isValidEmail('fin@yichen.dev')).toBe(true)
    expect(isValidEmail('fin@yichen')).toBe(false)
  })
})

describe('orderInvoice issue form', () => {
  const form = (over: Partial<Parameters<typeof issueFormBlockedReason>[0]> = {}) => ({
    invoiceNo: '25312000000123456789',
    issuedAt: '2026-12-30',
    invoiceUrl: '',
    today: '2026-12-30',
    ...over,
  })

  it('accepts a valid form', () => {
    expect(issueFormBlockedReason(form())).toBe('')
  })

  it('requires invoice no', () => {
    expect(issueFormBlockedReason(form({ invoiceNo: ' ' }))).toBe('请填写发票号')
    expect(issueFormBlockedReason(form({ invoiceNo: 'N'.repeat(65) }))).toBe('发票号最多 64 字')
  })

  it('rejects future date', () => {
    expect(issueFormBlockedReason(form({ issuedAt: '2026-12-31' }))).toBe('开票日期不能晚于今天')
  })

  it('rejects bad url', () => {
    expect(issueFormBlockedReason(form({ invoiceUrl: 'ftp://x' })))
      .toBe('发票链接必须以 http:// 或 https:// 开头')
    expect(issueFormBlockedReason(form({ invoiceUrl: 'https://files.yichen.dev/a.pdf' }))).toBe('')
  })
})
