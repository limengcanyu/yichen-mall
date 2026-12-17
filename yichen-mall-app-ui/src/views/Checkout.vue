<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api, isMember } from '../api'
import { formatPrice } from '../utils/money'
import { addToCart, cartLines, loadCart, selectedLines, updateQuantity } from '../stores/cart'
import { shortText, shortagesOf } from '../utils/stock'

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
const buyNowRaw = sessionStorage.getItem('buyNow')
const buyNow = buyNowRaw ? JSON.parse(buyNowRaw) : null

const lines = computed(() =>
  buyNow ? cartLines.value.filter(l => l.skuId === buyNow.skuId) : selectedLines.value,
)
const total = computed(() => lines.value.reduce((sum, l) => sum + Number(l.subtotal), 0))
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
    const order: any = await api.post('/orders', {
      skuIds: lines.value.map(l => l.skuId),
      remark: remark.value || undefined,
      receiverName: selected.value?.receiverName,
      receiverPhone: selected.value?.receiverPhone,
      receiverAddress: addressText.value || undefined,
    })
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
            <span class="muted">× {{ line.quantity }}</span>
          </div>
        </div>
      </div>
      <div class="remark-row">
        <span>订单备注</span>
        <input v-model="remark" placeholder="选填，如配送要求" maxlength="100" />
      </div>
      <div class="total-row">
        <span>合计</span>
        <span class="price" style="font-size: 18px">¥{{ formatPrice(total) }}</span>
      </div>
    </div>

    <div style="height: 70px"></div>
    <div class="submit-bar">
      <div class="submit-total">
        <span class="muted" style="font-size: 12px">实付</span>
        <span class="price" style="font-size: 20px">¥{{ formatPrice(total) }}</span>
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
  </div>
</template>

<style scoped>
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
.total-row {
  display: flex;
  justify-content: flex-end;
  align-items: baseline;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
  font-size: 13px;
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
