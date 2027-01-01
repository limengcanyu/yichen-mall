import { describe, expect, it } from 'vitest'
import {
  REFUND_STATUS_DOT,
  REFUND_STATUS_TEXT,
  REFUND_TYPE_TEXT,
  canAuditRefund,
  canCollectOffline,
  canReceiveRefund,
  canRejectRefund,
  canReshipRefund,
  isExchangeRefund,
  isRefundInProgress,
  isReturnRefund,
  refundStatusDot,
  refundStatusText,
  refundTypeText,
  diffRefundText,
  diffPayDeadlineText,
  diffStatusText,
  exchangeTargetText,
  itemDiffAmount,
  itemSupplementAmount,
  reshipDiffText,
  reshipSupplementAmount,
  reshipSummary,
} from './refundStatus'

describe('refundStatusText / Dot', () => {
  it('十种售后状态有文案与色点', () => {
    expect(refundStatusText(0)).toBe('待审核')
    expect(refundStatusText(1)).toBe('已退款')
    expect(refundStatusText(2)).toBe('已拒绝')
    expect(refundStatusText(3)).toBe('已撤销')
    expect(refundStatusText(4)).toBe('待买家退货')
    expect(refundStatusText(5)).toBe('待商家收货')
    expect(refundStatusText(6)).toBe('待商家补发')
    expect(refundStatusText(7)).toBe('换货完成')
    expect(refundStatusText(8)).toBe('待买家补款')
    expect(refundStatusText(9)).toBe('已超时关闭')
    for (const code of [0, 1, 2, 3, 4, 5, 6, 7, 8, 9]) {
      expect(refundStatusDot(code)).toBe(REFUND_STATUS_DOT[code])
      expect(REFUND_STATUS_TEXT[code]).toBeTruthy()
    }
  })

  it('未知状态回落默认值', () => {
    expect(refundStatusText(99)).toBe('未知')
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

  it('只有待买家补款可线下收款', () => {
    expect(canCollectOffline(8)).toBe(true)
    expect(canCollectOffline(6)).toBe(false)
    expect(canCollectOffline(5)).toBe(false)
    expect(canCollectOffline(null)).toBe(false)
    expect(isRefundInProgress(8)).toBe(true)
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

describe('换规格展示 exchangeTargetText / reshipSummary', () => {
  it('明细没有目标规格时显示占位符', () => {
    expect(exchangeTargetText({ exchangeSkuName: null })).toBe('—')
    expect(exchangeTargetText(null)).toBe('—')
    expect(exchangeTargetText({ exchangeSkuName: '黑色 L' })).toBe('黑色 L')
  })

  it('补发清单列出目标规格与件数，多行用顿号连接', () => {
    expect(
      reshipSummary([
        { exchangeSkuName: '黑色 L', quantity: 1 },
        { exchangeSkuName: '灰色 XL', quantity: 2 },
      ]),
    ).toBe('黑色 L × 1、灰色 XL × 2')
  })

  it('原样换时给「同款同规格」提示，而不是空串', () => {
    expect(reshipSummary([{ quantity: 1 }])).toBe('同款同规格（与退回商品一致）')
    expect(reshipSummary([])).toBe('同款同规格（与退回商品一致）')
    expect(reshipSummary(null)).toBe('同款同规格（与退回商品一致）')
  })

  it('单行退差价按「成交价 − 目标价 × 件数」算，原样换为 0', () => {
    expect(itemDiffAmount({ skuPrice: '4599.00', exchangeSkuPrice: '3999.00', quantity: 1 })).toBe(
      600,
    )
    expect(itemDiffAmount({ skuPrice: 89, exchangeSkuPrice: 79, quantity: 3 })).toBe(30)
    expect(itemDiffAmount({ skuPrice: 89, exchangeSkuPrice: null, quantity: 2 })).toBe(0)
    expect(itemDiffAmount({ skuPrice: 89, exchangeSkuPrice: 89, quantity: 2 })).toBe(0)
    expect(itemDiffAmount(null)).toBe(0)
  })

  it('整单退差价汇总，无差价不显示提示', () => {
    const items = [
      { skuPrice: '4599.00', exchangeSkuPrice: '3999.00', quantity: 1 },
      { skuPrice: 89, exchangeSkuPrice: 79, quantity: 2 },
      { skuPrice: 59, exchangeSkuPrice: null, quantity: 1 },
    ]
    expect(reshipDiffText(items)).toBe('退差价 ¥620.00')
    expect(reshipDiffText([{ skuPrice: 89, exchangeSkuPrice: null, quantity: 1 }])).toBe('')
    expect(reshipDiffText(null)).toBe('')
    const dear = [{ skuPrice: 3999, exchangeSkuPrice: 4599, quantity: 1 }]
    expect(itemSupplementAmount(dear[0])).toBe(600)
    expect(reshipSupplementAmount(dear)).toBe(600)
    expect(reshipDiffText(dear, 2)).toBe('补差价 ¥600.00（已收）')
    expect(reshipDiffText(dear, 1)).toBe('')
    expect(diffStatusText({ diffDirection: 2, diffAmount: 600 })).toBe('待买家补款')
    expect(
      diffStatusText({
        diffDirection: 2,
        diffAmount: 600,
        diffPay: { status: 1, payTime: '2026-12-20T11:30:00' },
      }),
    ).toBe('已收 ¥600.00 · 2026-12-20 11:30:00')
    expect(diffStatusText({ diffDirection: 2, diffAmount: 600, diffRefundNo: 'MRFD' })).toBe(
      '待买家补款',
    )
    expect(diffStatusText({ diffDirection: 1, diffAmount: 600, diffRefundNo: 'MRFD' })).toBe(
      '已退 ¥600.00 · MRFD',
    )
    expect(diffStatusText({ diffAmount: 0 })).toBe('—')
    expect(diffPayDeadlineText({ diffPayDeadline: '2026-12-23T11:20:00' })).toBe('12-23 11:20 前')
    expect(diffPayDeadlineText({})).toBe('')
  })

  it('差价退款状态：无差价 / 待退 / 已退三种', () => {
    expect(diffRefundText({ diffAmount: null })).toBe('—')
    expect(diffRefundText({ diffAmount: 0 })).toBe('—')
    expect(diffRefundText({ diffAmount: 600, diffRefundNo: null })).toBe('待补发后退回')
    expect(diffRefundText({ diffAmount: 600, diffRefundNo: 'MRFD001' })).toBe(
      '已退 ¥600.00 · MRFD001',
    )
  })
})
