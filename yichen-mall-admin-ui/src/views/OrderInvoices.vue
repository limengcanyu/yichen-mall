<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>订单开票</h1>
        <p>
          买家在订单详情里提交开票申请，这里<strong>开票或驳回</strong>：金额由服务端按
          <strong>实付净额</strong>（实付 − 已退商品额 − 已退运费，含运费）重算并快照，开票时再算一遍，
          <strong>不一致就拒</strong>——不悄悄改发票金额。开票只改申请状态，不动订单、不动库存、不碰积分；
          开票后退款的，在这里<strong>登记红冲</strong>。
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" @click="exportAll">导出</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">待开票申请</div>
          <div class="kpi-value">{{ summary.pendingCount }}</div>
          <div class="kpi-sub">全量口径 · 不受日期筛选</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">待开票金额</div>
          <div class="kpi-value">{{ money(summary.pendingAmount) }}</div>
          <div class="kpi-sub">这些申请开出后累计的价税合计</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">区间已开票</div>
          <div class="kpi-value">{{ summary.issuedCount }}</div>
          <div class="kpi-sub">按申请创建时间 · 合计 {{ money(summary.issuedAmount) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">区间已驳回</div>
          <div class="kpi-value">{{ summary.rejectedCount }}</div>
          <div class="kpi-sub">驳回后买家可按当前净额重新申请</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">待红冲</div>
          <div class="kpi-value">{{ summary.pendingRedCount }}</div>
          <div class="kpi-sub">全量口径 · 区间已红冲 {{ money(summary.redAmount) }}</div>
        </div>
      </div>

      <section class="block">
        <div class="block-head">
          <el-radio-group v-model="status" size="small" @change="reload">
            <el-radio-button :value="ALL_STATUS">全部</el-radio-button>
            <el-radio-button v-for="item in STATUS_OPTIONS" :key="item.value" :value="item.value">
              {{ item.label }}
            </el-radio-button>
          </el-radio-group>
          <span class="filter-bar">
            <el-date-picker
              v-model="range"
              type="daterange"
              size="small"
              value-format="YYYY-MM-DD"
              start-placeholder="申请起始"
              end-placeholder="申请截止"
              range-separator="→"
              class="date-range"
              @change="reload"
            />
            <el-input
              v-model="keyword"
              size="small"
              class="keyword"
              placeholder="订单号 / 抬头 / 发票号"
              clearable
              maxlength="32"
              @keyup.enter="reload"
              @clear="reload"
            />
            <el-button size="small" :icon="Search" @click="reload">查询</el-button>
          </span>
        </div>

        <el-table :data="rows" row-key="id" size="small" empty-text="还没有买家申请开票">
          <el-table-column label="订单号" min-width="168">
            <template #default="{ row }">
              <div class="order-cell">
                <span class="yc-mono">{{ row.orderNo }}</span>
                <span class="code">{{ row.createdAt ? row.createdAt.replace('T', ' ').slice(0, 16) : '—' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="抬头" min-width="190">
            <template #default="{ row }">
              <div class="order-cell">
                <span class="title-line">{{ row.title }}</span>
                <span class="code">
                  {{ row.titleTypeLabel }}
                  <template v-if="row.taxNo"> · {{ row.taxNo }}</template>
                  · {{ row.email }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="发票类型" width="104">
            <template #default="{ row }"><span class="muted">{{ row.invoiceTypeLabel }}</span></template>
          </el-table-column>
          <el-table-column label="金额" width="112" align="right">
            <template #default="{ row }">
              <div class="order-cell">
                <strong>{{ money(row.amount) }}</strong>
                <span v-if="redTextOf(row as OrderInvoiceRow)" class="red-text">
                  {{ redTextOf(row as OrderInvoiceRow) }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="86">
            <template #default="{ row }">
              <el-tag size="small" effect="light" :type="invoiceStatusTagType(row.status)">
                {{ row.statusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="红冲" width="96">
            <template #default="{ row }">
              <el-tag
                v-if="row.status === INVOICE_STATUS_ISSUED"
                size="small"
                effect="plain"
                :type="redTagType(row.redStatus)"
              >
                {{ row.redStatusLabel }}
              </el-tag>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="发票号" min-width="152">
            <template #default="{ row }">
              <div v-if="row.invoiceNo" class="order-cell">
                <span class="yc-mono">{{ row.invoiceNo }}</span>
                <span class="code">{{ row.issuedAt || '' }} · {{ row.issuedBy || '' }}</span>
              </div>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="186" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as OrderInvoiceRow)">详情</el-button>
              <el-button
                link
                type="warning"
                :disabled="redBlockedReason(row as OrderInvoiceRow) !== ''"
                :title="redBlockedReason(row as OrderInvoiceRow)"
                @click="openRed(row as OrderInvoiceRow)"
              >
                红冲
              </el-button>
              <el-button
                link
                type="primary"
                :disabled="issueBlockedReason(row.status) !== ''"
                :title="issueBlockedReason(row.status)"
                @click="openIssue(row as OrderInvoiceRow)"
              >
                开票
              </el-button>
              <el-button
                link
                type="danger"
                :disabled="!canIssue(row.status)"
                :title="issueBlockedReason(row.status)"
                @click="rejectRow(row as OrderInvoiceRow)"
              >
                驳回
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="pager">
          <el-pagination
            v-model:current-page="pageNo"
            :page-size="pageSize"
            :total="total"
            layout="total, prev, pager, next"
            small
            background
            @current-change="load"
          />
        </div>
      </section>

      <div class="footnote">
        <p>
          <strong>一张单同时只有一张有效申请</strong>：状态 <code>0 待开票 / 1 已开票</code> 占位，
          <code>2 已驳回 / 3 已撤销</code> 是终态，买家可重新申请；不建唯一键，唯一性由服务端现查。
        </p>
        <p>
          <strong>金额口径是价税合计</strong>：可开票额 = 实付 − 已退商品额 − 已退运费（含运费），
          与售后额度（只算商品额）不是一个口径；申请后若发生退款，开票会被拒，让买家撤销后按新净额重提。
        </p>
        <p>
          <strong>开票不动交易链路</strong>：不改订单状态、不回滚积分与券、不写库存流水。
          <code>2 已驳回</code> 的原因会直接展示给买家。
        </p>
        <p>
          <strong>红冲只登记、不改历史</strong>：可红冲 = min(票面, 退款合计) − 已红冲（退款合计含运费），
          票面金额与票状态都不动，订单、资金、库存也不动；红冲单不可撤销、不可删除，记错走「再开蓝票 + 再冲」。
        </p>
      </div>
    </div>

    <OrderInvoiceIssueDrawer v-model="issueVisible" :invoice-id="issueId" @saved="onChanged" />
    <OrderInvoiceDetailDrawer v-model="detailVisible" :invoice-id="detailId" @changed="onChanged" />
    <OrderInvoiceRedDrawer v-model="redVisible" :invoice="redRow" @saved="onChanged" />
  </div>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Refresh, Search } from '@element-plus/icons-vue'
import { onMounted, ref } from 'vue'
import {
  adminOrderInvoiceList,
  adminOrderInvoiceReject,
  adminOrderInvoiceSummary,
  exportOrderInvoiceCsv,
  type OrderInvoiceRow,
  type OrderInvoiceSummary,
  type OrderInvoiceStatus,
} from '../api'
import OrderInvoiceDetailDrawer from '../components/OrderInvoiceDetailDrawer.vue'
import OrderInvoiceIssueDrawer from '../components/OrderInvoiceIssueDrawer.vue'
import OrderInvoiceRedDrawer from '../components/OrderInvoiceRedDrawer.vue'
import { saveBlob } from '../utils/csvExport'
import {
  INVOICE_STATUS_ISSUED,
  STATUS_OPTIONS,
  canIssue,
  invoiceStatusTagType,
  issueBlockedReason,
  money,
} from '../utils/orderInvoice'
import { redBlockedReason, redTagType, redTextOf } from '../utils/orderInvoiceRed'

const pageSize = 20
/** 「全部状态」占位：后端只认 0~3，其它值不传。 */
const ALL_STATUS = 9

const loading = ref(false)
const pageNo = ref(1)
const total = ref(0)
const rows = ref<OrderInvoiceRow[]>([])
const status = ref<number>(ALL_STATUS)
const keyword = ref('')
const range = ref<[string, string] | null>(null)
const summary = ref<OrderInvoiceSummary>({
  pendingCount: 0,
  pendingAmount: 0,
  issuedCount: 0,
  issuedAmount: 0,
  rejectedCount: 0,
  pendingRedCount: 0,
  redAmount: 0,
})

const issueVisible = ref(false)
const issueId = ref<number | null>(null)
const detailVisible = ref(false)
const detailId = ref<number | null>(null)
const redVisible = ref(false)
const redRow = ref<OrderInvoiceRow | null>(null)

onMounted(() => {
  void load()
})

function reload() {
  pageNo.value = 1
  void load()
}

function queryOf() {
  return {
    status: status.value === ALL_STATUS ? undefined : (status.value as OrderInvoiceStatus),
    from: range.value?.[0],
    to: range.value?.[1],
    keyword: keyword.value.trim() === '' ? undefined : keyword.value.trim(),
  }
}

async function load() {
  loading.value = true
  try {
    const [page, kpi] = await Promise.all([
      adminOrderInvoiceList({ ...queryOf(), pageNo: pageNo.value, pageSize }),
      adminOrderInvoiceSummary({ from: range.value?.[0], to: range.value?.[1] }),
    ])
    rows.value = page.records
    total.value = page.total
    summary.value = kpi
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '开票台账加载失败')
  } finally {
    loading.value = false
  }
}

function openIssue(row: OrderInvoiceRow) {
  const blocked = issueBlockedReason(row.status)
  if (blocked !== '') {
    ElMessage.warning(blocked)
    return
  }
  issueId.value = row.id
  issueVisible.value = true
}

function openDetail(row: OrderInvoiceRow) {
  detailId.value = row.id
  detailVisible.value = true
}

function openRed(row: OrderInvoiceRow) {
  const blocked = redBlockedReason(row)
  if (blocked !== '') {
    ElMessage.warning(blocked)
    return
  }
  redRow.value = row
  redVisible.value = true
}

async function rejectRow(row: OrderInvoiceRow) {
  if (!canIssue(row.status)) {
    ElMessage.warning(issueBlockedReason(row.status))
    return
  }
  const prompt = await ElMessageBox.prompt(
    `驳回「${row.orderNo}」的 ${money(row.amount)} 元开票申请后，买家可按当前净额重新申请。请填驳回原因：`,
    '驳回开票申请',
    {
      confirmButtonText: '驳回',
      cancelButtonText: '取消',
      inputPlaceholder: '例如：抬头与税号不一致，请核对后重新申请',
      inputValidator: (value: string) => (value && value.trim().length >= 2 ? true : '驳回原因至少 2 个字'),
    },
  ).catch(() => null)
  if (!prompt) return
  const reason = prompt.value.trim()
  try {
    await adminOrderInvoiceReject(row.id, { reason })
    ElMessage.success(`已驳回 ${row.orderNo}`)
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '驳回失败')
  }
}

async function onChanged() {
  await load()
}

async function exportAll() {
  try {
    const file = await exportOrderInvoiceCsv(queryOf())
    saveBlob(file.blob, file.fileName || 'order-invoices.csv')
    ElMessage.success('已导出台账')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  }
}
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
  white-space: nowrap;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}
.kpi-card {
  padding: 12px 14px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
}
.kpi-label {
  font-size: 12px;
  color: #94a3b8;
}
.kpi-value {
  font-size: 22px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
  margin: 4px 0 2px;
}
.kpi-sub {
  font-size: 12px;
  color: #64748b;
  line-height: 1.6;
}
.block {
  margin-top: 14px;
}
.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.filter-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
}
.date-range {
  width: 232px;
}
.keyword {
  width: 208px;
}
.order-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
}
.title-line {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 220px;
}
.code {
  font-size: 11px;
  color: #94a3b8;
}
.muted {
  color: #94a3b8;
}
.red-text {
  font-size: 11px;
  color: #b45309;
  font-variant-numeric: tabular-nums;
}
.pager {
  margin-top: 10px;
  display: flex;
  justify-content: flex-end;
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
.footnote code {
  background: #f1f5f9;
  border-radius: 4px;
  padding: 0 4px;
}
</style>
