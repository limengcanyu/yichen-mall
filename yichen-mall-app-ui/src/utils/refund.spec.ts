import { describe, expect, it } from 'vitest'
import {
  REFUND_REASONS,
  REFUND_STATUS_META,
  REFUND_TYPE_ONLY,
  REFUND_TYPE_RETURN,
  REFUND_TYPE_EXCHANGE,
  REFUND_TYPES,
  isExchangeRefund,
  refundReasonsFor,
  refundTypeAllowed,
  RETURN_COMPANIES,
  UNKNOWN_REFUND_STATUS,
  afterSaleWindowNotice,
  canApplyAfterSale,
  canCancelRefund,
  canReturnShip,
  defaultRefundSelection,
  hasInProgressRefund,
  refundSelectionAmount,
  refundSelectionCount,
  refundStatusMeta,
  refundTimeline,
  refundTypeLabel,
  refundableItems,
  returnLogisticsValid,
  selectionCoversOrder,
  toRefundPayload,
  exchangeTargetOptions,
  exchangeDiffLabel,
  exchangeSelectionDiff,
  exchangeSelectionSupplement,
  exchangeTargetLabel,
  needsDiffPay,
  diffPayStatusText,
  diffPayDeadlineText,
} from './refund'

describe('refundStatusMeta', () => {
  it('退款式状态文案与后端一致（含 M86 已超时关闭）', () => {
    expect(refundStatusMeta(0).label).toBe('待审核')
    expect(refundStatusMeta(1).label).toBe('已退款')
    expect(refundStatusMeta(2).label).toBe('已拒绝')
    expect(refundStatusMeta(3).label).toBe('已撤销')
    expect(refundStatusMeta(4).label).toBe('待买家退货')
    expect(refundStatusMeta(5).label).toBe('待商家收货')
    expect(refundStatusMeta(6).label).toBe('待商家补发')
    expect(refundStatusMeta(7).label).toBe('换货完成')
    expect(refundStatusMeta(8).label).toBe('待买家补款')
    expect(refundStatusMeta(9).label).toBe('已超时关闭')
  })

  it('每个状态都带配色与提示', () => {
    for (const meta of Object.values(REFUND_STATUS_META)) {
      expect(meta.color).toMatch(/^#[0-9a-f]{6}$/i)
      expect(meta.tip.length).toBeGreaterThan(0)
    }
  })

  it('未知状态回落默认值', () => {
    expect(refundStatusMeta(99)).toEqual(UNKNOWN_REFUND_STATUS)
    expect(refundStatusMeta(null)).toEqual(UNKNOWN_REFUND_STATUS)
  })
})

describe('canCancelRefund', () => {
  it('待审核与待买家退货可撤销，已寄回不可撤销', () => {
    expect(canCancelRefund(0)).toBe(true)
    expect(canCancelRefund(4)).toBe(true)
    expect(canCancelRefund(5)).toBe(false)
    expect(canCancelRefund(1)).toBe(false)
    expect(canCancelRefund(2)).toBe(false)
    expect(canCancelRefund(3)).toBe(false)
    expect(canCancelRefund(9)).toBe(false)
    expect(canCancelRefund(undefined)).toBe(false)
  })
})

describe('REFUND_REASONS', () => {
  it('原因不超过后端 100 字上限且不重复', () => {
    expect(new Set(REFUND_REASONS).size).toBe(REFUND_REASONS.length)
    for (const reason of REFUND_REASONS) {
      expect(reason.length).toBeGreaterThan(0)
      expect(reason.length).toBeLessThanOrEqual(100)
    }
  })
})

describe('refundTypeLabel / REFUND_TYPES', () => {
  it('三种类型码值与后端一致', () => {
    expect(REFUND_TYPE_ONLY).toBe(1)
    expect(REFUND_TYPE_RETURN).toBe(2)
    expect(REFUND_TYPE_EXCHANGE).toBe(3)
    expect(refundTypeLabel(1)).toBe('仅退款')
    expect(refundTypeLabel(2)).toBe('退货退款')
    expect(refundTypeLabel(3)).toBe('换货')
    expect(refundTypeLabel(null)).toBe('仅退款')
    expect(REFUND_TYPES.map(t => t.value)).toEqual([1, 2, 3])
    for (const t of REFUND_TYPES) expect(t.desc.length).toBeGreaterThan(10)
    expect(isExchangeRefund(3)).toBe(true)
    expect(isExchangeRefund(2)).toBe(false)
  })

  it('未发货只能仅退款，已发货/已完成三种都能选', () => {
    expect(refundTypeAllowed(1, 1)).toBe(true)
    expect(refundTypeAllowed(2, 1)).toBe(false)
    expect(refundTypeAllowed(3, 1)).toBe(false)
    for (const status of [2, 3]) {
      for (const type of [1, 2, 3]) expect(refundTypeAllowed(type, status)).toBe(true)
    }
  })
})

describe('refundReasonsFor', () => {
  it('换货去掉未发货话术，其余类型保留全部原因', () => {
    expect(refundReasonsFor(3)).not.toContain('缺货 / 迟迟未发货')
    expect(refundReasonsFor(3)).toHaveLength(REFUND_REASONS.length - 1)
    expect(refundReasonsFor(1)).toEqual(REFUND_REASONS)
    expect(refundReasonsFor(2)).toEqual(REFUND_REASONS)
  })
})

describe('returnLogisticsValid / RETURN_COMPANIES', () => {
  it('公司与运单号都必填，单号至少 4 位', () => {
    expect(returnLogisticsValid('顺丰速运', 'SF12345678')).toBe(true)
    expect(returnLogisticsValid('', 'SF12345678')).toBe(false)
    expect(returnLogisticsValid('顺丰速运', '   ')).toBe(false)
    expect(returnLogisticsValid('顺丰速运', 'SF1')).toBe(false)
  })

  it('快递公司不重复且含「其他」兜底', () => {
    expect(new Set(RETURN_COMPANIES).size).toBe(RETURN_COMPANIES.length)
    expect(RETURN_COMPANIES).toContain('其他')
  })
})

describe('refundTimeline', () => {
  it('仅退款三步，按状态推进', () => {
    expect(refundTimeline({ type: 1, status: 0 }).steps.map(s => s.label)).toEqual([
      '提交申请',
      '商家审核',
      '退款到账',
    ])
    expect(refundTimeline({ type: 1, status: 0 }).active).toBe(0)
    expect(refundTimeline({ type: 1, status: 1 }).active).toBe(3)
    expect(refundTimeline({ type: 1, status: 2 }).active).toBe(1)
  })

  it('退货退款五步，4/5 分别停在寄回与收货', () => {
    const refund = {
      type: 2,
      status: 4,
      applyTime: '2026-12-18T10:00:00',
      auditTime: '2026-12-18T11:00:00',
    }
    const timeline = refundTimeline(refund)
    expect(timeline.steps.map(s => s.label)).toEqual([
      '提交申请',
      '商家审核',
      '买家寄回',
      '商家收货',
      '退款到账',
    ])
    expect(timeline.steps[1].time).toBe('2026-12-18T11:00:00')
    expect(timeline.active).toBe(2)
    expect(refundTimeline({ type: 2, status: 5 }).active).toBe(3)
    expect(refundTimeline({ type: 2, status: 1 }).active).toBe(5)
    // 超时关闭：审核已通过、寄回这一步没走完，时间线停在「商家审核」之后
    expect(refundTimeline({ type: 2, status: 9 }).active).toBe(1)
  })

  it('换货七步，含买家补款，末端是换货完成', () => {
    const steps = refundTimeline({ type: 3, status: 6 }).steps.map(s => s.label)
    expect(steps).toEqual([
      '提交申请',
      '商家审核',
      '买家寄回',
      '商家收货',
      '买家补款',
      '商家补发',
      '换货完成',
    ])
    expect(refundTimeline({ type: 3, status: 0 }).active).toBe(0)
    expect(refundTimeline({ type: 3, status: 4 }).active).toBe(2)
    expect(refundTimeline({ type: 3, status: 5 }).active).toBe(3)
    expect(refundTimeline({ type: 3, status: 8 }).active).toBe(4)
    expect(refundTimeline({ type: 3, status: 6 }).active).toBe(5)
    expect(refundTimeline({ type: 3, status: 7 }).active).toBe(7)
    expect(refundTimeline({ type: 3, status: 2 }).active).toBe(1)
    expect(refundTimeline({ type: 3, status: 9 }).active).toBe(1)
    expect(
      refundTimeline({ type: 3, status: 6, diffPayTime: '2026-12-20T11:00:00' }).steps[4].time,
    ).toBe('2026-12-20T11:00:00')
  })
})

const ORDER_ITEMS = [
  { id: 1, skuName: 'A', skuPrice: 59.9, quantity: 3 },
  { id: 2, skuName: 'B', skuPrice: 20, quantity: 1 },
]

describe('refundableItems', () => {
  it('按已退款明细扣减可退数量，只统计 status=1', () => {
    const refunds = [
      { status: 1, items: [{ orderItemId: 1, quantity: 2 }] },
      { status: 2, items: [{ orderItemId: 2, quantity: 1 }] },
      { status: 0, items: [{ orderItemId: 2, quantity: 1 }] },
    ]
    const items = refundableItems(ORDER_ITEMS, refunds)
    expect(items).toHaveLength(2)
    expect(items[0]).toMatchObject({ id: 1, remain: 1, refundedQuantity: 2 })
    expect(items[1]).toMatchObject({ id: 2, remain: 1, refundedQuantity: 0 })
  })

  it('全部退完后不再出现在可退列表', () => {
    const refunds = [{ status: 1, items: [{ orderItemId: 2, quantity: 1 }] }]
    expect(refundableItems(ORDER_ITEMS, refunds).map(i => i.id)).toEqual([1])
  })

  it('换货完成（type=3 status=7）同样占用名额，进行中的换货不占用', () => {
    const done = [{ type: 3, status: 7, items: [{ orderItemId: 2, quantity: 1 }] }]
    expect(refundableItems(ORDER_ITEMS, done).map(i => i.id)).toEqual([1])
    const running = [{ type: 3, status: 6, items: [{ orderItemId: 2, quantity: 1 }] }]
    expect(refundableItems(ORDER_ITEMS, running)[1].remain).toBe(1)
  })
})

describe('勾选与金额', () => {
  const items = refundableItems(ORDER_ITEMS, [])

  it('默认全选且数量取上限', () => {
    expect(defaultRefundSelection(items)).toEqual({ 1: 3, 2: 1 })
  })

  it('金额 = 单价 × 数量，保留两位', () => {
    expect(refundSelectionAmount(items, { 1: 1, 2: 1 })).toBe(79.9)
    expect(refundSelectionAmount(items, { 1: 3 })).toBe(179.7)
    expect(refundSelectionCount({ 1: 3, 2: 0 })).toBe(3)
  })

  it('覆盖全部剩余数量才算整单', () => {
    expect(selectionCoversOrder(items, { 1: 3, 2: 1 })).toBe(true)
    expect(selectionCoversOrder(items, { 1: 2, 2: 1 })).toBe(false)
    expect(selectionCoversOrder([], {})).toBe(false)
  })

  it('入参剔除数量为 0 的明细', () => {
    expect(toRefundPayload({ 1: 0, 2: 2 })).toEqual([{ orderItemId: 2, quantity: 2 }])
  })
})

describe('hasInProgressRefund / canReturnShip', () => {
  it('0/4/5 视为进行中', () => {
    expect(hasInProgressRefund([{ status: 1 }, { status: 4 }])).toBe(true)
    expect(hasInProgressRefund([{ status: 1 }, { status: 2 }])).toBe(false)
    expect(hasInProgressRefund([])).toBe(false)
  })

  it('只有 4 需要填退货物流', () => {
    expect(canReturnShip(4)).toBe(true)
    expect(canReturnShip(5)).toBe(false)
    expect(canReturnShip(0)).toBe(false)
  })
})

describe('afterSaleWindowNotice 售后期限提示', () => {
  const completed = (extra: Record<string, unknown> = {}) => ({
    status: 3,
    afterSaleWindowDays: 15,
    afterSaleDaysLeft: 10,
    afterSaleExpired: false,
    ...extra,
  })

  it('窗口内展示剩余天数', () => {
    expect(afterSaleWindowNotice(completed())).toEqual({
      text: '确认收货后 15 天内可申请售后，剩余 10 天',
      warn: false,
    })
  })

  it('剩余 3 天及以内用警示样式', () => {
    expect(afterSaleWindowNotice(completed({ afterSaleDaysLeft: 3 }))?.warn).toBe(true)
    expect(afterSaleWindowNotice(completed({ afterSaleDaysLeft: 2 }))?.text).toContain('剩余 2 天')
  })

  it('到期当天提示最后一天', () => {
    const notice = afterSaleWindowNotice(completed({ afterSaleDaysLeft: 0 }))
    expect(notice?.warn).toBe(true)
    expect(notice?.text).toContain('最后一天')
  })

  it('已超期给出期限说明', () => {
    const notice = afterSaleWindowNotice(
      completed({ afterSaleDaysLeft: 0, afterSaleExpired: true }),
    )
    expect(notice?.warn).toBe(true)
    expect(notice?.text).toContain('已超过售后期限')
    expect(notice?.text).toContain('15 天')
  })

  it('已发货/已支付没有期限提示', () => {
    expect(afterSaleWindowNotice(completed({ status: 2 }))).toBeNull()
    expect(afterSaleWindowNotice(completed({ status: 1 }))).toBeNull()
  })

  it('后端未给天数时不打扰用户', () => {
    expect(afterSaleWindowNotice(completed({ afterSaleDaysLeft: null }))).toBeNull()
  })
})

describe('canApplyAfterSale 售后入口', () => {
  it('已支付/已发货/已完成可申请', () => {
    expect(canApplyAfterSale({ status: 1 })).toBe(true)
    expect(canApplyAfterSale({ status: 2 })).toBe(true)
    expect(canApplyAfterSale({ status: 3 })).toBe(true)
  })

  it('已超期、退款中、已取消不可申请', () => {
    expect(canApplyAfterSale({ status: 3, afterSaleExpired: true })).toBe(false)
    expect(canApplyAfterSale({ status: 5 })).toBe(false)
    expect(canApplyAfterSale({ status: 4 })).toBe(false)
  })
})

describe('换规格 exchangeTargetOptions', () => {
  const skus = [
    { id: 1012, name: '白色 M', price: 89, stock: 10, status: 1 },
    { id: 1013, name: '黑色 L', price: 89, stock: 0, status: 1 },
    { id: 1014, name: '灰色 XL', price: 89, stock: 5, status: 0 },
    { id: 1015, name: '加绒款', price: 109, stock: 8, status: 1 },
    { id: 1016, name: '清仓款', price: 79, stock: 2, status: 1 },
  ]

  it('列出同款在售规格：有货都可选，更贵标记补差价、无货不可选', () => {
    const options = exchangeTargetOptions(skus, { skuId: 1012, skuPrice: 89 })
    expect(options.map(o => o.skuId)).toEqual([1013, 1015, 1016])
    const [samePrice, expensive, cheaper] = options
    expect(samePrice.available).toBe(false)
    expect(samePrice.diffAmount).toBe(0)
    expect(expensive.available).toBe(true)
    expect(expensive.expensive).toBe(true)
    expect(expensive.diffAmount).toBe(-20)
    expect(cheaper.available).toBe(true)
    expect(cheaper.expensive).toBe(false)
    expect(cheaper.diffAmount).toBe(10)
  })

  it('价格按分对齐，浮点差异不算更贵', () => {
    const options = exchangeTargetOptions(
      [{ id: 2, name: '黑', price: 88.999999, stock: 3, status: 1 }],
      { skuId: 1, skuPrice: 89 },
    )
    expect(options).toHaveLength(1)
    expect(options[0].available).toBe(true)
    expect(options[0].diffAmount).toBe(0)
  })

  it('缺省字段容错：无 status 视为在售、无列表返回空', () => {
    expect(exchangeTargetOptions([{ id: 2, name: '黑', price: 89, stock: 1 }], {
      skuId: 1,
      skuPrice: 89,
    })).toHaveLength(1)
    expect(exchangeTargetOptions(null, { skuId: 1, skuPrice: 89 })).toEqual([])
    expect(exchangeTargetOptions(skus, null)).toEqual([])
  })

  it('目标规格文案：未选回退到同款同规格', () => {
    expect(exchangeTargetLabel(null)).toBe('同款同规格')
    expect(exchangeTargetLabel({ skuId: 2, name: '黑色 L', price: 89, stock: 1, diffAmount: 0, available: true, expensive: false }))
      .toBe('黑色 L')
  })

  it('差价文案：退差价、同价、补差价三种口径', () => {
    const base = { skuId: 2, name: '黑', price: 25, stock: 1, available: true, expensive: false }
    expect(exchangeDiffLabel({ ...base, diffAmount: 5 })).toBe('退差价 ¥5.00')
    expect(exchangeDiffLabel({ ...base, diffAmount: 0 })).toBe('同价')
    expect(exchangeDiffLabel({ ...base, diffAmount: -8.5, cheap: true, expensive: true } as any))
      .toBe('补差价 ¥8.50')
    expect(exchangeDiffLabel(null)).toBe('')
  })

  it('预计退差价按件数累加，原样换与更贵不计', () => {
    const targets = {
      1: { skuId: 21, name: '清仓', price: 79, stock: 5, diffAmount: 10, available: true, expensive: false },
      2: { skuId: 22, name: '同价', price: 89, stock: 5, diffAmount: 0, available: true, expensive: false },
      3: { skuId: 23, name: '加绒', price: 109, stock: 5, diffAmount: -20, available: true, expensive: true },
    }
    expect(exchangeSelectionDiff(targets, { 1: 2, 2: 1, 3: 1 })).toBe(20)
    expect(exchangeSelectionDiff(targets, { 1: 0, 2: 3 })).toBe(0)
    expect(exchangeSelectionDiff({}, { 1: 2 })).toBe(0)
    expect(exchangeSelectionSupplement(targets, { 1: 2, 2: 1, 3: 2 })).toBe(40)
    expect(exchangeSelectionSupplement(targets, { 1: 0, 3: 1 })).toBe(20)
    expect(exchangeSelectionSupplement({}, { 1: 2 })).toBe(0)
  })
})

describe('换货补款 M18', () => {
  const refund = { type: 3, status: 8, diffDirection: 2, diffAmount: 600 }

  it('只有换货 + 待补款 + 补收方向才提示补款', () => {
    expect(needsDiffPay(refund)).toBe(true)
    expect(needsDiffPay({ ...refund, status: 6 })).toBe(false)
    expect(needsDiffPay({ ...refund, status: 5 })).toBe(false)
    expect(needsDiffPay({ ...refund, diffDirection: 1 })).toBe(false)
    expect(needsDiffPay({ ...refund, diffAmount: 0 })).toBe(false)
    expect(needsDiffPay({ ...refund, type: 2 })).toBe(false)
    expect(needsDiffPay(null)).toBe(false)
  })

  it('补款单状态文案', () => {
    expect(diffPayStatusText(null)).toBe('待发起')
    expect(diffPayStatusText({ status: 0 })).toBe('待支付')
    expect(diffPayStatusText({ status: 1 })).toBe('已到账')
  })

  it('补款截止提示：未到期给出时间，过期仍可补', () => {
    const now = new Date('2026-12-20T10:00:00')
    expect(diffPayDeadlineText(null, now)).toBe('')
    expect(diffPayDeadlineText('not-a-date', now)).toBe('')
    expect(diffPayDeadlineText('2026-12-23T10:00:00', now)).toBe('请在 12-23 10:00 前完成补款')
    expect(diffPayDeadlineText('2026-12-19T09:00:00', now)).toBe(
      '建议补款时间已过（12-19 09:00），仍可补款或联系客服',
    )
  })

  it('状态 8 计入进行中，展示文案为待买家补款', () => {
    expect(hasInProgressRefund([{ status: 8 }])).toBe(true)
    expect(refundStatusMeta(8).label).toBe('待买家补款')
  })
})

describe('toRefundPayload 带目标规格', () => {
  it('换货时把 exchangeSkuId 塞进入参', () => {
    expect(toRefundPayload({ 11: 1, 12: 2 }, { 11: 1013 })).toEqual([
      { orderItemId: 11, quantity: 1, exchangeSkuId: 1013 },
      { orderItemId: 12, quantity: 2 },
    ])
  })

  it('不传目标规格时保持原样', () => {
    expect(toRefundPayload({ 11: 1 })).toEqual([{ orderItemId: 11, quantity: 1 }])
  })
})
