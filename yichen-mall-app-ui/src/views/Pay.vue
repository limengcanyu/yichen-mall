<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api, idemScope, postIdempotent } from '../api'
import { formatPrice } from '../utils/money'
import { loadCart } from '../stores/cart'

const route = useRoute()
const router = useRouter()
const order = ref<any>(null)
const channel = ref('mock')
const paying = ref(false)

const channels = [
  { code: 'mock', name: '模拟支付', desc: '演示用，即时到账', color: '#4f46e5', icon: 'balance-o' },
  { code: 'wechat', name: '微信支付', desc: '渠道占位，待接入', color: '#07c160', icon: 'chat-o' },
  { code: 'alipay', name: '支付宝', desc: '渠道占位，待接入', color: '#1677ff', icon: 'alipay' },
]

async function load() {
  try {
    order.value = await api.get(`/orders/${route.params.orderId}`)
  } catch {
    showToast('订单不存在')
  }
}

async function pay() {
  if (channel.value !== 'mock') {
    showToast('该渠道尚未接入，请选择模拟支付')
    return
  }
  paying.value = true
  try {
    const orderId = Number(route.params.orderId)
    const pay: any = await postIdempotent('/payments', {
      orderId,
      channel: channel.value,
    }, idemScope.pay(orderId))
    await api.post(`/payments/${pay.payNo}/confirm`)
    showToast('支付成功')
    await loadCart()
    setTimeout(() => router.replace(`/order/${route.params.orderId}`), 500)
  } finally {
    paying.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page pay">
    <van-nav-bar title="收银台" left-arrow @click-left="router.push('/orders')" />
    <div v-if="order" class="pay-amount">
      <div class="muted" style="font-size: 13px">待支付金额</div>
      <div class="amount">
        <span style="font-size: 20px">¥</span>{{ formatPrice(order?.payAmount) }}
      </div>
      <div class="order-no muted">订单号 {{ order.orderNo }}</div>
    </div>

    <div class="section-title">选择支付方式</div>
    <div class="channel-list">
      <div
        v-for="c in channels"
        :key="c.code"
        class="channel"
        :class="{ active: channel === c.code, disabled: c.code !== 'mock' }"
        @click="channel = c.code"
      >
        <div class="ch-icon" :style="{ background: c.color }">
          <van-icon :name="c.icon" color="#fff" size="18" />
        </div>
        <div class="ch-info">
          <div class="ch-name">{{ c.name }}</div>
          <div class="ch-desc muted">{{ c.desc }}</div>
        </div>
        <van-icon
          :name="channel === c.code ? 'checked' : 'circle'"
          :color="channel === c.code ? '#4f46e5' : '#d4d7e1'"
          size="20"
        />
      </div>
    </div>

    <div style="padding: 24px 16px">
      <van-button type="primary" block round :loading="paying" @click="pay"
        >确认支付 ¥{{ formatPrice(order?.payAmount) }}</van-button
      >
      <div class="muted" style="text-align: center; font-size: 12px; margin-top: 14px">
        演示环境：模拟支付会完整走「创建支付单 → 确认支付 → 库存扣减」流程
      </div>
    </div>
  </div>
</template>

<style scoped>
.pay-amount {
  text-align: center;
  padding: 30px 16px 20px;
}
.amount {
  font-size: 40px;
  font-weight: 800;
  color: var(--price);
  margin-top: 6px;
}
.order-no {
  font-size: 12px;
  margin-top: 8px;
}
.channel-list {
  padding: 0 12px;
}
.channel {
  display: flex;
  align-items: center;
  gap: 12px;
  background: #fff;
  border-radius: 12px;
  padding: 14px;
  margin-bottom: 10px;
  border: 1.5px solid transparent;
}
.channel.active {
  border-color: var(--brand);
  background: #fafaff;
}
.channel.disabled {
  opacity: 0.55;
}
.ch-icon {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  display: grid;
  place-items: center;
}
.ch-info {
  flex: 1;
}
.ch-name {
  font-size: 14px;
  font-weight: 600;
}
.ch-desc {
  font-size: 12px;
  margin-top: 2px;
}
</style>
