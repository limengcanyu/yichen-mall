<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>供应商质量分级</h1>
        <p>
          交付绩效只看「答应的日子交没交上」，但<strong>交上来的货干不干净</strong>是另一件事：一直靠
          <strong>让步</strong>收下的供应商，入库率看着 100%，质量其实一直在临界线上。这一页按「供应商 × 区间」
          把到货拆成<strong>合格 / 让步 / 拒收</strong>三段，给出三个率（之和恒 100）、退货处理、A/B/C 评级与环比趋势
        </p>
      </div>
      <div class="head-actions">
        <el-radio-group v-model="days" @change="onDaysChange">
          <el-radio-button v-for="option in QUALITY_DAY_OPTIONS" :key="option" :value="option">
            {{ daysTextOf(option) }}
          </el-radio-button>
        </el-radio-group>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">合计合格率</div>
          <div class="kpi-value" :class="{ muted: totals.qualifiedRate == null }">
            {{ percentText(totals.qualifiedRate) }}
          </div>
          <div class="kpi-sub">{{ totals.qualifiedQty }} / {{ totals.arrivedQty }} 件</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">合计让步率</div>
          <div class="kpi-value" :class="{ warn: (totals.concedeRate ?? 0) > 5 }">
            {{ percentText(totals.concedeRate) }}
          </div>
          <div class="kpi-sub">让步 = 质检判定可用但未达标准，已入库</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">合计拒收率</div>
          <div class="kpi-value" :class="{ up: (totals.rejectRate ?? 0) > 2 }">
            {{ percentText(totals.rejectRate) }}
          </div>
          <div class="kpi-sub">拒收 {{ totals.rejectedQty }} 件，不入库</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">C 档供应商</div>
          <div class="kpi-value" :class="{ up: cGradeCount > 0 }">{{ cGradeCount }} 家</div>
          <div class="kpi-sub">
            共 {{ suppliers.length }} 家（含未指定组）
            <span v-if="sampleShortCount > 0"> · {{ sampleShortCount }} 家样本不足</span>
          </div>
        </div>
      </div>

      <div class="three-part">
        <div class="tp-head">
          <span class="strip-title">全店三分构成</span>
          <span class="muted">按件数，三段之和 = 到货件数</span>
        </div>
        <div v-if="totals.arrivedQty > 0" class="tp-bar">
          <span
            v-for="part in threeParts"
            :key="part.key"
            class="tp-seg"
            :class="part.key"
            :style="{ width: part.width + '%' }"
            :title="`${part.label} ${part.qty} 件（${part.rate}）`"
          />
        </div>
        <div v-else class="tp-bar empty-bar" />
        <div class="tp-legend">
          <span v-for="part in threeParts" :key="part.key" class="tp-item">
            <i class="dot" :class="part.key" />
            {{ part.label }}
            <b>{{ part.qty }} 件</b>
            <em>{{ part.rate }}</em>
          </span>
          <span class="tp-range yc-mono">{{ summary?.start }} → {{ summary?.end }}</span>
        </div>
      </div>

      <section class="block">
        <div class="block-head">
          <span class="block-title">供应商质量排行</span>
          <span class="muted">
            未指定供应商恒排最后 → C 档优先 → 拒收率高的在前 → 到货件数多的在前
          </span>
        </div>
        <div v-if="suppliers.length === 0" class="empty muted">本区间没有任何到货</div>
        <div v-else class="q-table">
          <div class="q-row q-head">
            <span>供应商</span>
            <span>评级</span>
            <span class="num">到货件</span>
            <span class="num">合格率</span>
            <span class="num">让步率</span>
            <span class="num">拒收率</span>
            <span class="num">退货率</span>
            <span class="num">待退</span>
            <span class="num">入库金额</span>
            <span class="num">环比</span>
            <span class="num">明细</span>
          </div>
          <div
            v-for="row in suppliers"
            :key="supplierKeyOf(row.supplierId)"
            class="q-row"
            :class="{ 'row-watch': row.watch }"
          >
            <span class="name-cell">
              <span class="name-line">
                {{ row.name }}
                <el-tag v-if="row.supplierId === null" size="small" effect="plain" type="info">未指定</el-tag>
                <el-tag v-if="row.watch" size="small" effect="light" type="warning">关注</el-tag>
              </span>
              <span class="sub-line muted">
                <span v-if="row.code" class="yc-mono">{{ row.code }}</span>
                <span v-else>补货单未挂供应商</span>
                <span v-if="row.watch && watchReasonOf(row)"> · {{ watchReasonOf(row) }}</span>
              </span>
            </span>
            <span>
              <el-tag size="small" :type="gradeTagTypeOf(row.grade)" :effect="row.grade ? 'light' : 'plain'">
                {{ gradeTextOf(row.grade) }}
              </el-tag>
              <span v-if="row.gradeChange === 2" class="change down" title="比上一窗口降了一档">↓</span>
              <span v-else-if="row.gradeChange === 1" class="change up" title="比上一窗口升了一档">↑</span>
            </span>
            <span class="num">
              {{ row.metrics.arrivedQty }}
              <em class="muted"> 入库 {{ row.metrics.receivedQty }}</em>
            </span>
            <span class="num" :class="{ muted: row.metrics.qualifiedRate == null }">
              {{ percentText(row.metrics.qualifiedRate) }}
            </span>
            <span class="num" :class="{ warn: (row.metrics.concedeRate ?? 0) > 5 }">
              {{ percentText(row.metrics.concedeRate) }}
            </span>
            <span class="num" :class="{ up: (row.metrics.rejectRate ?? 0) > 2 }">
              {{ percentText(row.metrics.rejectRate) }}
            </span>
            <span class="num" :class="{ muted: row.metrics.returnRate == null }">
              {{ percentText(row.metrics.returnRate) }}
            </span>
            <span class="num" :class="{ warn: (row.metrics.pendingReturnQty ?? 0) > 0 }">
              {{ row.metrics.pendingReturnQty || '—' }}
            </span>
            <span class="num" :class="{ muted: row.metrics.receivedAmount == null }">
              ¥{{ amountText(row.metrics.receivedAmount) }}
              <em v-if="row.metrics.missingCostRows > 0" class="muted">
                缺 {{ row.metrics.missingCostRows }} 行
              </em>
            </span>
            <span class="num trend-cell" :class="trendClassOf(row.trend)" :title="compareTipOf(row.metrics, row.prev)">
              {{ trendTextOf(row.trend) }}
              <em v-if="row.prev.rejectRateDelta != null" class="muted">
                {{ signedDelta(row.prev.rejectRateDelta) }}
              </em>
            </span>
            <span class="num">
              <el-button link type="primary" @click="openDetail(row)">查看</el-button>
            </span>
          </div>
        </div>
      </section>

      <section class="block">
        <div class="block-head">
          <span class="block-title">质量最差的到货行</span>
          <div class="block-tools">
            <el-radio-group v-model="limit" size="small" @change="onLimitChange">
              <el-radio-button v-for="option in QUALITY_LIMIT_OPTIONS" :key="option" :value="option">
                {{ option }} 条
              </el-radio-button>
            </el-radio-group>
            <span class="muted">按拒收件数倒序，跨供应商</span>
          </div>
        </div>
        <div v-if="worstItems.length === 0" class="empty muted">本区间没有拒收的到货行</div>
        <div v-else class="worst-table">
          <div class="worst-row worst-head">
            <span>补货单号</span>
            <span>SKU</span>
            <span>供应商</span>
            <span class="num">到货时间</span>
            <span class="num">到货</span>
            <span class="num">拒收</span>
            <span class="num">拒收率</span>
          </div>
          <div v-for="item in worstItems" :key="item.replenishNo + item.skuNo" class="worst-row" :title="worstTipOf(item)">
            <span class="yc-mono">{{ item.replenishNo }}</span>
            <span class="sku-cell">
              <span class="yc-mono">{{ item.skuNo }}</span>
              <span class="muted">{{ item.skuName }}</span>
            </span>
            <span>{{ item.supplierName }}</span>
            <span class="num">{{ dateTimeText(item.arrivedAt) }}</span>
            <span class="num">{{ item.arrivedQty }}</span>
            <span class="num up"><b>{{ item.rejectedQty }}</b></span>
            <span class="num" :class="{ hot: (item.rejectRate ?? 0) >= 20 }">
              {{ percentText(item.rejectRate) }}
            </span>
          </div>
        </div>
      </section>

      <div class="footnote">
        <p>
          <strong>窗口</strong>：结束日 = 今天、起始日 = 今天 − (days − 1)，含首含尾；只认 30 / 90 / 180 三档，
          其它值按近 90 天算。统计主体是<strong>到货明细行</strong>（按到货时间归窗口），
          所以同窗口的件数与「交付绩效」页必然相等。
        </p>
        <p>
          <strong>三分</strong>：到货 = 合格 + 让步 + 拒收（到货即检，结论与到货同一次提交）。
          合格率 / 让步率 / 拒收率分母都是到货件数，三者之和恒 100；让步 = 质检判定可用但未达标准、已入库，
          <strong>已算进库</strong>，所以「入库率」看起来是 100% 时仍要看让步率。
        </p>
        <p>
          <strong>评级</strong>：样本到货 ≥ 100 件才评级，否则显示「样本不足」（不评级，也不用 3 件样本下结论）。
          A = 拒收率 ≤ 2.00% 且退货率 ≤ 20%；C = 拒收率 ≥ 5.00% 或退货率 &gt; 50%；其余为 B。判定顺序 C → A → B。
          退货率 = 已退 / 拒收（没有拒收时为 <code>—</code>）。
        </p>
        <p>
          <strong>环比</strong>：对照紧邻的上一等长窗口，按住「变化 ≥ 0.50 个百分点才算变」，小于带宽算持平；
          上期没有到货时显示「无上期」，不是持平。关注 = C 档，或拒收率环比恶化。
        </p>
        <p>
          <strong>金额</strong>：入库金额 =（合格 + 让步）× 成本价，与「供应商对账」同口径；缺价行不计入金额，
          单列缺价行数。未指定供应商的货最难追责，<strong>这类单建议优先补录供应商</strong>。
        </p>
      </div>
    </div>

    <SupplierQualityDetailDrawer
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
  adminSupplierQualitySummary,
  adminSupplierQualityWorst,
  type SupplierQualityMetrics,
  type SupplierQualityRow,
  type SupplierQualitySummary,
  type SupplierQualityWorstItem,
} from '../api'
import {
  QUALITY_DAY_OPTIONS,
  QUALITY_LIMIT_OPTIONS,
  amountText,
  cGradeCountOf,
  compareTipOf,
  dateTimeText,
  daysTextOf,
  gradeTagTypeOf,
  gradeTextOf,
  percentText,
  supplierKeyOf,
  threePartOf,
  trendClassOf,
  trendTextOf,
  watchReasonOf,
  worstTipOf,
} from '../utils/supplierQuality'
import SupplierQualityDetailDrawer from '../components/SupplierQualityDetailDrawer.vue'

