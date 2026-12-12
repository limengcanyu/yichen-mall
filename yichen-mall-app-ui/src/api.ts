import axios from 'axios'
import { showToast } from 'vant'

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

/** 读取 JWT 的 exp（秒级时间戳）；解析失败返回 null（保守放行，交给后端 401 兜底）。 */
function jwtExp(token: string): number | null {
  try {
    const seg = token.split('.')[1]
    if (!seg) return null
    const b64 = seg.replace(/-/g, '+').replace(/_/g, '/')
    const payload = JSON.parse(atob(b64 + '='.repeat((4 - (b64.length % 4)) % 4)))
    return typeof payload.exp === 'number' ? payload.exp : null
  } catch {
    return null
  }
}

api.interceptors.request.use(cfg => {
  const token = activeToken()
  if (token) cfg.headers.Authorization = `Bearer ${token}`
  return cfg
})

/** 本地稳定 clientId：同一浏览器永久不变，保证游客购物车/订单不丢失。 */
function clientId(): string {
  let id = localStorage.getItem(CLIENT_KEY)
  if (!id) {
    id =
      'h5-' +
      (globalThis.crypto?.randomUUID?.() || Date.now() + '-' + Math.random().toString(36).slice(2))
    localStorage.setItem(CLIENT_KEY, id)
  }
  return id
}

let refreshing: Promise<void> | null = null

/**
 * 换取游客令牌。并发安全：多个请求同时 401 时只发起一次换发。
 */
export async function ensureGuestToken(force = false): Promise<void> {
  if (!force && activeToken()) return
  if (!refreshing) {
    refreshing = (async () => {
      try {
        const resp = await axios.post(
          '/api/mall/guest',
          { clientId: clientId() },
          { timeout: 15000 },
        )
        const data = resp.data?.data
        if (data?.token) localStorage.setItem(GUEST_KEY, data.token)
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
  })
  saveMemberSession(data)
  return data
}

export async function loginMember(phone: string, password: string): Promise<MemberAuthResult> {
  const data: any = await api.post('/member/auth/login', {
    phone,
    password,
    guestToken: localStorage.getItem(GUEST_KEY) || undefined,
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

/** 商品评价分页；withImage=true 只看有图评价。 */
export function spuComments(
  spuId: number | string,
  pageNo = 1,
  pageSize = 10,
  withImage = false,
): Promise<{ total: number; records: SpuComment[] }> {
  return api.get(`/mall/spus/${spuId}/comments`, {
    params: { pageNo, pageSize, withImage },
  }) as any
}

/** 某订单各明细的评价状态（是否已评、评分）。 */
export function orderCommentState(
  orderId: number | string,
): Promise<Array<{ orderItemId: number; spuId: number; skuName: string; commented: boolean }>> {
  return api.get(`/comments/order/${orderId}`) as any
}

/** 提交评价。 */
export function submitComment(payload: {
  orderItemId: number
  score: number
  content?: string
  images?: string[]
  anonymous?: boolean
}): Promise<number> {
  return api.post('/comments', payload) as any
}

/** 上传评价图，返回可访问 URL（走与商品图相同的对象存储）。 */
export async function uploadCommentImage(file: File): Promise<string> {
  const form = new FormData()
  form.append('file', file)
  form.append('subDir', 'comment')
  const data: any = await api.post('/files/upload', form)
  return data.url as string
}
