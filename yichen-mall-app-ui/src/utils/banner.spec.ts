import { describe, expect, it } from 'vitest'
import {
  FALLBACK_BANNERS,
  bannerBg,
  bannerRoute,
  normalizeBanners,
} from './banner'

describe('normalizeBanners', () => {
  it('保留接口字段并去掉空白', () => {
    const list = normalizeBanners([
      { id: 1, title: ' 新品上架 ', subtitle: ' 首发 ', linkType: 'product', linkTarget: 100 },
    ])
    expect(list).toHaveLength(1)
    expect(list[0]).toMatchObject({
      id: 1,
      title: '新品上架',
      subtitle: '首发',
      linkType: 'PRODUCT',
      linkTarget: 100,
    })
  })

  it('空数组/非数组/无标题项回退默认三条', () => {
    expect(normalizeBanners([])).toBe(FALLBACK_BANNERS)
    expect(normalizeBanners(null)).toBe(FALLBACK_BANNERS)
    expect(normalizeBanners([{ title: '   ' }, { subtitle: '没标题' }])).toBe(FALLBACK_BANNERS)
  })

  it('丢掉坏数据但保留可用项', () => {
    const list = normalizeBanners([{ title: '正常' }, { title: '' }, 'oops'])
    expect(list).toHaveLength(1)
    expect(list[0].title).toBe('正常')
    expect(list[0].linkType).toBe('NONE')
  })
})

describe('bannerRoute', () => {
  it('商品跳详情、分类带 query', () => {
    expect(bannerRoute({ title: 'a', linkType: 'PRODUCT', linkTarget: 100 })).toEqual({
      path: '/product/100',
    })
    expect(bannerRoute({ title: 'a', linkType: 'CATEGORY', linkTarget: 100 })).toEqual({
      path: '/category',
      query: { id: '100' },
    })
  })

  it('不跳转或目标缺失返回 null', () => {
    expect(bannerRoute({ title: 'a', linkType: 'NONE', linkTarget: 100 })).toBeNull()
    expect(bannerRoute({ title: 'a', linkType: 'PRODUCT' })).toBeNull()
    expect(bannerRoute({ title: 'a', linkType: 'PRODUCT', linkTarget: 0 })).toBeNull()
  })
})

describe('bannerBg', () => {
  it('越界循环且非法下标回退首个', () => {
    expect(bannerBg(0)).toContain('linear-gradient')
    expect(bannerBg(5)).toBe(bannerBg(0))
    expect(bannerBg(-1)).toBe(bannerBg(0))
  })
})
