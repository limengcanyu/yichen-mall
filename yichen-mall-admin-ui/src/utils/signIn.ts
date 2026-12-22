/**
 * 签到规则的纯函数（M34）：规则文案、每日上限、表单转换与校验，全部可单测。
 *
 * <p>口径必须和后端 `SignInService` 一致：奖励 = 每日基础 + (连签满周期 ? 周期额外 : 0)，
 * **只加余额不加成长值**；文案与后端 `textOf` 逐字对齐，避免管理端预览和买家端提示说两套话。
 */

export interface SignInRule {
  id?: number
  name: string
  basePoints: number
  cycleDays: number
  cycleBonus: number
  sortNo?: number
  enabled?: number
  maxDailyPoints?: number
  previewText?: string
  todayCount?: number
  updatedAt?: string
}

export interface RuleForm {
  name: string
  basePoints: number
  cycleDays: number
  cycleBonus: number
  sortNo: number
  enabled: boolean
}

const NAME_MAX = 32
const POINTS_MAX = 10000
const CYCLE_DAYS_MIN = 1
const CYCLE_DAYS_MAX = 30
const SORT_MAX = 9999

/** 单日最多能拿多少积分（基础 + 周期额外）。 */
export function dailyMax(base: number | null | undefined, bonus: number | null | undefined): number {
  const basePoints = Math.max(0, Number(base ?? 0) || 0)
  const cycleBonus = Math.max(0, Number(bonus ?? 0) || 0)
  return basePoints + cycleBonus
}

/**
 * 买家视角文案，三种形态与后端 `textOf` 逐字一致：
 * 基础 + 周期「每天签到 +5 积分，连签 7 天再 +20」/ 只有基础 / 只有周期；都为 0 返回空串。
 */
export function ruleText(
  base: number | null | undefined,
  cycleDays: number | null | undefined,
  bonus: number | null | undefined,
): string {
  const basePoints = Math.max(0, Number(base ?? 0) || 0)
  const days = Math.max(0, Number(cycleDays ?? 0) || 0)
  const cycleBonus = Math.max(0, Number(bonus ?? 0) || 0)
  const hasCycle = days > 0 && cycleBonus > 0
  if (basePoints > 0 && hasCycle) {
    return `每天签到 +${basePoints} 积分，连签 ${days} 天再 +${cycleBonus}`
  }
  if (basePoints > 0) {
    return `每天签到 +${basePoints} 积分`
  }
  if (hasCycle) {
    return `连签 ${days} 天可得 ${cycleBonus} 积分`
  }
  return ''
}

/** 规则 → 表单；没有规则时给一套可直接保存的默认值（与种子规则一致）。 */
export function formOfRule(rule: SignInRule | null | undefined): RuleForm {
  return {
    name: rule?.name ?? '每日签到',
    basePoints: Number(rule?.basePoints ?? 5),
    cycleDays: Number(rule?.cycleDays ?? 7),
    cycleBonus: Number(rule?.cycleBonus ?? 20),
    sortNo: Number(rule?.sortNo ?? 10),
    enabled: rule ? Number(rule.enabled ?? 1) === 1 : true,
  }
}

/** 前端预校验：返回错误文案数组，空数组表示可提交；最终判定仍在服务端。 */
export function ruleFormErrors(form: RuleForm): string[] {
  const errors: string[] = []
  const name = (form.name || '').trim()
  if (!name) {
    errors.push('请填写规则名称')
  } else if (name.length > NAME_MAX) {
    errors.push(`规则名称最多 ${NAME_MAX} 字`)
  }
  const base = Number(form.basePoints ?? 0)
  const bonus = Number(form.cycleBonus ?? 0)
  const days = Number(form.cycleDays ?? 0)
  if (!Number.isInteger(base) || base < 0 || base > POINTS_MAX) {
    errors.push(`每日基础积分需为 0~${POINTS_MAX} 的整数`)
  }
  if (!Number.isInteger(bonus) || bonus < 0 || bonus > POINTS_MAX) {
    errors.push(`周期额外积分需为 0~${POINTS_MAX} 的整数`)
  }
  if (!Number.isInteger(days) || days < CYCLE_DAYS_MIN || days > CYCLE_DAYS_MAX) {
    errors.push(`连签周期需为 ${CYCLE_DAYS_MIN}~${CYCLE_DAYS_MAX} 天的整数`)
  }
  if (Number.isInteger(base) && Number.isInteger(bonus) && base === 0 && bonus === 0) {
    errors.push('签到奖励至少一项需大于 0')
  }
  const sortNo = Number(form.sortNo ?? 0)
  if (!Number.isInteger(sortNo) || sortNo < 0 || sortNo > SORT_MAX) {
    errors.push(`排序需为 0~${SORT_MAX} 的整数`)
  }
  return errors
}

/** 表单 → 保存体：名称去空白，enabled 转 0/1。 */
export function rulePayload(form: RuleForm) {
  return {
    name: (form.name || '').trim(),
    basePoints: Number(form.basePoints ?? 0),
    cycleDays: Number(form.cycleDays ?? 7),
    cycleBonus: Number(form.cycleBonus ?? 0),
    sortNo: Number(form.sortNo ?? 10),
    enabled: form.enabled ? 1 : 0,
  }
}

/** 规则卡摘要：停用态要显式说出来，避免运营以为「没人签到是系统坏了」。 */
export function summaryText(rule: SignInRule | null | undefined): string {
  if (!rule) {
    return '未配置签到规则，买家不能签到'
  }
  const max = dailyMax(rule.basePoints, rule.cycleBonus)
  const state = Number(rule.enabled ?? 1) === 1 ? '已启用' : '已停用'
  return `${state} · 单日最多 ${max} 积分`
}

/** 今日签到人数：没有规则时返回空串，卡片上不显示这一格。 */
export function todayCountText(rule: SignInRule | null | undefined): string {
  if (!rule) {
    return ''
  }
  return `今日已签 ${Number(rule.todayCount ?? 0)} 人`
}
