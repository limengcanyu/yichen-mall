/**
 * 采购退货（M59）的纯展示与草稿校验逻辑。
 *
 * 口径：可退件数锚在「到货明细行」上（= 该批拒收 − 已退）——同一补货明细可能分多次到货、
 * 每批拒收是不同货，所以额度只能按到货批次算。前端只负责展示与草稿校验，
 * 真实额度以服务端条件 UPDATE 为准；并发抢额度失败时服务端回「请刷新后重试」。
 *
 * 退货不动库存、不写库存流水（拒收件从未入库），所以这里也没有任何与 stock 相关的计算。
 */

/** 0 待退货 / 1 已退货 / 2 已取消，与后端 PurchaseReturn 常量一一对应。 */
export const RETURN_PENDING = 0
export const RETURN_FINISHED = 1
export const RETURN_CANCELED = 2

/** 原因 ≤100 字、备注 ≤255 字、一张单 ≤50 行，均与后端 DTO 校验同口径。 */
export const REASON_MAX = 100
export const REMARK_MAX = 255
export const MAX_LINES = 50

export interface ReturnableLine {
  /** 到货明细行 ID：建单时用它，也是草稿的唯一键 */
  receiptItemId: number
  receiptId?: number | null
  receiptNo?: string | null
  receiptCreatedAt?: string | null
  orderItemId?: number | null
  skuId?: number | null
  skuNo?: string | null
  skuName?: string | null
  /** 该批拒收总数 */
  rejectedQty?: number | null
  /** 已退件数 */
  returnedQty?: number | null
  /** 剩余可退 = 拒收 − 已退 */
  returnableQty?: number | null
}

export interface DraftLine {
  receiptItemId: number
  /** 用户填的件数；未勾选或清空时为 null */
  returnQty: number | null
}

/** 到货记录里的一行（只取需要的字段，便于单测构造）。 */
export interface ReceiptLike {
  id?: number | null
  receiptNo?: string | null
  createdAt?: string | null
  items?: Array<{
    orderItemId?: number | null
    receiptItemId?: number | null
    id?: number | null
    skuId?: number | null
    skuNo?: string | null
    skuName?: string | null
    rejectedQty?: number | null
    returnedQty?: number | null
    returnableQty?: number | null
  }> | null
}

/**
 * 状态值归一：null / undefined / 空串 / 非数字一律视为「无状态」。
 *
 * 注意不能用 `Number(status)` 兜底——`Number(null)` 是 0，会把缺字段的行误判成「待退货」，
 * 从而错放「确认 / 取消」按钮。
 */
function asStatus(status: unknown): number | null {
  if (status === null || status === undefined || status === '') return null
  const value = Number(status)
  return Number.isFinite(value) ? value : null
}

/** 状态中文名；未知值显示「未知」（与后端 labelOf 一致）。 */
export function statusText(status: unknown): string {
  const value = asStatus(status)
  if (value === null) return '—'
  if (value === RETURN_PENDING) return '待退货'
  if (value === RETURN_FINISHED) return '已退货'
  if (value === RETURN_CANCELED) return '已取消'
  return '未知'
}

/** 状态胶囊色调：待办用橙色、已完成用绿色、已取消用灰色。 */
export function statusTagType(status: unknown): 'warning' | 'success' | 'info' {
  const value = asStatus(status)
  if (value === RETURN_PENDING) return 'warning'
  if (value === RETURN_FINISHED) return 'success'
  return 'info'
}

/** 只有「待退货」能确认已退。 */
export function canConfirm(status: unknown): boolean {
  return asStatus(status) === RETURN_PENDING
}

/** 只有「待退货」能取消；已退货不可取消（退货货已出库，撤销会凭空补回额度）。 */
export function canCancel(status: unknown): boolean {
  return asStatus(status) === RETURN_PENDING
}

/** 正整数口径的取整：非法值按 0。 */
function intOf(value: unknown): number {
  const n = Number(value)
  if (!Number.isFinite(n)) return 0
  return Math.trunc(n)
}

/** 可退件数 = 拒收 − 已退，负值归零。 */
export function returnableOf(rejected: unknown, returned: unknown): number {
  return Math.max(0, intOf(rejected) - intOf(returned))
}

/** 单行的剩余可退：优先用服务端算好的 returnableQty，缺省时按拒收 − 已退现算。 */
export function lineReturnable(line: ReturnableLine): number {
  if (line.returnableQty !== null && line.returnableQty !== undefined) {
    return Math.max(0, intOf(line.returnableQty))
  }
  return returnableOf(line.rejectedQty, line.returnedQty)
}

