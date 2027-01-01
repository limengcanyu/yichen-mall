<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api, idemScope, orderCommentState, orderTraces, postIdempotent, refundReturnTraces } from '../api'
import OrderInvoiceCard from '../components/OrderInvoiceCard.vue'
import { formatPrice } from '../utils/money'
import { refundedFreightText } from '../utils/freight'
import {
  defaultReasonCode,
  keepReasonCode,
  reasonChoices,
  reasonPayload,
  reasonRequiredNotice,
  selectedReason,
  type RefundReasonChoice,
  type RefundReasonOption,
} from '../utils/refundReason'
import {
  countdownFrom,
  countdownText,
  countdownUrgent,
  deadlineFromRemain,
} from '../utils/orderCenter'
import {
  autoConfirmNotice,
  orderPackages,
  orderStatusMeta,
  shipRemaining,
} from '../utils/orderStatus'
import {
  afterSaleWindowNotice,
  canApplyAfterSale,
  REFUND_TYPE_EXCHANGE,
  REFUND_TYPE_ONLY,
  REFUND_TYPES,
  RETURN_COMPANIES,
  canCancelRefund,
  canReturnShip,
  defaultRefundSelection,
  hasInProgressRefund,
  isExchangeRefund,
  refundSelectionAmount,
  refundSelectionCount,
  refundStatusMeta,
  refundTimeline,
  refundTypeLabel,
  refundableItems,
  refundTypeAllowed,
  exchangeDiffLabel,
  exchangeSelectionDiff,
  exchangeSelectionSupplement,
  exchangeTargetLabel,
  exchangeTargetOptions,
  returnLogisticsValid,
  needsDiffPay,
  diffPayDeadlineText,
  diffPayStatusText,
  selectionCoversOrder,
  toRefundPayload,
} from '../utils/refund'
import {
  packageTraceOf,
  traceEmptyText,
  traceHint,
  traceNodes,
  traceSummary,
  traceSummaryClass,
  traceTimeText,
} from '../utils/shipTrace'
import type { PackageTrace } from '../utils/shipTrace'
import {
  formatReturnNodeTime,
  returnEmptyText,
  returnHeaderClass,
  returnHeaderText,
  returnHint,
  sortReturnNodes,
} from '../utils/returnTrace'
import type { ReturnTraces } from '../utils/returnTrace'
import type { ExchangeTargetOption } from '../utils/refund'

const route = useRoute()
const router = useRouter()
const order = ref<any>(null)
const failedIds = ref<Set<number>>(new Set())
const commentStates = ref<any[]>([])

const steps = ['提交订单', '支付成功', '商家发货', '确认收货']

/** 该订单的全部售后单（倒序，[0] 为最近一次），v2 一单可多次申请。 */
const refunds = ref<any[]>([])
const refund = computed<any>(() => refunds.value[0] ?? null)
const refundBusy = computed(() => hasInProgressRefund(refunds.value))
/** 剩余可退明细：数量已扣掉历史已退款的部分。 */
const refundItems = computed(() => refundableItems(order.value?.items, refunds.value))
const canApplyNow = computed(
  () => canApplyAfterSale(order.value) && refundItems.value.length > 0 && !refundBusy.value,
)
/** 已完成订单的售后期限提示：临近到期或已超期时用警示色。 */
const afterSaleNotice = computed(() => afterSaleWindowNotice(order.value))
/** 运费：>0 才展示行；整单退款后另起一行「运费已退」（M29）。 */
const freightAmount = computed(() => Number(order.value.freightAmount || 0))
/** 活动减免：>0 才展示行，金额与活动名都是下单快照（M30）。 */
const discountAmount = computed(() => Number(order.value.discountAmount || 0))
const promotionAmount = computed(() => Number(order.value.promotionAmount || 0))
/** 积分抵扣（M32）：下单时用了多少分、抵了多少钱，都是订单快照。 */
const pointsUsed = computed(() => Number(order.value.pointsUsed || 0))
const pointsAmount = computed(() => Number(order.value.pointsAmount || 0))
/** 本单获得的积分：支付成功后按等级倍率发放，整单退款会扣回。 */
const earnedPoints = computed(() => Number(order.value.earnedPoints || 0))
const refundedFreight = computed(() => refundedFreightText(order.value))
/** 待收货订单的自动确认提示：让买家知道不点确认也会在 N 天后自动完成。 */
const autoConfirmTip = computed(() => autoConfirmNotice(order.value))
const packages = computed(() => orderPackages(order.value))
/** 物流轨迹弹层：按包裹序号展示，进弹层时拉一次（服务端已做 10 分钟节流）。 */
const traceVisible = ref(false)
const traceLoading = ref(false)
const traceError = ref('')
const tracePackages = ref<PackageTrace[]>([])
const traceSeq = ref(1)
const currentTrace = computed(() => packageTraceOf(tracePackages.value, traceSeq.value))
const traceNodeList = computed(() => traceNodes(currentTrace.value?.nodes ?? []))
/** 退货物流弹层（M38）：按售后单拉，服务端读时懒同步，10 分钟内不重复拉渠道。 */
const returnTraceVisible = ref(false)
const returnTraceLoading = ref(false)
const returnTraceError = ref('')
const returnTrace = ref<ReturnTraces | null>(null)
const returnTraceNodes = computed(() => sortReturnNodes(returnTrace.value?.nodes ?? []))
/** 待支付倒计时：加载时把 payRemainSeconds 折算成本地截止时间戳，之后每秒自减 */
const payDeadlineMs = ref<number | null>(null)
const nowMs = ref(Date.now())
let payTicker: number | undefined
const payRemain = computed(() =>
  payDeadlineMs.value == null ? null : countdownFrom(payDeadlineMs.value, nowMs.value),
)
const payUrgent = computed(() => payRemain.value != null && countdownUrgent(payRemain.value))
const remainingCount = computed(() => shipRemaining(order.value))
const shippedCount = computed(() => Number(order.value?.shippedItemCount) || 0)
const totalItemCount = computed(() =>
  (order.value?.items ?? []).reduce((sum: number, it: any) => sum + (Number(it.quantity) || 0), 0),
)

const refundVisible = ref(false)
const refundType = ref(REFUND_TYPE_ONLY)
const selection = ref<Record<number, number>>({})
/** 售后原因字典（M28）：进弹层按当前类型拉一次，接口挂了退回本地话术。 */
const reasonDict = ref<RefundReasonOption[]>([])
const reasonCode = ref('')
/** 当前类型可选的原因：字典优先，没有就本地兜底。 */
const reasonChoicesList = computed(() => reasonChoices(reasonDict.value, refundType.value))
const pickedReason = computed(() => selectedReason(reasonChoicesList.value, reasonCode.value))
/** 单选态：字典项用 code，兜底项用话术名，保证视觉上总有一条是选中。 */
const pickedReasonKey = computed(() => pickedReason.value?.code || pickedReason.value?.name || '')
const refundDesc = ref('')
const submitting = ref(false)

