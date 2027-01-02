import axios from 'axios'
import { ElMessage } from 'element-plus'
import { fileNameFromDisposition } from './utils/csvExport'
import { isJsonBlob, readBlobError } from './utils/exportCenter'
import { jwtExp } from './utils/jwt'
import { PERM_KEY } from './utils/rbac'
import type { BootstrapResult, TenantItem } from './utils/tenant'

export const TOKEN_KEY = 'yichen_token'
export const USER_KEY = 'yichen_user'
export const TENANT_KEY = 'yichen_tenant'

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
      localStorage.removeItem(TOKEN_KEY)
      localStorage.removeItem(USER_KEY)
      localStorage.removeItem(TENANT_KEY)
      if (!location.hash.startsWith('#/login')) {
        location.hash = '#/login'
      }
    }
    ElMessage.error(r?.msg || '网络错误')
    return Promise.reject(err)
  },
)

/** 登录响应里的店铺身份：登录页据此保存店名，顶栏与菜单可见性都读它。 */
export interface TenantIdentity {
  id: number
  code: string
  name: string
}

export function saveLogin(token: string, username: string, tenant?: TenantIdentity | null) {
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USER_KEY, username)
  if (tenant) {
    localStorage.setItem(TENANT_KEY, JSON.stringify(tenant))
  } else {
    localStorage.removeItem(TENANT_KEY)
  }
}

export function currentUsername(): string {
  return localStorage.getItem(USER_KEY) || ''
}

/** 当前登录的店铺；老令牌（M39 之前签发、没有店铺信息）返回 null。 */
export function currentTenant(): TenantIdentity | null {
  const raw = localStorage.getItem(TENANT_KEY)
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw)
    return typeof parsed?.id === 'number' ? (parsed as TenantIdentity) : null
  } catch {
    return null
  }
}

