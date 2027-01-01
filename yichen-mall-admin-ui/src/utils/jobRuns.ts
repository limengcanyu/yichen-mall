import type { JobRunCard, JobRunRow } from '../api'

/**
 * 定时任务台账的展示口径（M88）。
 *
 * 全部是纯函数：后端只给事实（时间、状态码、计数），文案与「算不算未完成」都在这里定，
 * 页面不再各写一套。
 */

/** 后端时间串是应用本地时钟（无时区）：`2027-01-01T13:30:23` → `01-01 13:30:23`。 */
export function shortMoment(value: string | null | undefined): string {
  if (!value) return '—'
  const text = String(value).replace('T', ' ')
  return text.length >= 19 ? text.slice(5, 19) : text
}

/**
 * 上次执行没走完（应用在跑任务时崩溃）：开始时间比结束时间新，或结束时间为空。
 *
 * <p>这类记录不会写 `last_status = 1`（设计上不落「运行中」），只能靠两列时间比较识别。
 */
export function unfinished(
  card: Pick<JobRunCard, 'hasRun' | 'lastStartedAt' | 'lastFinishedAt'>,
): boolean {
  if (!card.hasRun || !card.lastStartedAt) return false
  if (!card.lastFinishedAt) return true
  return card.lastStartedAt > card.lastFinishedAt
}

/** 成功率：零次运行给 `—`，不显示 0%。 */
export function rateText(rate: number | null | undefined): string {
  return rate === null || rate === undefined ? '—' : `${rate}%`
}

/** 1 逐店铺 / 2 全局（未知值按逐店铺处理，不给页面抛错）。 */
export function scopeText(scope: number | null | undefined): '逐店铺' | '全局一次' {
  return scope === 2 ? '全局一次' : '逐店铺'
}

/** 1 定时 / 2 手动。 */
export function triggerText(triggerType: number | null | undefined): '定时' | '手动' {
  return triggerType === 2 ? '手动' : '定时'
}

/** 2 成功 / 3 失败。 */
export function statusText(status: number | null | undefined): '成功' | '失败' {
  return status === 3 ? '失败' : '成功'
}

/** 流水摘要：失败优先展示错误（带「失败: 」前缀），否则展示 detail。 */
export function messageText(row: Pick<JobRunRow, 'error' | 'detail'>): string {
  if (row.error) return `失败: ${row.error}`
  return row.detail || '—'
}
