import { describe, expect, it } from 'vitest'
import {
  COUPON_EXPIRED,
  COUPON_UNUSED,
  COUPON_USED,
  couponStatusMeta,
  discountText,
  expireText,
  faceOf,
  payableAmount,
  ruleOf,
  sortForCheckout,
  trimNumber,
} from './coupon'

const NOW = new Date('2026-12-21T10:00:00').getTime()
const DAY = 24 * 60 * 60 * 1000

describe('trimNumber', () => {
  it('去掉末尾 0 并保留最多两位', () => {
    expect(trimNumber('50.00')).toBe('50')
    expect(trimNumber(8.5)).toBe('8.5')
    expect(trimNumber('9.9000001')).toBe('9.9')
    expect(trimNumber(null)).toBe('0')
  })
})

describe('faceOf / ruleOf', () => {
  it('优先使用服务端文案', () => {
    expect(faceOf({ type: 1, faceText: '¥10' })).toBe('¥10')
    expect(ruleOf({ ruleText: '满 ¥100 可用' })).toBe('满 ¥100 可用')
  })

  it('满减券本地兜底', () => {
    expect(faceOf({ type: 1, discountAmount: '50.00' })).toBe('¥50')
    expect(ruleOf({ thresholdAmount: '500.00' })).toBe('满 ¥500 可用')
  })

  it('折扣券本地兜底', () => {
    expect(faceOf({ type: 2, discountRate: 0.85 })).toBe('8.5折')
  })

  it('无门槛', () => {
    expect(ruleOf({ thresholdAmount: 0 })).toBe('无门槛')
  })
})

describe('couponStatusMeta', () => {
  it('三种状态各有标签', () => {
    expect(couponStatusMeta(COUPON_UNUSED).label).toBe('未使用')
    expect(couponStatusMeta(COUPON_USED).label).toBe('已使用')
    expect(couponStatusMeta(COUPON_EXPIRED).label).toBe('已过期')
    expect(couponStatusMeta(99).label).toBe('未知')
  })
})

describe('expireText', () => {
  it('按剩余天数给文案', () => {
    expect(expireText('', NOW)).toBe('')
    expect(expireText(new Date(NOW - DAY).toISOString(), NOW)).toBe('已过期')
    expect(expireText(new Date(NOW + 60 * 1000).toISOString(), NOW)).toBe('今天到期')
    expect(expireText(new Date(NOW + DAY).toISOString(), NOW)).toBe('明天到期')
    expect(expireText(new Date(NOW + 5 * DAY).toISOString(), NOW)).toBe('5 天后到期')
  })

  it('兼容后端 yyyy-MM-dd HH:mm:ss 格式', () => {
    expect(expireText('2026-12-26 23:59:59', NOW)).toBe('5 天后到期')
  })
})

describe('sortForCheckout', () => {
  it('可用在前、优惠大的在前、到期早的在前', () => {
    const sorted = sortForCheckout([
      { userCouponId: 1, usable: false, discount: 99 },
      { userCouponId: 2, usable: true, discount: 10, expireAt: '2026-12-30 00:00:00' },
      { userCouponId: 3, usable: true, discount: 30, expireAt: '2027-01-30 00:00:00' },
      { userCouponId: 4, usable: true, discount: 10, expireAt: '2026-12-25 00:00:00' },
    ])
    expect(sorted.map(c => c.userCouponId)).toEqual([3, 4, 2, 1])
  })
})

describe('payableAmount / discountText', () => {
  it('总额减优惠并保留最低 0.01 元', () => {
    expect(payableAmount(3999, 10)).toBe(3989)
    expect(payableAmount('100.50', '0.50')).toBe(100)
    expect(payableAmount(10, 50)).toBe(0.01)
    expect(payableAmount(10, null)).toBe(10)
  })

  it('优惠额带负号展示', () => {
    expect(discountText(10)).toBe('-¥10')
    expect(discountText('0.5')).toBe('-¥0.5')
    expect(discountText(0)).toBe('¥0')
  })
})
