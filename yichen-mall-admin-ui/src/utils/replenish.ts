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
  { value: 3, label: '部分到货' },
  { value: 4, label: '已到货' },
  { value: 2, label: '已取消' },
] as const

/** 状态色：待下单与部分到货要盯、已下单/已到货收尾、已取消灰掉。 */
export function statusTone(status: number): 'warn' | 'ok' | 'muted' {
  if (status === 0 || status === 3) return 'warn'
  if (status === 1 || status === 4) return 'ok'
  return 'muted'
}

/** 只有「已下单 / 部分到货」能登记到货（与后端门禁一致）。 */
export function canReceive(status: number | null | undefined): boolean {
  return status === 1 || status === 3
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

/**
 * 勾选的行会按供应商拆成几张单（M57）：把 `supplierId` 去重，未指定算一组。
 *
 * <p>只用于确认框提示「会拆成 N 张」，真正拆单在服务端，前端不参与分组。
 */
export function supplierGroupCount(
  rows: ReplenishPreviewRow[],
  skuIds: number[],
): number {
  if (skuIds.length === 0) return 0
  const picked = new Set(skuIds)
  const groups = new Set<string>()
  for (const row of rows) {
    if (!picked.has(row.skuId)) continue
    groups.add(row.supplierId ? `s${row.supplierId}` : 'none')
  }
  return groups.size
}

/**
 * 生成结果的结论句。
 *
 * <p>M57 起服务端按供应商自动拆单：一张单回落到「已生成 单号」，多张单必须点出拆了几张、
 * 分别给谁（`orders` 缺失时不猜，退回 `orderCount`）。
 */
export function createSentence(result: {
  replenishNo?: string | null
  created: number
  totalQty: number
  orderCount?: number | null
  orders?: { supplierName?: string | null }[]
}): string {
  const orders = result.orders ?? []
  if ((result.orderCount ?? orders.length) > 1 && orders.length > 0) {
    const names = orders.map(order => order.supplierName?.trim() || '未指定供应商').join('、')
    return `按供应商拆成 ${orders.length} 张补货单（${names}），${result.created} 个 SKU 共 ${result.totalQty} 件`
  }
  if (!result.replenishNo) return '这次没有需要补货的 SKU，未生成补货单'
  return `已生成 ${result.replenishNo}，${result.created} 个 SKU 共 ${result.totalQty} 件`
}

// ---------- 到货回填（M56） ----------

/** 登记到货抽屉的一行草稿。 */
export interface ReceiptDraft {
  orderItemId: number
  skuNo: string
  skuName: string
  /** 建议量（快照） */
  suggestQty: number
  /** 已到件数 */
  arrivedQty: number
  /** 剩余可到件数 */
  remainQty: number
  /** 输入框值：默认按「剩余全部」填，可改成部分 */
  qty: string
}

/** 到货进度文案：'已到 20 / 40 件 · 剩 20 件'。 */
export function arrivalProgressText(order: {
  arrivedQty?: number | null
  totalQty?: number | null
}): string {
  const arrived = Number(order.arrivedQty ?? 0)
  const total = Number(order.totalQty ?? 0)
  const remain = Math.max(total - arrived, 0)
  if (total <= 0) return '—'
  return `已到 ${arrived} / ${total} 件 · 剩 ${remain} 件`
}

/**
 * 到货登记草稿：只列还有剩余可到的行，默认把剩余量填上（一次到齐最常见）。
 *
 * <p>不动原数组，返回新对象，方便抽屉反复打开/取消。
 */
export function receiptDefaults(
  items: Array<{
    id: number
    skuNo?: string | null
    skuName?: string | null
    suggestQty?: number | null
    arrivedQty?: number | null
    remainQty?: number | null
  }>,
): ReceiptDraft[] {
  return items
    .map(item => {
      const suggest = Number(item.suggestQty ?? 0)
      const arrived = Number(item.arrivedQty ?? 0)
      const remain = Math.max(Number(item.remainQty ?? suggest - arrived), 0)
      return {
        orderItemId: item.id,
        skuNo: item.skuNo ?? '',
        skuName: item.skuName ?? '',
        suggestQty: suggest,
        arrivedQty: arrived,
        remainQty: remain,
        qty: remain > 0 ? String(remain) : '',
      }
    })
    .filter(row => row.remainQty > 0)
}

/** 草稿合计件数（空/非法当 0，仅供参考，落库以服务端为准）。 */
export function receiptTotal(drafts: ReceiptDraft[]): number {
  return drafts.reduce((sum, row) => sum + (receiveQtyError(row) ? 0 : Number(row.qty || 0)), 0)
}

/** 单行校验：空值不算错（这一行就是不到），填了就必须是 1~剩余可到的整数。 */
export function receiveQtyError(row: ReceiptDraft): string | null {
  const raw = String(row.qty ?? '').trim()
  if (raw === '') return null
  if (!/^\d+$/.test(raw)) return '只能填正整数'
  const n = Number(raw)
  if (n < 1) return '至少 1 件'
  if (n > row.remainQty) return `最多 ${row.remainQty} 件（超收会被拒）`
  return null
}

/** 是否有可提交的行（至少一行填了合法数量，且没有非法行）。 */
export function canSubmitReceipt(drafts: ReceiptDraft[]): boolean {
  const filled = drafts.filter(row => String(row.qty ?? '').trim() !== '')
  if (filled.length === 0) return false
  return filled.every(row => receiveQtyError(row) === null)
}

/** 提交体：只带填了数的行。 */
export function receiptPayload(drafts: ReceiptDraft[]): Array<{ orderItemId: number; arrivedQty: number }> {
  return drafts
    .filter(row => String(row.qty ?? '').trim() !== '' && receiveQtyError(row) === null)
    .map(row => ({ orderItemId: row.orderItemId, arrivedQty: Number(row.qty) }))
}

/** 登记结果的结论句。 */
export function receiveSentence(result: {
  receiptNo?: string | null
  arrivedQty?: number | null
  order?: { statusLabel?: string | null; arrivedQty?: number | null; totalQty?: number | null }
}): string {
  const no = result.receiptNo ? `${result.receiptNo} 已入库 ${Number(result.arrivedQty ?? 0)} 件` : '到货已登记'
  const order = result.order
  if (!order) return no
  const label = order.statusLabel ?? ''
  const arrived = Number(order.arrivedQty ?? 0)
  const total = Number(order.totalQty ?? 0)
  return `${no}；补货单 ${label}（${arrived} / ${total} 件）`
}

/** 未配置规则的低库存提示句（KPI 卡与参数条共用）。 */
export function noRuleLowSentence(count: number): string {
  if (count <= 0) return '没有「未配规则却已经低库存」的 SKU'
  return `还有 ${count} 个 SKU 可售低于阈值但没配补货参数，建议先补参数`
}
