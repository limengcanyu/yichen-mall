import { describe, expect, it } from 'vitest'
import type { ConsistencyCheck, ConsistencyItem } from '../api'
import {
  cellText,
  elapsedText,
  groupByDomain,
  resultText,
  sampleColumns,
  severityType,
  stateOf,
  summarize,
} from './consistency'

const check = (patch: Partial<ConsistencyCheck> = {}): ConsistencyCheck => ({
  code: 'STOCK_NEGATIVE',
  title: '库存或锁定量为负',
  domain: 'stock',
  domainLabel: '库存',
  severity: 1,
  severityLabel: '高',
  description: '任意 SKU 的 stock 或 locked_stock 小于 0',
  hint: '库存流水 → 按 SKU 看最后几条',
  count: 0,
  samples: [],
  error: null,
  ...patch,
})

const item = (patch: Partial<ConsistencyItem> = {}): ConsistencyItem => ({
  code: 'STOCK_NEGATIVE',
  title: '库存或锁定量为负',
  domain: 'stock',
  domainLabel: '库存',
  severity: 1,
  severityLabel: '高',
  description: '任意 SKU 的 stock 或 locked_stock 小于 0',
  hint: '库存流水 → 按 SKU 看最后几条',
  ...patch,
})

describe('severityType', () => {
  it('高红 / 中黄 / 低灰，未知按灰', () => {
    expect(severityType(1)).toBe('danger')
    expect(severityType(2)).toBe('warning')
    expect(severityType(3)).toBe('info')
    expect(severityType(9)).toBe('info')
    expect(severityType(null)).toBe('info')
  })
})

describe('stateOf / resultText', () => {
  it('count=0 是通过，count>0 是异常', () => {
    expect(stateOf(check({ count: 0 }))).toBe('ok')
    expect(stateOf(check({ count: 3 }))).toBe('violated')
    expect(resultText(check({ count: 0 }))).toBe('通过')
    expect(resultText(check({ count: 3 }))).toBe('3 条')
  })

  it('有 error 就是失败，哪怕 count 有值——「没跑成功」不能算通过', () => {
    const failed = check({ count: null, error: 'Unknown column' })
    expect(stateOf(failed)).toBe('failed')
    expect(resultText(failed)).toBe('执行失败')
    // 后端若同时给了 count 与 error，仍按失败展示
    expect(stateOf(check({ count: 0, error: 'boom' }))).toBe('failed')
  })
})

describe('summarize', () => {
  it('全通过只说总数', () => {
    expect(summarize({ total: 15, passed: 15, violated: 0, failed: 0 })).toBe('15 项全部通过')
  })

  it('异常与失败分别计数', () => {
    expect(summarize({ total: 15, passed: 13, violated: 2, failed: 0 })).toBe('发现 2 项异常')
    expect(summarize({ total: 15, passed: 14, violated: 0, failed: 1 })).toBe('1 项没跑成功')
    expect(summarize({ total: 15, passed: 11, violated: 3, failed: 1 })).toBe(
      '发现 3 项异常，1 项没跑成功',
    )
  })

  it('零项不冒充通过', () => {
    expect(summarize({ total: 0, passed: 0, violated: 0, failed: 0 })).toBe('没有执行任何检查项')
  })
})

describe('elapsedText', () => {
  it('三位以内毫秒，超一秒换算', () => {
    expect(elapsedText(0)).toBe('0 ms')
    expect(elapsedText(78)).toBe('78 ms')
    expect(elapsedText(1000)).toBe('1.0 s')
    expect(elapsedText(1287)).toBe('1.3 s')
    expect(elapsedText(null)).toBe('—')
    expect(elapsedText(-1)).toBe('—')
  })
})

describe('groupByDomain', () => {
  it('域顺序固定，不按出现顺序', () => {
    const groups = groupByDomain([
      item({ code: 'IDEMPOTENCY_STUCK', domain: 'system', domainLabel: '系统' }),
      item({ code: 'STOCK_NEGATIVE' }),
      item({ code: 'ORDER_REFUND_OVER', domain: 'order', domainLabel: '订单与售后' }),
    ])
    expect(groups.map(g => g.domain)).toEqual(['order', 'stock', 'system'])
    expect(groups[0].label).toBe('订单与售后')
  })

  it('未知域排最后，组内保持入参顺序', () => {
    const groups = groupByDomain([
      item({ code: 'X', domain: 'unknown', domainLabel: '未知域' }),
      item({ code: 'A' }),
      item({ code: 'B' }),
    ])
    expect(groups.map(g => g.domain)).toEqual(['stock', 'unknown'])
    expect(groups[0].items.map(i => i.code)).toEqual(['A', 'B'])
  })
})

describe('sampleColumns', () => {
  it('首行 key 顺序，id 挪最后', () => {
    expect(sampleColumns([{ sku_no: 'SP1', stock: 0, id: 7 }])).toEqual(['sku_no', 'stock', 'id'])
    expect(sampleColumns([{ id: 7 }])).toEqual(['id'])
    expect(sampleColumns([])).toEqual([])
    expect(sampleColumns(null)).toEqual([])
  })
})

describe('cellText', () => {
  it('空值统一显示破折号，0 要照实显示', () => {
    expect(cellText(null)).toBe('—')
    expect(cellText(undefined)).toBe('—')
    expect(cellText('')).toBe('—')
    expect(cellText(0)).toBe('0')
    expect(cellText('107.00')).toBe('107.00')
  })
})
