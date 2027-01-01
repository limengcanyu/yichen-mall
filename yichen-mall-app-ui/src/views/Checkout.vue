<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api, idemScope, isMember, postIdempotent, usableCoupons } from '../api'
import { hasDiscount } from '../utils/flashSale'
import { formatPrice } from '../utils/money'
import { addToCart, cartLines, loadCart, selectedLines, updateQuantity } from '../stores/cart'
import { shortText, shortagesOf } from '../utils/stock'
import { discountText, expireText, faceOf, payableAmount, ruleOf, sortForCheckout } from '../utils/coupon'
import { amountRows } from '../utils/freight'
import { promotionNotice, savedTextOf, type PromotionView } from '../utils/promotion'
import {
  availableShortText,
  clampPoints,
  normalizePoints,
  rateOf,
  switchTip,
  type PointsView,
} from '../utils/points'

interface Address {
  id: number
  receiverName: string
  receiverPhone: string
  province: string
  city: string
  district: string
  detail: string
  isDefault: number
}

const router = useRouter()
const remark = ref('')
const submitting = ref(false)
const failedIds = ref<Set<number>>(new Set())
const logged = ref(isMember())
const addresses = ref<Address[]>([])
const selected = ref<Address | null>(null)
const showPicker = ref(false)
const couponList = ref<any[]>([])
const couponId = ref<number | null>(null)
/** 会员积分账户（M32）：未登录为空，结算页只在有可用积分时开放抵扣开关。 */
const pointsAccount = ref<PointsView | null>(null)
const usePoints = ref(false)
const pointsUsed = ref(0)
const showCoupon = ref(false)
const buyNowRaw = sessionStorage.getItem('buyNow')
const buyNow = buyNowRaw ? JSON.parse(buyNowRaw) : null

const lines = computed(() =>
  buyNow ? cartLines.value.filter(l => l.skuId === buyNow.skuId) : selectedLines.value,
)
const total = computed(() => lines.value.reduce((sum, l) => sum + Number(l.subtotal), 0))
const coupons = computed(() => sortForCheckout(couponList.value))
const usableCount = computed(() => coupons.value.filter(c => c.usable).length)
const selectedCoupon = computed(() =>
  coupons.value.find(c => c.userCouponId === couponId.value) || null,
)
const discount = computed(() => Number(selectedCoupon.value?.discount || 0))
/** 进行中的满减活动（公开接口）：只用来算「再买 ¥X 可享…」的差额提示（M30）。 */
const promotions = ref<PromotionView[]>([])
/** 服务端试算结果：金额行、活动与运费口径都来自它，前端不再自己算实付（M29/M30）。 */
const estimate = ref<Record<string, any> | null>(null)
const estimateSeq = ref(0)
const payable = computed(() =>
  estimate.value ? Number(estimate.value.payAmount) : payableAmount(total.value, discount.value),
)
const amountViews = computed(() =>
  amountRows(
    estimate.value ?? {
      totalAmount: total.value,
      couponAmount: discount.value,
      pointsAmount: 0,
      freightAmount: 0,
      payAmount: payable.value,
    },
  ),
)
const promotionRule = computed(() => estimate.value?.promotionRule || null)
const promotionTip = computed(
  () => promotionNotice(promotionRule.value, estimate.value?.totalAmount ?? total.value, promotions.value),
)
const savedTip = computed(() =>
  savedTextOf(
    estimate.value?.promotionAmount,
    estimate.value?.couponAmount ?? discount.value,
    estimate.value?.discountAmount,
    estimate.value?.pointsAmount,
  ),
)
/** 本单最多可抵扣的积分（服务端已按商品额与可用积分取小并取整）。 */
const maxPoints = computed(() => Number(estimate.value?.maxPoints ?? 0))
const pointsRate = computed(() => rateOf(pointsAccount.value))
const pointsTip = computed(() => switchTip(pointsAccount.value, estimate.value))
const pointsHint = computed(() => availableShortText(pointsAccount.value))
const shortages = computed(() => shortagesOf(lines.value))
const addressText = computed(() =>
  selected.value
    ? `${selected.value.province} ${selected.value.city} ${selected.value.district} ${selected.value.detail}`
    : '',
)

onMounted(async () => {
  if (buyNow) {
    // 立即购买：确保购物车中该项数量符合选择，随后只结算该 SKU
    await addToCart(buyNow.skuId, buyNow.quantity)
    await updateQuantity(buyNow.skuId, buyNow.quantity)
  }
  await loadCart()
  await loadAddresses()
  await loadCoupons()
  await loadPromotions()
  await loadPoints()
  await refreshEstimate()
})

