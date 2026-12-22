<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { claimCoupon, isMember, mallCoupons, myCoupons } from '../api'
import { couponStatusMeta, expireText, faceOf, ruleOf, type CouponLike } from '../utils/coupon'
import { sourceLabel } from '../utils/pointExchange'

const router = useRouter()
const logged = ref(isMember())
const activeTab = ref(0)
const loading = ref(false)
const claimingId = ref<number | null>(null)

const mall = ref<any[]>([])
const mine = ref<any[]>([])
const mineFilter = ref(0)

const filters = [
  { label: '未使用', value: 0 },
  { label: '已使用', value: 1 },
  { label: '已过期', value: 2 },
]

const mineList = computed(() => mine.value.filter(c => (c.userStatus ?? 0) === mineFilter.value))
const unusedCount = computed(() => mine.value.filter(c => (c.userStatus ?? 0) === 0).length)

onMounted(async () => {
  await Promise.all([loadMall(), logged.value ? loadMine() : Promise.resolve()])
})

async function loadMall() {
  try {
    mall.value = (await mallCoupons()) || []
  } catch {
    mall.value = []
  }
}

async function loadMine() {
  if (!logged.value) return
  loading.value = true
  try {
    mine.value = (await myCoupons()) || []
  } catch {
    mine.value = []
  } finally {
    loading.value = false
  }
}

async function onClaim(coupon: any) {
  if (!logged.value) return router.push('/login')
  if (coupon.claimed || claimingId.value) return
  claimingId.value = coupon.id
  try {
    await claimCoupon(coupon.id)
    showToast('领取成功')
    coupon.claimed = true
    coupon.remaining = Math.max(0, Number(coupon.remaining || 0) - 1)
    await loadMine()
  } finally {
    claimingId.value = null
  }
}

/** 券按钮文案：已领取 / 已领完 / 立即领取。 */
function mallAction(coupon: any): string {
  if (coupon.claimed) return '已领取'
  if (Number(coupon.remaining) <= 0) return '已领完'
  return '立即领取'
}

function actionDisabled(coupon: any): boolean {
  return !!coupon.claimed || Number(coupon.remaining) <= 0
}

function useNow() {
  router.push('/home')
}

function cardRule(coupon: CouponLike): string {
  return ruleOf(coupon)
}
</script>

<template>
  <div class="page coupons">
    <van-nav-bar title="优惠券" left-arrow @click-left="router.back()" />

    <van-tabs v-model:active="activeTab" color="#4f46e5" title-active-color="#4f46e5">
      <van-tab title="领券中心">
        <div class="tip-line">
          <van-icon name="coupon-o" />
          每人每张券限领 1 张，先到先得
        </div>
        <div v-if="!mall.length" class="empty">
          <van-icon name="coupon-o" size="40" />
          <div class="empty-text">暂时没有可领取的优惠券</div>
        </div>
        <div v-for="c in mall" :key="c.id" class="coupon-card" :class="{ dim: actionDisabled(c) }">
          <div class="face">
            <div class="face-value">{{ faceOf(c) }}</div>
            <div class="face-rule">{{ cardRule(c) }}</div>
          </div>
          <div class="body">
            <div class="name">{{ c.name }}</div>
            <div class="meta muted">剩余 {{ c.remaining }} 张 · {{ expireText(c.endTime) }}</div>
            <div class="meta muted">有效期至 {{ (c.endTime || '').slice(0, 10) }}</div>
          </div>
          <van-button
            size="small"
            round
            class="claim-btn"
            :type="actionDisabled(c) ? 'default' : 'primary'"
            :disabled="actionDisabled(c)"
            :loading="claimingId === c.id"
            @click="onClaim(c)"
            >{{ mallAction(c) }}</van-button
          >
        </div>
      </van-tab>

      <van-tab title="我的券">
        <div v-if="!logged" class="empty">
          <van-icon name="coupon-o" size="40" />
          <div class="empty-text">登录后查看我的优惠券</div>
          <van-button type="primary" round size="small" @click="router.push('/login')"
            >去登录</van-button
          >
        </div>
        <template v-else>
          <div class="filter-row">
            <div
              v-for="f in filters"
              :key="f.value"
              class="filter-pill"
              :class="{ active: mineFilter === f.value }"
              @click="mineFilter = f.value"
            >
              {{ f.label }}
              <span v-if="f.value === 0 && unusedCount" class="pill-count">{{ unusedCount }}</span>
            </div>
          </div>
          <div v-if="!mineList.length" class="empty">
            <van-icon name="coupon-o" size="40" />
            <div class="empty-text">
              {{ mineFilter === 0 ? '还没有可用的券，去领券中心看看' : '这里空空如也' }}
            </div>
          </div>
          <div
            v-for="c in mineList"
            :key="c.userCouponId"
            class="coupon-card"
            :class="{ dim: c.userStatus !== 0 }"
          >
            <div class="face">
              <div class="face-value">{{ faceOf(c) }}</div>
              <div class="face-rule">{{ cardRule(c) }}</div>
            </div>
            <div class="body">
              <div class="name">
                {{ c.name }}
                <span v-if="sourceLabel(c.source)" class="source-tag">{{ sourceLabel(c.source) }}</span>
              </div>
              <div class="meta muted">{{ expireText(c.expireAt) }}</div>
              <div class="meta muted">有效期至 {{ (c.expireAt || '').slice(0, 10) }}</div>
            </div>
            <div class="side">
              <span class="status" :style="{ color: couponStatusMeta(c.userStatus).color }">{{
                couponStatusMeta(c.userStatus).label
              }}</span>
              <van-button
                v-if="c.userStatus === 0"
                size="mini"
                round
                plain
                type="primary"
                @click="useNow"
                >去使用</van-button
              >
            </div>
          </div>
        </template>
      </van-tab>
    </van-tabs>
  </div>
