import { describe, expect, it } from 'vitest'
import {
  MAX_ITEMS,
  itemsErrorOf,
  originPriceOf,
  previewTextOf,
  promoErrorOf,
  savingOf,
  savingTextOf,
  suggestedPromoPrice,
  summaryOf,
  toPayload,
  trimNumber,
  type DraftItem,
} from './flashSale'

function draft(overrides: Partial<DraftItem> = {}): DraftItem {
  return {
    skuId: 1002,
    skuName: '晴空蓝 8GB+128GB',
    spuId: 101,
    spuName: '星辰 A3 青春版',
    originPrice: 1499,
    promoPrice: 1299,
    ...overrides,
  }
}

describe('trimNumber', () => {
  it('去掉多余的 0', () => {
    expect(trimNumber('1299.00')).toBe('1299')
    expect(trimNumber(8.5)).toBe('8.5')
    expect(trimNumber(undefined)).toBe('0')
  })
})

describe('originPriceOf', () => {
  it('优先取 originPrice，缺省回落到 price', () => {
    expect(originPriceOf({ originPrice: 1499, price: 1299 })).toBe(1499)
    expect(originPriceOf({ price: 69 })).toBe(69)
    expect(originPriceOf({})).toBe(0)
  })
})

describe('promoErrorOf', () => {
  it('未填促销价提示填写', () => {
    expect(promoErrorOf(null, 1499)).toBe('请填写促销价')
  })

  it('低于 0.01 被拒', () => {
    expect(promoErrorOf(0, 1499)).toBe('促销价至少 0.01 元')
  })

  it('等于或高于原价被拒（避免同价划线）', () => {
    expect(promoErrorOf(1499, 1499)).toBe('促销价需低于原价 1499 元')
    expect(promoErrorOf(1699, 1499)).toBe('促销价需低于原价 1499 元')
  })

  it('合法价格返回空串', () => {
    expect(promoErrorOf(1299, 1499)).toBe('')
    expect(promoErrorOf(0.01, 39)).toBe('')
  })
})

describe('itemsErrorOf', () => {
  it('空明细提示选择规格', () => {
    expect(itemsErrorOf([])).toBe('请至少选择一个商品规格')
  })

  it('超过 50 条被拒', () => {
    const items = Array.from({ length: MAX_ITEMS + 1 }, (_, i) => draft({ skuId: i + 1 }))
    expect(itemsErrorOf(items)).toBe(`一条活动最多 ${MAX_ITEMS} 个商品规格`)
  })

  it('同一规格重复被拒（报文指向后出现的那一行）', () => {
    expect(itemsErrorOf([draft(), draft({ skuName: '第二个' })])).toBe('「第二个」重复选择')
  })

  it('行内错误带规格名', () => {
    expect(itemsErrorOf([draft({ promoPrice: 1499 })])).toBe('「晴空蓝 8GB+128GB」促销价需低于原价 1499 元')
  })

  it('全部合法返回空串', () => {
    expect(itemsErrorOf([draft(), draft({ skuId: 1003, skuName: '午夜黑', originPrice: 1699, promoPrice: 1599 })])).toBe('')
  })
})

describe('savingOf / savingTextOf', () => {
  it('省额等于原价减促销价，非法价格按 0', () => {
    expect(savingOf(1299, 1499)).toBe(200)
    expect(savingOf(1499, 1499)).toBe(0)
    expect(savingOf(null, 1499)).toBe(0)
  })

  it('省额文案，未填促销价返回空串', () => {
    expect(savingTextOf(1299, 1499)).toBe('省 200 元')
    expect(savingTextOf(null, 1499)).toBe('')
  })
})

describe('summaryOf', () => {
  it('用明细算规格数与最低促销价', () => {
    expect(
      summaryOf({
        items: [
          { skuId: 1, promoPrice: 1299 },
          { skuId: 2, promoPrice: 1199 },
        ],
      }),
    ).toBe('2 个规格 · 最低 1199 元起')
  })

  it('没有明细给占位文案', () => {
    expect(summaryOf({})).toBe('未配置商品')
  })
})

describe('previewTextOf', () => {
  it('渲染「原价 → 促销价」', () => {
    expect(previewTextOf([draft()])).toBe('晴空蓝 8GB+128GB ¥1499 → ¥1299')
  })

  it('未填促销价只显示原价', () => {
    expect(previewTextOf([draft({ promoPrice: null })])).toBe('晴空蓝 8GB+128GB ¥1499')
  })

  it('空明细给占位文案', () => {
    expect(previewTextOf([])).toBe('未配置商品')
  })
})

describe('toPayload', () => {
  it('名称去空白、启停转 0/1、明细只留 skuId 与两位小数促销价', () => {
    expect(
      toPayload({
        name: '  周末闪促  ',
        startTime: '2026-12-21T00:00:00',
        endTime: '2026-12-27T23:59:59',
        enabled: true,
        items: [draft({ promoPrice: 1299.005 })],
      }),
    ).toEqual({
      name: '周末闪促',
      startTime: '2026-12-21T00:00:00',
      endTime: '2026-12-27T23:59:59',
      enabled: 1,
      sortNo: undefined,
      items: [{ skuId: 1002, promoPrice: 1299.01 }],
    })
  })

  it('停用提交 enabled=0', () => {
    expect(toPayload({ name: 'x', startTime: 'a', endTime: 'b', enabled: false, items: [draft()] }).enabled).toBe(0)
  })
})

describe('suggestedPromoPrice', () => {
  it('按原价九折取两位小数', () => {
    expect(suggestedPromoPrice(1499)).toBe(1349.1)
    expect(suggestedPromoPrice('39.00')).toBe(35.1)
  })

  it('极低原价兜底到 0.01', () => {
    expect(suggestedPromoPrice(0.01)).toBe(0.01)
  })
})
