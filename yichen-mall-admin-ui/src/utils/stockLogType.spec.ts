import { describe, expect, it } from 'vitest'
import { STOCK_LOG_TYPE, UNKNOWN_STOCK_LOG_TYPE, stockLogTypeMeta } from './stockLogType'

describe('stockLogTypeMeta', () => {
  it('九种流水类型各有文案与配色', () => {
    expect(stockLogTypeMeta(1).label).toBe('下单锁定')
    expect(stockLogTypeMeta(2).label).toBe('支付扣减')
    expect(stockLogTypeMeta(3).label).toBe('取消回补')
    expect(stockLogTypeMeta(4).label).toBe('人工调整')
    expect(stockLogTypeMeta(5).label).toBe('退款回补')
    expect(stockLogTypeMeta(6).label).toBe('换货回补')
    expect(stockLogTypeMeta(7).label).toBe('换货补发')
    expect(stockLogTypeMeta(8).label).toBe('采购入库')
    expect(stockLogTypeMeta(9).label).toBe('盘点调整')
    for (const meta of Object.values(STOCK_LOG_TYPE)) {
      expect(meta.color.length).toBeGreaterThan(0)
    }
  })

  it('未知类型回落默认值，不抛错', () => {
    expect(stockLogTypeMeta(99)).toEqual(UNKNOWN_STOCK_LOG_TYPE)
    expect(stockLogTypeMeta(null)).toEqual(UNKNOWN_STOCK_LOG_TYPE)
    expect(stockLogTypeMeta(undefined)).toEqual(UNKNOWN_STOCK_LOG_TYPE)
  })
})
