/**
 * 库存流水类型（1 下单锁定 / 2 支付扣减 / 3 取消回补 / 4 人工调整 / 5 退款回补 /
 * 6 换货回补 / 7 换货补发 / 8 采购入库 / 9 盘点调整）的文案与配色。
 *
 * <p>文案必须与后端 {@code StockLogType} 的 label 一字不差；漏一个类型页面就会显示「未知」。
 */
export interface StockLogTypeMeta {
  label: string
  color: string
}

export const STOCK_LOG_TYPE: Record<number, StockLogTypeMeta> = {
  1: { label: '下单锁定', color: 'amber' },
  2: { label: '支付扣减', color: 'blue' },
  3: { label: '取消回补', color: 'green' },
  4: { label: '人工调整', color: 'purple' },
  5: { label: '退款回补', color: 'green' },
  6: { label: '换货回补', color: 'green' },
  7: { label: '换货补发', color: 'amber' },
  8: { label: '采购入库', color: 'blue' },
  9: { label: '盘点调整', color: 'teal' },
}

export const UNKNOWN_STOCK_LOG_TYPE: StockLogTypeMeta = { label: '未知', color: 'gray' }

export function stockLogTypeMeta(code: number | null | undefined): StockLogTypeMeta {
  if (code === null || code === undefined) return UNKNOWN_STOCK_LOG_TYPE
  return STOCK_LOG_TYPE[code] ?? UNKNOWN_STOCK_LOG_TYPE
}
