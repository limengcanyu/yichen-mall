<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>供应商对账</h1>
        <p>
          按<strong>到货时间</strong>把五个数字对齐给供应商：<strong
            >到货 / 入库 / 拒收 / 已退 / 待退</strong
          >。另附<strong>入库金额</strong>（合格 + 让步 × 生成时快照成本价）。纯读汇总，不建单、不改库存；
          月结时一键导出 CSV，一家供应商一行
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" :loading="exporting" @click="exportCsv">导出月结 CSV</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head filter-head">
        <el-radio-group v-model="preset" @change="onPresetChange">
          <el-radio-button value="this">本月</el-radio-button>
          <el-radio-button value="last">上月</el-radio-button>
          <el-radio-button value="custom">自定义</el-radio-button>
        </el-radio-group>
        <div class="head-right">
          <el-date-picker
            v-if="preset === 'custom'"
            v-model="range"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="到货起"
            end-placeholder="到货止"
            :clearable="false"
            class="range-picker"
            @change="onSearch"
          />
          <el-select
            v-model="query.supplierId"
            placeholder="全部供应商"
            clearable
            class="sup-select"
            @change="onSearch"
          >
            <el-option label="未指定供应商" :value="0" />
            <el-option
              v-for="sup in suppliers"
              :key="sup.id"
              :label="sup.status === 1 ? sup.name : `${sup.name}（已停用）`"
              :value="sup.id"
            />
          </el-select>
          <el-input
            v-model="query.keyword"
            placeholder="供应商名称"
            clearable
            maxlength="32"
            :prefix-icon="Search"
            class="kw-input"
            @keyup.enter="onSearch"
          />
          <el-button type="primary" :icon="Search" :loading="loading" @click="onSearch"
            >查询</el-button
          >
          <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
        </div>
      </div>

      <div class="range-line">
        统计区间 <span class="yc-mono">{{ from }} ~ {{ to }}</span>
        <span class="muted"
          >· 共 {{ dayCount }} 天 · 时间锚点是到货时间，退货确认时间不参与归集</span
        >
      </div>

      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">到货件数</div>
          <div class="kpi-value">
            {{ formatQty(totals.arrivedQty) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">{{ formatQty(totals.receiptCount) }} 个到货批次</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">入库件数</div>
          <div class="kpi-value">
            {{ formatQty(totals.receivedQty) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">合格 + 让步接收，已进库存</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">拒收件数</div>
          <div class="kpi-value" :class="{ warn: totals.rejectedQty > 0 }">
            {{ formatQty(totals.rejectedQty) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">
            拒收率 {{ rejectRateText(totals.rejectedQty, totals.arrivedQty) }}
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">已退 / 已占</div>
          <div class="kpi-value">
            {{ formatQty(totals.returnedQty) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">含已开退货单但还没确认的件</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">待退余额</div>
          <div class="kpi-value" :class="{ warn: totals.pendingReturnQty > 0 }">
            {{ formatQty(totals.pendingReturnQty) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">拒收 − 已退，查询时刻的实时余额</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">入库金额</div>
          <div class="kpi-value" :class="{ muted: totals.receivedAmount == null }">
            <small class="unit">¥</small>{{ formatMoney(totals.receivedAmount) }}
          </div>
          <div class="kpi-sub">
            <template v-if="Number(totals.missingCostCount ?? 0) > 0">
              {{ totals.missingCostCount }} 行未维护成本价，合计算不全
            </template>
            <template v-else>合格 + 让步 × 快照价，应结金额参考</template>
          </div>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          :row-key="
            (row: SupplierReconcileRow) =>
              row.supplierId === null ? 'unspecified' : String(row.supplierId)
          "
          show-summary
          :summary-method="summaryMethod"
          empty-text="这个区间没有到货记录：换个时间窗，或先到「补货建议」登记采购到货"
        >
          <el-table-column label="供应商" min-width="200">
            <template #default="{ row }">
              <div class="sup-name">{{ row.supplierName }}</div>
              <div class="sub-line muted">
                {{ row.supplierId === null ? '补货单未指定供应商' : `#${row.supplierId}` }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="到货" width="92" align="right">
            <template #default="{ row }">{{ formatQty(row.arrivedQty) }}</template>
          </el-table-column>
          <el-table-column label="入库" width="92" align="right">
            <template #default="{ row }">{{ formatQty(row.receivedQty) }}</template>
          </el-table-column>
          <el-table-column label="拒收" width="92" align="right">
            <template #default="{ row }">
              <span :class="{ bad: row.rejectedQty > 0 }">{{ formatQty(row.rejectedQty) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="已退/已占" width="110" align="right">
            <template #default="{ row }">{{ formatQty(row.returnedQty) }}</template>
          </el-table-column>
          <el-table-column label="待退" width="92" align="right">
            <template #default="{ row }">
              <span :class="{ pending: row.pendingReturnQty > 0 }">
                {{ formatQty(row.pendingReturnQty) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="入库金额" width="124" align="right">
            <template #default="{ row }">
              <span :class="{ muted: row.receivedAmount == null }">{{
                formatMoney(row.receivedAmount)
              }}</span>
              <div v-if="Number(row.missingCostCount ?? 0) > 0" class="sub-line cost-missing">
                缺 {{ row.missingCostCount }} 行成本价
              </div>
            </template>
          </el-table-column>
          <el-table-column label="到货批次" width="98" align="right">
            <template #default="{ row }">
              <span class="sub-line">{{ formatQty(row.receiptCount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="补货单" width="92" align="right">
            <template #default="{ row }">
              <span class="sub-line">{{ formatQty(row.orderCount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="SKU" width="80" align="right">
            <template #default="{ row }">
              <span class="sub-line">{{ formatQty(row.skuCount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="80" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="showDetail(row as SupplierReconcileRow)"
                >明细</el-button
              >
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <SupplierReconcileDetailDrawer
      v-model="detailVisible"
      :supplier="detailSupplier"
      :from="from"
      :to="to"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, Refresh, RefreshLeft, Search } from '@element-plus/icons-vue'
import {
  adminSupplierReconcileSummary,
  adminSuppliers,
  exportSupplierReconcileCsv,
  type SupplierReconcileNumbers,
  type SupplierReconcileRow,
  type SupplierRow,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import { formatMoney } from '../utils/purchaseAmount'
import {
  daysBetween,
  formatQty,
  monthRange,
  rejectRateText,
  validateRange,
} from '../utils/supplierReconcile'
import SupplierReconcileDetailDrawer from '../components/SupplierReconcileDetailDrawer.vue'

type Preset = 'this' | 'last' | 'custom'

const preset = ref<Preset>('this')
const initialRange = monthRange(0)
const range = ref<[string, string] | null>([initialRange.from, initialRange.to])
const from = ref(initialRange.from)
const to = ref(initialRange.to)
const query = reactive({ supplierId: undefined as number | undefined, keyword: '' })
const rows = ref<SupplierReconcileRow[]>([])
const totals = ref<SupplierReconcileNumbers>({
  arrivedQty: 0,
  receivedQty: 0,
  rejectedQty: 0,
  returnedQty: 0,
  pendingReturnQty: 0,
  receiptCount: 0,
  orderCount: 0,
  skuCount: 0,
})
const suppliers = ref<SupplierRow[]>([])
const loading = ref(false)
const exporting = ref(false)
const detailVisible = ref(false)
const detailSupplier = ref<SupplierReconcileRow | null>(null)

const dayCount = computed(() => daysBetween(from.value, to.value))

/** 供应商下拉：停用的也留着（历史到货仍可能属于它），只在标签上标注。 */
async function loadSuppliers() {
  try {
    const page = await adminSuppliers({ pageNo: 1, pageSize: 100 })
    suppliers.value = Array.isArray(page.records) ? page.records : []
  } catch {
    suppliers.value = []
  }
}

async function load() {
  loading.value = true
  try {
    const data = await adminSupplierReconcileSummary({
      from: from.value,
      to: to.value,
      supplierId: query.supplierId,
      keyword: query.keyword.trim() || undefined,
    })
    rows.value = Array.isArray(data.rows) ? data.rows : []
    totals.value = data.totals ?? totals.value
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载对账汇总失败')
  } finally {
    loading.value = false
  }
}

function onPresetChange() {
  if (preset.value === 'custom') {
    // 切到自定义先沿用当前区间，等用户改日期再查
    return
  }
  const r = monthRange(preset.value === 'last' ? -1 : 0)
  range.value = [r.from, r.to]
  onSearch()
}

function onSearch() {
  if (!range.value?.[0] || !range.value?.[1]) {
    ElMessage.warning('请选择统计区间')
    return
  }
  const invalid = validateRange(range.value[0], range.value[1])
  if (invalid) {
    ElMessage.warning(invalid)
    return
  }
  from.value = range.value[0]
  to.value = range.value[1]
  load()
}

function resetQuery() {
  preset.value = 'this'
  const r = monthRange(0)
  range.value = [r.from, r.to]
  from.value = r.from
  to.value = r.to
  query.supplierId = undefined
  query.keyword = ''
  load()
}

/** 合计行直接用后端 totals（不是前端再算一遍），保证与导出一致。 */
function summaryMethod({ columns }: any): string[] {
  const t = totals.value
  const byLabel: Record<string, string> = {
    到货: formatQty(t.arrivedQty),
    入库: formatQty(t.receivedQty),
    拒收: formatQty(t.rejectedQty),
    '已退/已占': formatQty(t.returnedQty),
    待退: formatQty(t.pendingReturnQty),
    入库金额: formatMoney(t.receivedAmount),
    到货批次: formatQty(t.receiptCount),
    补货单: formatQty(t.orderCount),
    SKU: formatQty(t.skuCount),
  }
  return (columns as Array<{ label?: string }>).map((col, index) => {
    if (index === 0) return `合计 · ${rows.value.length} 家`
    return byLabel[col.label ?? ''] ?? ''
  })
}

function showDetail(row: SupplierReconcileRow) {
  detailSupplier.value = row
  detailVisible.value = true
}

async function exportCsv() {
  if (exporting.value) return
  const invalid = validateRange(from.value, to.value)
  if (invalid) {
    ElMessage.warning(invalid)
    return
  }
  exporting.value = true
  try {
    const params: Record<string, string> = { from: from.value, to: to.value }
    if (query.supplierId !== undefined && query.supplierId !== null) {
      params.supplierId = String(query.supplierId)
    }
    const file = await exportSupplierReconcileCsv(params)
    const name = file.fileName || `supplier-reconcile-${from.value}-${to.value}.csv`
    saveBlob(file.blob, name)
    ElMessage.success(`已导出 ${name}`)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败，请缩小统计区间后重试')
  } finally {
    exporting.value = false
  }
}

onMounted(async () => {
  await Promise.all([loadSuppliers(), load()])
})
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
}
.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding-bottom: 8px;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.range-picker {
  width: 240px;
}
.sup-select {
  width: 190px;
}
.kw-input {
  width: 180px;
}
.range-line {
  padding: 0 20px 10px;
  font-size: 12px;
  color: #6b7280;
}
.cost-missing {
  color: #b45309;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 14px;
  padding: 0 20px 18px;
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
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.kpi-value.warn {
  color: #d97706;
}
.kpi-value .unit {
  margin-left: 3px;
  font-size: 12px;
  font-weight: 500;
  color: #9ca3af;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.5;
  color: #9ca3af;
}
.table-body {
  padding: 4px 20px 20px;
}
.sup-name {
  font-size: 13px;
  font-weight: 600;
  color: #111827;
}
.sub-line {
  font-size: 11px;
  line-height: 1.5;
  margin-top: 2px;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.bad {
  color: #dc2626;
  font-weight: 650;
}
.pending {
  color: #d97706;
  font-weight: 650;
}
</style>