</template>

<style scoped>
.coupons {
  background: #f5f6fa;
  min-height: 100vh;
}
.tip-line {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 12px 14px 4px;
  font-size: 12px;
  color: #6b7280;
}
.source-tag {
  margin-left: 6px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4f46e5;
  font-size: 10px;
  font-weight: 600;
  vertical-align: middle;
}
.coupon-card {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 10px 12px;
  padding: 14px 12px;
  background: #fff;
  border-radius: 12px;
  box-shadow: 0 2px 10px rgba(30, 30, 70, 0.05);
  overflow: hidden;
}
.coupon-card::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 4px;
  background: linear-gradient(180deg, #6366f1, #4f46e5);
}
.coupon-card.dim {
  opacity: 0.72;
}
.coupon-card.dim::before {
  background: #cbd0dd;
}
.face {
  width: 92px;
  flex-shrink: 0;
  text-align: center;
  border-right: 1px dashed #e5e7f2;
  padding-right: 10px;
}
.face-value {
  font-size: 22px;
  font-weight: 800;
  color: var(--brand);
  line-height: 1.2;
}
.coupon-card.dim .face-value {
  color: #9ca3af;
}
.face-rule {
  font-size: 11px;
  color: #6b7280;
  margin-top: 4px;
}
.body {
  flex: 1;
  min-width: 0;
}
.name {
  font-size: 14px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.meta {
  font-size: 11px;
  margin-top: 4px;
  line-height: 1.4;
}
.claim-btn {
  padding: 0 14px;
  flex-shrink: 0;
}
.side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
  flex-shrink: 0;
}
.status {
  font-size: 12px;
  font-weight: 600;
}
.filter-row {
  display: flex;
  gap: 8px;
  padding: 12px 12px 2px;
}
.filter-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 14px;
  border-radius: 16px;
  background: #fff;
  color: #4b5563;
  font-size: 12px;
  border: 1px solid #e5e7f2;
}
.filter-pill.active {
  color: var(--brand);
  border-color: var(--brand);
  background: #eef2ff;
  font-weight: 600;
}
.pill-count {
  min-width: 16px;
  height: 16px;
  border-radius: 8px;
  background: var(--brand);
  color: #fff;
  font-size: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0 4px;
}
.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  color: #9ca3af;
  padding: 60px 0;
  font-size: 13px;
}
</style>
