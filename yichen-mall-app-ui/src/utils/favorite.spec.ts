import { describe, expect, it } from 'vitest'
import {
  canOpenDetail,
  dayKey,
  dayLabel,
  emptyText,
  favoriteButtonText,
  favoriteToast,
  footprintCountText,
  groupByDay,
  loginRequiredText,
  offShelfText,
  viewCountText,
} from './favorite'

const now = new Date('2026-12-21T10:00:00')

describe('dayKey', () => {
  it('本地日期键补零', () => {
    expect(dayKey('2026-12-01T09:05:00')).toBe('2026-12-01')
    expect(dayKey(new Date('2026-01-09T23:59:00'))).toBe('2026-01-09')
  })

  it('空值与非法值返回空串', () => {
    expect(dayKey(null)).toBe('')
    expect(dayKey(undefined)).toBe('')
    expect(dayKey('not-a-date')).toBe('')
  })
})

describe('dayLabel', () => {
  it('今天 / 昨天按自然日判定', () => {
    expect(dayLabel('2026-12-21T00:00:01', now)).toBe('今天')
    expect(dayLabel('2026-12-20T23:59:59', now)).toBe('昨天')
  })

  it('同年用月日，跨年带年份', () => {
    expect(dayLabel('2026-12-18T12:00:00', now)).toBe('12月18日')
    expect(dayLabel('2025-12-18T12:00:00', now)).toBe('2025年12月18日')
  })

  it('空值归到更早', () => {
    expect(dayLabel(null, now)).toBe('更早')
  })
})

describe('groupByDay', () => {
  it('按天分组并保持服务端倒序', () => {
    const groups = groupByDay(
      [
        { spuId: 1, viewedAt: '2026-12-21T09:00:00' },
        { spuId: 2, viewedAt: '2026-12-21T08:00:00' },
        { spuId: 3, viewedAt: '2026-12-20T20:00:00' },
        { spuId: 4, viewedAt: '2026-12-01T20:00:00' },
      ],
      'viewedAt',
      now,
    )
    expect(groups.map(g => g.label)).toEqual(['今天', '昨天', '12月1日'])
    expect(groups[0].items.map(i => i.spuId)).toEqual([1, 2])
    expect(groups[1].items[0].spuId).toBe(3)
  })

  it('时间缺失的归到「更早」且不丢数据', () => {
    const groups = groupByDay([{ spuId: 9 }], 'favoritedAt', now)
    expect(groups).toHaveLength(1)
    expect(groups[0].label).toBe('更早')
    expect(groups[0].items).toHaveLength(1)
  })

  it('空列表返回空数组', () => {
    expect(groupByDay([], 'favoritedAt', now)).toEqual([])
  })
})

describe('文案', () => {
  it('收藏 toast 与按钮文字', () => {
    expect(favoriteToast(true)).toContain('已收藏')
    expect(favoriteToast(false)).toBe('已取消收藏')
    expect(favoriteButtonText(true)).toBe('已收藏')
    expect(favoriteButtonText(false)).toBe('收藏')
  })

  it('足迹条数：0 显示引导，正数带件数', () => {
    expect(footprintCountText(0)).toBe('还没有浏览记录')
    expect(footprintCountText(null)).toBe('还没有浏览记录')
    expect(footprintCountText(12)).toBe('最近浏览 12 件')
  })

  it('重复浏览次数只有大于 1 才显示', () => {
    expect(viewCountText(1)).toBe('')
    expect(viewCountText(0)).toBe('')
    expect(viewCountText(3)).toBe('看过 3 次')
  })

  it('空态与未登录文案区分场景', () => {
    expect(emptyText('favorites')).toContain('还没有收藏')
    expect(emptyText('footprints')).toContain('还没有浏览记录')
    expect(loginRequiredText('favorites')).toContain('收藏')
    expect(loginRequiredText('footprints')).toContain('记录')
  })
})

describe('下架判定', () => {
  it('onSale=false 显示已下架且不可进详情', () => {
    expect(offShelfText({ onSale: false })).toBe('已下架')
    expect(canOpenDetail({ onSale: false })).toBe(false)
  })

  it('在售或字段缺失按可进处理', () => {
    expect(offShelfText({ onSale: true })).toBe('')
    expect(canOpenDetail({ onSale: true })).toBe(true)
    expect(canOpenDetail({})).toBe(true)
    expect(canOpenDetail(null)).toBe(false)
  })
})
