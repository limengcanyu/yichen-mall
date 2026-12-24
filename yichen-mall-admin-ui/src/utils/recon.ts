/**
 * 支付对账（M54）的前端口径：状态/类型文案、注入标记解析、结论句与差异提示。
 *
 * <p>后端 `ReconBatchView` / `ReconDiffView` 已经把 `statusLabel` / `diffTypeLabel` 下发，
 * 这里只做「展示增强」——语气色、方向提示、注入说明；中文主文案仍以后端为准，
 * 避免两端各写一套措辞。金额一律走 `formatAmount`（两位小数、千分位）。
 */
import { formatAmount } from './money'

/** 批次状态：0 待处理 / 1 已平账 / 2 已处理完 / 9 已作废。 */
export const BATCH_STATUS_OPTIONS = [
  { value: 0, label: '待处理' },
  { value: 1, label: '已平账' },
  { value: 2, label: '已处理完' },
  { value: 9, label: '已作废' },
] as const

/** 差异类型：1 渠道独有 / 2 库内独有 / 3 金额不符。 */
export const DIFF_TYPE_OPTIONS = [
  { value: 1, label: '渠道独有' },
  { value: 2, label: '库内独有' },
  { value: 3, label: '金额不符' },
] as const

/** 差异处理状态：0 待处理 / 1 已处理 / 2 已忽略。 */
export const DIFF_STATUS_OPTIONS = [
  { value: 0, label: '待处理' },
  { value: 1, label: '已处理' },
  { value: 2, label: '已忽略' },
] as const

/** 可注入的差异类型（仅模拟渠道生效），值须与后端 `MockReconChannel` 常量一致。 */
export const INJECT_ITEMS = [
  { value: 'channelOnly', label: '渠道独有', hint: '渠道账单多出一笔，库内没有' },
  { value: 'localOnly', label: '库内独有', hint: '库内有支付单，渠道账单里没有' },
  { value: 'amountMismatch', label: '金额不符', hint: '两边单号一致、金额差 0.01' },
] as const

/** 只支持模拟渠道的直接执行；真实渠道要等对账单下载接入。 */
export const CHANNEL_OPTIONS = [
  { value: 'mock', label: '模拟渠道 mock', ready: true },
  { value: 'wechat', label: '微信支付 wechat', ready: false },
  { value: 'alipay', label: '支付宝 alipay', ready: false },
] as const

export type Tone = 'warn' | 'ok' | 'muted' | 'danger'

/** 批次状态 → 语气色：待处理告警、已平账正常、已处理完中性偏正常、已作废灰。 */
export function statusTone(status: number | null | undefined): Tone {
  switch (status) {
    case 1:
      return 'ok'
    case 2:
      return 'ok'
    case 0:
      return 'warn'
    case 9:
      return 'muted'
    default:
      return 'muted'
  }
}

/** 差异类型 → 语气色：金额不符最需要看数，渠道/库内独有次之。 */
export function typeTone(diffType: number | null | undefined): Tone {
  switch (diffType) {
    case 3:
      return 'danger'
    case 1:
    case 2:
      return 'warn'
    default:
      return 'muted'
  }
}

/** 差异处理状态 → 语气色。 */
export function diffStatusTone(status: number | null | undefined): Tone {
  switch (status) {
    case 0:
      return 'warn'
    case 1:
      return 'ok'
    case 2:
      return 'muted'
    default:
      return 'muted'
  }
}

/** 把输入框里的注入标记拆成已知项（逗号/顿号/空格分隔，去重保序，未知项丢弃）。 */
export function parseInject(text: string | null | undefined): string[] {
  if (!text) {
    return []
  }
  const known = new Set<string>(INJECT_ITEMS.map(item => item.value))
  const out: string[] = []
  for (const raw of String(text).split(/[,，、\s]+/)) {
    const key = raw.trim()
    if (!key || !known.has(key) || out.includes(key)) {
      continue
    }
    out.push(key)
  }
  return out
}

/** 注入标记的中文说明；空数组表示「只比不造差异」。 */
export function injectText(list: string[]): string {
  if (!list.length) {
    return '未注入（只比不造差异）'
  }
  const labels = INJECT_ITEMS.filter(item => list.includes(item.value)).map(item => item.label)
  return labels.length ? `注入 ${labels.join('、')}` : '未注入（只比不造差异）'
}

