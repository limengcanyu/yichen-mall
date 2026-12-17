/** 库存流水类型（1 下单锁定 / 2 支付扣减 / 3 取消回补 / 4 盘点调整）的文案与配色。 */
export interface StockLogTypeMeta {
  label: string
  color: string
}

export const STOCK_LOG_TYPE: Record<number, StockLogTypeMeta> = {
  1: { label: '下单锁定', color: 'amber' },
  2: { label: '支付扣减', color: 'blue' },
  3: { label: '取消回补', color: 'green' },
  4: { label: '盘点调整', color: 'purple' },
}

export const UNKNOWN_STOCK_LOG_TYPE: StockLogTypeMeta = { label: '未知', color: 'gray' }

export function stockLogTypeMeta(code: number | null | undefined): StockLogTypeMeta {
  if (code === null || code === undefined) return UNKNOWN_STOCK_LOG_TYPE
  return STOCK_LOG_TYPE[code] ?? UNKNOWN_STOCK_LOG_TYPE
}