const returnAllowed = computed(() => order.value?.status !== 1)
const availableTypes = computed(() =>
  REFUND_TYPES.filter(t => refundTypeAllowed(t.value, order.value?.status)),
)
/** 换货不退钱：表单里不展示金额条，改展示补发说明。 */
const isExchange = computed(() => isExchangeRefund(refundType.value))
const reasonOptions = computed(() => reasonChoicesList.value)
const selectedAmount = computed(() => refundSelectionAmount(refundItems.value, selection.value))
const selectedCount = computed(() => refundSelectionCount(selection.value))
const coverAll = computed(() => selectionCoversOrder(refundItems.value, selection.value))

/** 换规格：orderItemId -> 目标规格（没选就是原样换）。 */
const exchangeTargets = ref<Record<number, ExchangeTargetOption>>({})
const specVisible = ref(false)
const specLoading = ref(false)
const specItem = ref<any>(null)
const specOptions = ref<ExchangeTargetOption[]>([])

/** 本次组合的预计退差价：只算选了「更便宜规格」的明细，提交前给买家看。 */
const expectedDiff = computed(() =>
  isExchange.value ? exchangeSelectionDiff(exchangeTargets.value, selection.value) : 0,
)
/** 本次组合的预计补差价（M18）：目标规格更贵时，商家收货后要先补这笔钱。 */
const expectedSupplement = computed(() =>
  isExchange.value ? exchangeSelectionSupplement(exchangeTargets.value, selection.value) : 0,
)

function targetLabel(item: any): string {
  return exchangeTargetLabel(exchangeTargets.value[item.id])
}

/** 已选目标规格的差价文案（未选或同价返回空串）。 */
function targetDiffText(item: any): string {
  const target = exchangeTargets.value[item.id]
  if (!target || !target.diffAmount) return ''
  return exchangeDiffLabel(target)
}

/** 明细下方差价文案配色：退差价绿、补差价琥珀。 */
function targetDiffClass(item: any): string {
  const target = exchangeTargets.value[item.id]
  return target && target.diffAmount < 0 ? 'supplement' : ''
}

/** 拉同 SPU 的规格列表，前端先按「同价 + 在售 + 非原规格」过滤，后端还会再校验一遍。 */
async function openSpec(item: any) {
  const orderItem = (order.value?.items || []).find((i: any) => i.id === item.id)
  if (!orderItem?.spuId) {
    showToast('该商品暂不支持选择规格')
    return
  }
  specItem.value = item
  specOptions.value = []
  specVisible.value = true
  specLoading.value = true
  try {
    const detail: any = await api.get(`/mall/spus/${orderItem.spuId}`)
    specOptions.value = exchangeTargetOptions(detail?.skus, {
      skuId: Number(orderItem.skuId),
      skuPrice: Number(orderItem.skuPrice),
    })
  } finally {
    specLoading.value = false
  }
}

/** 规格项副文案：退差价 / 同价 / 需补差价 / 无货。 */
function specHint(opt: ExchangeTargetOption): string {
  if (!opt.available) return '暂时无货'
  return exchangeDiffLabel(opt)
}

/** 规格项副文案的颜色：退差价绿色、补差价琥珀色、同价与无货灰色。 */
function specHintClass(opt: ExchangeTargetOption): string {
  if (!opt.available) return 'muted'
  if (opt.diffAmount < 0) return 'supplement'
  return opt.diffAmount > 0 ? 'diff' : 'muted'
}

/** 补差价截止提示：只展示、不拦截，过期也能补。 */
function diffDeadline(r: any): string {
  const deadline = r?.diffPayDeadline || r?.diffPay?.deadline
  return deadline ? diffPayDeadlineText(deadline) : ''
}

const paying = ref(false)

/** 立即补款：当前是 MOCK 渠道，确认后直接到账；真实渠道接入后这里换成唤起收银台。 */
async function payDiff(r: any) {
  if (paying.value) return
  await showConfirmDialog({
    title: '补差价',
    message: `需补 ¥${formatPrice(r.diffAmount)}，当前为模拟支付，确认后立即到账并通知商家补发。`,
    confirmButtonText: '确认支付',
  })
  paying.value = true
  try {
    const created: any = await api.post(`/refunds/${r.id}/diff-pay`, { channel: 'mock' })
    await api.post(`/refunds/${r.id}/diff-pay/${created.payNo}/confirm`)
    showToast('补款成功，等待商家补发')
    await load()
  } finally {
    paying.value = false
  }
}

function chooseTarget(item: any, option: ExchangeTargetOption | null) {
  const next = { ...exchangeTargets.value }
  if (option) next[item.id] = option
  else delete next[item.id]
  exchangeTargets.value = next
  specVisible.value = false
}

const returnVisible = ref(false)
const returnTarget = ref<any>(null)
const returnCompany = ref(RETURN_COMPANIES[0])
const returnTrackingNo = ref('')
const companySheet = ref(false)
const returning = ref(false)

async function load() {
  order.value = await api.get(`/orders/${route.params.id}`)
  // 只有待支付单带 payRemainSeconds；折算成本地截止时间戳后由 ticker 每秒自减
  payDeadlineMs.value =
    order.value?.payRemainSeconds == null
      ? null
      : deadlineFromRemain(order.value.payRemainSeconds, Date.now())
  nowMs.value = Date.now()
  refunds.value = ((await api.get(`/orders/${route.params.id}/refunds`)) as any[]) || []
  // 已完成订单额外查一次评价状态，用于把按钮切成「已评价」
  commentStates.value =
    order.value?.status === 3 ? await orderCommentState(route.params.id as string) : []
}

const allCommented = computed(
  () => commentStates.value.length > 0 && commentStates.value.every((s: any) => s.commented),
)

function stepActive(status: number): number {
  if (status === 0) return 0
  if (status === 1) return 1
  if (status === 2) return 2
  if (status === 3) return 3
  return 0
}

async function cancel() {
  await showConfirmDialog({ message: '确定取消该订单？' })
  await api.put(`/orders/${route.params.id}/cancel`)
  showToast('已取消')
  load()
}
async function confirmReceive() {
  await showConfirmDialog({ message: '确认已收到商品？' })
  await api.put(`/orders/${route.params.id}/confirm`)
  showToast('已确认收货')
  load()
}

function openRefund() {
  reasonDict.value = []
  refundType.value = REFUND_TYPE_ONLY
  selection.value = defaultRefundSelection(refundItems.value)
  exchangeTargets.value = {}
  reasonCode.value = defaultReasonCode(reasonChoicesList.value)
  refundDesc.value = ''
  refundVisible.value = true
  loadReasons()
}

/** 拉当前类型的可选原因；失败不阻断申请，自动退回本地话术。 */
async function loadReasons() {
  try {
    const list: any = await api.get('/mall/refund-reasons', { params: { type: refundType.value } })
    reasonDict.value = Array.isArray(list) ? list : []
  } catch {
    reasonDict.value = []
  }
  reasonCode.value = keepReasonCode(reasonCode.value, reasonChoicesList.value)
}

/** 点某条原因：字典项记 code，兜底项记空串（提交时按 name 落自由文本）。 */
function pickReason(choice: RefundReasonChoice) {
  reasonCode.value = choice.code
}

// 切类型后重新拉一份可用原因；原选择仍属于新类型就保留，不属于则回到第一条
watch(refundType, () => {
  if (!refundVisible.value) return
  loadReasons()
})

function toggleItem(item: { id: number; remain: number }, checked: boolean) {
  selection.value = { ...selection.value, [item.id]: checked ? item.remain : 0 }
}

