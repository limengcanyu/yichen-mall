import { describe, expect, it } from 'vitest'
import {
  batchSentence,
  canVoid,
  diffHint,
  diffStatusTone,
  injectText,
  listStats,
  needsAttention,
  parseInject,
  signedAmount,
  statusTone,
  typeChipText,
  typeTone,
} from './recon'

describe('recon 状态与类型语气色', () => {
  it('批次状态：待处理告警、已平账/已处理完正常、已作废灰', () => {
    expect(statusTone(0)).toBe('warn')
    expect(statusTone(1)).toBe('ok')
    expect(statusTone(2)).toBe('ok')
    expect(statusTone(9)).toBe('muted')
    expect(statusTone(null)).toBe('muted')
  })

  it('差异类型：金额不符最重，渠道/库内独有次之', () => {
    expect(typeTone(3)).toBe('danger')
    expect(typeTone(1)).toBe('warn')
    expect(typeTone(2)).toBe('warn')
    expect(typeTone(undefined)).toBe('muted')
  })

  it('差异处理状态：待处理告警、已处理正常、已忽略灰', () => {
    expect(diffStatusTone(0)).toBe('warn')
    expect(diffStatusTone(1)).toBe('ok')
    expect(diffStatusTone(2)).toBe('muted')
  })
})

describe('recon 注入标记', () => {
  it('逗号、顿号、空格混排都能拆开，去重保序', () => {
    expect(parseInject('channelOnly, localOnly，amountMismatch channelOnly')).toEqual([
      'channelOnly',
      'localOnly',
      'amountMismatch',
    ])
  })

  it('未知标记与空串被丢弃', () => {
    expect(parseInject('channelOnly,unknown')).toEqual(['channelOnly'])
    expect(parseInject('')).toEqual([])
    expect(parseInject(null)).toEqual([])
  })

  it('注入说明按固定顺序出中文，空数组说明未注入', () => {
    expect(injectText([])).toBe('未注入（只比不造差异）')
    expect(injectText(['amountMismatch', 'channelOnly'])).toBe('注入 渠道独有、金额不符')
  })
})

describe('recon 金额与结论句', () => {
  it('带符号金额：正数补加号、零不带号、负数保留减号', () => {
    expect(signedAmount(0.01)).toBe('+0.01')
    expect(signedAmount(-3)).toBe('-3.00')
    expect(signedAmount(0)).toBe('0.00')
    expect(signedAmount(null)).toBe('0.00')
  })

  it('零差异的批次结论直接给「逐笔一致 → 已平账」', () => {
    const text = batchSentence({
      channel: 'mock',
      reconDate: '2026-12-23',
      localCount: 6,
      localAmount: 1994,
      channelCount: 6,
      channelAmount: 1994,
      matchedCount: 6,
      diffCount: 0,
      diffAmount: 0,
      statusLabel: '已平账',
    })
    expect(text).toContain('库内 6 笔 / ¥1,994.00，渠道 6 笔 / ¥1,994.00')
    expect(text).toContain('6 笔逐笔一致，没有差异 → 已平账')
  })

  it('有差异的批次结论带差异笔数与差额合计，状态回落待处理', () => {
    const text = batchSentence({
      channel: 'mock',
      reconDate: '2026-12-23',
      localCount: 2,
      localAmount: 100,
      channelCount: 2,
      channelAmount: 200,
      matchedCount: 0,
      diffCount: 3,
      diffAmount: 100.01,
      statusLabel: '待处理',
    })
    expect(text).toContain('0 笔一致、3 笔差异（差额合计 ¥100.01）')
    expect(text).toContain('→ 待处理')
  })
})

describe('recon 差异提示', () => {
  it('三类差异各给一句排查方向，金额不符标出方向与差额', () => {
    expect(diffHint({ diffType: 1 })).toContain('渠道有、库内无')
    expect(diffHint({ diffType: 2 })).toContain('库内有、渠道无')
    expect(diffHint({ diffType: 3, diffAmount: 0.01 })).toContain('渠道多记 ¥0.01')
    expect(diffHint({ diffType: 3, diffAmount: -2 })).toContain('渠道少记 ¥2.00')
    expect(diffHint({ diffType: 9 })).toBe('—')
  })
})

describe('recon 列表汇总与守卫', () => {
  it('汇总只算当前页：待处理批次、差异笔数、差额绝对值、最近对账时间', () => {
    const stats = listStats([
      {
        status: 0,
        diffCount: 2,
        diffAmount: -0.02,
        operatedAt: '2026-12-23T10:00:00',
      },
      {
        status: 1,
        diffCount: 0,
        diffAmount: 0,
        operatedAt: '2026-12-24T12:30:00',
      },
      { status: 0, diffCount: 1, diffAmount: 3, operatedAt: null },
    ])
    expect(stats.pending).toBe(2)
    expect(stats.diffTotal).toBe(3)
    expect(stats.diffAmountTotal).toBe(3.02)
    expect(stats.lastOperatedAt).toBe('2026-12-24T12:30:00')
  })

  it('已作废批次不计入差异口径（作废后不再算差异与差额）', () => {
    const stats = listStats([
      { status: 9, diffCount: 3, diffAmount: 68.02, operatedAt: '2026-12-24T09:00:00' },
      { status: 1, diffCount: 0, diffAmount: 0, operatedAt: '2026-12-24T10:00:00' },
    ])
    expect(stats.pending).toBe(0)
    expect(stats.diffTotal).toBe(0)
    expect(stats.diffAmountTotal).toBe(0)
    expect(stats.lastOperatedAt).toBe('2026-12-24T10:00:00')
  })

  it('已作废不能再作废；待处理且有差异才值得一眼提醒', () => {
    expect(canVoid(0)).toBe(true)
    expect(canVoid(2)).toBe(true)
    expect(canVoid(9)).toBe(false)
    expect(needsAttention({ status: 0, diffCount: 1 })).toBe(true)
    expect(needsAttention({ status: 1, diffCount: 1 })).toBe(false)
    expect(needsAttention({ status: 0, diffCount: 0 })).toBe(false)
  })

  it('分型胶囊：有待处理时带「待 N」，否则只给总数', () => {
    expect(typeChipText({ diffTypeLabel: '渠道独有', total: 2, pending: 1 })).toBe('渠道独有 2 / 待 1')
    expect(typeChipText({ diffTypeLabel: '金额不符', total: 1, pending: 0 })).toBe('金额不符 1')
    expect(typeChipText({ diffType: 2, total: 1, pending: 0 })).toBe('库内独有 1')
  })
})
