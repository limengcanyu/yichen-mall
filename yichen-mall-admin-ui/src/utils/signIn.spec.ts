import { describe, expect, it } from 'vitest'
import {
  dailyMax,
  formOfRule,
  ruleFormErrors,
  rulePayload,
  ruleText,
  summaryText,
  todayCountText,
  type RuleForm,
} from './signIn'

const base: RuleForm = {
  name: '每日签到',
  basePoints: 5,
  cycleDays: 7,
  cycleBonus: 20,
  sortNo: 10,
  enabled: true,
}

function form(patch: Partial<RuleForm> = {}): RuleForm {
  return { ...base, ...patch }
}

describe('dailyMax', () => {
  it('基础 + 周期额外', () => {
    expect(dailyMax(5, 20)).toBe(25)
  })

  it('空值按 0，负数收敛为 0', () => {
    expect(dailyMax(null, undefined)).toBe(0)
    expect(dailyMax(-5, 10)).toBe(10)
  })
})

describe('ruleText', () => {
  it('基础 + 周期双奖励', () => {
    expect(ruleText(5, 7, 20)).toBe('每天签到 +5 积分，连签 7 天再 +20')
  })

  it('只有基础', () => {
    expect(ruleText(5, 7, 0)).toBe('每天签到 +5 积分')
  })

  it('只有周期', () => {
    expect(ruleText(0, 7, 20)).toBe('连签 7 天可得 20 积分')
  })

  it('都为 0 返回空串', () => {
    expect(ruleText(0, 7, 0)).toBe('')
  })
})

describe('formOfRule', () => {
  it('没有规则时给种子默认值', () => {
    expect(formOfRule(null)).toEqual({
      name: '每日签到',
      basePoints: 5,
      cycleDays: 7,
      cycleBonus: 20,
      sortNo: 10,
      enabled: true,
    })
  })

  it('有规则时回填并转布尔', () => {
    const form = formOfRule({
      name: '签到有礼',
      basePoints: 3,
      cycleDays: 5,
      cycleBonus: 30,
      sortNo: 2,
      enabled: 0,
    })
    expect(form.basePoints).toBe(3)
    expect(form.cycleDays).toBe(5)
    expect(form.enabled).toBe(false)
  })
})

describe('ruleFormErrors', () => {
  it('合法表单没有错误', () => {
    expect(ruleFormErrors(form())).toEqual([])
  })

  it('名称为空白', () => {
    expect(ruleFormErrors(form({ name: '  ' }))).toContain('请填写规则名称')
  })

  it('名称超长', () => {
    expect(ruleFormErrors(form({ name: 'x'.repeat(33) }))).toContain('规则名称最多 32 字')
  })

  it('基础积分越界', () => {
    expect(ruleFormErrors(form({ basePoints: -1 }))).toContain('每日基础积分需为 0~10000 的整数')
    expect(ruleFormErrors(form({ basePoints: 10001 }))).toContain('每日基础积分需为 0~10000 的整数')
    expect(ruleFormErrors(form({ basePoints: 1.5 }))).toContain('每日基础积分需为 0~10000 的整数')
  })

  it('周期额外积分越界', () => {
    expect(ruleFormErrors(form({ cycleBonus: 10001 }))).toContain('周期额外积分需为 0~10000 的整数')
  })

  it('连签周期越界', () => {
    expect(ruleFormErrors(form({ cycleDays: 0 }))).toContain('连签周期需为 1~30 天的整数')
    expect(ruleFormErrors(form({ cycleDays: 31 }))).toContain('连签周期需为 1~30 天的整数')
  })

  it('两项奖励同时为 0', () => {
    expect(ruleFormErrors(form({ basePoints: 0, cycleBonus: 0 }))).toContain('签到奖励至少一项需大于 0')
  })

  it('排序越界', () => {
    expect(ruleFormErrors(form({ sortNo: 10000 }))).toContain('排序需为 0~9999 的整数')
  })
})

describe('rulePayload', () => {
  it('名称去空白、enabled 转 0/1', () => {
    expect(rulePayload(form({ name: ' 每日签到 ', enabled: false }))).toEqual({
      name: '每日签到',
      basePoints: 5,
      cycleDays: 7,
      cycleBonus: 20,
      sortNo: 10,
      enabled: 0,
    })
  })
})

describe('summaryText', () => {
  it('未配置', () => {
    expect(summaryText(null)).toBe('未配置签到规则，买家不能签到')
  })

  it('启用与停用都要说清楚', () => {
    expect(summaryText({ name: '每日签到', basePoints: 5, cycleDays: 7, cycleBonus: 20, enabled: 1 })).toBe(
      '已启用 · 单日最多 25 积分',
    )
    expect(summaryText({ name: '每日签到', basePoints: 5, cycleDays: 7, cycleBonus: 20, enabled: 0 })).toBe(
      '已停用 · 单日最多 25 积分',
    )
  })
})

describe('todayCountText', () => {
  it('没有规则返回空串', () => {
    expect(todayCountText(null)).toBe('')
  })

  it('有规则返回人数', () => {
    expect(
      todayCountText({ name: '每日签到', basePoints: 5, cycleDays: 7, cycleBonus: 20, todayCount: 3 }),
    ).toBe('今日已签 3 人')
    expect(
      todayCountText({ name: '每日签到', basePoints: 5, cycleDays: 7, cycleBonus: 20 }),
    ).toBe('今日已签 0 人')
  })
})