async function loadAddresses() {
  if (!logged.value) return
  try {
    const list = (await api.get('/member/addresses')) as any as Address[]
    addresses.value = list || []
    selected.value = list?.find(a => a.isDefault === 1) || list?.[0] || null
  } catch {
    /* ignore */
  }
}

/**
 * 结算可用券：金额变化（改数量）后需重算门槛，所以按当前总额现查；
 * 之前选中的券若已不可用则自动取消选择。
 */
async function loadCoupons() {
  if (!logged.value || !total.value) return
  try {
    const list = ((await usableCoupons(total.value)) as any[]) || []
    couponList.value = list
    const picked = list.find(c => c.userCouponId === couponId.value)
    if (!picked || !picked.usable) couponId.value = null
  } catch {
    couponList.value = []
    couponId.value = null
  }
}

/** 进行中活动：公开接口，失败就当作没有活动（只影响提示文案，不影响金额）。 */
async function loadPromotions() {
  try {
    const list = (await api.get('/mall/promotions')) as any as PromotionView[]
    promotions.value = list || []
  } catch {
    promotions.value = []
  }
}

async function loadPoints() {
  if (!logged.value) {
    pointsAccount.value = null
    return
  }
  try {
    pointsAccount.value = (await api.get('/member/points')) as unknown as PointsView
  } catch {
    pointsAccount.value = null
  }
}

let estimateTimer: ReturnType<typeof setTimeout> | null = null

/** 改数量 / 选券后重算：防抖 200ms，丢弃过期响应（连点两次只认最后一次）。 */
function scheduleEstimate() {
  if (!lines.value.length) return
  if (estimateTimer) clearTimeout(estimateTimer)
  estimateTimer = setTimeout(refreshEstimate, 200)
}

async function refreshEstimate() {
  const seq = ++estimateSeq.value
  try {
    const data = (await api.post('/orders/estimate', {
      skuIds: lines.value.map(l => l.skuId),
      userCouponId: couponId.value || undefined,
      pointsUsed: pointsUsed.value || undefined,
    })) as unknown as Record<string, any>
    if (seq === estimateSeq.value) {
      estimate.value = data
      // 服务端可能把积分数收敛（券后金额变小、库存变动），以返回值为准回写，避免展示与下单不一致
      const applied = Number(data?.pointsUsed ?? 0)
      if (usePoints.value) {
        if (applied > 0) {
          pointsUsed.value = applied
        } else {
          usePoints.value = false
          pointsUsed.value = 0
        }
      }
    }
  } catch {
    // 试算失败不阻断下单：金额仍以提交时服务端结果为准，这里退回「无运费」保底展示
    if (seq === estimateSeq.value) estimate.value = null
  }
}

/** 积分抵扣开关：开启时默认顶格使用（服务端已取整到 rate 的整数倍）。 */
function togglePoints(on: boolean) {
  if (on && pointsTip.value) {
    showToast(pointsTip.value)
    return
  }
  usePoints.value = on
  pointsUsed.value = on ? clampPoints(maxPoints.value, maxPoints.value, pointsRate.value) : 0
  scheduleEstimate()
}

function openCouponPicker() {
  if (!logged.value) return router.push('/login')
  if (!coupons.value.length) return showToast('暂无可用优惠券')
  showCoupon.value = true
}

function chooseCoupon(coupon: any) {
  if (!coupon.usable) return
  couponId.value = coupon.userCouponId
  showCoupon.value = false
  scheduleEstimate()
}

function clearCoupon() {
  couponId.value = null
  showCoupon.value = false
  scheduleEstimate()
}

function pickAddress() {
  if (!logged.value) return router.push('/login')
  if (!addresses.value.length) return router.push('/addresses')
  showPicker.value = true
}

function choose(a: Address) {
  selected.value = a
  showPicker.value = false
}

function manageAddresses() {
  showPicker.value = false
  router.push('/addresses')
}

