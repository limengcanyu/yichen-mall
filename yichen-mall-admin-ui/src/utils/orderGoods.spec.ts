import { describe, expect, it } from 'vitest'
import {
  orderGoodsCount,
  orderGoodsHasMore,
  orderGoodsThumb,
  orderGoodsTitle,
} from './orderGoods'

const line = (name: string, quantity = 1, mainImage: string | null = null) => ({
  skuName: name,
  quantity,
  mainImage,
})

describe('orderGoodsTitle', () => {
  it('取首件商品名下单快照', () => {
    expect(orderGoodsTitle({ items: [line('易宸 白瓷茶杯'), line('易宸 茶托')] })).toBe(
      '易宸 白瓷茶杯',
    )
  })

  it('无明细时回落「商品」占位', () => {
    expect(orderGoodsTitle({ items: [] })).toBe('商品')
    expect(orderGoodsTitle(null)).toBe('商品')
  })

  it('名称为空白时同样回落占位', () => {
    expect(orderGoodsTitle({ items: [{ skuName: '   ' }] })).toBe('商品')
  })
})

describe('orderGoodsThumb', () => {
  it('取首件主图', () => {
    expect(orderGoodsThumb({ items: [line('茶杯', 1, '/img/a.png')] })).toBe('/img/a.png')
  })

  it('无图返回空串，由模板占位', () => {
    expect(orderGoodsThumb({ items: [line('茶杯')] })).toBe('')
    expect(orderGoodsThumb({})).toBe('')
  })
})

describe('orderGoodsCount', () => {
  it('单行只给件数', () => {
    expect(orderGoodsCount({ items: [line('茶杯', 2)], itemCount: 2, lineCount: 1 })).toBe('×2')
  })

  it('多行给「首件件数 + 总件数 + 明细行数」', () => {
    expect(
      orderGoodsCount({
        items: [line('茶杯', 2), line('茶托', 3)],
        itemCount: 5,
        lineCount: 2,
      }),
    ).toBe('×2 共 5 件 · 2 种')
  })

  it('空明细返回空串（前端不渲染该区）', () => {
    expect(orderGoodsCount({ items: [] })).toBe('')
    expect(orderGoodsCount(undefined)).toBe('')
  })

  it('单行时 itemCount 缺失不影响文案', () => {
    expect(orderGoodsCount({ items: [line('茶杯', 4)], lineCount: 1 })).toBe('×4')
  })

  it('多行且 itemCount 缺失时省略总件数', () => {
    expect(orderGoodsCount({ items: [line('茶杯', 1), line('茶托', 1)] })).toBe('×1 · 2 种')
  })
})

describe('orderGoodsHasMore', () => {
  it('超过 3 行上限时提示还有未下发明细', () => {
    expect(
      orderGoodsHasMore({ items: [line('a'), line('b'), line('c')], lineCount: 5 }),
    ).toBe(true)
  })

  it('明细已全部下发时不提示', () => {
    expect(orderGoodsHasMore({ items: [line('a')], lineCount: 1 })).toBe(false)
    expect(orderGoodsHasMore({ items: [] })).toBe(false)
  })
})
