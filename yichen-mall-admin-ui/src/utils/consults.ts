import type { AdminConsultQuery, AdminConsultSummary } from '../api'

/**
 * 商品咨询台账的展示口径（M94）。
 *
 * 纯函数：后端只给事实（状态码、手机号后 4 位、时长字符串），
 * 「状态叫什么颜色」「会员怎么拼」「空值怎么显示」都在这里定，页面与单测共用一套。
 */

/** 0 待回复 / 1 已回复 / 2 已关闭——与后端 `Consult` 的状态码一致。 */
export const STATUS_OPTIONS: { value: number; label: string }[] = [
  { value: 0, label: '待回复' },
  { value: 1, label: '已回复' },
  { value: 2, label: '已关闭' },
]

export function statusLabel(status: number | null | undefined): string {
  return STATUS_OPTIONS.find(item => item.value === status)?.label ?? '未知'
}

/** 待回复用 warning（要人干活）、已回复 success、已关闭 info。 */
export function statusTagType(status: number | null | undefined): 'warning' | 'success' | 'info' {
  if (status === 1) return 'success'
  if (status === 2) return 'info'
  return 'warning'
}

/**
 * 会员展示：昵称 + 手机号后 4 位。
 *
 * 昵称可能重复（`139****1111` 这种脱敏号也可能撞），后 4 位是客服区分人的最后一道，
 * 没有就只显示昵称，不显示 `null`。
 */
export function memberText(row: {
  memberId?: number | null
  memberName?: string | null
  memberPhoneTail?: string | null
}): string {
  const name = row.memberName?.trim()
  const tail = row.memberPhoneTail?.trim()
  if (name && tail) return `${name}（···${tail}）`
  if (name) return name
  if (tail) return `···${tail}`
  return row.memberId ? `会员 #${row.memberId}` : '—'
}

/** 回复率：后端给的是字符串（已带一位小数），空值兜 `0.0`，不显示 `null%`。 */
export function rateText(rate: string | null | undefined): string {
  const text = rate?.trim()
  return text ? `${text}%` : '0.0%'
}

/** 平均回复时长：null 表示窗口内没有已回复的，显示破折号而不是 `0.0 小时`。 */
export function hoursText(hours: string | null | undefined): string {
  const text = hours?.trim()
  return text ? `${text} 小时` : '—'
}

/** 区间名：只认 1 / 7 / 30 / 90（后端同口径，非法回落默认）。 */
export function daysText(days: number | null | undefined): string {
  switch (days) {
    case 1:
      return '近 1 天'
    case 7:
      return '近 7 天'
    case 30:
      return '近 30 天'
    case 90:
      return '近 90 天'
    default:
      return `近 ${days ?? 0} 天`
  }
}

/** 关键词与状态归一：空串不发、trim、不传 undefined 让 axios 拼出 `status=`。 */
export function queryOf(
  filters: { status?: number | null; spuId?: number | null; keyword?: string },
  days: number,
  pageNo: number,
  pageSize: number,
): AdminConsultQuery {
  const keyword = filters.keyword?.trim()
  return {
    status: filters.status ?? null,
    spuId: filters.spuId ?? null,
    keyword: keyword || undefined,
    days,
    pageNo,
    pageSize,
  }
}

/** 概览一句口径：把四个数读成一句人话（页面 hint 与抽屉共用）。 */
export function summarize(
  summary: Pick<AdminConsultSummary, 'days' | 'total' | 'pending' | 'replied' | 'closed' | 'avgReplyHours'>,
): string {
  if (summary.total <= 0) {
    return `${daysText(summary.days)}没有咨询；买家在商品详情页提问后会出现在这里`
  }
  return `${daysText(summary.days)}共 ${summary.total} 条：待回复 ${summary.pending}、已回复 ${summary.replied}、`
    + `已关闭 ${summary.closed}，平均回复 ${hoursText(summary.avgReplyHours)}`
}

/**
 * 待回复优先排序只在页面本地做（后端固定按提问时间倒序，分页要可预期）。
 * 这里给一个「哪些行需要高亮」的判定，避免模板里写三段 status === 0。
 */
export function needsReply(row: { status?: number | null }): boolean {
  return row.status === 0
}
