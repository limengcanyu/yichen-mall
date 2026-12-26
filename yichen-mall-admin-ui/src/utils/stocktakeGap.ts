/**
 * 盘点点差解释（M65）的纯函数。
 *
 * <p>三个概念必须分清，页面文案也按这个区分：
 * - **差异量** = 实盘 − 账面（`diffOf`，在 `utils/stocktake.ts`）：数错了多少；
 * - **点差** = 当前 − 账面（`gapOf`）：从生成快照到现在，期间卖了多少 / 补了多少；
 * - **差额** = 当前 − 账面 − 期间变动（`equationState` 的 `missing`）：流水解释不了的部分。
 */

export type GapTone = 'gain' | 'loss' | 'even' | 'none'

/** 点差 = 当前库存 − 账面快照；任一为 null（商品已删 / 未盘）则为 null。 */
export function gapOf(bookQty: number, currentStock?: number | null): number | null {
  if (currentStock === null || currentStock === undefined) return null
  return Number(currentStock) - Number(bookQty || 0)
}

export function gapTone(gap?: number | null): GapTone {
  if (gap === null || gap === undefined) return 'none'
  if (gap > 0) return 'gain'
  if (gap < 0) return 'loss'
  return 'even'
}

/** 点差展示：`+5` / `-5` / `0` / `—`（商品已删）。 */
export function gapText(gap?: number | null): string {
  if (gap === null || gap === undefined) return '—'
  if (gap > 0) return `+${gap}`
  return String(gap)
}

/** 有符号件数：`+3` / `-3` / `0`。 */
export function signedQty(qty?: number | null): string {
  if (qty === null || qty === undefined) return '0'
  if (qty > 0) return `+${qty}`
  return String(qty)
}

export interface GapBucketLike {
  type: number
  label: string
  lineCount: number
  qty: number
}

/**
 * 分桶排序：件数升序（最亏的在前）→ 类型升序兜底。
 *
 * <p>后端已排过一次，这里再兜一层：抽屉在小屏上会复用同一份数据做二次渲染，
 * 排序规则只能有一份，前端不能依赖「后端一定排过」。
 */
export function sortedBuckets<T extends GapBucketLike>(buckets: T[]): T[] {
  return [...buckets].sort((a, b) => a.qty - b.qty || a.type - b.type)
}

/** 分桶件数合计（有符号）。 */
export function sumBucketQty(buckets: GapBucketLike[]): number {
  return buckets.reduce((sum, bucket) => sum + Number(bucket.qty || 0), 0)
}

/** 盘点调整（type=9）：本次盘点自己调的那一笔，页面加「本次盘点」胶囊。 */
export function isStocktakeBucket(type: number): boolean {
  return type === 9
}

export type EquationState = 'balanced' | 'missing' | 'unknown'

export interface GapRowLike {
  bookQty: number
  currentStock?: number | null
  sumChange: number
  unexplainedQty?: number | null
}

/**
 * 恒等式状态：`current = book + Σchange + unexplained`
 *
 * - `unknown`：当前库存取不到（SKU 已删），没得核对；
 * - `balanced`：差额 0，流水能解释全部点差；
 * - `missing`：差额非 0 —— 流水是旁路（写失败只 warn），差额如实暴露、不修正。
 */
export function equationState(row: GapRowLike): EquationState {
  if (row.currentStock === null || row.currentStock === undefined) return 'unknown'
  if (row.unexplainedQty === null || row.unexplainedQty === undefined) return 'unknown'
  return Number(row.unexplainedQty) === 0 ? 'balanced' : 'missing'
}

/** 结论句：在头部三数下面直接用一句人话说清「对没对平」。 */
export function equationText(row: GapRowLike): string {
  const state = equationState(row)
  if (state === 'unknown') return '商品已删除，无法核对当前库存'
  const left = `账面 ${row.bookQty} ${signedQty(Number(row.sumChange))} 期间变动`
  if (state === 'balanced') return `${left} = 当前 ${row.currentStock}，已对平`
  return `${left} ≠ 当前 ${row.currentStock}：差额 ${signedQty(
    Number(row.unexplainedQty),
  )} 件无法由流水解释`
}

/** 锁定提示：锁定只影响可用、不进恒等式，有量才提示一句。 */
export function lockedHint(sumLocked?: number | null): string {
  if (!sumLocked) return ''
  return `另有 ${signedQty(Number(sumLocked))} 件锁定变动（下单锁定/取消释放），不计入上面的恒等式`
}

/** 流水空态。 */
export function emptyLogText(): string {
  return '建单后该 SKU 没有库存变动'
}

/** 流水截断提示（取最近 N 条）。 */
export function truncatedText(limit: number): string {
  return `只展示最近 ${limit} 条流水，更早的未列出`
}

/** 查询时刻：`截至 2026-12-26 15:46`（秒级足够，点差不是时序图）。 */
export function asOfText(iso?: string | null): string {
  if (!iso) return ''
  const text = String(iso).replace('T', ' ')
  return `截至 ${text.slice(0, 16)}`
}