const DAYS_KEY = 'yichen_supplier_quality_days'
const LIMIT_KEY = 'yichen_supplier_quality_limit'

const EMPTY_TOTALS: SupplierQualityMetrics = {
  arrivedQty: 0,
  qualifiedQty: 0,
  concededQty: 0,
  rejectedQty: 0,
  receivedQty: 0,
  returnedQty: 0,
  pendingReturnQty: 0,
  qualifiedRate: null,
  concedeRate: null,
  rejectRate: null,
  receiveRate: null,
  returnRate: null,
  pendingReturnRate: null,
  receivedAmount: null,
  missingCostRows: 0,
}

const days = ref(readDays())
const limit = ref(readLimit())
const loading = ref(false)
const summary = ref<SupplierQualitySummary | null>(null)
const worstItems = ref<SupplierQualityWorstItem[]>([])
const detailVisible = ref(false)
const detailTarget = ref<SupplierQualityRow | null>(null)

const totals = computed<SupplierQualityMetrics>(() => summary.value?.totals ?? EMPTY_TOTALS)
const suppliers = computed(() => summary.value?.suppliers ?? [])
const threeParts = computed(() => threePartOf(totals.value))
const cGradeCount = computed(() => cGradeCountOf(suppliers.value))
const sampleShortCount = computed(() => suppliers.value.filter(row => !row.grade).length)

