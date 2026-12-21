/**
 * 售后原因字典与区间汇总的纯展示逻辑（M28）。
 *
 * 口径：适用范围是位掩码（1 仅退款 / 2 退货退款 / 4 换货），占比由后端算好 1 位小数，
 * 前端只负责转文案与排序，不重算百分比。
 */

/** 位掩码 → 中文，顺序固定为「仅退款 / 退货退款 / 换货」。 */
export const SCOPE_LABELS: { bit: number; label: string }[] = [
  { bit: 1, label: '仅退款' },
  { bit: 2, label: '退货退款' },
  { bit: 4, label: '换货' },
]

/** 历史自由文本单的筛选编码（后端约定）。 */
export const UNCLASSIFIED_CODE = 'UNCLASSIFIED'

export interface RefundReasonItem {
  id?: number
  code: string
  name: string
  typeScope: number
  scopeLabels?: string[]
  sortNo?: number
  enabled?: number
}

export interface RefundReasonOption {
  label: string
  value: string
}

export interface ReasonBarRow {
  code: string
  name: string
  count: number
  quantity: number
  amount: string
  share: number
  /** 条形宽度百分比（0~100，保留 1 位） */
  width: string
}

/** 位掩码拆成中文标签数组；非法值返回空数组。 */
export function scopeLabels(scope: unknown): string[] {
  const value = Number(scope)
  if (!Number.isFinite(value) || value <= 0) return []
  return SCOPE_LABELS.filter(s => (value & s.bit) !== 0).map(s => s.label)
}

/** 适用范围的一行文案：`仅退款 / 退货退款`，空值显示 `—`。 */
export function scopeText(scope: unknown): string {
  const labels = scopeLabels(scope)
  return labels.length ? labels.join(' / ') : '—'
}

/** 占比文案：保留 1 位，非法值按 0.0%。 */
export function formatShare(value: unknown): string {
  const n = Number(value)
  return `${(Number.isFinite(n) ? n : 0).toFixed(1)}%`
}

/** 启用状态文案。 */
export function enabledText(value: unknown): string {
  return Number(value) === 1 ? '启用' : '停用'
}

/** 切换目标值：启用 ↔ 停用。 */
export function nextEnabled(value: unknown): number {
  return Number(value) === 1 ? 0 : 1
}

/**
 * 原因分布条：按后端顺序取前 N 条，宽度直接用后端占比（上限 100，避免异常值撑破容器）。
 * 空名称回落编码，`share` 非数字按 0。
 */
export function reasonBarRows(rows: unknown, limit = 5): ReasonBarRow[] {
  const list = Array.isArray(rows) ? rows : []
  return list.slice(0, Math.max(0, limit)).map((raw: any) => {
    const share = Number(raw?.share)
    const safeShare = Number.isFinite(share) ? Math.max(0, Math.min(100, share)) : 0
    return {
      code: String(raw?.code ?? ''),
      name: String(raw?.name || raw?.code || '未命名原因'),
      count: Number(raw?.count || 0),
      quantity: Number(raw?.quantity || 0),
      amount: String(raw?.amount ?? '0'),
      share: safeShare,
      width: `${safeShare.toFixed(1)}%`,
    }
  })
}

/** 下拉选项：字典项按顺序，末尾补「未分类（历史单）」；编码重复只保留第一次。 */
export function buildReasonOptions(reasons: unknown): RefundReasonOption[] {
  const list = Array.isArray(reasons) ? reasons : []
  const seen = new Set<string>()
  const options: RefundReasonOption[] = []
  for (const raw of list as any[]) {
    const code = String(raw?.code ?? '').trim()
    if (!code || seen.has(code)) continue
    seen.add(code)
    options.push({ label: String(raw?.name || code), value: code })
  }
  options.push({ label: '未分类（历史单）', value: UNCLASSIFIED_CODE })
  return options
}

/** 类型分布文案：`仅退款 3 · 退货退款 1 · 换货 0`，缺失类型按 0。 */
export function typeDistributionText(byType: unknown): string {
  const rows = Array.isArray(byType) ? byType : []
  const countOf = (type: number) => {
    const row = rows.find((r: any) => Number(r?.type) === type)
    return Number(row?.count || 0)
  }
  return `仅退款 ${countOf(1)} · 退货退款 ${countOf(2)} · 换货 ${countOf(3)}`
}

export interface ReasonSummaryCards {
  count: number
  quantity: number
  amount: string
  unclassifiedCount: number
  typeText: string
}

/** 汇总卡取值：区间单数 / 申请件数 / 金额 / 未分类单数 / 类型分布文案。 */
export function summaryCards(summary: any): ReasonSummaryCards {
  return {
    count: Number(summary?.total?.count || 0),
    quantity: Number(summary?.total?.quantity || 0),
    amount: String(summary?.total?.amount ?? '0'),
    unclassifiedCount: Number(summary?.unclassified?.count || 0),
    typeText: typeDistributionText(summary?.byType),
  }
}
