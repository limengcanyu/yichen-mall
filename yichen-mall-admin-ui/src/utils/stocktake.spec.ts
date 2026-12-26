import { describe, expect, it } from 'vitest'
import {
  MAX_COUNTED_QTY,
  STOCKTAKE_SCOPE,
  STOCKTAKE_STATUS,
  canCancel,
  canConfirm,
  canEditCounts,
  canSubmit,
  diffOf,
  diffText,
  diffTone,
  flattenCategories,
  progressText,
  scopeHint,
  scopeText,
  statusTagType,
  statusText,
  submitBlockReason,
  summarizeItems,
  validateCountedQty,
} from './stocktake'

describe('stocktake 状态与范围', () => {
  it('四种状态文案与 tag 类型', () => {
    expect(statusText(1)).toBe('盘点中')
    expect(statusText(2)).toBe('待审核')
    expect(statusText(3)).toBe('已完成')
    expect(statusText(4)).toBe('已取消')
    expect(statusTagType(1)).toBe('warning')
    expect(statusTagType(2)).toBe('primary')
    expect(statusTagType(3)).toBe('success')
    expect(statusTagType(4)).toBe('info')
    for (const meta of STOCKTAKE_STATUS) {
      expect(meta.label.length).toBeGreaterThan(0)
    }
  })

  it('未知状态回落「未知」，不抛错', () => {
    expect(statusText(9)).toBe('未知')
    expect(statusText(null)).toBe('未知')
    expect(statusTagType(undefined)).toBe('info')
  })

  it('三种范围文案与说明', () => {
    expect(scopeText(1)).toBe('全量')
    expect(scopeText(2)).toBe('按分类')
    expect(scopeText(3)).toBe('手工选')
    expect(scopeText(99)).toBe('未知')
    expect(scopeHint(2)).toContain('子分类')
    expect(STOCKTAKE_SCOPE).toHaveLength(3)
  })

  it('状态决定可做的动作', () => {
    expect(canEditCounts(1)).toBe(true)
    expect(canEditCounts(2)).toBe(false)
    expect(canSubmit(1)).toBe(true)
    expect(canSubmit(3)).toBe(false)
    expect(canConfirm(2)).toBe(true)
    expect(canConfirm(1)).toBe(false)
    expect(canCancel(1)).toBe(true)
    expect(canCancel(2)).toBe(true)
    expect(canCancel(3)).toBe(false)
    expect(canCancel(4)).toBe(false)
  })
})

describe('stocktake 差异', () => {
  it('未盘不算 0，差异返回 null', () => {
    expect(diffOf(120, null)).toBeNull()
    expect(diffOf(120, undefined)).toBeNull()
    expect(diffTone(null)).toBe('none')
    expect(diffText(null)).toBe('—')
  })

  it('盘盈带 + 号，盘亏带 - 号，持平 0', () => {
    expect(diffOf(120, 117)).toBe(-3)
    expect(diffOf(80, 82)).toBe(2)
    expect(diffOf(10, 10)).toBe(0)
    expect(diffTone(-3)).toBe('loss')
    expect(diffTone(2)).toBe('gain')
    expect(diffTone(0)).toBe('even')
    expect(diffText(2)).toBe('+2')
    expect(diffText(-3)).toBe('-3')
    expect(diffText(0)).toBe('0')
  })
})

describe('stocktake 汇总与进度', () => {
  const items = [
    { bookQty: 120, countedQty: 117 },
    { bookQty: 80, countedQty: 82 },
    { bookQty: 5, countedQty: 5 },
    { bookQty: 6, countedQty: null },
  ]

  it('未盘行不进差异统计', () => {
    const p = summarizeItems(items)
    expect(p.countedCount).toBe(3)
    expect(p.missingCount).toBe(1)
    expect(p.diffCount).toBe(2)
    expect(p.gainQty).toBe(2)
    expect(p.lossQty).toBe(3)
  })

  it('全空明细不报差异', () => {
    const p = summarizeItems([{ bookQty: 3, countedQty: null }])
    expect(p.countedCount).toBe(0)
    expect(p.diffCount).toBe(0)
    expect(p.gainQty).toBe(0)
    expect(p.lossQty).toBe(0)
  })

  it('进度文案不越界', () => {
    expect(progressText(20, 12)).toBe('12/20 行')
    expect(progressText(3, 5)).toBe('3/3 行')
    expect(progressText(0, 0)).toBe('0/0 行')
  })

  it('有未填行就拦住提交，文案与后端一致', () => {
    expect(submitBlockReason(items)).toBe('还有 1 行没有实盘，请填完再提交')
    expect(submitBlockReason([])).toBe('这张盘点单没有明细行')
    expect(submitBlockReason([{ bookQty: 1, countedQty: 1 }])).toBeNull()
  })
})

describe('stocktake 实盘输入校验', () => {
  it('空值与非法值各有文案', () => {
    expect(validateCountedQty('')).toBe('请填写实盘件数')
    expect(validateCountedQty(null)).toBe('请填写实盘件数')
    expect(validateCountedQty('abc')).toBe('实盘件数必须是数字')
    expect(validateCountedQty(1.5)).toBe('实盘件数必须是整数')
    expect(validateCountedQty(-1)).toBe('实盘件数不能为负数')
    expect(validateCountedQty(MAX_COUNTED_QTY + 1)).toBe('实盘件数过大')
  })

  it('合法值通过（含 0）', () => {
    expect(validateCountedQty(0)).toBeNull()
    expect(validateCountedQty('12')).toBeNull()
    expect(validateCountedQty(MAX_COUNTED_QTY)).toBeNull()
  })
})

describe('flattenCategories', () => {
  it('先序拍平，父在前，子级加全角缩进', () => {
    const options = flattenCategories([
      {
        id: 1,
        name: '手机',
        children: [
          { id: 11, name: '5G 手机' },
          { id: 12, name: '老人机' },
        ],
      },
      { id: 2, name: '配件' },
    ])
    expect(options.map(o => o.id)).toEqual([1, 11, 12, 2])
    expect(options[1].name).toBe('　5G 手机')
    expect(options[1].depth).toBe(1)
    expect(options[3].depth).toBe(0)
  })

  it('空树返回空数组', () => {
    expect(flattenCategories()).toEqual([])
  })
})
