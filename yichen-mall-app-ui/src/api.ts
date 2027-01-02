import axios from 'axios'
import { showToast } from 'vant'
import { idempotencyKey, idempotencyHeaders, releaseIdempotencyKey } from './utils/idempotency'
import { jwtExp } from './utils/jwt'
import {
  type ShopOption,
  currentShop,
  isShopUnavailable,
  saveShop,
  tenantHeaderOf,
} from './utils/shop'

/** 会员令牌（登录后持久化） */
const MEMBER_KEY = 'yichen_mall_member_token'
/** 会员信息（昵称、脱敏手机号等） */
const MEMBER_INFO_KEY = 'yichen_mall_member'
/** 游客令牌（未登录时的隐式身份） */
const GUEST_KEY = 'yichen_mall_guest_token'
/** 稳定设备标识：游客 userId 由它哈希得到 */
const CLIENT_KEY = 'yichen_mall_client_id'
/** 旧版本只有单一令牌，启动时迁移为游客令牌 */
const LEGACY_KEY = 'yichen_mall_token'

export interface MemberInfo {
  id: number
  phone: string
  nickname?: string
  avatar?: string
  gender?: number
}

export const api = axios.create({ baseURL: '/api', timeout: 15000 })

function activeToken(): string | null {
  return localStorage.getItem(MEMBER_KEY) || localStorage.getItem(GUEST_KEY)
}

api.interceptors.request.use(cfg => {
  const token = activeToken()
  if (token) cfg.headers.Authorization = `Bearer ${token}`
  // 多店铺（M40）：选中子店时带店铺编码；有令牌时后端以令牌里的店铺为准，头被忽略
  const tenantCode = tenantHeaderOf(currentShop())
  if (tenantCode) cfg.headers['X-Tenant-Code'] = tenantCode
  return cfg
})

/**
 * 带幂等键的写请求（M90）。
 *
 * <p>同一 scope 复用同一个键：连点、超时重试都算一次操作，后端只会执行一次；成功后调用
 * {@link releaseIdempotencyKey} 作废，下一次点击才是新操作。四个必带键的端点：
 * 下单、发起支付、申请售后、领取优惠券。
 */
export async function postIdempotent<T = any>(url: string, body: any, scope: string): Promise<T> {
  try {
    const data: T = await (api.post(url, body, { headers: idempotencyHeaders(scope) }) as any)
    releaseIdempotencyKey(scope)
    return data
  } catch (e: any) {
    // 业务失败（数字 code，非 409）：后端已释放占位，这次意图结束，下次点击换新键
    // 409：同键正在处理中被别的请求体占用 —— 键必须留着，用户重试仍是同一次操作
    // 网络错误（字符串 code）：结果未知，键留着，重试走幂等
    if (typeof e?.code === 'number' && e.code !== 409) releaseIdempotencyKey(scope)
    throw e
  }
}

/** 领取优惠券后作废该券的键，用户「再点一次」是新意图（后端仍会按一券一张拒掉） */
export function releaseClaimKey(couponId: number | string): void {
  releaseIdempotencyKey(scopeOfClaim(couponId))
}

function scopeOfClaim(couponId: number | string): string {
  return `coupon:claim:${couponId}`
}

/** 幂等键 scope 的唯一拼法，页面与 api 层共用，避免两处各写一份字符串 */
export const idemScope = {
  checkout: 'order:checkout',
  pay: (orderId: number | string) => `pay:${orderId}`,
  refund: (orderId: number | string) => `refund:${orderId}`,
  claim: scopeOfClaim,
}

/** 当前 scope 的键（调试与单测用） */
export function idemKeyOf(scope: string): string {
  return idempotencyKey(scope)
}

/** 店铺被停用/删除时的兜底回调（由 App 注册：清本地选择并重弹选店） */
let shopUnavailableHandler: (() => void) | null = null

export function setShopUnavailableHandler(fn: (() => void) | null): void {
  shopUnavailableHandler = fn
}

