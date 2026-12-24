/**
 * 管理端订单列表「商品区」文案（M47-1）。
 *
 * 后端 {@code GET /api/admin/orders} 每行下发 {@code items}（最多 3 条快照）、
 * {@code itemCount}（件数之和）与 {@code lineCount}（明细行数），字段与详情/买家列表同构。
 * 这里只做「一行能放下」的摘要，完整明细仍看详情抽屉。
 */

export interface OrderGoodsLine {
  skuId?: number | null
  spuId?: number | null
  skuName?: string | null
  mainImage?: string | null
  quantity?: number | null
  skuPrice?: number | string | null
}

export interface OrderGoodsRow {
  items?: OrderGoodsLine[] | null
  itemCount?: number | null
  lineCount?: number | null
}

function lines(row?: OrderGoodsRow | null): OrderGoodsLine[] {
  return (row?.items ?? []).filter((it) => it != null)
}

/** 首件商品名：缺失（历史脏数据）回落「商品」，不抛错也不留空白 */
export function orderGoodsTitle(row?: OrderGoodsRow | null): string {
  const first = lines(row)[0]
  const name = String(first?.skuName ?? '').trim()
  return name || '商品'
}

/** 首件主图：无图或空串返回空串，由模板决定占位 */
export function orderGoodsThumb(row?: OrderGoodsRow | null): string {
  return String(lines(row)[0]?.mainImage ?? '').trim()
}

/**
 * 件数徽标：单行 `×2`；多行 `×2 共 5 件 · 3 种`（首件件数 + 总件数 + 明细行数）。
 * `itemCount` 缺失时省略「共 N 件」（只给 `×2 · 3 种`），`lineCount` 缺失以已下发条数兜底。
 */
export function orderGoodsCount(row?: OrderGoodsRow | null): string {
  const list = lines(row)
  if (!list.length) return ''
  const firstQty = Math.max(0, Number(list[0]?.quantity ?? 0))
  const lineCount = Math.max(list.length, Number(row?.lineCount ?? list.length))
  if (lineCount <= 1) return `×${firstQty}`
  const known = row?.itemCount
  if (known == null) return `×${firstQty} · ${lineCount} 种`
  return `×${firstQty} 共 ${Math.max(0, Number(known))} 件 · ${lineCount} 种`
}

/** 是否还有未下发的明细（3 行上限之外），用于「等 N 种」以外的补位提示 */
export function orderGoodsHasMore(row?: OrderGoodsRow | null): boolean {
  const list = lines(row)
  const lineCount = Number(row?.lineCount ?? list.length)
  return list.length > 0 && lineCount > list.length
}
