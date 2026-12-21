/** 工作台看板的纯展示逻辑：区间档位、环比文案、比率、柱高、日期标签、名次与库存色阶。 */

export type DashboardDays = 1 | 7 | 30

/** 三档区间，与后端 `days` 参数一致。 */
export const DASHBOARD_DAYS: DashboardDays[] = [1, 7, 30]

/** 区间偏好存本地，刷新后保持上次选择。 */
export const DASHBOARD_DAYS_KEY = 'yc_dashboard_days'

/** 只接受 1/7/30，其它值（含 null、字符串、NaN）回落 7，与后端同一口径。 */
export function normalizeDays(value: unknown): DashboardDays {
  const n = typeof value === 'number' ? value : Number(value)
  return (DASHBOARD_DAYS as number[]).includes(n) ? (n as DashboardDays) : 7
}

/** 环比文案：null（上期为 0）显示「—」，其余带符号保留 1 位。 */
export function changeText(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) {
    return '—'
  }
  const n = Number(value)
  return `${n > 0 ? '+' : ''}${n.toFixed(1)}%`
}

/** 环比配色：涨绿跌红，持平或缺失为灰。 */
export function changeClass(value: number | null | undefined): 'up' | 'down' | 'flat' {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) {
    return 'flat'
  }
  const n = Number(value)
  return n > 0 ? 'up' : n < 0 ? 'down' : 'flat'
}

/** 比率展示：百分数保留 1 位，空值按 0.0%。 */
export function formatRate(value: unknown): string {
  const n = Number(value)
  const safe = Number.isFinite(n) ? n : 0
  return `${safe.toFixed(1)}%`
}

/** 趋势柱高：按区间内最大 GMV 归一，最低 2% 保证空数据也有一条可见基线。 */
export function trendBarHeight(gmv: unknown, max: unknown): string {
  const value = Number(gmv)
  const ceiling = Number(max)
  if (!Number.isFinite(value) || !Number.isFinite(ceiling) || value <= 0 || ceiling <= 0) {
    return '2%'
  }
  const percent = Math.round((value / ceiling) * 100)
  return `${Math.min(100, Math.max(2, percent))}%`
}

/** 日期标签：今天显示「今天」，其余显示「月/日」。 */
export function dayLabel(date: string, today: string): string {
  if (!date) return ''
  return date === today ? '今天' : date.slice(5).replace('-', '/')
}

/** 热销榜名次配色：前三名金银铜，其余无色。 */
export function rankClass(index: number): string {
  return ['gold', 'silver', 'bronze'][index] || ''
}

/** 库存色阶：0 断货红、≤5 紧张橙、其余黄。 */
export function stockClass(available: unknown): 'out' | 'low' | 'warn' {
  const n = Number(available)
  const safe = Number.isFinite(n) ? n : 0
  return safe <= 0 ? 'out' : safe <= 5 ? 'low' : 'warn'
}
