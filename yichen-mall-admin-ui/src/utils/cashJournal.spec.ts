import { describe, expect, it } from 'vitest'
import type { JournalDay, PaymentAccountFlow, PaymentAccountJournal } from '../api'
import {
  amountTone,
  channelLabelOf,
  dayFlowText,
  dayTone,
  endBalanceMatches,
  expenseCategoryLabel,
  expenseDateHint,
  expenseStatusTagType,
  flowAmountOf,
  flowMethodText,
  flowSourceTagType,
  flowSummaryText,
  flowTimeText,
  formatSignedAmount,
  journalDaysLabel,
  journalIssues,
  journalMismatchHint,
  journalRangeOf,
  journalTotalsOf,
  normalizeChannel,
  normalizeExpenseAmount,
  unassignedReceivedGap,
  unassignedReceivedHint,
  validateChannel,
  validateExpenseAmount,
} from './cashJournal'

function day(over: Partial<JournalDay> = {}): JournalDay {
  return {
    day: '2026-12-01', opening: 0, inflow: 0, outflow: 0, closing: 0,
    closed: false, snapshotClosing: null, variance: null, ...over,
  }
}

function journal(over: Partial<PaymentAccountJournal> = {}): PaymentAccountJournal {
  return {
    accountId: 1,
    accountName: '招商银行基本户',
    from: '2026-12-01',
    to: '2026-12-02',
    openingBalance: 50000,
    inflowTotal: 1200,
    outflowTotal: 0,
    netChange: 1200,
    endBalance: 51200,
    rows: [
      day({ day: '2026-12-01', opening: 50000, inflow: 1200, outflow: 0, closing: 51200 }),
      day({ day: '2026-12-02', opening: 51200, inflow: 0, outflow: 0, closing: 51200 }),
    ],
    closedUntil: null,
    snapshotClosing: null,
    closingVariance: null,
    ...over,
  }
}

function flow(over: Partial<PaymentAccountFlow> = {}): PaymentAccountFlow {
  return {
    source: 2,
    sourceLabel: '采购付款',
    direction: 2,
    directionLabel: '流出',
    refId: 8,
    refNo: 'PM20261229000001',
    occurredAt: '2026-12-29T10:20:30',
    amount: 300,
    partyId: 4,
    partyName: '华东数码供应链',
    method: 1,
    methodLabel: '银行转账',
    channelCode: null,
    status: 0,
    statusLabel: '有效',
    voidedAt: null,
    voidReason: null,
    remark: null,
    itemCount: 1,
    paymentId: 8,
    paymentNo: 'PM20261229000001',
    paidAt: null,
    supplierId: 4,
    supplierName: '华东数码供应链',
    ...over,
  }
}

describe('日记账区间', () => {
  it('区间档位文案就三档', () => {
    expect(journalDaysLabel(7)).toBe('近 7 天')
    expect(journalDaysLabel(30)).toBe('近 30 天')
    expect(journalDaysLabel(90)).toBe('近 90 天')
    expect(journalDaysLabel(45)).toBe('近 30 天')
  })

  it('近 30 天含今天那一格：12-29 往回 29 天 = 11-30', () => {
    expect(journalRangeOf(30, '2026-12-29')).toEqual({ from: '2026-11-30', to: '2026-12-29' })
  })

  it('跨月跨年也按自然日推（12-31 往前 6 天 = 12-25）', () => {
    expect(journalRangeOf(7, '2026-12-31')).toEqual({ from: '2026-12-25', to: '2026-12-31' })
    expect(journalRangeOf(7, '2027-01-03')).toEqual({ from: '2026-12-28', to: '2027-01-03' })
  })

  it('今天不是合法日期时原样返回，不编日期', () => {
    expect(journalRangeOf(30, '')).toEqual({ from: '', to: '' })
    expect(journalRangeOf(30, 'not-a-date')).toEqual({ from: 'not-a-date', to: 'not-a-date' })
  })
})

