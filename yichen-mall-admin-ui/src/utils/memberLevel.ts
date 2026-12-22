/**
 * 会员等级与积分的纯函数（M32）：等级文案、区间、进度与表单校验，全部可单测。
 *
 * <p>口径必须和后端 `MemberLevelService` / `PointService` 一致：等级**不落库**，按成长值现算
 * （`enabled=1` 且 `growthMin <= growth` 的最高档）；门槛、倍率、积分抵扣都以服务端返回为准，
 * 页面只做展示与前端预校验，最终判定仍在服务端。
 */

export interface MemberLevel {
  id?: number
  code: string
  name: string
  growthMin: number
  pointRate: number | string
  sortNo?: number
  enabled?: number
  text?: string
  createdAt?: string
  updatedAt?: string
}

export interface LevelForm {
  code: string
  name: string
  growthMin: number
  pointRate: number
  sortNo: number
  enabled: boolean
}

export interface MemberPointsView {
  points?: number
  lockedPoints?: number
  availablePoints?: number
  growth?: number
  rate?: number
  enabled?: boolean
  levelCode?: string | null
  levelName?: string | null
  pointRate?: number | string | null
  nextLevelCode?: string | null
  nextLevelName?: string | null
  nextGrowthMin?: number | null
  growthGap?: number | null
  progress?: number | null
}

const LEVEL_CODE = /^[A-Z0-9_]{1,32}$/

/** 倍率展示：1 → 「1 倍」，1.2 → 「1.2 倍」，去掉无意义的小数尾零。 */
export function rateLabel(rate: number | string | null | undefined): string {
  if (rate === null || rate === undefined || rate === '') {
    return '—'
  }
  const n = typeof rate === 'number' ? rate : Number(rate)
  if (!Number.isFinite(n)) {
    return '—'
  }
  return `${Number(n.toFixed(2))} 倍`
}

/** 成长值门槛：0 或负数表示注册即得，文案与管理端列表一致。 */
export function growthLabel(growthMin: number | null | undefined): string {
  const n = Number(growthMin ?? 0)
  if (!Number.isFinite(n) || n <= 0) {
    return '注册即得'
  }
  return `${n} 成长值`
}

/**
 * 等级区间文案：本档门槛到下一档门槛（右开），最后一档写「以上」。
 * 后端按成长值区间筛选会员，这里用同一口径给运营解释「这一档都包含谁」。
 */
export function growthRangeText(
  growthMin: number | null | undefined,
  nextGrowthMin: number | null | undefined,
): string {
  const from = Number(growthMin ?? 0)
  const to = nextGrowthMin === null || nextGrowthMin === undefined ? null : Number(nextGrowthMin)
  if (to === null || !Number.isFinite(to)) {
    return from <= 0 ? '全部成长值' : `${from} 成长值以上`
  }
  if (from <= 0) {
    return `0 ~ ${to - 1} 成长值`
  }
  return `${from} ~ ${to - 1} 成长值`
}

/** 等级徽章色调：高档位用更醒目的颜色，未知编码统一中性色，避免渲染成灰色空白。 */
export function levelTone(
  code: string | null | undefined,
): undefined | 'info' | 'warning' | 'danger' {
  switch ((code || '').toUpperCase()) {
    case 'NORMAL':
      return undefined
    case 'SILVER':
      return 'info'
    case 'GOLD':
      return 'warning'
    case 'DIAMOND':
      return 'danger'
    default:
      return 'info'
  }
}

/** 积分展示：有冻结时带上冻结数，运营一眼看出「余额里有多少被未支付订单占着」。 */
export function pointsText(
  points: number | null | undefined,
  lockedPoints: number | null | undefined,
): string {
  const total = Number(points ?? 0)
  const locked = Number(lockedPoints ?? 0)
  const base = `${Number.isFinite(total) ? total : 0}`
  if (!Number.isFinite(locked) || locked <= 0) {
    return base
  }
  return `${base}（冻结 ${locked}）`
}

