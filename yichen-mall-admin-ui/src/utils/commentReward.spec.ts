import { describe, expect, it } from 'vitest'
import {
  formOfReward,
  rewardFormErrors,
  rewardPayload,
  rewardPointsText,
  rewardSummaryText,
  rewardText,
  rewardTotal,
  type CommentRewardRule,
  type RewardForm,
} from './commentReward'

const rule = (patch: Partial<CommentRewardRule> = {}): CommentRewardRule => ({
  id: 1,
  name: '评价有礼',
  basePoints: 10,
  imagePoints: 20,
  sortNo: 10,
  enabled: 1,
  ...patch,
})

const form = (patch: Partial<RewardForm> = {}): RewardForm => ({
  name: '评价有礼',
  basePoints: 10,
  imagePoints: 20,
  sortNo: 10,
  enabled: true,
  ...patch,
})

describe('rewardTotal', () => {
  it('文字与带图相加', () => {
    expect(rewardTotal(10, 20)).toBe(30)
  })

  it('空值按 0 处理且不出现负数', () => {
    expect(rewardTotal(undefined, null)).toBe(0)
    expect(rewardTotal(-5, 8)).toBe(8)
  })
})

describe('rewardText', () => {
  it('双奖励文案与后端逐字一致', () => {
    expect(rewardText(10, 20)).toBe('评价可得 10 积分，带图再 +20')
  })

  it('只配文字奖励', () => {
    expect(rewardText(8, 0)).toBe('评价可得 8 积分')
  })

  it('只配带图奖励', () => {
    expect(rewardText(0, 12)).toBe('带图评价可得 12 积分')
  })

  it('都为 0 返回空串', () => {
    expect(rewardText(0, 0)).toBe('')
  })
})

describe('rewardPointsText', () => {
  it('正数带 + 号', () => {
    expect(rewardPointsText(30)).toBe('+30')
  })

  it('0 与空值显示破折号', () => {
    expect(rewardPointsText(0)).toBe('—')
    expect(rewardPointsText(undefined)).toBe('—')
  })
})

describe('formOfReward', () => {
  it('已有规则原样回填', () => {
    expect(formOfReward(rule({ enabled: 0 }))).toEqual({
      name: '评价有礼',
      basePoints: 10,
      imagePoints: 20,
      sortNo: 10,
      enabled: false,
    })
  })

  it('无规则时给默认值且默认启用', () => {
    const f = formOfReward(null)
    expect(f.name).toBe('评价有礼')
    expect(f.basePoints).toBe(10)
    expect(f.imagePoints).toBe(20)
    expect(f.enabled).toBe(true)
  })
})

describe('rewardFormErrors', () => {
  it('合法表单没有错误', () => {
    expect(rewardFormErrors(form())).toEqual([])
  })

  it('名称必填且限长', () => {
    expect(rewardFormErrors(form({ name: '  ' }))).toContain('请填写规则名称')
    expect(rewardFormErrors(form({ name: '奖'.repeat(33) }))).toContain('规则名称最多 32 字')
  })

  it('两项都为 0 被拒绝', () => {
    expect(rewardFormErrors(form({ basePoints: 0, imagePoints: 0 }))).toContain(
      '奖励积分至少一项需大于 0',
    )
  })

  it('越界与小数被拒绝', () => {
    expect(rewardFormErrors(form({ basePoints: 10001 }))).toContain('文字奖励需为 0~10000 的整数')
    expect(rewardFormErrors(form({ imagePoints: 1.5 }))).toContain('带图奖励需为 0~10000 的整数')
    expect(rewardFormErrors(form({ sortNo: 1.2 }))).toContain('排序需为整数')
  })
})

describe('rewardPayload', () => {
  it('名称去空白且 enabled 转 0/1', () => {
    expect(rewardPayload(form({ name: '  评价有礼 ', enabled: false }))).toEqual({
      name: '评价有礼',
      basePoints: 10,
      imagePoints: 20,
      sortNo: 10,
      enabled: 0,
    })
  })
})

describe('rewardSummaryText', () => {
  it('无规则提示未配置', () => {
    expect(rewardSummaryText(null)).toBe('未配置评价奖励，买家评价不会获得积分')
  })

  it('启用态给出单条上限', () => {
    expect(rewardSummaryText(rule())).toBe('已启用 · 单条评价最多 30 积分')
  })

  it('停用态显式说明', () => {
    expect(rewardSummaryText(rule({ enabled: 0 }))).toBe('已停用 · 单条评价最多 30 积分')
  })
})
