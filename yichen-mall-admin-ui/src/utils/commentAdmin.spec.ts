import { describe, expect, it } from 'vitest'
import {
  activeFilterCount,
  buildCommentParams,
  emptyCommentQuery,
  formatAvgScore,
  formatPercent,
  replyState,
  starRows,
  type CommentListQuery,
} from './commentAdmin'

describe('emptyCommentQuery', () => {
  it('默认全部状态、全部评分、不限回复与日期', () => {
    const q = emptyCommentQuery()
    expect(q).toMatchObject({ pageNo: 1, pageSize: 10, status: -1, score: 0, replied: 'all' })
    expect(q.withImage).toBe(false)
    expect(q.range).toBeNull()
    expect(activeFilterCount(q)).toBe(0)
  })
})

describe('buildCommentParams', () => {
  it('默认只下发分页', () => {
    expect(buildCommentParams(emptyCommentQuery())).toEqual({ pageNo: 1, pageSize: 10 })
  })

  it('全部状态与 0 分不下发', () => {
    const q: CommentListQuery = { ...emptyCommentQuery(), status: -1, score: 0 }
    const params = buildCommentParams(q)
    expect(params.status).toBeUndefined()
    expect(params.score).toBeUndefined()
  })

  it('逐项下发状态、评分、有图与日期', () => {
    const q: CommentListQuery = {
      ...emptyCommentQuery(),
      status: 2,
      score: 5,
      withImage: true,
      range: ['2026-12-01', '2026-12-21'],
    }
    expect(buildCommentParams(q)).toMatchObject({
      status: 2,
      score: 5,
      withImage: true,
      from: '2026-12-01',
      to: '2026-12-21',
    })
  })

  it('回复状态映射成布尔', () => {
    expect(buildCommentParams({ ...emptyCommentQuery(), replied: 'no' }).replied).toBe(false)
    expect(buildCommentParams({ ...emptyCommentQuery(), replied: 'yes' }).replied).toBe(true)
    expect(buildCommentParams({ ...emptyCommentQuery(), replied: 'all' }).replied).toBeUndefined()
  })

  it('关键词去空白，纯空格不下发', () => {
    expect(buildCommentParams({ ...emptyCommentQuery(), keyword: '  灰枣 ' }).keyword).toBe('灰枣')
    expect(buildCommentParams({ ...emptyCommentQuery(), keyword: '   ' }).keyword).toBeUndefined()
  })

  it('半截日期区间只下发已有的一端', () => {
    const params = buildCommentParams({ ...emptyCommentQuery(), range: ['2026-12-01', ''] })
    expect(params.from).toBe('2026-12-01')
    expect(params.to).toBeUndefined()
  })
})

describe('activeFilterCount', () => {
  it('统计除分页外的启用项', () => {
    const q: CommentListQuery = {
      ...emptyCommentQuery(),
      status: 1,
      keyword: '咖啡',
      score: 4,
      replied: 'no',
      withImage: true,
      range: ['2026-12-01', '2026-12-21'],
    }
    expect(activeFilterCount(q)).toBe(6)
  })

  it('空的日期区间不算启用', () => {
    expect(activeFilterCount({ ...emptyCommentQuery(), range: ['', ''] })).toBe(0)
  })
})

describe('formatAvgScore', () => {
  it('保留 1 位，0 与非法值显示 —', () => {
    expect(formatAvgScore(4.66)).toBe('4.7')
    expect(formatAvgScore('4.5')).toBe('4.5')
    expect(formatAvgScore(0)).toBe('—')
    expect(formatAvgScore(null)).toBe('—')
    expect(formatAvgScore('abc')).toBe('—')
  })
})

describe('formatPercent', () => {
  it('保留 1 位，非法值按 0.0%', () => {
    expect(formatPercent(90)).toBe('90.0%')
    expect(formatPercent(66.666)).toBe('66.7%')
    expect(formatPercent(undefined)).toBe('0.0%')
  })
})

describe('starRows', () => {
  it('固定 5→1 顺序并按显示中评价归一出宽度', () => {
    const rows = starRows({ star5: 6, star4: 3, star3: 1, star2: 0, star1: 0 }, 10)
    expect(rows.map(r => r.star)).toEqual([5, 4, 3, 2, 1])
    expect(rows[0]).toEqual({ star: 5, count: 6, percent: '60%' })
    expect(rows[4].percent).toBe('0%')
  })

  it('无数据时缺星补 0，且不出现 NaN', () => {
    expect(starRows(null, 0)).toEqual([
      { star: 5, count: 0, percent: '0%' },
      { star: 4, count: 0, percent: '0%' },
      { star: 3, count: 0, percent: '0%' },
      { star: 2, count: 0, percent: '0%' },
      { star: 1, count: 0, percent: '0%' },
    ])
  })
})

describe('replyState', () => {
  it('null / 空串 / 纯空格为待回复', () => {
    expect(replyState(null)).toBe('pending')
    expect(replyState('')).toBe('pending')
    expect(replyState('  ')).toBe('pending')
    expect(replyState('感谢支持')).toBe('replied')
  })
})
