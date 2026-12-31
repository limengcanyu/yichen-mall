/**
 * GR/IR 差额溯源（M83）的展示与算术纯函数。
 *
 * <p>四条口径：
 * <ol>
 *   <li><b>五个金额只由后端给</b>：应付 / 净开票 / 已被票覆盖 / 未开票 / 超开票都由服务端逐单算好，
 *       前端只负责展示与对账（{@link identityGapOf} 拿来做「两恒等式」自检，不参与渲染取值）；</li>
 *   <li><b>账龄只看未开票余额</b>：只有 {@code open > 0} 的行才进桶，四档之和 = 未开票合计，
 *       后三档之和 = 汇总里的 {@code over30}；</li>
 *   <li><b>缺价单不算钱</b>：{@code payableAmount} 为 null 表示到货行缺成本价，金额类格子一律「—」，
 *       不能被渲染成 0（那是「免费到货」，不是「待补」）；</li>
 *   <li><b>未指定供应商是一等分组</b>：{@code supplierId} 为 null（或传 0 查询）时组名固定
 *       「未指定供应商」，与 M60 供应商对账、M79 应付台账同一说法。</li>
 * </ol>
 */
import type { GrIrTraceAging, GrIrTraceSummary } from '../api'
import { formatMoney } from './purchaseAmount'

/** 状态（与后端 GrIrTraceViews 同值）：0 未开票 / 1 部分 / 2 已开满 / 3 超开 / 4 金额待补。 */
export const GR_IR_UNINVOICED = 0
export const GR_IR_PARTIAL = 1
export const GR_IR_FULL = 2
export const GR_IR_OVER = 3
export const GR_IR_PENDING_COST = 4

/** 未指定供应商的查询值与展示名（与后端 supplierId=0 同口径）。 */
export const GR_IR_UNSPECIFIED_ID = 0
export const GR_IR_UNSPECIFIED_NAME = '未指定供应商'

export interface GrIrStatusOption {
  value: number
  label: string
}

/** 状态筛选下拉（含「全部」-1，与 M79 应付台账同一写法）。 */
export const GR_IR_STATUS_OPTIONS: GrIrStatusOption[] = [
  { value: -1, label: '全部状态' },
  { value: GR_IR_UNINVOICED, label: '未开票' },
  { value: GR_IR_PARTIAL, label: '部分开票' },
  { value: GR_IR_FULL, label: '已开满' },
  { value: GR_IR_OVER, label: '超开票' },
  { value: GR_IR_PENDING_COST, label: '金额待补' },
]

/** 状态文案（后端也下发 statusLabel，这里给本地兜底与测试用）。 */
export function statusLabelOf(status: number | null | undefined): string {
  switch (status) {
    case GR_IR_UNINVOICED:
      return '未开票'
    case GR_IR_PARTIAL:
      return '部分开票'
    case GR_IR_FULL:
      return '已开满'
    case GR_IR_OVER:
      return '超开票'
    case GR_IR_PENDING_COST:
      return '金额待补'
    default:
      return '未知'
  }
}

/** 状态配色：未开票蓝、部分黄、已开满绿、超开红、缺价红（缺价要先去维护成本价）。 */
export function statusTagTypeOf(status: number | null | undefined): 'info' | 'warning' | 'success' | 'danger' {
  switch (status) {
    case GR_IR_FULL:
      return 'success'
    case GR_IR_PARTIAL:
      return 'warning'
    case GR_IR_OVER:
    case GR_IR_PENDING_COST:
      return 'danger'
    default:
      return 'info'
  }
}

/** 账龄天数 → 桶键。负数与空值按 0 天（时钟回拨/造数）。 */
export function ageBucketOf(days: number | null | undefined): keyof GrIrTraceAging {
  const age = days === null || days === undefined || Number.isNaN(days) || days < 0 ? 0 : days
  if (age <= 30) {
    return 'd0to30'
  }
  if (age <= 60) {
    return 'd31to60'
  }
  return age <= 90 ? 'd61to90' : 'd90plus'
}

/** 账龄桶的显示名（表格里跟在天数后面）。 */
export function ageBucketLabelOf(days: number | null | undefined): string {
  const bucket = ageBucketOf(days)
  if (bucket === 'd0to30') {
    return '≤30 天'
  }
  if (bucket === 'd31to60') {
    return '31~60 天'
  }
  return bucket === 'd61to90' ? '61~90 天' : '90 天以上'
}

/** 账龄四档（按 ≤30 / 31~60 / 61~90 / >90 顺序，供条形图渲染）。 */
export const GR_IR_AGING_META: { key: keyof GrIrTraceAging; label: string; tone: string }[] = [
  { key: 'd0to30', label: '≤30 天', tone: 'fresh' },
  { key: 'd31to60', label: '31~60 天', tone: 'warm' },
  { key: 'd61to90', label: '61~90 天', tone: 'hot' },
  { key: 'd90plus', label: '90 天以上', tone: 'stale' },
]

