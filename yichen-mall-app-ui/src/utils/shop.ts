/**
 * 多店铺入口（M40）：买家在当前浏览器选中的店铺。
 *
 * 只做三件事：把「选中的店铺」持久化在 localStorage、给请求层算出租户头、
 * 判定切店是否需要会员登出。真正的租户切换由后端按 `X-Tenant-Code` 完成，
 * 前端不解析令牌、不自行拼租户 ID。
 */

/** 店铺选项（`GET /api/mall/tenants` 返回项） */
export interface ShopOption {
  code: string
  name: string
  platform: boolean
}

/** 当前店铺的 localStorage 键（未选择时不写） */
export const SHOP_KEY = 'yichen_shop'

/** 平台自营（不选店时的默认店铺，后端租户 0） */
export const PLATFORM_SHOP: ShopOption = {
  code: 'plat',
  name: '易宸商城（平台自营）',
  platform: true,
}

/** 店铺编码归一：去空白 + 小写（后端编码本就小写，防手输大写） */
export function normalizeShopCode(code?: string | null): string {
  return (code || '').trim().toLowerCase()
}

/** 是否平台自营：未选店也算（等价于后端租户 0） */
export function isPlatformShop(shop?: ShopOption | null): boolean {
  if (!shop) return true
  return !!shop.platform || normalizeShopCode(shop.code) === PLATFORM_SHOP.code
}

/** 读当前店铺：没存过、存坏了都返回 null（调用方按「未选店」处理） */
export function currentShop(): ShopOption | null {
  let raw: string
  try {
    raw = localStorage.getItem(SHOP_KEY) ?? ''
  } catch {
    return null
  }
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw) as Partial<ShopOption>
    const code = normalizeShopCode(parsed?.code)
    if (!code) return null
    return {
      code,
      name: (parsed?.name || '').trim() || code,
      platform: !!parsed?.platform || code === PLATFORM_SHOP.code,
    }
  } catch {
    return null
  }
}

/** 写当前店铺；传 null 或空编码表示清空（回到「未选店」） */
export function saveShop(shop?: ShopOption | null): void {
  try {
    const code = normalizeShopCode(shop?.code)
    if (!shop || !code) {
      localStorage.removeItem(SHOP_KEY)
      return
    }
    localStorage.setItem(
      SHOP_KEY,
      JSON.stringify({
        code,
        name: (shop.name || '').trim() || code,
        platform: isPlatformShop(shop),
      }),
    )
  } catch {
    /* 隐私模式下 localStorage 不可用：退化为「不记住选择」 */
  }
}

/** 店铺展示名：平台自营固定文案，子店用店铺名（缺失回退编码） */
export function shopLabel(shop?: ShopOption | null): string {
  if (isPlatformShop(shop)) return '平台自营'
  return (shop?.name || '').trim() || normalizeShopCode(shop?.code) || '店铺'
}

/**
 * 选店请求头：平台自营返回 null（等同不选店，后端租户 0），
 * 子店返回归一后的编码。
 */
export function tenantHeaderOf(shop?: ShopOption | null): string | null {
  if (!shop || isPlatformShop(shop)) return null
  return normalizeShopCode(shop.code) || null
}

/** 同一家店：编码相同即同店（未选店与平台自营视为同店） */
export function sameShop(a?: ShopOption | null, b?: ShopOption | null): boolean {
  const left = isPlatformShop(a) ? PLATFORM_SHOP.code : normalizeShopCode(a?.code)
  const right = isPlatformShop(b) ? PLATFORM_SHOP.code : normalizeShopCode(b?.code)
  return left === right
}

/**
 * 切店是否需要会员登出：会员是「店内会员」（同手机号各店各一份），
 * 换到另一家店必须重新登录，否则订单归属会含糊。
 */
export function shouldLogoutOnSwitch(
  from: ShopOption | null | undefined,
  to: ShopOption | null | undefined,
  member: boolean,
): boolean {
  return !!member && !sameShop(from, to)
}

/** 后端「店铺不存在或已停用」的业务文案：命中即清本地选择并重弹选店 */
export const SHOP_UNAVAILABLE_MESSAGE = '店铺不存在或已停用'

export function isShopUnavailable(msg?: string | null): boolean {
  return (msg || '').includes(SHOP_UNAVAILABLE_MESSAGE)
}
