import { describe, expect, it } from 'vitest'
import type { PaymentAccountFlow, PaymentAccountRow } from '../api'
import {
  ACCOUNT_DAY_OPTIONS,
  ACCOUNT_ALL_STATUS,
  ACCOUNT_STATUS_DISABLED,
  ACCOUNT_STATUS_OPTIONS,
  ACCOUNT_STATUS_ENABLED,
  ACCOUNT_TYPE_BANK,
  ACCOUNT_TYPE_CASH,
  ACCOUNT_TYPE_THIRD,
  accountCellText,
  accountOptionLabel,
  accountStatusTagType,
  balanceTone,
  bankNameRequired,
  daysLabel,
  flowItemText,
  flowRemarkText,
  flowStatusTagType,
  formatBalance,
  formatPaidAt,
  maskAccountNo,
  methodOfType,
  normalizeAccountCode,
  openingDateHint,
  rangeText,
  selectableAccounts,
  typeLabelOf,
  unassignedGap,
  unassignedHint,
  validateAccountCode,
} from './paymentAccount'

function account(over: Partial<PaymentAccountRow> = {}): PaymentAccountRow {
  return {
    id: 1,
    code: 'AC0001',
    name: '招商银行基本户',
    type: ACCOUNT_TYPE_BANK,
    typeLabel: '银行',
    bankName: '招商银行上海分行',
    accountNoMasked: '**** 5678',
    channelCode: null,
    channelLabel: null,
    openingBalance: 50000,
    openingDate: '2026-01-01',
    paidAmount: 300,
    receivedAmount: 0,
    expenseAmount: 0,
    transferInAmount: 0,
    transferOutAmount: 0,
    prepaidAmount: 0,
    refundedAmount: 0,
    balance: 49700,
    paymentCount: 1,
    status: ACCOUNT_STATUS_ENABLED,
    statusLabel: '启用',
    sortNo: 10,
    remark: null,
    closedUntil: null,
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
    refNo: 'PM20261227000003',
    occurredAt: '2026-12-27T10:00:00',
    partyId: 1,
    partyName: '华东数码供应链',
    channelCode: null,
    paymentId: 8,
    paymentNo: 'PM20261227000003',
    paidAt: '2026-12-27T10:00:00',
    amount: 300,
    supplierId: 1,
    supplierName: '华东数码供应链',
    method: 1,
    methodLabel: '银行转账',
    status: 0,
    statusLabel: '有效',
    voidedAt: null,
    voidReason: null,
    remark: null,
    itemCount: 1,
    ...over,
  }
}

describe('paymentAccount 口径常量', () => {
  it('区间三档与后端同序', () => {
    expect(ACCOUNT_DAY_OPTIONS).toEqual([30, 90, 180])
  })

  it('区间文案与后端 daysLabel 一致', () => {
    expect(daysLabel(30)).toBe('近 30 天')
    expect(daysLabel(90)).toBe('近 90 天')
    expect(daysLabel(180)).toBe('近 180 天')
    expect(daysLabel(7)).toBe('近 30 天')
  })

  it('类型文案三档兜底未知', () => {
    expect(typeLabelOf(ACCOUNT_TYPE_BANK)).toBe('银行')
    expect(typeLabelOf(ACCOUNT_TYPE_CASH)).toBe('现金')
    expect(typeLabelOf(ACCOUNT_TYPE_THIRD)).toBe('第三方')
    expect(typeLabelOf(9)).toBe('未知')
    expect(typeLabelOf(null)).toBe('未知')
  })
})

describe('选中账户默认带出付款方式', () => {
  it('银行→转账、现金→现金、第三方→其它', () => {
    expect(methodOfType(ACCOUNT_TYPE_BANK)).toBe(1)
    expect(methodOfType(ACCOUNT_TYPE_CASH)).toBe(2)
    expect(methodOfType(ACCOUNT_TYPE_THIRD)).toBe(3)
  })

  it('未知类型回落转账', () => {
    expect(methodOfType(null)).toBe(1)
    expect(methodOfType(9)).toBe(1)
  })
})

describe('账户编码校验', () => {
  it('留空视为自动生成，合法', () => {
    expect(normalizeAccountCode('   ')).toBeNull()
    expect(validateAccountCode('')).toBeNull()
    expect(validateAccountCode(null)).toBeNull()
  })

  it('录入归一为去空白大写', () => {
    expect(normalizeAccountCode(' zb-1 ')).toBe('ZB-1')
  })

  it('占用 AC+数字 自动号段被拒', () => {
    expect(validateAccountCode('ac0001')).toContain('自动号段')
    expect(validateAccountCode('AC9999')).toContain('自动号段')
  })

  it('非法字符与单字符被拒', () => {
    expect(validateAccountCode('ZB 1')).toContain('只能用字母')
    expect(validateAccountCode('Z')).toContain('只能用字母')
    expect(validateAccountCode('-ZB')).toContain('只能用字母')
  })

  it('超 32 字被拒', () => {
    expect(validateAccountCode('Z'.repeat(33))).toContain('最多 32 字')
  })

  it('合法手填编码通过', () => {
    expect(validateAccountCode('ZB-1')).toBeNull()
    expect(validateAccountCode('ICBC_BASIC01')).toBeNull()
  })
})

