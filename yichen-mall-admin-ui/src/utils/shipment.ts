/** 常用快递：发货弹层下拉候选，允许商家直接输入其它承运商 */
export const SHIP_COMPANIES = [
  '顺丰速运',
  '京东物流',
  '中通快递',
  '圆通速递',
  '韵达快递',
  '申通快递',
  '极兔速递',
  '邮政 EMS',
  '德邦快递',
]

export interface ShipInputResult {
  ok: boolean
  message?: string
  company?: string
  trackingNo?: string
}

/**
 * 校验发货输入：公司非空且 ≤32 字；单号去空白转大写，4–64 位，仅字母数字与短横线。
 * 与后端 OrderService.ship 的口径保持一致，前端只做拦截提示，最终以后端为准。
 */
export function validateShipInput(company: string, trackingNo: string): ShipInputResult {
  const name = String(company ?? '').trim()
  if (!name) return { ok: false, message: '请填写快递公司' }
  if (name.length > 32) return { ok: false, message: '快递公司名称过长' }
  const no = String(trackingNo ?? '')
    .trim()
    .replace(/\s+/g, '')
    .toUpperCase()
  if (!no) return { ok: false, message: '请填写运单号' }
  if (no.length < 4) return { ok: false, message: '运单号至少 4 位' }
  if (no.length > 64 || !/^[A-Z0-9-]+$/.test(no)) {
    return { ok: false, message: '运单号只能包含字母、数字与短横线' }
  }
  return { ok: true, company: name, trackingNo: no }
}

/** 发货信息展示：`公司 · 单号`，缺值回退空串由调用方显示占位符 */
export function shipSummary(company?: string, trackingNo?: string): string {
  const c = String(company ?? '').trim()
  const n = String(trackingNo ?? '').trim()
  if (!c && !n) return ''
  return [c, n].filter(Boolean).join(' · ')
}
