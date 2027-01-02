import type { AdminNoticeQuery, AdminNoticeSummary } from '../api'

/**
 * 站内通知台账的展示口径（M93）。
 *
 * 纯函数：后端只给事实（分类码、事件码、收件会员、已读时间），
 * 「分类叫交易还是售后」「收件人怎么拼」「空值怎么显示」都在这里定，页面与单测共用一套。
 */

/** 1 交易 / 2 售后 / 3 会员——与后端 `NoticeTypes` 的分类码一致。 */
export const CATEGORY_LABELS: Record<number, string> = {
  1: '交易',
  2: '售后',
  3: '会员',
}

export function categoryLabel(category: number | null | undefined): string {
  return CATEGORY_LABELS[category ?? 0] ?? '其他'
}

export function categoryTagType(category: number | null | undefined): 'primary' | 'warning' | 'success' {
  if (category === 2) return 'warning'
  if (category === 3) return 'success'
  return 'primary'
}

/** 五个事件码（与后端 `NoticeTypes` 一一对应，顺序按业务发生顺序）。 */
export const TYPE_OPTIONS: { type: string; label: string; category: number }[] = [
  { type: 'ORDER_PAID', label: '支付成功', category: 1 },
  { type: 'ORDER_SHIPPED', label: '已发货', category: 1 },
  { type: 'REFUND_WAIT_RETURN', label: '退货申请已通过', category: 2 },
  { type: 'REFUND_DONE', label: '退款已到账', category: 2 },
  { type: 'EXCHANGE_RESHIPPED', label: '换货已补发', category: 2 },
  { type: 'CONSULT_REPLIED', label: '商品咨询已回复', category: 3 },
]

/** 事件名：未知码原样显示，不显示「未知」（后台看到生码才好排查）。 */
export function typeLabel(type: string | null | undefined): string {
  if (!type) return '—'
  return TYPE_OPTIONS.find(item => item.type === type)?.label ?? type
}

export function readText(read: boolean | null | undefined): string {
  return read ? '已读' : '未读'
}

export function readTagType(read: boolean | null | undefined): 'info' | 'warning' {
  return read ? 'info' : 'warning'
}

/**
 * 收件人：昵称（手机号）优先；只有手机号就只显示手机号；
 * 会员被删/查不到时退化成 `会员 #id`，仍然能定位到是谁。
 */
export function recipientText(row: {
  memberId?: number | null
  memberName?: string | null
  memberPhone?: string | null
}): string {
  const phone = row.memberPhone?.trim()
  const name = row.memberName?.trim()
  if (name && phone) return `${name}（${phone}）`
  if (phone) return phone
  if (name) return name
  return row.memberId ? `会员 #${row.memberId}` : '—'
}

/** 业务单号：没有单号的事件（目前没有）显示破折号，不显示 null。 */
export function bizText(row: { bizNo?: string | null }): string {
  return row.bizNo?.trim() || '—'
}

/** 业务对象类型的中文名：台账与抽屉里只出现「订单 / 售后单」，不把 order/refund 直接给商家看。 */
export function bizTypeText(bizType?: string | null): string {
  if (bizType === 'order') return '订单'
  if (bizType === 'refund') return '售后单'
  if (bizType === 'consult') return '咨询'
  return bizType?.trim() || '—'
}

/** 概览一句口径：把四个数读成一句人话（页面 hint 与抽屉共用）。 */
export function summarize(summary: Pick<AdminNoticeSummary, 'days' | 'total' | 'unread' | 'readRate' | 'members'>): string {
  if (summary.total <= 0) return `近 ${summary.days} 天没有发出任何通知`
  return `近 ${summary.days} 天发出 ${summary.total} 条，未读 ${summary.unread} 条（已读率 ${summary.readRate}%），涉及 ${summary.members} 位会员`
}

/** 已读率：后端给字符串（「75.0」），页面统一补 % 与空值兜底。 */
export function rateText(rate: string | null | undefined): string {
  if (rate === null || rate === undefined || rate === '') return '—'
  return `${rate}%`
}

/** 只认 1/7/30/90 的窗口选项（与后端 `DAY_OPTIONS` 一致）。 */
export const DAY_OPTIONS = [1, 7, 30, 90] as const

export function daysText(days: number | null | undefined): string {
  return DAY_OPTIONS.includes((days ?? 0) as (typeof DAY_OPTIONS)[number]) ? `近 ${days} 天` : '近 7 天'
}

export interface NoticeFilters {
  memberKeyword: string
  type: string
  bizNo: string
  read: number | null | undefined
}

/**
 * 查询参数：关键字与单号去空白后为空就不传（后端把空串当不筛选，
 * 但多传一个空参数会让 e2e 抓包难读），区间与分页一定传。
 */
export function queryOf(
  filters: NoticeFilters,
  days: number,
  pageNo: number,
  pageSize: number,
): AdminNoticeQuery {
  const query: AdminNoticeQuery = { days, pageNo, pageSize }
  const keyword = filters.memberKeyword.trim()
  if (keyword) query.memberKeyword = keyword
  if (filters.type) query.type = filters.type
  const bizNo = filters.bizNo.trim()
  if (bizNo) query.bizNo = bizNo
  if (filters.read !== null && filters.read !== undefined) query.read = filters.read
  return query
}
