import { describe, expect, it } from 'vitest'
import {
  INVOICE_STATUS_CANCELED,
  INVOICE_STATUS_ISSUED,
  INVOICE_STATUS_PENDING,
  INVOICE_STATUS_REJECTED,
  INVOICE_TYPE_NORMAL,
  INVOICE_TYPE_SPECIAL,
  TITLE_TYPE_COMPANY,
  TITLE_TYPE_PERSONAL,
  applyBlockedReason,
  applyBodyOf,
  canApplyInvoice,
  canCancelInvoice,
  cardModeOf,
  emptyDraft,
  invoiceTypeFor,
  isValidEmail,
  isValidTaxNo,
  payableOf,
  rejectedText,
} from './orderInvoice'

const draft = (over: Partial<ReturnType<typeof emptyDraft>> = {}) => ({ ...emptyDraft(), ...over })

describe('orderInvoice payable', () => {
  it('deducts goods and freight refunds', () => {
    expect(payableOf(100, 0, 0)).toBe(100)
    expect(payableOf(100, 30, 10)).toBe(60)
  })

  it('never returns negative', () => {
    expect(payableOf(100, 90, 20)).toBe(0)
    expect(payableOf(null, null, null)).toBe(0)
  })

  it('only paid orders with positive net can apply', () => {
    expect(canApplyInvoice(1, 10)).toBe(true)
    expect(canApplyInvoice(3, 10)).toBe(true)
    expect(canApplyInvoice(0, 10)).toBe(false)
    expect(canApplyInvoice(5, 10)).toBe(false)
    expect(canApplyInvoice(1, 0)).toBe(false)
  })
})

describe('orderInvoice draft', () => {
  it('starts as personal normal invoice', () => {
    const d = emptyDraft()
    expect(d.titleType).toBe(TITLE_TYPE_PERSONAL)
    expect(d.invoiceType).toBe(INVOICE_TYPE_NORMAL)
  })

  it('personal draft only needs title and email', () => {
    expect(applyBlockedReason(draft({ title: '张三', email: 'a@b.com' }))).toBe('')
  })

  it('company draft needs valid tax no', () => {
    const base = { titleType: TITLE_TYPE_COMPANY, title: '杭州易宸科技有限公司', email: 'fin@yichen.dev' }
    expect(applyBlockedReason(draft({ ...base, taxNo: '' }))).toBe('企业抬头必须填写税号')
    expect(applyBlockedReason(draft({ ...base, taxNo: '12345' })))
      .toBe('税号格式不正确（15~20 位大写字母或数字）')
    expect(applyBlockedReason(draft({ ...base, taxNo: '91330100MA2AB3CD4E' }))).toBe('')
  })

  it('rejects tax no for personal', () => {
    expect(applyBlockedReason(draft({ title: '张三', email: 'a@b.com', taxNo: '91330100MA2AB3CD4E' })))
      .toBe('个人抬头不需要税号')
  })

  it('rejects blank title / long title / blank email / bad email', () => {
    expect(applyBlockedReason(draft({ title: ' ', email: 'a@b.com' }))).toBe('请填写发票抬头')
    expect(applyBlockedReason(draft({ title: '名'.repeat(65), email: 'a@b.com' }))).toBe('发票抬头最多 64 字')
    expect(applyBlockedReason(draft({ title: '张三', email: ' ' }))).toBe('请填写接收邮箱')
    expect(applyBlockedReason(draft({ title: '张三', email: 'a-b.com' }))).toBe('邮箱格式不正确')
  })

  it('personal cannot use special invoice', () => {
    expect(applyBlockedReason(draft({ title: '张三', email: 'a@b.com', invoiceType: INVOICE_TYPE_SPECIAL })))
      .toBe('个人抬头只能开电子普通发票')
    expect(invoiceTypeFor(TITLE_TYPE_PERSONAL, INVOICE_TYPE_SPECIAL)).toBe(INVOICE_TYPE_NORMAL)
    expect(invoiceTypeFor(TITLE_TYPE_COMPANY, INVOICE_TYPE_SPECIAL)).toBe(INVOICE_TYPE_SPECIAL)
  })

  it('rejects too long remark', () => {
    expect(applyBlockedReason(draft({ title: '张三', email: 'a@b.com', remark: '备'.repeat(201) })))
      .toBe('备注最多 200 字')
  })

  it('builds body with uppercase tax no for company only', () => {
    const company = applyBodyOf(draft({
      titleType: TITLE_TYPE_COMPANY,
      title: ' 杭州易宸科技有限公司 ',
      taxNo: '91330100ma2ab3cd4e',
      email: ' fin@yichen.dev ',
      remark: ' 开公司抬头 ',
    }))
    expect(company.title).toBe('杭州易宸科技有限公司')
    expect(company.taxNo).toBe('91330100MA2AB3CD4E')
    expect(company.email).toBe('fin@yichen.dev')
    expect(company.remark).toBe('开公司抬头')

    const personal = applyBodyOf(draft({ title: '张三', email: 'a@b.com', taxNo: 'X', remark: ' ' }))
    expect(personal.taxNo).toBeUndefined()
    expect(personal.remark).toBeUndefined()
    expect(personal.invoiceType).toBe(INVOICE_TYPE_NORMAL)
  })

  it('validates helpers', () => {
    expect(isValidTaxNo('91330100ma2ab3cd4e')).toBe(true)
    expect(isValidTaxNo('12345')).toBe(false)
    expect(isValidEmail('fin@yichen.dev')).toBe(true)
    expect(isValidEmail('fin@yichen')).toBe(false)
  })
})

describe('orderInvoice card state', () => {
  it('maps four statuses to card modes', () => {
    expect(cardModeOf(null)).toBe('no-application')
    expect(cardModeOf(INVOICE_STATUS_PENDING)).toBe('pending')
    expect(cardModeOf(INVOICE_STATUS_ISSUED)).toBe('issued')
    expect(cardModeOf(INVOICE_STATUS_REJECTED)).toBe('rejected')
    expect(cardModeOf(INVOICE_STATUS_CANCELED)).toBe('canceled')
  })

  it('only pending can be canceled', () => {
    expect(canCancelInvoice(INVOICE_STATUS_PENDING)).toBe(true)
    expect(canCancelInvoice(INVOICE_STATUS_ISSUED)).toBe(false)
    expect(canCancelInvoice(undefined)).toBe(false)
  })

  it('explains rejected with reason fallback', () => {
    expect(rejectedText('抬头与税号不一致')).toBe('申请被驳回：抬头与税号不一致')
    expect(rejectedText(null)).toBe('申请被驳回，可以按当前金额重新申请')
  })
})
