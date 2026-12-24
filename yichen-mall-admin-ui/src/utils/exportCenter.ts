/**
 * 数据导出中心（M52/M53）的前端纯逻辑。
 *
 * 后端口径：三个导出端点都直接返回 text/csv 附件（带 UTF-8 BOM），不走 `R<T>` 包装；
 * 但业务错误（超 5000 行、起止日期倒挂）仍是 HTTP 200 + JSON。所以下载后**必须先看
 * Content-Type**：是 json 就把 blob 读成文本解 `msg`，不能直接把 JSON 存成 .csv。
 */

export type ExportReportKey = 'orders' | 'settlements' | 'orderItems'

/** 一次导出的行数上限，与后端 `ExportService.MAX_ROWS` 一致。 */
export const MAX_EXPORT_ROWS = 5000

export interface ExportReportMeta {
  key: ExportReportKey
  title: string
  /** 一句话说清这张表是什么 */
  desc: string
  /** 后端下载端点（裸 axios 需要全路径） */
  path: string
  /** 后端没给 Content-Disposition 时的兜底文件名前缀 */
  prefix: string
  /** 是否支持按订单号筛选 */
  hasOrderNo: boolean
  /** 日期筛选项的标签前缀，界面上拼成「下单日期从 / 到」 */
  dateLabel: string
  /** 状态码 → 中文，键是数字码 */
  statusLabels: Record<number, string>
  /** 列数提示，界面上直接给运营看 */
  columnCount: number
  /** 列口径说明，界面上直接读给运营看 */
  tips: string[]
}

export const EXPORT_REPORTS: ExportReportMeta[] = [
  {
    key: 'orders',
    title: '订单流水',
    desc: '一行一单，含金额拆解、状态与发货信息；不含明细行',
    path: '/api/admin/orders/export',
    prefix: 'orders',
    hasOrderNo: true,
    dateLabel: '下单日期',
    columnCount: 17,
    tips: [
      '一行一单，按订单创建时间正序（早的在上）；不含商品明细行与件数',
      '7 个金额列都是两位小数：商品额 / 活动减免 / 券 / 积分折算 / 运费 / 实付 / 已退',
      'pointsUsed 是积分数（100 分抵 1 元），pointsAmount 才是折算成钱的金额',
      '状态给两列：status 是数字码，statusLabel 是管理端口径中文（1 = 待发货）',
      '不导出手机号与收货人：CSV 一旦落盘就脱离权限控制，管理端列表本身也不下发手机号',
    ],
    statusLabels: {
      0: '待支付',
      1: '待发货',
      2: '已发货',
      3: '已完成',
      4: '已取消',
      5: '退款中',
      6: '已退款',
    },
  },
  {
    key: 'settlements',
    title: '结算单',
    desc: '一行一单，含 GMV、退款、净额、佣金与应结金额',
    path: '/api/admin/settlements/export',
    prefix: 'settlements',
    hasOrderNo: false,
    dateLabel: '结算开始日期',
    columnCount: 15,
    tips: [
      '一行一结算单，按区间开始日期倒序（最近的在上）',
      'gmv 按 pay_time 归集含运费，netGmv = max(gmv − refundAmount, 0)',
      'commissionRate 是四位小数（0.0500），settleAmount = netGmv − commissionAmount',
      '已作废的单也在结果里，靠 statusLabel 区分；作废后同区间可重新生成',
    ],
    statusLabels: { 0: '待确认', 1: '已确认', 2: '已作废' },
  },
  {
    key: 'orderItems',
    title: '订单明细',
    desc: '一行一条商品明细，含 SKU 编码与退款件数',
    path: '/api/admin/orders/items/export',
    prefix: 'order-items',
    hasOrderNo: true,
    dateLabel: '下单日期',
    columnCount: 19,
    tips: [
      '一行一条订单明细（一个 SKU 一行），同一单的明细相邻，按订单 id、明细 id 正序',
      '订单级字段（状态 / 用户 / 时间 / 实付 / 已退）每行重复，可直接做透视与分品类汇总',
      'skuNo 与 spuName 取商品主数据当前值（商品下线也能读到编码），skuName 是下单时快照，两者可能不同',
      'lineAmount = skuPrice × quantity；refundedQuantity 只算已完成的售后单，申请中被拒或撤销的不计',
      '上限按明细行算（5000 行），一单多件时会比订单表更早触顶，建议先按状态或日期缩小范围',
    ],
    statusLabels: {
      0: '待支付',
      1: '待发货',
      2: '已发货',
      3: '已完成',
      4: '已取消',
      5: '退款中',
      6: '已退款',
    },
  },
]

