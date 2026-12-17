/** 购物车行拆分：失效商品（下架/已删除）单独拎出来，结算与角标只认有效行。 */
export interface CartLineLike {
  skuId: number
  invalid?: boolean
}

export function splitCart<T extends CartLineLike>(lines: T[]): { valid: T[]; invalid: T[] } {
  const valid: T[] = []
  const invalid: T[] = []
  for (const line of lines) {
    if (line.invalid) invalid.push(line)
    else valid.push(line)
  }
  return { valid, invalid }
}
