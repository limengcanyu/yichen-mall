<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>会员分群</h1>
        <p>
          按<strong>最近买过没有（R）</strong>、<strong>买了多少次（F）</strong>、<strong>花了多少钱（M）</strong>
          把会员分成九群。等级只看累计成长值——一次大单就永久升档，分不出「半年买一次大额」和
          「每个月都买」；这一页看的是<strong>最近这一段窗口里的行为</strong>，用来决定该维护谁、该唤醒谁
        </p>
      </div>
      <div class="head-actions">
        <el-radio-group v-model="days" @change="onDaysChange">
          <el-radio-button :value="30">近 30 天</el-radio-button>
          <el-radio-button :value="90">近 90 天</el-radio-button>
          <el-radio-button :value="180">近 180 天</el-radio-button>
        </el-radio-group>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">会员总数</div>
          <div class="kpi-value">
            {{ summary?.memberTotal ?? 0 }}<small class="unit">人</small>
          </div>
          <div class="kpi-sub">本期未消费 {{ summary?.lapsedCount ?? 0 }} 人</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">本期有消费</div>
          <div class="kpi-value">
            {{ summary?.activeCount ?? 0 }}<small class="unit">人</small>
          </div>
          <div class="kpi-sub">
            {{
              summary && summary.memberTotal > 0
                ? `占 ${percentText((summary.activeCount / summary.memberTotal) * 100)}`
                : '窗口内没有下单会员'
            }}
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">本期净消费</div>
          <div class="kpi-value">¥{{ amountOrDash(summary?.amountTotal ?? null) }}</div>
          <div class="kpi-sub">实付扣退款，含运费</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">人均消费</div>
          <div class="kpi-value" :class="{ muted: !summary || summary.avgAmount === null }">
            ¥{{ amountOrDash(summary?.avgAmount ?? null) }}
          </div>
          <div class="kpi-sub">只算本期有消费的人</div>
        </div>
      </div>

      <div class="rfm-threshold">
        <el-icon><InfoFilled /></el-icon>
        <span>{{ thresholdLine }}</span>
        <span v-if="summary" class="yc-mono muted"
          >{{ summary.start }} → {{ summary.end }}（{{ summary.label }}）</span
        >
      </div>

      <div v-if="segments.length === 0" class="empty muted">还没有数据，点右上角刷新</div>
      <div v-else class="segment-grid">
        <div
          v-for="row in segments"
          :key="row.code"
          class="segment-card"
          :class="`tone-${segmentTone(row.code)}`"
          @click="openSegment(row)"
        >
          <div class="card-top">
            <div class="card-name">
              <i class="tone-bar" />
              <strong>{{ row.name }}</strong>
              <span class="yc-mono muted">{{ row.code }}</span>
            </div>
            <span class="card-count">
              {{ row.memberCount }}<small>人</small>
              <em>{{ percentText(row.memberPercent) }}</em>
            </span>
          </div>
          <div class="card-money">
            ¥{{ amountOrDash(row.netAmount) }}
            <em>净额占比 {{ percentText(row.amountPercent) }}</em>
          </div>
          <div class="card-action">{{ row.action }}</div>
        </div>
      </div>

      <div class="footnote">
        <p><strong>窗口</strong>：按支付时间归集，左闭右开；只认 30 / 90 / 180 三档。</p>
        <p>
          <strong>有效订单</strong>：<code>实付 − 已退 &gt; 0</code>。全退款单既不算一次购买也不贡献金额，
          部分退款按净额计入；金额含运费，与订单实付同口径。
        </p>
        <p>
          <strong>阈值</strong>：取本期有消费会员的<strong>中位数</strong>，判定含等号
          （R ≤ 阈值算「近」、F ≥ 阈值算「高频」、M ≥ 阈值算「高价值」）。
        </p>
        <p>
          <strong>小样本</strong>：人少时中位数会退化（例如只有一个人买过，阈值就等于他自己，
          于是全员「高频」）。这是刻意接受的——数字都在上面写着，不解释才是误导。
        </p>
      </div>
    </div>

    <MemberRfmSegmentDrawer
      v-model="segmentVisible"
      :row="activeSegment"
      :days="days"
      @open-profile="openProfile"
    />
    <MemberRfmProfileDrawer
      v-model="profileVisible"
      :member-id="activeMemberId"
      :days="days"
      :months="months"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { InfoFilled, Refresh } from '@element-plus/icons-vue'
import { adminMemberRfmSummary, type RfmSegmentRow, type RfmSummary } from '../api'
import MemberRfmProfileDrawer from '../components/MemberRfmProfileDrawer.vue'
import MemberRfmSegmentDrawer from '../components/MemberRfmSegmentDrawer.vue'
import {
  amountOrDash,
  percentText,
  segmentGridOrder,
  segmentTone,
  thresholdText,
} from '../utils/memberRfm'