function readDays(): number {
  const raw = Number(localStorage.getItem(DAYS_KEY))
  return QUALITY_DAY_OPTIONS.includes(raw) ? raw : 90
}

function readLimit(): number {
  const raw = Number(localStorage.getItem(LIMIT_KEY))
  return QUALITY_LIMIT_OPTIONS.includes(raw) ? raw : 10
}

/** 环比的百分点差值：带正负号，两位小数。 */
function signedDelta(delta: number | null | undefined): string {
  if (delta === null || delta === undefined) {
    return ''
  }
  return `${delta > 0 ? '+' : ''}${delta.toFixed(2)} pp`
}

function onDaysChange() {
  localStorage.setItem(DAYS_KEY, String(days.value))
  void load()
}

function onLimitChange() {
  localStorage.setItem(LIMIT_KEY, String(limit.value))
  void loadWorst()
}

function openDetail(row: SupplierQualityRow) {
  detailTarget.value = row
  detailVisible.value = true
}

async function load() {
  loading.value = true
  try {
    const [summaryData, worstData] = await Promise.all([
      adminSupplierQualitySummary({ days: days.value }),
      adminSupplierQualityWorst({ days: days.value, limit: limit.value }),
    ])
    summary.value = summaryData
    worstItems.value = worstData.items
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '供应商质量加载失败')
  } finally {
    loading.value = false
  }
}

