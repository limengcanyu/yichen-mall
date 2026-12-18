import { describe, expect, it } from 'vitest'
import {
  REFUND_STATUS_DOT,
  REFUND_STATUS_TEXT,
  canAuditRefund,
  refundStatusDot,
  refundStatusText,
} from './refundStatus'

describe('refundStatusText / Dot', () => {
  it('四种退款状态有文案与色点', () => {
    expect(refundStatusText(0)).toBe('待审核')
    expect(refundStatusText(1)).toBe('已退款')
    expect(refundStatusText(2)).toBe('已拒绝')
    expect(refundStatusText(3)).toBe('已撤销')
    for (const code of [0, 1, 2, 3]) {
      expect(refundStatusDot(code)).toBe(REFUND_STATUS_DOT[code])
      expect(REFUND_STATUS_TEXT[code]).toBeTruthy()
    }
  })

  it('未知状态回落默认值', () => {
    expect(refundStatusText(9)).toBe('未知')
    expect(refundStatusText(null)).toBe('未知')
    expect(refundStatusDot(undefined)).toBe('gray')
  })
})

describe('canAuditRefund', () => {
  it('只有待审核可操作', () => {
    expect(canAuditRefund(0)).toBe(true)
    expect(canAuditRefund(1)).toBe(false)
    expect(canAuditRefund(2)).toBe(false)
    expect(canAuditRefund(3)).toBe(false)
    expect(canAuditRefund(null)).toBe(false)
  })
})
