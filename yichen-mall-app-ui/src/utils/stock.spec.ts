import { describe, expect, it } from 'vitest'
import { shortText, shortagesOf } from './stock'

describe('shortagesOf', () => {
  it('只挑出数量超过库存的行', () => {
    const list = shortagesOf([
      { skuId: 1, spuName: '灰枣', quantity: 5, stock: 2 },
      { skuId: 2, spuName: '核桃', quantity: 2, stock: 2 },
      { skuId: 3, spuName: '葡萄干', quantity: 1, stock: 9 },
    ])
    expect(list.map(l => l.skuId)).toEqual([1])
    expect(list[0].quantity).toBe(5)
    expect(list[0].stock).toBe(2)
  })

  it('库存缺失按 0 处理，名称回退到 SKU 名', () => {
    const list = shortagesOf([{ skuId: 7, skuName: '曜石黑 256G', quantity: 1 }])
    expect(list).toHaveLength(1)
    expect(list[0].stock).toBe(0)
    expect(list[0].name).toBe('曜石黑 256G')
  })

  it('名称都缺失时回退到 SKU 编号', () => {
    const list = shortagesOf([{ skuId: 9, quantity: 2, stock: 1 }])
    expect(list[0].name).toBe('SKU #9')
  })

  it('全部有货时返回空数组', () => {
    expect(shortagesOf([{ skuId: 1, quantity: 1, stock: 1 }])).toEqual([])
  })
})

describe('shortText', () => {
  it('文案带余量与已选数量', () => {
    expect(shortText({ skuId: 1, name: '灰枣', quantity: 5, stock: 2 })).toBe(
      '仅剩 2 件（已选 5 件）',
    )
  })
})