/** 服务端签发的游客标识（原始 ID + 签名）：浏览器只持久化与回传，不自行生成。 */
function storedClientId(): string | null {
  return localStorage.getItem(CLIENT_KEY)
}

let refreshing: Promise<void> | null = null

/** 裸 axios 不走拦截器：换游客令牌时手动补上店铺头，令牌才会签在当前店铺下 */
function guestHeaders(): Record<string, string> {
  const tenantCode = tenantHeaderOf(currentShop())
  return tenantCode ? { 'X-Tenant-Code': tenantCode } : {}
}

/**
 * 换取游客令牌。并发安全：多个请求同时 401 时只发起一次换发。
 */
export async function ensureGuestToken(force = false): Promise<void> {
  if (!force && activeToken()) return
  if (!refreshing) {
    refreshing = (async () => {
      try {
        const existing = storedClientId()
        const resp = await axios.post('/api/mall/guest', existing ? { clientId: existing } : {}, {
          timeout: 15000,
          headers: guestHeaders(),
        })
        const data = resp.data?.data
        if (data?.token) localStorage.setItem(GUEST_KEY, data.token)
        if (data?.clientId) localStorage.setItem(CLIENT_KEY, data.clientId)
      } catch {
        // 网络异常时保持安静，下一次请求会再尝试
      } finally {
        refreshing = null
      }
    })()
  }
  return refreshing
}

api.interceptors.response.use(
  resp => {
    const body = resp.data
    if (body && body.code !== 0) {
      // 本地记着的店铺被停用/删了：清掉选择并通知 App 重弹选店，别让用户卡在空店铺里
      if (isShopUnavailable(body.msg)) {
        saveShop(null)
        shopUnavailableHandler?.()
      }
      showToast(body.msg || '请求失败')
      return Promise.reject(body)
    }
    return body?.data
  },
  async err => {
    const original = err.config || {}
    // 令牌失效：会员令牌过期则降级为游客并重试一次，用户可在「我的」重新登录
    if (err.response?.status === 401 && !original._retried) {
      original._retried = true
      const wasMember = !!localStorage.getItem(MEMBER_KEY)
      localStorage.removeItem(MEMBER_KEY)
      localStorage.removeItem(MEMBER_INFO_KEY)
      localStorage.removeItem(GUEST_KEY)
      await ensureGuestToken(true)
      if (wasMember) showToast('登录已过期，请重新登录')
      if (activeToken()) return api.request(original)
    }
    showToast(err.response?.data?.msg || '网络错误，请稍后重试')
    return Promise.reject(err)
  },
)

/** 应用启动引导：迁移旧令牌并建立游客会话。 */
export async function bootstrap(): Promise<void> {
  const legacy = localStorage.getItem(LEGACY_KEY)
  if (legacy) {
    if (!localStorage.getItem(GUEST_KEY)) localStorage.setItem(GUEST_KEY, legacy)
    localStorage.removeItem(LEGACY_KEY)
  }
  await ensureGuestToken()
}

/* ---------------- 多店铺（M40） ---------------- */

/** 可进入的店铺（公开接口：只含启用店，平台自营在首位）。 */
export function mallShops(): Promise<ShopOption[]> {
  return api.get('/mall/tenants') as any
}

/**
 * 切店：先改本地选择，再丢掉旧令牌重签游客会话。
 *
 * - 游客：clientId 不变（仍是同一台设备），只换带新租户的令牌，购物车按店隔离；
 * - 会员：调用方必须先确认登出（`shouldLogoutOnSwitch`），这里统一清会员态。
 */
export async function applyShop(shop: ShopOption): Promise<void> {
  saveShop(shop)
  localStorage.removeItem(MEMBER_KEY)
  localStorage.removeItem(MEMBER_INFO_KEY)
  localStorage.removeItem(GUEST_KEY)
  await ensureGuestToken(true)
}

/** 当前店铺编码（登录时用：子店要带 tenantCode 才能登进本店账号）。 */
export function currentTenantCode(): string | undefined {
  return tenantHeaderOf(currentShop()) || undefined
}

/* ---------------- 会员身份 ---------------- */

