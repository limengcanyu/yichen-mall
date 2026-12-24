import { describe, expect, it } from 'vitest'
import {
  detailGalleryOf,
  firstCharOf,
  galleryCountText,
  galleryOf,
} from './goodsGallery'

describe('goodsGallery', () => {
  it('galleryOf 相册优先，顺序原样保留', () => {
    expect(galleryOf('/main.png', ['/a1.png', '/a2.png', '/a3.png'])).toEqual([
      '/a1.png',
      '/a2.png',
      '/a3.png',
    ])
  })

  it('galleryOf 无相册回退主图单张', () => {
    expect(galleryOf('/main.png', [])).toEqual(['/main.png'])
    expect(galleryOf('/main.png', null)).toEqual(['/main.png'])
    expect(galleryOf('/main.png', undefined)).toEqual(['/main.png'])
  })

  it('galleryOf 相册里的空白项被过滤，全空等同无相册', () => {
    expect(galleryOf('/main.png', ['  ', ''])).toEqual(['/main.png'])
    expect(galleryOf('/main.png', [' /a1.png ', ' '])).toEqual(['/a1.png'])
  })

  it('galleryOf 主图也没有时返回空数组（前端切首字占位）', () => {
    expect(galleryOf('', [])).toEqual([])
    expect(galleryOf(null, null)).toEqual([])
    expect(galleryOf('   ', [])).toEqual([])
  })

  it('detailGalleryOf 详情图优先，无则回退主图', () => {
    expect(detailGalleryOf('/main.png', ['/d1.png', '/d2.png'])).toEqual(['/d1.png', '/d2.png'])
    expect(detailGalleryOf('/main.png', [])).toEqual(['/main.png'])
    expect(detailGalleryOf('', [])).toEqual([])
  })

  it('detailGalleryOf 过滤空白项', () => {
    expect(detailGalleryOf('/main.png', ['', '  ', '/d1.png'])).toEqual(['/d1.png'])
  })

  it('galleryCountText 单图不显示、多图显示当前/总数', () => {
    expect(galleryCountText(0, 1)).toBe('')
    expect(galleryCountText(0, 0)).toBe('')
    expect(galleryCountText(0, 3)).toBe('1/3')
    expect(galleryCountText(2, 3)).toBe('3/3')
  })

  it('galleryCountText 越界下标被夹到合法区间', () => {
    expect(galleryCountText(-1, 3)).toBe('1/3')
    expect(galleryCountText(9, 3)).toBe('3/3')
  })

  it('firstCharOf 取首字，空名回落「商」', () => {
    expect(firstCharOf('新疆灰枣')).toBe('新')
    expect(firstCharOf('  ')).toBe('商')
    expect(firstCharOf(null)).toBe('商')
  })
})