export interface AgingSegmentOf {
  key: keyof GrIrTraceAging
  label: string
  amount: number
  /** 占未开票合计的百分比（保留两位小数，0~100） */
  percent: number
  text: string
  tone: string
}

/** 四档之和 = 未开票合计（页面拿它和 KPI 对账）。 */
export function sumAgingOf(aging: GrIrTraceAging | null | undefined): number {
  if (!aging) {
    return 0
  }
  return (aging.d0to30 ?? 0) + (aging.d31to60 ?? 0) + (aging.d61to90 ?? 0) + (aging.d90plus ?? 0)
}

/** 百分比：分母 ≤ 0 时返回 0（避免 NaN 把条宽写成「NaN%」）。 */
export function agingPercentOf(part: number | null | undefined, total: number | null | undefined): number {
  const p = part ?? 0
  const t = total ?? 0
  if (t <= 0) {
    return 0
  }
  return Math.round((p / t) * 10000) / 100
}

/** 账龄条分段（零金额段保留，方便「某档为 0」也能看到标签与占比 0%）。 */
export function agingSegmentsOf(aging: GrIrTraceAging | null | undefined): AgingSegmentOf[] {
  const total = sumAgingOf(aging)
  return GR_IR_AGING_META.map(meta => {
    const amount = aging?.[meta.key] ?? 0
    return {
      key: meta.key,
      label: meta.label,
      amount,
      percent: agingPercentOf(amount, total),
      text: moneyText(amount),
      tone: meta.tone,
    }
  })
}

/** 金额文本：空值「—」，否则 ¥x.xx（缺价单的金额不能变 0.00）。 */
export function moneyText(value: number | null | undefined): string {
  const text = formatMoney(value)
  return text === '—' ? text : `¥${text}`
}

/** 行上的供应商名：未指定固定「未指定供应商」。 */
export function supplierTextOf(
  row: { supplierId?: number | null; supplierName?: string | null } | null | undefined,
): string {
  if (!row) {
    return GR_IR_UNSPECIFIED_NAME
  }
  if (row.supplierId === null || row.supplierId === undefined) {
    return GR_IR_UNSPECIFIED_NAME
  }
  return row.supplierName && row.supplierName.trim() !== '' ? row.supplierName : '—'
}

/** 供应商筛选值：null/undefined 不过滤，0 是「未指定供应商」（必须原样传下去）。 */
export function supplierParamOf(supplierId: number | null | undefined): number | undefined {
  if (supplierId === null || supplierId === undefined) {
    return undefined
  }
  return supplierId
}

/** 状态筛选值：-1 / 空 不过滤，其余原样传（0 是「未开票」，不能被当空值丢掉）。 */
export function statusParamOf(status: number | null | undefined): number | undefined {
  if (status === null || status === undefined || status === -1) {
    return undefined
  }
  return status
}

/** 导出 CSV 的列名（12 列，与后端 export 严格一致，e2e 拿它对齐表头）。 */
export function csvHeaderOf(): string {
  return (
    'receiptNo,arrivedAt,supplierName,payableAmount,invoicedAmount,openAmount,' +
    'overAmount,invoiceCount,redAmount,ageDays,status,statusLabel'
  )
}

/** 恒等式自检：返回两式的差额（单位元，保留两位），`[0, 0]` 才说明前后端口径一致。 */
export function identityGapOf(summary: GrIrTraceSummary | null | undefined): [number, number] {
  if (!summary) {
    return [0, 0]
  }
  const payable = summary.payableAmount ?? 0
  const invoiced = summary.invoicedAmount ?? 0
  const covered = summary.coveredAmount ?? 0
  const open = summary.openAmount ?? 0
  const over = summary.overAmount ?? 0
  const round2 = (value: number) => Math.round(value * 100) / 100
  return [round2(payable - covered - open), round2(invoiced - covered - over)]
}

/** 供应商小计与合计的差额：[应付, 未开票, 超开票] 三项，`[0,0,0]` 才说明「合计 = 行求和」。 */
export function supplierGapOf(summary: GrIrTraceSummary | null | undefined): [number, number, number] {
  if (!summary) {
    return [0, 0, 0]
  }
  const round2 = (value: number) => Math.round(value * 100) / 100
  const sum = summary.suppliers.reduce(
    (acc, line) => {
      acc[0] += line.payableAmount ?? 0
      acc[1] += line.openAmount ?? 0
      acc[2] += line.overAmount ?? 0
      return acc
    },
    [0, 0, 0],
  )
  return [
    round2((summary.payableAmount ?? 0) - sum[0]),
    round2((summary.openAmount ?? 0) - sum[1]),
    round2((summary.overAmount ?? 0) - sum[2]),
  ]
}

/** 窗口文案：两端都没给就是「不限到货时间」。 */
export function rangeTextOf(from: string | null | undefined, to: string | null | undefined): string {
  if (!from && !to) {
    return '不限到货时间'
  }
  if (from && to) {
    return `${from} ~ ${to}`
  }
  return from ? `${from} 起` : `截至 ${to}`
}
