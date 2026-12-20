/** 搜索与筛选的参数构造与价格区间解析（与后端 /api/mall/spus 口径一致，纯函数便于单测）。 */

export const CATALOG_PAGE_SIZE = 20

export interface CatalogFilterState {
  sort: string
  minPrice: number | null
  maxPrice: number | null
}

export const DEFAULT_FILTER: CatalogFilterState = {
  sort: 'newest',
  minPrice: null,
  maxPrice: null,
}

export const CATALOG_SORT_OPTIONS = [
  { value: 'newest', label: '综合' },
  { value: 'sales', label: '销量' },
  { value: 'priceAsc', label: '价格从低到高' },
  { value: 'priceDesc', label: '价格从高到低' },
]

/** 未知排序值一律回落「综合」，与后端「未知值按默认处理」保持一致。 */
export function normalizeSort(sort?: string | null): string {
  const value = (sort || '').trim()
  return CATALOG_SORT_OPTIONS.some((o) => o.value === value) ? value : 'newest'
}

export function normalizeKeyword(keyword?: string | null): string {
  return (keyword || '').trim()
}

interface PriceRangeResult {
  minPrice: number | null
  maxPrice: number | null
  error: string
}

function parseOnePrice(raw: unknown): number | null | 'invalid' {
  if (raw === null || raw === undefined) return null
  const text = String(raw).trim()
  if (!text) return null
  if (text.startsWith('-')) return 'invalid'
  if (!/^\d+(\.\d{1,2})?$/.test(text)) return 'invalid'
  return Number(text)
}

/** 解析价格区间输入：允许只填一端；负值、非数字、下限高于上限都给中文提示。 */
export function parsePriceRange(minRaw: unknown, maxRaw: unknown): PriceRangeResult {
  const invalid: PriceRangeResult = { minPrice: null, maxPrice: null, error: '价格请填写数字，最多两位小数' }
  const min = parseOnePrice(minRaw)
  const max = parseOnePrice(maxRaw)
  if (min === 'invalid' || max === 'invalid') {
    const negative = [minRaw, maxRaw].some(
      (raw) => raw !== null && raw !== undefined && String(raw).trim().startsWith('-'),
    )
    return negative ? { minPrice: null, maxPrice: null, error: '价格不能为负数' } : invalid
  }
  if (min !== null && max !== null && min > max) {
    return { minPrice: null, maxPrice: null, error: '最低价不能高于最高价' }
  }
  return { minPrice: min, maxPrice: max, error: '' }
}

/** 组装请求参数：空值不传，排序始终显式传（便于服务端与日志排查）。 */
export function buildCatalogParams(
  input: Partial<CatalogFilterState> & { keyword?: string; categoryId?: number | null },
  pageNo = 1,
): Record<string, unknown> {
  const params: Record<string, unknown> = {
    pageNo,
    pageSize: CATALOG_PAGE_SIZE,
    sort: normalizeSort(input.sort),
  }
  const keyword = normalizeKeyword(input.keyword)
  if (keyword) params.keyword = keyword
  if (input.categoryId) params.categoryId = input.categoryId
  if (input.minPrice !== null && input.minPrice !== undefined) params.minPrice = input.minPrice
  if (input.maxPrice !== null && input.maxPrice !== undefined) params.maxPrice = input.maxPrice
  return params
}

/** 筛选条上展示的价格区间文案，空区间返回空串。 */
export function formatPriceRange(min: number | null, max: number | null): string {
  if (min !== null && max !== null) return `¥${min}–¥${max}`
  if (min !== null) return `¥${min} 以上`
  if (max !== null) return `¥${max} 以下`
  return ''
}

export function hasMore(loaded: number, total: number): boolean {
  return loaded < total
}
