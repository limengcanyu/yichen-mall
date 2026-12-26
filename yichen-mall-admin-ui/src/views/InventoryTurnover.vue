<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>库存周转</h1>
        <p>
          从<strong>存量</strong>看仓库：每个在售规格的<strong>库存 × 成本价</strong
          >占着多少钱、最近卖掉多少、按这个速度要多久才卖完。周转慢的货不是账错了，是<strong
            >钱压在货上</strong
          >——盘点管账实相符，这一页管货快不快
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

    <div class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">库存金额</div>
          <div class="kpi-value" :class="{ muted: summary.stockAmount === null }">
            {{ amountOrDash(summary.stockAmount) }}
          </div>
          <div class="kpi-sub">可用库存 × 成本价（锁定件不计价）</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">库存件数</div>
          <div class="kpi-value">{{ formatQty(summary.stockQty) }}<small class="unit">件</small></div>
          <div class="kpi-sub">锁定 {{ formatQty(summary.lockedQty) }} 件 · {{ summary.skuCount }} 个在售规格</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">慢销 SKU</div>
          <div class="kpi-value" :class="{ warn: summary.slowCount > 0 }">
            {{ summary.slowCount }}<small class="unit">个</small>
          </div>
          <div class="kpi-sub">周转超过 60 天，还没到呆滞</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">零动销 SKU</div>
          <div class="kpi-value" :class="{ warn: summary.zeroCount > 0 }">
            {{ summary.zeroCount }}<small class="unit">个</small>
          </div>
          <div class="kpi-sub">有库存但 {{ summary.days }} 天一件没卖</div>
        </div>
      </div>

      <div v-if="costHint" class="cost-hint">
        <el-icon><Warning /></el-icon>
        <span>{{ costHint }}</span>
      </div>

      <div class="dist-block">
        <div class="dist-head">
          <span class="dist-title">状态分布 · {{ summary.label || daysLabel(days) }}</span>
          <span class="dist-sub">
            整体周转 {{ turnoverText(summary.turnoverDays) }} · 期间销量 {{ formatQty(summary.soldQty) }} 件
          </span>
        </div>
        <div class="dist-bar">
          <div
            v-for="bucket in legend"
            :key="bucket.state"
            class="dist-seg"
            :class="`tone-${stateTone(bucket.state)}`"
            :style="{ width: `${statePercent(bucket.skuCount, summary.skuCount)}%` }"
            :title="`${bucket.label} ${bucket.skuCount} 个`"
          />
        </div>
        <div class="dist-legend">
          <span v-for="bucket in legend" :key="bucket.state" class="legend-item">
            <i class="dot" :class="`tone-${stateTone(bucket.state)}`" />
            {{ bucket.label }} {{ bucket.skuCount }}
            <em class="muted">{{ amountOrDash(bucket.stockAmount) }}</em>
          </span>
        </div>
      </div>

      <div class="filter-head">
        <el-radio-group v-model="state" @change="loadRanking">
          <el-radio-button value="slow">慢销</el-radio-button>
          <el-radio-button value="dead">呆滞</el-radio-button>
          <el-radio-button value="zero">零动销</el-radio-button>
          <el-radio-button value="all">全部</el-radio-button>
        </el-radio-group>
        <span class="filter-hint">按库存金额降序（缺价行排最后），最多 20 条</span>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="skuId"
          empty-text="这个状态下没有规格：换 30 / 90 / 180 天或切到「全部」看看"
        >
          <el-table-column label="规格编码" width="180">
            <template #default="{ row }">
              <span class="yc-mono strong">{{ row.skuNo }}</span>
              <div class="sub-line muted">{{ row.skuName }}</div>
            </template>
          </el-table-column>
          <el-table-column label="商品" min-width="170">
            <template #default="{ row }">
              <div>{{ row.spuName || '商品已删除' }}</div>
              <div class="sub-line muted">SKU #{{ row.skuId }}</div>
            </template>
          </el-table-column>
          <el-table-column label="可用 / 锁定" width="120" align="right">
            <template #default="{ row }">
              <span class="yc-mono">{{ stockPairText(row.stock, row.lockedStock) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="成本价 / 库存金额" width="170" align="right">
            <template #default="{ row }">
              <div class="yc-mono">{{ amountOrDash(row.costPrice) }}</div>
              <div class="sub-line" :class="row.stockAmount === null ? 'muted' : 'strong'">
                {{ amountOrDash(row.stockAmount) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="期间销量 / 日均" width="140" align="right">
            <template #default="{ row }">
              <div class="yc-mono">{{ formatQty(row.soldQty) }}<small class="unit">件</small></div>
              <div class="sub-line muted">日均 {{ dailyAvgText(row.dailyAvg) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="周转天数" width="110" align="right">
            <template #default="{ row }">
              <span class="yc-mono">{{ turnoverText(row.turnoverDays) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="96">
            <template #default="{ row }">
              <el-tag size="small" effect="plain" :type="stateTagType(row.state)">
                {{ stateTextOf(row.state, row.stateLabel) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="96" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openHistory(row as TurnoverSkuRow)">
                月销
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <p class="page-tip">
        只统计<strong>在售</strong>规格：下架的货还在仓里，但不参与周转（混进来会把「呆滞」算成业务问题）。
        销量口径与商品销量一致——<strong>退款不回退</strong>，所以这里的件数不能和看板 GMV 互相校验。
      </p>
    </div>

    <InventoryTurnoverSkuDrawer v-model="historyVisible" :sku-id="activeSkuId" :days="days" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Refresh, Warning } from '@element-plus/icons-vue'
import {
  adminInventoryTurnoverSkus,
  adminInventoryTurnoverSummary,
  type InventoryTurnoverSummary,
  type TurnoverSkuRow,
} from '../api'
import { formatQty } from '../utils/supplierReconcile'
import {
  amountOrDash,
  dailyAvgText,
  daysLabel,
  legendOf,
  missingCostHint,
  statePercent,
  stateTagType,
  stateTextOf,
  stateTone,
  stockPairText,
  turnoverText,
} from '../utils/inventoryTurnover'
import InventoryTurnoverSkuDrawer from '../components/InventoryTurnoverSkuDrawer.vue'

const DAYS_KEY = 'yichen_turnover_days'

const rows = ref<TurnoverSkuRow[]>([])
const loading = ref(false)
const days = ref(readDays())
const state = ref('slow')
const historyVisible = ref(false)
const activeSkuId = ref<number | null>(null)

const summary = ref<InventoryTurnoverSummary>({
  days: 90,
  label: '近 90 天',
  from: '',
  to: '',
  skuCount: 0,
  stockQty: 0,
  lockedQty: 0,
  stockAmount: null,
  missingCostCount: 0,
  soldQty: 0,
  turnoverDays: null,
  slowCount: 0,
  deadCount: 0,
  zeroCount: 0,
  states: [],
})

const legend = computed(() => legendOf(summary.value.states))
const costHint = computed(() => missingCostHint(summary.value.missingCostCount))

function readDays(): number {
  const saved = Number(localStorage.getItem(DAYS_KEY))
  return [30, 90, 180].includes(saved) ? saved : 90
}

async function loadSummary() {
  try {
    summary.value = await adminInventoryTurnoverSummary(days.value)
  } catch {
    // KPI 失败不打断列表
  }
}

async function loadRanking() {
  loading.value = true
  try {
    const data = await adminInventoryTurnoverSkus({
      days: days.value,
      state: state.value,
      limit: 20,
    })
    rows.value = Array.isArray(data.items) ? data.items : []
  } finally {
    loading.value = false
  }
}

async function load() {
  await Promise.all([loadSummary(), loadRanking()])
}

function onDaysChange() {
  localStorage.setItem(DAYS_KEY, String(days.value))
  load()
}

function openHistory(row: TurnoverSkuRow) {
  activeSkuId.value = row.skuId
  historyVisible.value = true
}

onMounted(load)
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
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
  color: var(--yc-muted);
  font-weight: 600;
}
.kpi-value {
  margin-top: 8px;
  font-size: 24px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.kpi-value.warn {
  color: #b45309;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 12px;
  color: var(--yc-muted);
}
.unit {
  font-size: 12px;
  font-weight: 500;
  color: var(--yc-muted);
  margin-left: 3px;
}
.cost-hint {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 20px 12px;
  padding: 10px 14px;
  border-radius: 12px;
  font-size: 12px;
  color: #92400e;
  background: #fffbeb;
  border: 1px solid #fde68a;
}
.dist-block {
  margin: 0 20px 16px;
  padding: 14px 16px;
  border-radius: 14px;
  border: 1px solid rgba(17, 24, 39, 0.06);
  background: #fbfcfe;
}
.dist-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.dist-title {
  font-size: 13px;
  font-weight: 700;
}
.dist-sub {
  font-size: 12px;
  color: var(--yc-muted);
}
.dist-bar {
  display: flex;
  height: 12px;
  border-radius: 999px;
  overflow: hidden;
  background: #eef2f7;
}
.dist-seg {
  height: 100%;
}
.dist-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  margin-top: 10px;
  font-size: 12px;
  color: var(--yc-muted);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.legend-item em {
  font-style: normal;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  display: inline-block;
}
.tone-normal {
  background: #10b981;
}
.tone-slow {
  background: #f59e0b;
}
.tone-dead {
  background: #ef4444;
}
.tone-zero {
  background: #b91c1c;
}
.tone-empty {
  background: #cbd5e1;
}
.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 0 20px 12px;
}
.filter-hint {
  font-size: 12px;
  color: var(--yc-muted);
}
.table-body {
  padding: 0 20px 8px;
}
.page-tip {
  margin: 0;
  padding: 0 20px 18px;
  font-size: 12px;
  line-height: 1.8;
  color: var(--yc-muted);
}
.muted {
  color: var(--yc-muted);
}
</style>
