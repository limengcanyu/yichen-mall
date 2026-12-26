/**
 * 管理端「补货建议」页的纯函数（M55）。
 *
 * <p>只放可单测的计算与文案，不碰 DOM 与请求。<b>建议量在服务端是唯一实现</b>，
 * 这里的 {@link suggestQtyLocal} 只用于规则抽屉里的即时试算，展示口径必须与后端一致
 * （日均为 2 位小数、目标件数向上取整、按起订量向上取整）。
 */

import { amountOf, sumMoney } from './purchaseAmount'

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

// ---------- 到货回填（M56）/ 到货质检（M58） ----------

/** 登记到货抽屉的一行草稿。 */
export interface ReceiptDraft {
  orderItemId: number
  skuNo: string
  skuName: string
  /** 建议量（快照） */
  suggestQty: number
  /** 已到件数（含拒收） */
  arrivedQty: number
  /** 剩余可到件数 */
  remainQty: number
  /**
   * 该 SKU 到货是否需质检（M58）。
   *
   * <p>需检行填「合格 / 让步 / 拒收」三数（实到 = 三数之和），免检行只填 {@link qty}。
   * 两条通道互斥：免检行带三数会被服务端拒绝，需检行缺三数同样会被拒。
   */
  inspectRequired: boolean
  /** 免检行的本次到货件数；需检行留空 */
  qty: string
  /** 需检行的合格件数 */
  qualified: string
  /** 需检行的让步接收件数（让步也入库） */
  conceded: string
  /** 需检行的拒收件数（不入库） */
  rejected: string
  /** 生成时快照的采购成本价（M61，空 = 当时未维护 → 金额算不出来） */
  costPrice?: number | null
}

/** 空串按 0，非纯数字回 NaN（让校验报「只能填 0 或正整数」）。 */
function countOf(value: string | null | undefined): number {
  const raw = String(value ?? '').trim()
  if (raw === '') return 0
  return /^\d+$/.test(raw) ? Number(raw) : Number.NaN
}

/** 到货进度文案：'已到 20 / 40 件 · 剩 20 件'，有拒收时补入库与拒收（M58）。 */
export function arrivalProgressText(order: {
  arrivedQty?: number | null
  totalQty?: number | null
  receivedQty?: number | null
  rejectedQty?: number | null
}): string {
  const arrived = Number(order.arrivedQty ?? 0)
  const total = Number(order.totalQty ?? 0)
  if (total <= 0) return '—'
  const remain = Math.max(total - arrived, 0)
  const rejected = Number(order.rejectedQty ?? 0)
  if (rejected > 0) {
    const received = Number(order.receivedQty ?? arrived)
    return `已到 ${arrived} / ${total} 件 · 入库 ${received} · 拒 ${rejected} · 剩 ${remain} 件`
  }
  return `已到 ${arrived} / ${total} 件 · 剩 ${remain} 件`
}

/**
 * 到货登记草稿：只列还有剩余可到的行，默认把剩余量填上（一次到齐最常见）。
 *
 * <p>需检行默认「合格 = 剩余、让步 0、拒收 0」——全合格是绝大多数到货的结论，
 * 真验收时只改拒收/让步两个格子。不动原数组，返回新对象，方便抽屉反复打开/取消。
 */
export function receiptDefaults(
  items: Array<{
    id: number
    skuNo?: string | null
    skuName?: string | null
    suggestQty?: number | null
    arrivedQty?: number | null
    remainQty?: number | null
    inspectRequired?: number | null
    costPrice?: number | null
  }>,
): ReceiptDraft[] {
  return items
    .map(item => {
      const suggest = Number(item.suggestQty ?? 0)
      const arrived = Number(item.arrivedQty ?? 0)
      const remain = Math.max(Number(item.remainQty ?? suggest - arrived), 0)
      const inspect = Number(item.inspectRequired ?? 0) === 1
      return {
        orderItemId: item.id,
        skuNo: item.skuNo ?? '',
        skuName: item.skuName ?? '',
        suggestQty: suggest,
        arrivedQty: arrived,
        remainQty: remain,
        inspectRequired: inspect,
        qty: !inspect && remain > 0 ? String(remain) : '',
        qualified: inspect && remain > 0 ? String(remain) : '',
        conceded: inspect && remain > 0 ? '0' : '',
        rejected: inspect && remain > 0 ? '0' : '',
        costPrice: item.costPrice == null ? null : Number(item.costPrice),
      }
    })
    .filter(row => row.remainQty > 0)
}

/** 单行本次实到件数：免检行取 qty，需检行 = 合格 + 让步 + 拒收（空按 0，非法回 NaN）。 */
export function arrivedOf(row: ReceiptDraft): number {
  if (!row.inspectRequired) {
    return String(row.qty ?? '').trim() === '' ? 0 : countOf(row.qty)
  }
  return countOf(row.qualified) + countOf(row.conceded) + countOf(row.rejected)
}