/** 只有平台自营（店铺 id = 0）能管店铺；老令牌按平台自营处理，避免升级后菜单消失。 */
export function isPlatformAdmin(): boolean {
  const tenant = currentTenant()
  return tenant === null || tenant.id === 0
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

/** 跨店运营看板（仅平台超管）：全平台汇总 + 每店一行，按 GMV 降序。 */
export interface ShopDashboardView {
  range: { days: number; label: string; startDate: string; endDate: string }
  total: {
    gmv: number
    netGmv: number
    refundAmount: number
    refundRate: number
    orders: number
    paidOrders: number
    aov: number
    newMembers: number
    memberTotal: number
    onSaleSpus: number
    todos: ShopDashboardTodos
  }
  shops: {
    id: number
    code: string
    name: string
    platform: boolean
    status: number
    expired: boolean
    /** 到期时间，空为长期 */
    expireAt?: string | null
    /** 距到期剩余天数：长期为 null，已到期为 0 */
    expireDaysLeft?: number | null
    /** 是否即将到期（未过期且不超过提醒阈值） */
    expiringSoon?: boolean
    initialized: boolean
    gmv: number
    netGmv: number
    refundAmount: number
    refundRate: number
    orders: number
    paidOrders: number
    aov: number
    newMembers: number
    memberTotal: number
    onSaleSpus: number
    todos: ShopDashboardTodos
  }[]
}

export interface ShopDashboardTodos {
  waitShip: number
  refundPending: number
  waitReship: number
  waitDiffPay: number
  /** 即将到期的店铺数（汇总行有效，单店恒为 0） */
  expiringShops: number
}

/** 拉跨店看板；子店管理员调用会拿到 403 业务码。 */
export function adminShopDashboard(days: number): Promise<ShopDashboardView> {
  return api.get('/admin/dashboard/shops', { params: { days } }) as any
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

/** 待买家退货超时关闭的一行（M86）：dryRun 预览不带 result，执行后带 SUCCESS/SKIPPED/FAILED。 */
export interface RefundTimeoutItem {
  id: number
  refundNo: string
  orderNo: string
  type: number
  typeLabel: string
  status: number
  statusLabel: string
  quantityTotal: number
  amount: number
  /** 进入「待买家退货」的时刻（审核时间，兜底更新时间） */
  anchor: string
  /** 到期日（当天仍可操作） */
  deadline: string
  /** 滞期天数：>=1 表示可以关闭 */
  overdueDays: number
  reason: string
  result?: 'SUCCESS' | 'SKIPPED' | 'FAILED'
}

/** 超时关闭结果：dryRun=true 时 closed 恒 0、items 不带 result。 */
export interface RefundTimeoutResult {
  dryRun: boolean
  timeoutDays: number
  scanned: number
  closeable: number
  closed: number
  items: RefundTimeoutItem[]
}

/** 超时关闭待买家退货：默认 dryRun=true 只预览，dryRun=false 才真正关闭（M86）。 */
export function adminRefundAutoClose(dryRun: boolean): Promise<RefundTimeoutResult> {
  return api.post('/admin/refunds/auto-close', null, {
    params: { dryRun },
  }) as any
}

/** 店铺查询条件：keyword 同时匹配编码与名称，status 1 启用 / 0 停用，expiring 只看临期。 */
export interface TenantQuery {
  keyword?: string
  status?: number
  /** true 时只返回「未过期且剩余天数不超过提醒阈值」的店铺 */
  expiring?: boolean
}

export interface TenantCreateBody {
  code: string
  name: string
  contact?: string
  phone?: string
  expireAt?: string | null
  remark?: string
  adminUsername?: string
  adminPassword?: string
}

export interface TenantUpdateBody {
  name: string
  contact?: string
  phone?: string
  expireAt?: string | null
  remark?: string
}

/** 店铺列表（仅平台超管，平台自营固定第一行）。 */
export function adminTenants(params: TenantQuery = {}): Promise<TenantItem[]> {
  return api.get('/admin/tenants', { params }) as any
}

/** 新建店铺：同时按 adminUsername/adminPassword 开店长账号，主数据需再调初始化。 */
export function adminCreateTenant(body: TenantCreateBody): Promise<TenantItem> {
  return api.post('/admin/tenants', body) as any
}

/** 编辑店铺资料：编码不可改，只改名称/联系人/电话/到期/备注。 */
export function adminUpdateTenant(
  id: number | string,
  body: TenantUpdateBody,
): Promise<TenantItem> {
  return api.put(`/admin/tenants/${id}`, body) as any
}

/** 启用（1）/ 停用（0）；平台自营不可停用。 */
export function adminTenantStatus(id: number | string, status: number): Promise<TenantItem> {
  return api.put(`/admin/tenants/${id}/status`, { status }) as any
}

export interface TenantRenewBody {
  /** 续期天数，1~3650；起算取「原到期时间」与「现在」较晚者 */
  days: number
  /** true 时同时启用店铺（默认只延长到期时间） */
  enable?: boolean
}

/** 续期：返回更新后的店铺（含新的 expireAt / expireDaysLeft / status）。 */
export function adminRenewTenant(id: number | string, body: TenantRenewBody): Promise<TenantItem> {
  return api.post(`/admin/tenants/${id}/renew`, body) as any
}

/** 幂等初始化店铺主数据，返回本次新建数量与已跳过类别。 */
export function adminBootstrapTenant(id: number | string): Promise<BootstrapResult> {
  return api.post(`/admin/tenants/${id}/bootstrap`) as any
}

export interface SettlementItem {
  id: number
  settleNo: string
  periodStart: string
  periodEnd: string
  orderCount: number
  gmv: number
  refundCount: number
  refundAmount: number
  netGmv: number
  commissionRate: number
  commissionAmount: number
  settleAmount: number
  status: number
  statusLabel: string
  settledBy?: string | null
  settledAt?: string | null
  remark?: string | null
  /** true 表示区间含今天或未来，金额只是当下快照 */
  partial: boolean
  createdAt?: string | null
}

export interface SettlementPage {
  total: number
  records: SettlementItem[]
}

export interface SettlementQuery {
  status?: number
  /** 开始日期不早于（periodStart 过滤） */
  from?: string
  /** 开始日期不晚于（periodStart 过滤） */
  to?: string
  pageNo?: number
  pageSize?: number
}

export interface SettlementCreateBody {
  periodStart: string
  periodEnd: string
  remark?: string
}

/** 结算单列表：按状态与开始日期筛选，最近的区间在前。 */
export function adminSettlements(params: SettlementQuery = {}): Promise<SettlementPage> {
  return api.get('/admin/settlements', { params }) as any
}

/** 生成结算单：区间左闭右开，金额落快照，生成后只能确认或作废。 */
export function adminCreateSettlement(body: SettlementCreateBody): Promise<SettlementItem> {
  return api.post('/admin/settlements', body) as any
}

export function adminSettlement(id: number | string): Promise<SettlementItem> {
  return api.get(`/admin/settlements/${id}`) as any
}

/** 确认：0 → 1，记录确认人与时间。 */
export function adminConfirmSettlement(id: number | string): Promise<SettlementItem> {
  return api.put(`/admin/settlements/${id}/confirm`) as any
}

/** 作废：0 → 2，可带原因（覆盖备注），作废后同区间可重新生成。 */
export function adminVoidSettlement(id: number | string, remark?: string): Promise<SettlementItem> {
  return api.put(`/admin/settlements/${id}/void`, null, {
    params: remark ? { remark } : {},
  }) as any
}

/** 导出文件：blob 与后端给的文件名（后端没给时为 null，由调用方兜底）。 */
export interface CsvFileResult {
  blob: Blob
  fileName: string | null
}

/**
 * 下载 CSV 导出文件（M52）。
 *
 * <p>必须走裸 axios：`api` 实例会把响应按 `R<T>` 解包，二进制会被当业务错误。
 * 业务失败（超 5000 行、起止日期倒挂）是 HTTP 200 + JSON，靠 Content-Type 识别后抛出 msg，
 * 否则会把一段 JSON 存成 .csv。
 */
async function downloadCsvExport(
  path: string,
  params: Record<string, string>,
): Promise<CsvFileResult> {
  const token = localStorage.getItem(TOKEN_KEY) || ''
  const resp = await axios.get(path, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    params,
    responseType: 'blob',
  })
  const blob = resp.data as Blob
  if (isJsonBlob(blob)) {
    throw new Error(await readBlobError(blob))
  }
  return { blob, fileName: fileNameFromDisposition(resp.headers['content-disposition']) }
}

/** 导出订单流水（一行一单，不含明细行）。 */
export function exportOrdersCsv(params: Record<string, string>): Promise<CsvFileResult> {
  return downloadCsvExport('/api/admin/orders/export', params)
}

/** 导出结算单（一行一单）。 */
export function exportSettlementsCsv(params: Record<string, string>): Promise<CsvFileResult> {
  return downloadCsvExport('/api/admin/settlements/export', params)
}

/**
 * 按报表路径导出 CSV（M53 起三张报表共用这一个入口）。
 * 路径来自 `EXPORT_REPORTS[].path`，新增报表只需加元信息，不必再加包装函数。
 */
export function exportReportCsv(
  path: string,
  params: Record<string, string>,
): Promise<CsvFileResult> {
  return downloadCsvExport(path, params)
}

// ---------- M54 支付对账 ----------

/** 对账批次（含后端算好的中文标签，前端不再自己映射）。 */
export interface ReconBatchItem {
  id: number
  reconNo: string
  channel: string
  reconDate: string
  source: number
  sourceLabel: string
  localCount: number
  localAmount: number
  channelCount: number
  channelAmount: number
  matchedCount: number
  diffCount: number
  diffAmount: number
  status: number
  statusLabel: string
  operatedBy?: string | null
  operatedAt?: string | null
  voidedBy?: string | null
  voidedAt?: string | null
  remark?: string | null
  createdAt?: string | null
}

/** 对账差异：diffAmount 带符号（渠道 - 库内）。 */
export interface ReconDiffItem {
  id: number
  batchId: number
  diffType: number
  diffTypeLabel: string
  payNo?: string | null
  orderNo?: string | null
  channelTradeNo?: string | null
  localAmount: number
  channelAmount: number
  diffAmount: number
  status: number
  statusLabel: string
  handledBy?: string | null
  handledAt?: string | null
  remark?: string | null
}

export interface ReconTypeCount {
  diffType: number
  diffTypeLabel: string
  total: number
  pending: number
}

export interface ReconBatchDetail {
  batch: ReconBatchItem
  byType: ReconTypeCount[]
  pendingCount: number
  totalCount: number
}

export interface ReconBatchPage {
  total: number
  records: ReconBatchItem[]
}

export interface ReconDiffPage {
  total: number
  records: ReconDiffItem[]
}

export interface ReconBatchQuery {
  channel?: string
  /** 0 待处理 1 已平账 2 已处理完 9 已作废 */
  status?: number
  from?: string
  to?: string
  pageNo?: number
  pageSize?: number
}

export interface ReconDiffQuery {
  diffType?: number
  status?: number
  pageNo?: number
  pageSize?: number
}

export interface ReconRunBody {
  channel: string
  reconDate: string
  /** 仅模拟渠道生效：channelOnly,localOnly,amountMismatch */
  inject?: string
  remark?: string
}

/** 对账批次列表：按渠道、状态与账期筛选，账期倒序。 */
export function adminReconBatches(params: ReconBatchQuery = {}): Promise<ReconBatchPage> {
  return api.get('/admin/recon/batches', { params }) as any
}

/** 执行对账：拉渠道账单与库内成功支付单逐笔比对，落批次与差异（只读库内）。 */
export function adminReconRun(body: ReconRunBody): Promise<ReconBatchDetail> {
  return api.post('/admin/recon/batches', body) as any
}

/** 导入渠道对账单 CSV 并立即对账（表头 outTradeNo,channelTradeNo,amount,paidAt）。 */
export function adminReconImport(params: {
  channel: string
  reconDate: string
  remark?: string
  file: File
}): Promise<ReconBatchDetail> {
  const form = new FormData()
  form.append('file', params.file)
  return api.post('/admin/recon/batches/import', form, {
    params: {
      channel: params.channel,
      reconDate: params.reconDate,
      ...(params.remark ? { remark: params.remark } : {}),
    },
    timeout: 60000,
  }) as any
}

export function adminReconBatch(id: number | string): Promise<ReconBatchDetail> {
  return api.get(`/admin/recon/batches/${id}`) as any
}

export function adminReconDiffs(
  id: number | string,
  params: ReconDiffQuery = {},
): Promise<ReconDiffPage> {
  return api.get(`/admin/recon/batches/${id}/diffs`, { params }) as any
}

/** 处理差异：action 1 已处理 / 2 忽略；只标记，不动金额与支付单。 */
export function adminReconHandle(
  id: number | string,
  body: { action: 1 | 2; remark?: string },
): Promise<ReconDiffItem> {
  return api.post(`/admin/recon/diffs/${id}/handle`, body) as any
}

/** 作废批次：0/1/2 → 9，作废后同渠道同账期可重对。 */
export function adminReconVoid(id: number | string, remark?: string): Promise<ReconBatchItem> {
  return api.post(`/admin/recon/batches/${id}/void`, remark ? { remark } : null) as any
}

/** 导出该批次差异 CSV（11 列，走裸 axios 二进制通道）。 */
export function exportReconDiffsCsv(id: number | string): Promise<CsvFileResult> {
  return downloadCsvExport(`/api/admin/recon/batches/${id}/export`, {})
}

// ---------- M55 库存预警与补货建议 ----------

/** 补货参数一行：规则 + SKU 信息 + 可售 + 近 30 天日均。 */
export interface ReplenishRuleItem {
  id: number
  skuId: number
  skuNo?: string | null
  skuName?: string | null
  spuName?: string | null
  availableStock?: number | null
  dailySales?: number | null
  safetyStock: number
  coverDays: number
  minOrderQty: number
  /** 1 启用 0 停用 */
  enabled: number
  /** 到货是否需质检（M58）：1 需检 0 免检 */
  inspectRequired?: number | null
  remark?: string | null
  updatedAt?: string | null
}

export interface ReplenishRulePage {
  total: number
  records: ReplenishRuleItem[]
}

/** 供应商主数据一行（M57）。 */
export interface SupplierRow {
  id: number
  /** 编码：手填或 SUP{id:04d} 自动生成，创建后不可改 */
  code: string | null
  name: string
  contact?: string | null
  phone?: string | null
  address?: string | null
  /** 1 启用 0 停用 */
  status: number
  remark?: string | null
  /** 账期天数（M71）：到货后多少天应付到期，0 = 现结 */
  paymentDays: number
  /** 见票付款（M79）：开启后付款登记只能冲销已开票（不含税）的金额 */
  payRequiresInvoice?: boolean
  /** 该供应商关联的 SKU 数 */
  skuCount: number
  updatedAt?: string | null
}

export interface SupplierPage {
  total: number
  records: SupplierRow[]
}

export interface SupplierPayload {
  code?: string | null
  name: string
  contact?: string | null
  phone?: string | null
  address?: string | null
  /** 账期天数（M71）：0~365，0 = 现结；不传按 30 天 */
  paymentDays?: number | null
  /** 见票付款（M79）：不传按关闭 */
  payRequiresInvoice?: boolean | null
  remark?: string | null
}

/** 预览一行（不落库）。 */
export interface ReplenishPreviewRow {
  skuId: number
  skuNo?: string | null
  skuName?: string | null
  spuName?: string | null
  availableStock: number
  dailySales: number
  coverDays: number
  safetyStock: number
  minOrderQty: number
  /** 0 表示不缺货 */
  suggestQty: number
  hasRule: boolean
  /** 主供应商（M57）：空表示未指定 */
  supplierId?: number | null
  supplierName?: string | null
  /** 供应商已停用（只提示，不阻断生成） */
  supplierInactive?: boolean
  /** 该 SKU 到货是否需质检（M58）：1 需检 0 免检 */
  inspectRequired?: number | null
  /** 采购成本价（M61，空 = 未维护） */
  costPrice?: number | null
  /** 建议金额 = 建议量 × 成本价；缺价时为 null（不是 0） */
  amount?: number | null
}

export interface ReplenishPreview {
  suggestCount: number
  suggestQty: number
  noRuleLowCount: number
  salesDays: number
  /** 建议采购金额合计（全部行都有成本价时才非空） */
  totalAmount?: number | null
  /** 未维护成本价的行数（金额算不全的原因） */
  missingCostCount?: number
  rows: ReplenishPreviewRow[]
}

/** 补货单一行。 */
export interface ReplenishOrderItem {
  id: number
  replenishNo: string
  itemCount: number
  totalQty: number
  /** 0 待下单 1 已下单 2 已取消 3 部分到货 4 已到货 */
  status: number
  statusLabel: string
  /** 供应商（M57）：生成时快照 */
  supplierId?: number | null
  supplierName?: string | null
  /** 累计已到件数（M56，含拒收） */
  arrivedQty: number
  /** 累计入库件数（M58，= 合格 + 让步） */
  receivedQty?: number | null
  /** 累计拒收件数（M58，不入库） */
  rejectedQty?: number | null
  /** 剩余未到件数 = totalQty - arrivedQty */
  remainQty: number
  /** 首次全部到齐时间，部分到货时为 null */
  receivedAt?: string | null
  /** M69 承诺到货日（yyyy-MM-dd；空=未约定交期，不进准时率分母） */
  expectedDate?: string | null
  salesDays: number
  createdBy?: string | null
  createdAt?: string | null
  orderedBy?: string | null
  orderedAt?: string | null
  remark?: string | null
  /** 建议采购金额快照（M61，有明细缺价时为 null） */
  totalAmount?: number | null
  /** 缺成本价的明细行数（按明细现算） */
  missingCostCount?: number
}

export interface ReplenishOrderLine {
  /** 明细行 ID（登记到货要用） */
  id: number
  skuId: number
  skuNo?: string | null
  skuName?: string | null
  spuName?: string | null
  availableStock?: number | null
  dailySales?: number | null
  coverDays?: number | null
  safetyStock?: number | null
  minOrderQty?: number | null
  suggestQty?: number | null
  /** 该行累计已到件数（含拒收） */
  arrivedQty: number
  /** 该行累计入库件数（M58） */
  receivedQty?: number | null
  /** 该行累计拒收件数（M58） */
  rejectedQty?: number | null
  /** 该行剩余可到件数 */
  remainQty: number
  /** 该 SKU 到货是否需质检（M58）：1 需检 0 免检 */
  inspectRequired?: number | null
  /** 生成时快照的采购成本价（M61） */
  costPrice?: number | null
  /** 建议金额 = 建议量 × 快照成本价 */
  amount?: number | null
}

export interface ReplenishOrderPage {
  total: number
  records: ReplenishOrderItem[]
}

/** 到货单里的一行明细（M58 起带检验三数与结论）。 */
export interface ReplenishReceiptLine {
  orderItemId: number
  skuId: number
  skuNo?: string | null
  skuName?: string | null
  /** 本次到货件数（实到，含拒收） */
  arrivedQty: number
  /** 本次合格件数 */
  qualifiedQty?: number | null
  /** 本次让步接收件数 */
  concededQty?: number | null
  /** 本次拒收件数（不入库） */
  rejectedQty?: number | null
  /** 检验结论：1 全合格 2 含让步 3 部分拒收 4 全拒收 */
  conclusion?: number | null
  conclusionLabel?: string | null
  /** 该行已退供应商件数（M59） */
  returnedQty?: number | null
  /** 剩余可退件数 = 拒收 − 已退（M59） */
  returnableQty?: number | null
  /** 采购成本价快照（M61） */
  unitPrice?: number | null
  /** 本次入库金额 = (合格 + 让步) × 单价 */
  receivedAmount?: number | null
  /** 本次拒收金额（损失参考，不入应付） */
  rejectedAmount?: number | null
}

/** 到货单（一次登记一张，按 id 倒序）。 */
export interface ReplenishReceipt {
  id: number
  receiptNo: string
  orderId: number
  replenishNo: string
  arrivedQty: number
  remark?: string | null
  createdBy?: string | null
  createdAt?: string | null
  /** 本次入库金额合计（全部行有价时才非空） */
  receivedAmount?: number | null
  items: ReplenishReceiptLine[]
}

export interface ReplenishOrderDetail {
  order: ReplenishOrderItem
  items: ReplenishOrderLine[]
  /** 最近 20 条到货记录，倒序（M56） */
  receipts: ReplenishReceipt[]
}

/** 登记到货的结果：本次到货单 + 登记后的单头与明细。 */
export interface ReplenishReceiveResult {
  receiptId: number
  receiptNo: string
  /** 本次到货件数（实到，含拒收） */
  arrivedQty: number
  /** 本次入库件数（M58，= 合格 + 让步） */
  receivedQty?: number | null
  /** 本次拒收件数（M58，不入库） */
  rejectedQty?: number | null
  /** 本次入库金额合计（M61，全部行有价时才非空） */
  receivedAmount?: number | null
  order: ReplenishOrderItem
  items: ReplenishOrderLine[]
}

export interface ReplenishSkipped {
  skuId: number
  skuNo?: string | null
  reason: string
}

/** 拆单后的一张补货单（M57）。 */
export interface ReplenishCreatedOrder {
  orderId: number
  replenishNo: string
  supplierId?: number | null
  supplierName?: string | null
  itemCount: number
  totalQty: number
}

export interface ReplenishCreateResult {
  /** 只生成一张单时有值；拆成多张时为 null，看 orders[] */
  orderId: number | null
  replenishNo: string | null
  /** 明细总行数（M55 语义不变） */
  created: number
  totalQty: number
  /** 生成的补货单张数（M57） */
  orderCount?: number | null
  /** 拆单提示，只有一张单时为 null */
  splitHint?: string | null
  orders?: ReplenishCreatedOrder[]
  skipped: ReplenishSkipped[]
}

/** 供应商列表：keyword 命中编码/名称/联系人，每行带 skuCount。 */
export function adminSuppliers(
  params: {
    keyword?: string
    status?: number
    pageNo?: number
    pageSize?: number
  } = {},
): Promise<SupplierPage> {
  return api.get('/admin/suppliers', { params }) as any
}

/** 新建供应商：code 留空则按 id 生成 SUP0001。 */
export function adminSupplierCreate(body: SupplierPayload): Promise<SupplierRow> {
  return api.post('/admin/suppliers', body) as any
}

/** 编辑供应商：编码不可改；名称仍要求同店唯一。 */
export function adminSupplierUpdate(
  id: number | string,
  body: SupplierPayload,
): Promise<SupplierRow> {
  return api.put(`/admin/suppliers/${id}`, body) as any
}

/** 启停供应商：停用只标记，不解除 SKU 关联、不阻断补货。 */
export function adminSupplierStatus(id: number | string, enabled: number): Promise<void> {
  return api.put(`/admin/suppliers/${id}/status`, { enabled }) as any
}

/** 补货参数列表（keyword 命中 SKU 编码/名称与商品名）。 */
export function adminReplenishRules(
  params: {
    keyword?: string
    pageNo?: number
    pageSize?: number
  } = {},
): Promise<ReplenishRulePage> {
  return api.get('/admin/replenish/rules', { params }) as any
}

/** 批量保存补货参数（按 skuId upsert，一次最多 50 条）。 */
export function adminReplenishSaveRules(
  items: Array<{
    skuId: number
    safetyStock?: number | null
    coverDays?: number | null
    minOrderQty?: number | null
    enabled?: number | null
    inspectRequired?: number | null
    remark?: string | null
  }>,
): Promise<number> {
  return api.post('/admin/replenish/rules', { items }) as any
}

/** 修改单条补货参数（null 字段表示不改）。 */
export function adminReplenishUpdateRule(
  id: number | string,
  body: {
    safetyStock?: number | null
    coverDays?: number | null
    minOrderQty?: number | null
    inspectRequired?: number | null
    remark?: string | null
  },
): Promise<ReplenishRuleItem> {
  return api.put(`/admin/replenish/rules/${id}`, body) as any
}

/** 启停补货参数（0/1）。 */
export function adminReplenishRuleStatus(id: number | string, enabled: number): Promise<void> {
  return api.put(`/admin/replenish/rules/${id}/status`, { enabled }) as any
}

/** 建议补货量预览：coverDays 传值覆盖各 SKU 规则值，onlyLow 只看缺货。 */
export function adminReplenishPreview(
  params: {
    salesDays?: number
    coverDays?: number
    keyword?: string
    onlyLow?: boolean
  } = {},
): Promise<ReplenishPreview> {
  return api.get('/admin/replenish/preview', { params }) as any
}

/** 生成补货单：服务端按当前规则与销量重算，只写确实缺货的行。 */
export function adminReplenishCreateOrder(body: {
  skuIds: number[]
  salesDays?: number
  /** M69 承诺到货日（yyyy-MM-dd，可选） */
  expectedDate?: string
  remark?: string
}): Promise<ReplenishCreateResult> {
  return api.post('/admin/replenish/orders', body) as any
}

export function adminReplenishOrders(
  params: {
    status?: number
    from?: string
    to?: string
    pageNo?: number
    pageSize?: number
  } = {},
): Promise<ReplenishOrderPage> {
  return api.get('/admin/replenish/orders', { params }) as any
}

export function adminReplenishOrderDetail(id: number | string): Promise<ReplenishOrderDetail> {
  return api.get(`/admin/replenish/orders/${id}`) as any
}

/**
 * 标记已下单（只 0→1）。
 *
 * <p>M69 的承诺到货日只能在这里「从空补上一次」：单上已有交期时服务端拒绝不同的新值
 * （改交期会让历史准时率变化），所以页面在已有交期时把日期框置灰。
 */
export function adminReplenishMarkOrdered(
  id: number | string,
  remark?: string,
  expectedDate?: string,
): Promise<ReplenishOrderItem> {
  const body: { remark?: string; expectedDate?: string } = {}
  if (remark) body.remark = remark
  if (expectedDate) body.expectedDate = expectedDate
  return api.put(`/admin/replenish/orders/${id}/markOrdered`, body) as any
}

/** 取消补货单（只 0→2）。 */
export function adminReplenishCancel(
  id: number | string,
  remark?: string,
): Promise<ReplenishOrderItem> {
  return api.put(`/admin/replenish/orders/${id}/cancel`, remark ? { remark } : {}) as any
}

/**
 * 登记采购到货：逐行回填并真入库，服务端校验剩余可到量。
 *
 * 需检 SKU 必须带 qualifiedQty / concededQty / rejectedQty 且三者和 = arrivedQty；
 * 免检 SKU 不得带这三个字段（带了会被服务端拒绝）。
 */
export function adminReplenishCreateReceipt(
  id: number | string,
  body: {
    items: Array<{
      orderItemId: number
      arrivedQty: number
      qualifiedQty?: number
      concededQty?: number
      rejectedQty?: number
    }>
    remark?: string
  },
): Promise<ReplenishReceiveResult> {
  return api.post(`/admin/replenish/orders/${id}/receipts`, body) as any
}

/** 补货单到货记录（倒序，最多 20 条）。 */
export function adminReplenishReceipts(id: number | string): Promise<ReplenishReceipt[]> {
  return api.get(`/admin/replenish/orders/${id}/receipts`) as any
}

/** 导出补货单明细 CSV（10 列，走裸 axios 二进制通道）。 */
export function exportReplenishCsv(id: number | string): Promise<CsvFileResult> {
  return downloadCsvExport(`/api/admin/replenish/orders/${id}/export`, {})
}

/** 采购退货单列表行（M59），也用于详情头部。 */
export interface PurchaseReturnRow {
  id: number
  returnNo: string
  /** 来源补货单 */
  orderId: number
  replenishNo: string
  supplierId?: number | null
  supplierName?: string | null
  /** 0 待退货 1 已退货 2 已取消 */
  status: number
  statusLabel: string
  totalQty: number
  itemCount: number
  reason?: string | null
  remark?: string | null
  createdBy?: string | null
  createdAt?: string | null
  finishedAt?: string | null
  finishedBy?: string | null
  canceledAt?: string | null
  canceledBy?: string | null
}

/** 退货单明细行：一条到货批次的拒收集。 */
export interface PurchaseReturnLine {
  id: number
  receiptItemId: number
  receiptNo?: string | null
  orderItemId?: number | null
  skuId?: number | null
  skuNo?: string | null
  skuName?: string | null
  /** 该到货行拒收总数快照 */
  rejectedQty: number
  /** 本次退货件数 */
  returnQty: number
}

export interface PurchaseReturnDetail {
  order: PurchaseReturnRow
  items: PurchaseReturnLine[]
}

export interface PurchaseReturnPage {
  total: number
  records: PurchaseReturnRow[]
}

/** 可退清单的一行：一张到货批次的可退额度。 */
export interface PurchaseReturnableRow {
  receiptItemId: number
  receiptId?: number | null
  receiptNo?: string | null
  receiptCreatedAt?: string | null
  orderItemId?: number | null
  skuId?: number | null
  skuNo?: string | null
  skuName?: string | null
  /** 该批拒收件数 */
  rejectedQty: number
  /** 已退件数 */
  returnedQty: number
  /** 剩余可退 = 拒收 − 已退 */
  returnableQty: number
}

/** 建单结果：建完恒为「待退货」，去「采购退货」页确认已退。 */
export interface PurchaseReturnCreated {
  id: number
  returnNo: string
  totalQty: number
  status: number
  statusLabel: string
}

/** 退货单列表：keyword 同时匹配退货单号与补货单号，to 含当天。 */
export function adminPurchaseReturns(
  params: {
    status?: number
    orderId?: number
    supplierId?: number
    keyword?: string
    from?: string
    to?: string
    pageNo?: number
    pageSize?: number
  } = {},
): Promise<PurchaseReturnPage> {
  return api.get('/admin/purchase-returns', { params }) as any
}

export function adminPurchaseReturnDetail(id: number | string): Promise<PurchaseReturnDetail> {
  return api.get(`/admin/purchase-returns/${id}`) as any
}

/** 某张补货单的可退清单：只出「拒收 − 已退 > 0」的到货行。 */
export function adminPurchaseReturnable(
  orderId: number | string,
): Promise<PurchaseReturnableRow[]> {
  return api.get('/admin/purchase-returns/returnable', { params: { orderId } }) as any
}

/**
 * 建退货单：服务端按到货批次重算额度并抢占，不写任何库存流水。
 *
 * 一件也退不了/超额度/到货行不属于该单都会被拒。
 */
export function adminPurchaseReturnCreate(body: {
  orderId: number
  reason: string
  remark?: string
  items: Array<{ receiptItemId: number; returnQty: number }>
}): Promise<PurchaseReturnCreated> {
  return api.post('/admin/purchase-returns', body) as any
}

/** 确认已退（只 0→1，重复调用幂等）。 */
export function adminPurchaseReturnConfirm(id: number | string): Promise<PurchaseReturnRow> {
  return api.post(`/admin/purchase-returns/${id}/confirm`) as any
}

/** 取消退货单（只 0→2，释放已占额度）。 */
export function adminPurchaseReturnCancel(id: number | string): Promise<PurchaseReturnRow> {
  return api.post(`/admin/purchase-returns/${id}/cancel`) as any
}
/* ---------- 供应商对账（M60） ---------- */

/** 汇总行：五个件数 + 三个计数（合计行同结构）。 */
export interface SupplierReconcileNumbers {
  arrivedQty: number
  receivedQty: number
  rejectedQty: number
  /** 已退（= returned_qty 累计，含待确认的退货单占用） */
  returnedQty: number
  /** 待退 = 拒收 − 已退（实时余额，不是期末快照） */
  pendingReturnQty: number
  receiptCount: number
  orderCount: number
  skuCount: number
  /** 入库金额（M61，只累加有价行；全区间无有价行时为 null） */
  receivedAmount?: number | null
  /** 拒收金额（损失参考，不进应付） */
  rejectedAmount?: number | null
  /** 退货金额（拒收件退给供应商，不冲减应付） */
  returnedAmount?: number | null
  /** 缺成本价的明细行数 */
  missingCostCount?: number
}

export interface SupplierReconcileRow extends SupplierReconcileNumbers {
  /** 空表示补货单未指定供应商（「未指定供应商」一等分组，恒定排最后） */
  supplierId: number | null
  supplierName: string
}

export interface SupplierReconcileSummary {
  from: string
  to: string
  totals: SupplierReconcileNumbers
  rows: SupplierReconcileRow[]
}

/** 明细行：一条到货明细。 */
export interface SupplierReconcileDetailRow extends SupplierReconcileNumbers {
  itemId: number
  receiptNo?: string | null
  receiptCreatedAt?: string | null
  replenishNo?: string | null
  supplierId?: number | null
  supplierName?: string | null
  skuId?: number | null
  skuNo?: string | null
  skuName?: string | null
  /** 采购成本价快照（M61） */
  unitPrice?: number | null
}

export interface SupplierReconcileDetailPage {
  total: number
  records: SupplierReconcileDetailRow[]
}

/**
 * 供应商对账汇总：时间锚点是**到货时间**，from/to 含首含尾（跨度 ≤366 天）。
 *
 * supplierId 传 0 只看「未指定供应商」组；keyword 匹配供应商名称（≤32 字）。
 */
export function adminSupplierReconcileSummary(params: {
  from: string
  to: string
  supplierId?: number
  keyword?: string
}): Promise<SupplierReconcileSummary> {
  return api.get('/admin/supplier-reconcile/summary', { params }) as any
}

/** 逐到货明细（分页）：skuNo 精确匹配，五数与该供应商汇总行同源。 */
export function adminSupplierReconcileDetail(params: {
  from: string
  to: string
  supplierId?: number
  keyword?: string
  skuNo?: string
  pageNo?: number
  pageSize?: number
}): Promise<SupplierReconcileDetailPage> {
  return api.get('/admin/supplier-reconcile/detail', { params }) as any
}

/** 月结 CSV（一家供应商一行，未指定行 code 留空）；走裸 axios 二进制通道。 */
export function exportSupplierReconcileCsv(params: Record<string, string>): Promise<CsvFileResult> {
  return downloadCsvExport('/api/admin/supplier-reconcile/export', params)
}
/** 盘点单一行（M62）。 */
export interface StocktakeRow {
  id: number
  stocktakeNo: string
  name: string
  scope: number
  scopeLabel: string
  scopeRef?: string | null
  status: number
  statusLabel: string
  itemCount: number
  countedCount: number
  diffCount: number
  gainQty: number
  lossQty: number
  createdBy?: string | null
  startedAt?: string | null
  submittedAt?: string | null
  finishedAt?: string | null
  canceledAt?: string | null
  remark?: string | null
}

/** 盘点明细一行：账面是快照，currentStock 是实时库存。 */
export interface StocktakeItemRow {
  id: number
  skuId: number
  skuNo: string
  skuName: string
  spuName?: string | null
  bookQty: number
  countedQty?: number | null
  diffQty?: number | null
  currentStock?: number | null
  reason?: string | null
  /** 差异原因编码（M64，可空）：字典改名后这里仍只是 code。 */
  reasonCode?: string | null
}

export interface StocktakeDetail extends StocktakeRow {
  submittedBy?: string | null
  canceledBy?: string | null
  items: StocktakeItemRow[]
}

export interface StocktakeSummary {
  counting: number
  pending: number
  finishedThisMonth: number
  monthGainQty: number
  monthLossQty: number
}

export interface StocktakeCreateResult {
  id: number
  stocktakeNo: string
  itemCount: number
  status: number
  statusLabel: string
}

export interface StocktakePage {
  total: number
  records: StocktakeRow[]
}

/** 盘点单列表：status 空为全部，keyword 匹配单号与名称（≤32 字）。 */
export function adminStocktakes(params: {
  status?: number
  keyword?: string
  pageNo?: number
  pageSize?: number
}): Promise<StocktakePage> {
  return api.get('/admin/stocktakes', { params }) as any
}

/** 盘点 KPI：盘点中 / 待审核 / 本月已完成 / 本月盘盈盘亏。 */
export function adminStocktakeSummary(): Promise<StocktakeSummary> {
  return api.get('/admin/stocktakes/summary') as any
}

export function adminStocktakeDetail(id: number): Promise<StocktakeDetail> {
  return api.get(`/admin/stocktakes/${id}`) as any
}

/** 建单：scope=1 全量 / 2 按分类（带 categoryId）/ 3 手工选（带 skuIds）。 */
export function adminStocktakeCreate(body: {
  name: string
  scope: number
  categoryId?: number
  skuIds?: number[]
  remark?: string
}): Promise<StocktakeCreateResult> {
  return api.post('/admin/stocktakes', body) as any
}

/** 批量填实盘：只提交改动行，服务端整批校验。 */
export function adminStocktakeSaveCounts(
  id: number,
  body: { items: { itemId: number; countedQty: number; reason?: string | null }[] },
): Promise<StocktakeDetail> {
  return api.put(`/admin/stocktakes/${id}/items`, body) as any
}

export function adminStocktakeSubmit(id: number): Promise<StocktakeDetail> {
  return api.post(`/admin/stocktakes/${id}/submit`) as any
}

/** 确认后按差异调库存并写盘点流水（change_type=9），不可撤销。 */
export function adminStocktakeConfirm(id: number): Promise<StocktakeDetail> {
  return api.post(`/admin/stocktakes/${id}/confirm`) as any
}

export function adminStocktakeCancel(id: number): Promise<StocktakeDetail> {
  return api.post(`/admin/stocktakes/${id}/cancel`) as any
}

/** 盘点明细 CSV（7 列，差异现算）；走裸 axios 二进制通道。 */
export function exportStocktakeCsv(id: number): Promise<CsvFileResult> {
  return downloadCsvExport(`/api/admin/stocktakes/${id}/export`, {})
}

/** 月度趋势的一个月（M63）：净差异恒等于盘盈 − 盘亏。 */
export interface StocktakeTrendPoint {
  month: string
  label: string
  finishedCount: number
  skuCount: number
  countedLines: number
  diffLines: number
  gainQty: number
  lossQty: number
  netQty: number
}

export interface StocktakeTrendView {
  months: number
  from: string
  to: string
  points: StocktakeTrendPoint[]
}

/** 商品差异排行一行（M63）：名称取当前主数据，差异量来自盘点快照。 */
export interface StocktakeRankingRow {
  skuId: number
  skuNo?: string | null
  skuName?: string | null
  spuName?: string | null
  times: number
  gainQty: number
  lossQty: number
  netQty: number
  lastDiff: number
  lastFinishedAt?: string | null
}

export interface StocktakeRankingView {
  months: number
  direction: string
  limit: number
  items: StocktakeRankingRow[]
}

export interface StocktakeSkuHistoryPoint {
  stocktakeId: number
  stocktakeNo: string
  finishedAt?: string | null
  bookQty: number
  countedQty: number
  diffQty: number
}

export interface StocktakeSkuHistoryView {
  skuId: number
  skuNo?: string | null
  skuName?: string | null
  spuName?: string | null
  points: StocktakeSkuHistoryPoint[]
}

/** 月度趋势：months 只认 3/6/12（其他值后端回落 6），点集恒为 months 个。 */
export function adminStocktakeTrend(months?: number): Promise<StocktakeTrendView> {
  return api.get('/admin/stocktakes/trend', { params: { months } }) as any
}

/** 商品差异排行：direction = loss / gain（其他值后端回落 loss），limit 1~20。 */
export function adminStocktakeSkuRanking(params: {
  months?: number
  direction?: string
  limit?: number
}): Promise<StocktakeRankingView> {
  return api.get('/admin/stocktakes/sku-ranking', { params }) as any
}

/** 单 SKU 差异历史：按完成时间倒序；SKU 不存在返回空点集。 */
export function adminStocktakeSkuHistory(params: {
  skuId: number
  months?: number
}): Promise<StocktakeSkuHistoryView> {
  return api.get('/admin/stocktakes/sku-history', { params }) as any
}

/** 差异原因字典一行（M64）：明细只存 code，name 取当前值（改名即时反映到历史统计）。 */
export interface StocktakeReasonRow {
  id: number
  code: string
  name: string
  direction: number
  directionLabel: string
  sortNo: number
  enabled: number
  remark?: string | null
  updatedAt?: string | null
}

/** 归因汇总的一行（按原因分组）。 */
export interface StocktakeReasonBucket {
  reasonCode: string
  reasonName: string
  lines: number
  qty: number
}

/** 归因汇总：计入条件与 /trend 完全一致，totalQty 恒等于同方向 trend 合计。 */
export interface StocktakeReasonSummaryView {
  months: number
  direction: string
  from: string
  to: string
  totalLines: number
  totalQty: number
  rows: StocktakeReasonBucket[]
  unclassified: { lines: number; qty: number }
}

/** 字典列表：含停用项；direction 非空时只返回适用该方向的项（通用项恒在）。 */
export function adminStocktakeReasons(direction?: number): Promise<StocktakeReasonRow[]> {
  return api.get('/admin/stocktake-reasons', { params: { direction } }) as any
}

/** 新增字典项：code 转大写后唯一且创建后不可改，新增默认启用。 */
export function adminStocktakeReasonCreate(body: {
  code: string
  name: string
  direction?: number
  sortNo?: number
  remark?: string
}): Promise<StocktakeReasonRow> {
  return api.post('/admin/stocktake-reasons', body) as any
}

/** 编辑字典项：只改 name / direction / sortNo / remark，code 传了也不改。 */
export function adminStocktakeReasonUpdate(
  id: number,
  body: { code?: string; name: string; direction?: number; sortNo?: number; remark?: string },
): Promise<StocktakeReasonRow> {
  return api.put(`/admin/stocktake-reasons/${id}`, body) as any
}

/** 启停字典项：停用后新归因不可选，历史归因仍按编码展示原名；字典不支持删除。 */
export function adminStocktakeReasonStatus(id: number, enabled: number): Promise<void> {
  return api.put(`/admin/stocktake-reasons/${id}/status`, { enabled }) as any
}

/** 逐行归因：只写 reason_code，不动数量/库存/流水/单据状态；空串表示清空；整批一个事务。 */
export function adminStocktakeSaveReasons(
  id: number,
  body: { items: { itemId: number; reasonCode: string | null }[] },
): Promise<StocktakeDetail> {
  return api.put(`/admin/stocktakes/${id}/reasons`, body) as any
}

/** 归因汇总：months 只认 3/6/12（其他回落 6），direction 只认 loss/gain（其他回落 loss）。 */
export function adminStocktakeReasonSummary(params: {
  months?: number
  direction?: string
}): Promise<StocktakeReasonSummaryView> {
  return api.get('/admin/stocktakes/reasons', { params }) as any
}

/** 点差分桶：一个 SKU 在期间内某一类流水的笔数与件数（M65）。 */
export interface StocktakeGapBucket {
  type: number
  label: string
  lineCount: number
  qty: number
}

/** 点差解释的一行：账面快照 → 当前库存，中间按流水类型摊开。 */
export interface StocktakeGapRow {
  itemId: number
  skuId: number
  skuNo: string
  skuName: string
  spuName?: string | null
  bookQty: number
  countedQty?: number | null
  diffQty?: number | null
  currentStock?: number | null
  buckets: StocktakeGapBucket[]
  sumChange: number
  sumLocked: number
  unexplainedQty?: number | null
}

/** 整单点差解释：恒等式 current = book + Σchange + unexplained，差额不修正。 */
export interface StocktakeGapView {
  stocktakeId: number
  stocktakeNo: string
  name: string
  status: number
  statusLabel: string
  startedAt: string
  asOf: string
  rows: StocktakeGapRow[]
  truncated: boolean
}

/** 期间流水一行（时间正序，最近 N 条）。 */
export interface StocktakeGapLogRow {
  id: number
  changeType: number
  changeTypeLabel: string
  changeQty: number
  lockedQty: number
  stockAfter?: number | null
  lockedStockAfter?: number | null
  orderNo?: string | null
  operator?: string | null
  remark?: string | null
  createdAt: string
}

export interface StocktakeGapLogView {
  itemId: number
  skuId: number
  skuNo: string
  skuName: string
  startedAt: string
  asOf: string
  rows: StocktakeGapLogRow[]
  truncated: boolean
}

/** 整单点差解释：纯读，1/2/3/4 四种状态都能看。 */
export function adminStocktakeGaps(id: number): Promise<StocktakeGapView> {
  return api.get(`/admin/stocktakes/${id}/gaps`) as any
}

/** 单行期间流水：只认 20/50/100/200，其他回落 100；truncated 表示还有更早的未返回。 */
export function adminStocktakeGapLogs(
  id: number,
  itemId: number,
  limit?: number,
): Promise<StocktakeGapLogView> {
  return api.get(`/admin/stocktakes/${id}/gaps/${itemId}/logs`, { params: { limit } }) as any
}

/** 管理端 SKU 选项（盘点手工选 SKU 的远程搜索）。 */
export interface SkuOptionRow {
  id: number
  skuNo: string
  skuName: string
  spuName?: string | null
  stock: number
  lockedStock: number
  status: number
}

export function adminSkuOptions(params: {
  keyword?: string
  pageNo?: number
  pageSize?: number
}): Promise<{ total: number; records: SkuOptionRow[] }> {
  return api.get('/admin/skus', { params }) as any
}

export function logout() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
  localStorage.removeItem(TENANT_KEY)
  // 权限缓存跟着令牌一起清：换个人登录不能沿用上一个人的菜单
  localStorage.removeItem(PERM_KEY)
}

