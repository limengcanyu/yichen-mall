/**
 * 限时折扣展示（M31）：倒计时文案、划线原价判定与「已省」提示的纯函数。
 *
 * <p>成交价一律以服务端返回值（SKU `price` / 订单 `discountAmount`）为准，
 * 这里只做排版与倒计时，不本地推算命中哪条活动。
 */

export interface FlashItemView {
  skuId: number
  skuName?: string | null
  spuId?: number | null
  spuName?: string | null
  originPrice?: number | string | null
  promoPrice?: number | string | null
}

export interface FlashSaleView {
  id?: number
  name?: string | null
  startTime?: string | null
  endTime?: string | null
  items?: FlashItemView[]
}

/** 首页横条一行：活动名 + 结束时间 + 明细。 */
export interface FlashLineView extends FlashItemView {
  saleId?: number
  saleName?: string
  endTime?: string | null
}

const MINUTE = 60 * 1000
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? n : 0
}

function trim(value: number): string {
  return String(Number(value.toFixed(2)))
}

/** 距离结束还剩多少毫秒；解析不了按 0（已结束）处理。 */
export function remainingMs(endTime: string | null | undefined, now = Date.now()): number {
  if (!endTime) return 0
  const end = new Date(String(endTime).replace(' ', 'T')).getTime()
  if (!Number.isFinite(end)) return 0
  return Math.max(0, end - now)
}

/**
 * 倒计时文案：
 * - 已结束 → 「已结束」
 * - 超过 99 天 → 「进行中」（长期活动不做天级倒计时）
 * - 满 1 天 → 「距结束 2 天 3 小时」
 * - 满 1 小时 → 「距结束 3 小时 12 分」
 * - 其余 → 「距结束 12 分 05 秒」
 */
export function countdownText(endTime: string | null | undefined, now = Date.now()): string {
  const left = remainingMs(endTime, now)
  if (left <= 0) return '已结束'
  if (left >= 100 * DAY) return '进行中'
  if (left >= DAY) {
    const days = Math.floor(left / DAY)
    const hours = Math.floor((left % DAY) / HOUR)
    return `距结束 ${days} 天 ${hours} 小时`
  }
  if (left >= HOUR) {
    const hours = Math.floor(left / HOUR)
    const minutes = Math.floor((left % HOUR) / MINUTE)
    return `距结束 ${hours} 小时 ${minutes} 分`
  }
  const minutes = Math.floor(left / MINUTE)
  const seconds = Math.floor((left % MINUTE) / 1000)
  return `距结束 ${minutes} 分 ${String(seconds).padStart(2, '0')} 秒`
}

/** 最后 2 小时内算「即将结束」，页面可加醒目样式。 */
export function endingSoon(endTime: string | null | undefined, now = Date.now(), within = 2 * HOUR): boolean {
  const left = remainingMs(endTime, now)
  return left > 0 && left <= within
}

/** 原价高于成交价才画划线，同价或缺失不画（避免出现「原价 = 现价」的假折扣）。 */
export function hasDiscount(
  originPrice: number | string | null | undefined,
  price: number | string | null | undefined,
): boolean {
  return num(originPrice) > num(price) + 0.001
}

/** 单件省额（原价 − 成交价，负数按 0）。 */
export function savingOf(
  originPrice: number | string | null | undefined,
  price: number | string | null | undefined,
): number {
  const save = num(originPrice) - num(price)
  return save > 0 ? Number(save.toFixed(2)) : 0
}

/** 「已省 ¥200」；不省时返回空串，页面不渲染。 */
export function savingLabel(
  originPrice: number | string | null | undefined,
  price: number | string | null | undefined,
): string {
  const save = savingOf(originPrice, price)
  return save > 0 ? `已省 ¥${trim(save)}` : ''
}

/** 首页横条：把各活动明细摊平，按结束时间升序（最急的先展示）。 */
export function flashLinesOf(
  sales: FlashSaleView[] | null | undefined,
  now = Date.now(),
): FlashLineView[] {
  if (!sales || sales.length === 0) return []
  const lines: FlashLineView[] = []
  for (const sale of sales) {
    if (remainingMs(sale.endTime, now) <= 0) continue
    for (const item of sale.items || []) {
      if (!hasDiscount(item.originPrice, item.promoPrice)) continue
      lines.push({
        ...item,
        saleId: sale.id,
        saleName: sale.name || '限时折扣',
        endTime: sale.endTime,
      })
    }
  }
  return lines.sort((a, b) => (a.endTime || '').localeCompare(b.endTime || ''))
}

/** 横条标题：第一条活动的名字，没有活动给空串。 */
export function flashTitleOf(sales: FlashSaleView[] | null | undefined): string {
  const sale = sales?.[0]
  return sale?.name || (sales && sales.length ? '限时折扣' : '')
}
