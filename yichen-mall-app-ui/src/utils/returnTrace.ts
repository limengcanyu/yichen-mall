/** 退货物流展示口径：状态文案、排序、时间格式，供订单详情售后卡与退货轨迹弹层复用（纯函数，便于单测）。 */

export interface ReturnTraceNode {
  nodeTime: string
  statusCode: string
  description: string
  location?: string | null
}

export interface ReturnTraces {
  refundId: number
  refundNo: string
  refundType: number
  company?: string | null
  trackingNo?: string | null
  returnTime?: string | null
  receiveTime?: string | null
  received?: boolean
  trackable?: boolean
  syncedAt?: string | null
  statusCode?: string | null
  statusText?: string | null
  nodes: ReturnTraceNode[]
  added?: number
}

/**
 * 退货语境的状态文案：和发货轨迹区分开——PICKED 是「买家已寄出」而不是「已揽收」，
 * SIGNED 是「商家已签收」而不是「已签收」。
 */
export const RETURN_STATUS_TEXT: Record<string, string> = {
  PICKED: '买家已寄出',
  TRANSIT: '运输中',
  DELIVERING: '派送中',
  SIGNED: '商家已签收',
  EXCEPTION: '异常',
}

/** 同一时间的节点排序权重：签收 > 派送中 > 运输中 > 已寄出 > 异常。 */
const PRIORITY: Record<string, number> = {
  SIGNED: 5,
  DELIVERING: 4,
  TRANSIT: 3,
  PICKED: 2,
  EXCEPTION: 1,
}

export function returnStatusText(code?: string | null): string {
  if (!code) return '已寄出'
  return RETURN_STATUS_TEXT[code] || '已寄出'
}

/** 状态样式后缀：CSS 里按 `.trace-pill.signed` 之类的类名上色。 */
export function returnStatusClass(code?: string | null): string {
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
export function sortReturnNodes(nodes: ReturnTraceNode[] | null | undefined): ReturnTraceNode[] {
  const list = Array.isArray(nodes) ? [...nodes] : []
  return list.sort((a, b) => {
    const diff = timeOf(b.nodeTime) - timeOf(a.nodeTime)
    if (diff !== 0) return diff
    return (PRIORITY[b.statusCode] || 0) - (PRIORITY[a.statusCode] || 0)
  })
}

/** 节点时间：`MM-DD HH:mm`，缺值返回空串。 */
export function formatReturnNodeTime(value?: string | null): string {
  if (!value) return ''
  const text = String(value).replace('T', ' ')
  const match = text.match(/^(\d{4})-(\d{2})-(\d{2})\s+(\d{2}):(\d{2})/)
  if (!match) return text
  return `${match[2]}-${match[3]} ${match[4]}:${match[5]}`
}

/** 弹层顶部胶囊文案：有节点用节点状态，没节点用服务端兜底文案。 */
export function returnHeaderText(trace: ReturnTraces | null | undefined): string {
  if (!trace) return ''
  const latest = sortReturnNodes(trace.nodes)[0]
  if (latest) return returnStatusText(latest.statusCode)
  return trace.statusText || '等待买家寄出'
}

/** 弹层顶部胶囊样式类。 */
export function returnHeaderClass(trace: ReturnTraces | null | undefined): string {
  const latest = sortReturnNodes(trace?.nodes)[0]
  return returnStatusClass(latest ? latest.statusCode : null)
}

/** 空态文案：只有「可查但渠道还没出节点」才提示等待揽收。 */
export function returnEmptyText(trace: ReturnTraces | null | undefined): string {
  if (!trace) return '暂无退货物流'
  if (trace.received) return '商家已收货，退货完成'
  if (!trace.trackable) return trace.statusText || '买家尚未寄出'
  return '已寄出，等待快递揽收后更新'
}

/** 弹层底部提示：商家收货即终态，不再更新。 */
export function returnHint(trace: ReturnTraces | null | undefined): string {
  if (trace?.received) return '商家已收货，退货轨迹不再更新'
  if (!trace?.trackable) return '买家填写退货单号并寄出后才有轨迹'
  return '退货轨迹随物流进度自动更新'
}