// ===== M91 权限点与角色（管理端 RBAC） =====

/** 一个权限点：code 是后端 `PermCodes` 的 code，name 是给人看的中文名。 */
export interface PermissionItem {
  code: string
  name: string
}

/** 权限点分组：前端勾选面板的一级节点，分组顺序由后端给定。 */
export interface PermissionGroup {
  group: string
  perms: PermissionItem[]
}

/** 角色引用（管理员行、我的权限里用）。 */
export interface RoleRefView {
  id: number
  code: string
  name: string
}

/** 角色列表行；userCount / permCount 后端现算。 */
export interface RoleRowView {
  id: number
  code: string
  name: string
  remark: string
  builtIn: boolean
  sortNo: number
  status: number
  userCount: number
  permCount: number
}

/** 绑定某角色的管理员（角色详情用）。 */
export interface AdminRefView {
  id: number
  username: string
  nickname: string
}

/** 角色详情：基本信息 + 权限点 + 已绑管理员。 */
export interface RoleDetailView {
  role: RoleRowView
  perms: string[]
  users: AdminRefView[]
}

/** 管理员列表行；超管的 roles 恒为空。 */
export interface AdminUserRowView {
  id: number
  username: string
  nickname: string
  superAdmin: boolean
  status: number
  roles: RoleRefView[]
}

