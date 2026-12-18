/** 首页运营位：无配图时的兜底渐变、点击去向解析、接口数据清洗 */

export interface BannerItem {
  id?: number
  title: string
  subtitle?: string
  imageUrl?: string
  linkType?: string
  linkTarget?: number
}

/** 接口为空或失败时展示的默认三条（与旧版硬编码一致，保证首屏不白） */
export const FALLBACK_BANNERS: BannerItem[] = [
  { title: '易用的电商底座', subtitle: '简易 · 变易 · 不易' },
  { title: '新品上架', subtitle: '发现生活好物' },
  { title: '限时特惠', subtitle: '精选商品 放心购' },
]

const GRADIENTS = [
  'linear-gradient(135deg,#6366f1,#4338ca)',
  'linear-gradient(135deg,#f97316,#ef4444)',
  'linear-gradient(135deg,#0ea5e9,#2563eb)',
  'linear-gradient(135deg,#10b981,#059669)',
  'linear-gradient(135deg,#ec4899,#db2777)',
]

/** 按索引取兜底渐变，越界循环 */
export function bannerBg(index: number): string {
  if (!Number.isFinite(index) || index < 0) return GRADIENTS[0]
  return GRADIENTS[index % GRADIENTS.length]
}

/**
 * 清洗接口数据：丢掉没有标题或类型非法的项；一条都没剩下时回退默认三条，
 * 避免后台配错或接口挂掉导致首页空一块。
 */
export function normalizeBanners(raw: unknown): BannerItem[] {
  const list = Array.isArray(raw) ? raw : []
  const items: BannerItem[] = []
  for (const entry of list) {
    if (!entry || typeof entry !== 'object') continue
    const item = entry as Record<string, unknown>
    const title = typeof item.title === 'string' ? item.title.trim() : ''
    if (!title) continue
    const linkType = typeof item.linkType === 'string' ? item.linkType.toUpperCase() : 'NONE'
    items.push({
      id: typeof item.id === 'number' ? item.id : undefined,
      title,
      subtitle:
        typeof item.subtitle === 'string' && item.subtitle.trim()
          ? item.subtitle.trim()
          : undefined,
      imageUrl:
        typeof item.imageUrl === 'string' && item.imageUrl.trim()
          ? item.imageUrl.trim()
          : undefined,
      linkType,
      linkTarget: typeof item.linkTarget === 'number' ? item.linkTarget : undefined,
    })
  }
  return items.length ? items : FALLBACK_BANNERS
}

/** 点击去向：不跳转返回 null，目标缺失也当不跳转，避免跳到不存在的商品 */
export function bannerRoute(
  banner: BannerItem,
): { path: string; query?: Record<string, string> } | null {
  const type = (banner.linkType || 'NONE').toUpperCase()
  const target = banner.linkTarget
  if (typeof target !== 'number' || target <= 0) return null
  if (type === 'PRODUCT') return { path: `/product/${target}` }
  if (type === 'CATEGORY') return { path: '/category', query: { id: String(target) } }
  return null
}
