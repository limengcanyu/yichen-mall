/**
 * 管理端权限点（M91）：后端 `/api/admin/me/permissions` 是唯一事实来源，这里只做
 * 「存下来 → 判断 → 过滤菜单」三件事，不做任何权限推导。
 *
 * 三条口径：
 * 1. `superAdmin=true` 直接全通过（与后端 `PermissionInterceptor` 一致），不再看 `perms`；
 * 2. 页面上没写 `perm` 的（例如数据导出页，目标报表随选择变化）按「登录即可进」处理，
 *    真正的拦截交给后端 403，前端不假装自己有第二套规则；
 * 3. 没有可用权限时 `firstPermittedPath` 返回空串，由调用方决定兜底文案，避免把人
 *    塞到一个自己进不去的页面里反复被弹回去。
 */

export const PERM_KEY = 'yichen_perms'

export interface RoleRef {
  id: number
  code: string
  name: string
}

/** 当前登录管理员的权限快照。 */
export interface PermState {
  superAdmin: boolean
  perms: string[]
  roles: RoleRef[]
}

/** 权限（或店铺）变化、还没拉到新权限时用它，保证不会误放行。 */
export const EMPTY_PERM_STATE: PermState = { superAdmin: false, perms: [], roles: [] }

/** 菜单 / 路由的最小形状：要有 path，权限点可选。 */
export interface PermEntry {
  path: string
  /** 进去需要的权限点；不填表示登录即可 */
  perm?: string
  /** 只有平台自营管理员能进（店铺管理等），与权限点无关 */
  platformOnly?: boolean
}

export function savePermState(state: PermState) {
  localStorage.setItem(
    PERM_KEY,
    JSON.stringify({ superAdmin: !!state.superAdmin, perms: state.perms, roles: state.roles }),
  )
}

/** 读缓存；没登录过、格式坏了、被手工改过一律按「零权限」处理。 */
export function loadPermState(): PermState {
  const raw = localStorage.getItem(PERM_KEY)
  if (!raw) {
    return EMPTY_PERM_STATE
  }
  try {
    const parsed = JSON.parse(raw) as Partial<PermState>
    return {
      superAdmin: parsed.superAdmin === true,
      perms: Array.isArray(parsed.perms) ? parsed.perms.filter(p => typeof p === 'string') : [],
      roles: Array.isArray(parsed.roles) ? (parsed.roles as RoleRef[]) : [],
    }
  } catch {
    return EMPTY_PERM_STATE
  }
}

export function clearPermState() {
  localStorage.removeItem(PERM_KEY)
}

/** 有没有某个权限点。 */
export function can(state: PermState, perm: string): boolean {
  if (state.superAdmin) {
    return true
  }
  return !!perm && state.perms.includes(perm)
}

/** 只需要其中一个权限点时用（如「订单或售后」的合并入口）。 */
export function canAny(state: PermState, perms: string[]): boolean {
  return perms.some(perm => can(state, perm))
}

/** 页面级判断：没写 perm 的页面放行，交给后端兜底。 */
export function canPage(state: PermState, perm?: string): boolean {
  return !perm || can(state, perm)
}

/** 菜单可见性：平台专属 + 权限点都满足才显示。 */
export function filterMenus<T extends PermEntry>(
  entries: T[],
  state: PermState,
  platformAdmin: boolean,
): T[] {
  return entries.filter(
    entry => (!entry.platformOnly || platformAdmin) && canPage(state, entry.perm),
  )
}

/**
 * 无权限时该跳哪儿：第一个「能进」的路由。
 *
 * <p>优先工作台（绝大多数角色都有），工作台都进不去就按路由声明顺序找第一个，
 * 一个都没权限返回空串。
 */
export function firstPermittedPath(
  entries: PermEntry[],
  state: PermState,
  platformAdmin: boolean,
): string {
  const allowed = filterMenus(entries, state, platformAdmin)
  if (allowed.length === 0) {
    return ''
  }
  const dashboard = allowed.find(entry => entry.path === '/dashboard')
  return dashboard ? dashboard.path : allowed[0].path
}