/** 我的权限：菜单过滤与按钮显隐的唯一依据。 */
export interface MyPermissionsView {
  superAdmin: boolean
  perms: string[]
  roles: RoleRefView[]
}

export function fetchMyPermissions(): Promise<MyPermissionsView> {
  return api.get('/admin/me/permissions')
}

/** 全部权限点（按模块分组），配置角色时展示。 */
export function fetchPermissionGroups(): Promise<PermissionGroup[]> {
  return api.get('/admin/permissions')
}

export function listRbacRoles(): Promise<RoleRowView[]> {
  return api.get('/admin/roles')
}

export function getRbacRole(id: number): Promise<RoleDetailView> {
  return api.get(`/admin/roles/${id}`)
}

export function createRbacRole(body: {
  code: string
  name: string
  remark?: string
  sortNo?: number
  status?: number
}): Promise<RoleDetailView> {
  return api.post('/admin/roles', body)
}

export function updateRbacRole(
  id: number,
  body: { code?: string; name: string; remark?: string; sortNo?: number; status?: number },
): Promise<RoleDetailView> {
  return api.put(`/admin/roles/${id}`, body)
}

export function deleteRbacRole(id: number): Promise<void> {
  return api.delete(`/admin/roles/${id}`)
}

/** 整组覆盖角色的权限点（空数组表示清空）。 */
export function saveRbacRolePerms(id: number, perms: string[]): Promise<RoleDetailView> {
  return api.put(`/admin/roles/${id}/permissions`, { perms })
}

export function listAdminUsers(): Promise<AdminUserRowView[]> {
  return api.get('/admin/users')
}

/** 整组覆盖某管理员的角色（空数组表示收回全部角色）。 */
export function saveAdminUserRoles(id: number, roleIds: number[]): Promise<AdminUserRowView> {
  return api.put(`/admin/users/${id}/roles`, { roleIds })
}

// ===== M66 库存周转与呆滞分析（纯读） =====

export type TurnoverState = 'NORMAL' | 'SLOW' | 'DEAD' | 'ZERO' | 'EMPTY'

export interface TurnoverStateBucket {
  state: TurnoverState | string
  label: string
  skuCount: number
  stockQty: number
  /** 该状态库存金额；任一行缺成本价则为 null（页面渲染 —） */
  stockAmount: number | null
}

export interface InventoryTurnoverSummary {
  days: number
  label: string
  from: string
  to: string
  skuCount: number
  stockQty: number
  lockedQty: number
  stockAmount: number | null
  missingCostCount: number
  soldQty: number
  turnoverDays: number | null
  slowCount: number
  deadCount: number
  zeroCount: number
  states: TurnoverStateBucket[]
}

export interface TurnoverSkuRow {
  skuId: number
  skuNo: string
  skuName: string
  spuName: string | null
  stock: number
  lockedStock: number
  costPrice: number | null
  stockAmount: number | null
  soldQty: number
  dailyAvg: number
  turnoverDays: number | null
  state: TurnoverState | string
  stateLabel: string
}

export interface TurnoverRanking {
  days: number
  state: string
  limit: number
  items: TurnoverSkuRow[]
}

export interface TurnoverHistoryPoint {
  month: string
  label: string
  soldQty: number
}

export interface TurnoverHistory {
  skuId: number | null
  skuNo: string | null
  skuName: string | null
  spuName: string | null
  months: number
  days: number
  stock: number
  turnoverDays: number | null
  state: TurnoverState | string | null
  stateLabel: string | null
  points: TurnoverHistoryPoint[]
}

export function adminInventoryTurnoverSummary(days: number): Promise<InventoryTurnoverSummary> {
  return api.get('/admin/inventory/turnover/summary', { params: { days } }) as any
}

export function adminInventoryTurnoverSkus(params: {
  days: number
  state?: string
  limit?: number
}): Promise<TurnoverRanking> {
  return api.get('/admin/inventory/turnover/skus', { params }) as any
}

export function adminInventoryTurnoverHistory(
  skuId: number,
  months = 6,
  days = 90,
): Promise<TurnoverHistory> {
  return api.get('/admin/inventory/turnover/sku-history', {
    params: { skuId, months, days },
  }) as any
}
/* ---------- M67 会员 RFM 分层（纯读三端点） ---------- */

export interface RfmThresholds {
  /** R 阈值：距今天数不大于它算「近」；无活跃会员为 null */
  rDays: number | null
  /** F 阈值：有效订单数不小于它算「高频」；无活跃会员为 null */
  fOrders: number | null
  /** M 阈值：净消费不小于它算「高价值」；无活跃会员为 null */
  mAmount: number | null
}

export interface RfmSegmentRow {
  code: string
  name: string
  memberCount: number
  memberPercent: number
  netAmount: number
  amountPercent: number
  avgAmount: number
  action: string
}

export interface RfmSummary {
  days: number
  label: string
  start: string
  end: string
  memberTotal: number
  activeCount: number
  lapsedCount: number
  amountTotal: number
  /** 活跃会员人均净额；无活跃会员为 null（空 ≠ 0） */
  avgAmount: number | null
  thresholds: RfmThresholds
  segments: RfmSegmentRow[]
}

export interface RfmMemberRow {
  memberId: number
  phone: string
  nickname: string | null
  status: number
  levelName: string
  /** 未消费为 null */
  rDays: number | null
  orders: number
  netAmount: number
  lastPayTime: string | null
  createdAt: string | null
}

export interface RfmMemberList {
  segment: string
  segmentName: string
  days: number
  limit: number
  /** 该群总数，items 可能被 limit 截断 */
  memberCount: number
  items: RfmMemberRow[]
}

export interface RfmMonthPoint {
  month: string
  label: string
  netAmount: number
}

export interface RfmRecentOrder {
  orderNo: string
  payTime: string | null
  payAmount: number
  refundedAmount: number
  status: number | null
  statusLabel: string | null
}

export interface RfmProfile {
  memberId: number
  phone: string
  nickname: string | null
  status: number
  levelName: string
  growth: number
  points: number
  segment: string
  segmentName: string
  rDays: number | null
  orders: number
  netAmount: number
  thresholds: RfmThresholds
  months: RfmMonthPoint[]
  recentOrders: RfmRecentOrder[]
}

export function adminMemberRfmSummary(days: number): Promise<RfmSummary> {
  return api.get('/admin/members/rfm/summary', { params: { days } }) as any
}

export function adminMemberRfmMembers(params: {
  segment: string
  days: number
  limit?: number
}): Promise<RfmMemberList> {
  return api.get('/admin/members/rfm/members', { params }) as any
}

export function adminMemberRfmProfile(
  memberId: number,
  days: number,
  months = 12,
): Promise<RfmProfile> {
  return api.get(`/admin/members/rfm/members/${memberId}/profile`, {
    params: { days, months },
  }) as any
}

// ===== M68 价格与让利复盘 =====

export interface DiscountSummary {
  days: number
  label: string
  start: string
  end: string
  orderCount: number
  originalAmount: number
  goodsAmount: number
  flashAmount: number
  promotionAmount: number
  couponAmount: number
  pointAmount: number
  discountAmount: number
  discountRate: number | null
  freightAmount: number
  payAmount: number
  netPayAmount: number
  aov: number | null
  discountOrderCount: number
  discountOrderRate: number | null
  baseOrderCount: number
  baseAov: number | null
  goodsAov: number | null
  liftRate: number | null
}

export interface DiscountPoint {
  date: string
  label: string
  orderCount: number
  originalAmount: number
  discountAmount: number
  discountRate: number | null
}

export interface DiscountTrend {
  days: number
  points: DiscountPoint[]
}

export interface DiscountSourceItem {
  id: number | null
  name: string
  orderCount: number
  discountAmount: number
  share: number | null
  goodsAov: number | null
  liftRate: number | null
}

export interface DiscountSources {
  type: string
  limit: number
  totalAmount: number
  items: DiscountSourceItem[]
}

export interface DiscountBucket {
  layers: number
  label: string
  orderCount: number
  rate: number | null
  discountAmount: number
}

export interface DiscountStacking {
  orderCount: number
  buckets: DiscountBucket[]
}

export function adminDiscountSummary(days: number): Promise<DiscountSummary> {
  return api.get('/admin/discount/summary', { params: { days } }) as any
}

export function adminDiscountTrend(days: number): Promise<DiscountTrend> {
  return api.get('/admin/discount/trend', { params: { days } }) as any
}

export function adminDiscountSources(params: {
  type: string
  days: number
  limit?: number
}): Promise<DiscountSources> {
  return api.get('/admin/discount/sources', { params }) as any
}

export function adminDiscountStacking(days: number): Promise<DiscountStacking> {
  return api.get('/admin/discount/stacking', { params: { days } }) as any
}

// ===== M69 供应商交付绩效（OTIF） =====

/** 一套绩效指标；比率是百分数（66.67 = 66.67%），分母为 0 时为 null（空 ≠ 0）。 */
export interface SupplierEvalMetrics {
  deliveredOrders: number
  pendingOrders: number
  withDueOrders: number
  onTimeOrders: number
  onTimeRate: number | null
  coverRate: number | null
  lateOrders: number
  avgLateDays: number | null
  maxLateDays: number | null
  p50Days: number | null
  p90Days: number | null
  arrivedQty: number
  receivedQty: number
  rejectedQty: number
  returnedQty: number
  pendingReturnQty: number
  rejectRate: number | null
  receiveRate: number | null
  returnRate: number | null
  receivedAmount: number | null
  missingCostRows: number
}

export interface SupplierEvalRow {
  /** null 表示补货单未指定供应商 */
  supplierId: number | null
  code: string
  name: string
  metrics: SupplierEvalMetrics
  watch: boolean
}

export interface SupplierEvalSummary {
  days: number
  label: string
  start: string
  end: string
  totals: SupplierEvalMetrics
  suppliers: SupplierEvalRow[]
}

export interface SupplierEvalMonthRow {
  month: string
  deliveredOrders: number
  onTimeOrders: number
  lateOrders: number
  rejectRate: number | null
  receivedAmount: number | null
}

export interface SupplierEvalDetailOrder {
  replenishNo: string
  orderedAt: string | null
  expectedDate: string | null
  firstArrivedAt: string | null
  lateDays: number
  arrivedQty: number
  rejectedQty: number
  receivedAmount: number | null
}

export interface SupplierEvalDetail {
  supplierId: number | null
  code: string
  name: string
  days: number
  label: string
  metrics: SupplierEvalMetrics
  months: SupplierEvalMonthRow[]
  orders: SupplierEvalDetailOrder[]
  ordersTruncated: boolean
}

export interface SupplierEvalLateItem {
  replenishNo: string
  supplierId: number | null
  supplierName: string
  expectedDate: string | null
  firstArrivedAt: string | null
  lateDays: number
}

export interface SupplierEvalLate {
  days: number
  label: string
  items: SupplierEvalLateItem[]
}

export function adminSupplierEvalSummary(params: {
  days: number
  supplierId?: number
}): Promise<SupplierEvalSummary> {
  return api.get('/admin/supplier-eval/summary', { params }) as any
}

export function adminSupplierEvalDetail(
  supplierId: number,
  days: number,
): Promise<SupplierEvalDetail> {
  return api.get('/admin/supplier-eval/detail', { params: { supplierId, days } }) as any
}

export function adminSupplierEvalLate(params: {
  days: number
  limit?: number
}): Promise<SupplierEvalLate> {
  return api.get('/admin/supplier-eval/late', { params }) as any
}

// ===== M70 供应商质量分级 =====

/** 一套质量指标；分母为 0 的比率为 null（空 ≠ 0），三率之和恒为 100。 */
export interface SupplierQualityMetrics {
  arrivedQty: number
  qualifiedQty: number
  concededQty: number
  rejectedQty: number
  receivedQty: number
  returnedQty: number
  pendingReturnQty: number
  qualifiedRate: number | null
  concedeRate: number | null
  rejectRate: number | null
  receiveRate: number | null
  returnRate: number | null
  pendingReturnRate: number | null
  receivedAmount: number | null
  missingCostRows: number
}

/** 上一等长窗口的对照值。 */
export interface SupplierQualityCompare {
  arrivedQty: number | null
  rejectRate: number | null
  concedeRate: number | null
  rejectRateDelta: number | null
}

export interface SupplierQualityRow {
  /** null 表示补货单未指定供应商 */
  supplierId: number | null
  code: string
  name: string
  /** A / B / C；样本不足（到货 < 100 件）时为 null */
  grade: string | null
  metrics: SupplierQualityMetrics
  prev: SupplierQualityCompare
  /** 1 改善 / 2 恶化 / 0 持平 / null 无上期 */
  trend: number | null
  /** 1 升级 / 2 降级 / 0 不变 / null 任一期样本不足 */
  gradeChange: number | null
  watch: boolean
}

export interface SupplierQualitySummary {
  days: number
  label: string
  start: string
  end: string
  totals: SupplierQualityMetrics
  suppliers: SupplierQualityRow[]
}

export interface SupplierQualityMonthRow {
  month: string
  arrivedQty: number
  qualifiedQty: number
  concededQty: number
  rejectedQty: number
  rejectRate: number | null
  concedeRate: number | null
  returnedQty: number
}

export interface SupplierQualityLine {
  replenishNo: string
  skuNo: string
  skuName: string
  arrivedAt: string | null
  arrivedQty: number
  qualifiedQty: number
  concededQty: number
  rejectedQty: number
  returnedQty: number
  amount: number | null
}

export interface SupplierQualityDetail {
  supplierId: number | null
  code: string
  name: string
  days: number
  label: string
  grade: string | null
  metrics: SupplierQualityMetrics
  prev: SupplierQualityCompare
  trend: number | null
  gradeChange: number | null
  months: SupplierQualityMonthRow[]
  rows: SupplierQualityLine[]
  rowsTruncated: boolean
}

export interface SupplierQualityWorstItem {
  replenishNo: string
  skuNo: string
  skuName: string
  supplierId: number | null
  supplierName: string
  arrivedAt: string | null
  arrivedQty: number
  rejectedQty: number
  rejectRate: number | null
}

export interface SupplierQualityWorst {
  days: number
  label: string
  items: SupplierQualityWorstItem[]
}

export function adminSupplierQualitySummary(params: {
  days: number
  supplierId?: number
}): Promise<SupplierQualitySummary> {
  return api.get('/admin/supplier-quality/summary', { params }) as any
}

export function adminSupplierQualityDetail(
  supplierId: number,
  days: number,
): Promise<SupplierQualityDetail> {
  return api.get('/admin/supplier-quality/detail', { params: { supplierId, days } }) as any
}

