import { describe, expect, it } from 'vitest'
import { ORDER_STATUS_DOT, ORDER_STATUS_TEXT, orderStatusDot, orderStatusText } from './orderStatus'

describe('orderStatus', () => {
  it('七个状态各有文案，覆盖全状态机（含退款中/已退款）', () => {
    expect(ORDER_STATUS_TEXT).toEqual({
      0: '待支付',
      1: '已支付',
      2: '已发货',
      3: '已完成',
      4: '已取消',
      5: '退款中',
      6: '已退款',
    })
    expect(orderStatusText(0)).toBe('待支付')
    expect(orderStatusText(4)).toBe('已取消')
    expect(orderStatusText(5)).toBe('退款中')
    expect(orderStatusText(6)).toBe('已退款')
  })

  it('色点与状态一一对应', () => {
    expect(ORDER_STATUS_DOT).toEqual({
      0: 'amber',
      1: 'blue',
      2: 'purple',
      3: 'green',
      4: 'gray',
      5: 'rose',
      6: 'gray',
    })
    expect(orderStatusDot(1)).toBe('blue')
    expect(orderStatusDot(5)).toBe('rose')
  })

  it('未知状态回落「未知 / gray」，不抛错', () => {
    expect(orderStatusText(9)).toBe('未知')
    expect(orderStatusDot(9)).toBe('gray')
    expect(orderStatusText(null)).toBe('未知')
    expect(orderStatusText(undefined)).toBe('未知')
    expect(orderStatusDot(null)).toBe('gray')
  })
})
