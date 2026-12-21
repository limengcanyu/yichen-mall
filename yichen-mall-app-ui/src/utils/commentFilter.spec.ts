import { describe, expect, it } from 'vitest'
import {
  COMMENT_FILTER_TABS,
  countBadge,
  emptyCommentHint,
  filterCounts,
  normalizeCommentFilter,
} from './commentFilter'

describe('normalizeCommentFilter', () => {
  it('四个合法值原样返回，忽略大小写与空白', () => {
    expect(normalizeCommentFilter('image')).toBe('image')
    expect(normalizeCommentFilter(' Positive ')).toBe('positive')
    expect(normalizeCommentFilter('NEGATIVE')).toBe('negative')
    expect(normalizeCommentFilter('all')).toBe('all')
  })

  it('非法值、空值回落 all', () => {
    expect(normalizeCommentFilter('bad')).toBe('all')
    expect(normalizeCommentFilter('')).toBe('all')
    expect(normalizeCommentFilter(null)).toBe('all')
    expect(normalizeCommentFilter(undefined)).toBe('all')
  })
})

describe('filterCounts', () => {
  it('好评聚合 4~5 星、差评聚合 1~2 星', () => {
    const counts = filterCounts({
      total: 12,
      withImage: 3,
      distribution: { star5: 6, star4: 3, star3: 1, star2: 1, star1: 1 },
    })
    expect(counts).toEqual({ all: 12, image: 3, positive: 9, negative: 2 })
  })

  it('缺字段按 0，null distribution 不报错', () => {
    expect(filterCounts({ total: 5, distribution: null })).toEqual({
      all: 5,
      image: 0,
      positive: 0,
      negative: 0,
    })
    expect(filterCounts()).toEqual({ all: 0, image: 0, positive: 0, negative: 0 })
  })
})

describe('countBadge', () => {
  it('正数显示，0 与非法值留空', () => {
    expect(countBadge(3)).toBe('3')
    expect(countBadge(0)).toBe('')
    expect(countBadge(-1)).toBe('')
    expect(countBadge('abc')).toBe('')
  })
})

describe('emptyCommentHint', () => {
  it('按筛选给不同文案', () => {
    expect(emptyCommentHint('all')).toContain('抢沙发')
    expect(emptyCommentHint('image')).toBe('还没有带图的评价')
    expect(emptyCommentHint('positive')).toBe('还没有好评')
    expect(emptyCommentHint('negative')).toBe('还没有差评')
  })
})

describe('COMMENT_FILTER_TABS', () => {
  it('顺序固定为 全部 / 有图 / 好评 / 差评', () => {
    expect(COMMENT_FILTER_TABS.map(t => t.key)).toEqual(['all', 'image', 'positive', 'negative'])
    expect(COMMENT_FILTER_TABS.map(t => t.label)).toEqual(['全部', '有图', '好评', '差评'])
  })
})