export function adminSupplierQualityWorst(params: {
  days: number
  limit?: number
}): Promise<SupplierQualityWorst> {
  return api.get('/admin/supplier-quality/worst', { params }) as any
}

// ---------- M71 应付账期与付款登记 ----------

/** 应付状态：0 未付 / 1 部分已付 / 2 已付清 / 4 金额待补（缺成本价，禁止付款）。 */
export interface PayableTotals {
  payableAmount: number | null
  paidAmount: number | null
  unpaidAmount: number | null
  overdueAmount: number | null
  overdueCount: number
  overdueSuppliers: number
  pendingCostCount: number
  receiptCount: number
}

/** 未付金额的账龄 5 桶：按「今天 − 到期日」划分，五桶之和 = totals.unpaidAmount。 */
export interface PayableAging {
  notDue: number | null
  d0to30: number | null
  d31to60: number | null
  d61to90: number | null
  d90plus: number | null
}

export interface PayableSupplierLine {
  supplierId: number | null
  code: string | null
  name: string
  payableAmount: number | null
  paidAmount: number | null
  unpaidAmount: number | null
  overdueAmount: number | null
  overdueCount: number
  maxOverdueDays: number | null
  receiptCount: number
  pendingCostCount: number
}

export interface PayableSummary {
  days: number
  label: string
  start: string
  end: string
  totals: PayableTotals
  aging: PayableAging
  /** 票维度（M79 见票付款）：窗口内应付被有效发票覆盖了多少 */
  grIr: PayableGrIr
  suppliers: PayableSupplierLine[]
}

/** 票维度窗口汇总（M79）。 */
export interface PayableGrIr {
  payableAmount: number
  invoicedAmount: number
  openAmount: number
  openCount: number
  over30Amount: number
  over30Count: number
}

/** 应付列表一行（一条应付 = 一张到货单）。 */
export interface PayableRow {
  receiptId: number
  receiptNo: string
  replenishNo: string
  supplierId: number | null
  supplierName: string
  arrivedAt: string | null
  paymentDays: number
  dueDate: string
  payableAmount: number | null
  paidAmount: number | null
  unpaidAmount: number | null
  overdue: boolean
  overdueDays: number | null
  status: number
  statusLabel: string
  missingCostRows: number
  /** 已开票金额（不含税，只认有效票）；金额待补时为空 */
  invoicedAmount: number | null
  /** 未开票金额 = max(应付 − 已开票, 0)；金额待补时为空 */
  openInvoiceAmount: number | null
  /** 发票状态：0 未开票 / 1 部分开票 / 2 已开满 / 3 金额待补 */
  invoiceStatus: number
  invoiceStatusLabel: string
  /** 最近一张有效发票号 */
  invoiceNo: string | null
  /** 覆盖本单的有效发票里还没付清的张数（M80，台账「未付清」小字） */
  unpaidInvoiceCount?: number
}

export interface PayablePage {
  total: number
  records: PayableRow[]
}

export interface PayableLine {
  itemId: number
  skuId: number
  skuNo: string
  skuName: string
  arrivedQty: number
  receivedQty: number
  rejectedQty: number
  unitPrice: number | null
  lineAmount: number | null
}

export interface PayablePaymentRef {
  paymentId: number
  paymentNo: string
  paidAt: string | null
  amount: number
  method: number
  methodLabel: string
  status: number
  statusLabel: string
  remark: string | null
  voidedAt: string | null
  voidReason: string | null
  createdBy: string | null
}

export interface PayableDetail {
  payable: PayableRow
  lines: PayableLine[]
  payments: PayablePaymentRef[]
}

/** 付款单一行（含冲销明细，付款记录抽屉展开用）。 */
export interface PaymentRecordLine {
  id: number
  receiptId: number
  receiptNo: string
  /** 冲销的发票 ID（M80）；历史无票付款为 null */
  invoiceId: number | null
  /** 冲销的发票号；历史无票付款为 null */
  invoiceNo: string | null
  amount: number
}

export interface PaymentRecord {
  id: number
  paymentNo: string
  supplierId: number
  supplierName: string
  paidAt: string | null
  amount: number
  method: number
  methodLabel: string
  accountId: number | null
  accountName: string | null
  status: number
  statusLabel: string
  remark: string | null
  itemCount: number
  items: PaymentRecordLine[]
  /** 冲抵的预付单 ID（M84）；不带预付为 null */
  prepaymentId?: number | null
  /** 本次付款里用预付余额冲抵的金额（M84） */
  prepaidAmount?: number | null
  /** 现金支出 = amount − prepaidAmount（M84）；账户余额只减这部分 */
  cashAmount?: number | null
  voidedAt: string | null
  voidReason: string | null
  createdBy: string | null
}

export interface PaymentRecordPage {
  total: number
  records: PaymentRecord[]
}

export interface PaymentCreateBody {
  supplierId: number
  paidAt: string
  method: number
  accountId?: number | null
  remark?: string
  /** 用哪张预付单冲抵（M84）：与 prepaidAmount 同给同不给 */
  prepaymentId?: number | null
  /** 本次付款里用预付余额冲抵多少（M84）：≤ 该预付可用余额且 ≤ 本次合计 */
  prepaidAmount?: number | null
  items: { receiptId: number; invoiceId?: number | null; amount: number }[]
}

export interface PaymentCreateResult {
  paymentId: number
  paymentNo: string
  supplierId: number
  supplierName: string
  amount: number
  itemCount: number
  /** 本次冲抵的预付额（M84），未用预付为 0 */
  prepaidAmount: number
  /** 现金支出 = amount − prepaidAmount（M84）：账户余额只减这个数 */
  cashAmount: number
}

export function adminPayableSummary(params: {
  days?: number
  supplierId?: number
  keyword?: string
}): Promise<PayableSummary> {
  return api.get('/admin/payables/summary', { params }) as any
}

export function adminPayableList(params: {
  status?: number
  supplierId?: number
  keyword?: string
  pageNo?: number
  pageSize?: number
}): Promise<PayablePage> {
  return api.get('/admin/payables', { params }) as any
}

export function adminPayableDetail(receiptId: number): Promise<PayableDetail> {
  return api.get(`/admin/payables/${receiptId}`) as any
}

export function adminPaymentList(params: {
  supplierId?: number
  keyword?: string
  pageNo?: number
  pageSize?: number
}): Promise<PaymentRecordPage> {
  return api.get('/admin/payments', { params }) as any
}

export function adminPaymentCreate(body: PaymentCreateBody): Promise<PaymentCreateResult> {
  return api.post('/admin/payments', body) as any
}

export function adminPaymentVoid(id: number, reason: string): Promise<PaymentRecord> {
  return api.post(`/admin/payments/${id}/void`, { reason }) as any
}

// ---------- M84 供应商预付与付款冲抵 ----------

/** 预付单一行：余额 = amount − usedAmount − refundedAmount，由后端现算。 */
export interface PrepaymentRow {
  id: number
  prepayNo: string
  supplierId: number
  supplierName: string
  amount: number
  usedAmount: number
  /** 已退回合计（M85）：供应商把钱退回来的累计额 */
  refundedAmount: number
  balance: number
  /** 可退余额（M85）：与 balance 同值，语义为「还能退回多少」 */
  refundable: number
  payDate: string
  accountId: number | null
  accountName: string | null
  method: number
  methodLabel: string
  /** 状态：1 有效 / 2 已用完 / 3 已作废 */
  /** 状态：1 有效 / 2 已用完 / 3 已作废 / 4 已退回（M85） */
  status: number
  statusLabel: string
  voidedAt: string | null
  voidReason: string | null
  remark: string | null
  createdBy: string | null
  createdAt: string | null
  applyCount: number
  /** 退回记录条数（M85，含已撤销的退回单） */
  refundCount: number
}

/** 一条冲抵明细：被撤销的付款也列出来，paymentVoided = true。 */
export interface PrepaymentApply {
  id: number
  paymentId: number
  paymentNo: string
  amount: number
  appliedAt: string | null
  paymentStatus: number | null
  paymentVoided: boolean
  paymentVoidedAt: string | null
}

/** 一条预付退回记录（M85）：状态 0 有效 / 1 已撤销。 */
export interface PrepaymentRefund {
  id: number
  refundNo: string
  prepaymentId: number
  prepayNo: string
  supplierId: number
  supplierName: string
  amount: number
  refundDate: string
  accountId: number | null
  accountName: string | null
  method: number
  methodLabel: string
  status: number
  statusLabel: string
  voidedAt: string | null
  voidReason: string | null
  remark: string | null
  createdBy: string | null
  createdAt: string | null
}

export interface PrepaymentDetail {
  prepayment: PrepaymentRow
  applies: PrepaymentApply[]
  /** 退回记录（M85），按退回日期倒序 */
  refunds: PrepaymentRefund[]
}

/** 六数 KPI（M85 加已退回）：有效总额 / 已冲抵 / 已退回 / 可用余额 / 有效单数 / 本月新增。 */
export interface PrepaymentTotals {
  totalAmount: number
  usedAmount: number
  refundedAmount: number
  balance: number
  activeCount: number
  monthAmount: number
}

export interface PrepaymentListView {
  page: { total: number; records: PrepaymentRow[] }
  totals: PrepaymentTotals
}

export interface PrepaymentSupplierTotal {
  supplierId: number
  supplierName: string
  totalAmount: number
  usedAmount: number
  refundedAmount: number
  balance: number
  activeCount: number
  lastPayDate: string | null
}

export interface PrepaymentSummary {
  suppliers: PrepaymentSupplierTotal[]
  totals: PrepaymentTotals
}

export interface PrepaymentCreateBody {
  supplierId: number
  amount: number
  payDate: string
  accountId?: number | null
  method: number
  remark?: string
}

export function adminPrepaymentList(params: {
  supplierId?: number
  status?: number
  from?: string
  to?: string
  keyword?: string
  pageNo?: number
  pageSize?: number
}): Promise<PrepaymentListView> {
  return api.get('/admin/prepayments', { params }) as any
}

export function adminPrepaymentSummary(): Promise<PrepaymentSummary> {
  return api.get('/admin/prepayments/summary') as any
}

export function adminPrepaymentOptions(supplierId: number): Promise<PrepaymentRow[]> {
  return api.get('/admin/prepayments/options', { params: { supplierId } }) as any
}

export function adminPrepaymentDetail(id: number): Promise<PrepaymentDetail> {
  return api.get(`/admin/prepayments/${id}`) as any
}

export function adminPrepaymentCreate(body: PrepaymentCreateBody): Promise<PrepaymentRow> {
  return api.post('/admin/prepayments', body) as any
}

export function adminPrepaymentVoid(id: number, reason: string): Promise<PrepaymentRow> {
  return api.post(`/admin/prepayments/${id}/void`, { reason }) as any
}

/** 登记退回（M85）：金额、日期、账户、方式、备注，金额不得超可退余额。 */
export interface PrepaymentRefundBody {
  amount: number
  refundDate: string
  accountId?: number | null
  method: number
  remark?: string
}

export function adminPrepaymentRefund(
  id: number,
  body: PrepaymentRefundBody,
): Promise<PrepaymentRefund> {
  return api.post(`/admin/prepayments/${id}/refunds`, body) as any
}

export function adminPrepaymentRefunds(id: number): Promise<PrepaymentRefund[]> {
  return api.get(`/admin/prepayments/${id}/refunds`) as any
}

export function adminPrepaymentRefundVoid(id: number, reason: string): Promise<PrepaymentRefund> {
  return api.post(`/admin/prepayment-refunds/${id}/void`, { reason }) as any
}

export function adminPrepaymentExport(params: Record<string, string>): Promise<{
  blob: Blob
  fileName: string | null
}> {
  return downloadCsvExport('/api/admin/prepayments/export', params)
}

/** 资金账户一行（M72）：已付与余额由后端现算。 */
export interface PaymentAccountRow {
  id: number
  code: string | null
  name: string
  type: number
  typeLabel: string
  bankName: string | null
  accountNoMasked: string | null
  /** 绑定收款渠道：mock/wechat/alipay，空 = 不接收回款（M73） */
  channelCode: string | null
  channelLabel: string | null
  openingBalance: number
  openingDate: string | null
  paidAmount: number
  /** 回款净额（成功支付 − 订单已退） */
  receivedAmount: number
  expenseAmount: number
  /** 有效转入合计（M74）：别人搬进来的钱 */
  transferInAmount: number
  /** 有效转出合计（M74）：搬出去给别人的钱 */
  transferOutAmount: number
  /** 有效预付合计（M84）：先付后货的钱，已计入余额扣减 */
  prepaidAmount: number
  /** 有效预付退回合计（M85）：供应商退回来的钱，计入余额加项 */
  refundedAmount: number
  balance: number
  paymentCount: number
  status: number
  statusLabel: string
  sortNo: number | null
  remark: string | null
  /** 已结账覆盖的最远日期（M75）；从未结账为 null */
  closedUntil: string | null
}

export interface PaymentAccountTotals {
  days: number
  label: string
  accountCount: number
  enabledCount: number
  balanceTotal: number
  paidTotal: number
  shopPaidTotal: number
  receivedTotal: number
  expenseTotal: number
  shopReceivedTotal: number
  unassignedReceived: number
  windowReceived: number
  windowPaid: number
  windowExpense: number
  /** 区间转入（M74）：只统计有效转账单，搬钱不改全店余额合计 */
  windowTransferIn: number
  /** 区间转出（M74）：与转入恒相等 */
  windowTransferOut: number
  windowNet: number
}

export interface PaymentAccountList {
  pageNo: number
  pageSize: number
  total: number
  totals: PaymentAccountTotals
  rows: PaymentAccountRow[]
}

/** 流水一行：回款单 / 采购付款 / 费用单 / 账户调拨 四选一（M74 起）。 */
export interface PaymentAccountFlow {
  /** 来源：1 销售回款 / 2 采购付款 / 3 费用支出 / 4 账户调拨 / 5 预付支出（M84） */
  source: number
  sourceLabel: string
  /** 方向：1 流入 / 2 流出 */
  direction: number
  directionLabel: string
  refId: number | null
  refNo: string | null
  occurredAt: string | null
  amount: number
  partyId: number | null
  /** 关联方文案：回款 = 订单号、付款 = 供应商名、费用 = 经办人 */
  partyName: string | null
  method: number | null
  /** 分类文案：付款方式 / 费用科目 / 回款渠道 */
  methodLabel: string | null
  channelCode: string | null
  status: number
  statusLabel: string
  voidedAt: string | null
  voidReason: string | null
  remark: string | null
  itemCount: number
  /** M72 兼容别名：仅付款行有值 */
  paymentId: number | null
  paymentNo: string | null
  paidAt: string | null
  supplierId: number | null
  supplierName: string | null
}

export interface PaymentAccountDetail {
  account: PaymentAccountRow
  recentFlows: PaymentAccountFlow[]
}

export interface PaymentAccountFlowPage {
  accountId: number
  from: string | null
  to: string | null
  balance: number
  paidTotal: number
  receivedTotal: number
  expenseTotal: number
  /** 转入合计（M74）：不受区间影响 */
  transferInTotal: number
  /** 转出合计（M74）：不受区间影响 */
  transferOutTotal: number
  /** 预付支出合计（M84）：不受区间影响 */
  prepaidTotal: number
  /** 预付退回合计（M85）：不受区间影响，流入方向 */
  refundedTotal: number
  pageNo: number
  pageSize: number
  total: number
  rows: PaymentAccountFlow[]
}

/** 资金日记账一天（M73）：日初 / 流入 / 流出 / 日末。 */
export interface JournalDay {
  day: string
  opening: number
  inflow: number
  outflow: number
  closing: number
  /** 该日是否落在已结账区间内（M75） */
  closed: boolean
  /** 已结账区间的快照期末：只有该日恰为某个已结账区间的末日才有值 */
  snapshotClosing: number | null
  /** 末日差异 = 快照期末 − 实时日末；非已结账末日为 null */
  variance: number | null
}

