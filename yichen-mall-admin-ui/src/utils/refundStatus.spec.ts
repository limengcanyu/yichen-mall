import { describe, expect, it } from 'vitest'
import {
  REFUND_STATUS_DOT,
  REFUND_STATUS_TEXT,
  REFUND_TYPE_TEXT,
  canAuditRefund,
  canReceiveRefund,
  canRejectRefund,
  canReshipRefund,
  isExchangeRefund,
  isRefundInProgress,
  isReturnRefund,
  refundStatusDot,
  refundStatusText,
  refundTypeText,
} from './refundStatus'

describe('refundStatusText / Dot', () => {
  it('八种售后状态有文案与色点', () => {
    expect(refundStatusText(0)).toBe('待审核')
    expect(refundStatusText(1)).toBe('已退款')
    expect(refundStatusText(2)).toBe('已拒绝')
    expect(refundStatusText(3)).toBe('已撤销')
    expect(refundStatusText(4)).toBe('待买家退货')
    expect(refundStatusText(5)).toBe('待商家收货')
    expect(refundStatusText(6)).toBe('待商家补发')
    expect(refundStatusText(7)).toBe('换货完成')
    for (const code of [0, 1, 2, 3, 4, 5, 6, 7]) {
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

describe('refundTypeText / isReturnRefund', () => {
  it('类型码值与后端一致，未知按仅退款兜底', () => {
    expect(REFUND_TYPE_TEXT[1]).toBe('仅退款')
    expect(REFUND_TYPE_TEXT[2]).toBe('退货退款')
    expect(REFUND_TYPE_TEXT[3]).toBe('换货')
    expect(refundTypeText(3)).toBe('换货')
    expect(refundTypeText(null)).toBe('仅退款')
    expect(isReturnRefund(2)).toBe(true)
    expect(isReturnRefund(3)).toBe(true)
    expect(isReturnRefund(1)).toBe(false)
    expect(isExchangeRefund(3)).toBe(true)
    expect(isExchangeRefund(2)).toBe(false)
  })
})

describe('售后动作可用性', () => {
  it('只有待审核可同意', () => {
    expect(canAuditRefund(0)).toBe(true)
    expect(canAuditRefund(4)).toBe(false)
    expect(canAuditRefund(5)).toBe(false)
    expect(canAuditRefund(null)).toBe(false)
  })

  it('只有待商家收货可确认收货', () => {
    expect(canReceiveRefund(5)).toBe(true)
    expect(canReceiveRefund(0)).toBe(false)
    expect(canReceiveRefund(4)).toBe(false)
  })

  it('待审核与待商家收货都可拒绝', () => {
    expect(canRejectRefund(0)).toBe(true)
    expect(canRejectRefund(5)).toBe(true)
    expect(canRejectRefund(4)).toBe(false)
    expect(canRejectRefund(1)).toBe(false)
  })

  it('只有待商家补发可补发', () => {
    expect(canReshipRefund(6)).toBe(true)
    expect(canReshipRefund(5)).toBe(false)
    expect(canReshipRefund(7)).toBe(false)
  })

  it('在途状态为 0/4/5/6', () => {
    expect(isRefundInProgress(0)).toBe(true)
    expect(isRefundInProgress(4)).toBe(true)
    expect(isRefundInProgress(5)).toBe(true)
    expect(isRefundInProgress(6)).toBe(true)
    expect(isRefundInProgress(1)).toBe(false)
    expect(isRefundInProgress(7)).toBe(false)
    expect(isRefundInProgress(undefined)).toBe(false)
  })
})
