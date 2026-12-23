import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import {
  PLATFORM_SHOP,
  SHOP_KEY,
  type ShopOption,
  currentShop,
  isPlatformShop,
  isShopUnavailable,
  normalizeShopCode,
  sameShop,
  saveShop,
  shopLabel,
  shouldLogoutOnSwitch,
  tenantHeaderOf,
} from './shop'

/** node 环境没有 localStorage：用一个内存实现顶上（只测本模块用到的三个方法） */
function stubStorage() {
  const map = new Map<string, string>()
  ;(globalThis as any).localStorage = {
    getItem: (k: string) => map.get(k) ?? null,
    setItem: (k: string, v: string) => void map.set(k, String(v)),
    removeItem: (k: string) => void map.delete(k),
    clear: () => map.clear(),
  }
  return map
}

const SHOP02: ShopOption = { code: 'shop02', name: '二号店', platform: false }
const SHOP03: ShopOption = { code: 'shop03', name: '三号店 · 生鲜', platform: false }

describe('shop 多店铺入口', () => {
  let map: Map<string, string>

  beforeEach(() => {
    map = stubStorage()
  })

  afterEach(() => {
    delete (globalThis as any).localStorage
  })

  it('未选店时 currentShop 返回 null，isPlatformShop 视为平台自营', () => {
    expect(currentShop()).toBeNull()
    expect(isPlatformShop(null)).toBe(true)
    expect(isPlatformShop(undefined)).toBe(true)
    expect(isPlatformShop(SHOP02)).toBe(false)
  })

  it('saveShop 归一为小写编码并回读，platform 按编码修正', () => {
    saveShop({ code: '  SHOP02 ', name: ' 二号店 ', platform: false })
    const saved = currentShop()
    expect(saved).toEqual({ code: 'shop02', name: '二号店', platform: false })
    // 存 plat 时即使 platform 标错也按平台自营处理
    saveShop({ code: 'PLAT', name: '', platform: false })
    expect(currentShop()).toEqual({ code: 'plat', name: 'plat', platform: true })
  })

  it('存坏的数据、空编码都当未选店', () => {
    map.set(SHOP_KEY, '{not json')
    expect(currentShop()).toBeNull()
    map.set(SHOP_KEY, JSON.stringify({ name: '没有编码' }))
    expect(currentShop()).toBeNull()
    saveShop({ code: '   ', name: '空', platform: false })
    expect(map.has(SHOP_KEY)).toBe(false)
  })

  it('saveShop(null) 清空选择', () => {
    saveShop(SHOP02)
    expect(currentShop()).not.toBeNull()
    saveShop(null)
    expect(currentShop()).toBeNull()
  })

  it('shopLabel：平台自营固定文案，子店用店铺名，缺名回退编码', () => {
    expect(shopLabel(null)).toBe('平台自营')
    expect(shopLabel(PLATFORM_SHOP)).toBe('平台自营')
    expect(shopLabel(SHOP03)).toBe('三号店 · 生鲜')
    expect(shopLabel({ code: 'shop09', name: '  ', platform: false })).toBe('shop09')
  })

  it('tenantHeaderOf：平台自营不发头，子店发归一编码', () => {
    expect(tenantHeaderOf(null)).toBeNull()
    expect(tenantHeaderOf(PLATFORM_SHOP)).toBeNull()
    expect(tenantHeaderOf(SHOP02)).toBe('shop02')
    expect(tenantHeaderOf({ code: ' SHOP02 ', name: '', platform: false })).toBe('shop02')
  })

  it('sameShop：未选店与平台自营同店，子店之间不同店', () => {
    expect(sameShop(null, PLATFORM_SHOP)).toBe(true)
    expect(sameShop(SHOP02, { ...SHOP02, code: 'SHOP02' })).toBe(true)
    expect(sameShop(SHOP02, SHOP03)).toBe(false)
  })

  it('shouldLogoutOnSwitch：会员换店才需要登出，游客与同店都不需要', () => {
    expect(shouldLogoutOnSwitch(PLATFORM_SHOP, SHOP02, true)).toBe(true)
    expect(shouldLogoutOnSwitch(SHOP02, SHOP03, true)).toBe(true)
    expect(shouldLogoutOnSwitch(PLATFORM_SHOP, SHOP02, false)).toBe(false)
    expect(shouldLogoutOnSwitch(SHOP02, SHOP02, true)).toBe(false)
    expect(shouldLogoutOnSwitch(null, PLATFORM_SHOP, true)).toBe(false)
  })

  it('isShopUnavailable：只认后端那句业务文案', () => {
    expect(isShopUnavailable('店铺不存在或已停用')).toBe(true)
    expect(isShopUnavailable('请求失败：店铺不存在或已停用')).toBe(true)
    expect(isShopUnavailable('库存不足')).toBe(false)
    expect(isShopUnavailable(null)).toBe(false)
  })

  it('normalizeShopCode 去空白转小写', () => {
    expect(normalizeShopCode(' Shop03 ')).toBe('shop03')
    expect(normalizeShopCode(null)).toBe('')
  })
})
