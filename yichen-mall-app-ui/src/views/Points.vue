<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api, isMember } from '../api'
import {
  availableText,
  growthGapText,
  logAmountText,
  logTone,
  LOG_FILTERS,
  rateLabel,
  type PointsLog,
  type PointsView,
} from '../utils/points'
import { availableSummary } from '../utils/pointExchange'

const router = useRouter()
const logged = ref(isMember())
const account = ref<PointsView | null>(null)
const logs = ref<PointsLog[]>([])
const total = ref(0)
const pageNo = ref(1)
const loading = ref(false)
const filter = ref<number | null>(null)

const hasMore = computed(() => logs.value.length < total.value)
const levelName = computed(() => account.value?.levelName || '普通会员')
/** 本档内进度：后端按「本档门槛 → 下一档门槛」算好 0~100，前端不重算。 */
const progress = computed(() => Number(account.value?.progress ?? 0))
const gapText = computed(() =>
  growthGapText(account.value?.growth, account.value?.nextGrowthMin, account.value?.nextLevelName),
)
const balanceText = computed(() => availableText(account.value))
const rateText = computed(() => `积分倍率 ${rateLabel(account.value?.pointRate)}`)

onMounted(() => {
  loadAccount()
  loadLogs()
})

async function loadAccount() {
  if (!logged.value) return
  try {
    account.value = (await api.get('/member/points')) as unknown as PointsView
  } catch {
    account.value = null
  }
}

async function loadLogs(reset = true) {
  if (!logged.value) return
  loading.value = true
  try {
    if (reset) pageNo.value = 1
    const params: Record<string, any> = { pageNo: pageNo.value, pageSize: 20 }
    if (filter.value) params.type = filter.value
    const data: any = await api.get('/member/points/logs', { params })
    const records = (data?.records || []) as PointsLog[]
    logs.value = reset ? records : [...logs.value, ...records]
    total.value = Number(data?.total || 0)
  } catch {
    if (reset) logs.value = []
  } finally {
    loading.value = false
  }
}

async function switchFilter(value: number | null) {
  if (filter.value === value) return
  filter.value = value
  await loadLogs()
}

async function loadMore() {
  if (loading.value || !hasMore.value) return
  pageNo.value += 1
  await loadLogs(false)
}

function timeText(value?: string | null) {
  if (!value) return ''
  return String(value).replace('T', ' ').slice(0, 16)
}

function copyOrderNo(orderNo: string) {
  navigator.clipboard?.writeText(orderNo).then(
    () => showToast('订单号已复制'),
    () => showToast(orderNo),
  )
}
</script>

<template>
  <div class="page points">
    <van-nav-bar title="我的积分" left-arrow @click-left="router.back()" />

    <div v-if="!logged" class="empty-card">
      <van-icon name="gold-coin-o" size="44" color="#c4c8d4" />
      <div class="empty-title">登录后查看积分</div>
      <van-button size="small" round type="primary" @click="router.push('/login')"
        >去登录</van-button
      >
    </div>

    <template v-else>
      <div class="balance-card">
        <div class="balance-head">
          <span class="level-badge">{{ levelName }}</span>
          <span class="rate">{{ rateText }}</span>
        </div>
        <div class="balance-main">
          <div>
            <div class="balance-label">可用积分</div>
            <div class="balance-value">{{ account?.availablePoints ?? 0 }}</div>
          </div>
          <div class="balance-side">
            <div class="side-item">
              <span class="side-label">累计积分</span>
              <span class="side-value">{{ account?.points ?? 0 }}</span>
            </div>
            <div class="side-item">
              <span class="side-label">冻结中</span>
              <span class="side-value">{{ account?.lockedPoints ?? 0 }}</span>
            </div>
          </div>
        </div>
        <div class="balance-tip">{{ balanceText }}（100 积分抵 1 元，结算时可用）</div>

        <div class="growth">
          <div class="growth-head">
            <span>成长值 {{ account?.growth ?? 0 }}</span>
            <span v-if="account?.nextGrowthMin != null" class="muted"
              >下一档 {{ account.nextGrowthMin }}</span
            >
            <span v-else class="muted">已是最高等级</span>
          </div>
          <van-progress
            :percentage="progress"
            :show-pivot="false"
            stroke-width="6"
            color="#f59e0b"
            track-color="rgba(255,255,255,.25)"
          />
          <div v-if="gapText" class="growth-gap">{{ gapText }}</div>
        </div>
      </div>

      <div class="exchange-entry" @click="router.push('/point-exchange')">
        <div class="entry-face">券</div>
        <div class="entry-body">
          <strong>积分兑券</strong>
          <small>{{ availableSummary(account?.availablePoints) }} · 用积分换券，下单更省</small>
        </div>
        <van-icon name="arrow" class="entry-arrow" />
      </div>

      <div class="filter-row">
        <span
          v-for="f in LOG_FILTERS"
          :key="String(f.value)"
          class="filter-chip"
          :class="{ active: filter === f.value }"
          @click="switchFilter(f.value)"
          >{{ f.label }}</span
        >
      </div>

      <div class="log-card">
        <div v-if="!logs.length && !loading" class="log-empty">
          <van-icon name="notes-o" size="36" color="#c4c8d4" />
          <div>暂无积分明细</div>
        </div>
        <div v-for="log in logs" :key="log.id" class="log-item">
          <div class="log-main">
            <div class="log-title">
              {{ log.typeText || '积分变动' }}
              <em v-if="log.orderNo" class="log-order" @click="copyOrderNo(log.orderNo)"
                >{{ log.orderNo }}</em
              >
            </div>
            <div class="log-meta">
              <span>{{ timeText(log.createdAt) }}</span>
              <span v-if="log.remark" class="log-remark">{{ log.remark }}</span>
            </div>
          </div>
          <div class="log-side">
            <div class="log-amount" :class="logTone(log.type)">
              {{ logAmountText(log.points) }}
            </div>
            <div class="log-balance">余 {{ log.balanceAfter ?? 0 }}</div>
          </div>
        </div>
        <div v-if="hasMore" class="log-more" @click="loadMore">
          {{ loading ? '加载中…' : '加载更多' }}
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.page.points {
  padding-bottom: 24px;
}

