import { describe, expect, it } from 'vitest'
import {
  buildReasonOptions,
  enabledText,
  formatShare,
  nextEnabled,
  reasonBarRows,
  scopeLabels,
  scopeText,
  summaryCards,
  typeDistributionText,
} from './refundReason'

describe('refundReason', () => {
  it('scopeLabels 按位拆出中文且顺序固定', () => {
    expect(scopeLabels(7)).toEqual(['仅退款', '退货退款', '换货'])
    expect(scopeLabels(6)).toEqual(['退货退款', '换货'])
    expect(scopeLabels(1)).toEqual(['仅退款'])
  })

  it('scopeLabels 对非法值返回空数组', () => {
    expect(scopeLabels(0)).toEqual([])
    expect(scopeLabels(null)).toEqual([])
    expect(scopeLabels('x')).toEqual([])
  })

  it('scopeText 空值显示破折号', () => {
    expect(scopeText(3)).toBe('仅退款 / 退货退款')
    expect(scopeText(0)).toBe('—')
  })

  it('formatShare 保留 1 位，非法值按 0.0%', () => {
    expect(formatShare(66.66)).toBe('66.7%')
    expect(formatShare(null)).toBe('0.0%')
    expect(formatShare('bad')).toBe('0.0%')
  })

  it('enabledText 与 nextEnabled 互为反向', () => {
    expect(enabledText(1)).toBe('启用')
    expect(enabledText(0)).toBe('停用')
    expect(nextEnabled(1)).toBe(0)
    expect(nextEnabled(0)).toBe(1)
  })

  it('reasonBarRows 取前 N 条并夹紧占比', () => {
    const rows = reasonBarRows(
      [
        { code: 'A', name: '甲', count: 3, quantity: 5, amount: '10.00', share: 62.5 },
        { code: 'B', name: '', count: 1, quantity: 1, amount: '2.00', share: 180 },
        { code: 'C', name: '丙', count: 1, quantity: 1, amount: '1.00', share: 12.5 },
      ],
      2,
    )
    expect(rows).toHaveLength(2)
    expect(rows[0].width).toBe('62.5%')
    expect(rows[1].width).toBe('100.0%')
    expect(rows[1].name).toBe('B')
  })

  it('reasonBarRows 对空输入返回空数组', () => {
    expect(reasonBarRows(null)).toEqual([])
    expect(reasonBarRows([], 5)).toEqual([])
  })

  it('buildReasonOptions 追加未分类并去重空编码', () => {
    const options = buildReasonOptions([
      { code: 'QUALITY_ISSUE', name: '质量问题' },
      { code: '', name: '空编码' },
      { code: 'QUALITY_ISSUE', name: '重复' },
      { code: 'OTHER' },
    ])
    expect(options.map(o => o.value)).toEqual(['QUALITY_ISSUE', 'OTHER', 'UNCLASSIFIED'])
    expect(options[1].label).toBe('OTHER')
  })

  it('typeDistributionText 缺失类型按 0', () => {
    expect(
      typeDistributionText([
        { type: 1, count: 3 },
        { type: 2, count: 1 },
      ]),
    ).toBe('仅退款 3 · 退货退款 1 · 换货 0')
  })

  it('summaryCards 兜底空汇总', () => {
    expect(summaryCards(null)).toEqual({
      count: 0,
      quantity: 0,
      amount: '0',
      unclassifiedCount: 0,
      typeText: '仅退款 0 · 退货退款 0 · 换货 0',
    })
    expect(
      summaryCards({
        total: { count: 4, quantity: 6, amount: '120.00' },
        unclassified: { count: 2 },
        byType: [{ type: 2, count: 4 }],
      }).amount,
    ).toBe('120.00')
  })
})
