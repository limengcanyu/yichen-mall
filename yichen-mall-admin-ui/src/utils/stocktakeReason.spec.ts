import { describe, expect, it } from 'vitest'
import {
  DIRECTION_BOTH,
  DIRECTION_GAIN,
  DIRECTION_LOSS,
  DEFAULT_SORT_NO,
  assignConflictOf,
  canAssignReason,
  directionLabelOf,
  directionOfDiff,
  normalizeReasonCode,
  reasonNameOf,
  reasonOptionsOf,
  sortNoOrDefault,
  summaryBarPct,
  summaryEmptyText,
  summaryRows,
  validateReasonCode,
  validateReasonName,
  type ReasonLike,
} from './stocktakeReason'

const dict: ReasonLike[] = [
  { code: 'LOST', name: '丢失/短少', direction: DIRECTION_LOSS, enabled: 1 },
  { code: 'DAMAGED', name: '破损报废', direction: DIRECTION_LOSS, enabled: 1 },
  { code: 'RETURN_MISS', name: '退货未入账', direction: DIRECTION_GAIN, enabled: 1 },
  { code: 'COUNT_ERROR', name: '盘错更正', direction: DIRECTION_BOTH, enabled: 1 },
  { code: 'OLD_LOSS', name: '停用的盘亏项', direction: DIRECTION_LOSS, enabled: 0 },
]

describe('directionLabelOf', () => {
  it('三档文案与后端一致，未知值回落通用', () => {
    expect(directionLabelOf(1)).toBe('盘盈')
    expect(directionLabelOf(2)).toBe('盘亏')
    expect(directionLabelOf(3)).toBe('通用')
    expect(directionLabelOf(9)).toBe('通用')
    expect(directionLabelOf(null)).toBe('通用')
  })
})

describe('directionOfDiff', () => {
  it('盘盈给 1、盘亏给 2，零差异与未盘给 null', () => {
    expect(directionOfDiff(5)).toBe(DIRECTION_GAIN)
    expect(directionOfDiff(-3)).toBe(DIRECTION_LOSS)
    expect(directionOfDiff(0)).toBeNull()
    expect(directionOfDiff(null)).toBeNull()
  })
})

describe('reasonOptionsOf', () => {
  it('盘亏只出盘亏项 + 通用项，停用项不出现', () => {
    const codes = reasonOptionsOf(dict, -5).map(item => item.code)
    expect(codes).toEqual(['LOST', 'DAMAGED', 'COUNT_ERROR'])
  })

  it('盘盈只出盘盈项 + 通用项', () => {
    const codes = reasonOptionsOf(dict, 8).map(item => item.code)
    expect(codes).toEqual(['RETURN_MISS', 'COUNT_ERROR'])
  })

  it('零差异与未盘行没有任何可选项', () => {
    expect(reasonOptionsOf(dict, 0)).toEqual([])
    expect(reasonOptionsOf(dict, null)).toEqual([])
  })
})

describe('reasonNameOf', () => {
  it('命中返回字典当前名，未命中回落编码，空值给短横线', () => {
    expect(reasonNameOf('LOST', dict)).toBe('丢失/短少')
    expect(reasonNameOf('GONE', dict)).toBe('GONE')
    expect(reasonNameOf('', dict)).toBe('—')
    expect(reasonNameOf(null, dict)).toBe('—')
  })
})

describe('canAssignReason', () => {
  it('已盘且有差异才可归因', () => {
    expect(canAssignReason({ bookQty: 10, countedQty: 8 })).toBe(true)
    expect(canAssignReason({ bookQty: 10, countedQty: 10 })).toBe(false)
    expect(canAssignReason({ bookQty: 10, countedQty: null })).toBe(false)
  })
})