describe('金额展示', () => {
  it('带符号：流入加号、流出减号、0 不带号', () => {
    expect(formatSignedAmount(1200)).toBe('+1,200.00')
    expect(formatSignedAmount(-300)).toBe('-300.00')
    expect(formatSignedAmount(0)).toBe('0.00')
    expect(formatSignedAmount(null)).toBe('0.00')
  })

  it('语气：正流入、负流出、0 灰', () => {
    expect(amountTone(1)).toBe('in')
    expect(amountTone(-1)).toBe('out')
    expect(amountTone(0)).toBe('zero')
    expect(amountTone(undefined)).toBe('zero')
  })
})

describe('日记账逐日', () => {
  it('全 0 日标 idle，有发生额标 active', () => {
    expect(dayTone(day({ inflow: 0, outflow: 0 }))).toBe('idle')
    expect(dayTone(day({ inflow: 10 }))).toBe('active')
    expect(dayTone(day({ outflow: 10 }))).toBe('active')
  })

  it('同一天既有流入又有流出时两段都写出来', () => {
    expect(dayFlowText(day({ inflow: 1200, outflow: 300 }))).toBe('流入 1,200.00 · 流出 300.00')
  })

  it('无发生额写「无发生额」而不是空串', () => {
    expect(dayFlowText(day())).toBe('无发生额')
  })
})

describe('期末不变量（I1）', () => {
  it('分位相等即算一致（50000 与 50000.00）', () => {
    expect(endBalanceMatches(50000, 50000)).toBe(true)
    expect(endBalanceMatches(51200.0, 51200.004)).toBe(true)
    expect(endBalanceMatches(51200, 51199.5)).toBe(false)
  })

  it('一致时不提示', () => {
    expect(journalMismatchHint(51200, 51200)).toBe('')
  })

  it('不一致时把差额写进提示（余额比期末大 300 → 差 +300）', () => {
    const hint = journalMismatchHint(51200, 51500)
    expect(hint).toContain('300.00')
    expect(hint).toContain('未归户')
  })

  it('自算合计与后端合计口径一致', () => {
    const totals = journalTotalsOf([
      day({ inflow: 1200 }),
      day({ outflow: 300 }),
      day({ inflow: 0.1, outflow: 0.2 }),
    ])
    expect(totals.inflowTotal).toBe(1200.1)
    expect(totals.outflowTotal).toBe(300.2)
    expect(totals.netChange).toBe(899.9)
  })

  it('空数组合计全 0', () => {
    expect(journalTotalsOf([])).toEqual({ inflowTotal: 0, outflowTotal: 0, netChange: 0 })
  })

  it('连续累加正确时体检通过', () => {
    expect(journalIssues(journal())).toEqual([])
  })

  it('日初与上一日末不接就报出来', () => {
    const issues = journalIssues(journal({
      rows: [
        day({ day: '2026-12-01', opening: 50000, inflow: 1200, closing: 51200 }),
        day({ day: '2026-12-02', opening: 51000, closing: 51000 }),
      ],
    }))
    expect(issues.some((x) => x.includes('2026-12-02'))).toBe(true)
  })

  it('日末不等于「日初 + 流入 − 流出」也报出来', () => {
    const issues = journalIssues(journal({
      rows: [day({ day: '2026-12-01', opening: 50000, inflow: 100, outflow: 0, closing: 50000 })],
      endBalance: 50000,
    }))
    expect(issues.some((x) => x.includes('日末'))).toBe(true)
  })

  it('末日累计与区间期末不等时报出', () => {
    const issues = journalIssues(journal({
      rows: [day({ opening: 50000, closing: 50100 })],
      endBalance: 50200,
    }))
    expect(issues.some((x) => x.includes('区间期末'))).toBe(true)
  })
})

