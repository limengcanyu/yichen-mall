import { describe, expect, it } from 'vitest'
import {
  previewTextOf,
  promotionState,
  promotionStateText,
  promotionTagType,
  summaryOf,
  tierErrors,
  tierTextOf,
  toPayload,
  trimNumber,
} from './promotion'

const NOW = new Date('2026-12-21T10:00:00').getTime()

describe('trimNumber / tierTextOf / previewTextOf', () => {
  it('去尾 0', () => {
    expect(trimNumber('30.00')).toBe('30')
    expect(trimNumber(8.5)).toBe('8.5')
    expect(trimNumber(null)).toBe('0')
  })

  it('单档文案与后端同口径', () => {
    expect(tierTextOf('200.00', '30.00')).toBe('满 200 减 30')
    expect(tierTextOf(500, 80)).toBe('满 500 减 80')
  })

  it('档位摘要按门槛升序拼接', () => {
    const tiers = [
      { thresholdAmount: 500, discountAmount: 80 },
      { thresholdAmount: 200, discountAmount: 30 },
    ]
    expect(previewTextOf(tiers)).toBe('满 200 减 30 · 满 500 减 80')
    expect(previewTextOf([])).toBe('')
    expect(previewTextOf([{ thresholdAmount: 200, discountAmount: 30, text: '服务端文案' }])).toBe(
      '服务端文案',
    )
  })

  it('摘要优先用服务端文案，空档位给占位', () => {
    expect(summaryOf({ previewText: '满 100 减 10' })).toBe('满 100 减 10')
    expect(summaryOf({ tiers: [] })).toBe('未配置档位')
    expect(summaryOf({ tiers: [{ thresholdAmount: 100, discountAmount: 10 }] })).toBe('满 100 减 10')
  })
})

describe('promotionState', () => {
  it('停用优先于时间窗', () => {
    expect(
      promotionState({
        enabled: 0,
        startTime: '2026-12-01T00:00:00',
        endTime: '2027-01-01T00:00:00',
      }),
    ).toBe('disabled')
  })

  it('按时间窗判定未开始 / 进行中 / 已结束', () => {
    const base = { enabled: 1 }
    expect(
      promotionState({ ...base, startTime: '2026-12-25T00:00:00', endTime: '2027-01-01T00:00:00' }, NOW),
    ).toBe('upcoming')
    expect(
      promotionState({ ...base, startTime: '2026-12-01T00:00:00', endTime: '2027-01-01T00:00:00' }, NOW),
    ).toBe('running')
    expect(
      promotionState({ ...base, startTime: '2026-11-01T00:00:00', endTime: '2026-12-01T00:00:00' }, NOW),
    ).toBe('ended')
  })

  it('服务端给了 state 就以它为准', () => {
    expect(promotionState({ state: 'ended', enabled: 1 })).toBe('ended')
  })

  it('状态文案与标签配色', () => {
    expect(promotionStateText('running')).toBe('进行中')
    expect(promotionStateText('disabled')).toBe('已停用')
    expect(promotionTagType('running')).toBe('success')
    expect(promotionTagType('upcoming')).toBe('primary')
    expect(promotionTagType('ended')).toBe('info')
    expect(promotionTagType('disabled')).toBe('warning')
  })
})

describe('tierErrors', () => {
  it('空档位与超上限', () => {
    expect(tierErrors([])).toBe('请至少配置一个档位')
    const six = Array.from({ length: 6 }, (_, i) => ({
      thresholdAmount: 100 * (i + 1),
      discountAmount: 10,
    }))
    expect(tierErrors(six)).toContain('最多配置 5 个档位')
  })

  it('门槛与减免的边界', () => {
    expect(tierErrors([{ thresholdAmount: 0, discountAmount: 10 }])).toContain('门槛需大于 0')
    expect(tierErrors([{ thresholdAmount: 100, discountAmount: 0 }])).toContain('减免额需大于 0')
    expect(tierErrors([{ thresholdAmount: 100, discountAmount: 100 }])).toContain('减免额需小于门槛')
    expect(tierErrors([{ thresholdAmount: 100, discountAmount: 99.99 }])).toBe('')
  })

  it('门槛重复按分比较', () => {
    const tiers = [
      { thresholdAmount: 200, discountAmount: 30 },
      { thresholdAmount: '200.00', discountAmount: 40 },
    ]
    expect(tierErrors(tiers)).toContain('门槛与前面重复')
  })
})

describe('toPayload', () => {
  it('名称去空白、档位归一、启停转 0/1', () => {
    const payload = toPayload({
      name: '  元旦满减  ',
      startTime: '2026-12-25T00:00:00',
      endTime: '2027-01-03T23:59:59',
      enabled: true,
      tiers: [{ thresholdAmount: '200.00', discountAmount: 30 }],
    })
    expect(payload.name).toBe('元旦满减')
    expect(payload.enabled).toBe(1)
    expect(payload.tiers).toEqual([{ thresholdAmount: 200, discountAmount: 30 }])
    expect(toPayload({ name: 'x', startTime: '', endTime: '', enabled: false, tiers: [] }).enabled).toBe(0)
  })
})