/** 单行本次入库件数：免检行就是本次到货；需检行只算合格 + 让步（拒收从不上架）。 */
export function receivedOf(row: ReceiptDraft): number {
  if (!row.inspectRequired) return arrivedOf(row)
  return countOf(row.qualified) + countOf(row.conceded)
}

/** 单行本次拒收件数：只有需检行会有（免检没有拆数，无从拒收）。 */
export function rejectedOf(row: ReceiptDraft): number {
  return row.inspectRequired ? countOf(row.rejected) : 0
}

/** 抽屉里的金额预估：入库金额 / 拒收金额，任一合法有量行缺价则该项为空。 */
export interface ReceiptAmounts {
  received: number | null
  rejected: number | null
  /** 缺成本价的行数 */
  missing: number
}

/**
 * 到货金额预估（M61）：只算「校验通过且本次有量」的行，真实金额以服务端返回为准。
 *
 * <p>入库金额与拒收金额分开算：拒收件从未入库，是损失参考，不与入库金额相加。
 */
export function receiptAmounts(drafts: ReceiptDraft[]): ReceiptAmounts {
  const received: Array<number | null> = []
  const rejected: Array<number | null> = []
  let missing = 0
  for (const row of drafts) {
    if (receiptRowError(row) !== null) continue
    const arrived = arrivedOf(row)
    if (!(arrived > 0)) continue
    if (row.costPrice == null) missing += 1
    received.push(amountOf(receivedOf(row), row.costPrice))
    if (rejectedOf(row) > 0) rejected.push(amountOf(rejectedOf(row), row.costPrice))
  }
  return { received: sumMoney(received).total, rejected: sumMoney(rejected).total, missing }
}

/** 免检行校验：空值不算错（这一行就是不到），填了就必须是 1~剩余可到的整数。 */
export function receiveQtyError(row: ReceiptDraft): string | null {
  const raw = String(row.qty ?? '').trim()
  if (raw === '') return null
  if (!/^\d+$/.test(raw)) return '只能填正整数'
  const n = Number(raw)
  if (n < 1) return '至少 1 件'
  if (n > row.remainQty) return `最多 ${row.remainQty} 件（超收会被拒）`
  return null
}

/**
 * 需检行校验（M58）：三数全空表示「这一行暂时不到」；填了就必须都是 0 或正整数，
 * 且合计 1~剩余可到。合计即本次实到，所以「三数和 = 本次到货」由输入形态天然保证。
 */
export function inspectError(row: ReceiptDraft): string | null {
  if (!row.inspectRequired) return null
  const cells = [row.qualified, row.conceded, row.rejected].map(v => String(v ?? '').trim())
  if (cells.every(v => v === '')) return null
  // 留空的格子按 0 算（只填合格、让步与拒收留空是常态）
  if (!cells.every(v => v === '' || /^\d+$/.test(v))) return '只能填 0 或正整数'
  const total = cells.reduce((sum, v) => sum + Number(v), 0)
  if (total < 1) return '合格 + 让步 + 拒收合计至少 1 件'
  if (total > row.remainQty) return `合计最多 ${row.remainQty} 件（超收会被拒）`
  return null
}

/** 单行校验入口：需检行走三数、免检行走单值。 */
export function receiptRowError(row: ReceiptDraft): string | null {
  return row.inspectRequired ? inspectError(row) : receiveQtyError(row)
}

/** 抽屉合计：本次到货 / 入库 / 拒收（都只算合法且有量的行，落库仍以服务端为准）。 */
export interface ReceiptTotals {
  rows: number
  arrived: number
  received: number
  rejected: number
}

/** 草稿合计（空/非法行忽略）。 */
export function receiptTotals(drafts: ReceiptDraft[]): ReceiptTotals {
  const totals: ReceiptTotals = { rows: 0, arrived: 0, received: 0, rejected: 0 }
  for (const row of drafts) {
    if (receiptRowError(row) !== null) continue
    const arrived = arrivedOf(row)
    if (!(arrived > 0)) continue
    totals.rows += 1
    totals.arrived += arrived
    totals.received += receivedOf(row)
    totals.rejected += rejectedOf(row)
  }
  return totals
}

/** 本次实到合计（旧口径，等价 `receiptTotals().arrived`）。 */
export function receiptTotal(drafts: ReceiptDraft[]): number {
  return receiptTotals(drafts).arrived
}

/** 是否有可提交的行（至少一行有合法数量，且没有任何一行非法）。 */
export function canSubmitReceipt(drafts: ReceiptDraft[]): boolean {
  if (drafts.some(row => receiptRowError(row) !== null)) return false
  return receiptTotals(drafts).rows > 0
}

