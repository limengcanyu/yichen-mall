/**
 * 订单中心增强（M23）纯函数：待付款倒计时、订单搜索关键词校验、再来一单结果文案。
 *
 * 后端在待支付订单上返回 `payDeadline`（下单时间 + timeout-minutes）与 `payRemainSeconds`，
 * 前端把「剩余秒数」折算成本地截止时间戳后每秒自减，不依赖客户端时钟与服务端时钟一致。
 */

/** 剩余不足 5 分钟视为紧迫（换警示色，提示「即将关闭」）。 */
export const COUNTDOWN_URGENT_SECONDS = 5 * 60

function pad(n: number): string {
  return String(n).padStart(2, '0')
}

/**
 * 倒计时文案：不足 1 小时用 `mm:ss`，超过 1 小时用 `H小时mm分`（避免 59:59 后再出现三位分钟）。
 * 0 或负数统一显示 `00:00`，由调用方再给「订单已自动关闭」的提示。
 */
export function countdownText(seconds: number | null | undefined): string {
  const total = Math.max(0, Math.floor(Number(seconds) || 0))
  if (total >= 3600) {
    const h = Math.floor(total / 3600)
    const m = Math.floor((total % 3600) / 60)
    return `${h}小时${pad(m)}分`
  }
  return `${pad(Math.floor(total / 60))}:${pad(total % 60)}`
}

/** 是否进入紧迫区间（≤5 分钟）：前端据此换色，并在到 0 时提示刷新。 */
export function countdownUrgent(seconds: number | null | undefined): boolean {
  const total = Math.max(0, Math.floor(Number(seconds) || 0))
  return total <= COUNTDOWN_URGENT_SECONDS
}

/**
 * 倒计时是否已归零：归零后订单可能已被 OrderTimeoutTask 关闭，
 * 前端提示「订单已自动关闭，请刷新」而不是继续显示 00:00。
 */
export function countdownExpired(seconds: number | null | undefined): boolean {
  return Math.max(0, Math.floor(Number(seconds) || 0)) <= 0
}

/**
 * 本地截止时间戳：服务端给的剩余秒数 + 本次加载时刻。
 * 列表/详情每秒用 `countdownFrom(deadlineMs, Date.now())` 取剩余秒数，避免受设备时钟偏差影响。
 */
export function deadlineFromRemain(
  remainSeconds: number | null | undefined,
  loadedAtMs: number,
): number {
  return loadedAtMs + Math.max(0, Math.floor(Number(remainSeconds) || 0)) * 1000
}

/** 按本地截止时间戳换算当前剩余秒数（不为负）。 */
export function countdownFrom(deadlineMs: number, nowMs: number): number {
  return Math.max(0, Math.floor((deadlineMs - nowMs) / 1000))
}

/** 订单搜索关键词：trim 后 1~32 字，与后端 `MAX_KEYWORD_LENGTH` 一致。 */
export const MAX_KEYWORD_LENGTH = 32

export function normalizeKeyword(keyword: string | null | undefined): string {
  return (keyword || '').trim()
}

export function keywordValid(keyword: string | null | undefined): boolean {
  const kw = normalizeKeyword(keyword)
  return kw.length > 0 && kw.length <= MAX_KEYWORD_LENGTH
}

/** 再来一单返回体：后端逐行判定，能加就加。 */
export interface ReorderResult {
  added?: number
  addedQty?: number
  skipped?: Array<{ skuId?: number; skuName?: string; reason?: string }>
}

/**
 * 再来一单结果文案：
 * - 全部加入：「已加入购物车 2 件」；
 * - 部分跳过：「已加入 2 件，跳过 1 件（商品已下架）」；
 * - 全部跳过：「商品已下架或库存不足，暂时无法再来一单」。
 */
export function reorderSummary(result: ReorderResult | null | undefined): string {
  const addedQty = Math.max(0, Number(result?.addedQty) || 0)
  const skipped = result?.skipped ?? []
  const skippedCount = skipped.length
  if (addedQty === 0) {
    return skippedCount ? '商品已下架或库存不足，暂时无法再来一单' : '购物车未发生变化，请稍后再试'
  }
  if (!skippedCount) return `已加入购物车 ${addedQty} 件`
  const reasons = Array.from(
    new Set(skipped.map(s => (s?.reason || '').trim()).filter(Boolean)),
  ).join('、')
  return `已加入 ${addedQty} 件，跳过 ${skippedCount} 件${reasons ? `（${reasons}）` : ''}`
}

/** 跳过明细的逐行文案，用于弹层里列「为什么没加成」。 */
export function skippedLines(result: ReorderResult | null | undefined): string[] {
  return (result?.skipped ?? []).map(
    s => `${s?.skuName || `SKU ${s?.skuId ?? ''}`}：${s?.reason || '暂不可购买'}`,
  )
}

/**
 * 订单列表商品汇总文案（M47-0）：明细被截断时提示「共 7 件 · 等 5 种商品」。
 *
 * 后端列表只下发前 3 行快照（`items`）与 `lineCount`（真实行数）。
 * 未截断时每行右侧已有 `×N`，再报一遍件数是冗余信息，所以只在行数多于展示条数时才提示，
 * 避免用户以为订单只有这几件商品。
 */
export function orderGoodsSummary(order: {
  itemCount?: number
  lineCount?: number
  items?: unknown[]
} | null | undefined): string {
  const count = Math.max(0, Number(order?.itemCount) || 0)
  const lines = Math.max(0, Number(order?.lineCount) || order?.items?.length || 0)
  const shown = order?.items?.length ?? 0
  if (!lines || lines <= shown) return ''
  return `共 ${count} 件 · 等 ${lines} 种商品`
}