export function isMember(): boolean {
  const token = localStorage.getItem(MEMBER_KEY)
  if (!token) return false
  const exp = jwtExp(token)
  if (exp !== null && exp * 1000 <= Date.now()) {
    // 会员令牌过期：清理会员态；游客令牌仍在，activeToken 自然回退到游客
    localStorage.removeItem(MEMBER_KEY)
    localStorage.removeItem(MEMBER_INFO_KEY)
    return false
  }
  return true
}

export function memberInfo(): MemberInfo | null {
  try {
    const raw = localStorage.getItem(MEMBER_INFO_KEY)
    return raw ? (JSON.parse(raw) as MemberInfo) : null
  } catch {
    return null
  }
}

function saveMemberSession(data: { accessToken: string; member: MemberInfo }): void {
  localStorage.setItem(MEMBER_KEY, data.accessToken)
  localStorage.setItem(MEMBER_INFO_KEY, JSON.stringify(data.member))
}

export interface MemberAuthResult {
  mergedCartLines: number
  mergedOrders: number
  member: MemberInfo
}

export async function registerMember(
  phone: string,
  password: string,
  nickname?: string,
): Promise<MemberAuthResult> {
  const data: any = await api.post('/member/auth/register', {
    phone,
    password,
    nickname: nickname || undefined,
    guestToken: localStorage.getItem(GUEST_KEY) || undefined,
    // 子店注册：会员归属当前店铺（平台自营不带，后端默认 0）
    tenantCode: currentTenantCode(),
  })
  saveMemberSession(data)
  return data
}

export async function loginMember(phone: string, password: string): Promise<MemberAuthResult> {
  const data: any = await api.post('/member/auth/login', {
    phone,
    password,
    guestToken: localStorage.getItem(GUEST_KEY) || undefined,
    tenantCode: currentTenantCode(),
  })
  saveMemberSession(data)
  return data
}

/** 退出登录：丢掉会员令牌，回到同一设备的游客身份。 */
export async function logoutMember(): Promise<void> {
  localStorage.removeItem(MEMBER_KEY)
  localStorage.removeItem(MEMBER_INFO_KEY)
  await ensureGuestToken(true)
}

/** 重置本设备身份：清空 clientId 与会员登录态，换一个全新游客。 */
export async function resetIdentity(): Promise<void> {
  localStorage.removeItem(MEMBER_KEY)
  localStorage.removeItem(MEMBER_INFO_KEY)
  localStorage.removeItem(GUEST_KEY)
  localStorage.removeItem(CLIENT_KEY)
  await ensureGuestToken(true)
}

/* ---------------- 商品评价 ---------------- */

export interface SpuComment {
  id: number
  nickname: string
  score: number
  content?: string
  images: string[]
  anonymous: boolean
  reply?: string
  replyAt?: string
  createdAt?: string
}

export interface CommentSummary {
  total: number
  score: number
  withImage: number
  positiveRate: number
  distribution: Record<string, number>
}

/** 商品评分汇总（均分 / 条数 / 星级分布 / 好评率）。 */
export function spuCommentSummary(spuId: number | string): Promise<CommentSummary> {
  return api.get(`/mall/spus/${spuId}/comment-summary`) as any
}

/** 商品评价分页：filter 为 all / image / positive(>=4 星) / negative(<=2 星)，非法值后端回落 all。 */
export function spuComments(
  spuId: number | string,
  pageNo = 1,
  pageSize = 10,
  filter: string = 'all',
): Promise<{ total: number; records: SpuComment[] }> {
  return api.get(`/mall/spus/${spuId}/comments`, {
    params: { pageNo, pageSize, filter },
  }) as any
}

/** 某订单各明细的评价状态（是否已评、评分）。 */
export function orderCommentState(
  orderId: number | string,
): Promise<Array<{ orderItemId: number; spuId: number; skuName: string; commented: boolean }>> {
  return api.get(`/comments/order/${orderId}`) as any
}

/** 提交评价。 */
export interface CommentCreateResult {
  id: number
  /** 本次评价发放的积分（游客 / 规则停用 / 规则为 0 时是 0） */
  rewardPoints: number
}