export interface PaymentAccountJournal {
  accountId: number
  accountName: string
  from: string
  to: string
  openingBalance: number
  inflowTotal: number
  outflowTotal: number
  netChange: number
  /** 区间期末；必须等于账户当前余额（已结账后从快照锚点重新起算，可能不等） */
  endBalance: number
  rows: JournalDay[]
  /** 该账户已结账覆盖的最远日期（M75）；从未结账为 null */
  closedUntil: string | null
  /** 区间内最后一个已结账日的快照期末；区间内无已结账日为 null */
  snapshotClosing: number | null
  /** 差异 = 快照期末 − 区间实时期末（跨期退款为正）；无已结账日为 null */
  closingVariance: number | null
}

export interface PaymentAccountSaveBody {
  code?: string | null
  name: string
  type: number
  bankName?: string | null
  accountNo?: string | null
  channelCode?: string | null
  openingBalance?: number | null
  openingDate?: string | null
  sortNo?: number | null
  remark?: string | null
}

export function adminPaymentAccountList(params: {
  days?: number
  keyword?: string
  status?: number
  pageNo?: number
  pageSize?: number
}): Promise<PaymentAccountList> {
  return api.get('/admin/payment-accounts', { params }) as any
}

export function adminPaymentAccountCreate(body: PaymentAccountSaveBody): Promise<PaymentAccountRow> {
  return api.post('/admin/payment-accounts', body) as any
}

export function adminPaymentAccountUpdate(id: number, body: PaymentAccountSaveBody): Promise<PaymentAccountRow> {
  return api.put(`/admin/payment-accounts/${id}`, body) as any
}

export function adminPaymentAccountStatus(id: number, status: number): Promise<PaymentAccountRow> {
  return api.put(`/admin/payment-accounts/${id}/status`, { status }) as any
}

export function adminPaymentAccountDetail(id: number): Promise<PaymentAccountDetail> {
  return api.get(`/admin/payment-accounts/${id}`) as any
}

export function adminPaymentAccountFlows(
  id: number,
  params: { from?: string; to?: string; source?: number; pageNo?: number; pageSize?: number },
): Promise<PaymentAccountFlowPage> {
  return api.get(`/admin/payment-accounts/${id}/flows`, { params }) as any
}

/** 资金日记账（M73）：区间逐日，期末必须等于账户当前余额。 */
export function adminPaymentAccountJournal(
  id: number,
  params: { from?: string; to?: string },
): Promise<PaymentAccountJournal> {
  return api.get(`/admin/payment-accounts/${id}/journal`, { params }) as any
}

/** 费用支出（M73）：非采购支出登记。 */
export interface ExpenseRow {
  id: number
  expenseNo: string
  category: number
  categoryLabel: string
  amount: number
  accountId: number | null
  accountName: string | null
  expenseDate: string | null
  handler: string | null
  status: number
  statusLabel: string
  voidReason: string | null
  voidedAt: string | null
  remark: string | null
}

export interface ExpenseTotals {
  from: string
  to: string
  expenseTotal: number
  expenseCount: number
  voidedCount: number
}

export interface ExpenseList {
  pageNo: number
  pageSize: number
  total: number
  totals: ExpenseTotals
  rows: ExpenseRow[]
}

export interface ExpenseSaveBody {
  category: number
  amount: number
  accountId: number
  expenseDate: string
  handler?: string | null
  remark?: string | null
}

export function adminExpenseList(params: {
  from?: string
  to?: string
  keyword?: string
  category?: number
  accountId?: number
  status?: number
  pageNo?: number
  pageSize?: number
}): Promise<ExpenseList> {
  return api.get('/admin/expenses', { params }) as any
}

export function adminExpenseDetail(id: number): Promise<ExpenseRow> {
  return api.get(`/admin/expenses/${id}`) as any
}

export function adminExpenseCreate(body: ExpenseSaveBody): Promise<ExpenseRow> {
  return api.post('/admin/expenses', body) as any
}

export function adminExpenseUpdate(id: number, body: ExpenseSaveBody): Promise<ExpenseRow> {
  return api.put(`/admin/expenses/${id}`, body) as any
}

export function adminExpenseVoid(id: number, reason: string): Promise<ExpenseRow> {
  return api.post(`/admin/expenses/${id}/void`, { reason }) as any
}

/** 账户间转账（M74）：一张单覆盖「转出腿 + 转入腿」，余额按六来源现算。 */
export interface CashTransferRow {
  id: number
  /** 转账单号：ZZ + yyyyMMdd + 6 位 */
  transferNo: string
  fromAccountId: number
  fromAccountName: string | null
  toAccountId: number
  toAccountName: string | null
  amount: number
  transferDate: string | null
  handler: string | null
  /** 0 有效 / 1 已撤销 */
  status: number
  statusLabel: string
  voidReason: string | null
  voidedAt: string | null
  remark: string | null
}

/** 区间合计：转出与转入是同一批有效单的两侧，恒相等。 */
export interface CashTransferTotals {
  from: string
  to: string
  turnedOut: number
  turnedIn: number
  transferCount: number
  voidedCount: number
}

export interface CashTransferList {
  pageNo: number
  pageSize: number
  total: number
  totals: CashTransferTotals
  rows: CashTransferRow[]
}

/** 详情：转账单 + 两侧账户当前余额（账户已删为 null）。 */
export interface CashTransferDetail {
  row: CashTransferRow
  fromBalance: number | null
  toBalance: number | null
}

export interface CashTransferSaveBody {
  fromAccountId: number
  toAccountId: number
  amount: number
  transferDate: string
  handler?: string | null
  remark?: string | null
}

export function adminCashTransferList(params: {
  from?: string
  to?: string
  keyword?: string
  fromAccountId?: number
  toAccountId?: number
  status?: number
  pageNo?: number
  pageSize?: number
}): Promise<CashTransferList> {
  return api.get('/admin/cash-transfers', { params }) as any
}

export function adminCashTransferDetail(id: number): Promise<CashTransferDetail> {
  return api.get(`/admin/cash-transfers/${id}`) as any
}

export function adminCashTransferCreate(body: CashTransferSaveBody): Promise<CashTransferRow> {
  return api.post('/admin/cash-transfers', body) as any
}

export function adminCashTransferVoid(id: number, reason: string): Promise<CashTransferRow> {
  return api.post(`/admin/cash-transfers/${id}/void`, { reason }) as any
}

// ---------- M75 资金日结与结账锁定 ----------

/** 结账批次一行（区间两端都含）。 */
export interface AccountCloseRow {
  id: number
  /** 结账单号：JS + yyyyMMdd + 6 位 */
  closeNo: string
  periodFrom: string
  periodTo: string
  /** 1 指定账户 / 2 全部账户 */
  scope: number
  scopeLabel: string
  accountCount: number
  /** 1 已结账 / 2 已重开 */
  status: number
  statusLabel: string
  createdBy: string | null
  createdAt: string | null
  reopenedBy: string | null
  reopenedAt: string | null
  reopenReason: string | null
  remark: string | null
}

/** 结账 KPI：期数、覆盖截止日、最近一期及其差异合计。 */
export interface AccountCloseTotals {
  closedCount: number
  reopenedCount: number
  closedUntil: string | null
  latestCloseNo: string | null
  latestAccountCount: number
  latestVariance: number
}

export interface AccountCloseList {
  pageNo: number
  pageSize: number
  total: number
  totals: AccountCloseTotals
  rows: AccountCloseRow[]
}

/** 逐账户快照一行：五数 + 五来源分项 + 实时期末与差异。 */
export interface AccountCloseItem {
  accountId: number | null
  accountCode: string | null
  accountName: string | null
  openingBalance: number
  inflow: number
  outflow: number
  closingBalance: number
  paidAmount: number
  receivedAmount: number
  expenseAmount: number
  transferIn: number
  transferOut: number
  /** 预付支出（M84）：结账快照里的第七来源 */
  prepaidAmount: number
  dayCount: number
  /** 实时重算的区间末日期末；账户已删为 null */
  liveClosing: number | null
  /** 差异 = 快照期末 − 实时期末；账户已删为 null */
  variance: number | null
}

export interface AccountCloseDetail {
  close: AccountCloseRow
  items: AccountCloseItem[]
}

export interface AccountCloseSaveBody {
  /** 留空 = 全部启用账户 */
  accountIds?: number[] | null
  from: string
  to: string
  remark?: string | null
}

export function adminAccountCloseList(params: {
  from?: string
  to?: string
  accountId?: number
  status?: number
  pageNo?: number
  pageSize?: number
}): Promise<AccountCloseList> {
  return api.get('/admin/account-closes', { params }) as any
}

export function adminAccountCloseDetail(id: number): Promise<AccountCloseDetail> {
  return api.get(`/admin/account-closes/${id}`) as any
}

export function adminAccountCloseCreate(body: AccountCloseSaveBody): Promise<AccountCloseDetail> {
  return api.post('/admin/account-closes', body) as any
}

export function adminAccountCloseReopen(id: number, reason: string): Promise<AccountCloseDetail> {
  return api.post(`/admin/account-closes/${id}/reopen`, { reason }) as any
}

/** 导出批次明细（15 列 CSV，不走 R<T>）。 */
export function exportAccountCloseCsv(id: number): Promise<CsvFileResult> {
  return downloadCsvExport(`/api/admin/account-closes/${id}/export`, {})
}

// ---------- 银行对账单与余额调节（M76） ----------

/** 批次状态：1 对账中 / 2 已定稿。 */
export type BankStatementStatus = 1 | 2

/** 勾对来源：1 回款 / 2 采购付款 / 3 费用 / 4 转账（与账户流水同源）。 */
export type BankFlowSource = 1 | 2 | 3 | 4

/** 勾对方式：1 自动 / 2 手工。 */
export type BankMatchType = 1 | 2

export interface BankStatementRow {
  id: number
  batchNo: string
  accountId: number
  accountCode: string | null
  accountName: string | null
  periodFrom: string
  periodTo: string
  lineCount: number
  matchedCount: number
  statementBalance: number | null
  status: BankStatementStatus
  statusLabel: string
  createdBy: string | null
  createdAt: string | null
  settledAt: string | null
  remark: string | null
}

export interface BankStatementTotals {
  batchCount: number
  openCount: number
  pendingLines: number
  latestBatchNo: string | null
  latestVariance: number | null
}

export interface BankStatementList {
  pageNo: number
  pageSize: number
  total: number
  totals: BankStatementTotals
  rows: BankStatementRow[]
}

export interface BankStatementBatch extends BankStatementRow {
  settledBy: string | null
}

export interface BankReconcileView {
  statementBalance: number | null
  bookBalance: number
  bankOnlyNet: number
  bookOnlyNet: number
  adjustedBank: number | null
  adjustedBook: number
  variance: number | null
  balanced: boolean
}

export interface BankStatementLine {
  id: number
  txnDate: string
  direction: 1 | 2
  directionLabel: string
  amount: number
  balanceAfter: number | null
  counterparty: string | null
  summary: string | null
  bankTxnNo: string | null
  matchSource: BankFlowSource | null
  matchSourceLabel: string | null
  matchRefId: number | null
  matchRefNo: string | null
  matchFlowDate: string | null
  matchType: BankMatchType | null
  matchTypeLabel: string | null
  matchedAt: string | null
  matchedBy: string | null
}

export interface BankStatementFlow {
  source: BankFlowSource
  sourceLabel: string
  refId: number
  refNo: string
  occurredOn: string | null
  direction: 1 | 2
  directionLabel: string
  amount: number
  partyName: string | null
  remark: string | null
}

export interface BankStatementDetail {
  batch: BankStatementBatch
  reconcile: BankReconcileView
  lines: BankStatementLine[]
  bookOnly: BankStatementFlow[]
}

export interface BankStatementPreviewLine {
  txnDate: string
  direction: 1 | 2
  directionLabel: string
  amount: number
  balanceAfter: number | null
  counterparty: string | null
  summary: string | null
  bankTxnNo: string | null
}

export interface BankStatementPreview {
  accountId: number
  accountName: string | null
  accountEnabled: boolean
  lineCount: number
  periodFrom: string | null
  periodTo: string | null
  statementBalance: number | null
  sample: BankStatementPreviewLine[]
  errors: string[]
  warnings: string[]
  valid: boolean
}

export interface BankAutoMatchResult {
  matched: number
  ambiguous: number
  noCandidate: number
  remain: number
}

export interface BankStatementQuery {
  accountId?: number
  status?: number
  from?: string
  to?: string
  pageNo?: number
  pageSize?: number
}

/** 对账批次列表（KPI 不受账户与状态筛选影响）。 */
export function adminBankStatementList(params: BankStatementQuery = {}): Promise<BankStatementList> {
  return api.get('/admin/bank-statements', { params }) as any
}

export function adminBankStatementDetail(id: number): Promise<BankStatementDetail> {
  return api.get(`/admin/bank-statements/${id}`) as any
}

/** 只校验不落库：选完文件先看行数、区间、期末余额与错误清单。 */
export function adminBankStatementPreview(accountId: number, file: File): Promise<BankStatementPreview> {
  const form = new FormData()
  form.append('accountId', String(accountId))
  form.append('file', file)
  return api.post('/admin/bank-statements/preview', form, { timeout: 60000 }) as any
}

/** 导入并建批：文件有错整批拒绝，逐行落库。 */
export function adminBankStatementCreate(params: {
  accountId: number
  remark?: string
  file: File
}): Promise<BankStatementDetail> {
  const form = new FormData()
  form.append('accountId', String(params.accountId))
  if (params.remark) form.append('remark', params.remark)
  form.append('file', params.file)
  return api.post('/admin/bank-statements', form, { timeout: 60000 }) as any
}

/** 自动勾对：同账户 / 同方向 / 同金额 / 日期差 ≤3 天 / 候选唯一。 */
export function adminBankStatementAutoMatch(id: number): Promise<BankAutoMatchResult> {
  return api.post(`/admin/bank-statements/${id}/auto-match`) as any
}

/** 手工勾对候选：只列「未被任何批次勾过」的账内流水，最多 20 条。 */
export function adminBankStatementCandidates(id: number, lineId: number): Promise<BankStatementFlow[]> {
  return api.get(`/admin/bank-statements/${id}/candidates`, { params: { lineId } }) as any
}

export function adminBankStatementMatch(
  lineId: number,
  body: { source: BankFlowSource; refId: number },
): Promise<BankStatementDetail> {
  return api.post(`/admin/bank-statements/lines/${lineId}/match`, body) as any
}

export function adminBankStatementUnmatch(lineId: number): Promise<BankStatementDetail> {
  return api.post(`/admin/bank-statements/lines/${lineId}/unmatch`) as any
}

/** 定稿：必须填了银行期末余额且差额为 0；已定稿幂等。 */
export function adminBankStatementSettle(id: number): Promise<BankStatementDetail> {
  return api.post(`/admin/bank-statements/${id}/settle`) as any
}

export function adminBankStatementUnsettle(id: number): Promise<BankStatementDetail> {
  return api.post(`/admin/bank-statements/${id}/unsettle`) as any
}

export function adminBankStatementDelete(id: number): Promise<void> {
  return api.delete(`/admin/bank-statements/${id}`) as any
}

/** 导出批次逐行（13 列 CSV，不走 R<T>）。 */
export function exportBankStatementCsv(id: number): Promise<CsvFileResult> {
  return downloadCsvExport(`/api/admin/bank-statements/${id}/export`, {})
}

// ---------- 采购发票登记与三单匹配（M77） ----------

/** 发票状态：1 有效 / 2 已作废（作废只置状态，待开票额随过滤自动回落）。 */
export type PurchaseInvoiceStatus = 1 | 2

