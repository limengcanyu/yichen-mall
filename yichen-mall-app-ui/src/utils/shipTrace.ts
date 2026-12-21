/** 物流轨迹展示口径：节点排序、状态文案、时间格式，供订单详情与弹层复用（纯函数，便于单测）。 */

export interface TraceNode {
  nodeTime: string
  statusCode: string
  description: string
  location?: string | null
}

export interface PackageTrace {
  packageId?: number | null
  packageNo?: string | null
  seq: number
  company: string
  trackingNo: string
  shipTime?: string | null
  itemCount?: number | null
  legacy?: boolean
  signed?: boolean
  syncedAt?: string | null
  statusCode?: string | null
  statusText?: string | null
  nodes: TraceNode[]
}

/** 同一时间的节点排序权重：签收 > 派送中 > 运输中 > 已揽收 > 异常。 */
const PRIORITY: Record<string, number> = {
  SIGNED: 5,
  DELIVERING: 4,
  TRANSIT: 3,
  PICKED: 2,
  EXCEPTION: 1,
}

export function traceStatusText(code?: string | null): string {
  switch (code) {
    case 'PICKED':
      return '已揽收'
    case 'TRANSIT':
      return '运输中'
    case 'DELIVERING':
      return '派送中'
    case 'SIGNED':
      return '已签收'
    case 'EXCEPTION':
      return '异常'
    default:
      return '已发货'
  }
}

/** 状态样式后缀：CSS 里按 `.trace-pill.signed` 之类的类名上色。 */
export function traceStatusClass(code?: string | null): string {
  switch (code) {
    case 'PICKED':
      return 'picked'
    case 'TRANSIT':
      return 'transit'
    case 'DELIVERING':
      return 'delivering'
    case 'SIGNED':
      return 'signed'
    case 'EXCEPTION':
      return 'exception'
    default:
      return 'waiting'
  }
}

function timeOf(value?: string | null): number {
  if (!value) return 0
  const ms = Date.parse(String(value).replace(' ', 'T'))
  return Number.isNaN(ms) ? 0 : ms
}

/** 节点按时间倒序（最新在前），同时间按状态优先级兜底，返回新数组不改入参。 */
export function traceNodes(nodes: TraceNode[] | null | undefined): TraceNode[] {
  const list = Array.isArray(nodes) ? [...nodes] : []
  return list.sort((a, b) => {
    const diff = timeOf(b.nodeTime) - timeOf(a.nodeTime)
    if (diff !== 0) return diff
    return (PRIORITY[b.statusCode] || 0) - (PRIORITY[a.statusCode] || 0)
  })
}

export function latestTraceNode(nodes: TraceNode[] | null | undefined): TraceNode | null {
  const list = traceNodes(nodes)
  return list.length ? list[0] : null
}

/** 节点时间：`MM-DD HH:mm`，缺值返回空串。 */
export function traceTimeText(value?: string | null): string {
  if (!value) return ''
  const text = String(value).replace('T', ' ')
  const match = text.match(/^(\d{4})-(\d{2})-(\d{2})\s+(\d{2}):(\d{2})/)
  if (!match) return text
  return `${match[2]}-${match[3]} ${match[4]}:${match[5]}`
}

/** 包裹当前状态：优先用服务端最新节点，没节点时回退「已发货，等待揽收」。 */
export function traceSummary(pack: PackageTrace | null | undefined): string {
  if (!pack) return ''
  if (pack.legacy) return '历史订单，暂无轨迹'
  const latest = latestTraceNode(pack.nodes)
  if (latest) return traceStatusText(latest.statusCode)
  return pack.statusText || (pack.shipTime ? '已发货，等待揽收' : '待发货')
}

/** 弹层顶部的状态样式类。 */
export function traceSummaryClass(pack: PackageTrace | null | undefined): string {
  const latest = latestTraceNode(pack?.nodes)
  return traceStatusClass(latest ? latest.statusCode : null)
}

/** 空态文案：历史订单与「刚发货还没揽收」区分开。 */
export function traceEmptyText(pack: PackageTrace | null | undefined): string {
  if (pack?.legacy) return '该包裹为历史订单，暂无物流轨迹'
  return '暂无轨迹，揽收后会自动更新'
}

/** 弹层底部提示：已签收不再更新，未签收说明会自动刷新。 */
export function traceHint(pack: PackageTrace | null | undefined): string {
  if (pack?.legacy) return '历史订单没有包裹记录，仅保留承运商与单号'
  return pack?.signed ? '包裹已签收，轨迹不再更新' : '轨迹随物流进度自动更新'
}

/** 从轨迹接口响应里按包裹序号取对应包裹；找不到时退回第一个。 */
export function packageTraceOf(list: PackageTrace[] | null | undefined, seq: number): PackageTrace | null {
  const packs = Array.isArray(list) ? list : []
  return packs.find(p => Number(p?.seq) === Number(seq)) ?? packs[0] ?? null
}