function setQuantity(item: { id: number; remain: number }, value: number) {
  const qty = Math.min(Math.max(1, value || 1), item.remain)
  selection.value = { ...selection.value, [item.id]: qty }
}

async function submitRefund() {
  if (submitting.value) return
  if (selectedCount.value <= 0) {
    showToast('请选择要售后的商品')
    return
  }
  submitting.value = true
  try {
    const targets: Record<number, number> = {}
    if (isExchange.value) {
      for (const [id, target] of Object.entries(exchangeTargets.value)) {
        targets[Number(id)] = target.skuId
      }
    }
    const reasonField = reasonPayload(reasonOptions.value, reasonCode.value)
    if (!reasonField) {
      showToast(reasonRequiredNotice(refundType.value))
      return
    }
    await postIdempotent(`/orders/${route.params.id}/refunds`, {
      type: refundType.value,
      items: toRefundPayload(selection.value, targets),
      ...reasonField,
      description: refundDesc.value || undefined,
    }, idemScope.refund(String(route.params.id)))
    refundVisible.value = false
    const doneText =
      refundType.value === REFUND_TYPE_EXCHANGE
        ? '换货申请已提交'
        : refundType.value === 2
          ? '退货退款申请已提交'
          : '退款申请已提交'
    showToast(doneText)
    await load()
  } finally {
    submitting.value = false
  }
}

async function cancelRefund(target: any) {
  const message =
    target.status === 4
      ? '撤销后需重新申请售后，确定撤销？'
      : '撤销后订单将回到申请前的状态，确定撤销？'
  await showConfirmDialog({ message })
  await api.put(`/refunds/${target.id}/cancel`)
  showToast('已撤销售后申请')
  await load()
}

function openReturn(target: any) {
  returnTarget.value = target
  returnCompany.value = target.returnCompany || RETURN_COMPANIES[0]
  returnTrackingNo.value = target.returnTrackingNo || ''
  returnVisible.value = true
}

function pickCompany(company: string) {
  returnCompany.value = company
  companySheet.value = false
}

async function submitReturn() {
  if (returning.value) return
  if (!returnLogisticsValid(returnCompany.value, returnTrackingNo.value)) {
    showToast('请填写快递公司与至少 4 位运单号')
    return
  }
  returning.value = true
  try {
    await api.put(`/refunds/${returnTarget.value.id}/return`, {
      company: returnCompany.value,
      trackingNo: returnTrackingNo.value.trim(),
    })
    returnVisible.value = false
    showToast('物流已提交，等待商家收货')
    await load()
  } finally {
    returning.value = false
  }
}

async function copyTracking(no: string) {
  if (!no) return
  let copied: boolean
  try {
    await navigator.clipboard.writeText(no)
    copied = true
  } catch {
    // 非安全上下文（http 局域网访问）没有 clipboard，退回隐藏 textarea + execCommand
    const area = document.createElement('textarea')
    area.value = no
    area.style.position = 'fixed'
    area.style.opacity = '0'
    document.body.appendChild(area)
    area.select()
    copied = document.execCommand('copy')
    document.body.removeChild(area)
  }
  showToast(copied ? '运单号已复制' : '请长按单号手动复制')
}

async function openTrace(seq: number) {
  traceSeq.value = seq
  traceVisible.value = true
  traceLoading.value = true
  traceError.value = ''
  try {
    const data = await orderTraces(route.params.id as string)
    tracePackages.value = data.packages || []
  } catch (e: any) {
    traceError.value = e?.msg || '轨迹加载失败，请稍后重试'
    tracePackages.value = []
  } finally {
    traceLoading.value = false
  }
}

function timeText(value?: string): string {
  return value ? value.replace('T', ' ') : ''
}

/** 退货物流弹层：只在退货退款/换货且有退货单号时入口可见。 */
function canViewReturnTrace(item: any): boolean {
  return (item?.type === 2 || item?.type === 3) && !!item?.returnTrackingNo
}

async function openReturnTrace(item: any) {
  returnTrace.value = null
  returnTraceError.value = ''
  returnTraceVisible.value = true
  returnTraceLoading.value = true
  try {
    returnTrace.value = await refundReturnTraces(item.id)
  } catch (e: any) {
    returnTraceError.value = e?.msg || '退货轨迹加载失败，请稍后重试'
  } finally {
    returnTraceLoading.value = false
  }
}

// 同一组件实例在订单之间跳转时（列表 → 另一张单）要重新拉数据，否则会显示上一张单的售后
watch(
  () => route.params.id,
  () => {
    // 切到另一张单时先收起上一张单的弹层，避免残留的勾选/物流表单串单
    refundVisible.value = false
    returnVisible.value = false
    traceVisible.value = false
    tracePackages.value = []
    returnTraceVisible.value = false
    returnTrace.value = null
    load()
  },
)

onUnmounted(() => {
  if (payTicker) window.clearInterval(payTicker)
})

onMounted(async () => {
  payTicker = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 1000)
  await load()
  // 从订单列表点「申请售后」带 ?refund=1 过来时直接弹表单
  if (route.query.refund === '1' && canApplyNow.value) openRefund()
})
</script>

