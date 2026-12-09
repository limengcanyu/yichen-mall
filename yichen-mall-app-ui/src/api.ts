import axios from 'axios'
import { showToast } from 'vant'

const TOKEN_KEY = 'yichen_mall_token'
const CLIENT_KEY = 'yichen_mall_client_id'
const USER_KEY = 'yichen_mall_user'

export const api = axios.create({ baseURL: '/api', timeout: 15000 })

api.interceptors.request.use(cfg => {
  const token = localStorage.getItem(TOKEN_KEY)
  if (token) cfg.headers.Authorization = `Bearer ${token}`
  return cfg
})

/** 本地稳定 clientId：同一浏览器永久不变，保证游客购物车/订单不丢失。 */
function clientId(): string {
  let id = localStorage.getItem(CLIENT_KEY)
  if (!id) {
    id = 'h5-' + (globalThis.crypto?.randomUUID?.() || Date.now() + '-' + Math.random().toString(36).slice(2))
    localStorage.setItem(CLIENT_KEY, id)
  }
  return id
}

let refreshing: Promise<void> | null = null

/**
 * 换取游客令牌。并发安全：多个请求同时 401 时只发起一次换发。
 */
export async function ensureGuestToken(force = false): Promise<void> {
  if (!force && localStorage.getItem(TOKEN_KEY)) return
  if (!refreshing) {
    refreshing = (async () => {
      try {
        const resp = await axios.post('/api/mall/guest', { clientId: clientId() }, { timeout: 15000 })
        const data = resp.data?.data
        if (data?.token) {
          localStorage.setItem(TOKEN_KEY, data.token)
          localStorage.setItem(USER_KEY, JSON.stringify({ userId: data.userId, username: data.username }))
        }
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
    // 令牌失效：自动换发游客令牌并重试一次（游客身份是隐式的，用户无感）
    if (err.response?.status === 401 && !original._retried) {
      original._retried = true
      localStorage.removeItem(TOKEN_KEY)
      await ensureGuestToken(true)
      if (localStorage.getItem(TOKEN_KEY)) {
        return api.request(original)
      }
    }
    showToast(err.response?.data?.msg || '网络错误，请稍后重试')
    return Promise.reject(err)
  },
)

/** 应用启动引导：建立游客会话。 */
export async function bootstrap(): Promise<void> {
  await ensureGuestToken()
}

export function isLoggedIn(): boolean {
  return !!localStorage.getItem(TOKEN_KEY)
}

export function currentUser(): { userId: number; username: string } {
  try {
    return JSON.parse(localStorage.getItem(USER_KEY) || '{}')
  } catch {
    return {} as any
  }
}

/** 重置游客身份：清除身份标识后换发一个全新的游客账号。 */
export async function logout(): Promise<void> {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
  localStorage.removeItem(CLIENT_KEY)
  await ensureGuestToken(true)
}
