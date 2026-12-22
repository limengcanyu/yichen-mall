/**
 * 结算与订单的活动展示（M30）：活动文案、金额行标签与「再买 ¥X 可享…」提示的纯函数。
 *
 * <p>金额一律以 `/api/orders/estimate` 为准；这里只做排版与差额文案，
 * **不本地算活动减免**（命中哪条活动、减多少都由服务端决定）。
 */

export interface PromotionRuleView {
  promotionId?: number | null
  name?: string | null
  tierThreshold?: number | string | null
  discount?: number | string | null
  text?: string | null
}

export interface PromotionTierView {
  thresholdAmount?: number | string | null
  discountAmount?: number | string | null
  text?: string | null
}

export interface PromotionView {
  id?: number
  name?: string
  tiers?: PromotionTierView[]
}

export interface NextTier {
  text: string
  threshold: number
  gap: number
}

function num(value: number | string | null | undefined): number {
  const n = Number(value ?? 0)
  return Number.isFinite(n) ? Number(n.toFixed(2)) : 0
}

function trim(value: number): string {
  return String(Number(value.toFixed(2)))
}

/** 活动文案：优先服务端 `text`（如「满 200 减 30」），否则按门槛与减免兜底。 */
export function promotionTextOf(rule: PromotionRuleView | null | undefined): string {
  if (!rule) return ''
  if (rule.text) return rule.text
  const threshold = num(rule.tierThreshold)
  const discount = num(rule.discount)
  if (threshold <= 0 || discount <= 0) return ''
  return `满 ${trim(threshold)} 减 ${trim(discount)}`
}

/** 金额行标签：活动名，缺省「满减活动」。 */
export function promotionRowLabel(rule: PromotionRuleView | null | undefined): string {
  return rule?.name || '满减活动'
}

/**
 * 离下一个档位还差多少：在所有进行中活动里找「门槛 > 商品额」的最低一档。
 *
 * <p>商品额已经命中某档时返回 null——此时页面应展示「已享…」，不需要再提示差额。
 */
export function nextTierOf(
  totalAmount: number | string | null | undefined,
  promotions: PromotionView[] | null | undefined,
): NextTier | null {
  const total = num(totalAmount)
  if (!promotions || promotions.length === 0) return null
  let best: NextTier | null = null
  for (const promotion of promotions) {
    for (const tier of promotion.tiers || []) {
      const threshold = num(tier.thresholdAmount)
      if (threshold <= total) continue
      const gap = Number((threshold - total).toFixed(2))
      const text = tier.text || `满 ${trim(threshold)} 减 ${trim(num(tier.discountAmount))}`
      if (!best || threshold < best.threshold) {
        best = { text, threshold, gap }
      }
    }
  }
  return best
}

/**
 * 结算页活动提示：
 * - 已命中档位 → 「已享满 200 减 30」
 * - 未命中但有更高档位 → 「再买 ¥40 可享「满 200 减 30」」
 * - 没有进行中的活动 → 空串（页面不渲染提示行）
 */
export function promotionNotice(
  rule: PromotionRuleView | null | undefined,
  totalAmount: number | string | null | undefined,
  promotions: PromotionView[] | null | undefined,
): string {
  const text = promotionTextOf(rule)
  if (text) return `已享${text}`
  const next = nextTierOf(totalAmount, promotions)
  if (!next) return ''
  return `再买 ¥${trim(next.gap)} 可享「${next.text}」`
}

/** 提交栏「已省」：限时折扣 + 活动 + 券 + 积分抵扣的合计减免，均为服务端返回值。 */
export function savedTextOf(
  promotionAmount: number | string | null | undefined,
  couponAmount: number | string | null | undefined,
  discountAmount: number | string | null | undefined = 0,
  pointsAmount: number | string | null | undefined = 0,
): string {
  const saved = num(promotionAmount) + num(couponAmount) + num(discountAmount) + num(pointsAmount)
  return saved > 0 ? `已省 ¥${trim(saved)}` : ''
}