async function loadWorst() {
  try {
    worstItems.value = (await adminSupplierQualityWorst({ days: days.value, limit: limit.value })).items
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '质量最差排行加载失败')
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
.kpi-value.up {
  color: #dc2626;
}
.kpi-value.warn {
  color: #d97706;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.5;
}
.three-part {
  margin: 0 20px 18px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
}
.tp-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  font-size: 13px;
}
.strip-title {
  font-weight: 600;
  color: #0f172a;
  font-size: 13px;
}
.tp-bar {
  display: flex;
  height: 14px;
  border-radius: 999px;
  overflow: hidden;
  background: #eef2f7;
}
.tp-bar.empty-bar {
  background: #eef2f7;
}
.tp-seg {
  display: block;
  height: 100%;
}
.tp-seg.qualified {
  background: linear-gradient(90deg, #34d399, #10b981);
}
.tp-seg.conceded {
  background: linear-gradient(90deg, #fbbf24, #f59e0b);
}
.tp-seg.rejected {
  background: linear-gradient(90deg, #f87171, #dc2626);
}
.tp-legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 18px;
  margin-top: 10px;
  font-size: 13px;
  color: #334155;
}
.tp-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.tp-item b {
  color: #0f172a;
}
.tp-item em {
  font-style: normal;
  font-size: 12px;
  color: #94a3b8;
}
.tp-item .dot {
  width: 9px;
  height: 9px;
  border-radius: 999px;
  display: inline-block;
}
.tp-item .dot.qualified {
  background: #10b981;
}
.tp-item .dot.conceded {
  background: #f59e0b;
}
.tp-item .dot.rejected {
  background: #dc2626;
}
.tp-range {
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
.q-table,
.worst-table {
  border-radius: 12px;
  overflow: hidden;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.q-row {
  display: grid;
  grid-template-columns:
    minmax(200px, 1.5fr) 104px 110px 84px 84px 84px 84px 64px 128px 108px 56px;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-bottom: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 13px;
  color: #1f2937;
}
.q-row:last-child {
  border-bottom: none;
}
.q-head {
  font-size: 12px;
  color: #64748b;
  background: #f8fafc;
}
.q-row.row-watch {
  background: #fffdf5;
}
.q-row .num {
  text-align: right;
  white-space: nowrap;
}
.q-row .num.up {
  color: #dc2626;
  font-weight: 600;
}
.q-row .num.warn {
  color: #d97706;
}
.q-row .num.muted {
  color: #94a3b8;
}
.q-row em {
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
.change {
  margin-left: 4px;
  font-size: 12px;
}
.change.down {
  color: #dc2626;
}
.change.up {
  color: #059669;
}
.trend-cell.improved {
  color: #059669;
}
.trend-cell.worse {
  color: #dc2626;
  font-weight: 600;
}
.trend-cell.muted {
  color: #94a3b8;
}
.worst-row {
  display: grid;
  grid-template-columns: 190px minmax(180px, 1.4fr) minmax(140px, 1fr) 128px 62px 62px 84px;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-bottom: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 13px;
  color: #1f2937;
}
.worst-row:last-child {
  border-bottom: none;
}
.worst-head {
  font-size: 12px;
  color: #64748b;
  background: #f8fafc;
}
.worst-row .num {
  text-align: right;
  white-space: nowrap;
}
.worst-row .up b {
  color: #dc2626;
}
.worst-row .num.hot {
  color: #dc2626;
  font-weight: 600;
}
.sku-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  font-size: 12px;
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