export interface PurchaseInvoiceRow {
  id: number
  invoiceNo: string
  supplierId: number | null
  supplierName: string | null
  invoiceDate: string
  amount: number
  taxRate: number
  taxAmount: number
  totalAmount: number
  itemCount: number
  status: PurchaseInvoiceStatus
  statusLabel: string
  /** 本票已付（只认有效付款，M80） */
  paidAmount: number
  /** 本票未付 = max(金额 − 已付, 0)；作废票未付恒等于金额 */
  unpaidAmount: number
  /** 付款状态：1 未付 / 2 部分付 / 3 已付清 */
  payStatus: number
  payStatusLabel: string
  /** 已红冲额（M82：Σ 明细 red_amount，不含税；作废票归零） */
  redAmount: number
  /** 净票额 = 票面 − 已红冲 */
  netAmount: number
  /** 红冲状态：1 未红冲 / 2 部分红冲 / 3 全额红冲 */
  redStatus: number
  redStatusLabel: string
  /** 已付超过净票额的部分 = max(已付 − 净票额, 0)，红冲后才可能大于 0 */
  overPaid: number
  remark: string | null
  createdBy: string | null
  createdAt: string | null
}

export interface PurchaseInvoiceLine {
  id: number
  receiptId: number
  receiptNo: string
  invoiceAmount: number
  /** 入库金额（缺价时后端给 null，前端按「金额待补」展示，不写 0） */
  payableAmount: number | null
  invoicedAmount: number | null
  /** 开票前待开票额 */
  openBefore: number | null
  /** 累计价差 = 累计开票 − 入库金额（超开为正、欠开为负） */
  diffAfter: number | null
  /** 本票在这张到货单上的累计已付（M80） */
  paidAmount: number
  /** 本行已红冲（M82） */
  redAmount: number
  /** 本行可再冲 = 本行开票 − 已红冲 */
  redCap: number
}

export interface PurchaseInvoiceDetail {
  invoice: PurchaseInvoiceRow
  items: PurchaseInvoiceLine[]
  voidedAt: string | null
  voidReason: string | null
  voidedBy: string | null
  /** 红冲记录（M82，红冲日期倒序） */
  reds: PurchaseInvoiceRed[]
  /** 整票可再冲 = 票面 − 已红冲（数值等于净票额，语义是「还能冲多少」） */
  redCap: number
}

/** 一条红冲记录（M82）：逐到货单行的红冲额。 */
export interface PurchaseInvoiceRed {
  redNo: string
  invoiceNo: string
  redInvoiceNo: string
  redDate: string
  amount: number
  taxAmount: number
  itemCount: number
  reason: string
  remark: string | null
  createdBy: string | null
  createdAt: string | null
  items: PurchaseInvoiceRedLine[]
}

export interface PurchaseInvoiceRedLine {
  receiptNo: string
  amount: number
}

export interface PurchaseInvoiceSummary {
  invoiceCount: number
  amount: number
  taxAmount: number
  totalAmount: number
  receiptCount: number
  openReceiptCount: number
  openReceiptAmount: number
  pendingCostCount: number
  diffReceiptCount: number
  diffAmount: number
  /** 区间红冲笔数（M82） */
  redCount: number
  /** 区间已红冲额 */
  redAmount: number
  /** 区间净票额 = 不含税合计 − 已红冲 */
  netAmount: number
}

export interface PurchaseInvoiceOpenReceipt {
  receiptId: number
  receiptNo: string
  arrivedAt: string
  supplierId: number | null
  supplierName: string | null
  payableAmount: number
  invoicedAmount: number
  openAmount: number
}

export interface PurchaseInvoiceOpenReceipts {
  totals: {
    receiptCount: number
    openAmount: number
    pendingCostCount: number
  }
  records: PurchaseInvoiceOpenReceipt[]
}

export interface PurchaseInvoiceCreateResult {
  invoiceId: number
  invoiceNo: string
  amount: number
  taxAmount: number
  totalAmount: number
  itemCount: number
}

export interface PurchaseInvoiceQuery {
  supplierId?: number
  status?: number
  from?: string
  to?: string
  keyword?: string
  pageNo?: number
  pageSize?: number
}

export interface PurchaseInvoicePage {
  total: number
  records: PurchaseInvoiceRow[]
}

/** 发票台账：默认含已作废（status 2），金额统计只算有效的。 */
export function adminPurchaseInvoiceList(params: PurchaseInvoiceQuery = {}): Promise<PurchaseInvoicePage> {
  return api.get('/admin/purchase-invoices', { params }) as any
}

/** 台账汇总：区间内有效发票 + 全量待开票口径（from 缺省本月 1 日、to 缺省今天）。 */
export function adminPurchaseInvoiceSummary(params: { from?: string; to?: string } = {}): Promise<PurchaseInvoiceSummary> {
  return api.get('/admin/purchase-invoices/summary', { params }) as any
}

/** 可开票到货单：待开票额 > 0 的单，金额待补的不进清单。 */
export function adminPurchaseInvoiceOpenReceipts(
  params: { supplierId?: number; keyword?: string; limit?: number } = {},
): Promise<PurchaseInvoiceOpenReceipts> {
  return api.get('/admin/purchase-invoices/open-receipts', { params }) as any
}

/** 可付票对（M80）：一行 = 一张发票 × 一张到货单，payableNow 已由后端取两层上限的较小值。 */
export interface PurchaseInvoicePaymentOption {
  receiptId: number
  receiptNo: string
  arrivedAt: string
  supplierId: number | null
  supplierName: string | null
  invoiceId: number
  invoiceNo: string
  invoiceDate: string
  invoiceAmount: number
  paidAmount: number
  invoiceOpenAmount: number
  payableNow: number
}

export interface PurchaseInvoicePaymentOptions {
  records: PurchaseInvoicePaymentOption[]
}

export function adminPurchaseInvoicePaymentOptions(
  params: { supplierId?: number; keyword?: string; limit?: number } = {},
): Promise<PurchaseInvoicePaymentOptions> {
  return api.get('/admin/purchase-invoices/payment-options', { params }) as any
}

export function adminPurchaseInvoiceDetail(id: number): Promise<PurchaseInvoiceDetail> {
  return api.get(`/admin/purchase-invoices/${id}`) as any
}

/** 登记发票：金额服务端重算，逐单不超待开票额（容差 1 分）。 */
export function adminPurchaseInvoiceCreate(body: {
  supplierId: number
  invoiceNo: string
  invoiceDate: string
  taxRate: number
  remark?: string
  items: { receiptId: number; amount: number }[]
}): Promise<PurchaseInvoiceCreateResult> {
  return api.post('/admin/purchase-invoices', body) as any
}

/** 作废：1 → 2 条件更新，重复作废幂等返回详情。 */
export function adminPurchaseInvoiceVoid(id: number, body: { reason: string }): Promise<PurchaseInvoiceDetail> {
  return api.post(`/admin/purchase-invoices/${id}/void`, body) as any
}

/** 登记红字发票（M82）：逐行指定蓝字明细与红冲额，行额不得超该行可再冲额，头金额由服务端按行核对。 */
export function adminPurchaseInvoiceRed(
  id: number,
  body: {
    amount: number
    redInvoiceNo: string
    redDate?: string
    reason: string
    remark?: string
    items: { invoiceItemId: number; amount: number }[]
  },
): Promise<PurchaseInvoiceDetail> {
  return api.post(`/admin/purchase-invoices/${id}/red`, body) as any
}

/** 红冲记录（红冲日期倒序，带逐行明细）。 */
export function adminPurchaseInvoiceReds(id: number): Promise<PurchaseInvoiceRed[]> {
  return api.get(`/admin/purchase-invoices/${id}/reds`) as any
}

/** 台账 CSV 导出（14 列，M82 在 amount 后插入 redAmount / netAmount，不走 R<T>）。 */
export function exportPurchaseInvoiceCsv(params: PurchaseInvoiceQuery = {}): Promise<CsvFileResult> {
  const query: Record<string, string> = {}
  if (params.supplierId) query.supplierId = String(params.supplierId)
  if (params.status) query.status = String(params.status)
  if (params.from) query.from = params.from
  if (params.to) query.to = params.to
  if (params.keyword) query.keyword = params.keyword
  return downloadCsvExport('/api/admin/purchase-invoices/export', query)
}

// ---------- M83 GR/IR 差额溯源 ----------

/** 未开票余额的账龄四档：四档之和 = 未开票合计，后三档之和 = over30。 */
export interface GrIrTraceAging {
  d0to30: number | null
  d31to60: number | null
  d61to90: number | null
  d90plus: number | null
  /** 31 天以上合计（= M79 汇总里的 over30Amount） */
  over30: number | null
}

/** 逐供应商小计（未指定供应商恒排最后）。 */
export interface GrIrTraceSupplierLine {
  supplierId: number | null
  name: string
  payableAmount: number | null
  invoicedAmount: number | null
  openAmount: number | null
  overAmount: number | null
  receiptCount: number
  pendingCostCount: number
  over30Amount: number | null
}

/**
 * 差额溯源汇总（M83）。
 *
 * <p>五金额恒等式：`payable = covered + open`、`invoiced = covered + over`（逐单成立，合计也成立）。
 * 全部数字由逐到货单行累加，所以合计 = 行求和。
 */
export interface GrIrTraceSummary {
  from: string | null
  to: string | null
  payableAmount: number | null
  /** 净开票（票面 − 已红冲，不截断） */
  invoicedAmount: number | null
  /** 已被票覆盖 = Σ min(应付, 净开票)，等于 M79 汇总的已开票 */
  coveredAmount: number | null
  openAmount: number | null
  overAmount: number | null
  receiptCount: number
  openCount: number
  partialCount: number
  fullCount: number
  overCount: number
  pendingCostCount: number
  aging: GrIrTraceAging
  suppliers: GrIrTraceSupplierLine[]
}

/** 逐到货单一行。 */
export interface GrIrTraceRow {
  receiptId: number
  receiptNo: string
  arrivedAt: string | null
  supplierId: number | null
  supplierName: string | null
  payableAmount: number | null
  invoicedAmount: number | null
  coveredAmount: number | null
  openAmount: number | null
  overAmount: number | null
  invoiceCount: number
  redAmount: number | null
  ageDays: number
  /** 0 未开票 / 1 部分开票 / 2 已开满 / 3 超开票 / 4 金额待补 */
  status: number
  statusLabel: string
}

export interface GrIrTraceRows {
  rows: GrIrTraceRow[]
  total: number
  truncated: boolean
}

export interface GrIrTraceQuery {
  /** 供应商 ID；0 表示「未指定供应商」（不能当空值丢掉） */
  supplierId?: number
  from?: string
  to?: string
  keyword?: string
}

function grIrTraceParams(params: GrIrTraceQuery & { status?: number; limit?: number }): Record<string, string> {
  const query: Record<string, string> = {}
  if (params.supplierId !== undefined && params.supplierId !== null) {
    query.supplierId = String(params.supplierId)
  }
  if (params.status !== undefined && params.status !== null) {
    query.status = String(params.status)
  }
  if (params.from) {
    query.from = params.from
  }
  if (params.to) {
    query.to = params.to
  }
  if (params.keyword) {
    query.keyword = params.keyword
  }
  if (params.limit !== undefined && params.limit !== null) {
    query.limit = String(params.limit)
  }
  return query
}

/** 汇总（五金额 + 五计数 + 账龄四档 + 逐供应商小计）。 */
export function adminGrIrTrace(params: GrIrTraceQuery = {}): Promise<GrIrTraceSummary> {
  return api.get('/admin/purchase-invoices/gr-ir', { params: grIrTraceParams(params) }) as any
}

/** 明细（status 在服务层筛，limit 默认 500 / 上限 2000）。 */
export function adminGrIrTraceRows(
  params: GrIrTraceQuery & { status?: number; limit?: number } = {},
): Promise<GrIrTraceRows> {
  return api.get('/admin/purchase-invoices/gr-ir/rows', { params: grIrTraceParams(params) }) as any
}

/** 导出 12 列 CSV（缺价单金额为空串；不走 R<T>）。 */
export function exportGrIrTraceCsv(params: GrIrTraceQuery & { status?: number } = {}): Promise<CsvFileResult> {
  return downloadCsvExport('/api/admin/purchase-invoices/gr-ir/export', grIrTraceParams(params))
}

// ---------------------------------------------------------------- 订单开票（M78）

/** 申请状态：0 待开票 / 1 已开票 / 2 已驳回 / 3 已撤销（后两个是终态，可重新申请）。 */
export type OrderInvoiceStatus = 0 | 1 | 2 | 3

export interface OrderInvoiceRow {
  id: number
  orderId: number
  orderNo: string
  titleType: number
  titleTypeLabel: string
  title: string
  taxNo: string | null
  email: string
  invoiceType: number
  invoiceTypeLabel: string
  amount: number
  status: OrderInvoiceStatus
  statusLabel: string
  invoiceNo: string | null
  invoiceUrl: string | null
  issuedAt: string | null
  issuedBy: string | null
  rejectReason: string | null
  rejectedAt: string | null
  rejectedBy: string | null
  canceledAt: string | null
  remark: string | null
  createdAt: string
  /** 订单退款合计（商品 + 运费），M81 红冲额度的上半边 */
  refundedTotal: number
  /** 已红冲累计 */
  redAmount: number
  /** 剩余可红冲 = max(min(票面, 退款合计) − 已红冲, 0) */
  redRemain: number
  /** 票维度红冲状态：1 无需 / 2 待红冲 / 3 已红冲（派生，不落库） */
  redStatus: number
  redStatusLabel: string
}

/** 一条红冲登记（M81）：不可撤销、不可删除。 */
export interface OrderInvoiceRedView {
  id: number
  redNo: string
  invoiceId: number
  orderId: number
  orderNo: string
  invoiceNo: string | null
  amount: number
  redInvoiceNo: string
  redDate: string
  reason: string
  createdBy: string | null
  createdAt: string
}

/** 登记红冲的结果：本次冲了多少、累计冲了多少、还剩多少。 */
export interface OrderInvoiceRedResult {
  redId: number
  redNo: string
  amount: number
  redAmount: number
  redRemain: number
  redStatus: number
  redStatusLabel: string
}

/** 管理端详情：申请 + 订单四金额 + **此刻**可开票额（与 amount 不一致说明申请后发生了退款）+ 红冲记录。 */
export interface OrderInvoiceDetail {
  invoice: OrderInvoiceRow
  payAmount: number | null
  refundedAmount: number | null
  refundedFreight: number | null
  /** 退款合计（商品 + 运费），红冲口径 */
  refundedTotal: number
  payable: number
  orderStatus: number
  orderStatusLabel: string
  reds: OrderInvoiceRedView[]
}

export interface OrderInvoiceSummary {
  pendingCount: number
  pendingAmount: number
  issuedCount: number
  issuedAmount: number
  rejectedCount: number
  /** 待红冲张数（全量）：已开票且「退款合计 − 已红冲」还有余额 */
  pendingRedCount: number
  /** 区间红冲额（按红冲日期归集） */
  redAmount: number
}

export interface OrderInvoiceQuery {
  status?: number
  keyword?: string
  from?: string
  to?: string
  pageNo?: number
  pageSize?: number
}

export interface OrderInvoicePage {
  total: number
  records: OrderInvoiceRow[]
}

/** 管理端台账：倒序，keyword 同时匹配订单号 / 抬头 / 发票号。 */
export function adminOrderInvoiceList(params: OrderInvoiceQuery = {}): Promise<OrderInvoicePage> {
  return api.get('/admin/order-invoices', { params }) as any
}

/** KPI：待开票看全量，已开票 / 已驳回只算区间内创建的申请。 */
export function adminOrderInvoiceSummary(params: { from?: string; to?: string } = {}): Promise<OrderInvoiceSummary> {
  return api.get('/admin/order-invoices/summary', { params }) as any
}

export function adminOrderInvoiceDetail(id: number): Promise<OrderInvoiceDetail> {
  return api.get(`/admin/order-invoices/${id}`) as any
}

