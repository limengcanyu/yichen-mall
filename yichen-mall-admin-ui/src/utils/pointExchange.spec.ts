import { describe, expect, it } from 'vitest'
import {
  MAX_POINTS,
  couponOptionText,
  emptyForm,
  expireText,
  faceOf,
  formErrors,
  formOf,
  nameOf,
  payloadOf,
  pointsText,
  previewText,
  remainingText,
  ruleOf,
  selectableCoupons,
  stateOf,
  stockText,
  type CouponOption,
  type PointExchangeRowLike,
} from './pointExchange'

function row(overrides: Partial<PointExchangeRowLike> = {}): PointExchangeRowLike {
  return {
    id: 1,
    couponId: 11,
    couponName: '5 元无门槛券',
    points: 500,
    sortNo: 10,
    enabled: 1,
    couponInvalid: false,
    remaining: 97,
    totalCount: 100,
    issuedCount: 3,
    faceText: '¥5',
    ruleText: '无门槛',
    expireAt: '2027-01-21T23:59:59',
    ...overrides,
  }
}

describe('pointExchange 展示', () => {
  it('券名优先 couponName，缺失退回 name 再退回占位', () => {
    expect(nameOf(row())).toBe('5 元无门槛券')
    expect(nameOf({ name: '后端 name' })).toBe('后端 name')
    expect(nameOf({})).toBe('优惠券')
  })

  it('券面与门槛直接用后端文案，缺失给占位', () => {
    expect(faceOf(row())).toBe('¥5')
    expect(faceOf({})).toBe('—')
    expect(ruleOf(row())).toBe('无门槛')
    expect(ruleOf({})).toBe('')
  })

  it('兑换价文案带单位', () => {
    expect(pointsText(500)).toBe('500 积分')
    expect(pointsText(null)).toBe('0 积分')
    expect(pointsText(undefined)).toBe('0 积分')
  })

  it('发放进度与余量文案', () => {
    expect(stockText(row())).toBe('已兑 3 / 100')
    expect(remainingText(row())).toBe('还剩 97 张')
    expect(remainingText(row({ remaining: 0 }))).toBe('已兑完')
  })

  it('有效期取 expireAt，缺失退回 endTime，再缺失给占位', () => {
    expect(expireText(row())).toBe('截至 2027-01-21')
    expect(expireText({ endTime: '2026-12-31T00:00:00' })).toBe('截至 2026-12-31')
    expect(expireText({})).toBe('—')
  })

  it('预览文案拼上券名与门槛', () => {
    expect(previewText(500, '5 元无门槛券', '无门槛')).toBe('用 500 积分兑换「5 元无门槛券」（无门槛）')
    expect(previewText(2000, '满 199 减 30')).toBe('用 2000 积分兑换「满 199 减 30」')
    expect(previewText(0, '')).toBe('用 0 积分兑换「优惠券」')
  })
})

describe('pointExchange 状态', () => {
  it('停用优先级最高', () => {
    expect(stateOf(row({ enabled: 0, couponInvalid: true }))).toEqual({ text: '已停用', tone: 'info' })
  })

  it('券失效排第二', () => {
    expect(stateOf(row({ couponInvalid: true }))).toEqual({ text: '券已失效', tone: 'danger' })
  })

  it('兑完标记已兑完', () => {
    expect(stateOf(row({ remaining: 0 }))).toEqual({ text: '已兑完', tone: 'warning' })
  })

  it('其余为进行中', () => {
    expect(stateOf(row())).toEqual({ text: '进行中', tone: 'success' })
  })
})

describe('pointExchange 表单', () => {
  it('行转表单', () => {
    expect(formOf(row())).toEqual({ couponId: 11, points: 500, sortNo: 10, enabled: true })
    expect(formOf({ enabled: 0, points: null }).enabled).toBe(false)
    expect(formOf({ sortNo: 0 }).sortNo).toBe(10)
  })

  it('新建默认值', () => {
    expect(emptyForm()).toEqual({ couponId: null, points: 500, sortNo: 10, enabled: true })
  })

  it('新建不选券报错，选了就通过', () => {
    expect(formErrors({ couponId: null, points: 500, sortNo: 10, enabled: true }, true)).toContain(
      '请选择要兑换的优惠券',
    )
    expect(formErrors({ couponId: 11, points: 500, sortNo: 10, enabled: true }, true)).toEqual([])
  })

  it('编辑不要求选券', () => {
    expect(formErrors({ couponId: null, points: 500, sortNo: 10, enabled: true }, false)).toEqual([])
  })

  it('积分越界与排序越界各自报错', () => {
    expect(formErrors({ couponId: 1, points: 0, sortNo: 10, enabled: true }, true)).toContain(
      `所需积分需在 1–${MAX_POINTS} 之间`,
    )
    expect(
      formErrors({ couponId: 1, points: MAX_POINTS + 1, sortNo: 10, enabled: true }, true),
    ).toHaveLength(1)
    expect(formErrors({ couponId: 1, points: 500, sortNo: -1, enabled: true }, true)).toContain(
      '排序需在 0–9999 之间',
    )
  })

  it('两个都越界时报两条错', () => {
    expect(formErrors({ couponId: 1, points: 0, sortNo: 10000, enabled: true }, true)).toHaveLength(2)
  })

  it('payload 新建带券、编辑不带', () => {
    const form = { couponId: 11, points: 500, sortNo: 10, enabled: true }
    expect(payloadOf(form, true)).toEqual({ couponId: 11, points: 500, sortNo: 10, enabled: 1 })
    expect(payloadOf({ ...form, enabled: false }, false)).toEqual({ points: 500, sortNo: 10, enabled: 0 })
  })
})

describe('pointExchange 选券', () => {
  const coupons: CouponOption[] = [
    { id: 11, name: '5 元无门槛券', status: 1, faceText: '¥5', ruleText: '无门槛' },
    { id: 12, name: '满 199 减 30', status: 1, faceText: '¥30', ruleText: '满 ¥199 可用' },
    { id: 13, name: '已停用券', status: 0, faceText: '¥10', ruleText: '无门槛' },
  ]

  it('排除停用券与已配置的券', () => {
    const options = selectableCoupons(coupons, [{ couponId: 12 }])
    expect(options.map(c => c.id)).toEqual([11])
  })

  it('编辑时保留自身那张券', () => {
    const options = selectableCoupons(coupons, [{ couponId: 12 }], 12)
    expect(options.map(c => c.id)).toEqual([11, 12])
  })

  it('无配置时只排除停用券', () => {
    expect(selectableCoupons(coupons, []).map(c => c.id)).toEqual([11, 12])
  })

  it('下拉文案拼接名称、券面与门槛', () => {
    expect(couponOptionText(coupons[0])).toBe('5 元无门槛券 · ¥5 · 无门槛')
    expect(couponOptionText({ id: 1 })).toBe('优惠券')
  })
})
