/**
 * 库存盘点单（M62）的前端纯函数：状态/范围文案、差异归类、进度与校验。
 *
 * <p>文案必须与后端 {@code Stocktake.labelOf / scopeLabelOf} 一字不差，
 * 否则列表页签与详情页会对同一个数字给出两套说法。
 */
export interface StocktakeStatusMeta {
  value: number
  label: string
  /** el-tag 的 type：warning 盘点中 / primary 待审核 / success 已完成 / info 已取消 */
  tag: 'warning' | 'primary' | 'success' | 'info'
}

export const STOCKTAKE_STATUS: StocktakeStatusMeta[] = [
  { value: 1, label: '盘点中', tag: 'warning' },
  { value: 2, label: '待审核', tag: 'primary' },
  { value: 3, label: '已完成', tag: 'success' },
  { value: 4, label: '已取消', tag: 'info' },
]

export interface StocktakeScopeMeta {
  value: number
  label: string
  hint: string
}

export const STOCKTAKE_SCOPE: StocktakeScopeMeta[] = [
  { value: 1, label: '全量', hint: '当前租户全部在售 SKU' },
  { value: 2, label: '按分类', hint: '所选分类及其所有子分类下的在售 SKU' },
  { value: 3, label: '手工选', hint: '自己挑最多 500 个 SKU（含停用规格）' },
]

/** 实盘件数上限，与后端 {@code StocktakeService.MAX_COUNTED_QTY} 一致。 */
export const MAX_COUNTED_QTY = 999999

export function statusMeta(status?: number | null): StocktakeStatusMeta | null {
  if (status === null || status === undefined) return null
  return STOCKTAKE_STATUS.find(item => item.value === status) ?? null
}

export function statusText(status?: number | null): string {
  return statusMeta(status)?.label ?? '未知'
}

export function statusTagType(status?: number | null): StocktakeStatusMeta['tag'] {
  return statusMeta(status)?.tag ?? 'info'
}

export function scopeText(scope?: number | null): string {
  return STOCKTAKE_SCOPE.find(item => item.value === scope)?.label ?? '未知'
}

export function scopeHint(scope?: number | null): string {
  return STOCKTAKE_SCOPE.find(item => item.value === scope)?.hint ?? ''
}

/** 只有「盘点中」可以改实盘 / 提交；待审核只能确认或取消。 */
export function canEditCounts(status?: number | null): boolean {
  return status === 1
}

export function canSubmit(status?: number | null): boolean {
  return status === 1
}

export function canConfirm(status?: number | null): boolean {
  return status === 2
}

export function canCancel(status?: number | null): boolean {
  return status === 1 || status === 2
}

/** 差异 = 实盘 − 账面；未盘（null/undefined）返回 null，不能当 0 参与统计。 */
export function diffOf(bookQty: number, countedQty?: number | null): number | null {
  if (countedQty === null || countedQty === undefined) return null
  return Number(countedQty) - Number(bookQty || 0)
}

export type DiffTone = 'gain' | 'loss' | 'even' | 'none'

export function diffTone(diff?: number | null): DiffTone {
  if (diff === null || diff === undefined) return 'none'
  if (diff > 0) return 'gain'
  if (diff < 0) return 'loss'
  return 'even'
}

/** 差异展示：`+2` / `-3` / `0` / `—`（未盘）。 */
export function diffText(diff?: number | null): string {
  if (diff === null || diff === undefined) return '—'
  if (diff > 0) return `+${diff}`
  return String(diff)
}

export interface StocktakeItemLike {
  bookQty: number
  countedQty?: number | null
}

export interface StocktakeProgress {
  /** 已填实盘的行数 */
  countedCount: number
  /** 未填实盘的行数 */
  missingCount: number
  /** 有差异的行数（未盘不计） */
  diffCount: number
  /** 盘盈件数合计 */
  gainQty: number
  /** 盘亏件数合计（正数） */
  lossQty: number
}

/** 汇总明细行：未盘行不进差异统计，避免把「还没数」当成「盘亏」。 */
export function summarizeItems(items: StocktakeItemLike[]): StocktakeProgress {
  let countedCount = 0
  let diffCount = 0
  let gainQty = 0
  let lossQty = 0
  for (const item of items) {
    const diff = diffOf(item.bookQty, item.countedQty)
    if (diff === null) continue
    countedCount += 1
    if (diff > 0) {
      gainQty += diff
      diffCount += 1
    } else if (diff < 0) {
      lossQty += -diff
      diffCount += 1
    }
  }
  return {
    countedCount,
    missingCount: items.length - countedCount,
    diffCount,
    gainQty,
    lossQty,
  }
}

/** 进度文案：`12/20 行`；全部填完给 `20/20 行`。 */
export function progressText(itemCount: number, countedCount: number): string {
  const total = Number(itemCount) || 0
  return `${Math.min(Number(countedCount) || 0, total)}/${total} 行`
}

/** 实盘输入校验：整数、0~999999；空值由调用方决定是否必填。 */
export function validateCountedQty(value: unknown): string | null {
  if (value === '' || value === null || value === undefined) return '请填写实盘件数'
  const n = Number(value)
  if (!Number.isFinite(n)) return '实盘件数必须是数字'
  if (!Number.isInteger(n)) return '实盘件数必须是整数'
  if (n < 0) return '实盘件数不能为负数'
  if (n > MAX_COUNTED_QTY) return '实盘件数过大'
  return null
}

/** 提交前本地预检：有未填行就拦住，文案与后端口径一致（后端仍会再校验）。 */
export function submitBlockReason(items: StocktakeItemLike[]): string | null {
  if (items.length === 0) return '这张盘点单没有明细行'
  const { missingCount } = summarizeItems(items)
  if (missingCount > 0) return `还有 ${missingCount} 行没有实盘，请填完再提交`
  return null
}

export interface CategoryNodeLike {
  id: number
  name: string
  parentId?: number | null
  children?: CategoryNodeLike[] | null
}

export interface CategoryOption {
  id: number
  name: string
  /** 层级，用于缩进展示 */
  depth: number
}

/** 分类树拍平成下拉选项（先序、父在前），用全角空格缩进表现层级。 */
export function flattenCategories(tree: CategoryNodeLike[] = []): CategoryOption[] {
  const out: CategoryOption[] = []
  const walk = (nodes: CategoryNodeLike[], depth: number) => {
    for (const node of nodes) {
      out.push({ id: node.id, name: '　'.repeat(depth) + node.name, depth })
      if (node.children?.length) walk(node.children, depth + 1)
    }
  }
  walk(tree, 0)
  return out
}
