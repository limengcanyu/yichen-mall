<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>应付账期与付款计划</h1>
        <p>
          对账算得出「这批货值多少钱」，但<strong>什么时候该付、付到哪一步</strong>是另一件事。这一页把每张到货单
          按<strong>到货日 + 供应商账期快照</strong
          >折成一条应付：给到期日、逾期天数、未付余额与账龄分布，
          付款登记按<strong>逐单冲销</strong>记，一笔可以冲多张单，冲错可撤销（<strong>只置状态、明细留痕</strong>）
        </p>
      </div>
      <div class="head-actions">
        <el-radio-group v-model="days" @change="onDaysChange">
          <el-radio-button v-for="option in PAYABLE_DAY_OPTIONS" :key="option" :value="option">
            {{ daysTextOf(option) }}
          </el-radio-button>
        </el-radio-group>
        <el-button :icon="Tickets" @click="openRecords">付款记录</el-button>
        <el-button type="primary" :icon="Wallet" @click="openCreate()">登记付款</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">应付合计</div>
          <div class="kpi-value" :class="{ muted: totals.payableAmount == null }">
            {{ moneyText(totals.payableAmount) }}
          </div>
          <div class="kpi-sub">
            窗口内 {{ totals.receiptCount }} 张到货单
            <span v-if="totals.pendingCostCount > 0">
              · {{ totals.pendingCostCount }} 单金额待补</span
            >
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">已付</div>
          <div class="kpi-value paid" :class="{ muted: totals.paidAmount == null }">
            {{ moneyText(totals.paidAmount) }}
          </div>
          <div class="kpi-sub">只算有效付款单，撤销的已回落</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">未付</div>
          <div class="kpi-value" :class="{ warn: (totals.unpaidAmount ?? 0) > 0 }">
            {{ moneyText(totals.unpaidAmount) }}
          </div>
          <div class="kpi-sub">其中逾期 {{ moneyText(totals.overdueAmount) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">逾期未付</div>
          <div class="kpi-value" :class="{ up: totals.overdueCount > 0 }">
            {{ totals.overdueCount }} 单
          </div>
          <div class="kpi-sub">
            {{ totals.overdueSuppliers }} 家供应商 · 占窗口应付
            {{ overdueRatioTextOf(totals.overdueCount, totals.receiptCount) }}
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">未开票</div>
          <div class="kpi-value" :class="{ warn: (grIr.openAmount ?? 0) > 0 }">
            {{ moneyText(grIr.openAmount) }}
          </div>
          <div class="kpi-sub">
            {{ grIr.openCount }} 张未开满 · 超 30 天 {{ moneyText(grIr.over30Amount) }}
            <span v-if="grIr.over30Count > 0">（{{ grIr.over30Count }} 单）</span>
          </div>
          <el-button link type="primary" size="small" class="kpi-link" @click="traceVisible = true">
            差额溯源
          </el-button>
        </div>
      </div>

      <div class="aging">
        <div class="aging-head">
          <span class="strip-title">未付金额账龄</span>
          <span class="muted">
            按「今天 − 到期日」分桶，五桶之和 = 未付 {{ moneyText(totals.unpaidAmount) }} （逾期
            {{ moneyText(overdueAging) }}）
          </span>
        </div>
        <div v-if="agingTotal > 0" class="aging-bar">
          <span
            v-for="seg in agingSegments"
            :key="seg.key"
            class="aging-seg"
            :class="`tone-${seg.tone}`"
            :style="{ width: seg.width + '%' }"
            :title="`${seg.label} ${seg.text}`"
          />
        </div>
        <div v-else class="aging-bar empty-bar" />
        <div class="aging-legend">
          <span v-for="seg in agingSegments" :key="seg.key" class="aging-item">
            <i class="dot" :class="`tone-${seg.tone}`" />
            {{ seg.label }}
            <b>{{ seg.text }}</b>
          </span>
          <span class="aging-range yc-mono">{{ summary?.start }} → {{ summary?.end }}</span>
        </div>
      </div>

      <section class="block">
        <div class="block-head">
          <span class="block-title">供应商应付排行</span>
          <span class="muted">
            未指定供应商恒排最后 → 逾期金额高的在前 → 未付高的在前；点一行可筛到该供应商台账
          </span>
        </div>
        <div v-if="suppliers.length === 0" class="empty muted">本区间没有应付（到货单）</div>
        <el-table
          v-else
          :data="suppliers"
          row-key="name"
          size="small"
          class="clickable"
          @row-click="onSupplierClick"
        >
          <el-table-column label="供应商" min-width="220">
            <template #default="{ row }">
              <div class="name-line">
                <span class="strong">{{ row.name }}</span>
                <el-tag v-if="row.supplierId === null" size="small" effect="plain" type="info"
                  >未指定</el-tag
                >
              </div>
              <div class="sub-line muted">
                <span v-if="row.code" class="yc-mono">{{ row.code }}</span>
                <span v-else>补货单未挂供应商</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="应付" width="130" align="right">
            <template #default="{ row }">
              <span :class="{ muted: row.payableAmount == null }">{{
                moneyText(row.payableAmount)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="已付" width="130" align="right">
            <template #default="{ row }">
              <span class="paid">{{ moneyText(row.paidAmount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="未付" width="130" align="right">
            <template #default="{ row }">
              <span :class="{ warn: (row.unpaidAmount ?? 0) > 0 }">{{
                moneyText(row.unpaidAmount)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="逾期" width="130" align="right">
            <template #default="{ row }">
              <span :class="{ up: (row.overdueAmount ?? 0) > 0 }">{{
                moneyText(row.overdueAmount)
              }}</span>
              <div v-if="row.overdueCount > 0" class="sub-line muted">
                {{ row.overdueCount }} 单 · 最长 {{ row.maxOverdueDays }} 天
              </div>
            </template>
          </el-table-column>
          <el-table-column label="单数" width="100" align="right">
            <template #default="{ row }">
              <span>{{ row.receiptCount }}</span>
              <div v-if="row.pendingCostCount > 0" class="sub-line muted">
                缺价 {{ row.pendingCostCount }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="" width="80" align="right">
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                @click.stop="filterBySupplier(row as PayableSupplierLine)"
                >看台账</el-button
              >
            </template>
          </el-table-column>
        </el-table>
      </section>
    </div>

    <div class="yc-card filter-card">
      <el-radio-group v-model="status" size="small" @change="onFilterChange">
        <el-radio-button
          v-for="option in PAYABLE_STATUS_OPTIONS"
          :key="String(option.value)"
          :value="option.value ?? ALL_STATUS"
        >
          {{ option.label }}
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
        <el-option label="未指定供应商" :value="UNSPECIFIED_ID" />
        <el-option
          v-for="item in supplierOptions"
          :key="item.id"
          :label="item.name"
          :value="item.id"
        />
      </el-select>
      <el-input
        v-model="keyword"
        size="small"
        placeholder="到货单号 / 供应商名"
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
      <span class="muted filter-tip">清单不按时间窗过滤，久到未付的单一直留在这里</span>
    </div>

    <div class="yc-card">
      <div class="table-head">
        <span class="block-title">应付台账</span>
        <span class="muted">一条应付 = 一张到货单，共 {{ total }} 张</span>
      </div>
      <el-table
        v-loading="loading"
        :data="rows"
        row-key="receiptId"
        empty-text="没有符合条件的应付"
      >
        <el-table-column label="到货单号" min-width="126">
          <template #default="{ row }">
            <div class="yc-mono strong">{{ row.receiptNo }}</div>
            <div class="sub-line muted yc-mono">{{ row.replenishNo }}</div>
          </template>
        </el-table-column>
        <el-table-column label="供应商" min-width="100">
          <template #default="{ row }">
            <span>{{ row.supplierName }}</span>
            <el-tag
              v-if="row.supplierId === null"
              size="small"
              effect="plain"
              type="info"
              class="mini-tag"
            >
              未指定
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="到货 / 到期" min-width="122">
          <template #default="{ row }">
            <div>{{ dateText(row.arrivedAt) }}</div>
            <div class="sub-line" :class="{ up: row.overdue }">
              {{ dueTextOf(row as PayableRow) }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="应付" width="132" align="right">
          <template #default="{ row }">
            <span :class="{ muted: row.payableAmount == null }">{{
              moneyText(row.payableAmount)
            }}</span>
            <div v-if="row.missingCostRows > 0" class="sub-line muted">
              缺 {{ row.missingCostRows }} 行价
            </div>
            <div v-else class="sub-line muted">
              <span style="white-space: nowrap">
                已开 {{ shortMoneyText(row.invoicedAmount) }} · 待开
                {{ shortMoneyText(row.openInvoiceAmount) }}
              </span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="已付 / 未付" width="104" align="right">
          <template #default="{ row }">
            <div class="paid">{{ moneyText(row.paidAmount) }}</div>
            <div class="sub-line" :class="{ warn: (row.unpaidAmount ?? 0) > 0 }">
              未付 {{ moneyText(row.unpaidAmount) }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="进度" width="66">
          <template #default="{ row }">
            <el-progress
              :percentage="payProgressOf(row as PayableRow)"
              :status="row.status === STATUS_PAID ? 'success' : undefined"
              :stroke-width="6"
              :show-text="false"
            />
            <div class="sub-line muted">{{ payProgressOf(row as PayableRow) }}%</div>
          </template>
        </el-table-column>
        <el-table-column label="逾期" width="62" align="right">
          <template #default="{ row }">
            <span :class="`tone-text tone-${agingBucketOf(row as PayableRow)}`">{{
              overdueTextOf(row as PayableRow)
            }}</span>
          </template>
        </el-table-column>
        <el-table-column label="发票" width="134">
          <template #default="{ row }">
            <el-tag size="small" :type="invoiceTagTypeOf(row.invoiceStatus)" effect="plain">
              {{ row.invoiceStatusLabel || invoiceTextOf(row.invoiceStatus) }}
            </el-tag>
            <div v-if="row.invoiceNo" class="sub-line muted yc-mono" style="white-space: nowrap">
              {{ row.invoiceNo }}
            </div>
            <div v-if="unpaidInvoiceTextOf(row as PayableRow)" class="sub-line ticket-line">
              {{ unpaidInvoiceTextOf(row as PayableRow) }}
            </div>
            <div v-else-if="row.invoiceStatus === INVOICE_PENDING_COST" class="sub-line muted">
              缺成本价
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88">
          <template #default="{ row }">
            <el-tag size="small" :type="statusTagTypeOf(row.status)" effect="light">
              {{ row.statusLabel || statusTextOf(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="112" align="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row as PayableRow)">详情</el-button>
            <el-tooltip
              v-if="!canPayOf(row as PayableRow)"
              :content="payBlockReasonOf(row as PayableRow) || '不可付款'"
              placement="top"
            >
              <span class="disabled-link">付款</span>
            </el-tooltip>
            <el-button v-else link type="primary" @click="openCreate(row as PayableRow)"
              >付款</el-button
            >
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
        <strong>一条应付 = 一张到货单</strong
        >：分次到货各有各的账期起算日，不按补货单合并；全拒收（金额 0 元）的单不进台账。
        清单<strong>不设时间窗</strong>，这样「三个季度前到货、一直没付」的单也能被看见；上方 KPI
        与账龄只统计窗口内到货的单。
      </p>
      <p>
        <strong>到期日 = 到货日 + 账期快照</strong>：账期在到货那一刻从供应商主数据快照下来（{{
          '0 天 = 现结'
        }}），之后改供应商账期<strong>不回刷历史到货单</strong>；历史单没有快照时按 30 天算。 逾期 =
        <code>今天 &gt; 到期日 且 未付 &gt; 0</code>，<strong>到期当天不算逾期</strong>。
      </p>
      <p>
        <strong>金额</strong>：应付 =（合格 + 让步）×
        下单成本价快照，拒收件不计、与「供应商对账」同源。
        <strong>缺价不当作 0</strong
        >：一行入库缺成本价即整单应付为空、状态记「金额待补」，这类单<strong>禁止登记付款</strong>，
        先去商品里补成本价。
      </p>
      <p>
        <strong>付款登记</strong
        >：一笔付款可以冲多张到货单，每行金额不得超过该单当前未付额（服务端在事务内二次校验，超付整单回滚）；
        撤销只置状态、明细保留，已付金额随之自动回落，重复撤销幂等。
      </p>
      <p>
        <strong>账龄</strong>：只对未付金额分桶（未到期 / 1~30 / 31~60 / 61~90 /
        90+），五桶之和恒等于未付合计； 已付清与金额待补都不进任何桶。
      </p>
    </div>

    <PayableDetailDrawer
      v-model="detailVisible"
      :receipt-id="detailReceiptId"
      @pay="onPayFromDetail"
    />
    <PaymentCreateDrawer
      v-model="createVisible"
      :suppliers="supplierOptions"
      :preset-supplier-id="createSupplierId"
      :preset-receipt-id="createReceiptId"
      @saved="onPaymentSaved"
    />
    <PaymentRecordsDrawer v-model="recordsVisible" @changed="reload" />
    <GrIrTraceDrawer v-model="traceVisible" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Search, Tickets, Wallet } from '@element-plus/icons-vue'
import {
  adminPayableList,
  adminPayableSummary,
  adminSuppliers,
  type PayableRow,
  type PayableSummary,
  type PayableSupplierLine,
  type SupplierRow,
} from '../api'
import {
  ALL_STATUS,
  PAYABLE_DAY_OPTIONS,
  PAYABLE_STATUS_OPTIONS,
  STATUS_PAID,
  UNSPECIFIED_ID,
  agingBucketOf,
  agingSegmentsOf,
  canPayOf,
  dateText,
  daysTextOf,
  dueTextOf,
  moneyText,
  overdueAgingOf,
  overdueRatioTextOf,
  overdueTextOf,
  payBlockReasonOf,
  payProgressOf,
  round2,
  statusParamOf,
  statusTagTypeOf,
  statusTextOf,
  sumAgingOf,
  unpaidInvoiceTextOf,
} from '../utils/payable'
import PayableDetailDrawer from '../components/PayableDetailDrawer.vue'
import PaymentCreateDrawer from '../components/PaymentCreateDrawer.vue'
import PaymentRecordsDrawer from '../components/PaymentRecordsDrawer.vue'
import GrIrTraceDrawer from '../components/GrIrTraceDrawer.vue'

const DAYS_KEY = 'yichen_payable_days'

/** 发票状态（M79）：与后端 PayableViews 保持一致，仅用于兜底文案与标签色。 */
const INVOICE_PENDING_COST = 3

function invoiceTextOf(status: number): string {
  return ['未开票', '部分开票', '已开满', '金额待补'][status] ?? '未知'
}

/** 窄列里的紧凑金额：整数不带 .00，缺值为「—」。 */
function shortMoneyText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return '¥' + round2(value).toFixed(2).replace(/\.0+$/, '')
}

function invoiceTagTypeOf(status: number): 'info' | 'warning' | 'success' {
  if (status === 2) {
    return 'success'
  }
  return status === 1 || status === 3 ? 'warning' : 'info'
}

const EMPTY_SUMMARY: PayableSummary = {
  days: 90,
  label: '近 90 天',
  start: '',
  end: '',
  totals: {
    payableAmount: 0,
    paidAmount: 0,
    unpaidAmount: 0,
    overdueAmount: 0,
    overdueCount: 0,
    overdueSuppliers: 0,
    pendingCostCount: 0,
    receiptCount: 0,
  },
  aging: { notDue: 0, d0to30: 0, d31to60: 0, d61to90: 0, d90plus: 0 },
  grIr: { payableAmount: 0, invoicedAmount: 0, openAmount: 0, openCount: 0, over30Amount: 0, over30Count: 0 },
  suppliers: [],
}

const days = ref(readDays())
const status = ref<number>(ALL_STATUS)
const supplierFilter = ref<number | null>(null)
const keyword = ref('')
const pageNo = ref(1)
const pageSize = 20
const loading = ref(false)
const summary = ref<PayableSummary | null>(null)
const rows = ref<PayableRow[]>([])
const total = ref(0)
const supplierOptions = ref<SupplierRow[]>([])

const detailVisible = ref(false)
const detailReceiptId = ref(0)
const createVisible = ref(false)
const createSupplierId = ref<number | null>(null)
const createReceiptId = ref<number | null>(null)
const recordsVisible = ref(false)
const traceVisible = ref(false)

const totals = computed(() => summary.value?.totals ?? EMPTY_SUMMARY.totals)
const grIr = computed(() => summary.value?.grIr ?? EMPTY_SUMMARY.grIr)
const suppliers = computed<PayableSupplierLine[]>(() => summary.value?.suppliers ?? [])
const agingSegments = computed(() => agingSegmentsOf(summary.value?.aging))
const agingTotal = computed(() => sumAgingOf(summary.value?.aging))
const overdueAging = computed(() => overdueAgingOf(summary.value?.aging))

function readDays(): number {
  const raw = Number(localStorage.getItem(DAYS_KEY))
  return PAYABLE_DAY_OPTIONS.includes(raw) ? raw : 90
}

/** 供应商筛选值：null（全部）不传，0 表示未指定组。 */
function supplierQuery(): number | undefined {
  return supplierFilter.value === null ? undefined : supplierFilter.value
}

function keywordQuery(): string | undefined {
  const text = keyword.value.trim()
  return text === '' ? undefined : text
}

function onDaysChange() {
  localStorage.setItem(DAYS_KEY, String(days.value))
  void reload()
}

function onFilterChange() {
  pageNo.value = 1
  void loadRows()
}

function filterBySupplier(line: PayableSupplierLine) {
  supplierFilter.value = line.supplierId === null ? UNSPECIFIED_ID : line.supplierId
  pageNo.value = 1
  void loadRows()
}

function onSupplierClick(line: PayableSupplierLine) {
  filterBySupplier(line)
}

function openDetail(row: PayableRow) {
  detailReceiptId.value = row.receiptId
  detailVisible.value = true
}

/** 从详情抽屉点「登记付款」：带上供应商与该到货单，抽屉内预填未付额。 */
function onPayFromDetail(payload: { supplierId: number | null; receiptId: number }) {
  detailVisible.value = false
  createSupplierId.value = payload.supplierId === null ? null : payload.supplierId
  createReceiptId.value = payload.receiptId
  if (payload.supplierId === null) {
    ElMessage.warning('该到货单未挂供应商，无法登记付款')
    return
  }
  createVisible.value = true
}

function openCreate(row?: PayableRow) {
  if (row) {
    if (row.supplierId === null) {
      ElMessage.warning('该到货单未挂供应商，无法登记付款')
      return
    }
    createSupplierId.value = row.supplierId
    createReceiptId.value = row.receiptId
  } else {
    createSupplierId.value = null
    createReceiptId.value = null
  }
  createVisible.value = true
}

function openRecords() {
  recordsVisible.value = true
}

function onPaymentSaved() {
  void reload()
}

async function loadRows() {
  loading.value = true
  try {
    const page = await adminPayableList({
      status: statusParamOf(status.value),
      supplierId: supplierQuery(),
      keyword: keywordQuery(),
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = page.records
    total.value = page.total
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '应付台账加载失败')
  } finally {
    loading.value = false
  }
}

async function loadSummary() {
  try {
    summary.value = await adminPayableSummary({
      days: days.value,
      supplierId: supplierQuery(),
      keyword: keywordQuery(),
    })
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '应付汇总加载失败')
  }
}

async function reload() {
  await Promise.all([loadSummary(), loadRows()])
}

async function loadSuppliers() {
  try {
    supplierOptions.value = (await adminSuppliers({ pageNo: 1, pageSize: 100 })).records
  } catch {
    supplierOptions.value = []
  }
}

onMounted(() => {
  void loadSuppliers()
  void reload()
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
.kpi-value.paid {
  color: #059669;
}
.kpi-value.warn {
  color: #d97706;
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
.kpi-link {
  margin-top: 6px;
  padding: 0;
  font-size: 12px;
}
.aging {
  margin: 0 20px 18px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
}
.aging-head {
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
.aging-bar {
  display: flex;
  height: 12px;
  border-radius: 999px;
  overflow: hidden;
  background: #e2e8f0;
}
.aging-bar.empty-bar {
  background: #eef2f7;
}
.aging-seg {
  height: 100%;
  transition: width 0.3s ease;
}
.aging-seg.tone-0,
.dot.tone-0 {
  background: #94a3b8;
}
.aging-seg.tone-1,
.dot.tone-1 {
  background: #fbbf24;
}
.aging-seg.tone-2,
.dot.tone-2 {
  background: #f97316;
}
.aging-seg.tone-3,
.dot.tone-3 {
  background: #ef4444;
}
.aging-seg.tone-4,
.dot.tone-4 {
  background: #991b1b;
}
.aging-legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  margin-top: 10px;
  font-size: 12px;
  color: #475569;
}
.aging-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.aging-item .dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}
.aging-item b {
  color: #0f172a;
  font-weight: 600;
}
.aging-range {
  margin-left: auto;
  color: #94a3b8;
}
.block {
  padding: 0 20px 8px;
}
.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 0 10px;
  font-size: 13px;
}
.block-title {
  font-weight: 600;
  color: #0f172a;
  font-size: 13px;
}
.name-line {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
}
.sub-line {
  font-size: 12px;
  margin-top: 2px;
}
.ticket-line {
  color: #b45309;
  white-space: nowrap;
}
.clickable :deep(.el-table__row) {
  cursor: pointer;
}
.filter-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 20px;
  flex-wrap: wrap;
}
.supplier-select {
  width: 200px;
}
.search-input {
  width: 260px;
}
.filter-tip {
  font-size: 12px;
}
.table-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 20px 10px;
  font-size: 13px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding: 12px 20px 16px;
}
.mini-tag {
  margin-left: 6px;
}
.paid {
  color: #059669;
}
.muted {
  color: #94a3b8;
}
.warn {
  color: #d97706;
}
.up {
  color: #dc2626;
}
.tone-text.tone-0 {
  color: #94a3b8;
}
.tone-text.tone-1 {
  color: #b45309;
}
.tone-text.tone-2 {
  color: #c2410c;
}
.tone-text.tone-3 {
  color: #b91c1c;
}
.tone-text.tone-4 {
  color: #7f1d1d;
  font-weight: 600;
}
.disabled-link {
  color: #cbd5e1;
  margin-left: 8px;
  font-size: 12px;
  cursor: not-allowed;
}
.empty {
  padding: 18px 0;
  font-size: 13px;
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
