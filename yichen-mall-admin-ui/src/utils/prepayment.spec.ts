import { describe, expect, it } from 'vitest'
import type { PrepaymentRow, PrepaymentTotals } from '../api'
import {
  ALL_STATUS,
  PREPAYMENT_STATUS_TABS,
  PREPAY_METHOD_OPTIONS,
  STATUS_ACTIVE,
  STATUS_USED_UP,
  STATUS_VOIDED,
  applyCapOf,
  applyErrorOf,
  applyHintOf,
  balanceTextOf,
  canVoidOf,
  cashAmountOf,
  kpiCardsOf,
  optionLabelOf,
  statusParamOf,
  statusTagTypeOf,
  usedPercentOf,
  voidBlockReasonOf,
} from './prepayment'

function row(over: Partial<PrepaymentRow> = {}): PrepaymentRow {
  return {
    id: 5,
    prepayNo: 'PP20261231000001',
    supplierId: 1,
    supplierName: '华东数码供应链',
    amount: 2000,
    usedAmount: 0,
    balance: 2000,
    payDate: '2026-12-31',
    accountId: 3,
    accountName: '招商银行基本户',
    method: 1,
    methodLabel: '银行转账',
    status: STATUS_ACTIVE,
    statusLabel: '有效',
    voidedAt: null,
    voidReason: null,
    remark: '首批货款',
    createdBy: 'admin',
    createdAt: '2026-12-31T10:00:00',
    applyCount: 0,
    ...over,
  }
}

describe('预付：页签与来源', () => {
  it('状态页签四个、顺序固定', () => {
    expect(PREPAYMENT_STATUS_TABS.map(x => x.value)).toEqual([ALL_STATUS, 1, 2, 3])
    expect(PREPAYMENT_STATUS_TABS.map(x => x.label)).toEqual(['全部', '有效', '已用完', '已作废'])
  })

  it('全部不往接口传状态', () => {
    expect(statusParamOf(ALL_STATUS)).toBeUndefined()
    expect(statusParamOf(STATUS_USED_UP)).toBe(2)
  })

  it('付款方式三档与后端一致', () => {
    expect(PREPAY_METHOD_OPTIONS).toEqual([
      { value: 1, label: '银行转账' },
      { value: 2, label: '现金' },
      { value: 3, label: '其它' },
    ])
  })
})

describe('预付：状态与余额展示', () => {
  it('标签色：有效绿、已用完灰、已作废橙', () => {
    expect(statusTagTypeOf(STATUS_ACTIVE)).toBe('success')
    expect(statusTagTypeOf(STATUS_USED_UP)).toBe('info')
    expect(statusTagTypeOf(STATUS_VOIDED)).toBe('warning')
    expect(statusTagTypeOf(null)).toBe('warning')
  })

  it('余额用后端给的值，不自己减', () => {
    expect(balanceTextOf(row({ balance: 1500, usedAmount: 500 }))).toBe('¥1,500.00')
    expect(balanceTextOf(null)).toBe('—')
  })

  it('作废单余额显示 0（钱已回到账上）', () => {
    expect(balanceTextOf(row({ status: STATUS_VOIDED, balance: 2000 }))).toBe('¥0.00')
  })

  it('已冲抵百分比：一半一半', () => {
    expect(usedPercentOf(row({ amount: 2000, usedAmount: 500 }))).toBe(25)
    expect(usedPercentOf(row({ amount: 2000, usedAmount: 2000, status: STATUS_USED_UP }))).toBe(100)
    expect(usedPercentOf(row({ amount: 0, usedAmount: 0 }))).toBe(0)
    expect(usedPercentOf(row({ status: STATUS_VOIDED, usedAmount: 2000 }))).toBe(0)
    expect(usedPercentOf(null)).toBe(0)
  })

  it('选项文案带余额与付款日期', () => {
    expect(optionLabelOf(row())).toBe('PP20261231000001 · 余额 ¥2,000.00（2026-12-31）')
  })
})

