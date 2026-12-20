import { describe, expect, it } from 'vitest'
import {
  buildSendItems,
  buildShipLines,
  defaultSends,
  sendTotal,
  shipCellCompany,
  shipProgressText,
  type ShipLine,
} from './shipment'
import { SHIP_COMPANIES, shipSummary, validateShipInput } from './shipment'

describe('validateShipInput', () => {
  it('正常输入返回规范化结果', () => {
    expect(validateShipInput(' 顺丰速运 ', ' sf123 456 ')).toEqual({
      ok: true,
      company: '顺丰速运',
      trackingNo: 'SF123456',
    })
  })

  it('公司为空或过长被拒', () => {
    expect(validateShipInput('  ', 'SF1234')).toEqual({ ok: false, message: '请填写快递公司' })
    expect(validateShipInput('快'.repeat(33), 'SF1234')).toEqual({
      ok: false,
      message: '快递公司名称过长',
    })
  })

  it('单号为空、过短、含非法字符被拒', () => {
    expect(validateShipInput('顺丰', '   ')).toEqual({ ok: false, message: '请填写运单号' })
    expect(validateShipInput('顺丰', 'A1')).toEqual({ ok: false, message: '运单号至少 4 位' })
    expect(validateShipInput('顺丰', 'SF123#')).toEqual({
      ok: false,
      message: '运单号只能包含字母、数字与短横线',
    })
  })

  it('超长单号被拒', () => {
    expect(validateShipInput('顺丰', 'A'.repeat(65)).ok).toBe(false)
  })

  it('候选承运商覆盖常见快递', () => {
    expect(SHIP_COMPANIES).toContain('顺丰速运')
    expect(SHIP_COMPANIES).toContain('京东物流')
  })
})

describe('shipSummary', () => {
  it('公司与单号拼成一行', () => {
    expect(shipSummary('顺丰速运', 'SF123456')).toBe('顺丰速运 · SF123456')
  })

  it('缺值时不产生多余分隔符', () => {
    expect(shipSummary('顺丰速运', '')).toBe('顺丰速运')
    expect(shipSummary('', 'SF1')).toBe('SF1')
    expect(shipSummary('', '')).toBe('')
  })
})

const ITEMS = [
  { id: 11, skuName: '曜石黑 8GB+256GB', quantity: 2 },
  { id: 12, skuName: '星河银 12GB+512GB', quantity: 1 },
]

describe('buildShipLines', () => {
  it('按包裹明细累计已发件数并算出剩余', () => {
    const lines = buildShipLines(ITEMS, [
      { seq: 1, items: [{ orderItemId: 11, quantity: 1 }] },
      {
        seq: 2,
        items: [
          { orderItemId: 11, quantity: 1 },
          { orderItemId: 12, quantity: 1 },
        ],
      },
    ])
    expect(lines).toEqual([
      { orderItemId: 11, skuName: '曜石黑 8GB+256GB', quantity: 2, shipped: 2, remaining: 0 },
      { orderItemId: 12, skuName: '星河银 12GB+512GB', quantity: 1, shipped: 1, remaining: 0 },
    ])
  })

  it('没有包裹时全部可发', () => {
    const lines = buildShipLines(ITEMS, [])
    expect(lines.map(l => l.remaining)).toEqual([2, 1])
  })

  it('历史订单按整单已发处理', () => {
    const lines = buildShipLines(ITEMS, [], true)
    expect(lines.every(l => l.remaining === 0)).toBe(true)
  })
})

describe('buildSendItems', () => {
  const lines: ShipLine[] = [
    { orderItemId: 11, skuName: 'A', quantity: 3, shipped: 1, remaining: 2 },
    { orderItemId: 12, skuName: 'B', quantity: 1, shipped: 0, remaining: 1 },
  ]

  it('默认一次发完剩余', () => {
    expect(buildSendItems(lines, defaultSends(lines))).toEqual([
      { orderItemId: 11, quantity: 2 },
      { orderItemId: 12, quantity: 1 },
    ])
  })

  it('0 件跳过、超发截断、小数向下取整', () => {
    expect(buildSendItems(lines, { 11: 5, 12: 0 })).toEqual([{ orderItemId: 11, quantity: 2 }])
    expect(buildSendItems(lines, { 11: 0.9, 12: 1 })).toEqual([{ orderItemId: 12, quantity: 1 }])
  })

  it('全部 0 件返回空数组', () => {
    expect(buildSendItems(lines, {})).toEqual([])
    expect(sendTotal([])).toBe(0)
  })
})

describe('shipCellCompany', () => {
  it('多包裹显示等 N 个包裹', () => {
    expect(shipCellCompany('顺丰速运', 2)).toBe('顺丰速运 等 2 个包裹')
  })
  it('单包裹与缺值', () => {
    expect(shipCellCompany('顺丰速运', 1)).toBe('顺丰速运')
    expect(shipCellCompany('', 3)).toBe('包裹 等 3 个包裹')
  })
})

describe('shipProgressText', () => {
  it('输出已发件数', () => {
    expect(shipProgressText(1, 3)).toBe('已发 1/3 件')
    expect(shipProgressText(undefined, undefined)).toBe('已发 0/0 件')
  })
})
