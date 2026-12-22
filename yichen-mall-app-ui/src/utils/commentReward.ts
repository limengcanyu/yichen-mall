/**
 * 买家端评价奖励展示（M33）：提示条与提交后 toast 的文案，全部可单测。
 *
 * <p>口径以后端为准：文案由 `GET /api/mall/comment-reward` 的 `text` 直接给出（规则停用或
 * 奖励为 0 时为空串），这里只做「有没有提示」「带图加多少」「成果反馈」三种排版，不本地重算规则。
 */

export interface RewardRule {
  enabled?: boolean | null
  basePoints?: number | null
  imagePoints?: number | null
  maxPoints?: number | null
  text?: string | null
}

/** 评价页顶部提示：规则停用、文案为空时不显示（返回空串）。 */
export function rewardTip(rule: RewardRule | null | undefined): string {
  if (!rule || rule.enabled === false) {
    return ''
  }
  return String(rule.text ?? '').trim()
}

/** 上传图片卡片上的加成提示：没有带图奖励就不显示，避免「传图也没多拿」的误解。 */
export function imageBonusText(rule: RewardRule | null | undefined): string {
  if (!rule || rule.enabled === false) {
    return ''
  }
  const bonus = Number(rule.imagePoints ?? 0)
  if (!Number.isFinite(bonus) || bonus <= 0) {
    return ''
  }
  return `带图可多 +${bonus} 积分`
}

/** 提交成功后的 toast：拿到积分就报数，游客或未发放时保持原来的致谢文案。 */
export function rewardToastText(points: number | null | undefined): string {
  const value = Number(points ?? 0)
  if (!Number.isFinite(value) || value <= 0) {
    return '评价成功，感谢分享'
  }
  return `评价成功，+${value} 积分`
}
