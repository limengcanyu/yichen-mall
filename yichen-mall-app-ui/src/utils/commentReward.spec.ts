import { describe, expect, it } from 'vitest'
import { imageBonusText, rewardTip, rewardToastText } from './commentReward'

describe('rewardTip', () => {
  it('启用且文案非空时原样展示后端文案', () => {
    expect(
      rewardTip({ enabled: true, basePoints: 10, imagePoints: 20, text: '评价可得 10 积分，带图再 +20' }),
    ).toBe('评价可得 10 积分，带图再 +20')
  })

  it('规则停用不显示', () => {
    expect(rewardTip({ enabled: false, text: '评价可得 10 积分' })).toBe('')
  })

  it('没有规则或文案为空不显示', () => {
    expect(rewardTip(null)).toBe('')
    expect(rewardTip(undefined)).toBe('')
    expect(rewardTip({ enabled: true, text: '   ' })).toBe('')
  })
})

describe('imageBonusText', () => {
  it('有带图奖励时给出加成', () => {
    expect(imageBonusText({ enabled: true, imagePoints: 20 })).toBe('带图可多 +20 积分')
  })

  it('带图奖励为 0 不显示', () => {
    expect(imageBonusText({ enabled: true, imagePoints: 0 })).toBe('')
    expect(imageBonusText({ enabled: true })).toBe('')
  })

  it('规则停用不显示', () => {
    expect(imageBonusText({ enabled: false, imagePoints: 20 })).toBe('')
  })
})

describe('rewardToastText', () => {
  it('拿到积分时报数', () => {
    expect(rewardToastText(30)).toBe('评价成功，+30 积分')
    expect(rewardToastText(10)).toBe('评价成功，+10 积分')
  })

  it('0 分、空值和异常值回落到默认文案', () => {
    expect(rewardToastText(0)).toBe('评价成功，感谢分享')
    expect(rewardToastText(null)).toBe('评价成功，感谢分享')
    expect(rewardToastText(undefined)).toBe('评价成功，感谢分享')
    expect(rewardToastText(Number.NaN)).toBe('评价成功，感谢分享')
  })
})