describe('账号脱敏与余额展示', () => {
  it('只露末四位', () => {
    expect(maskAccountNo('6225880012345678')).toBe('**** 5678')
    expect(maskAccountNo('1234')).toBe('****')
    expect(maskAccountNo('  ')).toBe('—')
    expect(maskAccountNo(null)).toBe('—')
  })

  it('余额保留负号（付超了不是 0）', () => {
    expect(formatBalance(49700)).toBe('49,700.00')
    expect(formatBalance(-1200)).toBe('-1,200.00')
    expect(formatBalance(0)).toBe('0.00')
    expect(formatBalance(null)).toBe('—')
  })

  it('余额语气：负红、零灰、正常规', () => {
    expect(balanceTone(-1)).toBe('negative')
    expect(balanceTone(0)).toBe('zero')
    expect(balanceTone(1)).toBe('positive')
    expect(balanceTone(null)).toBe('zero')
  })
})

describe('表单提示与标签色', () => {
  it('银行类型必须填开户行', () => {
    expect(bankNameRequired(ACCOUNT_TYPE_BANK)).toBe(true)
    expect(bankNameRequired(ACCOUNT_TYPE_CASH)).toBe(false)
    expect(bankNameRequired(ACCOUNT_TYPE_THIRD)).toBe(false)
  })

  it('期初日期提示随是否填写变化', () => {
    expect(openingDateHint('2026-01-01')).toContain('默认起点')
    expect(openingDateHint(null)).toContain('不填则流水默认从最早开始')
  })

  it('账户状态标签色：停用灰、启用绿', () => {
    expect(accountStatusTagType(ACCOUNT_STATUS_ENABLED)).toBe('success')
    expect(accountStatusTagType(ACCOUNT_STATUS_DISABLED)).toBe('info')
  })

  it('状态筛选选项：首项「全部」用 0 占位，不带 null 值', () => {
    expect(ACCOUNT_STATUS_OPTIONS[0].value).toBe(ACCOUNT_ALL_STATUS)
    expect(ACCOUNT_STATUS_OPTIONS[0].value).toBe(0)
    expect(ACCOUNT_STATUS_OPTIONS.map(x => x.label)).toEqual(['全部', '启用', '停用'])
  })

  it('流水状态标签色：已撤销红、有效绿', () => {
    expect(flowStatusTagType(1)).toBe('danger')
    expect(flowStatusTagType(0)).toBe('success')
  })
})

describe('未归户差额', () => {
  it('差额 = 全店已付 − 账户已付合计', () => {
    expect(unassignedGap(350, 300)).toBe(50)
    expect(unassignedGap(300, 300)).toBe(0)
    expect(unassignedGap(100, 300)).toBe(0)
    expect(unassignedGap(null, null)).toBe(0)
  })

  it('有差额才提示', () => {
    expect(unassignedHint(50)).toContain('未指定账户')
    expect(unassignedHint(50)).toContain('50.00')
    expect(unassignedHint(0)).toBe('')
  })
})

describe('付款登记下拉', () => {
  it('只列启用账户', () => {
    const rows = [account(), account({ id: 2, name: '现金备用金', status: ACCOUNT_STATUS_DISABLED })]
    expect(selectableAccounts(rows).map((x) => x.name)).toEqual(['招商银行基本户'])
    expect(selectableAccounts(null)).toEqual([])
  })

  it('下拉项带余额（负数原样）', () => {
    expect(accountOptionLabel(account())).toBe('招商银行基本户（余额 49,700.00）')
    expect(accountOptionLabel(account({ balance: -120 }))).toBe('招商银行基本户（余额 -120.00）')
  })
})

describe('流水/记录单元格文案', () => {
  it('账户列未指定显示破折号', () => {
    expect(accountCellText('招商银行基本户')).toBe('招商银行基本户')
    expect(accountCellText(null)).toBe('—')
    expect(accountCellText('  ')).toBe('—')
  })

  it('冲销张数文案', () => {
    expect(flowItemText(2)).toBe('冲销 2 张')
    expect(flowItemText(0)).toBe('—')
    expect(flowItemText(null)).toBe('—')
  })

  it('已撤销行优先展示撤销原因', () => {
    expect(flowRemarkText(flow({ status: 1, voidReason: '重复登记' }))).toBe('重复登记')
    expect(flowRemarkText(flow({ status: 1, voidReason: null }))).toBe('已撤销')
    expect(flowRemarkText(flow({ status: 0, remark: '首付款' }))).toBe('首付款')
    expect(flowRemarkText(flow({ status: 0, remark: '  ' }))).toBe('—')
  })

  it('付款时间只到分钟', () => {
    expect(formatPaidAt('2026-12-27T10:00:00')).toBe('2026-12-27 10:00')
    expect(formatPaidAt('2026-12-27T10:00')).toBe('2026-12-27 10:00')
    expect(formatPaidAt(null)).toBe('—')
  })

  it('区间回显', () => {
    expect(rangeText('2026-01-01', '2026-12-28')).toBe('2026-01-01 ~ 2026-12-28')
    expect(rangeText(null, null)).toBe('— ~ —')
  })
})
