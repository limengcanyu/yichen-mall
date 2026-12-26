import { describe, expect, it } from 'vitest'
import type { RfmMonthPoint, RfmSegmentRow } from '../api'
import {
  SEGMENT_ORDER,
  amountOrDash,
  barHeights,
  maxMonthAmount,
  percentText,
  profileOrderHint,
  rDaysText,
  segmentGridOrder,
  segmentLabelOf,
  segmentSummaryText,
  segmentTagType,
  segmentTone,
  thresholdText,
} from './memberRfm'

function segment(code: string, over: Partial<RfmSegmentRow> = {}): RfmSegmentRow {
  return {
    code,
    name: segmentLabelOf(code),
    memberCount: 1,
    memberPercent: 10,
    netAmount: 120,
    amountPercent: 20,
    avgAmount: 120,
    action: '动作',
    ...over,
  }
}

describe('memberRfm', () => {
  it('segmentLabelOf 覆盖九群且未知码原样返回', () => {
    expect(segmentLabelOf('CHAMPION')).toBe('重要价值客户')
    expect(segmentLabelOf('LAPSED')).toBe('本期未消费')
    expect(segmentLabelOf('NEW_GROUP')).toBe('NEW_GROUP')
    expect(segmentLabelOf(null)).toBe('—')
  })

  it('segmentTone 给每群不同语义键，未知回落灰', () => {
    const tones = SEGMENT_ORDER.map((code) => segmentTone(code))
    expect(new Set(tones).size).toBe(9)
    expect(segmentTone('AT_RISK')).toBe('risk')
    expect(segmentTone('LAPSED')).toBe('lapsed')
    expect(segmentTone('NEW_GROUP')).toBe('lapsed')
  })

  it('segmentTagType 让重要四群比一般四群醒目', () => {
    expect(segmentTagType('CHAMPION')).toBe('success')
    expect(segmentTagType('AT_RISK')).toBe('danger')
    expect(segmentTagType('HIBERNATE')).toBe('info')
    expect(segmentTagType(null)).toBe('info')
  })

  it('percentText 保留一位小数并对非法值兜底', () => {
    expect(percentText(8.84)).toBe('8.8%')
    expect(percentText(0)).toBe('0.0%')
    expect(percentText(null)).toBe('0.0%')
    expect(percentText(Number.NaN)).toBe('0.0%')
  })

  it('amountOrDash 用 — 区分「算不出」与「真的是 0」', () => {
    expect(amountOrDash(null)).toBe('—')
    expect(amountOrDash(undefined)).toBe('—')
    expect(amountOrDash(0)).toBe('0.00')
    expect(amountOrDash(52310)).toBe('52,310.00')
  })

  it('rDaysText 未消费显示 —', () => {
    expect(rDaysText(null)).toBe('—')
    expect(rDaysText(0)).toBe('0 天')
    expect(rDaysText(71)).toBe('71 天')
  })

  it('thresholdText 无活跃会员走空态句', () => {
    expect(thresholdText(null)).toBe('本期暂无消费数据，阈值不可算')
    expect(thresholdText({ rDays: null, fOrders: null, mAmount: null })).toBe(
      '本期暂无消费数据，阈值不可算',
    )
  })

  it('thresholdText 显示真实阈值（含小样本退化值）', () => {
    expect(thresholdText({ rDays: 23, fOrders: 1, mAmount: 268 })).toBe(
      '近 = 最近 23 天内买过 · 高频 ≥ 1 单 · 高价值 ≥ ¥268.00',
    )
  })

  it('segmentSummaryText 拼人数与净额占比', () => {
    expect(
      segmentSummaryText(segment('CHAMPION', { memberCount: 12, netAmount: 52310, amountPercent: 40.8 })),
    ).toBe('12 人 · 净额 ¥52,310.00（40.8%）')
    expect(segmentSummaryText(null)).toBe('—')
  })

  it('maxMonthAmount 对空集与全 0 返回 0', () => {
    const points: RfmMonthPoint[] = [
      { month: '2026-10', label: '10月', netAmount: 0 },
      { month: '2026-11', label: '11月', netAmount: 0 },
    ]
    expect(maxMonthAmount([])).toBe(0)
    expect(maxMonthAmount(points)).toBe(0)
    expect(
      maxMonthAmount([
        { month: '2026-11', label: '11月', netAmount: 30 },
        { month: '2026-12', label: '12月', netAmount: 120 },
      ]),
    ).toBe(120)
  })

  it('barHeights 全 0 不画假柱子，最大值恒等于 100', () => {
    expect(barHeights([])).toEqual([])
    expect(
      barHeights([
        { month: '2026-10', label: '10月', netAmount: 0 },
        { month: '2026-11', label: '11月', netAmount: 0 },
      ]),
    ).toEqual([0, 0])
    expect(
      barHeights([
        { month: '2026-11', label: '11月', netAmount: 30 },
        { month: '2026-12', label: '12月', netAmount: 120 },
      ]),
    ).toEqual([25, 100])
  })

  it('profileOrderHint 每群给一句可执行动作', () => {
    expect(profileOrderHint('AT_RISK')).toContain('人工跟进')
    expect(profileOrderHint('LAPSED')).toContain('唤醒')
    expect(profileOrderHint('NEW_GROUP')).toBe('—')
    expect(profileOrderHint(null)).toBe('—')
  })

  it('segmentGridOrder 按九群固定顺序重排且不补缺群', () => {
    const ordered = segmentGridOrder([segment('LAPSED'), segment('CHAMPION'), segment('KEEP')])
    expect(ordered.map((row) => row.code)).toEqual(['CHAMPION', 'KEEP', 'LAPSED'])
    expect(segmentGridOrder([])).toEqual([])
    expect(segmentGridOrder(null)).toEqual([])
  })
})
