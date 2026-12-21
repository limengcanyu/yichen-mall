import { describe, expect, it } from 'vitest'
import {
  amountRows,
  freightHintOf,
  freightTagOf,
  gapToFree,
  refundedFreightText,
  type EstimateView,
} from './freight'

const rule = (patch = {}) => ({
  name: '默认运费',
  freeThreshold: 99,
  baseFee: 8,
  freeShipping: false,
  freightText: '满 99 元包邮，未满收 8 元运费',
  ...patch,
})

const estimate = (patch: Partial<EstimateView> = {}): EstimateView => ({
  totalAmount: 39,
  couponAmount: 0,
  freightAmount: 8,
  payAmount: 47,
  freightRule: rule(),
  ...patch,
})

describe('freight 金额行与包邮提示', () => {
  it('有限时折扣时折扣行在活动行之前', () => {
    const rows = amountRows(
      estimate({
        discountAmount: 200,
        promotionAmount: 30,
        promotionRule: { name: '元旦满减', text: '满 200 减 30' },
      }),
    )
    expect(rows.map(r => r.key)).toEqual(['goods', 'flash', 'promotion', 'freight', 'pay'])
    expect(rows[1]).toMatchObject({ label: '限时折扣', amount: 200, negative: true })
  })

  it('无优惠时三行：商品金额 / 运费 / 实付', () => {
    const rows = amountRows(estimate())
    expect(rows.map(r => r.key)).toEqual(['goods', 'freight', 'pay'])
    expect(rows[0].amount).toBe(39)
    expect(rows[1].amount).toBe(8)
    expect(rows[2].amount).toBe(47)
    expect(rows[2].strong).toBe(true)
  })

  it('有优惠时插入优惠行且标记为负数展示', () => {
    const rows = amountRows(estimate({ couponAmount: 10, payAmount: 37 }))
    expect(rows.map(r => r.key)).toEqual(['goods', 'coupon', 'freight', 'pay'])
    const coupon = rows.find(r => r.key === 'coupon')
    expect(coupon?.amount).toBe(10)
    expect(coupon?.negative).toBe(true)
  })

  it('实付直接取接口值，不在前端重算', () => {
    // 故意让接口实付与「商品 − 优惠 + 运费」不一致，验证前端不自己算
    const rows = amountRows(estimate({ totalAmount: 39, couponAmount: 10, freightAmount: 8, payAmount: 30 }))
    expect(rows[rows.length - 1].amount).toBe(30)
  })

  it('运费标签区分已包邮 / 免运费 / 含运费', () => {
    expect(freightTagOf(rule(), 8)).toBe('含运费')
    expect(freightTagOf(rule(), 0)).toBe('已包邮')
    expect(freightTagOf(rule({ freeThreshold: 0, baseFee: 0 }), 0)).toBe('免运费')
  })

  it('运费提示给出差额或已包邮文案', () => {
    expect(freightHintOf(rule(), 39, 8)).toBe('再买 ¥60 可包邮')
    expect(freightHintOf(rule(), 99, 0)).toBe('已满 99 元包邮')
    expect(freightHintOf(rule({ freeThreshold: 0 }), 10, 0)).toBe('全店免运费')
    expect(gapToFree(rule(), 39)).toBe(60)
    expect(gapToFree(rule(), 120)).toBe(0)
    expect(gapToFree(rule({ freeThreshold: 0 }), 10)).toBe(0)
  })

  it('空估算与运费已退文案都不抛错', () => {
    const rows = amountRows(null)
    expect(rows.map(r => r.amount)).toEqual([0, 0, 0])
    expect(rows[1].tag).toBe('免运费')
    expect(refundedFreightText({ refundedFreight: 8 })).toBe('运费已退 ¥8')
    expect(refundedFreightText({ refundedFreight: 0 })).toBe('')
    expect(refundedFreightText({})).toBe('')
  })
})
