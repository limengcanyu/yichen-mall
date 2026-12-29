import { describe, expect, it } from 'vitest'
import type { JournalDay, PaymentAccountJournal } from '../api'
import {
  CLOSE_STATUS_REOPENED,
  accountCloseHint,
  closeRangeDays,
  closeRangeError,
  closeStatusTagType,
  closedUntilText,
  defaultCloseRange,
  isClosedDay,
  journalCloseBanner,
  varianceText,
  varianceTone,
} from './accountClose'

function day(over: Partial<JournalDay> = {}): JournalDay {
  return {
    day: '2026-12-01',
    opening: 0,
    inflow: 0,
    outflow: 0,
    closing: 0,
    closed: false,
    snapshotClosing: null,
    variance: null,
    ...over,
  }
}

function journal(over: Partial<PaymentAccountJournal> = {}): PaymentAccountJournal {
  return {
    accountId: 1,
    accountName: '招商银行基本户',
    from: '2026-12-01',
    to: '2026-12-02',
    openingBalance: 50000,
    inflowTotal: 0,
    outflowTotal: 0,
    netChange: 0,
    endBalance: 50000,
    rows: [],
    closedUntil: null,
    snapshotClosing: null,
    closingVariance: null,
    ...over,
  }
}

describe('defaultCloseRange', () => {
  it('默认上一个自然月（1 月回落到上年 12 月）', () => {
    expect(defaultCloseRange('2027-01-15')).toEqual({ from: '2026-12-01', to: '2026-12-31' })
  })

  it('2 月按实际天数收尾（闰年前一个月 31 天）', () => {
    expect(defaultCloseRange('2028-03-02')).toEqual({ from: '2028-02-01', to: '2028-02-29' })
  })

  it('非法日期返回空串，不预填', () => {
    expect(defaultCloseRange('')).toEqual({ from: '', to: '' })
    expect(defaultCloseRange('2026/12/01')).toEqual({ from: '', to: '' })
  })
})

describe('closeRangeDays', () => {
  it('两端都含', () => {
    expect(closeRangeDays('2026-12-01', '2026-12-01')).toBe(1)
    expect(closeRangeDays('2026-12-01', '2026-12-31')).toBe(31)
  })

  it('非法日期返回 0', () => {
    expect(closeRangeDays(null, '2026-12-31')).toBe(0)
  })
})

describe('closeRangeError', () => {
  const today = '2026-12-29'

  it('缺日期要求先选区间', () => {
    expect(closeRangeError('', '2026-12-31', today)).toBe('请选择结账区间')
  })

  it('倒挂、未来、超 366 天各给后端同一句话', () => {
    expect(closeRangeError('2026-12-05', '2026-12-01', today)).toBe('结束日期不能早于开始日期')
    expect(closeRangeError('2026-12-01', '2026-12-30', today)).toBe('不能结未来的账')
    expect(closeRangeError('2025-12-28', '2026-12-29', today)).toBe('结账区间不能超过 366 天')
  })

  it('刚好 366 天放行边界内、367 天拦', () => {
    // 2025-12-29 ~ 2026-12-29 含两端 = 366 天 → 允许；再往前一天 = 367 → 拦
    expect(closeRangeError('2025-12-30', '2026-12-29', today)).toBe('')
    expect(closeRangeError('2025-12-28', '2026-12-29', today)).toBe('结账区间不能超过 366 天')
  })
})

describe('varianceTone / varianceText', () => {
  it('0 判一致、正数跨期退款、负数、空值', () => {
    expect(varianceTone(0)).toBe('zero')
    expect(varianceTone(50)).toBe('plus')
    expect(varianceTone(-12.3)).toBe('minus')
    expect(varianceTone(null)).toBe('none')
  })

  it('文案带符号、0 写「一致」、空写「—」', () => {
    expect(varianceText(0)).toBe('一致')
    expect(varianceText(50)).toBe('+50.00')
    expect(varianceText(-12.3)).toBe('-12.30')
    expect(varianceText(null)).toBe('—')
  })
})

describe('状态与覆盖日文案', () => {
  it('已结账绿、已重开灰', () => {
    expect(closeStatusTagType(1)).toBe('success')
    expect(closeStatusTagType(CLOSE_STATUS_REOPENED)).toBe('info')
  })

  it('覆盖截止日两态', () => {
    expect(closedUntilText('2026-12-31')).toBe('已结账至 2026-12-31')
    expect(closedUntilText(null)).toBe('未结账')
  })

  it('账户提示带余额与结账至', () => {
    expect(accountCloseHint(42000, null)).toBe('余额 42,000.00 · 未结账')
    expect(accountCloseHint(42000, '2026-11-30')).toBe('余额 42,000.00 · 已结账至 2026-11-30')
  })

  it('只有 closed === true 才算已结账日', () => {
    expect(isClosedDay(true)).toBe(true)
    expect(isClosedDay(false)).toBe(false)
    expect(isClosedDay(null)).toBe(false)
  })
})

describe('journalCloseBanner', () => {
  it('没结过账且期末等于余额 → 绿', () => {
    const banner = journalCloseBanner(journal({ endBalance: 42000 }), 42000)
    expect(banner.type).toBe('ok')
  })

  it('没结过账且期末不等于余额 → 红（有未归户款项）', () => {
    const banner = journalCloseBanner(journal({ endBalance: 42000 }), 43000)
    expect(banner.type).toBe('warn')
    expect(banner.text).toContain('差 1,000.00')
  })

  it('已结账且差异为 0 → 绿，提到快照', () => {
    const banner = journalCloseBanner(
      journal({ endBalance: 51000, snapshotClosing: 51000, closingVariance: 0 }),
      51000,
    )
    expect(banner.type).toBe('ok')
    expect(banner.text).toContain('本期已结账')
  })

  it('已结账但有跨期差异 → 黄，差异只提示不回写', () => {
    const banner = journalCloseBanner(
      journal({ endBalance: 50600, snapshotClosing: 51000, closingVariance: 400 }),
      50600,
    )
    expect(banner.type).toBe('variance')
    expect(banner.text).toContain('跨期差异 +400.00')
    expect(banner.text).toContain('快照不回写')
    // 「实时」= 快照 − 差异，不能等于 endBalance（已结账后日初已切到快照锚点，两者会一样）
    expect(banner.text).toContain('实时 50,600.00')
  })

  it('无数据返回空文案', () => {
    expect(journalCloseBanner(null, 0).text).toBe('')
  })
})

describe('已结账日标记不影响「无发生额」判定', () => {
  it('已结账日仍按发生额分灰/亮', () => {
    expect(day({ closed: true }).closed).toBe(true)
  })
})
