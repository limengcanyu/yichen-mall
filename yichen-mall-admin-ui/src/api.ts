import axios from 'axios'
import { ElMessage } from 'element-plus'
import { jwtExp } from './utils/jwt'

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

/** 工作台看板：区间天数只支持 1/7/30，其它值后端回落 7。 */
export interface DashboardOverview {
  range: { days: number; label: string; startDate: string; endDate: string }
  metrics: DashboardMetrics
  prev: DashboardMetrics
  trend: { date: string; orders: number; gmv: number }[]
  hotProducts: { spuId: number; spuName: string; quantity: number; amount: number }[]
  lowStock: { skuId: number; skuName: string; spuName: string; available: number; locked: number }[]
  todos: {
    pendingShip: number
    pendingRefund: number
    pendingReship: number
    pendingDiffPay: number
    /** 待回复评价：显示中且 reply 为空 */
    pendingReplyComments: number
    lowStockCount: number
  }
  orderTotal: number
  statusCounts: Record<string, number>
  salesAmount: number
}

export interface DashboardMetrics {
  gmv: number
  netGmv: number
  orders: number
  paidOrders: number
  aov: number
  payRate: number
  refundAmount: number
  refundRate: number
  newMembers: number
  favorites: number
  viewUsers: number
  compare: {
    gmv: number | null
    netGmv: number | null
    paidOrders: number | null
    aov: number | null
  }
}

/** 店铺级评价汇总：均分 / 好评率 / 星级分布只算显示中，总数与近 7 天含已隐藏。 */
export interface CommentShopSummary {
  total: number
  visible: number
  hidden: number
  replied: number
  pendingReply: number
  withImage: number
  avgScore: number
  positiveRate: number
  dist: Record<string, number>
  last7Days: number
}

/** 拉店铺级评价汇总。 */
export function adminCommentSummary(): Promise<CommentShopSummary> {
  return api.get('/admin/comments/summary') as any
}

/** 拉看板概览。 */
export function adminDashboard(days: number): Promise<DashboardOverview> {
  return api.get('/admin/dashboard', { params: { days } }) as any
}

/** 订单物流轨迹（管理端视角，读时懒同步）。 */
export function adminOrderTraces(orderId: number | string): Promise<any> {
  return api.get(`/admin/orders/${orderId}/traces`) as any
}

/** 强制同步订单全部包裹的轨迹，返回 added（本次新增节点数）。 */
export function adminSyncOrderTraces(orderId: number | string): Promise<any> {
  return api.post(`/admin/orders/${orderId}/traces/sync`) as any
}

/** 售后退货物流轨迹（管理端视角，读时懒同步）。 */
export function adminReturnTraces(refundId: number | string): Promise<any> {
  return api.get(`/admin/refunds/${refundId}/return-traces`) as any
}

/** 强制同步售后退货轨迹，返回 added（本次新增节点数）。 */
export function adminSyncReturnTraces(refundId: number | string): Promise<any> {
  return api.post(`/admin/refunds/${refundId}/return-traces/sync`) as any
}

export function logout() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}