<template>
  <div v-if="order" class="page order-detail">
    <van-nav-bar title="订单详情" left-arrow @click-left="router.push('/orders')" />
    <div class="status-hero" :style="{ background: orderStatusMeta(order.status).color }">
      <div class="status-label">{{ orderStatusMeta(order.status).label }}</div>
      <div v-if="!(order.status === 0 && payRemain !== null)" class="status-tip">
        {{ orderStatusMeta(order.status).tip }}
      </div>
      <div v-if="order.status === 0 && payRemain !== null" class="status-countdown">
        <template v-if="payRemain > 0">
          请在
          <b :class="{ urgent: payUrgent }">{{ countdownText(payRemain) }}</b>
          内完成支付，超时自动关闭
        </template>
        <template v-else>已超时，订单即将自动关闭；如仍可支付请尽快完成</template>
      </div>
    </div>

    <div v-if="autoConfirmTip" class="card auto-confirm-notice">
      {{ autoConfirmTip }}
    </div>

    <div v-if="packages.length" class="card logistics-card">
      <div class="card-title">
        物流信息
        <span v-if="packages.length > 1" class="package-count"
          >共 {{ packages.length }} 个包裹</span
        >
      </div>
      <div v-for="pack in packages" :key="pack.seq" class="package-block">
        <div class="logistics-row">
          <span v-if="packages.length > 1" class="package-badge">包裹 {{ pack.seq }}</span>
          <span class="logistics-company">{{ pack.company }}</span>
          <span class="logistics-no">{{ pack.trackingNo }}</span>
          <button class="copy-btn" @click="copyTracking(pack.trackingNo)">复制</button>
        </div>
        <div class="logistics-meta">
          <span v-if="pack.shipTime">发货时间 {{ timeText(pack.shipTime) }}</span>
          <span v-if="pack.itemCount" class="package-items">
            {{ pack.shipTime ? ' · ' : '' }}本次 {{ pack.itemCount }} 件
          </span>
        </div>
        <button class="trace-btn" @click="openTrace(pack.seq)">
          查看物流轨迹<span class="trace-arrow">›</span>
        </button>
      </div>
      <div v-if="remainingCount > 0" class="package-remaining">
        商家已发出 {{ shippedCount }}/{{ totalItemCount }} 件，剩余商品将尽快发出
      </div>
    </div>

    <div v-if="order.status <= 3" class="steps-card">
      <van-steps :active="stepActive(order.status)" active-color="#4f46e5">
        <van-step v-for="s in steps" :key="s">{{ s }}</van-step>
      </van-steps>
    </div>

    <div v-if="earnedPoints > 0 && Number(order.status) !== 6" class="card points-earned">
      <span>本单获得 <b>{{ earnedPoints }}</b> 积分</span>
      <span class="muted">按会员等级倍率发放，整单退款将扣回</span>
    </div>

    <div class="card">
      <div class="card-title">商品信息</div>
      <div v-for="it in order.items" :key="it.id" class="item">
        <div class="item-cover">
          <img
            v-if="it.mainImage && !failedIds.has(it.id)"
            :src="it.mainImage"
            :alt="it.skuName"
            @error="failedIds.add(it.id)"
          />
          <div v-else class="goods-img">{{ it.skuName?.slice(0, 1) }}</div>
        </div>
        <div class="item-info">
          <div class="item-name">{{ it.spuName || it.skuName }}</div>
          <div class="item-sku muted">{{ it.skuName }}</div>
          <div class="item-meta">
            <span class="price">¥{{ formatPrice(it.skuPrice) }}</span>
            <span
              v-if="Number(it.originPrice) > Number(it.skuPrice)"
              class="origin-price"
              >¥{{ formatPrice(it.originPrice) }}</span
            >
            <span class="muted">× {{ it.quantity }}</span>
          </div>
        </div>
      </div>
      <div class="amount-row sub">
        <span>商品总额</span>
        <span class="muted">¥{{ formatPrice(order.totalAmount) }}</span>
      </div>
      <div v-if="discountAmount > 0" class="amount-row sub">
        <span>限时折扣</span>
        <span class="coupon-cut">-¥{{ formatPrice(discountAmount) }}</span>
      </div>
      <div v-if="promotionAmount > 0" class="amount-row sub">
        <span>活动优惠{{ order.promotionName ? '（' + order.promotionName + '）' : '' }}</span>
        <span class="coupon-cut">-¥{{ formatPrice(promotionAmount) }}</span>
      </div>
      <div v-if="Number(order.couponAmount) > 0" class="amount-row sub">
        <span>优惠券{{ order.couponName ? '（' + order.couponName + '）' : '' }}</span>
        <span class="coupon-cut">-¥{{ formatPrice(order.couponAmount) }}</span>
      </div>
      <div v-if="pointsAmount > 0" class="amount-row sub">
        <span>积分抵扣<em v-if="pointsUsed > 0" class="points-used">{{ pointsUsed }} 积分</em></span>
        <span class="coupon-cut">-¥{{ formatPrice(pointsAmount) }}</span>
      </div>
      <div v-if="freightAmount > 0" class="amount-row sub">
        <span>运费</span>
        <span class="muted">¥{{ formatPrice(freightAmount) }}</span>
      </div>
      <div class="amount-row">
        <span>实付金额</span>
        <span class="price" style="font-size: 18px">¥{{ formatPrice(order.payAmount) }}</span>
      </div>
      <div v-if="refundedFreight" class="amount-row sub freight-refund">
        <span>整单退款已退运费</span>
        <span class="coupon-cut">-¥{{ formatPrice(order.refundedFreight) }}</span>
      </div>
    </div>

    <div
      v-if="afterSaleNotice"
      class="card after-sale-notice"
      :class="{ warn: afterSaleNotice.warn }"
    >
      {{ afterSaleNotice.text }}
    </div>

    <div v-for="r in refunds" :key="r.id" class="card refund-card">
      <div class="refund-head">
        <span class="card-title" style="margin: 0">售后信息</span>
        <span class="type-tag">{{ refundTypeLabel(r.type) }}</span>
        <span class="refund-status" :style="{ color: refundStatusMeta(r.status).color }">{{
          refundStatusMeta(r.status).label
        }}</span>
      </div>

      <div class="refund-timeline">
        <div
          v-for="(s, i) in refundTimeline(r).steps"
          :key="s.label"
          class="tl-node"
          :class="{ done: i < refundTimeline(r).active, current: i === refundTimeline(r).active }"
        >
          <div class="tl-dot"></div>
          <div class="tl-label">{{ s.label }}</div>
        </div>
      </div>

      <div class="refund-items">
        <div v-for="it in r.items" :key="it.orderItemId" class="refund-item">
          <span class="muted"
            >{{ it.skuName
            }}<template v-if="it.exchangeSkuName"> → {{ it.exchangeSkuName }}</template> ×
            {{ it.quantity }}</span
          >
          <span v-if="isExchangeRefund(r.type)" class="muted">换货</span>
          <span v-else class="price">¥{{ formatPrice(it.amount) }}</span>
        </div>
      </div>

      <div class="kv">
        <span>售后单号</span><span>{{ r.refundNo }}</span>
      </div>
      <div v-if="!isExchangeRefund(r.type)" class="kv">
        <span>退款金额</span>
        <span class="price">¥{{ formatPrice(r.amount) }}</span>
      </div>
      <div v-else class="kv">
        <span>换货</span>
        <span>{{ r.exchangeSummary || '补发同款同数量，无退款' }}</span>
      </div>
      <div v-if="isExchangeRefund(r.type) && r.diffAmount && r.diffDirection !== 2" class="kv">
        <span>退差价</span>
        <span class="price">¥{{ formatPrice(r.diffAmount) }}</span>
      </div>
      <div v-if="isExchangeRefund(r.type) && r.diffAmount && r.diffDirection !== 2" class="kv">
        <span>差价退款</span>
        <span v-if="r.diffRefundNo">已原路退回 · {{ r.diffRefundNo }}</span>
        <span v-else class="muted">补发完成后自动退回</span>
      </div>
      <div v-if="isExchangeRefund(r.type) && r.diffDirection === 2 && r.diffAmount" class="kv">
        <span>补差价</span>
        <span class="supplement-text">¥{{ formatPrice(r.diffAmount) }}</span>
      </div>
      <div v-if="isExchangeRefund(r.type) && r.diffDirection === 2 && r.diffAmount" class="kv">
        <span>补款状态</span>
        <span v-if="r.diffPay?.status === 1"
          >已到账<template v-if="r.diffPay.payTime">
            · {{ timeText(r.diffPay.payTime) }}</template
          ></span
        >
        <span v-else class="muted">{{ diffPayStatusText(r.diffPay) }}</span>
      </div>
      <div class="kv">
        <span>商品件数</span><span>{{ r.itemCount }} 种 · {{ r.quantityTotal }} 件</span>
      </div>
      <div class="kv">
        <span>售后原因</span><span>{{ r.reason }}</span>
      </div>
      <div v-if="r.description" class="kv">
        <span>补充说明</span><span>{{ r.description }}</span>
      </div>
      <div class="kv">
        <span>申请时间</span><span>{{ timeText(r.applyTime) }}</span>
      </div>
      <div v-if="r.auditTime && r.auditTime !== r.applyTime" class="kv">
        <span>审核时间</span><span>{{ timeText(r.auditTime) }}</span>
      </div>
      <div v-if="r.returnCompany || r.returnTrackingNo" class="kv">
        <span>退货物流</span>
        <span>
          {{ r.returnCompany || '—' }} {{ r.returnTrackingNo || '' }}
          <button v-if="canViewReturnTrace(r)" class="trace-link" @click="openReturnTrace(r)">
            查看退货物流 ›
          </button>
        </span>
      </div>
      <div v-if="r.returnTime" class="kv">
        <span>寄出时间</span><span>{{ timeText(r.returnTime) }}</span>
      </div>
      <div v-if="r.receiveTime" class="kv">
        <span>商家收货</span><span>{{ timeText(r.receiveTime) }}</span>
      </div>
      <div v-if="r.reshipCompany || r.reshipTrackingNo" class="kv">
        <span>补发物流</span>
        <span>{{ r.reshipCompany || '—' }} {{ r.reshipTrackingNo || '' }}</span>
      </div>
      <div v-if="r.reshipTime" class="kv">
        <span>补发时间</span><span>{{ timeText(r.reshipTime) }}</span>
      </div>
      <div v-if="r.refundTime" class="kv">
        <span>到账时间</span><span>{{ timeText(r.refundTime) }}</span>
      </div>
      <div v-if="r.rejectReason" class="kv">
        <span>拒绝理由</span><span>{{ r.rejectReason }}</span>
      </div>
      <div v-if="needsDiffPay(r)" class="diff-pay-box">
        <div class="diff-pay-head">
          待补差价 <b class="supplement-text">¥{{ formatPrice(r.diffAmount) }}</b>
        </div>
        <div v-if="diffDeadline(r)" class="diff-pay-deadline">{{ diffDeadline(r) }}</div>
        <div class="muted diff-pay-note">
          补款到账后商家立即补发所选规格；补款只补差价，不动订单金额
        </div>
      </div>
      <div v-if="r.closeReason" class="refund-closed">
        <div class="closed-reason">{{ r.closeReason }}</div>
        <div class="closed-note">
          售后名额与额度已释放，可对本单同一件商品重新申请；如你已寄出商品，请联系商家处理。
        </div>
      </div>
      <div class="refund-tip">{{ refundStatusMeta(r.status).tip }}</div>
      <div
        v-if="canCancelRefund(r.status) || canReturnShip(r.status) || needsDiffPay(r)"
        class="refund-actions"
      >
        <van-button
          v-if="needsDiffPay(r)"
          size="small"
          round
          type="primary"
          :loading="paying"
          @click="payDiff(r)"
          >立即补款</van-button
        >
        <van-button
          v-if="canReturnShip(r.status)"
          size="small"
          round
          type="primary"
          @click="openReturn(r)"
          >填写退货物流</van-button
        >
        <van-button
          v-if="canCancelRefund(r.status)"
          size="small"
          round
          plain
          type="danger"
          @click="cancelRefund(r)"
          >撤销申请</van-button
        >
      </div>
    </div>

    <div class="card">
      <div class="card-title">订单信息</div>
      <div class="kv">
        <span>订单编号</span><span>{{ order.orderNo }}</span>
      </div>
      <div class="kv">
        <span>下单时间</span><span>{{ timeText(order.createdAt) }}</span>
      </div>
      <div v-if="order.payTime" class="kv">
        <span>支付时间</span><span>{{ timeText(order.payTime) }}</span>
      </div>
      <div v-if="order.shipTime" class="kv">
        <span>发货时间</span><span>{{ timeText(order.shipTime) }}</span>
      </div>
      <div v-if="order.finishTime" class="kv">
        <span>确认收货</span><span>{{ timeText(order.finishTime) }}</span>
      </div>
      <div v-if="order.remark" class="kv">
        <span>备注</span><span>{{ order.remark }}</span>
      </div>
    </div>

    <OrderInvoiceCard
      v-if="order"
      :order-id="order.id"
      :order-status="order.status"
      :pay-amount="order.payAmount || 0"
      :refunded-amount="order.refundedAmount || 0"
      :refunded-freight="order.refundedFreight || 0"
    />

    <div style="height: 70px"></div>
    <div class="action-bar">
      <template v-if="order.status === 0">
        <van-button round plain type="default" @click="cancel">取消订单</van-button>
        <van-button round type="primary" @click="router.push(`/pay/${order.id}`)"
          >去支付</van-button
        >
      </template>
      <template v-else-if="order.status === 2">
        <van-button v-if="canApplyNow" round plain type="default" @click="openRefund"
          >申请售后</van-button
        >
        <van-button round type="primary" @click="confirmReceive">确认收货</van-button>
      </template>
      <template v-else-if="order.status === 3">
        <van-button
          round
          plain
          type="default"
          :disabled="allCommented"
          @click="router.push(`/comment/${order.id}`)"
          >{{ allCommented ? '已评价' : '评价商品' }}</van-button
        >
        <van-button v-if="canApplyNow" round plain type="default" @click="openRefund"
          >申请售后</van-button
        >
        <van-button round type="primary" @click="router.push('/home')">继续逛逛</van-button>
      </template>
      <template v-else-if="order.status === 1">
        <van-button round plain type="default" @click="router.push('/orders')">返回订单</van-button>
        <van-button v-if="canApplyNow" round type="primary" @click="openRefund"
          >申请售后</van-button
        >
      </template>
      <template v-else-if="order.status === 5">
        <van-button round plain type="default" @click="router.push('/orders')">返回订单</van-button>
        <van-button
          v-if="refund && canReturnShip(refund.status)"
          round
          type="primary"
          @click="openReturn(refund)"
          >填写退货物流</van-button
        >
        <van-button
          v-if="refund && canCancelRefund(refund.status)"
          round
          type="danger"
          plain
          @click="cancelRefund(refund)"
          >撤销申请</van-button
        >
      </template>
      <van-button v-else round plain type="default" @click="router.push('/home')"
        >继续逛逛</van-button
      >
    </div>

    <van-popup
      v-model:show="traceVisible"
      position="bottom"
      round
      closeable
      :style="{ padding: '18px 16px 24px', maxHeight: '82vh', overflowY: 'auto' }"
    >
      <div class="trace-title">物流轨迹</div>
      <div v-if="traceLoading" class="trace-loading">正在加载轨迹…</div>
      <div v-else-if="traceError" class="trace-loading">{{ traceError }}</div>
      <template v-else-if="currentTrace">
        <div class="trace-head">
          <div class="trace-head-main">
            <span class="trace-company">{{ currentTrace.company }}</span>
            <span class="trace-no">{{ currentTrace.trackingNo }}</span>
            <button class="copy-btn" @click="copyTracking(currentTrace.trackingNo)">复制</button>
          </div>
          <span class="trace-pill" :class="traceSummaryClass(currentTrace)">{{
            traceSummary(currentTrace)
          }}</span>
        </div>
        <div v-if="traceNodeList.length" class="trace-timeline">
          <div
            v-for="(node, i) in traceNodeList"
            :key="node.nodeTime + node.statusCode"
            class="trace-node"
            :class="{ latest: i === 0 }"
          >
            <span class="trace-dot"></span>
            <div class="trace-node-body">
              <div class="trace-node-desc">{{ node.description }}</div>
              <div class="trace-node-meta">
                <span>{{ traceTimeText(node.nodeTime) }}</span>
                <span v-if="node.location" class="trace-node-loc">{{ node.location }}</span>
              </div>
            </div>
          </div>
        </div>
        <div v-else class="trace-loading">{{ traceEmptyText(currentTrace) }}</div>
        <div class="trace-hint">{{ traceHint(currentTrace) }}</div>
      </template>
      <div v-else class="trace-loading">暂无物流轨迹</div>
    </van-popup>

    <van-popup
      v-model:show="returnTraceVisible"
      position="bottom"
      round
      closeable
      :style="{ padding: '18px 16px 24px', maxHeight: '82vh', overflowY: 'auto' }"
    >
      <div class="trace-title">退货物流</div>
      <div v-if="returnTraceLoading" class="trace-loading">正在加载退货轨迹…</div>
      <div v-else-if="returnTraceError" class="trace-loading">{{ returnTraceError }}</div>
      <template v-else-if="returnTrace">
        <div class="trace-head">
          <div class="trace-head-main">
            <span class="trace-company">{{ returnTrace.company || '—' }}</span>
            <span class="trace-no">{{ returnTrace.trackingNo || '' }}</span>
            <button
              v-if="returnTrace.trackingNo"
              class="copy-btn"
              @click="copyTracking(returnTrace.trackingNo)"
              >复制</button
            >
          </div>
          <span class="trace-pill" :class="returnHeaderClass(returnTrace)">{{
            returnHeaderText(returnTrace)
          }}</span>
        </div>
        <div v-if="returnTraceNodes.length" class="trace-timeline">
          <div
            v-for="(node, i) in returnTraceNodes"
            :key="node.nodeTime + node.statusCode"
            class="trace-node"
            :class="{ latest: i === 0 }"
          >
            <span class="trace-dot"></span>
            <div class="trace-node-body">
              <div class="trace-node-desc">{{ node.description }}</div>
              <div class="trace-node-meta">
                <span>{{ formatReturnNodeTime(node.nodeTime) }}</span>
                <span v-if="node.location" class="trace-node-loc">{{ node.location }}</span>
              </div>
            </div>
          </div>
        </div>
        <div v-else class="trace-loading">{{ returnEmptyText(returnTrace) }}</div>
        <div class="trace-hint">{{ returnHint(returnTrace) }}</div>
      </template>
      <div v-else class="trace-loading">暂无退货物流</div>
    </van-popup>

    <van-popup
      v-model:show="refundVisible"
      position="bottom"
      round
      closeable
      :style="{ padding: '18px 16px 24px', maxHeight: '88vh', overflowY: 'auto' }"
    >
      <div class="refund-form-title">申请售后</div>
      <div class="refund-form-sub">
        {{
          isExchange
            ? '换货不收退款，商家收到退回商品后补发所选规格；更便宜的退差价，更贵的补差价'
            : '金额按「成交单价 × 退款数量」自动计算，无需填写'
        }}
      </div>

      <div class="section-label">售后类型</div>
      <van-radio-group v-model="refundType" class="type-group">
        <div
          v-for="t in availableTypes"
          :key="t.value"
          class="type-option"
          :class="{ active: refundType === t.value }"
          @click="refundType = t.value"
        >
          <van-radio :name="t.value" />
          <div class="type-info">
            <div class="type-label">{{ t.label }}</div>
            <div class="type-desc">{{ t.desc }}</div>
          </div>
        </div>
      </van-radio-group>
      <div v-if="!returnAllowed" class="type-hint">订单还未发货，只能申请仅退款</div>

      <div class="section-label">售后商品</div>
      <div v-for="it in refundItems" :key="it.id" class="pick-item">
        <van-checkbox
          :model-value="(selection[it.id] || 0) > 0"
          @update:model-value="(v: boolean) => toggleItem(it, v)"
        />
        <div class="pick-info">
          <div class="pick-name">{{ it.skuName }}</div>
          <div class="pick-meta muted">
            ¥{{ formatPrice(it.skuPrice) }} · 已退 {{ it.refundedQuantity }} / 共
            {{ it.quantity }} 件
          </div>
          <div v-if="isExchange" class="pick-target" @click="openSpec(it)">
            <span class="muted">换为</span>
            <span class="target-name">{{ targetLabel(it) }}</span>
            <van-icon name="arrow" size="12" />
          </div>
          <div v-if="targetDiffText(it)" class="pick-diff" :class="targetDiffClass(it)">
            {{ targetDiffText(it) }}
          </div>
        </div>
        <van-stepper
          :model-value="selection[it.id] || 1"
          :min="1"
          :max="it.remain"
          integer
          @update:model-value="(v: number | string) => setQuantity(it, Number(v))"
        />
      </div>
      <div class="amount-bar">
        <span class="muted">共 {{ selectedCount }} 件</span>
        <span v-if="isExchange">
          本次换货 <b class="price">0 元</b>
          <template v-if="expectedDiff > 0">
            ，预计退回差价 <b class="price">¥{{ formatPrice(expectedDiff) }}</b>
          </template>
          <template v-if="expectedSupplement > 0">
            ，需补差价 <b class="supplement-text">¥{{ formatPrice(expectedSupplement) }}</b>
          </template>
        </span>
        <span v-else
          >本次退款 <b class="price">¥{{ formatPrice(selectedAmount) }}</b></span
        >
      </div>
      <div v-if="isExchange" class="type-hint">
        换货按所选规格同数量补发，申请期间订单状态与金额都不变
        <template v-if="expectedDiff > 0">
          ；所选规格更便宜，补发完成后差价 ¥{{ formatPrice(expectedDiff) }} 原路退回
        </template>
        <template v-if="expectedSupplement > 0">
          ；所选规格更贵，商家收货后需补差价 ¥{{ formatPrice(expectedSupplement) }}，到账即补发
        </template>
      </div>
      <div v-else-if="coverAll" class="type-hint">
        已覆盖订单全部剩余商品，提交后订单进入「退款中」，商家处理期间不可发货
      </div>

      <div class="section-label">申请原因</div>
      <van-radio-group :model-value="pickedReasonKey" class="refund-reasons">
        <van-cell-group inset>
          <van-cell
            v-for="opt in reasonOptions"
            :key="opt.code || opt.name"
            :title="opt.name"
            clickable
            @click="pickReason(opt)"
          >
            <template #right-icon>
              <van-radio :name="opt.code || opt.name" />
            </template>
          </van-cell>
        </van-cell-group>
      </van-radio-group>
      <van-field
        v-model="refundDesc"
        type="textarea"
        rows="2"
        maxlength="200"
        show-word-limit
        placeholder="补充说明（选填），例如商品问题、沟通结果"
        style="margin-top: 12px; border-radius: 10px"
      />
      <van-button
        type="primary"
        block
        round
        :loading="submitting"
        :disabled="selectedCount === 0"
        style="margin-top: 16px"
        @click="submitRefund"
        >提交申请</van-button
      >
    </van-popup>

    <van-popup
      v-model:show="specVisible"
      position="bottom"
      round
      closeable
      :style="{ padding: '18px 16px 24px', maxHeight: '80vh', overflowY: 'auto' }"
    >
      <div class="refund-form-title">选择换货规格</div>
      <div class="refund-form-sub">
        只列同款在售规格：更便宜补发完成后退差价，更贵需先补差价再补发
      </div>
      <van-loading v-if="specLoading" style="padding: 24px 0" vertical>加载规格…</van-loading>
      <template v-else>
        <div
          class="spec-option"
          :class="{ active: specItem && !exchangeTargets[specItem.id] }"
          @click="chooseTarget(specItem, null)"
        >
          <span>同款同规格（{{ specItem?.skuName }}）</span>
          <van-icon v-if="specItem && !exchangeTargets[specItem.id]" name="success" />
        </div>
        <div
          v-for="opt in specOptions"
          :key="opt.skuId"
          class="spec-option"
          :class="{
            disabled: !opt.available,
            active: specItem && exchangeTargets[specItem.id]?.skuId === opt.skuId,
          }"
          @click="opt.available && chooseTarget(specItem, opt)"
        >
          <span class="spec-name">
            {{ opt.name }}
            <span class="spec-hint" :class="specHintClass(opt)">{{ specHint(opt) }}</span>
          </span>
          <span class="price">¥{{ formatPrice(opt.price) }}</span>
        </div>
        <div v-if="!specOptions.length" class="type-hint">
          该商品暂无其他在售规格，可原样换同款同规格
        </div>
      </template>
    </van-popup>

    <van-popup
      v-model:show="returnVisible"
      position="bottom"
      round
      closeable
      :style="{ padding: '18px 16px 24px' }"
    >
      <div class="refund-form-title">填写退货物流</div>
      <div class="refund-form-sub">商家确认收到货并验货后，退款将自动原路退回</div>
      <van-cell-group inset style="margin-top: 14px">
        <van-field
          :model-value="returnCompany"
          readonly
          is-link
          label="快递公司"
          placeholder="请选择"
          @click="companySheet = true"
        />
        <van-field
          v-model="returnTrackingNo"
          label="运单号"
          maxlength="40"
          placeholder="请填写快递单号"
          clearable
        />
      </van-cell-group>
      <van-button
        type="primary"
        block
        round
        :loading="returning"
        style="margin-top: 16px"
        @click="submitReturn"
        >提交物流</van-button
      >
    </van-popup>

    <van-action-sheet
      v-model:show="companySheet"
      :actions="RETURN_COMPANIES.map(c => ({ name: c }))"
      cancel-text="取消"
      close-on-click-action
      @select="(action: any) => pickCompany(action.name)"
    />
  </div>
