import { describe, expect, it } from 'vitest'
import {
  defaultReasonCode,
  fallbackReasonChoices,
  keepReasonCode,
  reasonChoices,
  reasonOptionsFor,
  reasonPayload,
  reasonRequiredNotice,
  reasonScopeOf,
  selectedReason,
  type RefundReasonOption,
} from './refundReason'

const dict: RefundReasonOption[] = [
  { code: 'OTHER', name: '其他原因', typeScope: 7, sortNo: 999, enabled: 1 },
  { code: 'QUALITY_ISSUE', name: '质量问题（破损 / 瑕疵）', typeScope: 6, sortNo: 50, enabled: 1 },
  { code: 'OUT_OF_STOCK', name: '缺货 / 迟迟未发货', typeScope: 1, sortNo: 40, enabled: 1 },
  { code: 'SIZE_NOT_FIT', name: '尺寸 / 规格不合适', typeScope: 6, sortNo: 80, enabled: 0 },
]

describe('reasonScopeOf', () => {
  it('售后类型映射适用范围位，其他值当仅退款', () => {
    expect(reasonScopeOf(1)).toBe(1)
    expect(reasonScopeOf(2)).toBe(2)
    expect(reasonScopeOf(3)).toBe(4)
    expect(reasonScopeOf(undefined)).toBe(1)
    expect(reasonScopeOf(99)).toBe(1)
  })
})

describe('reasonOptionsFor', () => {
  it('按类型位过滤并只留启用项，按 sortNo 升序', () => {
    expect(reasonOptionsFor(dict, 1).map(o => o.code)).toEqual(['OUT_OF_STOCK', 'OTHER'])
    expect(reasonOptionsFor(dict, 3).map(o => o.code)).toEqual(['QUALITY_ISSUE', 'OTHER'])
  })

  it('停用项、非法入参都不抛错', () => {
    expect(reasonOptionsFor(dict, 2).map(o => o.code)).toEqual(['QUALITY_ISSUE', 'OTHER'])
    expect(reasonOptionsFor(null, 1)).toEqual([])
    expect(reasonOptionsFor(undefined, 3)).toEqual([])
  })

  it('公开接口不返回 enabled 字段时按启用处理', () => {
    const partial = [
      { code: 'A_CODE', name: 'A', typeScope: 7, sortNo: 10 },
      { code: 'B_CODE', name: 'B', typeScope: 7, sortNo: 20 },
    ] as RefundReasonOption[]
    expect(reasonOptionsFor(partial, 2).map(o => o.code)).toEqual(['A_CODE', 'B_CODE'])
  })

  it('sortNo 相同时按 code 兜底，顺序稳定', () => {
    const same: RefundReasonOption[] = [
      { code: 'B_CODE', name: 'B', typeScope: 7, sortNo: 10, enabled: 1 },
      { code: 'A_CODE', name: 'A', typeScope: 7, sortNo: 10, enabled: 1 },
    ]
    expect(reasonOptionsFor(same, 1).map(o => o.code)).toEqual(['A_CODE', 'B_CODE'])
  })
})

describe('reasonChoices / 兜底', () => {
  it('字典为空时退回本地话术，code 为空', () => {
    const fallback = reasonChoices([], 1)
    expect(fallback.length).toBeGreaterThan(0)
    expect(fallback.every(c => c.code === '')).toBe(true)
    expect(fallback.map(c => c.name)).toContain('缺货 / 迟迟未发货')
  })

  it('换货兜底去掉未发货话术，且字典可用时优先字典', () => {
    expect(fallbackReasonChoices(3).map(c => c.name)).not.toContain('缺货 / 迟迟未发货')
    expect(reasonChoices(dict, 3).map(c => c.code)).toEqual(['QUALITY_ISSUE', 'OTHER'])
  })
})

describe('选中态与提交字段', () => {
  const choices = reasonOptionsFor(dict, 1)

  it('默认第一条，切换类型后不存在的选择回落到第一条', () => {
    expect(defaultReasonCode(choices)).toBe('OUT_OF_STOCK')
    expect(keepReasonCode('OUT_OF_STOCK', choices)).toBe('OUT_OF_STOCK')
    expect(keepReasonCode('QUALITY_ISSUE', choices)).toBe('OUT_OF_STOCK')
    expect(defaultReasonCode([])).toBe('')
  })

  it('字典项提交 reasonCode，兜底项提交 reason 文本', () => {
    expect(reasonPayload(choices, 'OTHER')).toEqual({ reasonCode: 'OTHER' })
    expect(reasonPayload(choices, '不存在的编码')).toEqual({ reasonCode: 'OUT_OF_STOCK' })
    expect(reasonPayload([{ code: '', name: '商品有瑕疵' }], '')).toEqual({ reason: '商品有瑕疵' })
    expect(reasonPayload([], '')).toBeNull()
    expect(selectedReason(choices, '')).toEqual(choices[0])
  })

  it('缺原因的提示按类型区分', () => {
    expect(reasonRequiredNotice(1)).toBe('请选择退款原因')
    expect(reasonRequiredNotice(2)).toBe('请选择退货原因')
    expect(reasonRequiredNotice(3)).toBe('请选择换货原因')
    expect(reasonRequiredNotice(undefined)).toBe('请选择售后原因')
  })
})
