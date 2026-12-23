import { describe, expect, it } from 'vitest'
import {
  healthTags,
  sharePercent,
  shareWidth,
  sortRows,
  supplyText,
  tagTone,
  todoBadges,
  type ShopRow,
} from './shopDashboard'

function row(patch: Partial<ShopRow> = {}): ShopRow {
  return {
    id: 0,
    code: 'plat',
    name: '平台自营',
    platform: true,
    status: 1,
    expired: false,
    initialized: true,
    gmv: 0,
    netGmv: 0,
    refundAmount: 0,
    refundRate: 0,
    orders: 0,
    paidOrders: 0,
    aov: 0,
    newMembers: 0,
    memberTotal: 0,
    onSaleSpus: 0,
    todos: { waitShip: 0, refundPending: 0, waitReship: 0, waitDiffPay: 0 },
    ...patch,
  }
}

describe('shopDashboard utils', () => {
  it('健康标签按平台自营 → 已停用 → 已到期 → 未初始化 固定顺序', () => {
    const bad = row({ id: 3, platform: false, status: 0, expired: true, initialized: false })
    expect(healthTags(bad)).toEqual(['已停用', '已到期', '未初始化'])
    expect(healthTags(row({ id: 0 }))).toEqual(['平台自营'])
    expect(healthTags(row({ id: 5, platform: false }))).toEqual([])
  })

  it('标签配色：停用危险、到期警示、未初始化弱化、平台自营品牌色', () => {
    expect(tagTone('已停用')).toBe('danger')
    expect(tagTone('已到期')).toBe('warn')
    expect(tagTone('未初始化')).toBe('muted')
    expect(tagTone('平台自营')).toBe('brand')
  })

  it('占比：正常四舍五入到 1 位，总额 0 或负值返回 0', () => {
    expect(sharePercent(300, 400)).toBe(75)
    expect(sharePercent(1, 3)).toBe(33.3)
    expect(sharePercent(10, 0)).toBe(0)
    expect(sharePercent(-1, 100)).toBe(0)
    expect(sharePercent('abc', 100)).toBe(0)
  })

  it('占比条宽度：0 为 0%，极小值保底 2%，上限 100%', () => {
    expect(shareWidth(0, 100)).toBe('0%')
    // 占比不足 2% 时保底 2%，让「有成交但很小」的店也看得见
    expect(shareWidth(0.5, 100)).toBe('2%')
    expect(shareWidth(50, 100)).toBe('50%')
    expect(shareWidth(100, 100)).toBe('100%')
  })

  it('按列降序重排，同值按店铺 ID 升序，且不改入参', () => {
    const rows = [row({ id: 2, gmv: 100 }), row({ id: 0, gmv: 300 }), row({ id: 1, gmv: 100 })]
    const sorted = sortRows(rows, 'gmv')

    expect(sorted.map(r => r.id)).toEqual([0, 1, 2])
    expect(rows.map(r => r.id)).toEqual([2, 0, 1])
    expect(sortRows(rows, 'memberTotal').map(r => r.id)).toEqual([0, 1, 2])
  })

  it('待办徽标只列非零项', () => {
    expect(todoBadges(row())).toEqual([])
    expect(
      todoBadges(row({ todos: { waitShip: 2, refundPending: 0, waitReship: 1, waitDiffPay: 0 } })),
    ).toEqual([
      { label: '待发货', count: 2 },
      { label: '待补发', count: 1 },
    ])
  })

  it('商品供给：0 个在售显示「未上架」', () => {
    expect(supplyText(0)).toBe('未上架')
    expect(supplyText(12)).toBe('12')
    expect(supplyText(null)).toBe('未上架')
  })
})