/** 提交体：只带合法且有量的行；需检行按需带三数，免检行不带（带了会被服务端拒绝）。 */
export function receiptPayload(drafts: ReceiptDraft[]): Array<{
  orderItemId: number
  arrivedQty: number
  qualifiedQty?: number
  concededQty?: number
  rejectedQty?: number
}> {
  return drafts
    .filter(row => receiptRowError(row) === null && arrivedOf(row) > 0)
    .map(row => {
      const arrivedQty = arrivedOf(row)
      if (!row.inspectRequired) return { orderItemId: row.orderItemId, arrivedQty }
      return {
        orderItemId: row.orderItemId,
        arrivedQty,
        qualifiedQty: countOf(row.qualified),
        concededQty: countOf(row.conceded),
        rejectedQty: countOf(row.rejected),
      }
    })
}

/** 登记结果的结论句（M58 起区分入库与拒收）。 */
export function receiveSentence(result: {
  receiptNo?: string | null
  arrivedQty?: number | null
  receivedQty?: number | null
  rejectedQty?: number | null
  order?: { statusLabel?: string | null; arrivedQty?: number | null; totalQty?: number | null }
}): string {
  const arrived = Number(result.arrivedQty ?? 0)
  const received = Number(result.receivedQty ?? arrived)
  const rejected = Number(result.rejectedQty ?? 0)
  const amount = rejected > 0
    ? `已到 ${arrived} 件（入库 ${received}、拒收 ${rejected}）`
    : `已入库 ${received} 件`
  const no = result.receiptNo
    ? `${result.receiptNo} ${amount}`
    : rejected > 0 ? `到货已登记（入库 ${received}、拒收 ${rejected}）` : '到货已登记'
  const order = result.order
  if (!order) return no
  const label = order.statusLabel ?? ''
  const orderArrived = Number(order.arrivedQty ?? 0)
  const total = Number(order.totalQty ?? 0)
  return `${no}；补货单 ${label}（${orderArrived} / ${total} 件）`
}

/** 检验结论（与后端 ReceiptItemView.conclusionOf 同口径）：1 全合格 2 含让步 3 部分拒收 4 全拒收。 */
export function conclusionOf(
  qualified: number | null | undefined,
  conceded: number | null | undefined,
  rejected: number | null | undefined,
): number {
  const q = Number(qualified ?? 0)
  const c = Number(conceded ?? 0)
  const r = Number(rejected ?? 0)
  if (r > 0) return q + c === 0 ? 4 : 3
  return c > 0 ? 2 : 1
}

/** 结论文案（后端已下发 conclusionLabel，旧数据或前端现算时用这份）。 */
export function conclusionText(conclusion: number | null | undefined): string {
  if (conclusion === 1) return '全合格'
  if (conclusion === 2) return '含让步'
  if (conclusion === 3) return '部分拒收'
  if (conclusion === 4) return '全拒收'
  return ''
}

/** 结论色：全合格绿、含让步/部分拒收黄、全拒收红。 */
export function conclusionTone(conclusion: number | null | undefined): 'ok' | 'warn' | 'danger' {
  if (conclusion === 1) return 'ok'
  if (conclusion === 4) return 'danger'
  return 'warn'
}

/** 到货记录一行明细的摘要：'SP000100-1000 × 7 件（入库 5 / 拒 2）'。 */
export function receiptLineText(line: {
  skuNo?: string | null
  skuName?: string | null
  arrivedQty?: number | null
  qualifiedQty?: number | null
  concededQty?: number | null
  rejectedQty?: number | null
  conclusion?: number | null
  conclusionLabel?: string | null
}): string {
  const name = line.skuNo || line.skuName || '未知规格'
  const arrived = Number(line.arrivedQty ?? 0)
  const conclusion = line.conclusion ?? conclusionOf(line.qualifiedQty, line.concededQty, line.rejectedQty)
  const label = line.conclusionLabel || conclusionText(conclusion)
  if (conclusion === 1 || !label) return `${name} × ${arrived} 件`
  if (conclusion === 2) {
    return `${name} × ${arrived} 件（合格 ${Number(line.qualifiedQty ?? 0)} / 让步 ${Number(line.concededQty ?? 0)}）`
  }
  if (conclusion === 3) {
    const received = Number(line.qualifiedQty ?? 0) + Number(line.concededQty ?? 0)
    return `${name} × ${arrived} 件（入库 ${received} / 拒 ${Number(line.rejectedQty ?? 0)}）`
  }
  return `${name} × ${arrived} 件（${label}）`
}

/** 未配置规则的低库存提示句（KPI 卡与参数条共用）。 */
export function noRuleLowSentence(count: number): string {
  if (count <= 0) return '没有「未配规则却已经低库存」的 SKU'
  return `还有 ${count} 个 SKU 可售低于阈值但没配补货参数，建议先补参数`
}
