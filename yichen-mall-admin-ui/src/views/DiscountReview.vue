<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>价格与让利复盘</h1>
        <p>
          四层优惠（<strong>限时折扣</strong>、<strong>满减</strong>、<strong>优惠券</strong>、<strong>积分抵扣</strong>）
          各自能配、各自有页面，但没有任何一页回答「这个窗口一共让了多少钱、让给了谁、哪一条最划算」。
          工作台的 GMV 里优惠已经扣完——<strong>让利越猛，看板越难看，却看不出是优惠换来的</strong>。
          这一页把四层摊开，用「无让利单」当基准，看有让利的单到底多买了多少
        </p>
      </div>
      <div class="head-actions">
        <el-radio-group v-model="days" @change="onDaysChange">
          <el-radio-button :value="7">近 7 天</el-radio-button>
          <el-radio-button :value="30">近 30 天</el-radio-button>
          <el-radio-button :value="90">近 90 天</el-radio-button>
        </el-radio-group>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">让利合计</div>
          <div class="kpi-value">¥{{ amountText(summary?.discountAmount) }}</div>
          <div class="kpi-sub">占原价 {{ percentText(summary?.discountRate) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">有让利单占比</div>
          <div class="kpi-value" :class="{ muted: summary?.discountOrderRate == null }">
            {{ percentText(summary?.discountOrderRate) }}
          </div>
          <div class="kpi-sub">
            {{ summary?.discountOrderCount ?? 0 }} / {{ summary?.orderCount ?? 0 }} 单
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">成交商品额</div>
          <div class="kpi-value">¥{{ amountText(summary?.goodsAmount) }}</div>
          <div class="kpi-sub">原价 ¥{{ amountText(summary?.originalAmount) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">净实付</div>
          <div class="kpi-value">¥{{ amountText(summary?.netPayAmount) }}</div>
          <div class="kpi-sub">含运费 ¥{{ amountText(summary?.freightAmount) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">客单价</div>
          <div class="kpi-value" :class="{ muted: summary?.aov == null }">
            ¥{{ amountText(summary?.aov) }}
          </div>
          <div class="kpi-sub">无让利单 ¥{{ amountText(summary?.baseAov) }}</div>
        </div>
      </div>

      <div class="layer-block">
        <div class="layer-head">
          <span class="block-title">四层让利构成</span>
          <span class="yc-mono muted">
            {{ summary?.start }} → {{ summary?.end }}（{{ summary?.label ?? daysTextOf(days) }}）
          </span>
        </div>
        <div v-if="layerEmpty" class="layer-empty muted">本期没有让利</div>
        <div v-else class="layer-strip">
          <i
            v-for="seg in strips"
            :key="seg.key"
            class="layer-seg"
            :style="{ width: seg.percent + '%', background: seg.color }"
          />
        </div>
        <div class="layer-legend">
          <span v-for="row in layers" :key="row.key" :title="row.hint">
            <i :style="{ background: row.color }" />
            {{ row.label }}
            <b>¥{{ amountText(row.amount) }}</b>
            <em>{{ percentText(row.share) }}</em>
          </span>
        </div>
      </div>

      <section class="block">
        <div class="block-head">
          <span class="block-title">让利率趋势</span>
          <span class="muted">柱高按区间最大让利率等比，悬停看当日明细</span>
        </div>
        <div v-if="trendPoints.length === 0" class="empty muted">还没有数据，点右上角刷新</div>
        <div v-else class="trend">
          <div v-for="(point, index) in trendPoints" :key="point.date" class="trend-col">
            <div class="trend-track">
              <div
                class="trend-bar"
                :class="{ zero: heights[index] === 0 }"
                :style="{ height: heights[index] + '%' }"
                :title="pointTipOf(point)"
              />
            </div>
            <span v-if="index % labelStep === 0 || index === trendPoints.length - 1" class="trend-label">
              {{ point.label }}
            </span>
          </div>
        </div>
      </section>

      <section class="block">
        <div class="block-head">
          <span class="block-title">让利叠加分布</span>
          <span class="muted">
            共 {{ stacking?.orderCount ?? 0 }} 单，一单叠几层优惠决定毛利被削多少
          </span>
        </div>
        <div v-for="row in stackingRows" :key="row.layers" class="stack-row">
          <span class="stack-label">{{ row.label }}</span>
          <div class="stack-track">
            <div
              class="stack-bar"
              :class="{ zero: !row.rate }"
              :style="{ width: (row.rate ?? 0) + '%' }"
            />
          </div>
          <span class="stack-count">{{ row.orderCount }} 单</span>
          <span class="stack-rate">{{ percentText(row.rate) }}</span>
          <span class="stack-amount">¥{{ amountText(row.discountAmount) }}</span>
        </div>
      </section>

      <section class="block">
        <div class="block-head">
          <span class="block-title">让利来源排行</span>
          <span class="muted">
            该类合计 ¥{{ amountText(sources?.totalAmount) }}，占比按这一类的让利额算
          </span>
        </div>
        <el-tabs v-model="sourceType" @tab-change="onTypeChange">
          <el-tab-pane v-for="type in SOURCE_TYPES" :key="type" :label="typeLabelOf(type)" :name="type" />
        </el-tabs>
        <div v-if="sourceItems.length === 0" class="empty muted">{{ sourceEmptyHint(sourceType) }}</div>
        <div v-else class="source-table">
          <div class="source-row source-head">
            <span>名称</span>
            <span class="num">单数</span>
            <span class="num">让利额</span>
            <span class="num">占比</span>
            <span class="num">商品客单价</span>
            <span class="num">较无让利</span>
          </div>
          <div v-for="(row, index) in sourceItems" :key="`${row.id ?? 'n'}-${index}`" class="source-row">
            <span class="source-name">
              {{ row.name }}
              <em v-if="row.id !== null" class="yc-mono muted">#{{ row.id }}</em>
            </span>
            <span class="num">{{ row.orderCount }}</span>
            <span class="num">¥{{ amountText(row.discountAmount) }}</span>
            <span class="num">{{ percentText(row.share) }}</span>
            <span class="num">¥{{ amountText(row.goodsAov) }}</span>
            <span class="num" :class="{ up: (row.liftRate ?? 0) > 0, down: (row.liftRate ?? 0) < 0 }">
              {{ liftText(row.liftRate) }}
            </span>
          </div>
        </div>
      </section>

      <div class="footnote">
        <p>
          <strong>窗口</strong>：按支付时间归集、左闭右开；只认 7 / 30 / 90 三档，其它值按近 30 天算。
        </p>
        <p>
          <strong>有效订单</strong>：<code>实付 − 已退 &gt; 0</code>。全退款单不计让利（钱退回去了，
          没换来成交）；部分退款按原单金额计——退款不区分「退的是货款还是优惠」，所以退款率高的活动
          在这里会显得比实际划算。
        </p>
        <p>
          <strong>口径</strong>：让利合计 = 限时折扣（明细级：Σ max(原价 − 成交价, 0) × 件数）+ 满减
          + 券 + 积分抵扣；让利率的分母是<strong>原价商品额</strong>，不是成交商品额。成交商品额已含
          限时折扣，所以「商品额 − 满减 − 券 − 积分 + 运费 = 实付」里不再减折扣一次。
        </p>
        <p>
          <strong>券名与基准</strong>：订单只存券 id，排行里的券名取券模板<strong>当前</strong>名字
          （改名会回刷历史统计）；「较无让利」的基准是本窗口内四层全 0 的单，没有这类单时显示 —
        </p>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import {
  adminDiscountSources,
  adminDiscountStacking,
  adminDiscountSummary,
  adminDiscountTrend,
  type DiscountPoint,
  type DiscountSources,
  type DiscountStacking,
  type DiscountSummary,
} from '../api'
import {
  DISCOUNT_DAY_OPTIONS,
  SOURCE_TYPES,
  amountText,
  barHeights,
  daysTextOf,
  layerEmptyOf,
  layerRowsOf,
  layerStripsOf,
  liftText,
  percentText,
  pointTipOf,
  sourceEmptyHint,
  sourceRowsOf,
  stackingRowsOf,
  typeLabelOf,
} from '../utils/discountReview'

const DAYS_KEY = 'yichen_discount_days'
const TYPE_KEY = 'yichen_discount_source'

const days = ref(readDays())
const sourceType = ref(readType())
const loading = ref(false)
const summary = ref<DiscountSummary | null>(null)
const trendPoints = ref<DiscountPoint[]>([])
const stacking = ref<DiscountStacking | null>(null)
const sources = ref<DiscountSources | null>(null)

const layers = computed(() => layerRowsOf(summary.value))
const strips = computed(() => layerStripsOf(summary.value))
const layerEmpty = computed(() => layerEmptyOf(summary.value))
const heights = computed(() => barHeights(trendPoints.value))
const stackingRows = computed(() => stackingRowsOf(stacking.value?.buckets))
const sourceItems = computed(() => sourceRowsOf(sources.value?.items))
/** 天数多时日期标签隔几个显示一次，避免 90 个 label 叠在一起。 */
const labelStep = computed(() => Math.max(1, Math.ceil(trendPoints.value.length / 10)))

function readDays(): number {
  const raw = Number(localStorage.getItem(DAYS_KEY))
  return DISCOUNT_DAY_OPTIONS.includes(raw) ? raw : 30
}

function readType(): string {
  const raw = localStorage.getItem(TYPE_KEY) ?? ''
  return (SOURCE_TYPES as readonly string[]).includes(raw) ? raw : 'promotion'
}

function onDaysChange() {
  localStorage.setItem(DAYS_KEY, String(days.value))
  void load()
}

function onTypeChange(name: string | number) {
  sourceType.value = String(name)
  localStorage.setItem(TYPE_KEY, sourceType.value)
  void loadSources()
}

async function load() {
  loading.value = true
  try {
    const [summaryData, trendData, stackingData] = await Promise.all([
      adminDiscountSummary(days.value),
      adminDiscountTrend(days.value),
      adminDiscountStacking(days.value),
    ])
    summary.value = summaryData
    trendPoints.value = trendData.points
    stacking.value = stackingData
    await loadSources()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '让利数据加载失败')
  } finally {
    loading.value = false
  }
}

async function loadSources() {
  try {
    sources.value = await adminDiscountSources({ type: sourceType.value, days: days.value })
  } catch (e) {
    sources.value = null
    ElMessage.error(e instanceof Error ? e.message : '来源排行加载失败')
  }
}

onMounted(() => {
  void load()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
  flex-wrap: nowrap;
  white-space: nowrap;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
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
.kpi-sub {
  margin-top: 6px;
  font-size: 12px;
  color: #94a3b8;
}
.layer-block {
  margin: 0 20px 18px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
}
.layer-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.layer-strip {
  display: flex;
  height: 14px;
  border-radius: 999px;
  overflow: hidden;
  background: #e2e8f0;
}
.layer-seg {
  display: block;
  height: 100%;
}
.layer-empty {
  height: 14px;
  border-radius: 999px;
  background: #e2e8f0;
  font-size: 11px;
  line-height: 14px;
  text-align: center;
}
.layer-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  margin-top: 10px;
  font-size: 12px;
  color: #475569;
}
.layer-legend i {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 2px;
  margin-right: 5px;
}
.layer-legend b {
  margin-left: 4px;
  font-weight: 600;
  color: #0f172a;
}
.layer-legend em {
  margin-left: 6px;
  font-style: normal;
  color: #94a3b8;
}
.layer-legend em::before {
  content: '· ';
  color: #cbd5e1;
}
.block {
  margin: 0 20px 18px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  font-size: 12px;
}
.block-title {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.trend {
  display: flex;
  align-items: flex-end;
  gap: 4px;
  height: 140px;
  padding-bottom: 18px;
}
.trend-col {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  height: 100%;
  position: relative;
}
.trend-track {
  display: flex;
  align-items: flex-end;
  width: 100%;
  height: 100%;
}
.trend-bar {
  width: 70%;
  margin: 0 auto;
  border-radius: 4px 4px 0 0;
  background: linear-gradient(180deg, #6366f1, #a5b4fc);
  transition: height 0.2s ease;
  cursor: default;
}
.trend-bar.zero {
  height: 2px !important;
  background: #e2e8f0;
}
.trend-label {
  position: absolute;
  bottom: -16px;
  font-size: 11px;
  color: #94a3b8;
  white-space: nowrap;
}
.stack-row {
  display: grid;
  grid-template-columns: 64px minmax(0, 1fr) 64px 64px 100px;
  align-items: center;
  gap: 10px;
  padding: 5px 0;
  font-size: 12px;
  color: #475569;
}
.stack-label {
  font-weight: 600;
  color: #0f172a;
}
.stack-track {
  height: 10px;
  border-radius: 999px;
  background: #f1f5f9;
  overflow: hidden;
}
.stack-bar {
  height: 100%;
  border-radius: 999px;
  background: #6366f1;
}
.stack-bar.zero {
  background: transparent;
}
.stack-count,
.stack-rate {
  text-align: right;
}
.stack-amount {
  text-align: right;
  font-variant-numeric: tabular-nums;
  color: #0f172a;
}
.source-table {
  font-size: 13px;
}
.source-row {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) 70px 110px 80px 110px 100px;
  align-items: center;
  gap: 10px;
  padding: 9px 4px;
  border-bottom: 1px solid #f1f5f9;
  color: #334155;
}
.source-row:last-child {
  border-bottom: none;
}
.source-head {
  font-size: 12px;
  color: #94a3b8;
  border-bottom: 1px solid #e2e8f0;
}
.source-name {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #0f172a;
}
.source-name em {
  font-style: normal;
  font-size: 11px;
}
.num {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.num.up {
  color: #16a34a;
}
.num.down {
  color: #dc2626;
}
.empty {
  padding: 18px 4px;
  font-size: 13px;
}
.footnote {
  margin: 0 20px;
  padding: 2px 0 20px;
  font-size: 12px;
  color: #94a3b8;
}
.footnote p {
  margin: 4px 0;
}
.footnote code {
  padding: 1px 5px;
  border-radius: 4px;
  background: #f1f5f9;
  color: #475569;
}
</style>
