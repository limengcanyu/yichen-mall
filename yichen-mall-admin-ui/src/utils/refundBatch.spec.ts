import { describe, expect, it } from 'vitest'
import {
  allSucceeded,
  batchActionOf,
  batchAmountTotal,
  batchSummaryText,
  confirmText,
  idsOf,
  isSelectable,
  rejectReasonError,
  resultText,
  resultTone,
  sortResultItems,
} from './refundBatch'

describe('refundBatch', () => {
  it('batchActionOf 只认待审核与待商家收货', () => {
    expect(batchActionOf(0)).toBe('approve')
    expect(batchActionOf(5)).toBe('receive')
    for (const s of [1, 2, 3, 4, 6, 7, 8]) expect(batchActionOf(s)).toBeNull()
    expect(batchActionOf(null)).toBeNull()
  })

  it('isSelectable 与动作一致', () => {
    expect(isSelectable(0)).toBe(true)
    expect(isSelectable(5)).toBe(true)
    expect(isSelectable(1)).toBe(false)
    expect(isSelectable(4)).toBe(false)
  })

  it('confirmText 带单数；同意时带金额合计、收货时提分流', () => {
    expect(confirmText('approve', 3, 120.5)).toContain('3 张')
    expect(confirmText('approve', 3, 120.5)).toContain('¥120.50')
    expect(confirmText('approve', 1, 0)).toContain('1 张')
    expect(confirmText('receive', 2, 0)).toContain('待补发或待补款')
    expect(confirmText('reject', 5, 0)).toContain('不可撤回')
  })

  it('batchAmountTotal 跳过换货、忽略非法值与空值', () => {
    expect(
      batchAmountTotal([
        { type: 1, amount: 39 },
        { type: 2, amount: '59.90' },
        { type: 3, amount: 100 },
        { type: 1, amount: null },
        { type: 1, amount: 'abc' },
      ]),
    ).toBe(98.9)
  })

  it('resultTone / resultText 三分对齐', () => {
    expect(resultTone('SUCCESS')).toBe('success')
    expect(resultTone('SKIPPED')).toBe('warning')
    expect(resultTone('FAILED')).toBe('danger')
    expect(resultText('SUCCESS')).toBe('成功')
    expect(resultText('SKIPPED')).toBe('跳过')
    expect(resultText('FAILED')).toBe('失败')
  })

  it('batchSummaryText 只列非零项，allSucceeded 只在全成功时为真', () => {
    const payload = { requested: 3, succeeded: 2, skipped: 1, failed: 0, items: [] }
    expect(batchSummaryText(payload)).toBe('共 3 单 · 成功 2 · 跳过 1')
    expect(batchSummaryText({ ...payload, failed: 1 })).toBe('共 3 单 · 成功 2 · 跳过 1 · 失败 1')
    expect(batchSummaryText(null)).toBe('')
    expect(allSucceeded(payload)).toBe(false)
    expect(allSucceeded({ requested: 2, succeeded: 2, skipped: 0, failed: 0, items: [] })).toBe(true)
    expect(allSucceeded({ requested: 0, succeeded: 0, skipped: 0, failed: 0, items: [] })).toBe(false)
  })

  it('sortResultItems 失败在前、成功在后、同组按 id', () => {
    const sorted = sortResultItems([
      { id: 9, result: 'SUCCESS' },
      { id: 3, result: 'FAILED' },
      { id: 5, result: 'SKIPPED' },
      { id: 1, result: 'FAILED' },
      { id: 7, result: 'SUCCESS' },
    ])
    expect(sorted.map(i => i.id)).toEqual([1, 3, 5, 7, 9])
    expect(sortResultItems(null)).toEqual([])
  })

  it('rejectReasonError 边界：空 / 1 字 / 2 字 / 200 字 / 201 字', () => {
    expect(rejectReasonError('')).toBe('请填写拒绝理由')
    expect(rejectReasonError('   ')).toBe('请填写拒绝理由')
    expect(rejectReasonError('短')).toBe('拒绝理由至少 2 个字')
    expect(rejectReasonError(' 好的 ')).toBe('')
    expect(rejectReasonError('x'.repeat(200))).toBe('')
    expect(rejectReasonError('x'.repeat(201))).toBe('拒绝理由最多 200 字')
  })

  it('idsOf 去重保序', () => {
    expect(idsOf([{ id: 3 }, { id: 1 }, { id: 3 }, { id: 2 }])).toEqual([3, 1, 2])
    expect(idsOf([])).toEqual([])
  })
})
