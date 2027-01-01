<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>预付账款与付款冲抵</h1>
        <p>
          先付钱、后到货的那笔钱挂在这里。登记预付时<strong>账户余额立刻减一次</strong>；之后到货变成应付，
          登记付款时勾这张预付单冲抵，<strong>账户余额不再减冲抵部分</strong>（只减剩下的现金支出）——
          同一笔钱只出一次账，不会扣两次。供应商把没用掉的钱退回来时登记<strong>退回</strong>，
          账户余额加回、冲抵额度同步变小；退回登记错了就撤销，不要用作废代替
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" :loading="exporting" @click="exportCsv">导出</el-button>
        <el-button type="primary" :icon="Wallet" @click="openCreate">登记预付</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div v-for="card in kpiCards" :key="card.key" class="kpi-card">
          <div class="kpi-label">{{ card.label }}</div>
          <div class="kpi-value">{{ card.value }}</div>
          <div class="kpi-sub">{{ card.sub }}</div>
        </div>
      </div>

      <div class="filter-bar">
        <el-radio-group v-model="status" size="small" @change="onFilterChange">
          <el-radio-button v-for="tab in PREPAYMENT_STATUS_TABS" :key="tab.value" :value="tab.value">
            {{ tab.label }}
          </el-radio-button>
        </el-radio-group>
        <el-select
          v-model="supplierFilter"
          class="supplier-select"
          size="small"
          placeholder="全部供应商"
          clearable
          filterable
          @change="onFilterChange"
        >
          <el-option v-for="item in supplierOptions" :key="item.id" :label="item.name" :value="item.id" />
        </el-select>
        <el-date-picker
          v-model="from"
          type="date"
          size="small"
          value-format="YYYY-MM-DD"
          placeholder="付款日期起"
          class="date"
          @change="onFilterChange"
        />
        <span class="muted">→</span>
        <el-date-picker
          v-model="to"
          type="date"
          size="small"
          value-format="YYYY-MM-DD"
          placeholder="付款日期止"
          class="date"
          @change="onFilterChange"
        />
        <el-input
          v-model="keyword"
          size="small"
          placeholder="预付单号 / 供应商名"
          clearable
          class="search-input"
          maxlength="32"
          @keyup.enter="onFilterChange"
          @clear="onFilterChange"
        >
          <template #append>
            <el-button :icon="Search" @click="onFilterChange" />
          </template>
        </el-input>
        <span class="muted filter-tip">KPI 是全店口径，不受这里筛选影响</span>
      </div>

      <div class="table-head">
        <span class="block-title">预付单</span>
        <span class="muted">共 {{ total }} 张 · 余额合计 {{ moneyText(totals?.balance) }}</span>
      </div>
      <el-table
        v-loading="loading"
        :data="rows"
        row-key="id"
        empty-text="没有符合条件的预付单"
        class="clickable"
        @row-click="onRowClick"
      >
        <el-table-column label="预付单号" min-width="140">
          <template #default="{ row }">
            <span class="yc-mono strong">{{ row.prepayNo }}</span>
            <div class="sub-line muted">{{ row.methodLabel }} · {{ row.applyCount }} 次冲抵</div>
          </template>
        </el-table-column>
        <el-table-column label="供应商" min-width="96" prop="supplierName" show-overflow-tooltip />
        <el-table-column label="付款日期" width="100">
          <template #default="{ row }">{{ dateText(row.payDate) }}</template>
        </el-table-column>
        <el-table-column label="预付总额" width="120" align="right">
          <template #default="{ row }">{{ moneyText(row.amount) }}</template>
        </el-table-column>
        <el-table-column label="冲抵 / 退回" width="124" align="right">
          <template #default="{ row }">
            <div class="sub-amount used">冲抵 {{ moneyText(row.usedAmount) }}</div>
            <div
              class="sub-amount"
              :class="row.refundedAmount === 0 ? 'muted' : 'refunded'"
            >
              退回 {{ moneyText(row.refundedAmount) }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="可用余额" width="116" align="right">
          <template #default="{ row }">
            <span :class="row.status === STATUS_VOIDED ? 'muted' : 'balance'">
              {{ balanceTextOf(row as PrepaymentRow) }}
            </span>
            <div class="sub-line muted">可退 {{ moneyText(refundableOf(row as PrepaymentRow)) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="账户" min-width="96" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.accountName || '未归户' }}</span>
            <div v-if="!row.accountName" class="sub-line muted">不进账户余额</div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="92">
          <template #default="{ row }">
            <el-tag size="small" :type="statusTagTypeOf(row.status)" effect="light">
              {{ row.statusLabel }}
            </el-tag>
            <div v-if="row.status === STATUS_VOIDED" class="sub-line muted">余额已回升</div>
            <div v-if="row.status === STATUS_REFUNDED" class="sub-line muted">余额已收回</div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="96" align="right">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openDetail(row as PrepaymentRow)">详情</el-button>
            <el-tooltip
              v-if="!canVoidOf(row as PrepaymentRow)"
              :content="voidBlockReasonOf(row as PrepaymentRow) || '不可作废'"
              placement="top"
            >
              <span class="disabled-link">作废</span>
            </el-tooltip>
            <el-button v-else link type="danger" @click.stop="openDetail(row as PrepaymentRow)">作废</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination
          v-model:current-page="pageNo"
          background
          layout="total, prev, pager, next"
          :total="total"
          :page-size="pageSize"
          @current-change="loadRows"
        />
      </div>
    </div>

    <div class="footnote">
      <p>
        <strong>钱只出一次</strong>：账户余额八来源 = 期初 + 回款净额 − 现金付款（付款额 − 预付冲抵额）
        − 有效预付 + 有效预付退回 − 有效费用 + 转入 − 转出。登记预付减一次、冲抵不再减、
        退回加回、作废回升，四处口径同源。
      </p>
      <p>
        <strong>退回不是作废</strong>：退回是「供应商把钱退回来了」，钱真的进账户，被冲抵过的单也能退回剩下的部分；
        作废是「假装没付过」，要求一分没冲抵、也没退回。两者互不替代，登记错了就撤销退回，别去作废。
      </p>
      <p>
        <strong>作废有条件</strong>：只要被任何一笔有效付款冲抵过（哪怕 1 分钱），或登记过退回，
        就不能作废，先撤销那些付款或退回；撤销付款会把额度还回这张单，状态从「已用完」回到「有效」，
        撤销退回会把钱重新挂回来，状态从「已退回」回到「有效」。
      </p>
      <p>
        <strong>单号与快照</strong>：单号 <code>PP + 付款日期 + 6 位</code>，创建后不可改；供应商名与账户名是登记时的快照，
        之后改名不回刷历史单。落在已结账期间的付款日期会被拒登记。
      </p>
    </div>

    <PrepaymentCreateDrawer
      v-model="createVisible"
      :suppliers="supplierOptions"
      :preset-supplier-id="createSupplierId"
      @saved="onSaved"
    />
    <PrepaymentDetailDrawer
      v-model="detailVisible"
      :prepayment-id="detailId"
      @changed="reload"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, Refresh, Search, Wallet } from '@element-plus/icons-vue'