/** 把补货单的到货记录拍平成「可退行」列表，只留可退 > 0 的行，按到货时间倒序。 */
export function returnableLinesOf(receipts: ReceiptLike[] | null | undefined): ReturnableLine[] {
  const list = Array.isArray(receipts) ? receipts : []
  const rows: ReturnableLine[] = []
  for (const receipt of list) {
    const items = Array.isArray(receipt.items) ? receipt.items : []
    for (const item of items) {
      const receiptItemId = intOf(item.receiptItemId ?? item.id)
      if (!receiptItemId) continue
      const line: ReturnableLine = {
        receiptItemId,
        receiptId: receipt.id ?? null,
        receiptNo: receipt.receiptNo ?? null,
        receiptCreatedAt: receipt.createdAt ?? null,
        orderItemId: item.orderItemId ?? null,
        skuId: item.skuId ?? null,
        skuNo: item.skuNo ?? null,
        skuName: item.skuName ?? null,
        rejectedQty: intOf(item.rejectedQty),
        returnedQty: intOf(item.returnedQty),
        returnableQty: lineReturnable({ receiptItemId, ...item } as ReturnableLine),
      }
      if ((line.returnableQty ?? 0) > 0) rows.push(line)
    }
  }
  return rows
}

/** 勾选一行时的默认件数：填满可退（用户再往下改）。 */
export function defaultQty(line: ReturnableLine): number {
  return lineReturnable(line)
}

/** 草稿里所有有效件数之和（null / 非法 / 负数都按 0 计）。 */
export function sumReturnQty(draft: DraftLine[] | null | undefined): number {
  const list = Array.isArray(draft) ? draft : []
  return list.reduce((sum, line) => {
    const n = intOf(line.returnQty)
    return sum + (n > 0 ? n : 0)
  }, 0)
}

/** 草稿里真正要提交的行数（件数 ≥1）。 */
export function pickedLineCount(draft: DraftLine[] | null | undefined): number {
  const list = Array.isArray(draft) ? draft : []
  return list.filter(line => intOf(line.returnQty) > 0).length
}

/**
 * 草稿校验：返回第一条不通过的原因。
 *
 * 顺序固定为「没有可退行 → 一行都没填 → 超 50 行 → 件数非整数 / <1 / 超可退」，
 * 与后端拒绝顺序一致，这样前端提示与接口报错不会互相打架。
 */
export function validateDraft(
  draft: DraftLine[] | null | undefined,
  lines: ReturnableLine[] | null | undefined,
): { ok: boolean; message: string } {
  const source = Array.isArray(lines) ? lines : []
  if (!source.length) return { ok: false, message: '这张补货单没有可退的拒收件' }
  const list = Array.isArray(draft) ? draft : []
  const picked = list.filter(line => line.returnQty !== null && line.returnQty !== undefined)
  if (!picked.length) return { ok: false, message: '至少要退一行' }
  if (picked.length > MAX_LINES) {
    return { ok: false, message: `一张单最多 ${MAX_LINES} 行` }
  }
  const limit = new Map(source.map(line => [line.receiptItemId, lineReturnable(line)]))
  const nameOf = new Map(source.map(line => [line.receiptItemId, line.skuNo || line.skuName || '']))
  for (const line of picked) {
    const qty = line.returnQty
    if (typeof qty !== 'number' || !Number.isFinite(qty) || !Number.isInteger(qty)) {
      return { ok: false, message: '退货件数必须填整数' }
    }
    if (qty < 1) return { ok: false, message: '退货件数至少 1 件' }
    const max = limit.get(line.receiptItemId) ?? 0
    if (qty > max) {
      const name = nameOf.get(line.receiptItemId)
      return {
        ok: false,
        message: `${name ? `${name} ` : ''}可退 ${max} 件，本次填了 ${qty} 件，请刷新后重试`,
      }
    }
  }
  return { ok: true, message: '' }
}

/** 提交给接口的明细：只带件数 ≥1 的行，保持草稿顺序。 */
export function draftItems(draft: DraftLine[] | null | undefined): Array<{
  receiptItemId: number
  returnQty: number
}> {
  const list = Array.isArray(draft) ? draft : []
  return list
    .filter(line => intOf(line.returnQty) > 0)
    .map(line => ({ receiptItemId: line.receiptItemId, returnQty: intOf(line.returnQty) }))
}

/** 各行状态的计数，用于页头传说与页签角标。 */
export function statusCounts(rows: Array<{ status?: number | null }> | null | undefined): {
  pending: number
  finished: number
  canceled: number
} {
  const list = Array.isArray(rows) ? rows : []
  return {
    pending: list.filter(row => asStatus(row.status) === RETURN_PENDING).length,
    finished: list.filter(row => asStatus(row.status) === RETURN_FINISHED).length,
    canceled: list.filter(row => asStatus(row.status) === RETURN_CANCELED).length,
  }
}

/** 列表行的一句话摘要：`2 行 · 8 件`。 */
export function rowSummaryText(row: {
  itemCount?: number | null
  totalQty?: number | null
}): string {
  return `${intOf(row.itemCount)} 行 · ${intOf(row.totalQty)} 件`
}

/** 明细表的合计文案：`共 8 件 · 3 行`。 */
export function detailTotalText(items: Array<{ returnQty?: number | null }> | null): string {
  const list = Array.isArray(items) ? items : []
  const qty = list.reduce((sum, item) => sum + intOf(item.returnQty), 0)
  return `共 ${qty} 件 · ${list.length} 行`
}

/** 原因与备注的最大长度提示用：返回是否超长。 */
export function tooLong(text: string | null | undefined, max: number): boolean {
  return String(text ?? '').length > max
}
