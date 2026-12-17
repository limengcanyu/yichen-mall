/** 金额展示：千分位 + 固定两位小数；空值/非法值一律按 0.00 处理，避免渲染出 NaN。 */
export function formatAmount(value: unknown): string {
  const n = typeof value === 'number' ? value : Number(value)
  const safe = Number.isFinite(n) ? n : 0
  return safe.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}
