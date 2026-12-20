/** 买家视角的订单状态文案（1 叫「待发货」、2 叫「待收货」；5/6 为退款流程状态）。 */
export interface OrderStatusMeta {
  label: string
  color: string
  tip: string
}

export const ORDER_STATUS_META: Record<number, OrderStatusMeta> = {
  0: { label: '待支付', color: '#ff8f1f', tip: '请尽快完成支付，超时订单将自动关闭' },
  1: { label: '待发货', color: '#4f46e5', tip: '商家正在准备发货' },
  2: { label: '待收货', color: '#0ea5e9', tip: '商品已发出，请注意查收' },
  3: { label: '已完成', color: '#12b76a', tip: '交易完成，感谢购买' },
  4: { label: '已取消', color: '#9aa0b4', tip: '订单已取消' },
  5: { label: '退款中', color: '#8b5cf6', tip: '整单退款处理中；部分退款不影响其余商品发货' },
  6: { label: '已退款', color: '#6b7280', tip: '退款已到账，商品库存已回补' },
}

export const UNKNOWN_ORDER_STATUS: OrderStatusMeta = { label: '未知', color: '#9aa0b4', tip: '' }

export function orderStatusMeta(status: number | null | undefined): OrderStatusMeta {
  if (status === null || status === undefined) return UNKNOWN_ORDER_STATUS
  return ORDER_STATUS_META[status] ?? UNKNOWN_ORDER_STATUS
}

/** 可申请整单退款的订单状态：待发货 / 待收货 / 已完成（与后端 refundable() 一致）。 */
export const REFUNDABLE_ORDER_STATUSES = [1, 2, 3]

export function canApplyRefund(status: number | null | undefined): boolean {
  return status !== null && status !== undefined && REFUNDABLE_ORDER_STATUSES.includes(status)
}

/** 自动确认收货提示：仅「待收货(2)」且后端给出预计时间时展示。 */
export function autoConfirmNotice(order: any): string {
  if (!order || order.status !== 2 || !order.autoConfirmAt) return ''
  const at = new Date(order.autoConfirmAt)
  if (Number.isNaN(at.getTime())) return ''
  const mm = String(at.getMonth() + 1).padStart(2, '0')
  const dd = String(at.getDate()).padStart(2, '0')
  const days = order.autoConfirmDays > 0 ? order.autoConfirmDays : 0
  return `预计 ${mm}-${dd} 自动确认收货（发货后 ${days} 天），收到货可提前确认`
}

/** 发货物流：只在「已发货 / 已完成」且承运商与单号都有值时展示。 */
export interface ShipLogistics {
  company: string
  trackingNo: string
}

export interface OrderPackageInfo {
  seq: number
  company: string
  trackingNo: string
  shipTime?: string
  itemCount: number | null
  legacy: boolean
}

/**
 * 订单包裹列表（M20 一单多包裹）。
 *
 * <p>只返回「已发货及之后」的包裹；旧订单没有 {@code packages} 时用订单级
 * {@code shipCompany/shipNo} 合成一个 {@code legacy} 包裹，页面只写一套渲染。
 * 单号统一去空白转大写，与后端落库口径一致。
 */
export function orderPackages(order: any): OrderPackageInfo[] {
  if (!order) return []
  const status = Number(order.status)
  if (Number.isNaN(status) || status < 2 || status === 4 || status === 5 || status === 6) return []
  const raw = Array.isArray(order.packages) ? order.packages : []
  const list = raw
    .map((pack: any, index: number) => ({
      seq: Number(pack?.seq) || index + 1,
      company: String(pack?.company ?? '').trim(),
      trackingNo: normalizeTrackingNo(pack?.trackingNo),
      shipTime: pack?.shipTime ?? undefined,
      itemCount: pack?.itemCount === null || pack?.itemCount === undefined ? null : Number(pack.itemCount),
      legacy: Boolean(pack?.legacy),
    }))
    .filter((pack: OrderPackageInfo) => pack.company && pack.trackingNo)
    .sort((a: OrderPackageInfo, b: OrderPackageInfo) => a.seq - b.seq)
  if (list.length) return list
  const single = shipLogistics(order)
  return single
    ? [
        {
          seq: 1,
          company: single.company,
          trackingNo: single.trackingNo,
          shipTime: order.shipTime ?? undefined,
          itemCount: null,
          legacy: true,
        },
      ]
    : []
}

/** 未发件数：订单总件数 − 已发件数；未发货或数据缺失时为 0。 */
export function shipRemaining(order: any): number {
  if (!order) return 0
  const status = Number(order.status)
  if (Number.isNaN(status) || status < 2) return 0
  const items = Array.isArray(order.items) ? order.items : []
  const total = items.reduce((sum: number, it: any) => sum + (Number(it?.quantity) || 0), 0)
  const shipped = Number(order.shippedItemCount) || 0
  return Math.max(total - shipped, 0)
}

/** 单号统一去空白转大写；空值返回空串。 */
export function normalizeTrackingNo(value: any): string {
  return String(value ?? '')
    .trim()
    .replace(/\s+/g, '')
    .toUpperCase()
}

export function shipLogistics(order: any): ShipLogistics | null {
  if (!order) return null
  const status = Number(order.status)
  if (Number.isNaN(status) || status < 2 || status === 4 || status === 5 || status === 6) return null
  const company = String(order.shipCompany ?? '').trim()
  const trackingNo = String(order.shipNo ?? '')
    .trim()
    .replace(/\s+/g, '')
    .toUpperCase()
  if (!company || !trackingNo) return null
  return { company, trackingNo }
}
