import { describe, expect, it } from 'vitest'
import {
  EXPORT_REPORTS,
  MAX_EXPORT_ROWS,
  buildQuery,
  emptyFilters,
  fallbackCsvName,
  filterSummary,
  isJsonBlob,
  readBlobError,
  validateFilters,
} from './exportCenter'

const orders = EXPORT_REPORTS[0]
const settlements = EXPORT_REPORTS[1]
const orderItems = EXPORT_REPORTS[2]

describe('exportCenter', () => {
  it('三张报表的元信息与后端端点对齐', () => {
    expect(EXPORT_REPORTS).toHaveLength(3)
    expect(orders.key).toBe('orders')
    expect(orders.path).toBe('/api/admin/orders/export')
    expect(orders.columnCount).toBe(17)
    expect(orders.hasOrderNo).toBe(true)
    expect(settlements.path).toBe('/api/admin/settlements/export')
    expect(settlements.columnCount).toBe(15)
    expect(settlements.hasOrderNo).toBe(false)
    expect(orderItems.key).toBe('orderItems')
    expect(orderItems.path).toBe('/api/admin/orders/items/export')
    expect(orderItems.columnCount).toBe(19)
    expect(orderItems.hasOrderNo).toBe(true)
    expect(orderItems.dateLabel).toBe('下单日期')
    expect(orders.dateLabel).toBe('下单日期')
    expect(settlements.dateLabel).toBe('结算开始日期')
    expect(MAX_EXPORT_ROWS).toBe(5000)
  })

  it('空筛选是全空对象', () => {
    expect(emptyFilters()).toEqual({ status: null, orderNo: '', from: '', to: '' })
  })

  it('日期格式不合法时拦住', () => {
    expect(validateFilters({ ...emptyFilters(), from: '2026/12/01' })).toContain('yyyy-MM-dd')
    expect(validateFilters({ ...emptyFilters(), to: '20261201' })).toContain('yyyy-MM-dd')
  })

  it('起止日期倒挂时拦住', () => {
    expect(validateFilters({ ...emptyFilters(), from: '2026-12-31', to: '2026-12-01' })).toBe(
      '开始日期不能晚于结束日期',
    )
  })

  it('订单号超长时拦住，正常条件放行', () => {
    expect(validateFilters({ ...emptyFilters(), orderNo: 'x'.repeat(33) })).toContain('32')
    expect(validateFilters({ ...emptyFilters(), from: '2026-12-01', to: '2026-12-24' })).toBeNull()
  })

  it('只把非空条件写进查询参数', () => {
    expect(buildQuery(orders, emptyFilters())).toEqual({})
    expect(
      buildQuery(orders, { status: 1, orderNo: 'Y2026', from: '2026-12-01', to: '2026-12-24' }),
    ).toEqual({ status: '1', orderNo: 'Y2026', from: '2026-12-01', to: '2026-12-24' })
  })

  it('订单号去空白，且结算单不带订单号', () => {
    expect(buildQuery(orders, { ...emptyFilters(), orderNo: '  Y1  ' })).toEqual({ orderNo: 'Y1' })
    expect(buildQuery(settlements, { ...emptyFilters(), orderNo: 'Y1' })).toEqual({})
  })

  it('status 为 0 也要发出去（0 是有效状态）', () => {
    expect(buildQuery(orders, { ...emptyFilters(), status: 0 })).toEqual({ status: '0' })
  })

  it('兜底文件名带前缀与时间戳', () => {
    expect(fallbackCsvName(orders, new Date(2026, 11, 24, 17, 56))).toBe('orders-20261224-1756.csv')
    expect(fallbackCsvName(settlements, new Date(2026, 0, 5, 9, 3))).toBe(
      'settlements-20260105-0903.csv',
    )
  })

  it('按 Content-Type 判定 JSON 错误响应', () => {
    expect(isJsonBlob(new Blob(['{}'], { type: 'application/json;charset=UTF-8' }))).toBe(true)
    expect(isJsonBlob(new Blob(['a,b'], { type: 'text/csv;charset=UTF-8' }))).toBe(false)
    expect(isJsonBlob(new Blob(['a,b'], { type: '' }))).toBe(false)
  })

  it('JSON 错误取 msg，解析不出用兜底文案', async () => {
    const biz = new Blob([JSON.stringify({ code: 400, msg: '导出结果超过 5000 行上限' })], {
      type: 'application/json',
    })
    expect(await readBlobError(biz)).toBe('导出结果超过 5000 行上限')
    expect(await readBlobError(new Blob(['not json'], { type: 'application/json' }))).toContain(
      '导出失败',
    )
  })

  it('条件回显能读出状态与区间', () => {
    expect(filterSummary(orders, emptyFilters())).toBe('全部数据')
    expect(
      filterSummary(orders, { status: 1, orderNo: 'Y1', from: '2026-12-01', to: '2026-12-24' }),
    ).toBe('待发货 · 订单号含「Y1」 · 2026-12-01 ~ 2026-12-24')
    expect(filterSummary(settlements, { ...emptyFilters(), to: '2026-12-24' })).toBe(
      '截至 2026-12-24',
    )
  })
  it('明细表按订单号与状态回显条件', () => {
    expect(
      filterSummary(orderItems, {
        status: 2,
        orderNo: 'Y2026',
        from: '2026-12-01',
        to: '2026-12-24',
      }),
    ).toBe('已发货 · 订单号含「Y2026」 · 2026-12-01 ~ 2026-12-24')
  })

  it('明细表兜底文件名用 order-items 前缀', () => {
    const now = new Date(2026, 11, 24, 18, 30)
    expect(fallbackCsvName(orderItems, now)).toBe('order-items-20261224-1830.csv')
    expect(fallbackCsvName(settlements, now)).toBe('settlements-20261224-1830.csv')
  })
})
