/**
 * 采购金额（M61）的纯展示与合计。
 *
 * 为什么不复用 `utils/money.ts` 的 `formatAmount`：那个把空值渲染成 `0.00`，
 * 而采购金额里的「空」是「成本价未维护」——显示 0.00 会让缺价看起来像免费采购。
 *
 * 口径（与后端 `PurchaseAmounts` 同源，前端只做展示与乐观预览）：
 * - 行金额 = 件数 × 快照成本价；成本价为空 → 行金额为空（不是 0）；
 * - 单头 / 合计：**全部行都有价才给和**，任一行缺价一律 `null`，缺价行数单独计数；
 * - 落库数据一律用后端值，`amountOf` 只用于输入时的即时预览。
 */

/** 缺价占位符（与页面「未维护」提示配套，表格单元格用它）。 */
export const MONEY_DASH = '—'

/** 成本价上限，与后端 `SkuCostService.MAX_COST` 一致。 */
export const MAX_COST_PRICE = 99999999.99

function toMoney(value: number | string | null | undefined): number | null {
  if (value === null || value === undefined || value === '') return null
  const n = typeof value === 'number' ? value : Number(value)
  return Number.isFinite(n) ? n : null
}

function round2(value: number): number {
  return Math.round(value * 100) / 100
}

/** 金额展示：空 → `—`；数字千分位保留 2 位（区分「0 元」与「没有值」）。 */
export function formatMoney(value: number | string | null | undefined): string {
  const n = toMoney(value)
  if (n === null) return MONEY_DASH
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

/** 合计结果：`total` 为 `null` 表示「有行缺价，给不出合计」。 */
export interface MoneySum {
  total: number | null
  /** 缺价行数 */
  missing: number
  /** 参与合计的行数（含缺价行） */
  rows: number
}

/** 合计：跳过空值累加，但只要有空值就整体返回 `null`（不给部分和）。 */
export function sumMoney(values: Array<number | string | null | undefined>): MoneySum {
  let total = 0
  let missing = 0
  let rows = 0
  for (const value of values) {
    rows += 1
    const n = toMoney(value)
    if (n === null) {
      missing += 1
      continue
    }
    total += n
  }
  return { total: missing > 0 ? null : round2(total), missing, rows }
}

/** 行金额（件数 × 单价）：任一为空则整行为空。仅用于输入预览，落库值以后端为准。 */
export function amountOf(
  qty: number | string | null | undefined,
  price: number | string | null | undefined,
): number | null {
  const q = toMoney(qty)
  const p = toMoney(price)
  if (q === null || p === null) return null
  return round2(q * p)
}
