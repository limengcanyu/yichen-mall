/**
 * 售后批量处理的纯函数（M45）：动作与状态的对应、可选性、确认文案、结果汇总与排序。
 *
 * <p>与后端 `BatchRefundService` 保持同一套语义：动作与状态一一对应
 * （同意/拒绝只碰「待审核」0、确认收货只碰「待商家收货」5），
 * 结果三分 SUCCESS / SKIPPED / FAILED。
 */

export type BatchAction = 'approve' | 'reject' | 'receive'

export type BatchResult = 'SUCCESS' | 'SKIPPED' | 'FAILED'

export interface BatchItem {
  id: number
  refundNo?: string | null
  result: BatchResult
  statusAfter?: number | null
  message?: string | null
}

export interface BatchResultPayload {
  requested: number
  succeeded: number
  skipped: number
  failed: number
  items: BatchItem[]
}

/** 当前页签唯一允许的批量动作：待审核 → 同意/拒绝，待商家收货 → 确认收货，其余无。 */
export function batchActionOf(status: number | null | undefined): BatchAction | null {
  if (status === 0) return 'approve'
  if (status === 5) return 'receive'
  return null
}

/** 表格多选：只有当前页签动了作的单才可勾选，避免「勾了却点不动」。 */
export function isSelectable(status: number | null | undefined): boolean {
  return batchActionOf(status) !== null
}

/** 确认文案：带单数与金额合计，钱的事要让运营看清再点。 */
export function confirmText(action: BatchAction, count: number, amount: number): string {
  const money = `¥${amount.toFixed(2)}`
  if (action === 'receive') {
    return `将对 ${count} 张售后单确认收货，确认后按类型退款 / 转待补发或待补款。`
  }
  if (action === 'reject') {
    return `将拒绝 ${count} 张售后单，理由会展示给买家，且不可撤回。`
  }
  return `将对 ${count} 张售后单批量同意，合计退款 ${money}；同意后仅退款立即退钱，退货退款与换货转「待买家退货」。`
}

/** 金额合计只算真会退钱的单（换货恒 0）；空值按 0。 */
export function batchAmountTotal(rows: Array<{ type?: number | null; amount?: unknown }>): number {
  let total = 0
  for (const row of rows) {
    if (row.type === 3) continue
    const value = Number(row.amount ?? 0)
    if (Number.isFinite(value) && value > 0) total += value
  }
  return Math.round(total * 100) / 100
}

/** 结果胶囊颜色：成功绿、跳过黄、失败红。 */
export function resultTone(result: BatchResult | string): 'success' | 'warning' | 'danger' {
  if (result === 'SUCCESS') return 'success'
  if (result === 'SKIPPED') return 'warning'
  return 'danger'
}

export function resultText(result: BatchResult | string): string {
  if (result === 'SUCCESS') return '成功'
  if (result === 'SKIPPED') return '跳过'
  return '失败'
}

/** 结果弹层标题下方的一句话汇总。 */
export function batchSummaryText(payload: BatchResultPayload | null | undefined): string {
  if (!payload) return ''
  const parts = [`成功 ${payload.succeeded}`]
  if (payload.skipped) parts.push(`跳过 ${payload.skipped}`)
  if (payload.failed) parts.push(`失败 ${payload.failed}`)
  return `共 ${payload.requested} 单 · ${parts.join(' · ')}`
}

/** 全成功才给「全部完成」，有跳过/失败时提示去看原因。 */
export function allSucceeded(payload: BatchResultPayload | null | undefined): boolean {
  if (!payload || !payload.requested) return false
  return payload.succeeded === payload.requested
}

/** 结果列表排序：失败 → 跳过 → 成功，问题项排前面，运营不用往下翻。 */
export function sortResultItems(items: BatchItem[] | null | undefined): BatchItem[] {
  const weight: Record<string, number> = { FAILED: 0, SKIPPED: 1, SUCCESS: 2 }
  return [...(items || [])].sort(
    (a, b) => (weight[a.result] ?? 3) - (weight[b.result] ?? 3) || a.id - b.id,
  )
}

/** 拒绝理由校验：trim 后 2~200 字，与后端一致；通过返回空串。 */
export function rejectReasonError(reason: string | null | undefined): string {
  const text = (reason || '').trim()
  if (!text) return '请填写拒绝理由'
  if (text.length < 2) return '拒绝理由至少 2 个字'
  if (text.length > 200) return '拒绝理由最多 200 字'
  return ''
}

/** 批量请求的 id 列表：去重保序，保持与表格勾选顺序一致。 */
export function idsOf(rows: Array<{ id: number }>): number[] {
  const seen = new Set<number>()
  const ids: number[] = []
  for (const row of rows) {
    if (!seen.has(row.id)) {
      seen.add(row.id)
      ids.push(row.id)
    }
  }
  return ids
}
