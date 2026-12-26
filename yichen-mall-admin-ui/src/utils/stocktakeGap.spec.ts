import { describe, expect, it } from 'vitest'
import {
  asOfText,
  emptyLogText,
  equationState,
  equationText,
  gapOf,
  gapText,
  gapTone,
  isStocktakeBucket,
  lockedHint,
  signedQty,
  sortedBuckets,
  sumBucketQty,
  truncatedText,
  type GapRowLike,
} from './stocktakeGap'

function row(overrides: Partial<GapRowLike> = {}): GapRowLike {
  return { bookQty: 50, currentStock: 45, sumChange: -5, unexplainedQty: 0, ...overrides }
}

describe('gapOf / gapTone / gapText', () => {
  it('点差 = 当前 − 账面，正负 0 与 null', () => {
    expect(gapOf(50, 45)).toBe(-5)
    expect(gapOf(50, 60)).toBe(10)
    expect(gapOf(50, 50)).toBe(0)
    expect(gapOf(50, null)).toBeNull()
    expect(gapOf(50, undefined)).toBeNull()
  })

  it('色阶：正 gain / 负 loss / 0 even / null none', () => {
    expect(gapTone(3)).toBe('gain')
    expect(gapTone(-3)).toBe('loss')
    expect(gapTone(0)).toBe('even')
    expect(gapTone(null)).toBe('none')
  })

  it('文案：正数带 +，负数原样，null 破折号', () => {
    expect(gapText(3)).toBe('+3')
    expect(gapText(-3)).toBe('-3')
    expect(gapText(0)).toBe('0')
    expect(gapText(null)).toBe('—')
    expect(gapText(undefined)).toBe('—')
  })
})

describe('signedQty / sumBucketQty', () => {
  it('有符号件数', () => {
    expect(signedQty(5)).toBe('+5')
    expect(signedQty(-5)).toBe('-5')
    expect(signedQty(0)).toBe('0')
    expect(signedQty(null)).toBe('0')
  })

  it('分桶合计按 qty 求和，null 当 0', () => {
    expect(
      sumBucketQty([
        { type: 2, label: '支付扣减', lineCount: 3, qty: -5 },
        { type: 8, label: '采购入库', lineCount: 1, qty: 2 },
        { type: 9, label: '盘点调整', lineCount: 1, qty: null as unknown as number },
      ]),
    ).toBe(-3)
    expect(sumBucketQty([])).toBe(0)
  })
})

describe('sortedBuckets / isStocktakeBucket', () => {
  it('件数升序、同量按类型升序', () => {
    const sorted = sortedBuckets([
      { type: 8, label: '采购入库', lineCount: 1, qty: 5 },
      { type: 9, label: '盘点调整', lineCount: 1, qty: -2 },
      { type: 2, label: '支付扣减', lineCount: 2, qty: -8 },
      { type: 3, label: '取消回补', lineCount: 1, qty: -2 },
    ])
    expect(sorted.map(bucket => bucket.type)).toEqual([2, 3, 9, 8])
  })

  it('只认 type=9 是本次盘点', () => {
    expect(isStocktakeBucket(9)).toBe(true)
    expect(isStocktakeBucket(4)).toBe(false)
  })
})

describe('equationState / equationText', () => {
  it('对平 / 有差额 / 无法核对三态', () => {
    expect(equationState(row())).toBe('balanced')
    expect(equationState(row({ unexplainedQty: -5 }))).toBe('missing')
    expect(equationState(row({ currentStock: null, unexplainedQty: null }))).toBe('unknown')
    expect(equationState(row({ unexplainedQty: null }))).toBe('unknown')
  })

  it('结论句：对平、差额、已删除三种人话', () => {
    expect(equationText(row())).toBe('账面 50 -5 期间变动 = 当前 45，已对平')
    expect(equationText(row({ unexplainedQty: -2 }))).toBe(
      '账面 50 -5 期间变动 ≠ 当前 45：差额 -2 件无法由流水解释',
    )
    expect(equationText(row({ currentStock: null, unexplainedQty: null }))).toBe(
      '商品已删除，无法核对当前库存',
    )
  })
})

describe('lockedHint / 空态与截断文案', () => {
  it('锁定有量才提示', () => {
    expect(lockedHint(0)).toBe('')
    expect(lockedHint(null)).toBe('')
    expect(lockedHint(-3)).toContain('-3 件锁定变动')
  })

  it('空态与截断', () => {
    expect(emptyLogText()).toBe('建单后该 SKU 没有库存变动')
    expect(truncatedText(200)).toBe('只展示最近 200 条流水，更早的未列出')
  })

  it('查询时刻取到分钟', () => {
    expect(asOfText('2026-12-26T15:46:49.87')).toBe('截至 2026-12-26 15:46')
    expect(asOfText(null)).toBe('')
  })
})
