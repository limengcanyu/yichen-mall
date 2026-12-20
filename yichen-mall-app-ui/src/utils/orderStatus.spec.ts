import { describe, expect, it } from 'vitest'
import {
  ORDER_STATUS_META,
  UNKNOWN_ORDER_STATUS,
  autoConfirmNotice,
  shipLogistics,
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

describe('autoConfirmNotice', () => {
  const shipped = {
    status: 2,
    autoConfirmDays: 10,
    autoConfirmAt: '2026-12-29T10:00:00',
  }

  it('待收货且有时间时给出预计日期与天数', () => {
    expect(autoConfirmNotice(shipped)).toBe('预计 12-29 自动确认收货（发货后 10 天），收到货可提前确认')
  })

  it('非待收货状态不提示', () => {
    expect(autoConfirmNotice({ ...shipped, status: 3 })).toBe('')
    expect(autoConfirmNotice({ ...shipped, status: 1 })).toBe('')
  })

  it('缺少时间或时间非法时静默不提示', () => {
    expect(autoConfirmNotice({ ...shipped, autoConfirmAt: null })).toBe('')
    expect(autoConfirmNotice({ ...shipped, autoConfirmAt: 'bad' })).toBe('')
    expect(autoConfirmNotice(null)).toBe('')
  })
})

describe('shipLogistics', () => {
  const shipped = {
    status: 2,
    shipCompany: ' 顺丰速运 ',
    shipNo: ' sf123 456 7890 ',
  }

  it('已发货时返回 trim 后的大写单号', () => {
    expect(shipLogistics(shipped)).toEqual({ company: '顺丰速运', trackingNo: 'SF1234567890' })
  })

  it('已完成订单同样展示', () => {
    expect(shipLogistics({ ...shipped, status: 3 })?.trackingNo).toBe('SF1234567890')
  })

  it('未发货、已取消与退款态不展示', () => {
    expect(shipLogistics({ ...shipped, status: 1 })).toBeNull()
    expect(shipLogistics({ ...shipped, status: 0 })).toBeNull()
    expect(shipLogistics({ ...shipped, status: 4 })).toBeNull()
    expect(shipLogistics({ ...shipped, status: 5 })).toBeNull()
    expect(shipLogistics({ ...shipped, status: 6 })).toBeNull()
  })

  it('历史订单缺少公司或单号时不展示', () => {
    expect(shipLogistics({ status: 2, shipCompany: '', shipNo: 'SF1' })).toBeNull()
    expect(shipLogistics({ status: 2, shipCompany: '顺丰', shipNo: '  ' })).toBeNull()
    expect(shipLogistics({ status: 2 })).toBeNull()
    expect(shipLogistics(null)).toBeNull()
  })
})