describe('assignConflictOf', () => {
  it('方向匹配不冲突，改了数导致方向反转要提示', () => {
    expect(assignConflictOf('LOST', -3, dict)).toBeNull()
    expect(assignConflictOf('', -3, dict)).toBeNull()
    expect(assignConflictOf('LOST', 3, dict)).toBe('这个原因不适用于盘盈，请重新选择')
    expect(assignConflictOf('RETURN_MISS', -3, dict)).toBe('这个原因不适用于盘亏，请重新选择')
  })
})

describe('summaryRows', () => {
  it('原因行按原顺序，未归因恒补最后一行并算占比', () => {
    const rows = summaryRows({
      rows: [
        { reasonCode: 'LOST', reasonName: '丢失/短少', lines: 1, qty: 5 },
        { reasonCode: 'DAMAGED', reasonName: '破损报废', lines: 1, qty: 3 },
      ],
      unclassified: { lines: 2, qty: 2 },
    })
    expect(rows.map(row => row.key)).toEqual(['LOST', 'DAMAGED', '__unclassified__'])
    expect(rows[0].pct).toBe(100)
    expect(rows[2]).toMatchObject({ name: '未归因', unclassified: true, pct: 40 })
  })

  it('未归因为 0 时不补空行，空视图返回空数组', () => {
    const rows = summaryRows({
      rows: [{ reasonCode: 'LOST', reasonName: '丢失/短少', lines: 1, qty: 5 }],
      unclassified: { lines: 0, qty: 0 },
    })
    expect(rows).toHaveLength(1)
    expect(summaryRows(null)).toEqual([])
  })
})

describe('summaryBarPct', () => {
  it('全零给 0，非零至少 1 个百分点，上限 100', () => {
    expect(summaryBarPct(0, 0)).toBe(0)
    expect(summaryBarPct(3, 0)).toBe(0)
    expect(summaryBarPct(1, 500)).toBe(1)
    expect(summaryBarPct(5, 10)).toBe(50)
    expect(summaryBarPct(5, 5)).toBe(100)
  })
})

describe('summaryEmptyText', () => {
  it('空态文案固定', () => {
    expect(summaryEmptyText()).toBe('这个区间还没有归因记录')
  })
})

describe('validateReasonCode', () => {
  it('小写合法、空/过短/非法字符/超长都拒', () => {
    expect(normalizeReasonCode('  lost ')).toBe('LOST')
    expect(validateReasonCode('lost')).toBeNull()
    expect(validateReasonCode('PICK_ERROR_2')).toBeNull()
    expect(validateReasonCode('')).toBe('请填写原因编码')
    expect(validateReasonCode('A')).toBe('编码需 2~32 位：大写字母开头，只能含 A-Z / 0-9 / _')
    expect(validateReasonCode('1LOST')).toBe('编码需 2~32 位：大写字母开头，只能含 A-Z / 0-9 / _')
    expect(validateReasonCode('LOST-1')).toBe('编码需 2~32 位：大写字母开头，只能含 A-Z / 0-9 / _')
    expect(validateReasonCode('A'.repeat(33))).toBe(
      '编码需 2~32 位：大写字母开头，只能含 A-Z / 0-9 / _',
    )
  })
})

describe('validateReasonName', () => {
  it('2~16 字，超界给对应文案', () => {
    expect(validateReasonName('丢失')).toBeNull()
    expect(validateReasonName('丢')).toBe('名称至少 2 个字')
    expect(validateReasonName('丢'.repeat(17))).toBe('名称最多 16 个字')
  })
})

describe('sortNoOrDefault', () => {
  it('合法整数原样返回，越界与非数字回落 10', () => {
    expect(sortNoOrDefault(30)).toBe(30)
    expect(sortNoOrDefault(0)).toBe(0)
    expect(sortNoOrDefault(10000)).toBe(DEFAULT_SORT_NO)
    expect(sortNoOrDefault('abc')).toBe(DEFAULT_SORT_NO)
    expect(sortNoOrDefault(null)).toBe(DEFAULT_SORT_NO)
  })
})
