/**
 * 跨店运营看板的纯展示逻辑（M41）。
 *
 * 口径：排序与占比只在前端重排**后端已返回的这一份数据**，不改任何指标口径；
 * 店铺健康标签按「平台自营 → 已停用 → 已到期 → 未初始化」固定顺序拼，避免同一行标签顺序随对象键变化。
 */

/** 单店一行（与后端 `ShopDashboardView.ShopMetrics` 对齐）。 */
export interface ShopRow {
  id: number
  code: string
  name: string
  platform: boolean
  status: number
  expired: boolean
  /** 到期时间，空为长期 */
  expireAt?: string | null
  /** 距到期剩余天数：长期为 null，已到期为 0 */
  expireDaysLeft?: number | null
  /** 是否即将到期（未过期且不超过提醒阈值） */
  expiringSoon?: boolean
  initialized: boolean
  gmv: number
  netGmv: number
  refundAmount: number
  refundRate: number
  orders: number
  paidOrders: number
  aov: number
  newMembers: number
  memberTotal: number
  onSaleSpus: number
  todos: {
    waitShip: number
    refundPending: number
    waitReship: number
    waitDiffPay: number
    expiringShops?: number
  }
}

export interface ShopDashboardTotals {
  gmv: number
  netGmv: number
  refundAmount: number
  refundRate: number
  orders: number
  paidOrders: number
  aov: number
  newMembers: number
  memberTotal: number
  onSaleSpus: number
  todos: ShopRow['todos']
}

export interface ShopDashboard {
  range: { days: number; label: string; startDate: string; endDate: string }
  total: ShopDashboardTotals
  shops: ShopRow[]
}

/** 本地可排序的列。 */
export type ShopSortKey = 'gmv' | 'paidOrders' | 'memberTotal'

/** 店铺健康标签（固定顺序，最多 5 个）。临期标签只在未过期时出现，避免「已到期」与「还剩 0 天」并列。 */
export function healthTags(row: ShopRow): string[] {
  const tags: string[] = []
  if (row.platform) tags.push('平台自营')
  if (row.status === 0) tags.push('已停用')
  if (row.expired) tags.push('已到期')
  if (!row.platform && row.expiringSoon && !row.expired) {
    const left = Number(row.expireDaysLeft)
    tags.push(Number.isFinite(left) && left > 0 ? `${left} 天后到期` : '即将到期')
  }
  if (!row.initialized) tags.push('未初始化')
  return tags
}

/** 标签配色：平台自营中性、停用/到期警示、临期提示、未初始化提示。 */
export function tagTone(tag: string): 'brand' | 'danger' | 'warn' | 'muted' {
  if (tag === '已停用') return 'danger'
  if (tag === '已到期') return 'warn'
  if (tag === '未初始化') return 'muted'
  if (tag === '即将到期' || tag.endsWith('后到期')) return 'warn'
  return 'brand'
}

/** 占全平台总额的百分比（0~100，保留 1 位），总额为 0 时 0。 */
export function sharePercent(value: unknown, total: unknown): number {
  const v = Number(value)
  const t = Number(total)
  if (!Number.isFinite(v) || !Number.isFinite(t) || t <= 0 || v <= 0) {
    return 0
  }
  return Math.round((v / t) * 1000) / 10
}

/** 横向占比条的宽度（最低 2%，让 0 以上但极小的店也可见）。 */
export function shareWidth(value: unknown, total: unknown): string {
  const percent = sharePercent(value, total)
  if (percent <= 0) return '0%'
  return `${Math.max(2, Math.min(100, percent))}%`
}

/**
 * 按列重排：降序，同值按 id 升序保证稳定（与后端 GMV 排序口径一致）。
 * 返回新数组，不改入参。
 */
export function sortRows(rows: ShopRow[], key: ShopSortKey): ShopRow[] {
  return [...rows].sort((a, b) => {
    const diff = Number(b[key]) - Number(a[key])
    return diff !== 0 ? diff : a.id - b.id
  })
}

/** 待办小徽标：只列非零项，全为零时返回空数组（页面显示「无待办」）。 */
export function todoBadges(row: ShopRow): { label: string; count: number }[] {
  const items = [
    { label: '待发货', count: row.todos.waitShip },
    { label: '待处理售后', count: row.todos.refundPending },
    { label: '待补发', count: row.todos.waitReship },
    { label: '待补款', count: row.todos.waitDiffPay },
  ]
  return items.filter(item => item.count > 0)
}

/** 商品供给提示：0 个在售商品说明这家店还没真正开张。 */
export function supplyText(onSaleSpus: unknown): string {
  const n = Number(onSaleSpus)
  return Number.isFinite(n) && n > 0 ? String(n) : '未上架'
}
