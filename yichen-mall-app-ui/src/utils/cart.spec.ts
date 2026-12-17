import { describe, expect, it } from 'vitest'
import { splitCart } from './cart'

describe('splitCart', () => {
  it('按 invalid 标记拆成两组，保持原顺序', () => {
    const { valid, invalid } = splitCart([
      { skuId: 1 },
      { skuId: 2, invalid: true },
      { skuId: 3 },
    ])
    expect(valid.map(l => l.skuId)).toEqual([1, 3])
    expect(invalid.map(l => l.skuId)).toEqual([2])
  })

  it('invalid 为 false 或 undefined 都算有效', () => {
    const { valid, invalid } = splitCart([{ skuId: 1, invalid: false }, { skuId: 2 }])
    expect(valid).toHaveLength(2)
    expect(invalid).toHaveLength(0)
  })

  it('空购物车返回两个空数组', () => {
    expect(splitCart([])).toEqual({ valid: [], invalid: [] })
  })
})