/** 开票：金额服务端重算比对，不一致直接拒绝（409 之外一律 code 1000 中文文案）。 */
export function adminOrderInvoiceIssue(
  id: number,
  body: { invoiceNo: string; invoiceType?: number; issuedAt?: string; invoiceUrl?: string },
): Promise<OrderInvoiceRow> {
  return api.post(`/admin/order-invoices/${id}/issue`, body) as any
}

/** 驳回：原因 2~100 字，会展示给买家。 */
export function adminOrderInvoiceReject(id: number, body: { reason: string }): Promise<OrderInvoiceRow> {
  return api.post(`/admin/order-invoices/${id}/reject`, body) as any
}

/** 登记红冲（M81）：金额上限由服务端按退款与已红冲现算，超额直接拒。 */
export function adminOrderInvoiceRed(
  id: number,
  body: { amount: number; redInvoiceNo: string; redDate?: string; reason: string },
): Promise<OrderInvoiceRedResult> {
  return api.post(`/admin/order-invoices/${id}/red`, body) as any
}

/** 某张票的红冲记录（倒序，最多 50 条）。 */
export function adminOrderInvoiceReds(id: number): Promise<OrderInvoiceRedView[]> {
  return api.get(`/admin/order-invoices/${id}/reds`) as any
}

/** 台账 CSV 导出（14 列：票面后紧跟已红冲 / 剩余可红冲，不走 R<T>）。 */
export function exportOrderInvoiceCsv(params: OrderInvoiceQuery = {}): Promise<CsvFileResult> {
  const query: Record<string, string> = {}
  if (params.status !== undefined) query.status = String(params.status)
  if (params.from) query.from = params.from
  if (params.to) query.to = params.to
  if (params.keyword) query.keyword = params.keyword
  return downloadCsvExport('/api/admin/order-invoices/export', query)
}

// ---------- 售后归因（M87） ----------

/** 原因分布行：未分类为 code='' + name='未分类'，恒排最后。 */
export interface RefundAnalysisReason {
  code: string
  name: string
  qty: number
  amount: number
  count: number
  skuCount: number
  ratio: number | null
}

/** 归因概览：refundAmount 是单头实退金额（换货 0），skuAmount 是明细商品金额。 */
export interface RefundAnalysisSummary {
  from: string
  to: string
  refundCount: number
  refundQty: number
  refundAmount: number
  skuAmount: number
  amountGap: number
  skuCount: number
  exchangeQty: number
  unclassifiedCount: number
  reasons: RefundAnalysisReason[]
}

/** SKU 排行行：amount 是商品金额口径（换货 0），topReason 取件数最多的原因。 */
export interface RefundAnalysisSkuRow {
  skuId: number
  skuNo: string
  skuName: string
  spuName: string
  supplierId: number
  supplierName: string
  qty: number
  amount: number
  count: number
  lastApplyTime: string
  topReason: string
  topReasonName: string
}

export interface RefundAnalysisSkuPage {
  rows: RefundAnalysisSkuRow[]
  total: number
  truncated: boolean
  amountTotal: number
}

/** 归因接口公共查询：区间 + 类型 + 原因（`reasonCode` 传 `UNCLASSIFIED` 只看未分类）。 */
export interface RefundAnalysisQuery {
  from: string
  to: string
  type?: number | string
  reasonCode?: string
}

/** SKU 排行查询：在公共查询之上加关键字与条数。 */
export interface RefundAnalysisSkuQuery extends RefundAnalysisQuery {
  keyword?: string
  limit?: number | string
}

/**
 * 售后归因概览：时间锚点是**申请时间**（apply_time，空则 created_at），与看板按退款到账时间的口径
 * 不可直接对比；只计入 0/1/4/5/6/7/8，已拒绝 / 已撤销 / 已超时关闭不计。
 */
export function adminRefundAnalysisSummary(
  params: RefundAnalysisQuery,
): Promise<RefundAnalysisSummary> {
  return api.get('/admin/refund-analysis/summary', { params }) as any
}

/** SKU 售后排行：件数 desc → 金额 desc → skuId asc；amountTotal 不受 keyword/limit 影响。 */
export function adminRefundAnalysisSkus(
  params: RefundAnalysisSkuQuery,
): Promise<RefundAnalysisSkuPage> {
  return api.get('/admin/refund-analysis/skus', { params }) as any
}

/** 原因 × SKU 明细 CSV（9 列，UTF-8 BOM）；走裸 axios 二进制通道。 */
export function exportRefundAnalysisCsv(
  params: RefundAnalysisQuery,
): Promise<CsvFileResult> {
  // 导出端点只收 from / to / type / reasonCode，且一律字符串拼接进查询串
  const query: Record<string, string> = { from: params.from, to: params.to }
  const type = params.type === null || params.type === undefined ? '' : String(params.type).trim()
  if (type) query.type = type
  const reasonCode = (params.reasonCode || '').trim()
  if (reasonCode) query.reasonCode = reasonCode
  return downloadCsvExport('/api/admin/refund-analysis/export', query)
}

// ---------------------------------------------------------------------------
// M88 定时任务运行台账
// ---------------------------------------------------------------------------

/** 任务卡：最近一次执行快照 + 累计计数（hasRun=false 时其余字段为 null / 0）。 */
export interface JobRunCard {
  taskCode: string
  taskName: string
  /** 1 逐店铺 / 2 全局 */
  scope: number
  hasRun: boolean
  lastTriggerType: number | null
  lastStatus: number | null
  lastStartedAt: string | null
  lastFinishedAt: string | null
  lastDurationMs: number | null
  lastTenantCount: number | null
  lastAffectedCount: number | null
  lastDetail: string | null
  lastError: string | null
  totalRuns: number
  failedRuns: number
  consecutiveFailures: number
  /** 成功率百分比；零次运行为 null */
  successRate: number | null
}

/** 近 N 天的流水统计：只含「手动 / 失败 / 有影响」的记录，不是执行次数。 */
export interface JobRunStats {
  days: number
  runs: number
  failures: number
  affected: number
}

export interface JobRunSummary {
  cards: JobRunCard[]
  stats: JobRunStats
  generatedAt: string
}

/** 一行流水。 */
export interface JobRunRow {
  id: number
  taskCode: string
  taskName: string
  triggerType: number
  status: number
  startedAt: string
  finishedAt: string | null
  durationMs: number
  tenantCount: number
  affectedCount: number
  detail: string | null
  error: string | null
  operator: string
}

/** 一次手动执行的结果（失败也是 200，status=3 且带 error）。 */
export interface JobRunResult {
  taskCode: string
  taskName: string
  triggerType: number
  status: number
  startedAt: string
  finishedAt: string
  durationMs: number
  tenantCount: number
  affectedCount: number
  detail: string | null
  error: string | null
}

export interface JobRunQuery {
  taskCode?: string
  status?: number | null
  triggerType?: number | null
  days: number
  pageNo: number
  pageSize: number
}

export interface JobRunPage {
  total: number
  records: JobRunRow[]
}

/** 概览：五张卡固定顺序（含 M92 一致性巡检），未跑过的任务也给空卡。 */
export function adminJobRunsSummary(days: number): Promise<JobRunSummary> {
  return api.get('/admin/job-runs/summary', { params: { days } }) as any
}

/** 流水分页：只含有事记录；taskCode 未知由后端报「未知的任务编码」。 */
export function adminJobRuns(params: JobRunQuery): Promise<JobRunPage> {
  return api.get('/admin/job-runs', { params }) as any
}

/**
 * 手动执行一次：逐店铺任务只跑当前店铺；店铺到期停用是全局任务，仅平台超管可触发（403）。
 * 任务正在执行中会报「任务正在执行中，请稍后重试」。
 */
export function runJobOnce(taskCode: string): Promise<JobRunResult> {
  return api.post(`/admin/job-runs/${encodeURIComponent(taskCode)}/run`) as any
}

/** 流水 CSV（10 列，UTF-8 BOM）；走裸 axios 二进制通道。 */
export function exportJobRunsCsv(params: JobRunQuery): Promise<CsvFileResult> {
  const query: Record<string, string> = {
    days: String(params.days),
  }
  if (params.taskCode) query.taskCode = params.taskCode
  if (params.status) query.status = String(params.status)
  if (params.triggerType) query.triggerType = String(params.triggerType)
  return downloadCsvExport('/api/admin/job-runs/export', query)
}

// ---------------------------------------------------------------------------
// M89 管理端操作审计
// ---------------------------------------------------------------------------

/** 一行操作留痕。`moduleName` 由后端 `OperModules` 现查，前端不维护第二份映射。 */
export interface OperLogRow {
  id: number
  module: string
  moduleName: string
  action: string
  actionName: string
  operatorId: number | null
  operatorName: string
  role: string
  targetType: string | null
  targetId: number | null
  targetNo: string | null
  summary: string
  detail: string | null
  requestUri: string | null
  httpMethod: string | null
  /** 1 成功 / 0 失败 */
  status: number
  errorMsg: string | null
  costMs: number
  createdAt: string
}

/** 模块分布（只列有数据的模块，次数降序）。 */
export interface OperLogModuleStat {
  module: string
  moduleName: string
  count: number
  failed: number
}

/** 操作人排行（前 5）。 */
export interface OperLogOperatorStat {
  operatorName: string
  count: number
  failed: number
}

export interface OperLogSummary {
  days: number
  total: number
  failed: number
  operators: number
  todayTotal: number
  byModule: OperLogModuleStat[]
  topOperators: OperLogOperatorStat[]
  generatedAt: string
}

/** 动作清单的一行（区间内出现过的动作 + 次数）。 */
export interface OperLogAction {
  module: string
  moduleName: string
  action: string
  actionName: string
  targetType: string | null
  count: number
}

export interface OperLogQuery {
  module?: string
  action?: string
  operator?: string
  targetType?: string
  targetNo?: string
  keyword?: string
  status?: number | null
  days: number
  pageNo: number
  pageSize: number
}

export interface OperLogPage {
  total: number
  records: OperLogRow[]
}

/** 概览：五数 + 模块分布 + 操作人排行；days 只认 1/7/30/90，非法回落 7。 */
export function adminOperLogSummary(days: number): Promise<OperLogSummary> {
  return api.get('/admin/oper-logs/summary', { params: { days } }) as any
}

/** 审计分页：按操作时间倒序；未知筛选值视为不筛选（不报错）。 */
export function adminOperLogs(params: OperLogQuery): Promise<OperLogPage> {
  return api.get('/admin/oper-logs', { params }) as any
}

/** 动作清单：筛选下拉的数据源，也是「我们在审哪些动作」的出口。 */
export function adminOperLogActions(days: number): Promise<OperLogAction[]> {
  return api.get('/admin/oper-logs/actions', { params: { days } }) as any
}

/** 审计 CSV（12 列，UTF-8 BOM）；超 20000 行由后端拒绝。走裸 axios 二进制通道。 */
export function exportOperLogsCsv(params: OperLogQuery): Promise<CsvFileResult> {
  const query: Record<string, string> = { days: String(params.days) }
  if (params.module) query.module = params.module
  if (params.action) query.action = params.action
  if (params.operator) query.operator = params.operator
  if (params.targetType) query.targetType = params.targetType
  if (params.targetNo) query.targetNo = params.targetNo
  if (params.keyword) query.keyword = params.keyword
  if (params.status === 0 || params.status === 1) query.status = String(params.status)
  return downloadCsvExport('/api/admin/oper-logs/export', query)
}

/** 一致性巡检的一项清单（M92）：口径、级别、去哪修都来自后端，页面不自己拼。 */
export interface ConsistencyItem {
  code: string
  title: string
  domain: string
  domainLabel: string
  severity: number
  severityLabel: string
  description: string
  hint: string
}

/** 单项结果：`count` 为 null 表示这一项 SQL 执行失败（看 error）。 */
export interface ConsistencyCheck extends ConsistencyItem {
  count: number | null
  samples: Record<string, unknown>[]
  error: string | null
}

export interface ConsistencyReport {
  ranAt: string
  elapsedMs: number
  total: number
  passed: number
  violated: number
  failed: number
  items: ConsistencyCheck[]
}

/** 巡检清单（15 项，零 DDL 的代码常量）：页面首次进入时拉一次即可。 */
export function adminConsistencyItems(): Promise<ConsistencyItem[]> {
  return api.get('/admin/consistency/items') as any
}

/** 跑一遍巡检；`codes` 省略即全跑。只读、不修数据，重复跑结果一致。 */
export function adminConsistencyRun(codes?: string[]): Promise<ConsistencyReport> {
  return api.post('/admin/consistency/run', codes && codes.length ? { codes } : {}) as any
}

/** 站内通知台账一行（M93）：收件会员的手机号 / 昵称由 member 模块装配。 */
export interface AdminNoticeRow {
  id: number
  memberId: number | null
  memberName: string | null
  memberPhone: string | null
  category: number
  type: string
  typeName: string
  title: string
  content: string
  bizType: string | null
  bizNo: string | null
  read: boolean
  readAt: string | null
  createdAt: string
}

export interface AdminNoticeSummary {
  days: number
  total: number
  unread: number
  readRate: string
  members: number
}

export interface AdminNoticeQuery {
  memberId?: number | null
  memberKeyword?: string
  type?: string
  bizNo?: string
  read?: number | null
  days: number
  pageNo: number
  pageSize: number
}

export interface AdminNoticePage {
  total: number
  records: AdminNoticeRow[]
}

/** 概览：窗口内总数 / 未读 / 已读率（一位小数）/ 收件人数；days 只认 1/7/30/90。 */
export function adminNoticeSummary(days: number): Promise<AdminNoticeSummary> {
  return api.get('/admin/notices/summary', { params: { days } }) as any
}

/** 台账分页：按时间倒序；关键字搜不到会员时后端返回空页（不退化成全量）。 */
export function adminNotices(params: AdminNoticeQuery): Promise<AdminNoticePage> {
  return api.get('/admin/notices', { params }) as any
}

// ---------------------------------------------------------------- 商品咨询（M94）

export interface AdminConsultRow {
  id: number
  consultNo: string
  spuId: number
  spuName: string
  skuId?: number | null
  memberId: number
  memberName: string
  /** 手机号后 4 位：同名昵称时用来区分人，空表示会员没有手机号 */
  memberPhoneTail?: string | null
  question: string
  status: number
  statusName: string
  replyContent?: string | null
  repliedAt?: string | null
  repliedBy?: string | null
  createdAt: string
}

export interface AdminConsultSummary {
  days: number
  total: number
  pending: number
  replied: number
  closed: number
  /** 已回复 / 总数 × 100，一位小数字符串 */
  replyRate: string
  /** 已回复行的平均回复时长（小时，一位小数）；没有已回复的为 null */
  avgReplyHours?: string | null
}

export interface AdminConsultQuery {
  status?: number | null
  spuId?: number | null
  keyword?: string
  days: number
  pageNo: number
  pageSize: number
}

export interface AdminConsultPage {
  total: number
  records: AdminConsultRow[]
}

/** 咨询区间汇总；days 只认 1/7/30/90，非法由后端回落到默认（列表 7、汇总 30）。 */
export function adminConsultSummary(days: number): Promise<AdminConsultSummary> {
  return api.get('/admin/consults/summary', { params: { days } }) as any
}

/** 咨询台账分页：按提问时间倒序。 */
export function adminConsults(params: AdminConsultQuery): Promise<AdminConsultPage> {
  return api.get('/admin/consults', { params }) as any
}

/** 回复咨询：只对 status=0 生效，已回复的幂等返回当前单且不重发通知。 */
export function adminConsultReply(id: number, content: string): Promise<AdminConsultRow> {
  return api.post(`/admin/consults/${id}/reply`, { content }) as any
}

/** 关闭咨询：待回复与已回复都能关，已关闭再关幂等返回。 */
export function adminConsultClose(id: number): Promise<AdminConsultRow> {
  return api.post(`/admin/consults/${id}/close`) as any
}
