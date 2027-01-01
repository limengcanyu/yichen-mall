import { describe, expect, it } from 'vitest'
import type { OperLogAction, OperLogRow } from '../api'
import {
  actionLabel,
  actionsOf,
  costText,
  detailLines,
  errorText,
  failureRate,
  fullTime,
  modulesOf,
  queryOf,
  roleLabel,
  shortTime,
  statusTagType,
  statusText,
  summaryText,
  targetText,
} from './operLog'

const action = (module: string, code: string, name: string, count: number): OperLogAction => ({
  module,
  moduleName: module === 'stock' ? '库存' : '商品',
  action: code,
  actionName: name,
  targetType: 'sku',
  count,
})

const row = (patch: Partial<OperLogRow>): OperLogRow => ({
  id: 1,
  module: 'stock',
  moduleName: '库存',
  action: 'stock.adjust',
  actionName: '调库存',
  operatorId: 1,
  operatorName: 'admin',
  role: 'ADMIN',
  targetType: 'sku',
  targetId: 9,
  targetNo: 'SP001-0001',
  summary: '把「SP001-0001」库存从 50 调成 45',
  detail: 'mode=DELTA; value=-5',
  requestUri: '/api/admin/skus/9/stock',
  httpMethod: 'PUT',
  status: 1,
  errorMsg: null,
  costMs: 12,
  createdAt: '2027-01-01T15:28:30',
  ...patch,
})

describe('operLog 展示口径', () => {
  it('shortTime 截到分秒，缺失给破折号', () => {
    expect(shortTime('2027-01-01T15:28:30')).toBe('01-01 15:28:30')
    expect(shortTime(null)).toBe('—')
  })

  it('fullTime 保留日期', () => {
    expect(fullTime('2027-01-01T15:28:30')).toBe('2027-01-01 15:28:30')
    expect(fullTime(undefined)).toBe('—')
  })

  it('statusText 与 statusTagType 把 0 判成失败', () => {
    expect(statusText(0)).toBe('失败')
    expect(statusText(1)).toBe('成功')
    expect(statusText(null)).toBe('成功')
    expect(statusTagType(0)).toBe('danger')
    expect(statusTagType(1)).toBe('success')
  })

  it('roleLabel 中文化 ADMIN / SYSTEM，未知原样', () => {
    expect(roleLabel('ADMIN')).toBe('管理员')
    expect(roleLabel('SYSTEM')).toBe('系统')
    expect(roleLabel('AUDITOR')).toBe('AUDITOR')
    expect(roleLabel(null)).toBe('—')
  })

  it('costText 毫秒与秒两档', () => {
    expect(costText(27)).toBe('27 ms')
    expect(costText(1234)).toBe('1.2 s')
    expect(costText(null)).toBe('0 ms')
  })

  it('modulesOf 去重且保持后端顺序', () => {
    const modules = modulesOf([
      action('goods', 'sku.cost-price', '改成本价', 1),
      action('stock', 'stock.adjust', '调库存', 2),
      action('stock', 'stock.import', '批量调库存', 1),
    ])
    expect(modules).toEqual([
      { module: 'goods', moduleName: '商品' },
      { module: 'stock', moduleName: '库存' },
    ])
  })

  it('actionsOf 按模块过滤，未选模块给全部', () => {
    const list = [
      action('goods', 'sku.cost-price', '改成本价', 1),
      action('stock', 'stock.adjust', '调库存', 2),
    ]
    expect(actionsOf(list, 'stock').map(item => item.action)).toEqual(['stock.adjust'])
    expect(actionsOf(list, '').length).toBe(2)
    expect(actionsOf(list, null).length).toBe(2)
  })

  it('actionLabel 同时给中文名、动作码与次数', () => {
    expect(actionLabel(action('stock', 'stock.adjust', '调库存', 2))).toBe('调库存（stock.adjust · 2 次）')
  })

  it('targetText 三级兜底', () => {
    expect(targetText(row({}))).toBe('SP001-0001')
    expect(targetText(row({ targetNo: null }))).toBe('sku#9')
    expect(targetText(row({ targetNo: '   ', targetType: null, targetId: null }))).toBe('—')
  })

  it('summaryText 空串退化为动作名', () => {
    expect(summaryText(row({}))).toBe('把「SP001-0001」库存从 50 调成 45')
    expect(summaryText(row({ summary: '  ' }))).toBe('调库存')
  })

  it('errorText 无错误给空串', () => {
    expect(errorText(row({}))).toBe('')
    expect(errorText(row({ errorMsg: 'BizException: 库存不足' }))).toBe('BizException: 库存不足')
  })

  it('detailLines 按分号拆行并去空', () => {
    expect(detailLines('mode=DELTA; value=-5; ')).toEqual(['mode=DELTA', 'value=-5'])
    expect(detailLines(null)).toEqual([])
  })

  it('queryOf 丢掉空串但保留 status=0', () => {
    const query = queryOf(
      { module: 'stock', action: '', keyword: '  成本价 ', status: 0 },
      30,
      2,
      50,
    )
    expect(query).toEqual({
      days: 30,
      pageNo: 2,
      pageSize: 50,
      module: 'stock',
      keyword: '成本价',
      status: 0,
    })
  })

  it('queryOf 非 0/1 的 status 不发', () => {
    expect(queryOf({ status: 2 }, 7, 1, 20).status).toBeUndefined()
    expect(queryOf({ status: null }, 7, 1, 20).status).toBeUndefined()
  })

  it('failureRate 不除零', () => {
    expect(failureRate(0, 0)).toBe(0)
    expect(failureRate(3, 1)).toBe(33)
    expect(failureRate(4, 4)).toBe(100)
  })
})
