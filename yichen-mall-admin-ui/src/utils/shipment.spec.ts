import { describe, expect, it } from 'vitest'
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
