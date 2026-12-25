/**
 * 管理端「补货建议」页的纯函数（M55）。
 *
 * <p>只放可单测的计算与文案，不碰 DOM 与请求。<b>建议量在服务端是唯一实现</b>，
 * 这里的 {@link suggestQtyLocal} 只用于规则抽屉里的即时试算，展示口径必须与后端一致
 * （日均为 2 位小数、目标件数向上取整、按起订量向上取整）。
 */

import type { ReplenishPreviewRow, ReplenishSkipped } from '../api'

/** 销售窗口预设（与后端 1~90 的区间一致）。 */
export const SALES_DAY_OPTIONS = [30, 60, 90] as const

/** 补货单状态筛选项（-1 表示不传）。 */
export const STATUS_OPTIONS = [
  { value: -1, label: '全部' },
  { value: 0, label: '待下单' },
  { value: 1, label: '已下单' },
  { value: 2, label: '已取消' },
] as const

/** 状态色：待下单要盯、已下单收尾、已取消灰掉。 */
export function statusTone(status: number): 'warn' | 'ok' | 'muted' {
  if (status === 0) return 'warn'
  if (status === 1) return 'ok'
  return 'muted'
}

/** 日均销量的展示（两位小数，null 当 0）。 */
export function formatDaily(value: number | null | undefined): string {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n.toFixed(2) : '0.00'
}

/** 销售窗口说明，写在参数条下面，避免「30 天日均」被理解成自然月。 */
export function salesDaysHint(days: number): string {
  return `日均口径：近 ${days} 天已付款件数 ÷ ${days}（付过就算卖过，取消/超时不回退）`
}

/** 建议量的一行解释，用在展开行或抽屉里。 */
export function coverSentence(row: {
  dailySales?: number | null
  coverDays?: number | null
  safetyStock?: number | null
  availableStock?: number | null
  minOrderQty?: number | null
  suggestQty?: number | null
}): string {
  const daily = Number(row.dailySales ?? 0)
  const cover = Number(row.coverDays ?? 0)
  const safety = Number(row.safetyStock ?? 0)
  const available = Number(row.availableStock ?? 0)
  const moq = Math.max(Number(row.minOrderQty ?? 1), 1)
  const demand = Math.ceil(daily * cover)
  const target = demand + safety
  const raw = Math.max(target - available, 0)
  const qty = Number(row.suggestQty ?? 0)
  if (qty <= 0) {
    return `可售 ${available} 已覆盖目标 ${target} 件（${daily.toFixed(2)} × ${cover} 天 + 安全 ${safety}），不需要补货`
  }
  return `目标 ${target} 件（${daily.toFixed(2)} × ${cover} 天 + 安全 ${safety}）− 可售 ${available} = ${raw} 件，按起订量 ${moq} 取整后 ${qty} 件`
}

/**
 * 本地试算建议量（与后端 {@code ReplenishService.suggestQty} 同口径）。
 *
 * <p>只给规则抽屉做「改个数就知道要补多少」的即时反馈，落库与生成仍以服务端为准。
 */
export function suggestQtyLocal(input: {
  dailySales: number | null | undefined
  coverDays: number | null | undefined
  safetyStock: number | null | undefined
  availableStock: number | null | undefined
  minOrderQty: number | null | undefined
}): number {
  const daily = Math.max(Number(input.dailySales ?? 0), 0)
  const cover = Math.max(Number(input.coverDays ?? 0), 1)
  const safety = Math.max(Number(input.safetyStock ?? 0), 0)
  const available = Number(input.availableStock ?? 0)
  const moq = Math.max(Number(input.minOrderQty ?? 1), 1)
  const target = Math.ceil(daily * cover) + safety
  const raw = target - available
  if (raw <= 0) return 0
  return Math.ceil(raw / moq) * moq
}

/** 覆盖天数输入校验：留空表示按各 SKU 规则（返回 null），否则必须 1~90。 */
export function parseCoverDays(input: string | number | null | undefined): number | null {
  if (input === null || input === undefined || input === '') return null
  const n = Number(input)
  if (!Number.isFinite(n) || !Number.isInteger(n) || n < 1 || n > 90) return null
  return n
}

/** 覆盖天数提示（非法值时给红字）。 */
export function coverDaysHint(input: string | number | null | undefined): string | null {
  if (input === null || input === undefined || input === '') return null
  return parseCoverDays(input) === null ? '覆盖天数需为 1~90 的整数，留空则按各 SKU 规则' : null
}

/** 该行是否值得勾选（有规则且建议量 > 0）。 */
export function rowSelectable(row: ReplenishPreviewRow): boolean {
  return row.hasRule && row.suggestQty > 0
}

/** 可勾选行的 SKU ID 列表（全选按钮用）。 */
export function selectableSkuIds(rows: ReplenishPreviewRow[]): number[] {
  return rows.filter(rowSelectable).map(r => r.skuId)
}

/** 全选三态：'all' 全选、'part' 部分、'none' 未选。 */
export function selectAllState(rows: ReplenishPreviewRow[], selected: number[]): 'all' | 'part' | 'none' {
  const ids = selectableSkuIds(rows)
  if (ids.length === 0) return 'none'
  const picked = ids.filter(id => selected.includes(id)).length
  if (picked === 0) return 'none'
  return picked === ids.length ? 'all' : 'part'
}

/** 勾选后的合计件数（前端即时反馈，生成仍由服务端重算）。 */
export function selectedSummary(rows: ReplenishPreviewRow[], selected: number[]): { count: number; qty: number } {
  const picked = rows.filter(r => selected.includes(r.skuId))
  return {
    count: picked.length,
    qty: picked.reduce((sum, r) => sum + Number(r.suggestQty ?? 0), 0),
  }
}

/** 被跳过的 SKU 按原因归类：'库存充足 2 个、已有待下单 1 个'。 */
export function skippedSentence(skipped: ReplenishSkipped[]): string {
  if (skipped.length === 0) return ''
  const counter = new Map<string, number>()
  for (const item of skipped) {
    counter.set(item.reason, (counter.get(item.reason) ?? 0) + 1)
  }
  const parts = [...counter.entries()].map(([reason, n]) => `${reason} ${n} 个`)
  return `${skipped.length} 个 SKU 未进单：${parts.join('、')}`
}

/** 生成结果的结论句。 */
export function createSentence(result: {
  replenishNo?: string | null
  created: number
  totalQty: number
}): string {
  if (!result.replenishNo) return '这次没有需要补货的 SKU，未生成补货单'
  return `已生成 ${result.replenishNo}，${result.created} 个 SKU 共 ${result.totalQty} 件`
}

/** 未配置规则的低库存提示句（KPI 卡与参数条共用）。 */
export function noRuleLowSentence(count: number): string {
  if (count <= 0) return '没有「未配规则却已经低库存」的 SKU'
  return `还有 ${count} 个 SKU 可售低于阈值但没配补货参数，建议先补参数`
}
