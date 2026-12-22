import { describe, expect, it } from 'vitest'
import {
  availableSummary,
  buttonState,
  confirmText,
  expireLabel,
  faceLabel,
  nameOf,
  pointsLabel,
  shortfallText,
  sourceLabel,
  successToast,
  thresholdLabel,
  type PointExchangeItem,
} from './pointExchange'

function item(overrides: Partial<PointExchangeItem> = {}): PointExchangeItem {
  return {
    id: 1,
    couponId: 11,
    couponName: '5 元无门槛券',
    type: 1,
    faceText: '¥5',
    ruleText: '无门槛',
    points: 500,
    expireAt: '2027-01-21T23:59:59',
    remaining: 97,
    soldOut: false,
    owned: false,
    ...overrides,
  }
}

describe('pointExchange 展示', () => {
  it('券名三级兜底', () => {
    expect(nameOf(item())).toBe('5 元无门槛券')
    expect(nameOf({ name: '后端 name' })).toBe('后端 name')
    expect(nameOf({})).toBe('优惠券')
  })

  it('券面优先用后端 faceText', () => {
    expect(faceLabel(item())).toBe('¥5')
  })

  it('无 faceText 时本地拼满减与折扣', () => {
    expect(faceLabel({ type: 1, discountAmount: 30 })).toBe('¥30')
    expect(faceLabel({ type: 1, discountAmount: '30.00' })).toBe('¥30')
    expect(faceLabel({ type: 2, discountRate: 0.85 })).toBe('8.5折')
  })

  it('门槛优先 ruleText，缺失按门槛金额推', () => {
    expect(thresholdLabel(item())).toBe('无门槛')
    expect(thresholdLabel({ thresholdAmount: 199 })).toBe('满 ¥199 可用')
    expect(thresholdLabel({ thresholdAmount: 0 })).toBe('无门槛')
  })

  it('兑换价与有效期文案', () => {
    expect(pointsLabel(500)).toBe('500 积分')
    expect(pointsLabel(null)).toBe('0 积分')
    expect(expireLabel(item())).toBe('有效期至 2027-01-21')
    expect(expireLabel({ endTime: '2026-12-31T00:00:00' })).toBe('有效期至 2026-12-31')
    expect(expireLabel({})).toBe('')
  })

  it('差额文案只在不够时出现', () => {
    expect(shortfallText(500, 300)).toBe('还差 200 分')
    expect(shortfallText(500, 500)).toBe('')
    expect(shortfallText(500, 900)).toBe('')
  })

  it('确认与成功文案带上券名与积分', () => {
    expect(confirmText(item())).toBe('用 500 积分兑换「5 元无门槛券」？兑换后不可退分')
    expect(successToast(item())).toBe('兑换成功，「5 元无门槛券」已放入我的券')
  })

  it('我的券来源角标只在积分兑换时出现', () => {
    expect(sourceLabel(2)).toBe('积分兑换')
    expect(sourceLabel(1)).toBe('')
    expect(sourceLabel(null)).toBe('')
  })

  it('顶部可用积分摘要', () => {
    expect(availableSummary(300)).toBe('可用 300 积分')
    expect(availableSummary(null)).toBe('可用 0 积分')
  })
})

describe('pointExchange 按钮状态', () => {
  it('积分够且未持有 → 立即兑换', () => {
    expect(buttonState(item(), 800)).toEqual({ text: '立即兑换', disabled: false, tone: 'primary' })
  })

  it('已持有优先级最高', () => {
    expect(buttonState(item({ owned: true, soldOut: true }), 0)).toEqual({
      text: '已持有',
      disabled: true,
      tone: 'muted',
    })
  })

  it('已兑完（soldOut 或余量 0）', () => {
    expect(buttonState(item({ soldOut: true }), 9999).text).toBe('已兑完')
    expect(buttonState(item({ remaining: 0 }), 9999).text).toBe('已兑完')
    expect(buttonState(item({ remaining: 0 }), 9999).disabled).toBe(true)
  })

  it('积分不足带差额', () => {
    expect(buttonState(item(), 200)).toEqual({
      text: '积分不足 · 还差 300 分',
      disabled: true,
      tone: 'muted',
    })
  })

  it('刚好够不算不足', () => {
    expect(buttonState(item(), 500).text).toBe('立即兑换')
  })

  it('游客可用积分 0 → 积分不足', () => {
    expect(buttonState(item(), null).text).toBe('积分不足 · 还差 500 分')
  })

  it('已持有即使积分充足也不可点', () => {
    expect(buttonState(item({ owned: true }), 99999)).toEqual({
      text: '已持有',
      disabled: true,
      tone: 'muted',
    })
  })

  it('缺字段时券面与门槛都退回安全值', () => {
    expect(faceLabel({})).toBe('¥0')
    expect(thresholdLabel({ ruleText: '满 ¥199 可用' })).toBe('满 ¥199 可用')
  })

  it('无券名时确认与成功文案用占位', () => {
    expect(confirmText({ points: 100 })).toBe('用 100 积分兑换「优惠券」？兑换后不可退分')
    expect(successToast({ points: 100 })).toBe('兑换成功，「优惠券」已放入我的券')
  })
})