/** 等级进度：本档门槛到下一档门槛之间的完成度，无下一档直接 100。 */
export function levelProgress(
  growth: number | null | undefined,
  growthMin: number | null | undefined,
  nextGrowthMin: number | null | undefined,
): number {
  const g = Number(growth ?? 0)
  const from = Number(growthMin ?? 0)
  const to = nextGrowthMin === null || nextGrowthMin === undefined ? null : Number(nextGrowthMin)
  if (to === null || !Number.isFinite(to) || to <= from) {
    return 100
  }
  if (!Number.isFinite(g) || g <= from) {
    return 0
  }
  if (g >= to) {
    return 100
  }
  return Math.round(((g - from) / (to - from)) * 100)
}

/** 还差多少成长值升档：已是最高档返回 null，页面据此隐藏提示。 */
export function growthGapText(
  growth: number | null | undefined,
  nextGrowthMin: number | null | undefined,
  nextLevelName: string | null | undefined,
): string | null {
  if (nextGrowthMin === null || nextGrowthMin === undefined || !nextLevelName) {
    return null
  }
  const gap = Number(nextGrowthMin) - Number(growth ?? 0)
  if (!Number.isFinite(gap) || gap <= 0) {
    return null
  }
  return `再获得 ${gap} 成长值升级「${nextLevelName}」`
}

/** 等级下拉选项：只出启用中的档位，按门槛升序，停用档位不能给会员打标。 */
export function levelOptions(levels: MemberLevel[] | null | undefined): {
  label: string
  value: string
}[] {
  return (levels || [])
    .filter(level => level.enabled === 1)
    .slice()
    .sort((a, b) => Number(a.growthMin ?? 0) - Number(b.growthMin ?? 0))
    .map(level => ({ label: `${level.name}（${rateLabel(level.pointRate)}）`, value: level.code }))
}

/**
 * 表单预校验：文案与后端 `MemberLevelService` 的报错逐条对齐，让错误在抽屉里就能看见，
 * 不必等提交回来。返回空数组表示前端认为可以提交。
 */
export function levelFormErrors(form: LevelForm, siblings: MemberLevel[] = []): string[] {
  const errors: string[] = []
  const code = (form.code || '').trim().toUpperCase()
  if (!code) {
    errors.push('请填写等级编码')
  } else if (!LEVEL_CODE.test(code)) {
    errors.push('等级编码只能包含大写字母、数字与下划线，最多 32 位')
  }
  const name = (form.name || '').trim()
  if (!name) {
    errors.push('请填写等级名称')
  } else if (name.length > 32) {
    errors.push('等级名称最多 32 字')
  }
  const growthMin = Number(form.growthMin ?? 0)
  if (!Number.isFinite(growthMin) || growthMin < 0) {
    errors.push('成长值门槛不能为负数')
  }
  const rate = Number(form.pointRate ?? 0)
  if (!Number.isFinite(rate) || rate <= 0 || rate > 10) {
    errors.push('积分倍率需大于 0 且不超过 10')
  }
  const codeTaken = siblings.some(
    level => level.code !== form.code && level.code.toUpperCase() === code,
  )
  if (code) {
    if (codeTaken) {
      errors.push(`等级编码已存在：${code}`)
    }
    const growthTaken = siblings.some(
      level =>
        level.code.toUpperCase() !== code &&
        Number(level.growthMin ?? 0) === growthMin &&
        Number.isFinite(growthMin),
    )
    if (growthTaken) {
      errors.push(`成长值门槛 ${growthMin} 已被其它等级占用`)
    }
  }
  return errors
}

/**
 * 表单 → 提交体：编码统一转大写、数值归一，避免同一档位因大小写或字符串类型存重。
 *
 * <p>启停走独立接口（`PUT /admin/member-levels/{id}/status`），这里不带 `enabled`，
 * 免得后端请求体里根本没有这个字段而出现「保存了却没生效」的错觉。
 */
export function levelPayload(form: LevelForm) {
  return {
    code: (form.code || '').trim().toUpperCase(),
    name: (form.name || '').trim(),
    growthMin: Number(form.growthMin ?? 0),
    pointRate: Number(form.pointRate ?? 1),
    sortNo: Number(form.sortNo ?? 0),
  }
}

/** 列表行 → 表单：抽屉编辑回填，默认值兜住空字段。 */
export function formOfLevel(level: MemberLevel): LevelForm {
  return {
    code: level.code,
    name: level.name,
    growthMin: Number(level.growthMin ?? 0),
    pointRate: Number(level.pointRate ?? 1),
    sortNo: Number(level.sortNo ?? 0),
    enabled: level.enabled !== 0,
  }
}