import PrepaymentCreateDrawer from '../components/PrepaymentCreateDrawer.vue'
import PrepaymentDetailDrawer from '../components/PrepaymentDetailDrawer.vue'
import {
  adminPrepaymentExport,
  adminPrepaymentList,
  adminSuppliers,
  type PrepaymentRow,
  type PrepaymentTotals,
  type SupplierRow,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import { dateText, moneyText } from '../utils/payable'
import {
  ALL_STATUS,
  PREPAYMENT_STATUS_TABS,
  STATUS_REFUNDED,
  STATUS_VOIDED,
  balanceTextOf,
  canVoidOf,
  kpiCardsOf,
  refundableOf,
  statusParamOf,
  statusTagTypeOf,
  voidBlockReasonOf,
} from '../utils/prepayment'

const pageSize = 20

const loading = ref(false)
const exporting = ref(false)
const rows = ref<PrepaymentRow[]>([])
const total = ref(0)
const pageNo = ref(1)
const totals = ref<PrepaymentTotals | null>(null)
const status = ref<number>(ALL_STATUS)
const supplierFilter = ref<number | null>(null)
const from = ref<string | null>(null)
const to = ref<string | null>(null)
const keyword = ref('')
const supplierOptions = ref<SupplierRow[]>([])

const createVisible = ref(false)
const createSupplierId = ref<number | null>(null)
const detailVisible = ref(false)
const detailId = ref<number | null>(null)

const kpiCards = computed(() => kpiCardsOf(totals.value))

function supplierQuery(): number | undefined {
  return supplierFilter.value === null ? undefined : supplierFilter.value
}

function keywordQuery(): string | undefined {
  const text = keyword.value.trim()
  return text === '' ? undefined : text
}

function dateQuery(value: string | null): string | undefined {
  const text = (value ?? '').trim()
  return text === '' ? undefined : text
}

function onFilterChange() {
  pageNo.value = 1
  void loadRows()
}

function openCreate() {
  createSupplierId.value = supplierFilter.value
  createVisible.value = true
}

function onRowClick(row: PrepaymentRow) {
  openDetail(row)
}

function openDetail(row: PrepaymentRow) {
  detailId.value = row.id
  detailVisible.value = true
}

function onSaved() {
  void reload()
}

async function loadRows() {
  loading.value = true
  try {
    const data = await adminPrepaymentList({
      status: statusParamOf(status.value),
      supplierId: supplierQuery(),
      from: dateQuery(from.value),
      to: dateQuery(to.value),
      keyword: keywordQuery(),
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = data.page.records
    total.value = data.page.total
    totals.value = data.totals
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '预付单加载失败')
  } finally {
    loading.value = false
  }
}

async function loadSuppliers() {
  try {
    supplierOptions.value = (await adminSuppliers({ pageNo: 1, pageSize: 100 })).records
  } catch {
    supplierOptions.value = []
  }
}

async function exportCsv() {
  if (exporting.value) {
    return
  }
  exporting.value = true
  try {
    const params: Record<string, string> = {}
    if (supplierQuery() !== undefined) {
      params.supplierId = String(supplierQuery())
    }
    if (statusParamOf(status.value) !== undefined) {
      params.status = String(statusParamOf(status.value))
    }
    if (dateQuery(from.value)) {
      params.from = dateQuery(from.value) as string
    }
    if (dateQuery(to.value)) {
      params.to = dateQuery(to.value) as string
    }
    if (keywordQuery()) {
      params.keyword = keywordQuery() as string
    }
    const file = await adminPrepaymentExport(params)
    const name = file.fileName || 'prepayments.csv'
    saveBlob(file.blob, name)
    ElMessage.success(`已导出 ${name}`)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败，请缩小筛选范围后重试')
  } finally {
    exporting.value = false
  }
}

function reload() {
  void loadRows()
}

onMounted(() => {
  void loadSuppliers()
  void loadRows()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 14px;
  padding: 18px 20px 6px;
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
  color: #94a3b8;
  font-weight: 600;
}
.kpi-value {
  margin-top: 8px;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.5;
  color: #9ca3af;
}
.filter-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 12px 20px;
}
.supplier-select {
  width: 190px;
}
.date {
  width: 130px;
}
.search-input {
  width: 240px;
}
.filter-tip {
  font-size: 12px;
}
.table-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 20px 10px;
  font-size: 13px;
}
.block-title {
  font-weight: 600;
  color: #0f172a;
  font-size: 13px;
}
.strong {
  font-weight: 600;
}
.used {
  color: #b45309;
}
.refunded {
  color: #2563eb;
}
.sub-amount {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  line-height: 1.5;
}
.balance {
  color: #059669;
  font-weight: 600;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding: 12px 20px 16px;
}
.clickable :deep(.el-table__row) {
  cursor: pointer;
}
.sub-line {
  font-size: 11px;
  margin-top: 2px;
}
.muted {
  color: #94a3b8;
}
.disabled-link {
  color: #cbd5e1;
  margin-left: 8px;
  font-size: 12px;
  cursor: not-allowed;
}
.footnote {
  padding: 4px 20px 20px;
  font-size: 12px;
  line-height: 1.8;
  color: #64748b;
}
.footnote p {
  margin: 6px 0;
}
.footnote strong {
  color: #334155;
}
.footnote code {
  background: #f1f5f9;
  padding: 0 4px;
  border-radius: 4px;
}
</style>
