import { describe, expect, it } from 'vitest'
import {
  RED_DONE,
  RED_NONE,
  RED_PENDING,
  redBlockedReason,
  redCapOf,
  redFormBlockedReason,
  redStatusLabelOf,
  redStatusOf,
  redTagType,
  redTextOf,
  type RedDraft,
} from './orderInvoiceRed'

describe('redCapOf', () => {
  it('退款少于票面时按退款封顶', () => {
    expect(redCapOf(100, 30, 0)).toBe(30)
  })

  it('退款大于票面时按票面封顶', () => {
    expect(redCapOf(100, 300, 0)).toBe(100)
  })

  it('扣掉已红冲', () => {
    expect(redCapOf(100, 90, 80)).toBe(10)
  })

  it('超额时不返回负数', () => {
    expect(redCapOf(100, 90, 200)).toBe(0)
  })

  it('空值当 0', () => {
    expect(redCapOf(null, null, null)).toBe(0)
  })

  it('按分算没有浮点尾巴', () => {
    expect(redCapOf(0.3, 0.1, 0.2)).toBe(0)
  })
})

describe('redStatusOf', () => {
  it('未开票一律无需红冲', () => {
    expect(redStatusOf(0, 100, 50, 0)).toBe(RED_NONE)
  })

  it('未退款无需红冲', () => {
    expect(redStatusOf(1, 100, 0, 0)).toBe(RED_NONE)
  })

  it('有余额待红冲', () => {
    expect(redStatusOf(1, 100, 50, 20)).toBe(RED_PENDING)
  })

  it('冲满即已红冲', () => {
    expect(redStatusOf(1, 100, 50, 50)).toBe(RED_DONE)
  })

  it('文案与配色', () => {
    expect(redStatusLabelOf(RED_NONE)).toBe('无需红冲')
    expect(redStatusLabelOf(RED_PENDING)).toBe('待红冲')
    expect(redStatusLabelOf(RED_DONE)).toBe('已红冲')
    expect(redStatusLabelOf(99)).toBe('')
    expect(redTagType(RED_PENDING)).toBe('warning')
    expect(redTagType(RED_DONE)).toBe('success')
    expect(redTagType(RED_NONE)).toBe('info')
  })
})

describe('redTextOf', () => {
  it('待红冲显示已冲与待冲', () => {
    expect(redTextOf({ redStatus: RED_PENDING, redAmount: 20, redRemain: 30 })).toBe(
      '已红冲 20.00 · 待冲 30.00',
    )
  })

  it('没冲过只显示待冲', () => {
    expect(redTextOf({ redStatus: RED_PENDING, redAmount: 0, redRemain: 50 })).toBe('待冲 50.00')
  })

  it('冲满显示全额红冲', () => {
    expect(redTextOf({ redStatus: RED_DONE, redAmount: 100, redRemain: 0 })).toBe('已全额红冲 100.00')
  })

  it('无需红冲返回空串', () => {
    expect(redTextOf({ redStatus: RED_NONE, redAmount: 0, redRemain: 0 })).toBe('')
  })
})

function draft(over: Partial<RedDraft> = {}): RedDraft {
  return {
    amount: 20,
    redInvoiceNo: '24412000000987654321',
    redDate: '2026-12-30',
    reason: '订单部分退款 20 元',
    today: '2026-12-30',
    cap: 50,
    ...over,
  }
}

describe('redFormBlockedReason', () => {
  it('合法表单返回空串', () => {
    expect(redFormBlockedReason(draft())).toBe('')
  })

  it('金额必填且必须大于 0', () => {
    expect(redFormBlockedReason(draft({ amount: null }))).toBe('请填写红冲金额')
    expect(redFormBlockedReason(draft({ amount: 0 }))).toBe('红冲金额必须大于 0')
  })

  it('三位小数直接拒', () => {
    expect(redFormBlockedReason(draft({ amount: 1.005 }))).toBe('红冲金额最多 2 位小数')
  })

  it('超过可红冲余额', () => {
    expect(redFormBlockedReason(draft({ amount: 60 }))).toBe('可红冲 50.00 元，本次 60.00 元')
  })

  it('红字发票号 2~64 字', () => {
    expect(redFormBlockedReason(draft({ redInvoiceNo: 'A' }))).toBe('红字发票号 2~64 字')
    expect(redFormBlockedReason(draft({ redInvoiceNo: '9'.repeat(65) }))).toBe('红字发票号 2~64 字')
  })

  it('日期不能晚于今天', () => {
    expect(redFormBlockedReason(draft({ redDate: '2026-12-31' }))).toBe('红冲日期不能晚于今天')
    expect(redFormBlockedReason(draft({ redDate: '' }))).toBe('')
  })

  it('原因 2~100 字', () => {
    expect(redFormBlockedReason(draft({ reason: ' ' }))).toBe('红冲原因至少 2 个字')
    expect(redFormBlockedReason(draft({ reason: '红'.repeat(101) }))).toBe('红冲原因最多 100 字')
  })
})

describe('redBlockedReason', () => {
  it('未开票不可红冲', () => {
    expect(redBlockedReason({ status: 0, redStatus: RED_NONE })).toBe('只有已开票的发票可以登记红冲')
  })

  it('未退款不能红冲', () => {
    expect(redBlockedReason({ status: 1, redStatus: RED_NONE })).toBe('该订单尚未发生退款，无需红冲')
  })

  it('冲满不能再冲', () => {
    expect(redBlockedReason({ status: 1, redStatus: RED_DONE })).toBe('该发票已按退款金额全部红冲')
  })

  it('待红冲可点', () => {
    expect(redBlockedReason({ status: 1, redStatus: RED_PENDING })).toBe('')
    expect(redBlockedReason(null)).toBe('请选择一条开票申请')
  })
})
