/**
 * 盘点差异归因（M64）的前端纯函数：方向过滤、字典名回退、汇总行补齐与编码校验。
 *
 * <p>三处口径必须与后端一致，否则页面给出的选项会被后端拒、或同一个数字出现两套说法：
 * 方向文案对齐 {@code StocktakeViews.directionLabelOf}、选项过滤对齐 {@code StocktakeReason.fits}
 * （通用项对盘盈盘亏都可用）、编码规则对齐 {@code StocktakeReasonService.CODE_PATTERN}。
 */
import { diffOf } from './stocktake'

export interface ReasonLike {
  code: string
  name: string
  direction: number
  enabled: number
}

export interface ReasonDirectionMeta {
  value: number
  label: string
  hint: string
}

/** 1 盘盈 / 2 盘亏 / 3 通用，与后端常量一致。 */
export const DIRECTION_GAIN = 1
export const DIRECTION_LOSS = 2
export const DIRECTION_BOTH = 3

export const REASON_DIRECTIONS: ReasonDirectionMeta[] = [
  { value: DIRECTION_GAIN, label: '盘盈', hint: '只在实盘多于账面时可选' },
  { value: DIRECTION_LOSS, label: '盘亏', hint: '只在实盘少于账面时可选' },
  { value: DIRECTION_BOTH, label: '通用', hint: '盘盈盘亏都能选' },
]

export const MIN_NAME_LENGTH = 2
export const MAX_NAME_LENGTH = 16
export const DEFAULT_SORT_NO = 10
export const MAX_SORT_NO = 9999
/** 与后端 {@code StocktakeReasonService.CODE_PATTERN} 逐字一致（先转大写再校验）。 */
export const CODE_PATTERN = /^[A-Z][A-Z0-9_]{1,31}$/

export function directionLabelOf(direction?: number | null): string {
  return REASON_DIRECTIONS.find(item => item.value === direction)?.label ?? '通用'
}

/** 差异方向 → 该行需要的字典方向：盘盈要 1、盘亏要 2、零差异或未盘不需要（null）。 */
export function directionOfDiff(diff?: number | null): number | null {
  if (diff === null || diff === undefined || diff === 0) return null
  return diff > 0 ? DIRECTION_GAIN : DIRECTION_LOSS
}

/**
 * 某一行可选的归因项：方向匹配 + 只取启用项。
 *
 * <p>停用项不再提供新归因（历史行照旧按 code 展示原名），零差异 / 未盘行返回空数组。
 */
export function reasonOptionsOf<T extends ReasonLike>(list: T[], diff?: number | null): T[] {
  const need = directionOfDiff(diff)
  if (need === null) return []
  return list.filter(
    item => item.enabled === 1 && (item.direction === need || item.direction === DIRECTION_BOTH),
  )
}

/** 字典名回退：空 code 给 `—`，字典里查不到（旧数据 / 被停用前删除）就直接显示 code。 */
export function reasonNameOf(code: string | null | undefined, list: ReasonLike[]): string {
  if (!code) return '—'
  return list.find(item => item.code === code)?.name ?? code
}

/** 只有「已盘且有差异」的行能归因，与后端 {@code saveReasons} 的准入条件一致。 */
export function canAssignReason(row: { bookQty: number; countedQty?: number | null }): boolean {
  const diff = diffOf(row.bookQty, row.countedQty)
  return diff !== null && diff !== 0
}

/** 已选的原因与当前差异方向是否冲突（改了实盘数之后最容易出现）。 */
export function assignConflictOf(
  code: string | null | undefined,
  diff: number | null | undefined,
  list: ReasonLike[],
): string | null {
  if (!code) return null
  const options = reasonOptionsOf(list, diff)
  if (options.some(item => item.code === code)) return null
  return directionOfDiff(diff) === DIRECTION_GAIN
    ? '这个原因不适用于盘盈，请重新选择'
    : '这个原因不适用于盘亏，请重新选择'
}

export interface ReasonSummaryLike {
  rows: { reasonCode: string; reasonName: string; lines: number; qty: number }[]
  unclassified?: { lines: number; qty: number } | null
}

export interface ReasonSummaryRowView {
  key: string
  name: string
  qty: number
  lines: number
  /** 横条占比（0~100，按最大件数等比） */
  pct: number
  unclassified: boolean
}

/** 汇总条：原因行按件数倒序（后端已排），「未归因」恒补在最后一行。 */
export function summaryRows(view: ReasonSummaryLike | null | undefined): ReasonSummaryRowView[] {
  if (!view) return []
  const tail = view.unclassified
  const max = Math.max(0, ...(view.rows || []).map(row => row.qty), tail?.qty ?? 0)
  const rows: ReasonSummaryRowView[] = (view.rows || []).map(row => ({
    key: row.reasonCode,
    name: row.reasonName || row.reasonCode,
    qty: row.qty,
    lines: row.lines,
    pct: summaryBarPct(row.qty, max),
    unclassified: false,
  }))
  if (tail && (tail.lines > 0 || tail.qty > 0)) {
    rows.push({
      key: '__unclassified__',
      name: '未归因',
      qty: tail.qty,
      lines: tail.lines,
      pct: summaryBarPct(tail.qty, max),
      unclassified: true,
    })
  }
  return rows
}

/** 横条百分比：0 件或全零给 0，四舍五入成整数，避免 1 件画成 0 宽的隐形条。 */
export function summaryBarPct(qty: number, max: number): number {
  const top = Number(max)
  if (!Number.isFinite(top) || top <= 0) return 0
  const pct = (Number(qty) || 0) / top
  if (pct <= 0) return 0
  return Math.min(100, Math.max(1, Math.round(pct * 100)))
}

export function summaryEmptyText(): string {
  return '这个区间还没有归因记录'
}

/** 编码归一：去空白 + 转大写（后端同样转大写，小写入参不算错）。 */
export function normalizeReasonCode(input: string | null | undefined): string {
  return (input || '').trim().toUpperCase()
}

export function validateReasonCode(input: string | null | undefined): string | null {
  const code = normalizeReasonCode(input)
  if (!code) return '请填写原因编码'
  if (!CODE_PATTERN.test(code)) return '编码需 2~32 位：大写字母开头，只能含 A-Z / 0-9 / _'
  return null
}

export function validateReasonName(input: string | null | undefined): string | null {
  const name = (input || '').trim()
  if (name.length < MIN_NAME_LENGTH) return `名称至少 ${MIN_NAME_LENGTH} 个字`
  if (name.length > MAX_NAME_LENGTH) return `名称最多 ${MAX_NAME_LENGTH} 个字`
  return null
}

/** 排序号：整数 0~9999，非法回落 10（与后端缺省一致，不在前端报错）。 */
export function sortNoOrDefault(input: unknown): number {
  // `Number(null)` 是 0、`Number('')` 也是 0，不先挡空值会把「没填」当成「排序 0」
  if (input === null || input === undefined || input === '') return DEFAULT_SORT_NO
  const n = Number(input)
  if (!Number.isFinite(n) || !Number.isInteger(n) || n < 0 || n > MAX_SORT_NO) {
    return DEFAULT_SORT_NO
  }
  return n
}