</template>

<style scoped>
.freight-refund {
  color: #94a3b8;
}

.status-hero {
  color: #fff;
  padding: 24px 20px;
}
.status-label {
  font-size: 22px;
  font-weight: 800;
}
.status-tip {
  font-size: 13px;
  opacity: 0.9;
  margin-top: 6px;
}
.status-countdown {
  display: inline-block;
  margin-top: 10px;
  padding: 5px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.18);
  font-size: 12.5px;
}
.status-countdown b {
  font-size: 15px;
  font-variant-numeric: tabular-nums;
}
.status-countdown b.urgent {
  color: #ffe08a;
}
.steps-card {
  background: #fff;
  margin: 10px 12px 0;
  border-radius: 12px;
  padding: 14px 6px 4px;
}
.card {
  background: #fff;
  margin: 10px 12px 0;
  border-radius: 12px;
  padding: 14px;
}
.card-title {
  font-size: 14px;
  font-weight: 700;
  margin-bottom: 10px;
}
.item {
  display: flex;
  gap: 10px;
  padding: 8px 0;
}
.item-cover {
  width: 60px;
  height: 60px;
  border-radius: 8px;
  overflow: hidden;
  flex-shrink: 0;
}
.item-info {
  flex: 1;
}
.item-name {
  font-size: 13px;
  font-weight: 600;
}
.item-sku {
  font-size: 11px;
  margin-top: 2px;
}
.origin-price {
  color: #a3a8b8;
  font-size: 11px;
  text-decoration: line-through;
}
.item-meta {
  display: flex;
  justify-content: space-between;
  margin-top: 8px;
  font-size: 13px;
}
.amount-row.sub {
  border-top: none;
  padding-top: 4px;
  margin-top: 0;
  color: #6b7280;
}
.points-used {
  font-size: 11px;
  color: #94a3b8;
  font-style: normal;
  margin-left: 6px;
}

