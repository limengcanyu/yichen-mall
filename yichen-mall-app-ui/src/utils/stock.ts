/** 下单前的库存比对：购物车行的数量与可用库存（stock）比较，找出不够卖的行。 */
export interface StockLineLike {
  skuId: number
  skuName?: string
  spuName?: string
  quantity: number
  stock?: number
}

export interface ShortageLine {
  skuId: number
  name: string
  quantity: number
  stock: number
}

export function shortagesOf(lines: StockLineLike[]): ShortageLine[] {
  return lines
    .map(l => ({
      skuId: l.skuId,
      name: l.spuName || l.skuName || `SKU #${l.skuId}`,
      quantity: Number(l.quantity) || 0,
      stock: Math.max(0, Number(l.stock) || 0),
    }))
    .filter(l => l.quantity > l.stock)
}

export function shortText(line: ShortageLine): string {
  return `仅剩 ${line.stock} 件（已选 ${line.quantity} 件）`
}
