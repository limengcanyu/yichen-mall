/** H5 价签金额：固定两位小数、不加千分位（模板把整数与小数分开渲染，加逗号会破版）。 */
export function formatPrice(value: unknown): string {
  const n = typeof value === 'number' ? value : Number(value)
  const safe = Number.isFinite(n) ? n : 0
  return safe.toFixed(2)
}
