import { describe, expect, it } from 'vitest'
import {
  formOfLevel,
  growthGapText,
  growthLabel,
  growthRangeText,
  levelFormErrors,
  levelOptions,
  levelPayload,
  levelProgress,
  levelTone,
  pointsText,
  rateLabel,
  type LevelForm,
  type MemberLevel,
} from './memberLevel'

const level = (patch: Partial<MemberLevel> = {}): MemberLevel => ({
  code: 'SILVER',
  name: '银卡会员',
  growthMin: 1000,
  pointRate: 1.2,
  sortNo: 20,
  enabled: 1,
  ...patch,
})

const form = (patch: Partial<LevelForm> = {}): LevelForm => ({
  code: 'GOLD',
  name: '金卡会员',
  growthMin: 5000,
  pointRate: 1.5,
  sortNo: 30,
  enabled: true,
  ...patch,
})

describe('memberLevel 文案', () => {
  it('倍率去掉无意义尾零', () => {
    expect(rateLabel(1)).toBe('1 倍')
    expect(rateLabel('1.20')).toBe('1.2 倍')
    expect(rateLabel(null)).toBe('—')
  })

  it('成长值门槛 0 表示注册即得', () => {
    expect(growthLabel(0)).toBe('注册即得')
    expect(growthLabel(1000)).toBe('1000 成长值')
  })

  it('区间文案右开，最后一档写以上', () => {
    expect(growthRangeText(0, 1000)).toBe('0 ~ 999 成长值')
    expect(growthRangeText(1000, 5000)).toBe('1000 ~ 4999 成长值')
    expect(growthRangeText(20000, null)).toBe('20000 成长值以上')
    expect(growthRangeText(0, null)).toBe('全部成长值')
  })

  it('徽章色调按档位区分，未知编码回落中性色', () => {
    expect(levelTone('GOLD')).toBe('warning')
    expect(levelTone('diamond')).toBe('danger')
    expect(levelTone('NORMAL')).toBeUndefined()
    expect(levelTone('SOMETHING')).toBe('info')
  })

  it('积分展示带冻结数', () => {
    expect(pointsText(5000, 0)).toBe('5000')
    expect(pointsText(5000, 1000)).toBe('5000（冻结 1000）')
    expect(pointsText(null, null)).toBe('0')
  })
})

describe('memberLevel 进度与提示', () => {
  it('进度按本档门槛到下一档门槛计算', () => {
    expect(levelProgress(3000, 1000, 5000)).toBe(50)
    expect(levelProgress(500, 1000, 5000)).toBe(0)
    expect(levelProgress(6000, 5000, null)).toBe(100)
  })

  it('升档提示只在还有下一档时出现', () => {
    expect(growthGapText(3000, 5000, '金卡会员')).toBe('再获得 2000 成长值升级「金卡会员」')
    expect(growthGapText(6000, null, null)).toBeNull()
    expect(growthGapText(5000, 5000, '金卡会员')).toBeNull()
  })

  it('只把启用中的等级做成下拉项，按门槛升序', () => {
    const options = levelOptions([
      level({ code: 'GOLD', name: '金卡会员', growthMin: 5000, pointRate: 1.5 }),
      level({ code: 'NORMAL', name: '普通会员', growthMin: 0, pointRate: 1 }),
      level({ code: 'OLD', name: '停用档', growthMin: 200, enabled: 0 }),
    ])
    expect(options.map(o => o.value)).toEqual(['NORMAL', 'GOLD'])
    expect(options[0].label).toBe('普通会员（1 倍）')
  })
})

describe('memberLevel 表单', () => {
  it('合法表单没有错误', () => {
    expect(levelFormErrors(form(), [level({ growthMin: 1000 })])).toEqual([])
  })

  it('编码格式与重复都报错', () => {
    expect(levelFormErrors(form({ code: 'gold 1' }))).toContain(
      '等级编码只能包含大写字母、数字与下划线，最多 32 位',
    )
    expect(levelFormErrors(form({ code: 'silver' }), [level()])).toContain('等级编码已存在：SILVER')
  })

  it('门槛重复占用报错，编辑自己不算重复', () => {
    expect(levelFormErrors(form({ growthMin: 1000 }), [level({ growthMin: 1000 })])).toContain(
      '成长值门槛 1000 已被其它等级占用',
    )
    const self = level({ code: 'GOLD', growthMin: 5000 })
    expect(levelFormErrors(form({ growthMin: 5000 }), [self])).toEqual([])
  })

  it('倍率越界与负门槛报错', () => {
    expect(levelFormErrors(form({ pointRate: 0 }))).toContain('积分倍率需大于 0 且不超过 10')
    expect(levelFormErrors(form({ pointRate: 12 }))).toContain('积分倍率需大于 0 且不超过 10')
    expect(levelFormErrors(form({ growthMin: -1 }))).toContain('成长值门槛不能为负数')
  })

  it('提交体统一大写并归一数值', () => {
    expect(levelPayload(form({ code: ' gold ', pointRate: 1 }))).toEqual({
      code: 'GOLD',
      name: '金卡会员',
      growthMin: 5000,
      pointRate: 1,
      sortNo: 30,
    })
  })

  it('编辑回填带默认值', () => {
    const filled = formOfLevel(level({ sortNo: undefined, enabled: undefined }))
    expect(filled.sortNo).toBe(0)
    expect(filled.enabled).toBe(true)
  })
})
