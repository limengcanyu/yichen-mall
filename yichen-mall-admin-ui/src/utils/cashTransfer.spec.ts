import { describe, expect, it } from 'vitest'
import type { CashTransferRow, CashTransferTotals } from '../api'
import {
  TRANSFER_STATUS_ACTIVE,
  TRANSFER_STATUS_VOIDED,
  balanceAfterTransfer,
  normalizeTransferAmount,
  transferAccountError,
  transferBalanceHint,
  transferDateHint,
  transferDefaultRange,
  transferPairText,
  transferRemarkText,
  transferSidesMismatch,
  transferStatusTagType,
  transferTotalsText,
  validateTransferAmount,
} from './cashTransfer'

function row(over: Partial<CashTransferRow> = {}): CashTransferRow {
  return {
    id: 1,
    transferNo: 'ZZ20261229000001',
    fromAccountId: 7,
    fromAccountName: '微信零钱',
    toAccountId: 8,
    toAccountName: '招商银行基本户',
    amount: 30000,
    transferDate: '2026-12-29',
    handler: '张三',
    status: TRANSFER_STATUS_ACTIVE,
    statusLabel: '有效',
    voidReason: null,
    voidedAt: null,
    remark: '微信提现',
    ...over,
  }
}

function totals(over: Partial<CashTransferTotals> = {}): CashTransferTotals {
  return {
    from: '2026-11-30',
    to: '2026-12-29',
    turnedOut: 35000,
    turnedIn: 35000,
    transferCount: 3,
    voidedCount: 1,
    ...over,
  }
}

describe('转账金额校验', () => {
  it('空值、字母、三位小数都拒绝', () => {
    expect(validateTransferAmount('')).toBe('请填写转账金额')
    expect(validateTransferAmount('  ')).toBe('请填写转账金额')
    expect(validateTransferAmount('abc')).toBe('转账金额最多两位小数')
    expect(validateTransferAmount('12.345')).toBe('转账金额最多两位小数')
  })

  it('0 与负数拒绝，上限 99999999.99 通过、超出拒绝', () => {
    expect(validateTransferAmount('0')).toBe('转账金额必须大于 0')
    expect(validateTransferAmount('0.00')).toBe('转账金额必须大于 0')
    expect(validateTransferAmount('99999999.99')).toBeNull()
    expect(validateTransferAmount('100000000')).toBe('转账金额不能大于 99999999.99')
  })

  it('合法值归一成两位小数', () => {
    expect(normalizeTransferAmount('30000')).toBe(30000)
    expect(normalizeTransferAmount('12.5')).toBe(12.5)
    expect(normalizeTransferAmount('1.234')).toBeNull()
  })
})

describe('转账日期与账户校验', () => {
  it('日期必填、不许未来', () => {
    expect(transferDateHint('', '2026-12-29')).toBe('请选择转账日期')
    expect(transferDateHint('2026-12-30', '2026-12-29')).toBe('转账日期不能晚于今天')
    expect(transferDateHint('2026-12-29', '2026-12-29')).toBe('')
  })

  it('两侧必选且不能相同', () => {
    expect(transferAccountError(null, 8)).toBe('请选择转出账户')
    expect(transferAccountError(7, null)).toBe('请选择转入账户')
    expect(transferAccountError(7, 7)).toBe('转出账户与转入账户不能相同')
    expect(transferAccountError(7, 8)).toBeNull()
  })
})

describe('余额预览与提示', () => {
  it('转出减、转入加，负数保留', () => {
    expect(balanceAfterTransfer(47000, 30000, 'out')).toBe(17000)
    expect(balanceAfterTransfer(47000, 30000, 'in')).toBe(77000)
    expect(balanceAfterTransfer(1000, 3000, 'out')).toBe(-2000)
  })

  it('余额不够时给出提示，够或未知余额时静默', () => {
    expect(transferBalanceHint(1000, 3000)).toContain('系统不拦余额不足')
    expect(transferBalanceHint(47000, 30000)).toBe('')
    expect(transferBalanceHint(null, 30000)).toBe('')
    expect(transferBalanceHint(47000, 0)).toBe('')
  })
})

describe('合计恒等式与文案', () => {
  it('转入等于转出时不报差异，不等时给出差额', () => {
    expect(transferSidesMismatch(totals())).toBe('')
    expect(transferSidesMismatch(null)).toBe('')
    expect(transferSidesMismatch(totals({ turnedIn: 36000 }))).toContain('相差')
  })

  it('合计文案同时给出两侧与笔数', () => {
    expect(transferTotalsText(totals())).toBe('转入 = 转出 = 35,000.00 · 3 笔')
    expect(transferTotalsText(null)).toBe('—')
  })

  it('方向文案带箭头，账户名缺失给占位', () => {
    expect(transferPairText(row())).toBe('微信零钱 → 招商银行基本户')
    expect(transferPairText(row({ fromAccountName: null }))).toBe('（账户已删） → 招商银行基本户')
    expect(transferPairText(null)).toBe('—')
  })

  it('默认区间是近 30 天', () => {
    expect(transferDefaultRange('2026-12-29')).toEqual({ from: '2026-11-30', to: '2026-12-29' })
  })

  it('已撤销优先展示撤销原因', () => {
    expect(transferRemarkText(row())).toBe('微信提现')
    expect(transferRemarkText(row({ status: TRANSFER_STATUS_VOIDED, voidReason: '日期登记错' })))
      .toBe('日期登记错')
    expect(transferRemarkText(row({ status: TRANSFER_STATUS_VOIDED, voidReason: null }))).toBe('已撤销')
    expect(transferRemarkText(row({ remark: null }))).toBe('—')
  })

  it('状态标签色：有效绿、已撤销灰', () => {
    expect(transferStatusTagType(TRANSFER_STATUS_ACTIVE)).toBe('success')
    expect(transferStatusTagType(TRANSFER_STATUS_VOIDED)).toBe('info')
    expect(transferStatusTagType(null)).toBe('success')
  })
})
