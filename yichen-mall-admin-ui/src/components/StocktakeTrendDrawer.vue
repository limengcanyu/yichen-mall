<template>
  <el-drawer
    :model-value="modelValue"
    title="盘点差异分析"
    size="1160px"
    destroy-on-close
    @update:model-value="onVisible"
  >
    <div v-loading="loading" class="drawer-body">
      <div class="trend-head">
        <el-radio-group v-model="months" @change="onMonthsChange">
          <el-radio-button v-for="item in TREND_MONTHS" :key="item" :value="item">
            近 {{ item }} 个月
          </el-radio-button>
        </el-radio-group>
        <span class="muted">
          口径：只算「已完成」且填了实盘的盘点单，按<strong>确认时间</strong>落在月份；差异 = 实盘 −
          账面，净额恒等于盘盈 − 盘亏
        </span>
      </div>

      <div v-if="trend" class="range-line muted">
        区间 {{ trend.from }} ~ {{ trend.to }}（左闭右开） · 点集 {{ trend.points.length }} 个月
      </div>

      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">盘盈合计</div>
          <div class="kpi-value gain-text">
            +{{ formatQty(totals.gain) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">实盘多于账面的件数</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">盘亏合计</div>
          <div class="kpi-value loss-text">
            -{{ formatQty(totals.loss) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">实盘少于账面的件数</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">净差异</div>
          <div class="kpi-value" :class="`tone-${netTone(totals.net)}`">
            {{ signedQty(totals.net) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">盘盈 − 盘亏</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">完成单数</div>
          <div class="kpi-value">{{ totals.finishedCount }}<small class="unit">张</small></div>
          <div class="kpi-sub">差异行 {{ totals.diffLines }} 行</div>
        </div>
      </div>

      <div class="block">
        <div class="block-head">
          <h4>月度趋势</h4>
          <span class="legend">
            <i class="dot dot-gain"></i>盘盈 <i class="dot dot-loss"></i>盘亏
            <span class="muted">柱高按区间最大件数等比，0 的月份留空位</span>
          </span>
        </div>
        <div class="chart-grid">
          <div
            v-for="point in points"
            :key="point.month"
            class="chart-col"
            :title="barTitle(point)"
          >
            <div class="col-qty gain-text">{{ point.gainQty > 0 ? '+' + point.gainQty : '' }}</div>
            <div class="bar-up">
              <i
                v-if="point.gainQty > 0"
                class="bar bar-gain"
                :style="{ height: barPct(point.gainQty, max) + '%' }"
              ></i>
            </div>
            <div class="zero-line"></div>
            <div class="bar-down">
              <i
                v-if="point.lossQty > 0"
                class="bar bar-loss"
                :style="{ height: barPct(point.lossQty, max) + '%' }"
              ></i>
            </div>
            <div class="col-qty loss-text">{{ point.lossQty > 0 ? '-' + point.lossQty : '' }}</div>
            <div class="col-month">
              {{ point.label }}
              <span
                v-if="point.netQty !== 0"
                class="col-net"
                :class="`tone-${netTone(point.netQty)}`"
              >
                {{ signedQty(point.netQty) }}
              </span>
            </div>
          </div>
        </div>
      </div>

      <div class="rank-grid">
        <div v-for="column in rankColumns" :key="column.direction" class="block rank-block">
          <div class="block-head">
            <h4>{{ column.title }}</h4>
            <span class="muted">点击一行看这个 SKU 的历史</span>
          </div>
          <div v-if="column.rows.length === 0" class="empty-line muted">
            区间内没有{{ column.title }}
          </div>
          <div v-else class="rank-list">
            <div
              v-for="(row, index) in column.rows"
              :key="row.skuId"
              class="rank-row"
              :class="{ active: history.skuId === row.skuId }"
              @click="openHistory(row.skuId)"
            >
              <span class="rank-no" :class="index < 3 ? 'top3' : ''">{{ index + 1 }}</span>
              <div class="rank-main">
                <div class="rank-name">{{ row.spuName || '—' }}</div>
                <div class="rank-sub yc-mono">
                  {{ row.skuNo || '—' }} · {{ row.skuName || '—' }}
                </div>
              </div>
              <div class="rank-qty" :class="`tone-${netTone(row.netQty)}`">
                {{ signedQty(column.direction === 'loss' ? -row.lossQty : row.gainQty) }}
              </div>
              <div class="rank-meta muted">{{ rankingSubtitle(row) }}</div>
            </div>
          </div>
        </div>
      </div>

      <div class="block reason-block">
        <div class="block-head">
          <h4>原因分布</h4>
          <el-radio-group v-model="reasonDirection" size="small" @change="reloadReasonSummary">
            <el-radio-button value="loss">盘亏</el-radio-button>
            <el-radio-button value="gain">盘盈</el-radio-button>
          </el-radio-group>
        </div>
        <div v-if="reasonSummary" class="range-line muted">
          区间 {{ reasonSummary.from }} ~ {{ reasonSummary.to }} · 合计
          {{ reasonSummary.totalLines }} 行 / {{ reasonSummary.totalQty }} 件
          <template v-if="reasonSummary.unclassified.lines > 0">
            · 未归因 {{ reasonSummary.unclassified.lines }} 行 /
            {{ reasonSummary.unclassified.qty }} 件
          </template>
        </div>
        <div v-if="reasonRows.length === 0" class="empty-line muted">{{ summaryEmptyText() }}</div>
        <div v-else class="reason-list" :class="`is-${reasonDirection}`">
          <div
            v-for="row in reasonRows"
            :key="row.key"
            class="reason-row"
            :class="{ 'is-unclassified': row.unclassified }"
          >
            <div class="reason-main">
              <div class="reason-name">{{ row.name }}</div>
              <div class="reason-sub muted">{{ row.lines }} 行</div>
            </div>
            <div class="reason-bar"><i :style="{ width: `${row.pct}%` }"></i></div>
            <div class="reason-qty">{{ row.qty }}<small class="unit">件</small></div>
          </div>
        </div>
      </div>

      <div v-if="history.skuId" class="block history-block">
        <div class="block-head">
          <h4>
            单 SKU 差异历史
            <span class="history-name">{{ historyTitle }}</span>
          </h4>
          <span class="muted">{{ historySummary(history.points) }}</span>
        </div>
        <div v-if="history.loading" class="empty-line muted">加载中…</div>
        <div v-else-if="history.points.length === 0" class="empty-line muted">
          这个 SKU 在区间内没有已完成的盘点记录
        </div>
        <template v-else>
          <el-table :data="historyShown" size="small" border class="history-table">
            <el-table-column label="盘点单号" min-width="180">
              <template #default="{ row }">
                <span class="yc-mono">{{ row.stocktakeNo }}</span>
              </template>
            </el-table-column>
            <el-table-column label="确认时间" min-width="160">
              <template #default="{ row }">{{ formatDateTime(row.finishedAt) }}</template>
            </el-table-column>
            <el-table-column label="账面快照" width="110" align="right">
              <template #default="{ row }">{{ row.bookQty }}</template>
            </el-table-column>
            <el-table-column label="实盘" width="110" align="right">
              <template #default="{ row }">{{ row.countedQty }}</template>
            </el-table-column>
            <el-table-column label="差异" width="100" align="right">
              <template #default="{ row }">
                <span :class="`tone-${netTone(row.diffQty)}`">{{ signedQty(row.diffQty) }}</span>
              </template>
            </el-table-column>
          </el-table>
          <div
            v-if="historyLimitText(history.points.length, historyShown.length)"
            class="muted limit-line"
          >
            {{ historyLimitText(history.points.length, historyShown.length) }}
          </div>
        </template>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  adminStocktakeReasonSummary,
  adminStocktakeSkuHistory,
  adminStocktakeSkuRanking,
  adminStocktakeTrend,
  type StocktakeRankingRow,
  type StocktakeReasonSummaryView,
  type StocktakeSkuHistoryPoint,
  type StocktakeTrendPoint,
  type StocktakeTrendView,
} from '../api'
import { formatDateTime } from '../utils/settlement'
import { summaryEmptyText, summaryRows } from '../utils/stocktakeReason'
import { formatQty } from '../utils/supplierReconcile'
import {
  DEFAULT_TREND_MONTHS,
  HISTORY_SHOW_LIMIT,
  TREND_MONTHS,
  TREND_RANKING_LIMIT,
  barPct,
  barTitle,
  directionLabel,
  fillMonths,
  historyLimitText,
  historySummary,
  maxQty,
  netTone,
  rankingSubtitle,
  signedQty,
  trendTotals,
} from '../utils/stocktakeTrend'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()

const months = ref<number>(DEFAULT_TREND_MONTHS)
const loading = ref(false)
const trend = ref<StocktakeTrendView | null>(null)
const lossRows = ref<StocktakeRankingRow[]>([])
const gainRows = ref<StocktakeRankingRow[]>([])
/** 原因分布的方向切换（与 TOP 双栏独立：这里是单方向看构成，不是两栏对照）。 */
const reasonDirection = ref<'loss' | 'gain'>('loss')
const reasonSummary = ref<StocktakeReasonSummaryView | null>(null)

const history = reactive({
  skuId: 0,
  loading: false,
  points: [] as StocktakeSkuHistoryPoint[],
  skuNo: '',
  skuName: '',
  spuName: '',
})

const points = computed<StocktakeTrendPoint[]>(() =>
  fillMonths((trend.value?.points || []) as StocktakeTrendPoint[], months.value),
)
const max = computed(() => maxQty(points.value))
const totals = computed(() => trendTotals(points.value))
const rankColumns = computed(() => [
  {
    direction: 'loss',
    title: `${directionLabel('loss')} TOP ${TREND_RANKING_LIMIT}`,
    rows: lossRows.value,
  },
  {
    direction: 'gain',
    title: `${directionLabel('gain')} TOP ${TREND_RANKING_LIMIT}`,
    rows: gainRows.value,
  },
])
/** 原因分布条：原因行 + 未归因（恒最后，灰色），占比按最大件数等比。 */
const reasonRows = computed(() => summaryRows(reasonSummary.value))
const historyTitle = computed(() => {
  const name = history.spuName || history.skuName || '—'
  return history.skuNo ? `${name} · ${history.skuNo}` : name
})
/** 页面只铺最近 12 次，更早的靠单号查（后端把区间内的记录全给回来）。 */
const historyShown = computed(() => history.points.slice(0, HISTORY_SHOW_LIMIT))

/** 区间切换：趋势与排行重拉，已选中的 SKU 历史也跟着换区间（不然会出现「6 个月的历史配 12 个月的柱子」）。 */
async function onMonthsChange() {
  try {
    await reload()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载差异分析失败')
    return
  }
  if (history.skuId) await openHistory(history.skuId)
}

async function reload() {
  loading.value = true
  try {
    const [trendData, lossData, gainData, reasonData] = await Promise.all([
      adminStocktakeTrend(months.value),
      adminStocktakeSkuRanking({
        months: months.value,
        direction: 'loss',
        limit: TREND_RANKING_LIMIT,
      }),
      adminStocktakeSkuRanking({
        months: months.value,
        direction: 'gain',
        limit: TREND_RANKING_LIMIT,
      }),
      // 归因汇总失败不该让整块分析打不开：兜底成空，只少一个块
      adminStocktakeReasonSummary({
        months: months.value,
        direction: reasonDirection.value,
      }).catch(() => null),
    ])
    trend.value = trendData
    lossRows.value = lossData.items || []
    gainRows.value = gainData.items || []
    reasonSummary.value = reasonData
    if (
      history.skuId &&
      !lossRows.value.concat(gainRows.value).some(row => row.skuId === history.skuId)
    ) {
      resetHistory()
    }
  } catch (e) {
    trend.value = null
    lossRows.value = []
    gainRows.value = []
    reasonSummary.value = null
    throw e
  } finally {
    loading.value = false
  }
}

/** 切盘亏/盘盈只重拉原因分布，不动趋势与排行（它们与方向无关）。 */
async function reloadReasonSummary() {
  try {
    reasonSummary.value = await adminStocktakeReasonSummary({
      months: months.value,
      direction: reasonDirection.value,
    })
  } catch (e) {
    reasonSummary.value = null
    ElMessage.error(e instanceof Error ? e.message : '加载原因分布失败')
  }
}

async function openHistory(skuId: number) {
  history.skuId = skuId
  history.loading = true
  try {
    const data = await adminStocktakeSkuHistory({ skuId, months: months.value })
    history.points = data.points || []
    history.skuNo = data.skuNo || ''
    history.skuName = data.skuName || ''
    history.spuName = data.spuName || ''
  } catch {
    history.points = []
  } finally {
    history.loading = false
  }
}

function resetHistory() {
  history.skuId = 0
  history.loading = false
  history.points = []
  history.skuNo = ''
  history.skuName = ''
  history.spuName = ''
}

function onVisible(value: boolean) {
  emit('update:modelValue', value)
}

watch(
  () => props.modelValue,
  async visible => {
    if (!visible) return
    resetHistory()
    reasonDirection.value = 'loss'
    try {
      await reload()
    } catch (e) {
      ElMessage.error(e instanceof Error ? e.message : '加载差异分析失败')
    }
  },
)
</script>

<style scoped>
.drawer-body {
  padding: 0 4px;
}
.trend-head {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}
.trend-head .muted {
  flex: 1;
  min-width: 320px;
  line-height: 1.6;
}
.range-line {
  margin-top: 8px;
  font-size: 12px;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin: 14px 0 4px;
}
.kpi-card {
  padding: 14px 16px;
  border-radius: 14px;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
  box-shadow: 0 10px 30px -24px rgba(17, 24, 39, 0.4);
}
.kpi-label {
  font-size: 12px;
  color: #6b7280;
  font-weight: 600;
}
.kpi-value {
  margin-top: 6px;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.kpi-value .unit {
  margin-left: 3px;
  font-size: 12px;
  font-weight: 500;
}
.kpi-sub {
  margin-top: 4px;
  font-size: 11px;
  color: #9ca3af;
}
.gain-text {
  color: #059669;
}
.loss-text {
  color: #dc2626;
}
.tone-gain {
  color: #059669;
}
.tone-loss {
  color: #dc2626;
}
.tone-flat {
  color: #6b7280;
}
.block {
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.block-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: #111827;
}
.legend {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  color: #6b7280;
}
.legend .dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}
.dot-gain {
  background: #059669;
}
.dot-loss {
  background: #dc2626;
}
.legend .muted {
  margin-left: 8px;
}
.chart-grid {
  display: flex;
  align-items: stretch;
  gap: 6px;
  padding: 6px 4px 0;
}
.chart-col {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.col-qty {
  height: 16px;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}
.bar-up,
.bar-down {
  width: 100%;
  height: 96px;
  display: flex;
  justify-content: center;
}
.bar-up {
  align-items: flex-end;
}
.bar-down {
  align-items: flex-start;
}
.bar {
  display: block;
  width: 22px;
  max-width: 55%;
  min-height: 2px;
}
.bar-gain {
  border-radius: 5px 5px 0 0;
  background: linear-gradient(180deg, #34d399, #059669);
}
.bar-loss {
  border-radius: 0 0 5px 5px;
  background: linear-gradient(0deg, #f87171, #dc2626);
}
.zero-line {
  width: 100%;
  height: 1px;
  background: rgba(17, 24, 39, 0.16);
}
.col-month {
  margin-top: 6px;
  font-size: 11px;
  color: #6b7280;
  white-space: nowrap;
}
.col-net {
  margin-left: 2px;
  font-variant-numeric: tabular-nums;
}
.rank-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18px;
}
.rank-block {
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.rank-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.rank-row {
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr) 56px;
  grid-template-areas:
    'no main qty'
    'no meta qty';
  align-items: center;
  gap: 0 10px;
  padding: 7px 8px;
  border-radius: 10px;
  cursor: pointer;
  transition: background 0.15s ease;
}
.rank-row:hover {
  background: rgba(17, 24, 39, 0.035);
}
.rank-row.active {
  background: rgba(37, 99, 235, 0.08);
}
.rank-no {
  grid-area: no;
  width: 22px;
  height: 22px;
  border-radius: 7px;
  background: rgba(17, 24, 39, 0.05);
  color: #6b7280;
  font-size: 11px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}
.rank-no.top3 {
  background: rgba(217, 119, 6, 0.12);
  color: #b45309;
}
.rank-main {
  grid-area: main;
  min-width: 0;
}
.rank-name {
  font-size: 12px;
  font-weight: 600;
  color: #111827;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rank-sub {
  font-size: 11px;
  color: #9ca3af;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rank-qty {
  grid-area: qty;
  text-align: right;
  font-size: 14px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.rank-meta {
  grid-area: meta;
  font-size: 11px;
}
.empty-line {
  padding: 18px 0;
  text-align: center;
}
.reason-block {
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.reason-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 8px;
}
.reason-row {
  display: grid;
  grid-template-columns: 168px minmax(0, 420px) 64px;
  justify-content: start;
  align-items: center;
  gap: 10px;
}
.reason-main {
  min-width: 0;
}
.reason-name {
  font-size: 12px;
  font-weight: 600;
  color: #111827;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.reason-sub {
  font-size: 11px;
}
.reason-bar {
  height: 10px;
  border-radius: 5px;
  background: rgba(17, 24, 39, 0.05);
  overflow: hidden;
}
.reason-bar i {
  display: block;
  height: 100%;
  min-width: 2px;
  border-radius: 5px;
  background: linear-gradient(90deg, #f87171, #dc2626);
  transition: width 0.2s ease;
}
/* 盘盈条走绿色，与月度趋势里的盘盈柱同色系 */
.reason-list.is-gain .reason-row:not(.is-unclassified) .reason-bar i {
  background: linear-gradient(90deg, #34d399, #10b981);
}
.reason-row.is-unclassified .reason-bar i {
  background: #d1d5db;
}
.reason-row.is-unclassified .reason-name {
  color: #6b7280;
  font-weight: 500;
}
.reason-qty {
  text-align: right;
  font-size: 13px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.reason-qty .unit {
  margin-left: 2px;
  font-size: 11px;
  font-weight: 500;
  color: #9ca3af;
}
.history-block {
  padding-bottom: 12px;
}
.history-name {
  margin-left: 6px;
  font-size: 12px;
  font-weight: 600;
  color: #374151;
}
.history-table {
  margin-top: 4px;
}
.limit-line {
  margin-top: 6px;
}
</style>
