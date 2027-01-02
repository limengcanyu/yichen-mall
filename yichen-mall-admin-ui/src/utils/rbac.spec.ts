import { describe, expect, it } from 'vitest'
import {
  can,
  canAny,
  canPage,
  EMPTY_PERM_STATE,
  filterMenus,
  firstPermittedPath,
  type PermState,
} from './rbac'

function state(perms: string[], superAdmin = false): PermState {
  return { superAdmin, perms, roles: [] }
}

describe('rbac: 权限点判断', () => {
  it('超管不看 perms，一律放行', () => {
    const boss = state([], true)
    expect(can(boss, 'finance:view')).toBe(true)
    expect(can(boss, '随便一个没登记的点')).toBe(true)
  })

  it('普通管理员只认自己有的点', () => {
    const clerk = state(['order:view'])
    expect(can(clerk, 'order:view')).toBe(true)
    expect(can(clerk, 'order:ship')).toBe(false)
    expect(can(clerk, 'finance:view')).toBe(false)
  })

  it('零权限的人什么点都没有', () => {
    expect(can(EMPTY_PERM_STATE, 'order:view')).toBe(false)
    expect(canAny(EMPTY_PERM_STATE, ['order:view', 'refund:view'])).toBe(false)
  })

  it('canAny 命中任意一个即可', () => {
    expect(canAny(state(['refund:view']), ['order:view', 'refund:view'])).toBe(true)
  })

  it('页面没写 perm 时放行，交给后端兜底', () => {
    expect(canPage(EMPTY_PERM_STATE, undefined)).toBe(true)
    expect(canPage(EMPTY_PERM_STATE, 'order:view')).toBe(false)
  })
})

describe('rbac: 菜单过滤与兜底跳转', () => {
  const menus = [
    { path: '/dashboard', perm: 'dashboard:view' },
    { path: '/orders', perm: 'order:view' },
    { path: '/tenants', perm: 'tenant:manage', platformOnly: true },
    { path: '/exports' },
  ]

  it('按权限点过滤，平台专属双条件都看', () => {
    expect(filterMenus(menus, state(['order:view']), false).map(m => m.path)).toEqual([
      '/orders',
      '/exports',
    ])
    expect(filterMenus(menus, state(['dashboard:view', 'tenant:manage']), true).map(m => m.path)).toEqual(
      ['/dashboard', '/tenants', '/exports'],
    )
  })

  it('没写 perm 的页面所有人可见', () => {
    expect(filterMenus(menus, EMPTY_PERM_STATE, false).map(m => m.path)).toEqual(['/exports'])
  })

  it('跳转优先工作台', () => {
    expect(firstPermittedPath(menus, state(['order:view', 'dashboard:view']), false)).toBe('/dashboard')
  })

  it('工作台进不去就退到第一个能进的页面', () => {
    expect(firstPermittedPath(menus, state(['order:view']), false)).toBe('/orders')
  })

  it('一个都无法进时返回空串', () => {
    const onlyGated = [{ path: '/orders', perm: 'order:view' }]
    expect(firstPermittedPath(onlyGated, EMPTY_PERM_STATE, false)).toBe('')
  })

  it('超管能进所有带权限点的页面', () => {
    expect(filterMenus(menus, state([], true), true)).toHaveLength(4)
    expect(firstPermittedPath(menus, state([], true), true)).toBe('/dashboard')
  })
})
