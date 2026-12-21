/**
 * 管理端限时折扣的纯函数（M31）：行内校验、明细摘要、买家视角预览文案、提交载荷。
 *
 * <p>与后端 {@code FlashSaleService} 同口径：促销价 0.01 起且必须低于 SKU 原价、一条活动 1~50 个规格、
 * 同活动规格不重复。页面不自己算成交价——成交价一律看列表/购物车/试算接口。
 */

export interface FlashItemLike {
  skuId?: number | null
  skuName?: string | null
  spuId?: number | null
  spuName?: string | null
  price?: number | string | null
  originPrice?: number | string | null
  promoPrice?: number | string | null
  quantity?: number
}

export interface FlashSaleRowLike {
  id?: number
  name?: string
  startTime?: string
  endTime?: string
  enabled?: number
  sortNo?: number
  state?: string
  stateText?: string
  itemCount?: number
  items?: FlashItemLike[]
}

/** 抽屉里正在编辑的一行：SKU 原价 + 待提交促销价（null 表示还没填）。 */
export interface DraftItem {
  skuId: number
  skuName: string
  spuId: number
  spuName: string
  originPrice: number
  promoPrice: number | null
}

export const MAX_ITEMS = 50
export const MIN_PROMO_PRICE = 0.01

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n : 0
}

/** 去尾 0：1299.00 → 1299，8.50 → 8.5。 */
export function trimNumber(value: number | string | null | undefined): string {
  return String(Number(num(value).toFixed(2)))
}

/** 原价与促销价（后端字段 originPrice / promoPrice 兼容）。 */
export function originPriceOf(item: FlashItemLike): number {
  return num(item.originPrice ?? item.price)
}

/**
 * 单行促销价校验：返回第一条错误文案，合法返回空串。
 *
 * <p>「等于原价」「高于原价」都算错误——后端同样拒绝，避免买家看到同价划线。
 */
export function promoErrorOf(promoPrice: number | string | null | undefined, originPrice: number | string | null | undefined): string {
  if (promoPrice === null || promoPrice === undefined || promoPrice === '') return '请填写促销价'
  const promo = num(promoPrice)
  const origin = num(originPrice)
  if (promo < MIN_PROMO_PRICE) return `促销价至少 ${MIN_PROMO_PRICE} 元`
  if (promo >= origin) return `促销价需低于原价 ${trimNumber(origin)} 元`
  return ''
}

/** 明细汇总校验：条数、重复规格、逐行促销价；返回第一条错误文案。 */
export function itemsErrorOf(items: DraftItem[] | undefined): string {
  if (!items || items.length === 0) return '请至少选择一个商品规格'
  if (items.length > MAX_ITEMS) return `一条活动最多 ${MAX_ITEMS} 个商品规格`
  const seen = new Set<number>()
  for (let i = 0; i < items.length; i += 1) {
    const item = items[i]
    if (seen.has(item.skuId)) return `「${item.skuName}」重复选择`
    seen.add(item.skuId)
    const error = promoErrorOf(item.promoPrice, item.originPrice)
    if (error) return `「${item.skuName}」${error}`
  }
  return ''
}

/** 单行省额：原价 − 促销价，非法价格返回 0。 */
export function savingOf(promoPrice: number | string | null | undefined, originPrice: number | string | null | undefined): number {
  if (promoPrice === null || promoPrice === undefined || promoPrice === '') return 0
  const save = num(originPrice) - num(promoPrice)
  return save > 0 ? Number(save.toFixed(2)) : 0
}

/** 行折扣文案：省 200 元 / 省 0 元（未填促销价时为空串）。 */
export function savingTextOf(promoPrice: number | string | null | undefined, originPrice: number | string | null | undefined): string {
  if (promoPrice === null || promoPrice === undefined || promoPrice === '') return ''
  return `省 ${trimNumber(savingOf(promoPrice, originPrice))} 元`
}

/** 列表行摘要：3 个规格 · 最低 1299 元起；没有明细时给占位文案。 */
export function summaryOf(row: FlashSaleRowLike): string {
  const items = row.items || []
  const count = row.itemCount ?? items.length
  if (!count || items.length === 0) return '未配置商品'
  const lowest = Math.min(...items.map(item => num(item.promoPrice)))
  return `${count} 个规格 · 最低 ${trimNumber(lowest)} 元起`
}

/** 预览卡片：把第一行明细渲染成「划线原价 + 促销价」，空明细返回占位。 */
export function previewTextOf(items: DraftItem[] | FlashItemLike[] | undefined): string {
  if (!items || items.length === 0) return '未配置商品'
  const first = items[0]
  const promo = first.promoPrice
  const origin = originPriceOf(first)
  const name = first.skuName || '商品规格'
  if (promo === null || promo === undefined || promo === '') return `${name} ¥${trimNumber(origin)}`
  return `${name} ¥${trimNumber(origin)} → ¥${trimNumber(promo)}`
}

/** 提交载荷：名称去空白、明细只提交 skuId 与两位小数促销价、时间原样（后端再校验时间窗与重叠）。 */
export function toPayload(form: {
  name: string
  startTime: string
  endTime: string
  enabled: boolean | number
  sortNo?: number
  items: DraftItem[]
}): {
  name: string
  startTime: string
  endTime: string
  enabled: number
  sortNo?: number
  items: { skuId: number; promoPrice: number }[]
} {
  return {
    name: (form.name || '').trim(),
    startTime: form.startTime,
    endTime: form.endTime,
    enabled: form.enabled ? 1 : 0,
    sortNo: form.sortNo,
    items: (form.items || []).map(item => ({
      skuId: item.skuId,
      promoPrice: Number(num(item.promoPrice).toFixed(2)),
    })),
  }
}

/** 默认促销价：原价打 9 折并留两位小数，最低 0.01（编辑器里通常只需微调）。 */
export function suggestedPromoPrice(originPrice: number | string | null | undefined): number {
  const origin = num(originPrice)
  const suggested = Number((origin * 0.9).toFixed(2))
  return suggested >= MIN_PROMO_PRICE ? suggested : MIN_PROMO_PRICE
}
