<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api, exchangeCoupon, isMember, pointExchanges } from '../api'
import {
  availableSummary,
  buttonState,
  confirmText,
  expireLabel,
  faceLabel,
  nameOf,
  pointsLabel,
  successToast,
  thresholdLabel,
  type PointExchangeItem,
} from '../utils/pointExchange'

const router = useRouter()
const logged = ref(isMember())
const loading = ref(false)
const exchangingId = ref<number | null>(null)
const items = ref<PointExchangeItem[]>([])
const available = ref(0)

const summary = computed(() =>
  logged.value ? availableSummary(available.value) : '登录后可兑换',
)

onMounted(async () => {
  await Promise.all([load(), loadPoints()])
})

async function load() {
  loading.value = true
  try {
    items.value = ((await pointExchanges()) || []) as PointExchangeItem[]
  } catch {
    items.value = []
  } finally {
    loading.value = false
  }
}

async function loadPoints() {
  if (!logged.value) return
  try {
    const view: any = await api.get('/member/points')
    available.value = Number(view?.availablePoints ?? 0)
  } catch {
    available.value = 0
  }
}

function stateOf(item: PointExchangeItem) {
  return buttonState(item, available.value)
}

async function onExchange(item: PointExchangeItem) {
  if (!logged.value) {
    router.push('/login')
    return
  }
  if (stateOf(item).disabled || exchangingId.value) return
  try {
    await showConfirmDialog({
      title: '确认兑换',
      message: confirmText(item),
      confirmButtonText: '确认兑换',
    })
  } catch {
    return
  }
  exchangingId.value = item.id ?? null
  try {
    await exchangeCoupon(item.id as number)
    showToast(successToast(item))
    await Promise.all([load(), loadPoints()])
  } finally {
    exchangingId.value = null
  }
}

function goCoupons() {
  router.push('/coupons')
}

function goPoints() {
  router.push('/points')
}
</script>

<template>
  <div class="page point-exchange">
    <van-nav-bar title="积分兑券" left-arrow @click-left="router.back()" />

    <div class="summary">
      <div class="summary-main">
        <strong>{{ summary }}</strong>
        <small>每人每张券限 1 张 · 兑换后不退分</small>
      </div>
      <div class="summary-actions">
        <van-button v-if="logged" size="mini" round plain type="primary" @click="goPoints"
          >积分明细</van-button
        >
        <van-button v-if="logged" size="mini" round plain type="primary" @click="goCoupons"
          >我的券</van-button
        >
      </div>
    </div>

    <div v-if="loading && !items.length" class="state-box">
      <van-loading size="22" vertical>加载中…</van-loading>
    </div>

    <div v-else-if="!items.length" class="state-box">
      <van-icon name="coupon-o" size="42" color="#c4c8d4" />
      <div class="state-title">暂时没有可兑换的券</div>
      <div class="state-tip">运营上新后会出现在这里</div>
    </div>

    <div v-else class="list">
      <div
        v-for="item in items"
        :key="item.id"
        class="card"
        :class="{ dim: stateOf(item).disabled }"
      >
        <div class="face" :class="{ rate: item.type === 2 }">
          <div class="face-value">{{ faceLabel(item) }}</div>
          <div class="face-rule">{{ thresholdLabel(item) }}</div>
        </div>
        <div class="body">
          <div class="name">{{ nameOf(item) }}</div>
          <div class="meta">{{ thresholdLabel(item) }}</div>
          <div v-if="expireLabel(item)" class="meta">{{ expireLabel(item) }}</div>
        </div>
        <div class="side">
          <div class="price">{{ pointsLabel(item.points) }}</div>
          <van-button
            size="small"
            round
            :type="stateOf(item).tone === 'primary' ? 'primary' : 'default'"
            :disabled="stateOf(item).disabled"
            :loading="exchangingId === item.id"
            @click="onExchange(item)"
            >{{ stateOf(item).text }}</van-button
          >
        </div>
      </div>
    </div>

    <div v-if="!logged" class="guest-line" @click="router.push('/login')">
      <van-icon name="info-o" />
      登录后可兑换，积分来自消费、评价与签到
    </div>
  </div>
</template>

<style scoped>
.point-exchange {
  min-height: 100vh;
  background: #f5f6fa;
  padding-bottom: 24px;
}

.summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 12px;
  padding: 14px;
  border-radius: 14px;
  background: linear-gradient(135deg, #fef3c7, #ffedd5);
  color: #9a3412;
}

.summary-main strong {
  display: block;
  font-size: 15px;
  font-weight: 800;
}

.summary-main small {
  font-size: 11px;
  opacity: 0.85;
}

.summary-actions {
  display: flex;
  gap: 6px;
  flex-shrink: 0;
}

.state-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 72px 24px;
  color: #9ca3af;
}

.state-title {
  font-size: 14px;
  color: #6b7280;
}

.state-tip {
  font-size: 12px;
}

.list {
  padding: 0 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.05);
}

.card.dim {
  opacity: 0.72;
}

.face {
  width: 84px;
  flex-shrink: 0;
  padding: 10px 6px;
  border-radius: 10px;
  text-align: center;
  background: linear-gradient(135deg, #eef2ff, #e0e7ff);
  color: #3730a3;
  border: 1px dashed #c7d2fe;
}

.face.rate {
  background: linear-gradient(135deg, #fff7ed, #ffedd5);
  color: #9a3412;
  border-color: #fed7aa;
}

.face-value {
  font-size: 19px;
  font-weight: 800;
  line-height: 1.2;
}

.face-rule {
  font-size: 10px;
  opacity: 0.85;
}

.body {
  flex: 1;
  min-width: 0;
}

.name {
  font-size: 13px;
  font-weight: 700;
  color: #111827;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.meta {
  margin-top: 2px;
  font-size: 11px;
  color: #8a90a3;
}

.side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
  flex-shrink: 0;
}

.price {
  font-size: 13px;
  font-weight: 800;
  color: #ea580c;
}

.guest-line {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  margin-top: 16px;
  font-size: 12px;
  color: #8a90a3;
}
</style>