export interface ExportFilters {
  status: number | null
  orderNo: string
  from: string
  to: string
}

export function emptyFilters(): ExportFilters {
  return { status: null, orderNo: '', from: '', to: '' }
}

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/

/**
 * 导出前本地校验：返回错误文案，通过返回 null。
 * 后端也会校验（起止倒挂、非法状态），本地先拦一道省一次下载。
 */
export function validateFilters(filters: ExportFilters): string | null {
  if (filters.from && !DATE_RE.test(filters.from)) {
    return '开始日期格式应为 yyyy-MM-dd'
  }
  if (filters.to && !DATE_RE.test(filters.to)) {
    return '结束日期格式应为 yyyy-MM-dd'
  }
  if (filters.from && filters.to && filters.from > filters.to) {
    return '开始日期不能晚于结束日期'
  }
  if (filters.orderNo.trim().length > 32) {
    return '订单号最多 32 个字符'
  }
  return null
}

/** 组装查询参数：只带非空项，空串不发给后端。 */
export function buildQuery(report: ExportReportMeta, filters: ExportFilters): Record<string, string> {
  const params: Record<string, string> = {}
  if (filters.status !== null) {
    params.status = String(filters.status)
  }
  const orderNo = filters.orderNo.trim()
  if (report.hasOrderNo && orderNo) {
    params.orderNo = orderNo
  }
  if (filters.from) {
    params.from = filters.from
  }
  if (filters.to) {
    params.to = filters.to
  }
  return params
}

/** 兜底文件名：`orders-20261224-1756.csv`（后端没给 Content-Disposition 时用）。 */
export function fallbackCsvName(report: ExportReportMeta, now: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  const date = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}`
  const time = `${pad(now.getHours())}${pad(now.getMinutes())}`
  return `${report.prefix}-${date}-${time}.csv`
}

/** 响应是不是 JSON（业务错误），而不是 CSV 文件。 */
export function isJsonBlob(blob: Blob): boolean {
  return (blob.type || '').toLowerCase().includes('json')
}

/** 从 JSON 错误响应里取 `msg`；解析不出来给兜底文案。 */
export async function readBlobError(blob: Blob, fallback = '导出失败，请稍后再试'): Promise<string> {
  try {
    const text = await blob.text()
    const parsed = JSON.parse(text) as { msg?: string }
    return parsed.msg || fallback
  } catch {
    return fallback
  }
}

/** 已选条件的一句话回显，例如「待发货 · 2026-12-01 ~ 2026-12-24」。 */
export function filterSummary(report: ExportReportMeta, filters: ExportFilters): string {
  const parts: string[] = []
  if (filters.status !== null) {
    parts.push(report.statusLabels[filters.status] || `状态 ${filters.status}`)
  }
  const orderNo = filters.orderNo.trim()
  if (report.hasOrderNo && orderNo) {
    parts.push(`订单号含「${orderNo}」`)
  }
  if (filters.from && filters.to) {
    parts.push(`${filters.from} ~ ${filters.to}`)
  } else if (filters.from) {
    parts.push(`${filters.from} 起`)
  } else if (filters.to) {
    parts.push(`截至 ${filters.to}`)
  }
  return parts.length ? parts.join(' · ') : '全部数据'
}
