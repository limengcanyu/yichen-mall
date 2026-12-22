/**
 * 评价奖励的纯函数（M33）：规则文案、总奖励、表单转换与校验，全部可单测。
 *
 * <p>口径必须和后端 `CommentRewardRuleService` 一致：奖励 = 文字奖励 + (带图 ? 带图奖励 : 0)，
 * **只看有没有图、不看星级**；两项不能同时为 0；文案由后端 `textOf` 与这里逐字对齐，
 * 避免管理端预览和买家端提示条说两套话。
 */

export interface CommentRewardRule {
  id?: number
  name: string
  basePoints: number
  imagePoints: number
  sortNo?: number
  enabled?: number
  maxPoints?: number
  previewText?: string
  updatedAt?: string
}

export interface RewardForm {
  name: string
  basePoints: number
  imagePoints: number
  sortNo: number
  enabled: boolean
}

const NAME_MAX = 32
const POINTS_MAX = 10000

/** 单次评价最多能拿到多少积分（文字 + 带图）。 */
export function rewardTotal(base: number | null | undefined, image: number | null | undefined): number {
  const basePoints = Math.max(0, Number(base ?? 0) || 0)
  const imagePoints = Math.max(0, Number(image ?? 0) || 0)
  return basePoints + imagePoints
}

/**
 * 买家视角文案，三种形态与后端 `textOf` 逐字一致：
 * 双奖励「评价可得 10 积分，带图再 +20」/ 只文字 / 只带图；两项都为 0 返回空串。
 */
export function rewardText(base: number | null | undefined, image: number | null | undefined): string {
  const basePoints = Math.max(0, Number(base ?? 0) || 0)
  const imagePoints = Math.max(0, Number(image ?? 0) || 0)
  if (basePoints > 0 && imagePoints > 0) {
    return `评价可得 ${basePoints} 积分，带图再 +${imagePoints}`
  }
  if (basePoints > 0) {
    return `评价可得 ${basePoints} 积分`
  }
  if (imagePoints > 0) {
    return `带图评价可得 ${imagePoints} 积分`
  }
  return ''
}

/** 列表「奖励」列：0 显示 —，正数带 + 号（与积分流水一致的读法）。 */
export function rewardPointsText(points: number | null | undefined): string {
  const n = Number(points ?? 0) || 0
  return n > 0 ? `+${n}` : '—'
}

/** 规则 → 表单；没有规则时给一套可直接保存的默认值（与种子规则一致）。 */
export function formOfReward(rule: CommentRewardRule | null | undefined): RewardForm {
  return {
    name: rule?.name ?? '评价有礼',
    basePoints: Number(rule?.basePoints ?? 10),
    imagePoints: Number(rule?.imagePoints ?? 20),
    sortNo: Number(rule?.sortNo ?? 10),
    enabled: rule ? Number(rule.enabled ?? 1) === 1 : true,
  }
}

/** 前端预校验：返回错误文案数组，空数组表示可提交；最终判定仍在服务端。 */
export function rewardFormErrors(form: RewardForm): string[] {
  const errors: string[] = []
  const name = (form.name || '').trim()
  if (!name) {
    errors.push('请填写规则名称')
  } else if (name.length > NAME_MAX) {
    errors.push(`规则名称最多 ${NAME_MAX} 字`)
  }
  const base = Number(form.basePoints ?? 0)
  const image = Number(form.imagePoints ?? 0)
  if (!Number.isInteger(base) || base < 0 || base > POINTS_MAX) {
    errors.push(`文字奖励需为 0~${POINTS_MAX} 的整数`)
  }
  if (!Number.isInteger(image) || image < 0 || image > POINTS_MAX) {
    errors.push(`带图奖励需为 0~${POINTS_MAX} 的整数`)
  }
  if (Number.isInteger(base) && Number.isInteger(image) && base === 0 && image === 0) {
    errors.push('奖励积分至少一项需大于 0')
  }
  if (!Number.isInteger(Number(form.sortNo ?? 0))) {
    errors.push('排序需为整数')
  }
  return errors
}

/** 表单 → 保存体：名称去空白，enabled 转 0/1。 */
export function rewardPayload(form: RewardForm) {
  return {
    name: (form.name || '').trim(),
    basePoints: Number(form.basePoints ?? 0),
    imagePoints: Number(form.imagePoints ?? 0),
    sortNo: Number(form.sortNo ?? 10),
    enabled: form.enabled ? 1 : 0,
  }
}

/** 规则卡摘要：停用态要显式说出来，避免运营以为「没发是系统坏了」。 */
export function rewardSummaryText(rule: CommentRewardRule | null | undefined): string {
  if (!rule) {
    return '未配置评价奖励，买家评价不会获得积分'
  }
  const total = rewardTotal(rule.basePoints, rule.imagePoints)
  const state = Number(rule.enabled ?? 1) === 1 ? '已启用' : '已停用'
  return `${state} · 单条评价最多 ${total} 积分`
}
