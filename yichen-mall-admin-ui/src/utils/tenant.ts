/**
 * 多店铺（租户）的纯展示逻辑（M39）。
 *
 * 口径：初始化结果由后端给出「类别 → 新建条数」与「跳过类别」，前端只负责转文案与求和，
 * 不推测哪些主数据「应该有」。店铺状态与到期是两件事：停用是运营动作，过期是时间事实。
 */

/** 店铺列表项（与后端 TenantView 对齐）。 */
export interface TenantItem {
  id: number
  code: string
  name: string
  contact?: string | null
  phone?: string | null
  status: number
  expireAt?: string | null
  remark?: string | null
  createdAt?: string | null
  /** 平台自营（id = 0），不可停用 */
  platform: boolean
  /** 是否已有单店主数据（以运费规则存在判定） */
  initialized: boolean
  /** 是否已过到期时间（M42 起：过期即视为停用，登录与选店都会被拒） */
  expired: boolean
  /** 距到期剩余天数：长期为 null，已到期为 0，其余为向上取整的天数 */
  expireDaysLeft?: number | null
  /** 是否即将到期（未过期且剩余天数不超过提醒阈值，默认 30 天） */
  expiringSoon?: boolean
}

/** 登录后存在本地的店铺身份，用于顶栏店名与菜单可见性。 */
export interface TenantIdentity {
  id: number
  code: string
  name: string
}

export interface BootstrapResult {
  tenantId: number
  created: Record<string, number>
  skipped: string[]
}

/** 播种类别 → 中文名。顺序即面包屑展示顺序。 */
export const BOOTSTRAP_LABELS: Record<string, string> = {
  categories: '商品分类',
  freightRule: '运费规则',
  levels: '会员等级',
  signInRule: '签到规则',
  commentRewardRule: '评价奖励',
  refundReasons: '售后原因',
  promotion: '满减活动',
}

/** 播种类别的量词，拼「商品分类 3 条 / 会员等级 4 档」。 */
export const BOOTSTRAP_UNITS: Record<string, string> = {
  categories: '条',
  freightRule: '条',
  levels: '档',
  signInRule: '条',
  commentRewardRule: '条',
  refundReasons: '条',
  promotion: '条',
}

/** 未知类别回落原始 key，保证后端新增类别时前端不会漏显示。 */
export function bootstrapLabel(key: string): string {
  return BOOTSTRAP_LABELS[key] || key
}

/** 「本次新建」的总条数，用于提示「已初始化 21 项」。 */
export function bootstrapCreatedTotal(result: BootstrapResult | null | undefined): number {
  if (!result?.created) return 0
  return Object.values(result.created).reduce((sum, n) => sum + (Number(n) || 0), 0)
}

/** 每个新建类别一行文案，如「商品分类 3 条」。 */
export function bootstrapCreatedLines(result: BootstrapResult | null | undefined): string[] {
  if (!result?.created) return []
  return Object.entries(result.created).map(
    ([key, count]) => `${bootstrapLabel(key)} ${count} ${BOOTSTRAP_UNITS[key] || '条'}`,
  )
}

/** 被跳过类别一行文案，如「运费规则（已存在）」。 */
export function bootstrapSkippedLine(result: BootstrapResult | null | undefined): string {
  if (!result?.skipped?.length) return ''
  return result.skipped.map(bootstrapLabel).join('、')
}

/** 是否有实质性变更（全部跳过时为 false，界面提示「已是最新，无需重复初始化」）。 */
export function bootstrapChanged(result: BootstrapResult | null | undefined): boolean {
  return bootstrapCreatedTotal(result) > 0
}

export type TagType = 'success' | 'info' | 'warning' | 'danger'

/** 店铺状态标签：平台自营优先展示「平台自营」，过期优先于启用提示。 */
export function tenantStatusMeta(item: Pick<TenantItem, 'platform' | 'status' | 'expired'>): {
  label: string
  type: TagType
} {
  if (item.platform) return { label: '平台自营', type: 'success' }
  if (item.expired) return { label: '已过期', type: 'warning' }
  if (item.status === 1) return { label: '启用中', type: 'success' }
  return { label: '已停用', type: 'info' }
}

/** 到期列的补文文案：长期 / 已过期 / 还剩 N 天。 */
export function expireLeftText(item: Pick<TenantItem, 'expireAt' | 'expired' | 'expireDaysLeft'>): string {
  if (!item.expireAt) return '长期有效'
  if (item.expired) return '已过期'
  const left = Number(item.expireDaysLeft)
  if (!Number.isFinite(left) || left <= 0) return '今日到期'
  return `还剩 ${left} 天`
}

/** 到期列配色：长期中性、临期警示、已过期危险。 */
export function expireTone(
  item: Pick<TenantItem, 'expireAt' | 'expired' | 'expiringSoon'>,
): 'muted' | 'warn' | 'danger' {
  if (!item.expireAt) return 'muted'
  if (item.expired) return 'danger'
  return item.expiringSoon ? 'warn' : 'muted'
}

/** 续期快捷档位（天）。 */
export const RENEW_PRESETS: number[] = [30, 90, 365]

/** 续期天数上限，与服务端 3650 天一致。 */
export const RENEW_MAX_DAYS = 3650

/** 续期天数校验：返回错误文案，合法时返回空串。 */
export function renewDaysError(days: unknown): string {
  if (days === null || days === undefined || String(days).trim() === '') {
    return '请填写续期天数'
  }
  const n = Number(days)
  if (!Number.isFinite(n) || !Number.isInteger(n)) return '请填写整数天数'
  if (n < 1 || n > RENEW_MAX_DAYS) return `续期天数需在 1~${RENEW_MAX_DAYS} 天之间`
  return ''
}

/**
 * 续期后的到期时间预览（`YYYY-MM-DD HH:mm`）。
 *
 * 口径与后端一致：起算点取「原到期时间」与「现在」较晚者，已过期或无到期时间从此刻算。
 * 这里只做表单预览，落库一律以后端返回为准。
 */
export function renewPreview(expireAt: string | null | undefined, days: unknown, now = new Date()): string {
  const n = Number(days)
  if (!Number.isFinite(n) || n <= 0) return ''
  const base = expireAt ? new Date(String(expireAt).replace(' ', 'T')) : null
  const start = base && !Number.isNaN(base.getTime()) && base > now ? base : now
  const target = new Date(start.getTime() + n * 86400000)
  const pad = (v: number) => String(v).padStart(2, '0')
  return `${target.getFullYear()}-${pad(target.getMonth() + 1)}-${pad(target.getDate())} ${pad(
    target.getHours(),
  )}:${pad(target.getMinutes())}`
}

/** 续期确认文案：讲清「会不会顺便启用」，避免以为续期就一定恢复营业。 */
export function renewConfirmText(name: string, days: number, enable: boolean): string {
  const tail = enable
    ? '并同时启用该店铺，续期后立即可登录。'
    : '但不改变店铺状态：若当前已停用（含到期被自动停用），续期后仍需手动启用。'
  return `将为「${name}」续期 ${days} 天，${tail}`
}

/** 店铺编码输入归一：去空白转小写，与服务端保存口径一致（仅用于表单预览与前端校验）。 */
export function normalizeTenantCodeInput(value: string): string {
  return (value || '').trim().toLowerCase()
}

/** 登录用店铺编码：空或 plat 都按平台自营处理，避免请求里出现空串。 */
export function loginTenantCode(value: string): string | undefined {
  const code = normalizeTenantCodeInput(value)
  return code === '' || code === 'plat' ? undefined : code
}
