<template>
  <el-drawer
    :model-value="modelValue"
    :size="1180"
    title="GR/IR 差额溯源"
    @update:model-value="emit('update:modelValue', $event)"
    @open="open"
  >
    <div v-loading="loading" class="drawer-body">
      <div class="head">
        <div class="head-main">
          <span class="window">{{ rangeTextOf(summary?.from, summary?.to) }}</span>
          <span class="muted">
            按到货时间 · 共 {{ summary?.receiptCount ?? 0 }} 张到货单 · 明细 {{ total }} 行
          </span>
        </div>
        <div class="head-actions">
          <el-select
            v-model="supplierFilter"
            class="supplier-select"
            size="small"
            placeholder="全部供应商"
            clearable
            filterable
          >
            <el-option label="未指定供应商" :value="GR_IR_UNSPECIFIED_ID" />
            <el-option v-for="item in supplierOptions" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
          <el-date-picker
            v-model="range"
            size="small"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="到货起"
            end-placeholder="到货止"
            class="range-picker"
          />
          <el-input
            v-model="keyword"
            size="small"
            class="keyword-input"
            placeholder="到货单号 / 供应商"
            clearable
            @keyup.enter="reload"
          />
          <el-select v-model="statusFilter" size="small" class="status-select">
            <el-option v-for="opt in GR_IR_STATUS_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
          </el-select>
          <el-button size="small" :icon="Search" @click="reload">查询</el-button>
          <el-button size="small" :loading="exporting" @click="doExport">导出</el-button>
        </div>
      </div>

      <template v-if="summary">
        <div class="amounts">
          <div class="amount-card">
            <div class="amount-label">应付</div>
            <div class="amount-value">{{ moneyText(summary.payableAmount) }}</div>
            <div class="amount-sub muted">{{ summary.receiptCount }} 张到货单</div>
          </div>
          <div class="amount-card pay-card">
            <div class="amount-label">已被票覆盖</div>
            <div class="amount-value">{{ moneyText(summary.coveredAmount) }}</div>
            <div class="amount-sub muted">= 应付台账的「已开票」</div>
          </div>
          <div class="amount-card">
            <div class="amount-label">未开票</div>
            <div class="amount-value" :class="{ warn: (summary.openAmount ?? 0) > 0 }">
              {{ moneyText(summary.openAmount) }}
            </div>
            <div class="amount-sub muted">
              {{ summary.openCount }} 单全未开 · {{ summary.partialCount }} 单开一部分
            </div>
          </div>
          <div class="amount-card">
            <div class="amount-label">超开票</div>
            <div class="amount-value" :class="{ bad: (summary.overAmount ?? 0) > 0 }">
              {{ moneyText(summary.overAmount) }}
            </div>
            <div class="amount-sub muted">
              {{ summary.overCount }} 单票额大于应付（净开票不截断才会露出来）
            </div>
          </div>
          <div class="amount-card">
            <div class="amount-label">金额待补</div>
            <div class="amount-value" :class="{ bad: summary.pendingCostCount > 0 }">
              {{ summary.pendingCostCount }} 单
            </div>
            <div class="amount-sub muted">到货行缺成本价，金额不进任何合计</div>
          </div>
        </div>

        <div class="aging">
          <div class="block-title">
            未开票余额账龄
            <span class="muted small">
              按「今天 − 到货日」分桶 · 四档之和 = 未开票 {{ moneyText(summary.openAmount) }} · 超 30 天
              {{ moneyText(summary.aging.over30) }}
            </span>
          </div>
          <div v-if="agingTotal > 0" class="aging-bar">
            <span
              v-for="seg in agingSegments"
              :key="seg.key"
              class="aging-seg"
              :class="`tone-${seg.tone}`"
              :style="{ width: seg.percent + '%' }"
              :title="`${seg.label} ${seg.text}（${seg.percent}%）`"
            />
          </div>
          <div class="aging-legend">
            <span v-for="seg in agingSegments" :key="seg.key" class="legend-item">
              <i class="dot" :class="`tone-${seg.tone}`" />
              {{ seg.label }} <b>{{ seg.text }}</b>
              <span class="muted small">{{ seg.percent }}%</span>
            </span>
          </div>
        </div>

        <div class="block">
          <div class="block-title">按供应商 <span class="muted small">按未开票金额降序，未指定供应商恒排最后</span></div>
          <el-table :data="summary.suppliers" size="small" max-height="220" class="supplier-table">
            <el-table-column label="供应商" min-width="150">
              <template #default="{ row }">
                <span>{{ row.name }}</span>
                <span v-if="row.pendingCostCount > 0" class="muted small"> · {{ row.pendingCostCount }} 单待补</span>
              </template>
            </el-table-column>
            <el-table-column label="应付" width="118" align="right">
              <template #default="{ row }">{{ moneyText(row.payableAmount) }}</template>
            </el-table-column>
            <el-table-column label="未开票" width="118" align="right">
              <template #default="{ row }">
                <span :class="{ warn: (row.openAmount ?? 0) > 0 }">{{ moneyText(row.openAmount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="超开票" width="106" align="right">
              <template #default="{ row }">
                <span :class="{ bad: (row.overAmount ?? 0) > 0 }">{{ moneyText(row.overAmount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="到货单" width="80" align="right">
              <template #default="{ row }">{{ row.receiptCount }}</template>
            </el-table-column>
            <el-table-column label="超 30 天未开" width="118" align="right">
              <template #default="{ row }">{{ moneyText(row.over30Amount) }}</template>
            </el-table-column>
          </el-table>
        </div>

        <div class="block">
          <div class="block-title">
            逐到货单
            <span class="muted small">
              按到货时间升序 · 状态后为账龄天数（悬停看档位） · 缺价单金额为「—」
              <template v-if="truncated"> · 只显示前 {{ rows.length }} 行（共 {{ total }} 行）</template>
            </span>
          </div>
          <el-table v-if="rows.length > 0" :data="rows" size="small" max-height="380" class="row-table">
            <el-table-column label="到货单号" width="148">
              <template #default="{ row }"><span class="yc-mono">{{ row.receiptNo }}</span></template>
            </el-table-column>
            <el-table-column label="到货日" width="104">
              <template #default="{ row }">{{ dateText(row.arrivedAt) }}</template>
            </el-table-column>
            <el-table-column label="供应商" min-width="132">
              <template #default="{ row }">{{ supplierTextOf(row) }}</template>
            </el-table-column>
            <el-table-column label="应付" width="106" align="right">
              <template #default="{ row }">{{ moneyText(row.payableAmount) }}</template>
            </el-table-column>
            <el-table-column label="净开票" width="106" align="right">
              <template #default="{ row }">{{ moneyText(row.invoicedAmount) }}</template>
            </el-table-column>
            <el-table-column label="未开票" width="106" align="right">
              <template #default="{ row }">
                <span :class="{ warn: (row.openAmount ?? 0) > 0 }">{{ moneyText(row.openAmount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="超开" width="96" align="right">
              <template #default="{ row }">
                <span :class="{ bad: (row.overAmount ?? 0) > 0 }">{{ moneyText(row.overAmount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="票数" width="62" align="right">
              <template #default="{ row }">{{ row.invoiceCount }}</template>
            </el-table-column>
            <el-table-column label="已红冲" width="100" align="right">
              <template #default="{ row }">{{ moneyText(row.redAmount) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="150">
              <template #default="{ row }">
                <el-tag size="small" effect="light" :type="statusTagTypeOf(row.status)">
                  {{ statusLabelOf(row.status) }}
                </el-tag>
                <span
                  v-if="row.status !== GR_IR_PENDING_COST"
                  class="muted small age"
                  :title="ageBucketLabelOf(row.ageDays)"
                  >{{ row.ageDays }} 天</span
                >
              </template>
            </el-table-column>
          </el-table>
          <div v-else class="empty">当前筛选下没有到货单</div>
        </div>

        <div class="footnote">
          <p>
            对账式：应付 {{ moneyText(summary.payableAmount) }} = 已覆盖
            {{ moneyText(summary.coveredAmount) }} + 未开票 {{ moneyText(summary.openAmount) }}；净开票
            {{ moneyText(summary.invoicedAmount) }} = 已覆盖 {{ moneyText(summary.coveredAmount) }} + 超开票
            {{ moneyText(summary.overAmount) }}。
          </p>
          <p>
            净开票一律按「票面 − 已红冲」（M82 口径、不截断到应付），所以票开多了会以「超开票」单列，不会被
            静默压回应付。金额待补的单（{{ summary.pendingCostCount }} 单）先维护 SKU 成本价才进合计。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty">暂无数据</div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import {
  adminGrIrTrace,
  adminGrIrTraceRows,
  adminSuppliers,
  exportGrIrTraceCsv,
  type GrIrTraceRow,
  type GrIrTraceSummary,
  type SupplierRow,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import { dateText } from '../utils/payable'
import {
  GR_IR_PENDING_COST,
  GR_IR_STATUS_OPTIONS,
  GR_IR_UNSPECIFIED_ID,
  ageBucketLabelOf,
  agingSegmentsOf,
  moneyText,
  rangeTextOf,
  statusLabelOf,
  statusTagTypeOf,
  sumAgingOf,
  supplierTextOf,
} from '../utils/grIrTrace'

const props = defineProps<{ modelValue: boolean }>()

const emit = defineEmits<{ 'update:modelValue': [boolean] }>()

const summary = ref<GrIrTraceSummary | null>(null)
const rows = ref<GrIrTraceRow[]>([])
const total = ref(0)
const truncated = ref(false)
const loading = ref(false)
const exporting = ref(false)

const supplierOptions = ref<SupplierRow[]>([])
const supplierFilter = ref<number | null>(null)
const range = ref<[string, string] | null>(null)
const keyword = ref('')
const statusFilter = ref(-1)

const agingTotal = computed(() => sumAgingOf(summary.value?.aging))
const agingSegments = computed(() => agingSegmentsOf(summary.value?.aging))

function queryOf() {
  return {
    supplierId: supplierFilter.value === null ? undefined : supplierFilter.value,
    from: range.value?.[0] || undefined,
    to: range.value?.[1] || undefined,
    keyword: keyword.value.trim() || undefined,
  }
}

async function load() {
  loading.value = true
  try {
    const query = queryOf()
    const [sum, page] = await Promise.all([
      adminGrIrTrace(query),
      adminGrIrTraceRows({ ...query, status: statusFilter.value === -1 ? undefined : statusFilter.value }),
    ])
    summary.value = sum
    rows.value = page.rows
    total.value = page.total
    truncated.value = page.truncated
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : 'GR/IR 差额溯源加载失败')
    summary.value = null
    rows.value = []
  } finally {
    loading.value = false
  }
}

/** 只刷新明细（改状态筛选不必再拉汇总）。 */
async function loadRows() {
  loading.value = true
  try {
    const page = await adminGrIrTraceRows({
      ...queryOf(),
      status: statusFilter.value === -1 ? undefined : statusFilter.value,
    })
    rows.value = page.rows
    total.value = page.total
    truncated.value = page.truncated
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '明细加载失败')
  } finally {
    loading.value = false
  }
}

function reload() {
  load()
}

watch(statusFilter, () => {
  loadRows()
})

async function doExport() {
  exporting.value = true
  try {
    const file = await exportGrIrTraceCsv({
      ...queryOf(),
      status: statusFilter.value === -1 ? undefined : statusFilter.value,
    })
    saveBlob(file.blob, file.fileName || 'gr-ir-trace.csv')
    ElMessage.success('已导出')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  } finally {
    exporting.value = false
  }
}

async function loadSuppliers() {
  try {
    const page = await adminSuppliers({ pageNo: 1, pageSize: 100 })
    supplierOptions.value = page.records
  } catch {
    supplierOptions.value = []
  }
}

function open() {
  loadSuppliers()
  load()
}

onMounted(() => {
  if (props.modelValue) {
    open()
  }
})
</script>

<style scoped>
.drawer-body {
  padding: 0 20px 12px;
  min-height: 200px;
}
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.head-main {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.window {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.supplier-select {
  width: 168px;
}
.range-picker {
  width: 232px;
}
.keyword-input {
  width: 160px;
}
.status-select {
  width: 118px;
}
.amounts {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}
.amount-card {
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
}
.pay-card {
  background: #f8fafc;
}
.amount-label {
  font-size: 12px;
  color: #94a3b8;
}
.amount-value {
  margin-top: 2px;
  font-size: 18px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.amount-value.warn {
  color: #b45309;
}
.amount-value.bad {
  color: #b91c1c;
}
.amount-sub {
  margin-top: 2px;
  font-size: 11px;
}
.aging {
  margin-top: 14px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  margin-bottom: 8px;
}
.aging-bar {
  display: flex;
  height: 12px;
  border-radius: 6px;
  overflow: hidden;
  background: #f1f5f9;
}
.aging-seg {
  height: 100%;
}
.aging-legend {
  margin-top: 8px;
  display: flex;
  gap: 18px;
  flex-wrap: wrap;
  font-size: 12px;
  color: #64748b;
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-variant-numeric: tabular-nums;
}
.legend-item b {
  color: #0f172a;
  font-weight: 600;
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}
.tone-fresh {
  background: #22c55e;
}
.tone-warm {
  background: #f59e0b;
}
.tone-hot {
  background: #f97316;
}
.tone-stale {
  background: #b91c1c;
}
.block {
  margin-top: 14px;
}
.warn {
  color: #b45309;
}
.bad {
  color: #b91c1c;
}
.muted {
  color: #94a3b8;
}
.small {
  font-size: 11px;
  font-weight: 400;
}
.age {
  margin-left: 6px;
  font-variant-numeric: tabular-nums;
}
.empty {
  padding: 40px 0;
  text-align: center;
  color: #94a3b8;
}
.footnote {
  margin-top: 14px;
  font-size: 12px;
  line-height: 1.8;
  color: #64748b;
}
.footnote p {
  margin: 4px 0;
}
</style>
