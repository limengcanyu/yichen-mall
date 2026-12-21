import {
  REFUND_TYPE_EXCHANGE,
  REFUND_TYPE_ONLY,
  REFUND_TYPE_RETURN,
  refundReasonsFor,
} from './refund'

/** 字典项（后端 /api/mall/refund-reasons 的返回，只保留前端要用的字段）。 */
export interface RefundReasonOption {
  code: string
  name: string
  /** 位掩码：1 仅退款 / 2 退货退款 / 4 换货 */
  typeScope: number
  sortNo: number
  enabled: number
}

/** 申请表单里真正可选的一条：code 为空表示走了本地兜底话术，仍按自由文本提交。 */
export interface RefundReasonChoice {
  code: string
  name: string
}

/** 售后类型 → 字典里的适用范围位。 */
export function reasonScopeOf(type: number | null | undefined): number {
  if (type === REFUND_TYPE_RETURN) return 2
  if (type === REFUND_TYPE_EXCHANGE) return 4
  return 1
}

/**
 * 取某个售后类型可用的字典项：只留启用且适用范围命中该类型的，按 sortNo 升序。
 * sortNo 相同按 code 兜底排序，保证下拉顺序稳定。
 */
export function reasonOptionsFor(
  dict: RefundReasonOption[] | null | undefined,
  type: number | null | undefined,
): RefundReasonChoice[] {
  const bit = reasonScopeOf(type)
  return (dict ?? [])
    // 公开接口只返回启用项且不带 enabled 字段，缺省即视为启用；管理端缓存里带 0 的要滤掉
    .filter(item => Number(item?.enabled ?? 1) === 1 && (Number(item?.typeScope) & bit) !== 0)
    .sort(
      (a, b) => (Number(a.sortNo) || 0) - (Number(b.sortNo) || 0) || a.code.localeCompare(b.code),
    )
    .map(item => ({ code: item.code, name: item.name }))
}

/**
 * 本地兜底话术：字典接口挂了或还没返回时仍能让买家提交，
 * 这种选项没有 code，提交时退回 reason 自由文本（后端保留老通道）。
 */
export function fallbackReasonChoices(type: number | null | undefined): RefundReasonChoice[] {
  return refundReasonsFor(type).map(name => ({ code: '', name }))
}

/** 下拉最终用哪一份：字典有就用字典（后台可运营），没有就兜底。 */
export function reasonChoices(
  dict: RefundReasonOption[] | null | undefined,
  type: number | null | undefined,
): RefundReasonChoice[] {
  const fromDict = reasonOptionsFor(dict, type)
  if (fromDict.length > 0) return fromDict
  return fallbackReasonChoices(type)
}

/** 默认选中第一条的 code（兜底项返回空串）。 */
export function defaultReasonCode(choices: RefundReasonChoice[]): string {
  return choices[0]?.code ?? ''
}

/** 切换售后类型后保留原选择，选中的原因不适用了就回到第一条。 */
export function keepReasonCode(current: string, choices: RefundReasonChoice[]): string {
  if (current && choices.some(c => c.code === current)) return current
  return defaultReasonCode(choices)
}

/** 找到当前选中的那条；code 为空时按第一条兜底，避免提交空原因。 */
export function selectedReason(
  choices: RefundReasonChoice[],
  code: string,
): RefundReasonChoice | null {
  if (choices.length === 0) return null
  return choices.find(c => c.code === code) ?? choices[0]
}

/**
 * 提交用的原因字段：字典项带 code（后端按 code 查名称落快照），
 * 兜底项没有 code 就退回自由文本 reason。
 */
export function reasonPayload(
  choices: RefundReasonChoice[],
  code: string,
): { reasonCode: string } | { reason: string } | null {
  const picked = selectedReason(choices, code)
  if (!picked) return null
  return picked.code ? { reasonCode: picked.code } : { reason: picked.name }
}

/** 没选原因的提示文案：换货说「换货原因」，其余说「退款原因」。 */
export function reasonRequiredNotice(type: number | null | undefined): string {
  if (type === REFUND_TYPE_EXCHANGE) return '请选择换货原因'
  if (type === REFUND_TYPE_RETURN) return '请选择退货原因'
  if (type === REFUND_TYPE_ONLY) return '请选择退款原因'
  return '请选择售后原因'
}
