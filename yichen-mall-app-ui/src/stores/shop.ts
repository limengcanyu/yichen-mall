import { computed, ref } from 'vue'
import { applyShop, isMember, mallShops } from '../api'
import { loadCart } from './cart'
import {
  PLATFORM_SHOP,
  type ShopOption,
  currentShop,
  isPlatformShop,
  shopLabel,
} from '../utils/shop'

/** 当前店铺（null = 未选店，等价平台自营） */
export const shop = ref<ShopOption | null>(currentShop())
/** 可选店铺（公开接口，只含启用店） */
export const shops = ref<ShopOption[]>([])
/** 选店弹层可见性 */
export const pickerVisible = ref(false)
/** 列表是否已拉取过（避免每次进首页重复请求） */
const loaded = ref(false)

export const shopLabelText = computed(() => shopLabel(shop.value))
export const isPlatform = computed(() => isPlatformShop(shop.value))
/** 店铺提示条只在选过子店时显示（平台自营是默认态，不打扰） */
export const showShopTip = computed(() => !isPlatformShop(shop.value))

/** 拉店铺列表；失败时保留上次结果并返回空数组，调用方自行决定是否弹层 */
export async function loadShops(force = false): Promise<ShopOption[]> {
  if (loaded.value && !force) return shops.value
  try {
    const list: any = await mallShops()
    shops.value = Array.isArray(list) ? list : []
    loaded.value = true
  } catch {
    /* 网络异常：保持现状，用户仍可在旧店铺里浏览 */
  }
  return shops.value
}

/** 打开选店弹层（顺带补拉列表） */
export async function openPicker(): Promise<void> {
  await loadShops()
  pickerVisible.value = true
}

/**
 * 选定店铺：换租户、重签游客、重载购物车。
 *
 * 会员态清理由 `applyShop` 统一做，调用方负责在 `shouldLogoutOnSwitch`
 * 为真时先弹确认（用户不同意就不该走到这里）。
 */
export async function chooseShop(next: ShopOption): Promise<void> {
  const member = isMember()
  await applyShop(next)
  shop.value = currentShop()
  pickerVisible.value = false
  await loadCart()
  // 页面商品/活动/订单都属于店铺：通知已挂载的页面重新拉数
  window.dispatchEvent(new CustomEvent('yc:shop-changed'))
  if (member) {
    // 会员态已清，页面上的登录信息需要跟着刷新
    window.dispatchEvent(new CustomEvent('yc:identity-changed'))
  }
}

/** 首次进入（本地没有选择）：弹一次选店；关掉就按平台自营继续，之后不再弹 */
export async function ensureShopPicked(): Promise<void> {
  if (currentShop()) return
  const list = await loadShops()
  if (list.length > 1) pickerVisible.value = true
  else shop.value = PLATFORM_SHOP
}

/** 用户跳过选择：按平台自营继续（写下来才不会每次启动都弹） */
export function skipPicking(): Promise<void> {
  return chooseShop(PLATFORM_SHOP)
}
