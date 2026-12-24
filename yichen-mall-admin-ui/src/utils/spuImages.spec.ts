import { describe, expect, it } from 'vitest'
import {
  addImage,
  canAdd,
  galleryOf,
  MAX_ALBUM,
  MAX_DETAIL,
  maxOf,
  moveImage,
  removeImage,
  uploadTip,
  validateUrl,
} from './spuImages'

describe('spuImages', () => {
  it('上限：相册 9、详情图 20', () => {
    expect(maxOf('album')).toBe(9)
    expect(maxOf('detail')).toBe(20)
    expect(MAX_ALBUM).toBe(9)
    expect(MAX_DETAIL).toBe(20)
  })

  it('canAdd 到上限即 false', () => {
    expect(canAdd('album', Array(8).fill('/a.png'))).toBe(true)
    expect(canAdd('album', Array(9).fill('/a.png'))).toBe(false)
    expect(canAdd('detail', Array(20).fill('/d.png'))).toBe(false)
  })

  it('validateUrl 三种合法前缀与四类非法', () => {
    expect(validateUrl('/goods/a.png')).toBeNull()
    expect(validateUrl('http://cdn/a.png')).toBeNull()
    expect(validateUrl('https://cdn/a.png')).toBeNull()
    expect(validateUrl('   ')).toBe('图片地址不能为空')
    expect(validateUrl('ftp://a.png')).toBe('图片地址需以 http://、https:// 或 / 开头')
    expect(validateUrl('/' + 'a'.repeat(512))).toBe('图片地址过长（最多 512 字符）')
  })

  it('addImage 去空白后追加，顺序即传入顺序', () => {
    const first = addImage('album', [], '  /a.png ')
    expect(first.error).toBeNull()
    expect(first.list).toEqual(['/a.png'])
    const second = addImage('album', first.list, '/b.png')
    expect(second.list).toEqual(['/a.png', '/b.png'])
  })

  it('addImage 拒绝重复、超上限、非法地址，且返回原列表副本', () => {
    const list = ['/a.png']
    const dup = addImage('album', list, '/a.png')
    expect(dup.error).toBe('相册内有重复图片：/a.png')
    expect(dup.list).toEqual(list)
    expect(dup.list).not.toBe(list)

    const full = Array.from({ length: 9 }, (_, i) => `/a${i}.png`)
    const over = addImage('album', full, '/new.png')
    expect(over.error).toBe('相册最多 9 张')

    expect(addImage('detail', [], 'ftp://x.png').error).toBe(
      '图片地址需以 http://、https:// 或 / 开头',
    )
  })

  it('removeImage 按位删除，越界不动', () => {
    expect(removeImage(['/a.png', '/b.png', '/c.png'], 1)).toEqual(['/a.png', '/c.png'])
    expect(removeImage(['/a.png'], 5)).toEqual(['/a.png'])
    expect(removeImage(['/a.png'], -1)).toEqual(['/a.png'])
  })

  it('moveImage 前后移动与边界', () => {
    const list = ['/a.png', '/b.png', '/c.png']
    expect(moveImage(list, 0, 1)).toEqual(['/b.png', '/a.png', '/c.png'])
    expect(moveImage(list, 2, -1)).toEqual(['/a.png', '/c.png', '/b.png'])
    expect(moveImage(list, 0, -1)).toEqual(list)
    expect(moveImage(list, 2, 1)).toEqual(list)
  })

  it('moveImage 不修改原数组', () => {
    const list = ['/a.png', '/b.png']
    const moved = moveImage(list, 0, 1)
    expect(list).toEqual(['/a.png', '/b.png'])
    expect(moved).not.toBe(list)
  })

  it('uploadTip 三态文案', () => {
    expect(uploadTip('album', [])).toBe('选填，最多 9 张，第一张作为封面')
    expect(uploadTip('detail', [])).toBe('选填，最多 20 张，第一张作为首图')
    expect(uploadTip('album', ['/a.png', '/b.png'])).toBe('已上传 2/9 张')
    expect(uploadTip('detail', Array(20).fill('/d.png'))).toBe('已满 20 张，删除后可再上传')
  })

  it('galleryOf 相册优先、回退主图、都空返回空数组', () => {
    expect(galleryOf('/main.png', ['/a1.png', '/a2.png'])).toEqual(['/a1.png', '/a2.png'])
    expect(galleryOf('/main.png', [])).toEqual(['/main.png'])
    expect(galleryOf('/main.png', null)).toEqual(['/main.png'])
    expect(galleryOf('', ['/a1.png'])).toEqual(['/a1.png'])
    expect(galleryOf('  ', [])).toEqual([])
    expect(galleryOf(null, null)).toEqual([])
  })
})
