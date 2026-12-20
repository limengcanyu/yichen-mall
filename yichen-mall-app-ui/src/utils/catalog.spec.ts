import { describe, expect, it } from 'vitest'
import {
  DEFAULT_FILTER,
  buildCatalogParams,
  formatPriceRange,
  hasMore,
  normalizeKeyword,
  normalizeSort,
  parsePriceRange,
} from './catalog'

describe('normalizeSort', () => {
  it('保留合法排序值', () => {
    expect(normalizeSort('sales')).toBe('sales')
    expect(normalizeSort(' priceAsc ')).toBe('priceAsc')
    expect(normalizeSort('priceDesc')).toBe('priceDesc')
  })

  it('未知值与空值回落综合', () => {
    expect(normalizeSort('priceHigh')).toBe('newest')
    expect(normalizeSort('')).toBe('newest')
    expect(normalizeSort(null)).toBe('newest')
    expect(normalizeSort(undefined)).toBe('newest')
  })
})

describe('normalizeKeyword', () => {
  it('去掉首尾空白，空串归空', () => {
    expect(normalizeKeyword('  手机  ')).toBe('手机')
    expect(normalizeKeyword('   ')).toBe('')
    expect(normalizeKeyword(null)).toBe('')
  })
})

describe('parsePriceRange', () => {
  it('两端都填', () => {
    expect(parsePriceRange('100', '300')).toEqual({ minPrice: 100, maxPrice: 300, error: '' })
  })

  it('允许只填一端', () => {
    expect(parsePriceRange('100', '')).toEqual({ minPrice: 100, maxPrice: null, error: '' })
    expect(parsePriceRange(null, ' 300 ')).toEqual({ minPrice: null, maxPrice: 300, error: '' })
  })

  it('支持小数且最多两位', () => {
    expect(parsePriceRange('99.9', '199.99')).toEqual({ minPrice: 99.9, maxPrice: 199.99, error: '' })
    expect(parsePriceRange('1.999', '').error).toContain('数字')
  })

  it('负值与非数字报错', () => {
    expect(parsePriceRange('-1', '').error).toBe('价格不能为负数')
    expect(parsePriceRange('', 'abc').error).toContain('数字')
  })

  it('下限高于上限报错', () => {
    expect(parsePriceRange('300', '100').error).toBe('最低价不能高于最高价')
  })
})

describe('buildCatalogParams', () => {
  it('不传空关键词与空分类', () => {
    expect(buildCatalogParams({ keyword: '  ', categoryId: null })).toEqual({
      pageNo: 1,
      pageSize: 20,
      sort: 'newest',
    })
  })

  it('带上关键词、分类、价格与排序', () => {
    const params = buildCatalogParams(
      { keyword: ' 手机 ', categoryId: 3, sort: 'priceAsc', minPrice: 100, maxPrice: 300 },
      2,
    )
    expect(params).toEqual({
      pageNo: 2,
      pageSize: 20,
      sort: 'priceAsc',
      keyword: '手机',
      categoryId: 3,
      minPrice: 100,
      maxPrice: 300,
    })
  })

  it('默认筛选与默认参数一致', () => {
    const params = buildCatalogParams({ ...DEFAULT_FILTER, categoryId: 1 })
    expect(params.sort).toBe('newest')
    expect(params.minPrice).toBeUndefined()
    expect(params.maxPrice).toBeUndefined()
  })
})

describe('formatPriceRange', () => {
  it('按区间形态输出', () => {
    expect(formatPriceRange(100, 300)).toBe('¥100–¥300')
    expect(formatPriceRange(100, null)).toBe('¥100 以上')
    expect(formatPriceRange(null, 300)).toBe('¥300 以下')
    expect(formatPriceRange(null, null)).toBe('')
  })
})

describe('hasMore', () => {
  it('已加载数小于总数时还能翻页', () => {
    expect(hasMore(20, 33)).toBe(true)
    expect(hasMore(33, 33)).toBe(false)
    expect(hasMore(0, 0)).toBe(false)
  })
})
