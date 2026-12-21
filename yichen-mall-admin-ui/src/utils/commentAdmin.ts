/** 评价运营页的纯展示逻辑：筛选参数拼装、筛选计数、汇总文案与星级分布。 */

export type CommentRepliedFilter = 'all' | 'yes' | 'no'

export interface CommentListQuery {
  pageNo: number
  pageSize: number
  /** -1 表示全部状态 */
  status: number
  keyword: string
  /** 0 表示全部评分，1~5 为具体星级 */
  score: number
  replied: CommentRepliedFilter
  withImage: boolean
  /** [开始日期, 结束日期]，yyyy-MM-dd，null 表示不限 */
  range: [string, string] | null
}

/** 默认查询：全部状态、全部评分、不限回复与日期。 */
export function emptyCommentQuery(): CommentListQuery {
  return {
    pageNo: 1,
    pageSize: 10,
    status: -1,
    keyword: '',
    score: 0,
    replied: 'all',
    withImage: false,
    range: null,
  }
}

/** 组装请求参数：空值一律不下发，避免后端把空串当条件。 */
export function buildCommentParams(query: CommentListQuery): Record<string, unknown> {
  const params: Record<string, unknown> = {
    pageNo: query.pageNo,
    pageSize: query.pageSize,
  }
  if (query.status === 1 || query.status === 2) params.status = query.status
  const keyword = (query.keyword || '').trim()
  if (keyword) params.keyword = keyword
  if (query.score >= 1 && query.score <= 5) params.score = query.score
  if (query.replied === 'yes') params.replied = true
  if (query.replied === 'no') params.replied = false
  if (query.withImage) params.withImage = true
  const [from, to] = query.range || []
  if (from) params.from = from
  if (to) params.to = to
  return params
}

/** 已启用的筛选条数（不含分页），用于「清除筛选」按钮的显隐与计数。 */
export function activeFilterCount(query: CommentListQuery): number {
  let count = 0
  if (query.status === 1 || query.status === 2) count += 1
  if ((query.keyword || '').trim()) count += 1
  if (query.score >= 1 && query.score <= 5) count += 1
  if (query.replied !== 'all') count += 1
  if (query.withImage) count += 1
  if (query.range && query.range.length === 2 && query.range[0] && query.range[1]) count += 1
  return count
}

/** 均分展示：没有显示中评价时显示「—」，其余保留 1 位。 */
export function formatAvgScore(value: unknown): string {
  const n = Number(value)
  return !Number.isFinite(n) || n <= 0 ? '—' : n.toFixed(1)
}

/** 百分比展示：保留 1 位，非法值按 0.0%。 */
export function formatPercent(value: unknown): string {
  const n = Number(value)
  return `${(Number.isFinite(n) ? n : 0).toFixed(1)}%`
}

/** 星级分布：5→1 星，宽度按显示中评价数归一，空数据也保留 0%。 */
export function starRows(
  dist: Record<string, number> | undefined | null,
  visible: unknown,
): { star: number; count: number; percent: string }[] {
  const total = Math.max(1, Number(visible) || 0)
  return [5, 4, 3, 2, 1].map(star => {
    const count = Number(dist?.[`star${star}`] ?? 0) || 0
    return {
      star,
      count,
      percent: `${Math.round((count / total) * 100)}%`,
    }
  })
}

/** 回复状态：reply 为空（null / 空串 / 纯空格）即待回复。 */
export function replyState(reply: unknown): 'pending' | 'replied' {
  return typeof reply === 'string' && reply.trim() ? 'replied' : 'pending'
}
