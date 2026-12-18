import { describe, expect, it } from 'vitest'
import {
  ORDER_STATUS_META,
  UNKNOWN_ORDER_STATUS,
  canApplyRefund,
  orderStatusMeta,
} from './orderStatus'

describe('orderStatusMeta', () => {
  it('买家口径：1 叫待发货、2 叫待收货', () => {
    expect(orderStatusMeta(0).label).toBe('待支付')
    expect(orderStatusMeta(1).label).toBe('待发货')
    expect(orderStatusMeta(2).label).toBe('待收货')
    expect(orderStatusMeta(3).label).toBe('已完成')
    expect(orderStatusMeta(4).label).toBe('已取消')
  })

  it('退款流程状态 5/6 有专属文案', () => {
    expect(orderStatusMeta(5).label).toBe('退款中')
    expect(orderStatusMeta(6).label).toBe('已退款')
  })

  it('每个状态都带配色与提示文案', () => {
    for (const meta of Object.values(ORDER_STATUS_META)) {
      expect(meta.color).toMatch(/^#[0-9a-f]{6}$/i)
      expect(meta.tip.length).toBeGreaterThan(0)
    }
  })

  it('未知状态回落默认值，不抛错', () => {
    expect(orderStatusMeta(9)).toEqual(UNKNOWN_ORDER_STATUS)
    expect(orderStatusMeta(null)).toEqual(UNKNOWN_ORDER_STATUS)
    expect(orderStatusMeta(undefined)).toEqual(UNKNOWN_ORDER_STATUS)
    expect(orderStatusMeta(9).label).toBe('未知')
  })
})

describe('canApplyRefund', () => {
  it('待发货/待收货/已完成可申请退款，其余不可', () => {
    expect(canApplyRefund(1)).toBe(true)
    expect(canApplyRefund(2)).toBe(true)
    expect(canApplyRefund(3)).toBe(true)
    expect(canApplyRefund(0)).toBe(false)
    expect(canApplyRefund(4)).toBe(false)
    expect(canApplyRefund(5)).toBe(false)
    expect(canApplyRefund(6)).toBe(false)
    expect(canApplyRefund(null)).toBe(false)
    expect(canApplyRefund(undefined)).toBe(false)
  })
})
