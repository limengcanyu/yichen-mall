/**
 * 商品咨询的展示口径（M94）：H5 详情页「问大家」与「我的咨询」共用。
 *
 * 纯函数，只做「码 → 人话」和「输入预校验」，不碰网络；
 * 后端仍是最终裁判（上架校验、频率限制、长度上限都在服务端），
 * 这里只把能在前端拦下的错误提前说清楚，少一次往返。
 */

/** 0 待回复 / 1 已回复 / 2 已关闭——与后端 `Consult` 的状态码一致。 */
export const CONSULT_STATUS = {
  PENDING: 0,
  REPLIED: 1,
  CLOSED: 2,
} as const

/** 我的咨询筛选页签：value 为 null 表示全部。 */
export const CONSULT_TABS: { label: string; value: number | null }[] = [
  { label: '全部', value: null },
  { label: '待回复', value: CONSULT_STATUS.PENDING },
  { label: '已回复', value: CONSULT_STATUS.REPLIED },
  { label: '已关闭', value: CONSULT_STATUS.CLOSED },
]

export function statusLabel(status: number | null | undefined): string {
  if (status === CONSULT_STATUS.REPLIED) return '已回复'
  if (status === CONSULT_STATUS.CLOSED) return '已关闭'
  if (status === CONSULT_STATUS.PENDING) return '待回复'
  return '未知'
}

/**
 * 「我的咨询」里没有回复时的占位文案。
 *
 * <p>已关闭必须单独说：待回复是「回了会通知你」，已关闭是「不会再回」，两者语义相反，
 * 共用一句会让买家一直等一条永远不来的消息。
 */
export function noReplyHint(status: number | null | undefined): string {
  if (status === CONSULT_STATUS.CLOSED) return '商家已关闭这条咨询，不会再回复'
  return '商家还没回复，回了会在消息里通知你'
}

/** 详情页「问大家」为空时的提示：区分「没人问」与「问了还没回」。 */
export function publicEmptyHint(total: number): string {
  return total > 0 ? '商家还没回复，暂无公开问答' : '还没有人问过，你可以问第一个'
}

/** 我的咨询为空时按筛选给不同提示。 */
export function mineEmptyHint(status: number | null | undefined): string {
  if (status === CONSULT_STATUS.PENDING) return '没有待回复的咨询'
  if (status === CONSULT_STATUS.REPLIED) return '还没有被回复的咨询'
  if (status === CONSULT_STATUS.CLOSED) return '没有已关闭的咨询'
  return '还没咨询过商品，在商品详情页点「我要咨询」就能问'
}

/**
 * 提问内容预校验：返回错误文案，通过返回 null。
 *
 * 长度按 `Array.from` 数码点，和后端 `String.length()` 在中文上一致，
 * emoji 会差 1（后端按 UTF-16 算），只在边界处才可能多拦一个字，不算口径冲突。
 */
export function askIssue(content: string): string | null {
  const text = (content || '').trim()
  if (!text) return '请先写下你的问题'
  if (Array.from(text).length < 5) return '问题至少 5 个字，写清楚才好答'
  if (text.length > 500) return '问题最多 500 字'
  return null
}

/** 提问入口的提示：未登录 / 游客都点不了，文案要说清为什么。 */
export function askButtonHint(member: boolean): string {
  return member ? '我要咨询' : '登录会员后可咨询'
}

/** 时间只留「MM-DD HH:mm」，H5 卡片上不显示年份（咨询都在近期）。 */
export function consultTime(raw: string | null | undefined): string {
  const text = (raw || '').replace('T', ' ')
  if (text.length < 16) return text || '—'
  return text.slice(5, 16)
}

/** 回复摘要：列表里最多两行，超出补省略号（详情内容在「我的咨询」里看全文）。 */
export function replyPreview(raw: string | null | undefined, max = 60): string {
  const text = (raw || '').trim()
  if (!text) return ''
  return text.length > max ? `${text.slice(0, max)}…` : text
}

/** 详情页「问大家」的计数文案：0 条时不显示括号。 */
export function consultCountText(total: number): string {
  return total > 0 ? `问大家（${total}）` : '问大家'
}
