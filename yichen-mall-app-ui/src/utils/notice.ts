import type { NoticeItem } from '../api'

/**
 * 买家消息页的展示口径（M93）。
 *
 * 纯函数：后端只给事实（分类码、事件码、业务单号、已读时间），
 * 「分类叫什么」「几小时前」「点了跳哪页」都在这里定，页面与单测共用一套。
 */

/** 1 交易 / 2 售后 / 3 会员——与后端 `NoticeTypes` 一致。 */
export function categoryLabel(category: number | null | undefined): string {
  if (category === 2) return '售后'
  if (category === 3) return '会员'
  return '交易'
}

/** 三个分类页签（0 = 全部，查询时不下发 category）。 */
export const NOTICE_TABS = [
  { label: '全部', value: 0 },
  { label: '交易', value: 1 },
  { label: '售后', value: 2 },
  { label: '会员', value: 3 },
] as const

/** 事件名未知码原样显示，便于排查新事件没配文案。 */
export function typeLabel(row: Pick<NoticeItem, 'type' | 'typeName'>): string {
  return row.typeName || row.type || '通知'
}

/**
 * 时间：24 小时内显示「x 小时前 / x 分钟前 / 刚刚」，更早显示 `MM-DD HH:mm`。
 * 后端时间串是应用本地时钟（无时区），按字符串解析即可。
 */
export function noticeTime(value: string | null | undefined, now: number = Date.now()): string {
  if (!value) return '—'
  const text = String(value).replace('T', ' ')
  const stamp = parseLocal(text)
  if (stamp === null) return text
  const diff = now - stamp
  if (diff < 60_000) return '刚刚'
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)} 分钟前`
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)} 小时前`
  return text.slice(5, 16)
}

function parseLocal(text: string): number | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})[ ](\d{2}):(\d{2})(?::(\d{2}))?/.exec(text)
  if (!match) return null
  return new Date(
    Number(match[1]),
    Number(match[2]) - 1,
    Number(match[3]),
    Number(match[4]),
    Number(match[5]),
    Number(match[6] ?? 0),
  ).getTime()
}

/**
 * 点开一条消息去哪：订单类进订单详情，售后类进售后列表（售后详情在列表弹层里），
 * 没有业务 id 就留在本页。
 */
export function noticeLink(row: Pick<NoticeItem, 'bizType' | 'bizId'>): string {
  if (row.bizType === 'order' && row.bizId) return `/order/${row.bizId}`
  if (row.bizType === 'refund' && row.bizId) return '/orders'
  return ''
}

/** 未读合计的兜底：后端给的三个分类数之和与 total 不一致时以 total 为准展示。 */
export function unreadText(counts: { total?: number; trade?: number; aftersale?: number; member?: number } | null): string {
  const total = counts?.total ?? 0
  return total > 0 ? `${total}` : ''
}

/** 「全部已读」按钮是否可用：没有未读就不给点。 */
export function canReadAll(counts: { total?: number } | null): boolean {
  return (counts?.total ?? 0) > 0
}