export function submitComment(payload: {
  orderItemId: number
  score: number
  content?: string
  images?: string[]
  anonymous?: boolean
}): Promise<CommentCreateResult> {
  return api.post('/comments', payload) as any
}

/** 评价奖励规则（M33，公开接口）：只用来展示提示，不影响提交参数。 */
export interface CommentRewardView {
  enabled: boolean
  basePoints: number
  imagePoints: number
  maxPoints: number
  text: string
}

export function commentReward(): Promise<CommentRewardView> {
  return api.get('/mall/comment-reward') as any
}

/** 上传评价图，返回可访问 URL（走与商品图相同的对象存储）。 */
export async function uploadCommentImage(file: File): Promise<string> {
  const form = new FormData()
  form.append('file', file)
  form.append('subDir', 'comment')
  const data: any = await api.post('/files/upload', form)
  return data.url as string
}

/* ---------------- 每日签到（M34） ---------------- */

/** 签到规则（公开）：只用来展示提示，停用时各项为 0、text 为空串。 */
export interface SignInRuleView {
  enabled: boolean
  basePoints: number
  cycleDays: number
  cycleBonus: number
  maxDailyPoints: number
  text: string
}

/** 签到面板（会员）。 */
export interface SignInBoard {
  rule: SignInRuleView
  today: string
  todaySigned: boolean
  continuousDays: number
  totalDays: number
  todayPoints: number
  nextPoints: number
  nextBonusDays: number
  monthSignedCount: number
  monthDates: string[]
}

/** 签到结果。 */
export interface SignInResult {
  points: number
  basePoints: number
  bonusPoints: number
  continuousDays: number
  todaySigned: boolean
  nextBonusDays: number
  totalDays: number
}

export function signInRule(): Promise<SignInRuleView> {
  return api.get('/mall/sign-in/rule') as any
}

export function signInBoard(): Promise<SignInBoard> {
  return api.get('/member/sign-in') as any
}

export function doSignIn(): Promise<SignInResult> {
  return api.post('/member/sign-in') as any
}

/* ---------------- 优惠券（M22） ---------------- */

/** 领券中心：启用且未到期的券；会员登录后带 claimed（是否已领）。 */
export function mallCoupons(): Promise<any[]> {
  return api.get('/mall/coupons') as any
}

/** 领取优惠券，返回用户券（含 userCouponId、expireAt）。 */
export function claimCoupon(couponId: number | string): Promise<any> {
  return postIdempotent(`/coupons/${couponId}/claim`, undefined, idemScope.claim(couponId))
}

/** 我的优惠券；status 0 未使用 / 1 已使用 / 2 已过期，留空返回全部。 */
export function myCoupons(status?: number): Promise<any[]> {
  return api.get('/coupons/mine', { params: { status } }) as any
}

/** 结算可用券：带 usable / reason / discount。 */
export function usableCoupons(amount: number): Promise<any[]> {
  return api.get('/coupons/usable', { params: { amount } }) as any
}

/** 积分兑券列表（公开）：带 owned（是否已持有）与 soldOut（券是否领完）。 */
export function pointExchanges(): Promise<any[]> {
  return api.get('/mall/point-exchanges') as any
}

/** 用积分兑换优惠券；失败文案由后端给出（积分不足 / 已领取 / 已领完）。 */
export function exchangeCoupon(id: number | string): Promise<any> {
  return api.post(`/point-exchanges/${id}/exchange`) as any
}

/* ---------------- 收藏与浏览足迹（M24） ---------------- */

/** 收藏状态：返回 { spuId, favorited, favoriteCount }，仅会员可调。 */
export function favoriteStatus(spuId: number | string): Promise<any> {
  return api.get('/favorites/status', { params: { spuId } }) as any
}

/** 加入收藏（幂等）。 */
export function addFavorite(spuId: number | string): Promise<any> {
  return api.post(`/favorites/${spuId}`) as any
}