.exchange-entry {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 12px 12px;
  padding: 12px 14px;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.05);
}

.entry-face {
  width: 38px;
  height: 38px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: linear-gradient(135deg, #eef2ff, #e0e7ff);
  color: #3730a3;
  font-size: 16px;
  font-weight: 800;
}

.entry-body {
  flex: 1;
  min-width: 0;
}

.entry-body strong {
  display: block;
  font-size: 14px;
  color: #111827;
}

.entry-body small {
  font-size: 11px;
  color: #8a90a3;
}

.entry-arrow {
  color: #c4c8d4;
}

.balance-card {
  margin: 12px;
  padding: 16px;
  border-radius: 16px;
  color: #fff;
  background: linear-gradient(135deg, #f59e0b, #ea580c 70%, #c2410c);
  box-shadow: 0 8px 20px rgba(234, 88, 12, 0.22);
}

.balance-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.level-badge {
  font-size: 12px;
  padding: 2px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.22);
}

.rate {
  font-size: 11px;
  opacity: 0.9;
}

.balance-main {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-top: 14px;
}

.balance-label {
  font-size: 12px;
  opacity: 0.85;
}

.balance-value {
  font-size: 32px;
  font-weight: 800;
  line-height: 1.1;
}

.balance-side {
  display: flex;
  gap: 18px;
}

.side-item {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}

.side-label {
  font-size: 11px;
  opacity: 0.8;
}

.side-value {
  font-size: 14px;
  font-weight: 600;
  margin-top: 2px;
}

.balance-tip {
  margin-top: 10px;
  font-size: 11px;
  opacity: 0.9;
}

.growth {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed rgba(255, 255, 255, 0.28);
}

.growth-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  margin-bottom: 8px;
}

.growth-head .muted {
  color: rgba(255, 255, 255, 0.75);
}

.growth-gap {
  margin-top: 8px;
  font-size: 11px;
  opacity: 0.9;
}

.filter-row {
  display: flex;
  gap: 8px;
  padding: 0 12px 10px;
  overflow-x: auto;
}

.filter-chip {
  flex: none;
  font-size: 12px;
  padding: 5px 12px;
  border-radius: 999px;
  background: #fff;
  color: #475569;
  border: 1px solid #e5e8f0;
}

.filter-chip.active {
  background: #fff7ed;
  border-color: #fb923c;
  color: #c2410c;
  font-weight: 600;
}

.log-card {
  margin: 0 12px;
  background: #fff;
  border-radius: 14px;
  overflow: hidden;
}

.log-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  border-bottom: 1px solid #f1f3f8;
}

.log-item:last-child {
  border-bottom: none;
}

.log-main {
  flex: 1;
  min-width: 0;
}

.log-title {
  font-size: 13px;
  color: #1f2937;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.log-order {
  font-size: 11px;
  color: #94a3b8;
  font-style: normal;
}

.log-meta {
  margin-top: 4px;
  font-size: 11px;
  color: #9ca3af;
  display: flex;
  gap: 8px;
}

.log-remark {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.log-side {
  text-align: right;
}

.log-amount {
  font-size: 15px;
  font-weight: 700;
}

.log-amount.in {
  color: #12b76a;
}

.log-amount.out {
  color: #f04438;
}

.log-balance {
  margin-top: 2px;
  font-size: 11px;
  color: #9ca3af;
}

.log-empty {
  padding: 40px 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  color: #9ca3af;
  font-size: 12px;
}

.log-more {
  padding: 12px;
  text-align: center;
  font-size: 12px;
  color: #4f46e5;
}

.empty-card {
  margin: 60px 24px 0;
  padding: 34px 20px;
  background: #fff;
  border-radius: 16px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
}

.empty-title {
  font-size: 14px;
  color: #6b7280;
}
</style>
