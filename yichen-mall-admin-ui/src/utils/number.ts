/** 有符号整数展示：用于库存流水的变更量（+3 / -2 / 0），空值与非法值按 0。 */
export function formatSigned(value: unknown): string {
  const n = typeof value === 'number' ? value : Number(value)
  const safe = Number.isFinite(n) ? Math.trunc(n) : 0
  return safe > 0 ? `+${safe}` : String(safe)
}
