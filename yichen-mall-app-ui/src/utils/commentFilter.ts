/** 商品详情评价区的筛选胶囊：口径与后端 `filter` 参数一一对应。 */

export type CommentFilter = 'all' | 'image' | 'positive' | 'negative'

export const COMMENT_FILTER_TABS: { key: CommentFilter; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'image', label: '有图' },
  { key: 'positive', label: '好评' },
  { key: 'negative', label: '差评' },
]

/** 只认四个合法值（忽略大小写与空白），其它回落 all，与后端同一口径。 */
export function normalizeCommentFilter(value: unknown): CommentFilter {
  const key = String(value ?? '')
    .trim()
    .toLowerCase()
  return (COMMENT_FILTER_TABS.some(t => t.key === key) ? key : 'all') as CommentFilter
}

/** 各胶囊角标：好评 = 4~5 星、差评 = 1~2 星，全部与有图直取汇总。 */
export function filterCounts(summary?: {
  total?: number
  withImage?: number
  distribution?: Record<string, number> | null
}): Record<CommentFilter, number> {
  const dist = summary?.distribution || {}
  const star = (n: number) => Number(dist[`star${n}`] ?? 0) || 0
  return {
    all: Number(summary?.total ?? 0) || 0,
    image: Number(summary?.withImage ?? 0) || 0,
    positive: star(5) + star(4),
    negative: star(1) + star(2),
  }
}

/** 角标：0 不显示，避免每颗胶囊都挂个「0」。 */
export function countBadge(count: unknown): string {
  const n = Number(count)
  return Number.isFinite(n) && n > 0 ? String(n) : ''
}

/** 空态文案：区分「这商品还没人评价」和「当前筛选没有命中」。 */
export function emptyCommentHint(filter: CommentFilter): string {
  switch (filter) {
    case 'image':
      return '还没有带图的评价'
    case 'positive':
      return '还没有好评'
    case 'negative':
      return '还没有差评'
    default:
      return '还没有评价，买过的朋友快来抢沙发'
  }
}
