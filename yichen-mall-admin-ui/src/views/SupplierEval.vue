<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>供应商交付绩效</h1>
        <p>
          补货单能记到货、对账能算金额，但没有任何一页回答「<strong>这家供应商答应的日子到底交没交上</strong>」。
          这一页按「供应商 × 区间」把<strong>准时率</strong>、<strong>交付周期分位</strong>、
          <strong>拒收率</strong>与<strong>入库金额</strong>摊开：准时看首到货日是否 ≤ 承诺到货日（当天算准时），
          件数与金额与供应商对账同一条 SQL，两页数字必然相等
        </p>
      </div>
      <div class="head-actions">
        <el-radio-group v-model="days" @change="onDaysChange">
          <el-radio-button v-for="option in EVAL_DAY_OPTIONS" :key="option" :value="option">
            {{ daysTextOf(option) }}
          </el-radio-button>
        </el-radio-group>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">准时率</div>
          <div class="kpi-value" :class="{ muted: totals.onTimeRate == null }">
            {{ percentText(totals.onTimeRate) }}
          </div>
          <div class="kpi-sub">{{ coverHintOf(totals) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">交期覆盖率</div>
          <div class="kpi-value" :class="{ muted: totals.coverRate == null }">
            {{ percentText(totals.coverRate) }}
          </div>
          <div class="kpi-sub" :class="{ warn: coverLow }">
            {{ coverLow ? '多数单没约定交期，准时率只代表部分单' : '约定了交期的单占比' }}
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">超期单</div>
          <div class="kpi-value" :class="{ up: totals.lateOrders > 0 }">{{ totals.lateOrders }}</div>
          <div class="kpi-sub">{{ lateHintOf(totals) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">交付周期 P50</div>
          <div class="kpi-value" :class="{ muted: totals.p50Days == null }">
            {{ p50TextOf(totals) }}
          </div>
          <div class="kpi-sub">{{ cycleHintOf(totals) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">到货件数</div>
          <div class="kpi-value">{{ totals.arrivedQty }}</div>
          <div class="kpi-sub">{{ qtyHintOf(totals) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">在途单</div>
          <div class="kpi-value" :class="{ muted: totals.pendingOrders === 0 }">
            {{ totals.pendingOrders }}
          </div>
          <div class="kpi-sub">已下单且无任何到货，不受区间限制</div>
        </div>
      </div>

      <div class="totals-strip">
        <span class="strip-title">全店合计</span>
        <span>
          拒收率 <b>{{ percentText(totals.rejectRate) }}</b>
          <em>（{{ totals.rejectedQty }} / {{ totals.arrivedQty }} 件）</em>
        </span>
        <span>
          退货率 <b>{{ percentText(totals.returnRate) }}</b>
          <em>（已退 {{ totals.returnedQty }} 件，待退 {{ totals.pendingReturnQty }} 件）</em>
        </span>
        <span>
          入库金额
          <b :class="{ muted: totals.receivedAmount == null }">¥{{ amountText(totals.receivedAmount) }}</b>
          <em v-if="totals.missingCostRows > 0">（{{ totals.missingCostRows }} 行缺成本价，未计入）</em>
        </span>
        <span class="strip-range yc-mono">{{ summary?.start }} → {{ summary?.end }}</span>
      </div>

      <section class="block">
        <div class="block-head">
          <span class="block-title">供应商准时率</span>
          <span class="muted">
            未指定供应商恒排最后 → 超期单多 → 拒收率高 → 入库金额大；共
            {{ suppliers.length }} 家（含未指定组）
          </span>
        </div>
        <div v-if="suppliers.length === 0" class="empty muted">
          本区间没有任何到货单，也没有在途单
        </div>
        <div v-else class="eval-table">
          <div class="eval-row eval-head">
            <span>供应商</span>
            <span class="num">到货单</span>
            <span class="num wide">准时率</span>
            <span class="num">超期</span>
            <span class="num">交付周期</span>
            <span class="num">到货件数</span>
            <span class="num">拒收率</span>
            <span class="num">入库金额</span>
            <span class="num">在途</span>
            <span class="num">明细</span>
          </div>
          <div v-for="row in suppliers" :key="supplierKeyOf(row.supplierId)" class="eval-row">
            <span class="name-cell">
              <span class="name-line">
                {{ row.name }}
                <el-tag v-if="row.supplierId === null" size="small" effect="plain" type="info">未指定</el-tag>
                <el-tag v-if="watchReasonOf(row.metrics)" size="small" effect="light" type="warning">
                  关注
                </el-tag>
              </span>
              <span class="sub-line muted">
                <span v-if="row.code" class="yc-mono">{{ row.code }}</span>
                <span v-else>补货单未挂供应商</span>
                <span v-if="watchReasonOf(row.metrics)"> · {{ watchReasonOf(row.metrics) }}</span>
              </span>
            </span>
            <span class="num">
              {{ row.metrics.deliveredOrders }}
              <em class="muted"> / {{ row.metrics.onTimeOrders }} 准时</em>
            </span>
            <span class="num wide">
              <span class="rate-track">
                <i
                  class="rate-bar"
                  :class="{ zero: rateWidth(row.metrics.onTimeRate) === 0 }"
                  :style="{ width: rateWidth(row.metrics.onTimeRate) + '%' }"
                />
              </span>
              <b :class="{ muted: row.metrics.onTimeRate == null }">
                {{ percentText(row.metrics.onTimeRate) }}
              </b>
            </span>
            <span class="num" :class="{ up: row.metrics.lateOrders > 0 }">
              {{ row.metrics.lateOrders || '—' }}
              <em v-if="row.metrics.lateOrders > 0" class="muted">
                均 {{ dayText(row.metrics.avgLateDays) }}
              </em>
            </span>
            <span class="num">
              <b :class="{ muted: row.metrics.p50Days == null }">{{ dayText(row.metrics.p50Days) }}</b>
              <em class="muted"> P90 {{ dayText(row.metrics.p90Days) }}</em>
            </span>
            <span class="num">
              {{ row.metrics.arrivedQty }}
              <em class="muted"> 入库 {{ row.metrics.receivedQty }}</em>
            </span>
            <span class="num" :class="{ up: (row.metrics.rejectRate ?? 0) > 5 }">
              {{ percentText(row.metrics.rejectRate) }}
            </span>
            <span class="num" :class="{ muted: row.metrics.receivedAmount == null }">
              ¥{{ amountText(row.metrics.receivedAmount) }}
              <em v-if="row.metrics.missingCostRows > 0" class="muted">
                缺 {{ row.metrics.missingCostRows }} 行
              </em>
            </span>
            <span class="num" :class="{ muted: row.metrics.pendingOrders === 0 }">
              {{ row.metrics.pendingOrders }}
            </span>
            <span class="num">
              <el-button link type="primary" @click="openDetail(row)">查看</el-button>
            </span>
          </div>
        </div>
      </section>

      <section class="block">
        <div class="block-head">
          <span class="block-title">超期最严重的单</span>
          <div class="block-tools">
            <el-radio-group v-model="limit" size="small" @change="onLimitChange">
              <el-radio-button v-for="option in EVAL_LIMIT_OPTIONS" :key="option" :value="option">
                {{ option }} 条
              </el-radio-button>
            </el-radio-group>
            <span class="muted">按超期天数倒序，跨供应商</span>
          </div>
        </div>
        <div v-if="lateItems.length === 0" class="empty muted">本区间没有超期单</div>
        <div v-else class="late-table">
          <div class="late-row late-head">
            <span>补货单号</span>
            <span>供应商</span>
            <span class="num">承诺到货</span>
            <span class="num">首到货</span>
            <span class="num">超期</span>
          </div>
          <div v-for="item in lateItems" :key="item.replenishNo" class="late-row" :title="lateTipOf(item)">
            <span class="yc-mono">{{ item.replenishNo }}</span>
            <span>{{ item.supplierName }}</span>
            <span class="num">{{ dueText(item.expectedDate) }}</span>
            <span class="num">{{ dateTimeText(item.firstArrivedAt) }}</span>
            <span class="num up"><b>{{ lateDaysText(item.lateDays) }}</b></span>
          </div>
        </div>
      </section>

      <div class="footnote">
        <p>
          <strong>窗口</strong>：结束日 = 今天、起始日 = 今天 − (days − 1)，含首含尾；只认 30 / 90 / 180 三档，
          其它值按近 90 天算。参与统计的是<strong>首到货落进窗口</strong>的补货单（已下单 / 部分到货 / 已到货）。
        </p>
        <p>
          <strong>准时</strong>：首到货日 ≤ 承诺到货日，<strong>当天算准时</strong>；只统计填了交期的单，
          「交期覆盖率」说明有多少单真的约定了日子——覆盖率低时准时率只代表部分单（已到货但没填交期的单不进分母）。
        </p>
        <p>
          <strong>首到货</strong>：取该单<strong>全量</strong>到货记录里最早的那条（不被窗口截断）；分批发货只看首批，
          能开卖即可。交付周期 P50 / P90 用「下单 → 首到货」的天数取 nearest-rank 分位。
        </p>
        <p>
          <strong>件数与金额</strong>：与供应商对账同源（窗口内到货明细行），所以两页件数必然相等；
          拒收率 = 拒收 / 到货，退货率 = 已退 / 拒收（没有拒收时为 <code>—</code>，不是 0%）。
          关注 = 有超期单，或拒收率 &gt; 5% 且到货 ≥ 100 件（小样本不判关注）。
        </p>
      </div>
    </div>

    <SupplierEvalDetailDrawer
      v-model="detailVisible"
      :supplier-id="detailTarget?.supplierId ?? null"
      :supplier-name="detailTarget?.name ?? ''"
      :days="days"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import {
  adminSupplierEvalLate,
  adminSupplierEvalSummary,
  type SupplierEvalLateItem,
  type SupplierEvalMetrics,
  type SupplierEvalRow,
  type SupplierEvalSummary,
} from '../api'
import { formatAmount as amountText } from '../utils/money'
import {
  EVAL_DAY_OPTIONS,
  EVAL_LIMIT_OPTIONS,
  coverHintOf,
  cycleHintOf,
  dateTimeText,
  dayText,
  daysTextOf,
  dueText,
  lateDaysText,
  lateHintOf,
  lateTipOf,
  p50TextOf,
  percentText,
  qtyHintOf,
  rateWidth,
  supplierKeyOf,
  watchReasonOf,
} from '../utils/supplierEval'
import SupplierEvalDetailDrawer from '../components/SupplierEvalDetailDrawer.vue'

const DAYS_KEY = 'yichen_supplier_eval_days'
const LIMIT_KEY = 'yichen_supplier_eval_limit'

const EMPTY_TOTALS: SupplierEvalMetrics = {
  deliveredOrders: 0,
  pendingOrders: 0,
  withDueOrders: 0,
  onTimeOrders: 0,
  onTimeRate: null,
  coverRate: null,
  lateOrders: 0,
  avgLateDays: null,
  maxLateDays: null,
  p50Days: null,
  p90Days: null,
  arrivedQty: 0,
  receivedQty: 0,
  rejectedQty: 0,
  returnedQty: 0,
  pendingReturnQty: 0,
  rejectRate: null,
  receiveRate: null,
  returnRate: null,
  receivedAmount: null,
  missingCostRows: 0,
}

const days = ref(readDays())
const limit = ref(readLimit())
const loading = ref(false)
const summary = ref<SupplierEvalSummary | null>(null)
const lateItems = ref<SupplierEvalLateItem[]>([])
const detailVisible = ref(false)
const detailTarget = ref<SupplierEvalRow | null>(null)

const totals = computed<SupplierEvalMetrics>(() => summary.value?.totals ?? EMPTY_TOTALS)
const suppliers = computed(() => summary.value?.suppliers ?? [])
/** 覆盖率低于一半时，准时率只代表少数单，KPI 副行要显式提醒。 */
const coverLow = computed(() => {
  const rate = totals.value.coverRate
  return rate !== null && rate < 50
})

function readDays(): number {
  const raw = Number(localStorage.getItem(DAYS_KEY))
  return EVAL_DAY_OPTIONS.includes(raw) ? raw : 90
}

function readLimit(): number {
  const raw = Number(localStorage.getItem(LIMIT_KEY))
  return EVAL_LIMIT_OPTIONS.includes(raw) ? raw : 10
}

function onDaysChange() {
  localStorage.setItem(DAYS_KEY, String(days.value))
  void load()
}

function onLimitChange() {
  localStorage.setItem(LIMIT_KEY, String(limit.value))
  void loadLate()
}

function openDetail(row: SupplierEvalRow) {
  detailTarget.value = row
  detailVisible.value = true
}

async function load() {
  loading.value = true
  try {
    const [summaryData, lateData] = await Promise.all([
      adminSupplierEvalSummary({ days: days.value }),
      adminSupplierEvalLate({ days: days.value, limit: limit.value }),
    ])
    summary.value = summaryData
    lateItems.value = lateData.items
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '供应商绩效加载失败')
  } finally {
    loading.value = false
  }
}

async function loadLate() {
  try {
    lateItems.value = (await adminSupplierEvalLate({ days: days.value, limit: limit.value })).items
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '超期排行加载失败')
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
  grid-template-columns: repeat(6, minmax(0, 1fr));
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
.kpi-value.up {
  color: #dc2626;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.5;
}
.kpi-sub.warn {
  color: #d97706;
}
.totals-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 18px;
  margin: 0 20px 18px;
  padding: 12px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
  font-size: 13px;
  color: #334155;
}
.strip-title {
  font-weight: 600;
  color: #0f172a;
}
.totals-strip b {
  color: #0f172a;
}
.totals-strip b.muted {
  color: #94a3b8;
}
.totals-strip em {
  font-style: normal;
  color: #94a3b8;
  font-size: 12px;
}
.strip-range {
  margin-left: auto;
  font-size: 12px;
  color: #94a3b8;
}
.block {
  margin: 0 20px 22px;
}
.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.block-tools {
  display: flex;
  align-items: center;
  gap: 10px;
}
.block-title {
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
}
.empty {
  padding: 26px 0;
  text-align: center;
  font-size: 13px;
}
.muted {
  color: #94a3b8;
}
.eval-row {
  display: grid;
  grid-template-columns: minmax(220px, 1.6fr) 92px 150px 82px 118px 108px 82px 128px 56px 56px;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-bottom: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 13px;
  color: #1f2937;
}
.eval-row:last-child {
  border-bottom: none;
}
.eval-head {
  font-size: 12px;
  color: #64748b;
  background: #f8fafc;
  border-radius: 10px 10px 0 0;
}
.eval-row .num {
  text-align: right;
  white-space: nowrap;
}
.eval-head .num.wide,
.eval-row .num.wide {
  text-align: left;
}
.eval-row .num.up {
  color: #dc2626;
}
.eval-row em {
  font-style: normal;
  font-size: 12px;
}
.name-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.name-line {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  color: #0f172a;
}
.sub-line {
  font-size: 12px;
}
.rate-track {
  display: inline-block;
  width: 78px;
  height: 8px;
  border-radius: 999px;
  background: #eef2f7;
  overflow: hidden;
  vertical-align: middle;
  margin-right: 8px;
}
.rate-bar {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #34d399, #10b981);
}
.rate-bar.zero {
  background: #cbd5e1;
}
.late-table,
.eval-table {
  border-radius: 12px;
  overflow: hidden;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.late-row {
  display: grid;
  grid-template-columns: 200px minmax(160px, 1fr) 120px 160px 80px;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-bottom: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 13px;
  color: #1f2937;
}
.late-row:last-child {
  border-bottom: none;
}
.late-head {
  font-size: 12px;
  color: #64748b;
  background: #f8fafc;
}
.late-row .num {
  text-align: right;
}
.late-row .up b {
  color: #dc2626;
}
.footnote {
  margin: 0 20px 20px;
  padding-top: 12px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
  font-size: 12px;
  color: #64748b;
  line-height: 1.8;
}
.footnote p {
  margin: 0 0 4px;
}
.footnote code {
  padding: 0 4px;
  border-radius: 4px;
  background: #f1f5f9;
  font-family: inherit;
}
</style>