describe('流水行', () => {
  it('来源标签色：回款绿、付款橙、费用灰', () => {
    expect(flowSourceTagType(1)).toBe('success')
    expect(flowSourceTagType(2)).toBe('warning')
    expect(flowSourceTagType(3)).toBe('info')
  })

  it('摘要是「单号 · 关联方」，缺一段就只显示另一段', () => {
    expect(flowSummaryText(flow())).toBe('PM20261229000001 · 华东数码供应链')
    expect(flowSummaryText(flow({ refNo: null }))).toBe('华东数码供应链')
    expect(flowSummaryText(flow({ partyName: null }))).toBe('PM20261229000001')
    expect(flowSummaryText(flow({ refNo: null, partyName: null }))).toBe('—')
  })

  it('金额按方向取符号：回款 +、付款 −', () => {
    expect(flowAmountOf(flow({ direction: 1, amount: 1200 }))).toBe(1200)
    expect(flowAmountOf(flow({ direction: 2, amount: 300 }))).toBe(-300)
    expect(flowAmountOf(null)).toBe(0)
  })

  it('时间优先 occurredAt，退化到 paidAt，只到分钟', () => {
    expect(flowTimeText(flow())).toBe('2026-12-29 10:20')
    expect(flowTimeText(flow({ occurredAt: null, paidAt: '2026-12-28T09:05:00' }))).toBe('2026-12-28 09:05')
    expect(flowTimeText(flow({ occurredAt: null, paidAt: null }))).toBe('—')
  })

  it('分类文案空值写 `—`', () => {
    expect(flowMethodText(flow())).toBe('银行转账')
    expect(flowMethodText(flow({ methodLabel: null }))).toBe('—')
  })
})

describe('费用录入', () => {
  it('金额校验：空 / 负数 / 三位小数 / 合法', () => {
    expect(validateExpenseAmount('')).toBe('请填写支出金额')
    expect(validateExpenseAmount('0')).toBe('支出金额必须大于 0')
    expect(validateExpenseAmount('-5')).toBe('金额只能是数字，最多两位小数')
    expect(validateExpenseAmount('12.345')).toBe('金额只能是数字，最多两位小数')
    expect(validateExpenseAmount('12.34')).toBeNull()
    expect(validateExpenseAmount('3000')).toBeNull()
  })

  it('归一：合法才算数，非法给 null（不做四舍五入）', () => {
    expect(normalizeExpenseAmount('12.34')).toBe(12.34)
    expect(normalizeExpenseAmount('12.345')).toBeNull()
    expect(normalizeExpenseAmount('')).toBeNull()
  })

  it('费用日期不得晚于今天', () => {
    expect(expenseDateHint('2026-12-30', '2026-12-29')).toBe('费用日期不得晚于今天')
    expect(expenseDateHint('2026-12-29', '2026-12-29')).toBe('')
    expect(expenseDateHint('', '2026-12-29')).toBe('请选择费用发生日期')
  })

  it('七类科目文案与状态色', () => {
    expect(expenseCategoryLabel(1)).toBe('房租')
    expect(expenseCategoryLabel(9)).toBe('其他')
    expect(expenseCategoryLabel(8)).toBe('其他')
    expect(expenseStatusTagType(0)).toBe('success')
    expect(expenseStatusTagType(1)).toBe('info')
  })
})

describe('收款渠道', () => {
  it('渠道文案：小写归一后再匹配，未知码原样显示', () => {
    expect(channelLabelOf('alipay')).toBe('支付宝')
    expect(channelLabelOf(' WeChat ')).toBe('微信支付')
    expect(channelLabelOf('unionpay')).toBe('unionpay')
    expect(channelLabelOf(null)).toBe('—')
  })

  it('归一：去空白转小写，空串 = 解绑', () => {
    expect(normalizeChannel(' Alipay ')).toBe('alipay')
    expect(normalizeChannel('   ')).toBeNull()
    expect(normalizeChannel(null)).toBeNull()
  })

  it('白名单校验：三个渠道通过，其它报错，留空放行', () => {
    expect(validateChannel('wechat')).toBeNull()
    expect(validateChannel('')).toBeNull()
    expect(validateChannel('unionpay')).toBe('收款渠道只能是模拟支付 / 微信支付 / 支付宝')
  })
})

describe('未归户回款', () => {
  it('差额按分算，负数按 0', () => {
    expect(unassignedReceivedGap(1500, 1200)).toBe(300)
    expect(unassignedReceivedGap(1000, 1200)).toBe(0)
    expect(unassignedReceivedGap(null, null)).toBe(0)
  })

  it('有差额才提示，且写明不计入余额', () => {
    expect(unassignedReceivedHint(300)).toContain('300.00')
    expect(unassignedReceivedHint(300)).toContain('未归到任何账户')
    expect(unassignedReceivedHint(0)).toBe('')
  })
})
