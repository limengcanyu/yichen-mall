<template>
  <el-drawer
    :model-value="modelValue"
    :size="620"
    :title="profile ? `${profile.nickname || profile.phone} · 画像` : '会员画像'"
    @update:model-value="close"
  >
    <div v-if="profile" v-loading="loading" class="drawer-body">
      <div class="profile-head">
        <div class="head-main">
          <strong class="name">{{ profile.nickname || '未设置昵称' }}</strong>
          <span class="yc-mono muted">{{ profile.phone }}</span>
          <el-tag size="small" :type="profile.status === 1 ? 'success' : 'info'" effect="plain">
            {{ profile.status === 1 ? '启用' : '禁用' }}
          </el-tag>
        </div>
        <div class="head-tags">
          <el-tag size="small" :type="segmentTagType(profile.segment)" effect="dark">{{
            profile.segmentName
          }}</el-tag>
          <el-tag size="small" effect="plain">{{ profile.levelName }}</el-tag>
          <span class="muted">成长值 {{ profile.growth }} · 积分 {{ profile.points }}</span>
        </div>
        <p class="hint">{{ profileOrderHint(profile.segment) }}</p>
      </div>

      <div class="rfm-grid">
        <div class="rfm-card">
          <div class="rfm-label">R · 最近购买</div>
          <div class="rfm-value" :class="{ muted: profile.rDays === null }">
            {{ rDaysText(profile.rDays) }}
          </div>
          <div class="rfm-sub">{{ rCompareText }}</div>
        </div>
        <div class="rfm-card">
          <div class="rfm-label">F · 本期单数</div>
          <div class="rfm-value">{{ profile.orders }}<small class="unit">单</small></div>
          <div class="rfm-sub">{{ fCompareText }}</div>
        </div>
        <div class="rfm-card">
          <div class="rfm-label">M · 本期净额</div>
          <div class="rfm-value">¥{{ amountOrDash(profile.netAmount) }}</div>
          <div class="rfm-sub">{{ mCompareText }}</div>
        </div>
      </div>

      <div class="block">
        <div class="block-head">
          <strong>近 {{ monthsLabel }}的净消费</strong>
          <span class="muted">按支付时间分桶，口径同 F/M（净额 &gt; 0）</span>
        </div>
        <div v-if="maxAmount <= 0" class="empty-bars muted">近 {{ monthsLabel }}没有消费</div>
        <div v-else class="bars">
          <div v-for="(point, index) in profile.months" :key="point.month" class="bar-col">
            <span class="bar-value">{{ point.netAmount > 0 ? money(point.netAmount) : '' }}</span>
            <div class="bar-track">
              <div class="bar-fill" :style="{ height: `${heights[index] ?? 0}%` }" />
            </div>
            <span class="bar-label">{{ point.label }}</span>
          </div>
        </div>
      </div>

      <div class="block">
        <div class="block-head">
          <strong>最近 {{ profile.recentOrders.length }} 笔订单</strong>
          <span class="muted">含已退款单，让退款事实可见</span>
        </div>
        <el-table :data="profile.recentOrders" size="small" :empty-text="'还没有订单'">
          <el-table-column label="单号" min-width="170">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.orderNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="支付时间" width="132">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.payTime || '未支付' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="实付" width="96" align="right">
            <template #default="{ row }">¥{{ money(row.payAmount) }}</template>
          </el-table-column>
          <el-table-column label="已退" width="92" align="right">
            <template #default="{ row }">
              <span :class="{ refunded: Number(row.refundedAmount) > 0 }"
                >¥{{ money(row.refundedAmount) }}</span
              >
            </template>
          </el-table-column>
          <el-table-column label="状态" width="86" align="center">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">{{ row.statusLabel || '—' }}</el-tag>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <p class="foot muted">
        R/F/M 与汇总页用同一个统计窗口（近 {{ days }} 天），所以这个人在这里的分群与汇总里一致；
        月份柱按自然月，与窗口不同源，是趋势不是同一口径的另一种说法。
      </p>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { adminMemberRfmProfile, type RfmProfile } from '../api'
import { formatAmount } from '../utils/money'
import {
  amountOrDash,
  barHeights,
  maxMonthAmount,
  profileOrderHint,
  rDaysText,
  segmentTagType,
} from '../utils/memberRfm'

const props = defineProps<{
  modelValue: boolean
  memberId: number | null
  days: number
  months: number
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
}>()

const loading = ref(false)
const profile = ref<RfmProfile | null>(null)

const heights = computed(() => barHeights(profile.value?.months ?? []))
const maxAmount = computed(() => maxMonthAmount(profile.value?.months ?? []))
const monthsLabel = computed(() => `${props.months} 个月`)
const rCompareText = computed(() =>
  profile.value
    ? `阈值：≤ ${profile.value.thresholds.rDays ?? '—'} 天算「近」`
    : '—',
)
const fCompareText = computed(() =>
  profile.value ? `阈值：≥ ${profile.value.thresholds.fOrders ?? '—'} 单算「高频」` : '—',
)
const mCompareText = computed(() =>
  profile.value
    ? `阈值：≥ ¥${profile.value.thresholds.mAmount === null ? '—' : formatAmount(profile.value.thresholds.mAmount)} 算「高价值」`
    : '—',
)

function money(value: number | null | undefined): string {
  return formatAmount(value ?? 0)
}

function close(value: boolean) {
  emit('update:modelValue', value)
}

async function load() {
  if (!props.memberId) {
    return
  }
  loading.value = true
  try {
    profile.value = await adminMemberRfmProfile(props.memberId, props.days, props.months)
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.modelValue, props.memberId, props.days, props.months] as const,
  ([visible]) => {
    if (visible) {
      profile.value = null
      void load()
    }
  },
)
</script>

<style scoped>
.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.profile-head {
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.head-main {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.name {
  font-size: 16px;
}
.head-tags {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 8px;
  font-size: 12px;
}
.hint {
  margin: 10px 0 0;
  font-size: 13px;
  color: #475569;
}
.rfm-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.rfm-card {
  padding: 12px 14px;
  border-radius: 12px;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.rfm-label {
  font-size: 12px;
  color: #64748b;
}
.rfm-value {
  margin-top: 4px;
  font-size: 20px;
  font-weight: 600;
}
.rfm-value.muted {
  color: #94a3b8;
}
.rfm-sub {
  margin-top: 4px;
  font-size: 11px;
  color: #94a3b8;
}
.unit {
  margin-left: 2px;
  font-size: 12px;
  font-weight: 400;
  color: #94a3b8;
}
.block {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.block-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 12px;
}
.empty-bars {
  padding: 18px 0;
  text-align: center;
  font-size: 13px;
  background: #f8fafc;
  border-radius: 10px;
}
.bars {
  display: flex;
  align-items: flex-end;
  gap: 6px;
  height: 168px;
  padding: 8px 4px 0;
  overflow-x: auto;
}
.bar-col {
  flex: 1 1 0;
  min-width: 34px;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 100%;
}
.bar-value {
  font-size: 10px;
  color: #94a3b8;
  height: 14px;
  white-space: nowrap;
}
.bar-track {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.bar-fill {
  width: 60%;
  min-height: 2px;
  border-radius: 4px 4px 0 0;
  background: linear-gradient(180deg, #60a5fa, #2563eb);
}
.bar-label {
  margin-top: 6px;
  font-size: 10px;
  color: #94a3b8;
  white-space: nowrap;
}
.refunded {
  color: #dc2626;
  font-weight: 600;
}
.foot {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
}
.muted {
  color: #94a3b8;
}
</style>