.points-earned {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  color: #b45309;
}

.points-earned b {
  color: #b45309;
}

.points-earned .muted {
  font-size: 11px;
}

.coupon-cut {
  color: #e5484d;
  font-weight: 700;
}
.amount-row {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  align-items: baseline;
  border-top: 1px solid var(--line);
  padding-top: 12px;
  margin-top: 6px;
  font-size: 13px;
}
.kv {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  padding: 7px 0;
  color: #5a6072;
  gap: 12px;
}
.kv span:first-child {
  color: var(--muted);
  flex-shrink: 0;
}
.kv span:last-child {
  text-align: right;
  word-break: break-all;
  user-select: text;
}
.action-bar {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  background: #fff;
  border-top: 1px solid var(--line);
  padding: 10px 14px;
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.action-bar :deep(.van-button--plain) {
  background: #fff;
}
.refund-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.refund-status {
  margin-left: auto;
  font-size: 13px;
  font-weight: 700;
}
.type-tag {
  font-size: 11px;
  color: #4f46e5;
  background: #eef2ff;
  border-radius: 6px;
  padding: 2px 6px;
  font-style: normal;
}
.refund-closed {
  margin: 8px 0 4px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #f4f5f7;
}
.closed-reason {
  font-size: 13px;
  font-weight: 600;
  color: #6b7280;
}
.closed-note {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  color: #9aa0b4;
}
.refund-timeline {
  display: flex;
  margin: 16px 0 10px;
}
.tl-node {
  flex: 1;
  position: relative;
  text-align: center;
}
.tl-node::before {
  content: '';
  position: absolute;
  top: 4px;
  left: -50%;
  width: 100%;
  height: 2px;
  background: #e3e6ef;
}
.tl-node:first-child::before {
  display: none;
}
.tl-node.done::before,
.tl-node.current::before {
  background: #4f46e5;
}
.tl-dot {
  position: relative;
  z-index: 1;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #dfe3ee;
  margin: 0 auto;
}
.tl-node.done .tl-dot {
  background: #4f46e5;
}
.tl-node.current .tl-dot {
  background: #4f46e5;
  box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.16);
}
.tl-label {
  margin-top: 7px;
  font-size: 10px;
  color: var(--muted);
  white-space: nowrap;
}
.tl-node.done .tl-label,
.tl-node.current .tl-label {
  color: #4f46e5;
  font-weight: 600;
}
.refund-items {
  background: #f8f9fc;
  border-radius: 8px;
  padding: 8px 10px;
  margin: 8px 0;
}
.refund-item {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  padding: 3px 0;
}
.refund-tip {
  margin-top: 10px;
  font-size: 12px;
  color: var(--muted);
  background: #f6f7fb;
  border-radius: 8px;
  padding: 8px 10px;
}
.auto-confirm-notice {
  font-size: 12px;
  color: #0369a1;
  background: #f0f9ff;
  border: 1px solid #bae6fd;
}
.logistics-card {
  background: linear-gradient(135deg, #f8faff, #eef2ff);
  border: 1px solid #e0e7ff;
}
.logistics-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.logistics-company {
  font-size: 13px;
  font-weight: 600;
  color: #1e1b4b;
}
.logistics-no {
  flex: 1;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 13px;
  letter-spacing: 0.4px;
  color: #312e81;
  word-break: break-all;
}
.copy-btn {
  border: 1px solid #c7d2fe;
  background: #fff;
  color: #4f46e5;
  font-size: 11px;
  padding: 3px 10px;
  border-radius: 999px;
}
.copy-btn:active {
  background: #eef2ff;
}
.logistics-meta {
  margin-top: 6px;
  font-size: 11px;
  color: #6b7280;
}
.package-block + .package-block {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed #c7d2fe;
}
.trace-btn {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-top: 8px;
  padding: 0;
  border: 0;
  background: transparent;
  color: #4f46e5;
  font-size: 12px;
  font-weight: 600;
}
.trace-btn:active {
  opacity: 0.7;
}
.trace-arrow {
  font-size: 14px;
  line-height: 1;
}
.trace-title {
  margin-bottom: 14px;
  font-size: 16px;
  font-weight: 700;
  color: #1e1b4b;
}
/* 售后卡里的「查看退货物流」入口：跟随 kv 行内联，不撑高卡片 */
.trace-link {
  margin-left: 6px;
  padding: 0;
  border: 0;
  background: transparent;
  color: #4f46e5;
  font-size: 11px;
  font-weight: 600;
}
.trace-link:active {
  opacity: 0.6;
}
.trace-loading {
  padding: 22px 0;
  text-align: center;
  font-size: 12px;
  color: var(--muted);
}
.trace-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  background: linear-gradient(135deg, #f8faff, #eef2ff);
  border: 1px solid #e0e7ff;
}
.trace-head-main {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.trace-company {
  font-size: 13px;
  font-weight: 600;
  color: #1e1b4b;
  white-space: nowrap;
}
.trace-no {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: #312e81;
  word-break: break-all;
}
.trace-pill {
  flex: none;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  background: #eef2ff;
  color: #4f46e5;
}
.trace-pill.signed {
  background: #dcfce7;
  color: #15803d;
}
.trace-pill.delivering {
  background: #dbeafe;
  color: #1d4ed8;
}
.trace-pill.transit {
  background: #e0e7ff;
  color: #4338ca;
}
.trace-pill.picked,
.trace-pill.waiting {
  background: #f1f5f9;
  color: #64748b;
}
.trace-pill.exception {
  background: #fee2e2;
  color: #b91c1c;
}
.trace-timeline {
  margin-top: 16px;
}
.trace-node {
  position: relative;
  display: flex;
  gap: 10px;
  padding-bottom: 16px;
}
.trace-node::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 12px;
  bottom: 0;
  width: 1px;
  background: #e5e7eb;
}
.trace-node:last-child {
  padding-bottom: 0;
}
.trace-node:last-child::before {
  display: none;
}
.trace-dot {
  flex: none;
  width: 9px;
  height: 9px;
  margin-top: 4px;
  border-radius: 50%;
  background: #d1d5db;
}
.trace-node.latest .trace-dot {
  background: #4f46e5;
  box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.16);
}
.trace-node-body {
  flex: 1;
  min-width: 0;
}
.trace-node-desc {
  font-size: 13px;
  color: #6b7280;
  line-height: 1.5;
}
.trace-node.latest .trace-node-desc {
  color: #1e1b4b;
  font-weight: 600;
}
.trace-node-meta {
  display: flex;
  gap: 10px;
  margin-top: 2px;
  font-size: 11px;
  color: var(--muted);
}
.trace-hint {
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1px dashed #e5e7eb;
  font-size: 11px;
  color: var(--muted);
  text-align: center;
}
.package-count {
  float: right;
  font-size: 11px;
  font-weight: 400;
  color: #6366f1;
}
.package-badge {
  flex: none;
  font-size: 10px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #4f46e5;
  color: #fff;
}
.package-remaining {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed #c7d2fe;
  font-size: 11px;
  color: #b45309;
}
.after-sale-notice {
  font-size: 12px;
  color: #4f46e5;
  background: #eef2ff;
  border: 1px solid #dfe4ff;
}
.after-sale-notice.warn {
  color: #b45309;
  background: #fff7ed;
  border-color: #fed7aa;
}
.refund-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 10px;
}
.refund-form-title {
  font-size: 17px;
  font-weight: 700;
  color: #1b2033;
}
.refund-form-sub {
  margin-top: 6px;
  font-size: 12px;
  color: var(--muted);
}
.section-label {
  margin: 16px 0 8px;
  font-size: 13px;
  font-weight: 700;
}
.type-group {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.type-option {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 10px 12px;
}
.type-option.active {
  border-color: #4f46e5;
  background: #f5f6ff;
}
.type-label {
  font-size: 14px;
  font-weight: 700;
}
.type-desc {
  font-size: 11px;
  color: var(--muted);
  margin-top: 3px;
  line-height: 1.5;
}
.type-hint {
  margin-top: 8px;
  font-size: 12px;
  color: #8b5cf6;
  background: #f5f3ff;
  border-radius: 8px;
  padding: 8px 10px;
}
.pick-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px solid var(--line);
}
.pick-info {
  flex: 1;
  min-width: 0;
}
.pick-name {
  font-size: 13px;
  font-weight: 600;
}
.pick-meta {
  font-size: 11px;
  margin-top: 3px;
}
.pick-target {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: 6px;
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(139, 92, 246, 0.08);
  font-size: 12px;
  cursor: pointer;
}
.pick-target .target-name {
  color: #8b5cf6;
  font-weight: 600;
}
.pick-target .target-name {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 140px;
}
.pick-diff {
  margin-top: 4px;
  color: #12b76a;
  font-size: 11px;
  font-weight: 600;
}
.spec-name {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.spec-hint {
  font-size: 11px;
  font-weight: 400;
}
.spec-hint.diff {
  color: #12b76a;
}
.spec-hint.supplement {
  color: #d97706;
}
.supplement-text {
  color: #d97706;
  font-weight: 600;
}
.pick-diff.supplement {
  color: #d97706;
}
.diff-pay-box {
  margin-top: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fde68a;
}
.diff-pay-head {
  font-size: 13px;
  font-weight: 600;
}
.diff-pay-deadline {
  margin-top: 4px;
  font-size: 11px;
  color: #b45309;
}
.diff-pay-note {
  margin-top: 4px;
  font-size: 11px;
  line-height: 1.5;
}
.spec-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 4px;
  border-bottom: 1px solid var(--line);
  font-size: 14px;
}
.spec-option.active {
  color: #8b5cf6;
  font-weight: 600;
}
.spec-option.disabled {
  color: var(--muted);
  cursor: not-allowed;
}
.spec-option.disabled .spec-name {
  text-decoration: line-through;
}
.spec-option.disabled .spec-hint {
  text-decoration: none;
}
.amount-bar {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: 13px;
  padding: 12px 0 4px;
}
.refund-reasons {
  display: block;
  margin: 0 -16px;
}
</style>
