import axios from 'axios'
import { ElMessage } from 'element-plus'

/** 统一 API 客户端：自动携带 token、解包 R<T> 结构、401 跳登录 */
export const api = axios.create({ baseURL: '/api', timeout: 10000 })

api.interceptors.request.use(cfg => {
  const token = localStorage.getItem('yichen_token')
  if (token) {
    cfg.headers.Authorization = `Bearer ${token}`
  }
  return cfg
})

api.interceptors.response.use(
  resp => {
    const r = resp.data
    if (r.code !== 0) {
      ElMessage.error(r.msg || '请求失败')
      return Promise.reject(r)
    }
    return r.data
  },
  err => {
    const r = err.response?.data
    if (err.response?.status === 401) {
      localStorage.removeItem('yichen_token')
      localStorage.removeItem('yichen_user')
      if (!location.hash.startsWith('#/login')) {
        location.hash = '#/login'
      }
    }
    ElMessage.error(r?.msg || '网络错误')
    return Promise.reject(err)
  },
)

export const TOKEN_KEY = 'yichen_token'
export const USER_KEY = 'yichen_user'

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

export function saveLogin(token: string, username: string) {
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USER_KEY, username)
}

export function currentUsername(): string {
  return localStorage.getItem(USER_KEY) || ''
}

export function isLoggedIn(): boolean {
  const token = localStorage.getItem(TOKEN_KEY)
  if (!token) return false
  const exp = jwtExp(token)
  if (exp !== null && exp * 1000 <= Date.now()) {
    logout() // 过期令牌：立即清理，避免路由守卫短暂放行
    return false
  }
  return true
}

export function logout() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}
