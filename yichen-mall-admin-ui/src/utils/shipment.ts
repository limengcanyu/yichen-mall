/** 常用快递：发货弹层下拉候选，允许商家直接输入其它承运商 */
export const SHIP_COMPANIES = [
  '顺丰速运',
  '京东物流',
  '中通快递',
  '圆通速递',
  '韵达快递',
  '申通快递',
  '极兔速递',
  '邮政 EMS',
  '德邦快递',
]

export interface ShipInputResult {
  ok: boolean
  message?: string
  company?: string
  trackingNo?: string
}

/**
 * 校验发货输入：公司非空且 ≤32 字；单号去空白转大写，4–64 位，仅字母数字与短横线。
 * 与后端 OrderService.ship 的口径保持一致，前端只做拦截提示，最终以后端为准。
 */
export function validateShipInput(company: string, trackingNo: string): ShipInputResult {
  const name = String(company ?? '').trim()
  if (!name) return { ok: false, message: '请填写快递公司' }
  if (name.length > 32) return { ok: false, message: '快递公司名称过长' }
  const no = String(trackingNo ?? '')
    .trim()
    .replace(/\s+/g, '')
    .toUpperCase()
  if (!no) return { ok: false, message: '请填写运单号' }
  if (no.length < 4) return { ok: false, message: '运单号至少 4 位' }
  if (no.length > 64 || !/^[A-Z0-9-]+$/.test(no)) {
    return { ok: false, message: '运单号只能包含字母、数字与短横线' }
  }
  return { ok: true, company: name, trackingNo: no }
}

/** 发货信息展示：`公司 · 单号`，缺值回退空串由调用方显示占位符 */
export function shipSummary(company?: string, trackingNo?: string): string {
  const c = String(company ?? '').trim()
  const n = String(trackingNo ?? '').trim()
  if (!c && !n) return ''
  return [c, n].filter(Boolean).join(' · ')
}

/** 订单明细的可发件数：数量 = 下单件数 − 包裹里已发件数（历史订单无包裹行按整单已发处理） */
export interface ShipLine {
  orderItemId: number
  skuName: string
  quantity: number
  shipped: number
  remaining: number
}

/** 包裹明细（结构对齐后端 packages[].items） */
export interface PackageItemBrief {
  orderItemId?: number | null
  quantity?: number | null
}

export interface PackageBrief {
  seq?: number
  company?: string
  trackingNo?: string
  itemCount?: number | null
  legacy?: boolean
  items?: PackageItemBrief[]
}

/**
 * 把订单明细与包裹拼成发货弹层的逐行数据：已发件数按包裹明细累加，
 * 剩余 0 的行置灰不可再发。没有 packages 但有 shipNo 的历史订单视为整单已发。
 */
export function buildShipLines(
  items: any[],
  packages?: PackageBrief[] | null,
  legacyShipped = false,
): ShipLine[] {
  const shipped = new Map<number, number>()
  for (const pack of packages ?? []) {
    for (const row of pack?.items ?? []) {
      const id = Number(row?.orderItemId)
      if (!Number.isFinite(id)) continue
      shipped.set(id, (shipped.get(id) ?? 0) + Number(row?.quantity ?? 0))
    }
  }
  return (items ?? []).map(item => {
    const id = Number(item?.id)
    const quantity = Number(item?.quantity ?? 0)
    const sent = legacyShipped ? quantity : (shipped.get(id) ?? 0)
    return {
      orderItemId: id,
      skuName: String(item?.skuName ?? ''),
      quantity,
      shipped: sent,
      remaining: Math.max(0, quantity - sent),
    }
  })
}

/** 发货弹层默认发货量：剩余全部（一次发完） */
export function defaultSends(lines: ShipLine[]): Record<number, number> {
  const sends: Record<number, number> = {}
  for (const line of lines) sends[line.orderItemId] = line.remaining
  return sends
}

/** 按填写的数量组装 items：0 件跳过，超过剩余截断到剩余；总量为 0 时返回空数组由调用方提示 */
export function buildSendItems(
  lines: ShipLine[],
  sends: Record<number, number>,
): { orderItemId: number; quantity: number }[] {
  const items: { orderItemId: number; quantity: number }[] = []
  for (const line of lines) {
    const want = Math.floor(Number(sends[line.orderItemId] ?? 0))
    if (!Number.isFinite(want) || want <= 0) continue
    const quantity = Math.min(want, line.remaining)
    if (quantity > 0) items.push({ orderItemId: line.orderItemId, quantity })
  }
  return items
}

/** 本次发货总件数 */
export function sendTotal(items: { quantity: number }[]): number {
  return items.reduce((sum, item) => sum + Number(item.quantity ?? 0), 0)
}

/** 列表「发货信息」列文案：多包裹显示「顺丰速运 等 2 个包裹」，单包裹只给公司 */
export function shipCellCompany(company?: string, packageCount?: number): string {
  const name = String(company ?? '').trim()
  const count = Number(packageCount ?? 0)
  if (count > 1) return `${name || '包裹'} 等 ${count} 个包裹`
  return name
}

/** 发货进度文案：`已发 1/3 件` */
export function shipProgressText(shipped?: number, total?: number): string {
  const sent = Math.max(0, Number(shipped ?? 0))
  const all = Math.max(0, Number(total ?? 0))
  return `已发 ${sent}/${all} 件`
}