/** 带符号金额：正数补 `+`，零不带号，负数保留 `-`。 */
export function signedAmount(amount: number | string | null | undefined): string {
  const value = Number(amount ?? 0)
  if (!Number.isFinite(value) || value === 0) {
    return formatAmount(0)
  }
  return `${value > 0 ? '+' : '-'}${formatAmount(Math.abs(value))}`
}

/** 批次结论句：两侧笔数金额 → 一致与差异 → 状态。 */
export function batchSentence(batch: {
  channel?: string | null
  reconDate?: string | null
  localCount?: number
  localAmount?: number
  channelCount?: number
  channelAmount?: number
  matchedCount?: number
  diffCount?: number
  diffAmount?: number
  statusLabel?: string | null
}): string {
  const channel = batch.channel || '未知渠道'
  const date = batch.reconDate || '未知账期'
  const localCount = Number(batch.localCount ?? 0)
  const channelCount = Number(batch.channelCount ?? 0)
  const matched = Number(batch.matchedCount ?? 0)
  const diff = Number(batch.diffCount ?? 0)
  const head =
    `${channel} · ${date}：库内 ${localCount} 笔 / ¥${formatAmount(batch.localAmount)}，` +
    `渠道 ${channelCount} 笔 / ¥${formatAmount(batch.channelAmount)}；`
  if (!diff) {
    return `${head}${matched} 笔逐笔一致，没有差异 → ${batch.statusLabel || '已平账'}`
  }
  return (
    `${head}${matched} 笔一致、${diff} 笔差异（差额合计 ¥${formatAmount(batch.diffAmount)}）` +
    ` → ${batch.statusLabel || '待处理'}`
  )
}

/** 差异行的排查提示：告诉人「先看哪儿」，不给结论性判断。 */
export function diffHint(diff: {
  diffType?: number | null
  diffAmount?: number | string | null
}): string {
  switch (diff.diffType) {
    case 1:
      return '渠道有、库内无：多为支付回调丢失或渠道侧补单未落库，按渠道流水号查渠道后台'
    case 2:
      return '库内有、渠道无：多为渠道未结算或已冲正，先查渠道流水是否被撤销'
    case 3: {
      const value = Number(diff.diffAmount ?? 0)
      const direction = value > 0 ? '渠道多记' : '渠道少记'
      return `单号两边都有、金额不一致（${direction} ¥${formatAmount(Math.abs(value))}）：核对优惠、手续费与币种`
    }
    default:
      return '—'
  }
}

/** 当前页汇总：待处理批次、差异笔数、差异金额、最近对账时间（已作废批次不计入差异口径）。 */
export function listStats(
  rows: Array<{
    status?: number | null
    diffCount?: number | null
    diffAmount?: number | string | null
    operatedAt?: string | null
  }>,
): { pending: number; diffTotal: number; diffAmountTotal: number; lastOperatedAt: string | null } {
  let pending = 0
  let diffTotal = 0
  let diffAmountTotal = 0
  let lastOperatedAt: string | null = null
  for (const row of rows) {
    if (row.status === 9) {
      continue
    }
    if (row.status === 0) {
      pending += 1
    }
    diffTotal += Number(row.diffCount ?? 0)
    diffAmountTotal += Math.abs(Number(row.diffAmount ?? 0))
    const at = row.operatedAt || null
    if (at && (!lastOperatedAt || at > lastOperatedAt)) {
      lastOperatedAt = at
    }
  }
  return {
    pending,
    diffTotal,
    diffAmountTotal: Math.round(diffAmountTotal * 100) / 100,
    lastOperatedAt,
  }
}

/** 已作废不能再作废，其余状态都允许（作废后可重对）。 */
export function canVoid(status: number | null | undefined): boolean {
  return status !== undefined && status !== null && status !== 9
}

/** 是否值得一眼提醒：待处理且有差异。 */
export function needsAttention(batch: {
  status?: number | null
  diffCount?: number | null
}): boolean {
  return batch.status === 0 && Number(batch.diffCount ?? 0) > 0
}

/** 分型胶囊上的一句话：`渠道独有 2 / 待 1`。 */
export function typeChipText(item: {
  diffTypeLabel?: string | null
  diffType?: number | null
  total?: number | null
  pending?: number | null
}): string {
  const label =
    item.diffTypeLabel ||
    DIFF_TYPE_OPTIONS.find(option => option.value === item.diffType)?.label ||
    '未知'
  const total = Number(item.total ?? 0)
  const pending = Number(item.pending ?? 0)
  return pending > 0 ? `${label} ${total} / 待 ${pending}` : `${label} ${total}`
}