/** 取消收藏。 */
export function removeFavorite(spuId: number | string): Promise<any> {
  return api.delete(`/favorites/${spuId}`) as any
}

/** 我的收藏分页；每项带 price（最低 SKU 价）与 onSale。 */
export function myFavorites(pageNo = 1, pageSize = 20): Promise<any> {
  return api.get('/favorites', { params: { pageNo, pageSize } }) as any
}

/** 记录一次浏览；下架商品返回 recorded=false，不抛错。 */
export function recordFootprint(spuId: number | string): Promise<any> {
  return api.post(`/footprints/${spuId}`) as any
}

/** 我的足迹分页；按最近浏览时间倒序。 */
export function myFootprints(pageNo = 1, pageSize = 20): Promise<any> {
  return api.get('/footprints', { params: { pageNo, pageSize } }) as any
}

/** 清空足迹，返回 { cleared }。 */
export function clearFootprints(): Promise<any> {
  return api.delete('/footprints') as any
}

/* ---------------- 物流轨迹 ---------------- */

export interface OrderTraceNode {
  nodeTime: string
  statusCode: string
  description: string
  location?: string | null
}

export interface OrderPackageTrace {
  packageId?: number | null
  packageNo?: string | null
  seq: number
  company: string
  trackingNo: string
  shipTime?: string | null
  itemCount?: number | null
  legacy?: boolean
  signed?: boolean
  syncedAt?: string | null
  statusCode?: string | null
  statusText?: string | null
  nodes: OrderTraceNode[]
}

export interface OrderTraces {
  orderId: number
  orderNo: string
  packages: OrderPackageTrace[]
  added?: number
}

/** 订单物流轨迹：按包裹返回节点（最新在前），服务端读时懒同步。 */
export function orderTraces(orderId: number | string): Promise<OrderTraces> {
  return api.get(`/orders/${orderId}/traces`) as any
}

/* ---------------- 退货物流轨迹（M38） ---------------- */

export interface RefundReturnTrace {
  refundId: number
  refundNo: string
  refundType: number
  company?: string | null
  trackingNo?: string | null
  returnTime?: string | null
  receiveTime?: string | null
  received?: boolean
  trackable?: boolean
  syncedAt?: string | null
  statusCode?: string | null
  statusText?: string | null
  nodes: OrderTraceNode[]
  added?: number
}

/** 售后退货物流轨迹（买家视角，仅本人售后单），服务端读时懒同步。 */
export function refundReturnTraces(refundId: number | string): Promise<RefundReturnTrace> {
  return api.get(`/refunds/${refundId}/return-traces`) as any
}

/* ---------------- 订单开票（M78，销项发票） ---------------- */

/** 申请状态：0 待开票 / 1 已开票 / 2 已驳回 / 3 已撤销。 */
export interface OrderInvoice {
  id: number
  orderId: number
  orderNo: string
  titleType: number
  titleTypeLabel: string
  title: string
  taxNo?: string | null
  email: string
  invoiceType: number
  invoiceTypeLabel: string
  amount: number
  status: number
  statusLabel: string
  invoiceNo?: string | null
  invoiceUrl?: string | null
  issuedAt?: string | null
  issuedBy?: string | null
  rejectReason?: string | null
  rejectedAt?: string | null
  canceledAt?: string | null
  remark?: string | null
  createdAt?: string | null
  /** 订单退款合计（商品 + 运费），M81 红冲口径 */
  refundedTotal?: number | null
  /** 已红冲累计 */
  redAmount?: number | null
  /** 剩余可红冲 */
  redRemain?: number | null
  /** 票维度红冲状态：1 无需 / 2 待红冲 / 3 已红冲 */
  redStatus?: number | null
  redStatusLabel?: string | null
}

export interface OrderInvoiceApplyBody {
  titleType: number
  title: string
  taxNo?: string
  email: string
  invoiceType: number
  remark?: string
}

/** 订单当前有效申请（待开票 / 已开票），没有则 null。 */
export function orderInvoiceCurrent(orderId: number | string): Promise<OrderInvoice | null> {
  return api.get(`/orders/${orderId}/invoice`) as any
}