const DAYS_KEY = 'yichen_rfm_days'
const DAY_OPTIONS = [30, 90, 180]

const days = ref(readDays())
const months = 12
const loading = ref(false)
const summary = ref<RfmSummary | null>(null)
const segmentVisible = ref(false)
const activeSegment = ref<RfmSegmentRow | null>(null)
const profileVisible = ref(false)
const activeMemberId = ref<number | null>(null)

const segments = computed(() => segmentGridOrder(summary.value?.segments))
const thresholdLine = computed(() => thresholdText(summary.value?.thresholds))

function readDays(): number {
  const raw = Number(localStorage.getItem(DAYS_KEY))
  return DAY_OPTIONS.includes(raw) ? raw : 90
}

function onDaysChange() {
  localStorage.setItem(DAYS_KEY, String(days.value))
  void load()
}

async function load() {
  loading.value = true
  try {
    summary.value = await adminMemberRfmSummary(days.value)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '分群数据加载失败')
  } finally {
    loading.value = false
  }
}

function openSegment(row: RfmSegmentRow) {
  activeSegment.value = row
  segmentVisible.value = true
}

/** 先关清单抽屉再开画像，避免两个抽屉叠在一起（同 M56 的结论）。 */
function openProfile(memberId: number) {
  segmentVisible.value = false
  activeMemberId.value = memberId
  profileVisible.value = true
}

onMounted(() => {
  void load()
})
</script>

<style scoped>
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  padding: 20px 20px 14px;
}
.kpi-card {
  padding: 16px 18px;
  border-radius: 14px;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
  box-shadow: 0 10px 30px -24px rgba(17, 24, 39, 0.4);
}
.kpi-label {
  font-size: 12px;
  color: #64748b;
}
.kpi-value {
  margin-top: 6px;
  font-size: 24px;
  font-weight: 600;
  color: #0f172a;
}
.kpi-value.muted {
  color: #94a3b8;
}
.unit {
  margin-left: 3px;
  font-size: 12px;
  font-weight: 400;
  color: #94a3b8;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 12px;
  color: #94a3b8;
}
.rfm-threshold {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin: 0 20px 16px;
  padding: 10px 14px;
  border-radius: 10px;
  background: #f1f5f9;
  color: #334155;
  font-size: 13px;
}
.segment-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
  padding: 0 20px 18px;
}
.segment-card {
  position: relative;
  padding: 14px 16px 14px 20px;
  border-radius: 14px;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
  cursor: pointer;
  transition:
    box-shadow 0.18s ease,
    transform 0.18s ease;
}
.segment-card:hover {
  transform: translateY(-1px);
  box-shadow: 0 16px 32px -26px rgba(15, 23, 42, 0.55);
}
.tone-bar {
  position: absolute;
  left: 0;
  top: 14px;
  bottom: 14px;
  width: 4px;
  border-radius: 0 4px 4px 0;
  background: #94a3b8;
}
.tone-champion .tone-bar {
  background: #16a34a;
}
.tone-loyal .tone-bar {
  background: #2563eb;
}
.tone-potential .tone-bar {
  background: #0ea5e9;
}
.tone-risk .tone-bar {
  background: #dc2626;
}
.tone-value .tone-bar {
  background: #7c3aed;
}
.tone-keep .tone-bar {
  background: #d97706;
}
.tone-develop .tone-bar {
  background: #0891b2;
}
.tone-hibernate .tone-bar {
  background: #64748b;
}
.tone-lapsed .tone-bar {
  background: #cbd5e1;
}
.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.card-name {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.card-count {
  font-size: 20px;
  font-weight: 600;
  color: #0f172a;
  white-space: nowrap;
}
.card-count small {
  margin-left: 2px;
  font-size: 12px;
  font-weight: 400;
  color: #94a3b8;
}
.card-count em {
  margin-left: 6px;
  font-size: 12px;
  font-style: normal;
  font-weight: 400;
  color: #64748b;
}
.card-money {
  margin-top: 8px;
  font-size: 14px;
  font-weight: 600;
  color: #334155;
}
.card-money em {
  margin-left: 8px;
  font-size: 12px;
  font-style: normal;
  font-weight: 400;
  color: #94a3b8;
}
.card-action {
  margin-top: 6px;
  font-size: 12px;
  color: #64748b;
  line-height: 1.6;
}
.footnote {
  padding: 0 20px 20px;
  font-size: 12px;
  color: #64748b;
  line-height: 1.8;
}
.footnote p {
  margin: 0;
}
.footnote code {
  padding: 0 4px;
  border-radius: 4px;
  background: #f1f5f9;
  font-size: 12px;
}
.empty {
  padding: 40px 0;
  text-align: center;
  font-size: 13px;
}
.muted {
  color: #94a3b8;
}
</style>
