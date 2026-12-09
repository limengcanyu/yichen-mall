<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api'
import { addToCart, cartLines, loadCart, selectedLines, updateQuantity } from '../stores/cart'

const router = useRouter()
const remark = ref('')
const submitting = ref(false)
const failedIds = ref<Set<number>>(new Set())
const buyNowRaw = sessionStorage.getItem('buyNow')
const buyNow = buyNowRaw ? JSON.parse(buyNowRaw) : null

const lines = computed(() => (buyNow ? cartLines.value.filter(l => l.skuId === buyNow.skuId) : selectedLines.value))
const total = computed(() => lines.value.reduce((sum, l) => sum + Number(l.subtotal), 0))

onMounted(async () => {
  if (buyNow) {
    // 立即购买：确保购物车中该项数量符合选择，随后只结算该 SKU
    await addToCart(buyNow.skuId, buyNow.quantity)
    await updateQuantity(buyNow.skuId, buyNow.quantity)
  }
  await loadCart()
})

async function submit() {
  if (!lines.value.length) return showToast('没有可结算的商品')
  submitting.value = true
  try {
    const order: any = await api.post('/orders', {
      skuIds: lines.value.map(l => l.skuId),
      remark: remark.value || undefined,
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
    <div class="address-card" @click="showToast('游客模式：订单按设备隔离，无需填写收货地址')">
      <div class="addr-icon"><van-icon name="location-o" size="20" /></div>
      <div class="addr-info">
        <div class="addr-title">游客用户 · 无需注册</div>
        <div class="addr-sub muted">购物车与订单按当前设备隔离保存</div>
      </div>
      <van-icon name="arrow" color="#c4c8d4" />
    </div>

    <div class="order-card">
      <div class="shop-name"><van-icon name="shop-o" /> 易宸商城</div>
      <div v-for="line in lines" :key="line.skuId" class="order-line">
        <div class="line-cover">
          <img v-if="line.mainImage && !failedIds.has(line.skuId)" :src="line.mainImage" :alt="line.skuName"
            @error="failedIds.add(line.skuId)" />
          <div v-else class="goods-img">{{ (line.spuName || line.skuName)?.slice(0, 1) }}</div>
        </div>
        <div class="line-info">
          <div class="line-name">{{ line.spuName || line.skuName }}</div>
          <div class="line-sku muted">{{ line.skuName }}</div>
          <div class="line-meta">
            <span class="price">¥{{ Number(line.price).toFixed(2) }}</span>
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
        <span class="price" style="font-size:18px">¥{{ total.toFixed(2) }}</span>
      </div>
    </div>

    <div style="height:70px"></div>
    <div class="submit-bar">
      <div class="submit-total">
        <span class="muted" style="font-size:12px">实付</span>
        <span class="price" style="font-size:20px">¥{{ total.toFixed(2) }}</span>
      </div>
      <van-button type="primary" round class="submit-btn" :loading="submitting" @click="submit">提交订单</van-button>
    </div>
  </div>
</template>

<style scoped>
.address-card {
  display: flex; align-items: center; gap: 12px;
  background: linear-gradient(90deg, #eef2ff, #fff);
  margin: 12px; padding: 16px; border-radius: 12px;
}
.addr-icon { color: var(--brand); }
.addr-info { flex: 1; }
.addr-title { font-size: 15px; font-weight: 700; }
.addr-sub { font-size: 12px; margin-top: 4px; }
.order-card { margin: 0 12px; background: #fff; border-radius: 12px; padding: 12px; }
.shop-name { font-size: 14px; font-weight: 700; display: flex; align-items: center; gap: 6px; padding-bottom: 10px; }
.order-line { display: flex; gap: 10px; padding: 8px 0; }
.line-cover { width: 64px; height: 64px; border-radius: 8px; overflow: hidden; flex-shrink: 0; }
.line-info { flex: 1; min-width: 0; }
.line-name { font-size: 13px; font-weight: 600; }
.line-sku { font-size: 11px; margin-top: 2px; }
.line-meta { display: flex; justify-content: space-between; margin-top: 10px; font-size: 13px; }
.remark-row { display: flex; align-items: center; gap: 10px; padding: 12px 0; border-top: 1px solid var(--line); font-size: 13px; }
.remark-row input { flex: 1; border: none; outline: none; text-align: right; font-size: 12px; background: transparent; }
.total-row { display: flex; justify-content: flex-end; align-items: baseline; gap: 10px; padding-top: 12px; border-top: 1px solid var(--line); font-size: 13px; }
.submit-bar { position: absolute; bottom: 0; left: 0; right: 0; background: #fff; border-top: 1px solid var(--line); display: flex; align-items: center; padding: 10px 14px; gap: 12px; }
.submit-total { flex: 1; display: flex; align-items: baseline; gap: 6px; }
.submit-btn { padding: 0 24px; }
</style>