/** 申请开票：金额由服务端按实付净额重算，前端不传金额。 */
export function applyOrderInvoice(
  orderId: number | string,
  body: OrderInvoiceApplyBody,
): Promise<OrderInvoice> {
  return api.post(`/orders/${orderId}/invoice`, body) as any
}

/** 撤销申请：只有待开票可撤。 */
export function cancelOrderInvoice(id: number): Promise<OrderInvoice> {
  return api.post(`/order-invoices/${id}/cancel`) as any
}

/** 站内通知一条（M93）：只给注册会员发，游客不会收到。 */
export interface NoticeItem {
  id: number
  category: number
  type: string
  typeName: string
  title: string
  content: string
  bizType: string | null
  bizId: number | null
  bizNo: string | null
  read: boolean
  readAt: string | null
  createdAt: string
}

export interface NoticeUnreadCounts {
  total: number
  trade: number
  aftersale: number
  member: number
}

export interface NoticePage {
  total: number
  records: NoticeItem[]
}

/** 我的消息：`category` 省略即全部；`unreadOnly` 只看未读。 */
export function myNotices(params: {
  category?: number | null
  unreadOnly?: boolean
  page?: number
  size?: number
}): Promise<NoticePage> {
  const query: Record<string, unknown> = {
    page: params.page ?? 1,
    size: params.size ?? 20,
  }
  if (params.category) query.category = params.category
  if (params.unreadOnly) query.unreadOnly = true
  return api.get('/member/notices', { params: query }) as any
}

/** 未读数：四个数一次查完，消息页与「我的」页角标共用。 */
export function noticeUnreadCounts(): Promise<NoticeUnreadCounts> {
  return api.get('/member/notices/unread-count') as any
}

/** 标记一条已读（重复调用幂等，已读的再点也返回成功）。 */
export function readNotice(id: number): Promise<unknown> {
  return api.post(`/member/notices/${id}/read`) as any
}

/** 全部已读：返回本次实际标记的条数。 */
export function readAllNotices(): Promise<number> {
  return api.post('/member/notices/read-all') as any
}

// ---------------------------------------------------------------- 商品咨询（M94）

/** 公开「问大家」一行：只出商家已回复的，不含会员与商品标识。 */
export interface PublicConsult {
  memberName: string
  question: string
  replyContent: string
  repliedAt: string
}

/** 我的咨询一行：带回复内容与状态，用来告诉买家「还没人回 / 已经回了」。 */
export interface MineConsult {
  id: number
  consultNo: string
  spuId: number
  spuName: string
  mainImage?: string | null
  skuId?: number | null
  question: string
  status: number
  statusName: string
  replyContent?: string | null
  repliedAt?: string | null
  createdAt: string
}

/** 商品详情页的已回复咨询（免登录），按回复时间倒序。 */
export function spuConsults(
  spuId: number | string,
  pageNo = 1,
  pageSize = 5,
): Promise<{ total: number; records: PublicConsult[] }> {
  return api.get(`/mall/spus/${spuId}/consults`, { params: { pageNo, pageSize } }) as any
}

/** 我的咨询（需会员登录）：status 为空即全部。 */
export function myConsults(params: {
  status?: number | null
  pageNo?: number
  pageSize?: number
}): Promise<{ total: number; records: MineConsult[] }> {
  const query: Record<string, unknown> = {
    pageNo: params.pageNo ?? 1,
    pageSize: params.pageSize ?? 10,
  }
  if (params.status !== null && params.status !== undefined) query.status = params.status
  return api.get('/consults/mine', { params: query }) as any
}

/** 提交咨询：同一商品同时只能有一条待回复，重复提问后端会给出明确文案。 */
export function askConsult(payload: {
  spuId: number
  skuId?: number | null
  content: string
}): Promise<{ id: number; consultNo: string; status: number; statusName: string }> {
  const body: Record<string, unknown> = { spuId: payload.spuId, content: payload.content }
  if (payload.skuId) body.skuId = payload.skuId
  return api.post('/consults', body) as any
}
