import type { ConsistencyCheck, ConsistencyItem, ConsistencyReport } from '../api'

/**
 * 一致性巡检页的展示口径（M92）。
 *
 * 纯函数：后端只给事实（count / samples / error / severity 码），
 * 「算通过还是异常」「分组顺序」「样本哪些列」都在这里定，页面与单测共用一套。
 */

/** 8 项检查的域顺序（与后端 `ConsistencyChecks` 的注册顺序一致，页面不许自己排）。 */
export const DOMAIN_ORDER = ['order', 'stock', 'point', 'mkt', 'purchase', 'finance', 'system'] as const

/** 1 高 / 2 中 / 3 低。 */
export function severityType(severity: number | null | undefined): 'danger' | 'warning' | 'info' {
  if (severity === 1) return 'danger'
  if (severity === 2) return 'warning'
  return 'info'
}

/** 结果三分：通过 / 有异常 / 没跑成功——「没跑成功」不能算通过。 */
export type CheckState = 'ok' | 'violated' | 'failed'

export function stateOf(item: Pick<ConsistencyCheck, 'count' | 'error'>): CheckState {
  if (item.error) return 'failed'
  return item.count && item.count > 0 ? 'violated' : 'ok'
}

/** 结果文案：`通过` / `3 条` / `执行失败`（不显示「null」）。 */
export function resultText(item: Pick<ConsistencyCheck, 'count' | 'error'>): string {
  const state = stateOf(item)
  if (state === 'failed') return '执行失败'
  if (state === 'ok') return '通过'
  return `${item.count} 条`
}

/** 一句总结：全通过 / 发现 N 项 / 另有 M 项没跑成功。 */
export function summarize(report: Pick<ConsistencyReport, 'total' | 'passed' | 'violated' | 'failed'>): string {
  if (report.total === 0) return '没有执行任何检查项'
  if (report.violated === 0 && report.failed === 0) return `${report.total} 项全部通过`
  const parts: string[] = []
  if (report.violated > 0) parts.push(`发现 ${report.violated} 项异常`)
  if (report.failed > 0) parts.push(`${report.failed} 项没跑成功`)
  return parts.join('，')
}

/** 耗时：三位以内直接毫秒，超过 1 秒换算，避免「1287 ms」这种要人算的显示。 */
export function elapsedText(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || ms < 0) return '—'
  if (ms < 1000) return `${ms} ms`
  return `${(ms / 1000).toFixed(1)} s`
}

/** 分组：按域聚合，域顺序固定（不在 `DOMAIN_ORDER` 里的排最后并按 code 保序）。 */
export function groupByDomain<T extends Pick<ConsistencyItem, 'domain' | 'domainLabel'>>(
  items: T[],
): { domain: string; label: string; items: T[] }[] {
  const groups = new Map<string, { domain: string; label: string; items: T[] }>()
  for (const item of items) {
    const found = groups.get(item.domain)
    if (found) {
      found.items.push(item)
    } else {
      groups.set(item.domain, { domain: item.domain, label: item.domainLabel, items: [item] })
    }
  }
  const rank = (domain: string) => {
    const index = DOMAIN_ORDER.indexOf(domain as (typeof DOMAIN_ORDER)[number])
    return index < 0 ? DOMAIN_ORDER.length : index
  }
  return [...groups.values()].sort((a, b) => rank(a.domain) - rank(b.domain))
}

/**
 * 样本表的列：取首行 key，把 `id` 挪到最后（定位用，不占首列）。
 *
 * <p>样本是 `Map<String,Object>`，列随检查项变化——页面必须动态渲染，
 * 不能写死某一项的字段名。
 */
export function sampleColumns(samples: Record<string, unknown>[] | null | undefined): string[] {
  if (!samples || samples.length === 0) return []
  const keys = Object.keys(samples[0])
  return [...keys.filter(key => key !== 'id'), ...keys.filter(key => key === 'id')]
}

/** 单元格：`null` / 空串显示 `—`，其余原样（金额与时间都由后端格式化好）。 */
export function cellText(value: unknown): string {
  if (value === null || value === undefined || value === '') return '—'
  return String(value)
}
