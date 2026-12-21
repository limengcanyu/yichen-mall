/**
 * 运费规则的纯函数（M29）：文案、试算与表单归一，全部可单测。
 *
 * <p>口径必须和后端 `FreightRuleService` 一致：门槛按**商品额**判定（不含优惠、不含运费），
 * 门槛 0 或基础运费 0 都是「全店免运费」，停用后同样免运费。页面只做展示，最终金额以接口为准。
 */

export interface FreightRule {
  id?: number
  name: string
  freeThreshold: number
  baseFee: number
  enabled: number
  sortNo: number
  permanentFree?: boolean
  previewText?: string
  updatedAt?: string
}

export interface FreightForm {
  name: string
  freeThreshold: number
  baseFee: number
  enabled: boolean
}

export interface FreightSample {
  amount: number
  freight: number
  tag: string
  free: boolean
}

/** 金额去尾零：99.00 → 99、8.50 → 8.5，用于文案拼接。 */
export function plainAmount(value: unknown): string {
  const n = Number(value)
  if (!Number.isFinite(n)) return '0'
  return String(Number(n.toFixed(2)))
}

/** 门槛为 0 即永久包邮；负值同样按永久包邮兜底，避免出现「负门槛」的怪配置。 */
export function permanentFree(threshold: unknown): boolean {
  const n = Number(threshold)
  return !Number.isFinite(n) || n <= 0
}

/** 页面文案：与后端 freightText 同口径，但管理端额外区分「已停用」。 */
export function previewTextOf(form: FreightForm): string {
  if (!form.enabled) return '已停用：全店免运费'
  if (permanentFree(form.freeThreshold)) return '全店免运费'
  const baseFee = Number(form.baseFee)
  if (!Number.isFinite(baseFee) || baseFee <= 0) return '全店免运费'
  return `满 ${plainAmount(form.freeThreshold)} 元包邮，未满收 ${plainAmount(baseFee)} 元运费`
}

/** 单笔运费试算：停用 → 0；达门槛 → 0；否则基础运费。 */
export function freightOf(form: FreightForm, amount: unknown): number {
  if (!form.enabled) return 0
  const baseFee = Number(form.baseFee)
  if (permanentFree(form.freeThreshold) || !Number.isFinite(baseFee) || baseFee <= 0) return 0
  const total = Number(amount)
  if (!Number.isFinite(total)) return 0
  return total >= Number(form.freeThreshold) ? 0 : Number(baseFee.toFixed(2))
}

/** 三档试算行：给后台一眼看清「39 元、刚好 99 元、158 元」分别收多少。 */
export function sampleRows(form: FreightForm): FreightSample[] {
  const amounts = [39, 99, 158]
  return amounts.map(amount => {
    const freight = freightOf(form, amount)
    const free = freight === 0
    return {
      amount,
      freight,
      free,
      tag: free ? (form.enabled ? '包邮' : '免运费') : `运费 ¥${freight.toFixed(2)}`,
    }
  })
}

/** 表单 → 提交体：数值统一保留两位，名称去空白。 */
export function toPayload(form: FreightForm): {
  name: string
  freeThreshold: number
  baseFee: number
  enabled: number
} {
  return {
    name: form.name.trim(),
    freeThreshold: Number(Number(form.freeThreshold || 0).toFixed(2)),
    baseFee: Number(Number(form.baseFee || 0).toFixed(2)),
    enabled: form.enabled ? 1 : 0,
  }
}

/** 接口规则 → 表单：没有配置过时给一份「满 99 包邮、8 元基础运费、启用」的默认草稿。 */
export function formFromRule(rule: FreightRule | null): FreightForm {
  if (!rule) {
    return { name: '默认运费', freeThreshold: 99, baseFee: 8, enabled: true }
  }
  return {
    name: rule.name || '默认运费',
    freeThreshold: Number(rule.freeThreshold ?? 0),
    baseFee: Number(rule.baseFee ?? 0),
    enabled: Number(rule.enabled ?? 1) === 1,
  }
}

/** 启停文案：停用的含义是「全店免运费」，不是「规则失效但仍收原价」。 */
export function enabledText(enabled: unknown): string {
  return Number(enabled ?? 1) === 1 ? '启用中' : '已停用（全店免运费）'
}
