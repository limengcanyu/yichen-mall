import { describe, expect, it } from 'vitest'
import {
  REFUND_REASONS,
  REFUND_STATUS_META,
  UNKNOWN_REFUND_STATUS,
  canCancelRefund,
  refundStatusMeta,
} from './refund'

describe('refundStatusMeta', () => {
  it('四种退款状态文案与后端一致', () => {
    expect(refundStatusMeta(0).label).toBe('待审核')
    expect(refundStatusMeta(1).label).toBe('已退款')
    expect(refundStatusMeta(2).label).toBe('已拒绝')
    expect(refundStatusMeta(3).label).toBe('已撤销')
  })

  it('每个状态都带配色与提示', () => {
    for (const meta of Object.values(REFUND_STATUS_META)) {
      expect(meta.color).toMatch(/^#[0-9a-f]{6}$/i)
      expect(meta.tip.length).toBeGreaterThan(0)
    }
  })

  it('未知状态回落默认值', () => {
    expect(refundStatusMeta(9)).toEqual(UNKNOWN_REFUND_STATUS)
    expect(refundStatusMeta(null)).toEqual(UNKNOWN_REFUND_STATUS)
  })
})

describe('canCancelRefund', () => {
  it('只有待审核可撤销', () => {
    expect(canCancelRefund(0)).toBe(true)
    expect(canCancelRefund(1)).toBe(false)
    expect(canCancelRefund(2)).toBe(false)
    expect(canCancelRefund(3)).toBe(false)
    expect(canCancelRefund(undefined)).toBe(false)
  })
})

describe('REFUND_REASONS', () => {
  it('原因不超过后端 100 字上限且不重复', () => {
    expect(new Set(REFUND_REASONS).size).toBe(REFUND_REASONS.length)
    for (const reason of REFUND_REASONS) {
      expect(reason.length).toBeGreaterThan(0)
      expect(reason.length).toBeLessThanOrEqual(100)
    }
  })
})