async function submit() {
  if (!lines.value.length) return showToast('没有可结算的商品')
  if (shortages.value.length) {
    return showToast(`${shortages.value[0].name} ${shortText(shortages.value[0])}`)
  }
  submitting.value = true
  try {
    // 页面停留期间可能被买走：提交前刷新库存再判一次
    await loadCart()
    if (shortages.value.length) {
      const first = shortages.value[0]
      showToast(`${first.name} ${shortText(first)}`)
      return
    }
    const order: any = await postIdempotent('/orders', {
      skuIds: lines.value.map(l => l.skuId),
      remark: remark.value || undefined,
      receiverName: selected.value?.receiverName,
      receiverPhone: selected.value?.receiverPhone,
      receiverAddress: addressText.value || undefined,
      userCouponId: couponId.value || undefined,
      pointsUsed: usePoints.value ? normalizePoints(pointsUsed.value, pointsRate.value) : undefined,
    }, idemScope.checkout)
    showToast('下单成功，请支付')
    router.replace(`/pay/${order.orderId}`)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="page checkout">
    <van-nav-bar title="确认订单" left-arrow @click-left="router.back()" />

    <div class="address-card" @click="pickAddress">
      <div class="addr-icon"><van-icon name="location-o" size="20" /></div>
      <div class="addr-info">
        <template v-if="selected">
          <div class="addr-title">
            {{ selected.receiverName }}
            <span class="addr-phone muted">{{ selected.receiverPhone }}</span>
          </div>
          <div class="addr-sub muted">{{ addressText }}</div>
        </template>
        <template v-else-if="logged">
          <div class="addr-title">添加收货地址</div>
          <div class="addr-sub muted">下单前先填写收货信息</div>
        </template>
        <template v-else>
          <div class="addr-title">登录后可自动带出收货地址</div>
          <div class="addr-sub muted">未登录也能下单，订单仅保存在本机</div>
        </template>
      </div>
      <van-icon name="arrow" color="#c4c8d4" />
    </div>

    <div v-if="shortages.length" class="stock-warn">
      <div class="warn-title"><van-icon name="warning-o" /> 部分商品库存不足</div>
      <div v-for="s in shortages" :key="s.skuId" class="warn-line">
        {{ s.name }}：{{ shortText(s) }}
      </div>
      <div class="warn-tip">请返回购物车调整数量后再提交</div>
    </div>

    <div class="order-card">
      <div class="shop-name"><van-icon name="shop-o" /> 易宸商城</div>
      <div v-for="line in lines" :key="line.skuId" class="order-line">
        <div class="line-cover">
          <img
            v-if="line.mainImage && !failedIds.has(line.skuId)"
            :src="line.mainImage"
            :alt="line.skuName"
            @error="failedIds.add(line.skuId)"
          />
          <div v-else class="goods-img">{{ (line.spuName || line.skuName)?.slice(0, 1) }}</div>
        </div>
        <div class="line-info">
          <div class="line-name">{{ line.spuName || line.skuName }}</div>
          <div class="line-sku muted">{{ line.skuName }}</div>
          <div class="line-meta">
            <span class="price">¥{{ formatPrice(line.price) }}</span>
            <span v-if="hasDiscount(line.originPrice, line.price)" class="origin-price"
              >¥{{ formatPrice(line.originPrice) }}</span
            >
            <span class="muted">× {{ line.quantity }}</span>
          </div>
        </div>
      </div>
      <div class="remark-row">
        <span>订单备注</span>
        <input v-model="remark" placeholder="选填，如配送要求" maxlength="100" />
      </div>
      <div class="coupon-row" @click="openCouponPicker">
        <span>优惠券</span>
        <span v-if="!logged" class="muted">登录后可用 ›</span>
        <span v-else-if="selectedCoupon" class="coupon-picked">
          {{ selectedCoupon.name }}
          <em class="coupon-cut">{{ discountText(discount) }}</em>
          <van-icon name="arrow" color="#c4c8d4" />
        </span>
        <span v-else class="muted">{{ usableCount ? usableCount + ' 张可用' : '暂无可用' }} ›</span>
      </div>
      <div class="coupon-row points-row">
        <span>
          积分抵扣
          <em class="points-hint">{{ pointsTip || pointsHint }}</em>
        </span>
        <span class="points-switch">
          <van-switch
            :model-value="usePoints"
            size="20px"
            :disabled="!!pointsTip"
            @update:model-value="togglePoints"
          />
        </span>
      </div>
      <div v-if="promotionTip" class="promotion-tip">{{ promotionTip }}</div>
      <div
        v-for="row in amountViews"
        :key="row.key"
        class="total-row"
        :class="{
          'discount-row':
            row.key === 'coupon' || row.key === 'promotion' || row.key === 'flash' || row.key === 'points',
          'pay-row': row.strong,
        }"
      >
        <span>
          {{ row.label }}
          <em v-if="row.tag" class="freight-hint">{{ row.tag }}</em>
          <em v-if="row.hint" class="freight-hint">{{ row.hint }}</em>
        </span>
        <span :class="row.strong ? 'price' : row.negative ? 'coupon-cut' : 'price-weak'">
          <em v-if="row.key === 'freight' && row.amount === 0" class="free-tag">{{ row.tag }}</em>
          <template v-else>{{ row.negative ? '-' : '' }}¥{{ formatPrice(row.amount) }}</template>
        </span>
      </div>
    </div>

    <div style="height: 70px"></div>
    <div class="submit-bar">
      <div class="submit-total">
        <span class="muted" style="font-size: 12px">实付</span>
        <span class="price" style="font-size: 20px">¥{{ formatPrice(payable) }}</span>
        <span v-if="savedTip" class="saved">{{ savedTip }}</span>
      </div>
      <van-button
        type="primary"
        round
        class="submit-btn"
        :loading="submitting"
        :disabled="shortages.length > 0"
        @click="submit"
        >{{ shortages.length ? '库存不足' : '提交订单' }}</van-button
      >
    </div>

    <van-popup v-model:show="showPicker" position="bottom" round>
      <div class="picker">
        <div class="picker-title">选择收货地址</div>
        <div v-for="a in addresses" :key="a.id" class="picker-item" @click="choose(a)">
          <div class="picker-line">
            <span class="picker-name">{{ a.receiverName }}</span>
            <span class="muted">{{ a.receiverPhone }}</span>
            <span v-if="a.isDefault === 1" class="tag">默认</span>
          </div>
          <div class="picker-addr muted">
            {{ a.province }} {{ a.city }} {{ a.district }} {{ a.detail }}
          </div>
          <van-icon v-if="selected?.id === a.id" name="success" color="#4f46e5" />
        </div>
        <div class="picker-add" @click="manageAddresses"><van-icon name="plus" /> 管理收货地址</div>
      </div>
    </van-popup>

    <van-popup v-model:show="showCoupon" position="bottom" round>
      <div class="coupon-sheet">
        <div class="sheet-title">选择优惠券</div>
        <div class="sheet-list">
          <div
            v-for="c in coupons"
            :key="c.userCouponId"
            class="coupon-item"
            :class="{ disabled: !c.usable, active: c.userCouponId === couponId }"
            @click="chooseCoupon(c)"
          >
            <div class="ci-face">
              <div class="ci-value">{{ faceOf(c) }}</div>
              <div class="ci-rule">{{ ruleOf(c) }}</div>
            </div>
            <div class="ci-body">
              <div class="ci-name">{{ c.name }}</div>
              <div class="ci-meta">{{ c.usable ? expireText(c.expireAt) : c.reason }}</div>
            </div>
            <van-icon v-if="c.userCouponId === couponId" name="success" color="#4f46e5" />
          </div>
          <div v-if="!coupons.length" class="sheet-empty">暂无可用优惠券</div>
        </div>
        <div class="sheet-foot">
          <div class="sheet-clear" @click="clearCoupon">不使用优惠券</div>
        </div>
      </div>
    </van-popup>
  </div>
</template>

<style scoped>
.points-row {
  align-items: center;
}

.points-hint {
  font-size: 11px;
  color: #94a3b8;
  font-style: normal;
  margin-left: 6px;
}

.points-switch {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.freight-hint {
  font-size: 11px;
  color: #94a3b8;
  font-style: normal;
  margin-left: 6px;
}

.free-tag {
  font-size: 11px;
  font-style: normal;
  color: #047857;
  background: rgba(16, 185, 129, 0.12);
  border-radius: 999px;
  padding: 1px 6px;
  margin-right: 4px;
}

.price-weak {
  color: #334155;
}

.pay-row {
  border-top: 1px dashed #eef0f5;
  padding-top: 10px;
  margin-top: 4px;
}

.address-card {
  display: flex;
  align-items: center;
  gap: 12px;
  background: linear-gradient(90deg, #eef2ff, #fff);
  margin: 12px;
  padding: 16px;
  border-radius: 12px;
}
.addr-icon {
  color: var(--brand);
}
.addr-info {
  flex: 1;
  min-width: 0;
}
.addr-title {
  font-size: 15px;
  font-weight: 700;
}
.addr-phone {
  font-size: 12px;
  font-weight: 400;
  margin-left: 6px;
}
.addr-sub {
  font-size: 12px;
  margin-top: 4px;
  line-height: 1.5;
}
.stock-warn {
  margin: 0 12px 12px;
  padding: 12px;
  border-radius: 12px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #b91c1c;
  font-size: 12px;
}
.warn-title {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  font-weight: 700;
}
.warn-line {
  margin-top: 6px;
  line-height: 1.5;
}
.warn-tip {
  margin-top: 6px;
  color: #dc2626;
  opacity: 0.8;
}
.order-card {
  margin: 0 12px;
  background: #fff;
  border-radius: 12px;
  padding: 12px;
}
.shop-name {
  font-size: 14px;
  font-weight: 700;
  display: flex;
  align-items: center;
  gap: 6px;
  padding-bottom: 10px;
}
.order-line {
  display: flex;
  gap: 10px;
  padding: 8px 0;
}
.line-cover {
  width: 64px;
  height: 64px;
  border-radius: 8px;
  overflow: hidden;
  flex-shrink: 0;
}
.line-info {
  flex: 1;
  min-width: 0;
}
.line-name {
  font-size: 13px;
  font-weight: 600;
}
.line-sku {
  font-size: 11px;
  margin-top: 2px;
}
.origin-price {
  color: #a3a8b8;
  font-size: 11px;
  text-decoration: line-through;
  margin-left: 4px;
}
.line-meta {
  display: flex;
  justify-content: space-between;
  margin-top: 10px;
  font-size: 13px;
}
.remark-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 0;
  border-top: 1px solid var(--line);
  font-size: 13px;
}
.remark-row input {
  flex: 1;
  border: none;
  outline: none;
  text-align: right;
  font-size: 12px;
  background: transparent;
}
.coupon-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 0;
  border-top: 1px solid var(--line);
  font-size: 13px;
}
.promotion-tip {
  margin: 0 0 2px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #f5f3ff;
  color: #6d28d9;
  font-size: 12px;
  line-height: 1.4;
}
.coupon-picked {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--brand);
  font-weight: 600;
  font-size: 12px;
}
.coupon-cut {
  color: #e5484d;
  font-style: normal;
  font-weight: 700;
}
.discount-row {
  padding-top: 6px;
  border-top: none;
  color: #6b7280;
}
.total-row {
  display: flex;
  justify-content: flex-end;
  align-items: baseline;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
  font-size: 13px;
}
.saved {
  font-size: 11px;
  color: #e5484d;
  background: #fef2f2;
  border-radius: 4px;
  padding: 1px 5px;
  align-self: center;
}
.coupon-sheet {
  padding: 14px 14px 18px;
  max-height: 70vh;
  display: flex;
  flex-direction: column;
}
.sheet-title {
  text-align: center;
  font-size: 15px;
  font-weight: 700;
  padding-bottom: 10px;
}
.sheet-list {
  overflow-y: auto;
  flex: 1;
}
.coupon-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 10px;
  margin-bottom: 8px;
  border-radius: 10px;
  border: 1px solid #e5e7f2;
  background: #fff;
}
.coupon-item.active {
  border-color: var(--brand);
  background: #f7f7ff;
}
.coupon-item.disabled {
  opacity: 0.55;
}
.ci-face {
  width: 78px;
  flex-shrink: 0;
  text-align: center;
  border-right: 1px dashed #e5e7f2;
}
.ci-value {
  font-size: 18px;
  font-weight: 800;
  color: var(--brand);
}
.ci-rule {
  font-size: 10px;
  color: #6b7280;
  margin-top: 2px;
}
.ci-body {
  flex: 1;
  min-width: 0;
}
.ci-name {
  font-size: 13px;
  font-weight: 600;
}
.ci-meta {
  font-size: 11px;
  color: #6b7280;
  margin-top: 4px;
}
.sheet-empty {
  text-align: center;
  color: #9ca3af;
  font-size: 13px;
  padding: 30px 0;
}
.sheet-foot {
  padding-top: 10px;
  border-top: 1px solid var(--line);
  text-align: center;
}
.sheet-clear {
  font-size: 13px;
  color: #6b7280;
  padding: 8px 0;
}
.submit-bar {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  background: #fff;
  border-top: 1px solid var(--line);
  display: flex;
  align-items: center;
  padding: 10px 14px;
  gap: 12px;
}
.submit-total {
  flex: 1;
  display: flex;
  align-items: baseline;
  gap: 6px;
}
.submit-btn {
  padding: 0 24px;
}
.picker {
  padding: 14px 14px 20px;
}
.picker-title {
  text-align: center;
  font-size: 15px;
  font-weight: 700;
  padding-bottom: 8px;
}
.picker-item {
  position: relative;
  padding: 12px 30px 12px 0;
  border-bottom: 1px solid var(--line);
}
.picker-line {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}
.picker-name {
  font-weight: 700;
}
.picker-addr {
  font-size: 12px;
  margin-top: 4px;
}
.picker-item .van-icon {
  position: absolute;
  right: 4px;
  top: 50%;
  transform: translateY(-50%);
}
.picker-add {
  text-align: center;
  padding: 16px 0 4px;
  font-size: 13px;
  color: var(--brand);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}
.tag {
  font-size: 10px;
  color: var(--brand);
  border: 1px solid var(--brand);
  border-radius: 4px;
  padding: 0 4px;
}
</style>
