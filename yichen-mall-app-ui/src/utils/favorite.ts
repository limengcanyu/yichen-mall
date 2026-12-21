/**
 * 收藏与浏览足迹（M24）纯函数：按天分组、文案、下架判定。
 *
 * 服务端只给时间戳与 onSale，分组与提示一律在前端算，便于单测与后续复用（足迹 / 收藏共用一套）。
 */

export type FavoriteTimeKey = 'favoritedAt' | 'viewedAt'

export interface MemberProductItem {
  spuId: number
  name?: string
  subTitle?: string
  mainImage?: string | null
  price?: number | string | null
  soldCount?: number | null
  status?: number
  onSale?: boolean
  favoritedAt?: string
  viewedAt?: string
  viewCount?: number
}

export interface DayGroup<T> {
  label: string
  key: string
  items: T[]
}

/** 与后端 FootprintService.MAX_FOOTPRINTS 对齐，仅用于文案提示。 */
export const FOOTPRINT_LIMIT = 200

function pad(n: number): string {
  return String(n).padStart(2, '0')
}

/** 本地日期键：`2026-12-21`，用于分组与同日判定。 */
export function dayKey(value: string | Date | null | undefined): string {
  const date = value instanceof Date ? value : value ? new Date(value) : null
  if (!date || Number.isNaN(date.getTime())) return ''
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

/** 分组标题：今天 / 昨天 / 12月18日 / 2025年12月18日（跨年带年份）。 */
export function dayLabel(value: string | Date | null | undefined, now: Date = new Date()): string {
  const date = value instanceof Date ? value : value ? new Date(value) : null
  if (!date || Number.isNaN(date.getTime())) return '更早'
  const today = dayKey(now)
  const yesterday = new Date(now.getTime() - 24 * 60 * 60 * 1000)
  const key = dayKey(date)
  if (key === today) return '今天'
  if (key === dayKey(yesterday)) return '昨天'
  if (date.getFullYear() === now.getFullYear()) return `${date.getMonth() + 1}月${date.getDate()}日`
  return `${date.getFullYear()}年${date.getMonth() + 1}月${date.getDate()}日`
}

/**
 * 按天分组，保持入参顺序（服务端已倒序）；时间缺失的归到最后一组「更早」，不丢数据。
 */
export function groupByDay<T extends Record<string, any>>(
  items: T[],
  timeKey: FavoriteTimeKey,
  now: Date = new Date(),
): DayGroup<T>[] {
  const groups: DayGroup<T>[] = []
  const index = new Map<string, DayGroup<T>>()
  for (const item of items || []) {
    const value = item?.[timeKey]
    const key = dayKey(value) || 'unknown'
    let group = index.get(key)
    if (!group) {
      group = { label: dayLabel(value, now), key, items: [] }
      index.set(key, group)
      groups.push(group)
    }
    group.items.push(item)
  }
  return groups
}

/** 收藏按钮 toast 文案。 */
export function favoriteToast(favorited: boolean): string {
  return favorited ? '已收藏，可在「我的 · 我的收藏」查看' : '已取消收藏'
}

/** 收藏按钮文字。 */
export function favoriteButtonText(favorited: boolean): string {
  return favorited ? '已收藏' : '收藏'
}

/** 足迹条数文案（我的页入口、列表头部）。 */
export function footprintCountText(count: number | null | undefined): string {
  const n = Math.max(0, Math.floor(Number(count) || 0))
  return n > 0 ? `最近浏览 ${n} 件` : '还没有浏览记录'
}

/** 同一商品重复浏览的次数文案；只浏览过一次不显示，避免列表噪音。 */
export function viewCountText(count: number | null | undefined): string {
  const n = Math.max(0, Math.floor(Number(count) || 0))
  return n > 1 ? `看过 ${n} 次` : ''
}

/** 列表空态文案。 */
export function emptyText(kind: 'favorites' | 'footprints'): string {
  return kind === 'favorites' ? '还没有收藏，看到喜欢的点个心' : '还没有浏览记录，去逛逛吧'
}

/** 未登录时的引导文案：收藏/足迹都只服务会员。 */
export function loginRequiredText(kind: 'favorites' | 'footprints'): string {
  return kind === 'favorites' ? '登录后即可收藏喜欢的商品' : '登录后自动记录你看过的商品'
}

/** 下架角标文字；在售返回空串。 */
export function offShelfText(item: Pick<MemberProductItem, 'onSale'> | null | undefined): string {
  return item && item.onSale === false ? '已下架' : ''
}

/** 下架商品不可再进详情（详情接口会 404，前端直接拦掉）。 */
export function canOpenDetail(item: Pick<MemberProductItem, 'onSale'> | null | undefined): boolean {
  return !!item && item.onSale !== false
}