describe('预付：作废判据', () => {
  it('未冲抵的有效单可作废', () => {
    expect(canVoidOf(row())).toBe(true)
    expect(voidBlockReasonOf(row())).toBeNull()
  })

  it('冲抵过就不能作废，文案与后端一致', () => {
    const used = row({ usedAmount: 500, balance: 1500 })
    expect(canVoidOf(used)).toBe(false)
    expect(voidBlockReasonOf(used)).toBe('这张预付单已经冲抵过付款，不能作废（请先撤销相关付款）')
  })

  it('已作废不再给作废入口', () => {
    const voided = row({ status: STATUS_VOIDED })
    expect(canVoidOf(voided)).toBe(false)
    expect(voidBlockReasonOf(voided)).toBe('这张预付单已经作废')
    expect(voidBlockReasonOf(null)).toBe('预付单不存在')
  })

  it('一分钱也算冲抵过（按分比较，不按浮点）', () => {
    expect(canVoidOf(row({ usedAmount: 0.01, balance: 1999.99 }))).toBe(false)
  })
})

describe('预付：付款冲抵的两层上限', () => {
  it('上限取余额与合计的较小值', () => {
    expect(applyCapOf(row({ balance: 500 }), 1200)).toBe(500)
    expect(applyCapOf(row({ balance: 2000 }), 1200)).toBe(1200)
    expect(applyCapOf(row({ balance: 2000 }), 0)).toBe(0)
  })

  it('没选预付就是 0', () => {
    expect(applyCapOf(null, 1200)).toBe(0)
    expect(applyCapOf(row({ status: STATUS_VOIDED }), 1200)).toBe(0)
  })

  it('现金支出 = 合计 − 冲抵', () => {
    expect(cashAmountOf(1200, 500)).toBe(700)
    expect(cashAmountOf(1200, null)).toBe(1200)
    expect(cashAmountOf(1200, 5000)).toBe(0)
  })

  it('校验：超余额、超合计、未选预付、已作废', () => {
    expect(applyErrorOf(row({ balance: 500 }), 600, 1200)).toBe('冲抵金额超过该预付单可用余额 ¥500.00')
    expect(applyErrorOf(row({ balance: 2000 }), 1500, 1200)).toBe('冲抵金额不能超过本次付款合计 ¥1,200.00')
    expect(applyErrorOf(null, 100, 1200)).toBe('请先选择要冲抵的预付单')
    expect(applyErrorOf(row({ status: STATUS_VOIDED }), 100, 1200)).toBe('这张预付单已作废，不能用于冲抵')
    expect(applyErrorOf(row({ balance: 500 }), 500, 1200)).toBeNull()
    expect(applyErrorOf(null, 0, 1200)).toBeNull()
  })

  it('提示：不冲抵时说清现金支出，冲抵后拆三格', () => {
    expect(applyHintOf(null, 0, 1200)).toBe('不冲抵则现金支出 = 本次合计 ¥1,200.00，账户余额减这么多')
    expect(applyHintOf(row(), 500, 1200)).toBe(
      '本次合计 ¥1,200.00，其中冲抵预付 ¥500.00，现金支出 ¥700.00（账户余额只减现金支出）',
    )
  })
})

describe('预付：KPI 五数', () => {
  const totals: PrepaymentTotals = {
    totalAmount: 3000,
    usedAmount: 1500,
    balance: 1500,
    activeCount: 2,
    monthAmount: 2000,
  }

  it('五张卡顺序与文案固定', () => {
    const cards = kpiCardsOf(totals)
    expect(cards.map(x => x.label)).toEqual(['有效预付总额', '已冲抵', '可用余额', '有效预付单', '本月新增'])
    expect(cards.map(x => x.value)).toEqual(['¥3,000.00', '¥1,500.00', '¥1,500.00', '2 张', '¥2,000.00'])
  })

  it('五数缺失时给 0 而不是塌掉', () => {
    const cards = kpiCardsOf(null)
    expect(cards[0].value).toBe('—')
    expect(cards[3].value).toBe('0 张')
  })
})
