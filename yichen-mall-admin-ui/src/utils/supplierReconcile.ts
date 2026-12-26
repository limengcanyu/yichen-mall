/**
 * 供应商对账（M60）的纯展示与区间计算。
 *
 * 口径（与后端同源）：
 * - 时间锚点是**到货时间**，from/to 含首含尾；退货确认时间不参与归集；
 * - 五个件数 = 到货 / 入库 / 拒收 / 已退 / 待退，其中「待退 = 拒收 − 已退」是**实时余额**
 *   （跨月确认退货会让上期数字变化，页面与导出都按「截至查询时刻」理解）；
 * - 「已退」= 已开退货单占用的件数（含待确认），所以「已退 + 待退 = 拒收」恒成立；
 * - 「未指定供应商」是一等分组：supplierId 为空，恒定排最后，下拉用 0 过滤。
 *
 * 前端不做任何额度或库存推算：真实数字只来自 `/admin/supplier-reconcile/**`。
 */

/** 五个件数 + 三个计数，与后端 `SupplierReconcileNumbers` 同结构。 */
export interface ReconcileNumbers {
  arrivedQty?: number | null
  receivedQty?: number | null
  rejectedQty?: number | null
  returnedQty?: number | null
  pendingReturnQty?: number | null
  receiptCount?: number | null
  orderCount?: number | null
  skuCount?: number | null
}

/** 下拉里的「未指定供应商」过滤值（0 不是合法供应商 id）。 */
export const UNSPECIFIED_ID = 0

/** 未指定供应商的展示名（与后端 `SupplierReconcileViews.UNSPECIFIED_NAME` 同字面量）。 */
export const UNSPECIFIED_NAME = '未指定供应商'

/** 统计区间上限（含首含尾 366 天），与后端 `SupplierReconcileService.MAX_DAYS` 一致。 */
export const MAX_DAYS = 366

/** `YYYY-MM-DD`（本地时区，不用 toISOString——它按 UTC 会差一天）。 */
export function ymd(date: Date): string {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

/**
 * 本月 / 上月的闭区间：`offset = 0` 本月、`-1` 上月，依次类推（跨年安全）。
 *
 * `today` 可注入便于单测；只取它的年月，日一律按自然月首末。
 */
export function monthRange(offset = 0, today: Date = new Date()): { from: string; to: string } {
  const first = new Date(today.getFullYear(), today.getMonth() + offset, 1)
  const last = new Date(first.getFullYear(), first.getMonth() + 1, 0)
  return { from: ymd(first), to: ymd(last) }
}

/** 闭区间天数：同一天为 1；解析失败或倒挂返回 0。 */
export function daysBetween(from: string, to: string): number {
  if (!from || !to) return 0
  const a = new Date(`${from}T00:00:00`)
  const b = new Date(`${to}T00:00:00`)
  if (Number.isNaN(a.getTime()) || Number.isNaN(b.getTime())) return 0
  const diff = Math.round((b.getTime() - a.getTime()) / 86400000)
  return diff < 0 ? 0 : diff + 1
}

/** 区间校验：返回错误文案；合法返回 null（与后端两条业务错误同字面量）。 */
export function validateRange(from: string, to: string): string | null {
  if (!from || !to) return '请选择统计区间'
  if (from > to) return '开始日期不能晚于结束日期'
  if (daysBetween(from, to) > MAX_DAYS) return `统计区间最多 ${MAX_DAYS} 天`
  return null
}

/** 行求和：页面本地自检用（合计必须等于各行之和）。 */
export function sumRows(rows: ReconcileNumbers[]): Required<ReconcileNumbers> {
  const sum = {
    arrivedQty: 0,
    receivedQty: 0,
    rejectedQty: 0,
    returnedQty: 0,
    pendingReturnQty: 0,
    receiptCount: 0,
    orderCount: 0,
    skuCount: 0,
  }
  for (const row of rows) {
    for (const key of Object.keys(sum) as Array<keyof typeof sum>) {
      sum[key] += Number(row[key] ?? 0)
    }
  }
  return sum
}

/**
 * 拒收率（百分比，两位小数）：分母 0 返回 null（页面显示「—」）。
 *
 * 口径：拒收 ÷ 到货——到货里本来就含拒收，所以这个比例天然 ≤100。
 */
export function rejectRate(rejected?: number | null, arrived?: number | null): number | null {
  const total = Number(arrived ?? 0)
  if (total <= 0) return null
  const bad = Number(rejected ?? 0)
  return Math.round((bad / total) * 10000) / 100
}

/** 拒收率的展示文本：`null` → `—`，否则 `12.50%`。 */
export function rejectRateText(rejected?: number | null, arrived?: number | null): string {
  const rate = rejectRate(rejected, arrived)
  return rate === null ? '—' : `${rate.toFixed(2)}%`
}

/** 数字兜底：null / undefined / NaN 一律 0，保证表格不出现空白格。 */
export function formatQty(value?: number | null): string {
  const num = Number(value ?? 0)
  return Number.isFinite(num) ? String(num) : '0'
}

/** 供应商下拉的取值：`null`（未指定）映射为 0，其余原样。 */
export function supplierParamOf(supplierId?: number | null): number | undefined {
  if (supplierId === null) return UNSPECIFIED_ID
  return supplierId ?? undefined
}
