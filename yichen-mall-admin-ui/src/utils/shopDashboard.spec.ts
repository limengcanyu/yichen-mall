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

  it('临期标签：带剩余天数，已到期的店不再重复提示「即将到期」', () => {
    const expiring = row({ id: 2, platform: false, expiringSoon: true, expireDaysLeft: 5 })
    expect(healthTags(expiring)).toEqual(['5 天后到期'])
    expect(tagTone('5 天后到期')).toBe('warn')
    // 剩余天数缺失时回落通用文案
    expect(healthTags(row({ id: 2, platform: false, expiringSoon: true }))).toEqual(['即将到期'])
    expect(tagTone('即将到期')).toBe('warn')
    // 已到期 + expiringSoon 同时为真（后端不会这么给，前端也不重复显示）
    const both = row({ id: 2, platform: false, expired: true, expiringSoon: true, expireDaysLeft: 0 })
    expect(healthTags(both)).toEqual(['已到期'])
    // 平台自营长期有效，不出现临期标签
    expect(healthTags(row({ id: 0, expiringSoon: true, expireDaysLeft: 3 }))).toEqual(['平台自营'])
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
