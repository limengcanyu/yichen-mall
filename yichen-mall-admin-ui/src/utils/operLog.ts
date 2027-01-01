import type { OperLogAction, OperLogQuery } from '../api'

/**
 * 操作审计的展示口径（M89）。
 *
 * 全部是纯函数：后端只给事实（模块码、动作码、状态、耗时），文案与筛选联动都在这里定，
 * 页面不再各写一套。模块中文名不在这里维护——后端已下发 `moduleName`，前端复制一份就是第二口径。
 */

/** 后端时间串是应用本地时钟（无时区）：`2027-01-01T15:28:30` → `01-01 15:28:30`。 */
export function shortTime(value: string | null | undefined): string {
  if (!value) return '—'
  const text = String(value).replace('T', ' ')
  return text.length >= 19 ? text.slice(5, 19) : text
}

/** 完整时间（详情抽屉用）：`2027-01-01T15:28:30` → `2027-01-01 15:28:30`。 */
export function fullTime(value: string | null | undefined): string {
  if (!value) return '—'
  return String(value).replace('T', ' ')
}

/** 1 成功 / 0 失败（缺值按成功，与后端 status 兜底一致）。 */
export function statusText(status: number | null | undefined): '成功' | '失败' {
  return status === 0 ? '失败' : '成功'
}

/** el-tag 的 type：失败红、成功绿。 */
export function statusTagType(status: number | null | undefined): 'danger' | 'success' {
  return status === 0 ? 'danger' : 'success'
}

/** 角色：ADMIN 管理员 / SYSTEM 系统，其它原样（防御未来新增角色）。 */
export function roleLabel(role: string | null | undefined): string {
  if (!role) return '—'
  if (role === 'ADMIN') return '管理员'
  if (role === 'SYSTEM') return '系统'
  return role
}

/** 耗时：< 1000 显示毫秒，超过显示 `1.2 s`（审计里慢请求才有意义）。 */
export function costText(ms: number | null | undefined): string {
  const value = ms ?? 0
  if (value < 1000) return `${value} ms`
  return `${(value / 1000).toFixed(1)} s`
}

/** 动作清单里出现过的模块（按后端给的顺序去重，保持「商品→库存→售后…」的固定序）。 */
export function modulesOf(actions: OperLogAction[]): Array<{ module: string; moduleName: string }> {
  const seen = new Set<string>()
  const list: Array<{ module: string; moduleName: string }> = []
  for (const action of actions) {
    if (seen.has(action.module)) continue
    seen.add(action.module)
    list.push({ module: action.module, moduleName: action.moduleName })
  }
  return list
}

/** 某模块下的动作选项（未选模块时给全部，便于「不选模块直接选动作」）。 */
export function actionsOf(actions: OperLogAction[], module: string | null | undefined): OperLogAction[] {
  if (!module) return actions
  return actions.filter(action => action.module === module)
}

/** 动作下拉文案：`调库存（stock.adjust · 2 次）`。 */
export function actionLabel(action: OperLogAction): string {
  return `${action.actionName}（${action.action} · ${action.count} 次）`
}

/**
 * 三个展示函数的入参都是「宽松结构」而不是 `Pick<OperLogRow, ...>`：
 * el-table 的插槽 `row` 是 `DefaultRow`（类型空），用必需字段的 Pick 会让 vue-tsc 直接报 TS2345。
 */
export interface OperLogTargetLike {
  targetNo?: string | null
  targetType?: string | null
  targetId?: number | null
}

/** 摘要用到的两个字段。 */
export interface OperLogSummaryLike {
  summary?: string | null
  actionName?: string | null
}

/** 失败原因用到的字段。 */
export interface OperLogErrorLike {
  errorMsg?: string | null
}

/** 审计对象：优先单号，其次 `类型#id`，都没有给 `—`。 */
export function targetText(row: OperLogTargetLike): string {
  if (row.targetNo && row.targetNo.trim()) return row.targetNo.trim()
  if (row.targetType && row.targetId !== null && row.targetId !== undefined) {
    return `${row.targetType}#${row.targetId}`
  }
  return '—'
}

/** 摘要：库里保证非空，空则退化为动作名（导出/旧数据兜底）。 */
export function summaryText(row: OperLogSummaryLike): string {
  return row.summary && row.summary.trim() ? row.summary : row.actionName || '—'
}

/** 失败原因展示：无错误给空串（页面据此不画红字），有则原样（后端已截 255）。 */
export function errorText(row: OperLogErrorLike): string {
  return row.errorMsg || ''
}

/** 明细按 `; ` 切成多行（详情抽屉里一条一行，别堆成一行长文本）。 */
export function detailLines(detail: string | null | undefined): string[] {
  if (!detail) return []
  return detail
    .split(';')
    .map(part => part.trim())
    .filter(part => part.length > 0)
}

/**
 * 组装查询参数：空串按「不筛选」丢掉（后端也把空串当不筛选，但别让它出现在 URL 里）。
 *
 * <p>`status` 只有 0 / 1 有意义，其它值不发——`status=0`（失败）是有效筛选，
 * 不能用 `if (params.status)` 判，会把 0 丢掉（本仓多次踩过这种 falsy 坑）。
 */
export function queryOf(
  state: {
    module?: string | null
    action?: string | null
    operator?: string | null
    targetType?: string | null
    targetNo?: string | null
    keyword?: string | null
    status?: number | null
  },
  days: number,
  pageNo: number,
  pageSize: number,
): OperLogQuery {
  const query: OperLogQuery = { days, pageNo, pageSize }
  const module = (state.module || '').trim()
  const action = (state.action || '').trim()
  const operator = (state.operator || '').trim()
  const targetType = (state.targetType || '').trim()
  const targetNo = (state.targetNo || '').trim()
  const keyword = (state.keyword || '').trim()
  if (module) query.module = module
  if (action) query.action = action
  if (operator) query.operator = operator
  if (targetType) query.targetType = targetType
  if (targetNo) query.targetNo = targetNo
  if (keyword) query.keyword = keyword
  if (state.status === 0 || state.status === 1) query.status = state.status
  return query
}

/** 失败占比（模块条上的宽度）：总数 0 时给 0，不除零。 */
export function failureRate(count: number, failed: number): number {
  if (!count || count <= 0) return 0
  return Math.round((failed / count) * 100)
}
