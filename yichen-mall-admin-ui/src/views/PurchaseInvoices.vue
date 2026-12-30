<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>采购发票</h1>
        <p>
          登记供应商开来的发票，把票面金额<strong>逐张到货单匹配</strong>：待开票额 = 入库金额 − 该单已开票额。
          发票本身<strong>不改应付金额</strong>（仍按入库件数 × 成本价现算）、不碰库存，
          但开启「见票付款」的供应商<strong>必须按票冲销</strong>，所以台账同时给出每张票的「已付 / 未付 / 付款状态」。
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">登记发票</el-button>
        <el-button :icon="Download" @click="exportAll">导出</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">区间有效发票</div>
          <div class="kpi-value">{{ summary.invoiceCount }}</div>
          <div class="kpi-sub">按开票日期统计 · 已作废不计</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">区间不含税合计</div>
          <div class="kpi-value">{{ formatMoney(summary.amount) }}</div>
          <div class="kpi-sub">税额 {{ formatMoney(summary.taxAmount) }} · 价税 {{ formatMoney(summary.totalAmount) }}</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">当前待开票</div>
          <div class="kpi-value">{{ formatMoney(summary.openReceiptAmount) }}</div>
          <div class="kpi-sub">
            {{ summary.openReceiptCount }} 张到货单 · 存量口径，不受日期筛选
            <template v-if="summary.pendingCostCount > 0"> · {{ summary.pendingCostCount }} 张金额待补</template>
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">区间已红冲</div>
          <div class="kpi-value" :class="{ 'tone-plus': summary.redAmount > 0 }">
            {{ formatMoney(summary.redAmount) }}
          </div>
          <div class="kpi-sub">{{ summary.redCount }} 笔红字发票 · 按红冲日期归集</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">区间净票额</div>
          <div class="kpi-value">{{ formatMoney(summary.netAmount) }}</div>
          <div class="kpi-sub">不含税合计 − 已红冲 · 与税控口径对齐</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">三单价差</div>
          <div class="kpi-value" :class="`tone-${diffTone(summary.diffAmount)}`">{{ diffText(summary.diffAmount) }}</div>
          <div class="kpi-sub">{{ summary.diffReceiptCount }} 张到货单累计开票 ≠ 入库（超开为正、欠开为负）</div>
        </div>
      </div>

      <el-alert
        v-if="summary.pendingCostCount > 0"
        class="banner"
        type="warning"
        :closable="false"
        show-icon
        :title="`有 ${summary.pendingCostCount} 张到货单的入库明细缺成本价，金额待补，暂不能开票：先维护成本价，金额算出来才能开`"
      />

      <section class="block">
        <div class="block-head">
          <span class="block-title">发票台账</span>
          <span class="filter-bar">
            <el-date-picker
              v-model="range"
              type="daterange"
              size="small"
              value-format="YYYY-MM-DD"
              start-placeholder="开票起始"
              end-placeholder="开票截止"
              range-separator="→"
              class="date-range"
              @change="reload"
            />
            <el-select v-model="supplierId" size="small" class="supplier" placeholder="供应商" @change="reload">
              <el-option label="全部供应商" :value="0" />
              <el-option v-for="item in suppliers" :key="item.id" :label="item.name" :value="item.id" />
            </el-select>
            <el-select v-model="status" size="small" class="status" @change="reload">
              <el-option label="全部状态" :value="ALL_STATUS" />
              <el-option label="有效" :value="INVOICE_STATUS_ACTIVE" />
              <el-option label="已作废" :value="INVOICE_STATUS_VOIDED" />
            </el-select>
            <el-input
              v-model="keyword"
              size="small"
              class="keyword"
              placeholder="发票号 / 供应商"
              clearable
              maxlength="32"
              @keyup.enter="reload"
              @clear="reload"
            />
            <el-button size="small" :icon="Search" @click="reload">查询</el-button>
          </span>
        </div>

        <el-table :data="rows" row-key="id" size="small" empty-text="还没有登记过发票">
          <el-table-column label="发票号" min-width="148">
            <template #default="{ row }">
              <div class="account-cell">
                <span class="yc-mono">{{ row.invoiceNo }}</span>
                <span class="muted code">{{ row.supplierName || '—' }} · {{ row.createdBy || '—' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="开票日期" width="96">
            <template #default="{ row }"><span class="yc-mono">{{ row.invoiceDate }}</span></template>
          </el-table-column>
          <el-table-column label="不含税" width="96" align="right">
            <template #default="{ row }">
              {{ formatMoney(row.amount) }}
              <div v-if="row.redAmount > 0" class="sub-line red">已冲 {{ formatMoney(row.redAmount) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="税额" width="96" align="right">
            <template #default="{ row }">
              {{ formatMoney(row.taxAmount) }}
              <div class="muted sub-line">税率 {{ row.taxRate }}%</div>
            </template>
          </el-table-column>
          <el-table-column label="价税合计" width="100" align="right">
            <template #default="{ row }"><strong>{{ formatMoney(row.totalAmount) }}</strong></template>
          </el-table-column>
          <el-table-column label="已付 · 未付" width="116" align="right">
            <template #default="{ row }">
              <div>{{ formatMoney(row.paidAmount) }}</div>
              <div class="sub-line" :class="{ muted: row.unpaidAmount === 0 }">
                未付 {{ formatMoney(row.unpaidAmount) }}
              </div>
              <div v-if="row.overPaid > 0" class="sub-line red">超付 {{ formatMoney(row.overPaid) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="到货单" width="60" align="right">
            <template #default="{ row }"><span :class="{ muted: row.itemCount === 0 }">{{ row.itemCount }}</span></template>
          </el-table-column>
          <el-table-column label="付款" width="80">
            <template #default="{ row }">
              <el-tag size="small" effect="light" :type="invoicePayTagType(row.payStatus)">
                {{ row.payStatusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="红冲" width="80">
            <template #default="{ row }">
              <el-tag v-if="row.redStatus !== RED_NONE" size="small" effect="light" :type="redStatusTagType(row.redStatus)">
                {{ row.redStatusLabel }}
              </el-tag>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="74">
            <template #default="{ row }">
              <el-tag size="small" effect="light" :type="invoiceStatusTagType(row.status)">{{ row.statusLabel }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="148" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as PurchaseInvoiceRow)">详情</el-button>
              <el-button
                link
                type="warning"
                :disabled="redBlockedReason(row as PurchaseInvoiceRow) !== ''"
                :title="redBlockedReason(row as PurchaseInvoiceRow)"
                @click="openRed(row as PurchaseInvoiceRow)"
              >
                红冲
              </el-button>
              <el-button
                link
                type="danger"
                :disabled="voidBlockedReason(row.status) !== ''"
                :title="voidBlockedReason(row.status)"
                @click="voidRow(row as PurchaseInvoiceRow)"
              >
                作废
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
          <strong>不改应付</strong>：应付金额永远是「入库件数 × 下单快照成本价」（M61）。
          <strong>已付只认有效付款单</strong>：撤销付款会自动回落；历史无票付款不计入任何票，
          所以可能出现「未付合计 &gt; 应付 − 已付」——这是「没按票付的钱」，看应付台账才对。
        </p>
        <p>
          <strong>一单可分多次开</strong>：待开票额 = 入库金额 − 该单其它有效发票已开，允许 1 分容差；
          超开一律拒绝并给出剩余可开额，金额待补（缺成本价）的到货单先不许开。
        </p>
        <p>
          <strong>作废只置状态</strong>：作废不改明细、不删行，待开票额随 <code>status = 1</code> 过滤自动回落，
          同号可重新登记；发票金额是快照，之后改成本价不回刷历史票。
        </p>
        <p>
          <strong>红冲按行冲（M82）</strong>：红字发票必须逐行指定到货单与金额，行额不超「本行开票 − 已红冲」；
          红冲后「有效票已开额」自动降为净额 —— 可开票额度恢复、见票付款上限随之下降，
          已付超过净票额的部分留在台账上作「超付」提示（付款不因红冲回退）。
        </p>
      </div>
    </div>

    <PurchaseInvoiceCreateDrawer v-model="createVisible" @saved="onSaved" />
    <PurchaseInvoiceDetailDrawer
      v-model="detailVisible"
      :invoice-id="detailId"
      @changed="load"
      @red="onDetailRed"
    />
    <PurchaseInvoiceRedDrawer v-model="redVisible" :invoice-id="redId" @saved="onSaved" />
  </div>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Plus, Refresh, Search } from '@element-plus/icons-vue'
import { onMounted, ref } from 'vue'
import {
  adminPurchaseInvoiceList,
  adminPurchaseInvoiceSummary,
  adminPurchaseInvoiceVoid,
  adminSuppliers,
  exportPurchaseInvoiceCsv,
  type PurchaseInvoiceRow,
  type PurchaseInvoiceSummary,
  type SupplierRow,
} from '../api'
import PurchaseInvoiceCreateDrawer from '../components/PurchaseInvoiceCreateDrawer.vue'
import PurchaseInvoiceDetailDrawer from '../components/PurchaseInvoiceDetailDrawer.vue'
import PurchaseInvoiceRedDrawer from '../components/PurchaseInvoiceRedDrawer.vue'
import {
  INVOICE_STATUS_ACTIVE,
  INVOICE_STATUS_VOIDED,
  diffText,
  diffTone,
  invoicePayTagType,
  invoiceStatusTagType,
  voidBlockedReason,
} from '../utils/purchaseInvoice'
import { RED_NONE, redBlockedReason, redStatusTagType } from '../utils/purchaseInvoiceRed'
import { saveBlob } from '../utils/csvExport'
import { formatMoney } from '../utils/purchaseAmount'

const pageSize = 20
/** 「全部状态」占位：后端只认 1 / 2，其它值不传。 */
const ALL_STATUS = 9

const loading = ref(false)
const pageNo = ref(1)
const total = ref(0)
const rows = ref<PurchaseInvoiceRow[]>([])
const supplierId = ref(0)
const status = ref<number>(ALL_STATUS)
const keyword = ref('')
const range = ref<[string, string] | null>(null)
const suppliers = ref<SupplierRow[]>([])
const summary = ref<PurchaseInvoiceSummary>({
  invoiceCount: 0,
  amount: 0,
  taxAmount: 0,
  totalAmount: 0,
  receiptCount: 0,
  openReceiptCount: 0,
  openReceiptAmount: 0,
  pendingCostCount: 0,
  diffReceiptCount: 0,
  diffAmount: 0,
  redCount: 0,
  redAmount: 0,
  netAmount: 0,
})

const createVisible = ref(false)
const detailVisible = ref(false)
const detailId = ref<number | null>(null)
const redVisible = ref(false)
const redId = ref<number | null>(null)

onMounted(async () => {
  await loadSuppliers()
  void load()
})

function reload() {
  pageNo.value = 1
  void load()
}

function queryOf() {
  return {
    supplierId: supplierId.value === 0 ? undefined : supplierId.value,
    status: status.value === ALL_STATUS ? undefined : status.value,
    from: range.value?.[0],
    to: range.value?.[1],
    keyword: keyword.value.trim() === '' ? undefined : keyword.value.trim(),
  }
}

async function loadSuppliers() {
  try {
    const data = await adminSuppliers({ pageSize: 100 })
    suppliers.value = data.records
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '供应商列表加载失败')
    suppliers.value = []
  }
}

async function load() {
  loading.value = true
  try {
    const [page, summaryData] = await Promise.all([
      adminPurchaseInvoiceList({ ...queryOf(), pageNo: pageNo.value, pageSize }),
      adminPurchaseInvoiceSummary({ from: range.value?.[0], to: range.value?.[1] }),
    ])
    rows.value = page.records
    total.value = page.total
    summary.value = summaryData
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '发票台账加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  createVisible.value = true
}

function openDetail(row: PurchaseInvoiceRow) {
  detailId.value = row.id
  detailVisible.value = true
}

function openRed(row: PurchaseInvoiceRow) {
  const blocked = redBlockedReason(row)
  if (blocked !== '') {
    ElMessage.warning(blocked)
    return
  }
  redId.value = row.id
  redVisible.value = true
}

/** 详情抽屉里点了「红冲」：先收起详情再开红冲抽屉（两个抽屉不叠在一起）。 */
function onDetailRed(invoiceId: number) {
  detailVisible.value = false
  redId.value = invoiceId
  redVisible.value = true
}

async function onSaved() {
  pageNo.value = 1
  await load()
}

/** 弹作废原因输入框：取消返回 null，确认返回 trim 后的原因。 */
async function promptVoidReason(message: string): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(message, '作废发票', {
      confirmButtonText: '作废',
      cancelButtonText: '取消',
      inputPlaceholder: '例如：发票号开错，供应商重开',
      inputValidator: (value: string) => (value && value.trim() !== '' ? true : '请填写作废原因'),
    })
    return result.value.trim()
  } catch {
    return null
  }
}

async function voidRow(row: PurchaseInvoiceRow) {
  const blocked = voidBlockedReason(row.status)
  if (blocked !== '') {
    ElMessage.warning(blocked)
    return
  }
  const reason = await promptVoidReason(
    `作废「${row.invoiceNo}」后，它占用的待开票额度会自动释放（明细保留、可重新登记同号）。请填作废原因：`,
  )
  if (reason === null) return
  try {
    await adminPurchaseInvoiceVoid(row.id, { reason })
    ElMessage.success(`已作废 ${row.invoiceNo}`)
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '作废失败')
  }
}

async function exportAll() {
  try {
    const file = await exportPurchaseInvoiceCsv(queryOf())
    saveBlob(file.blob, file.fileName || 'purchase-invoices.csv')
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
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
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
.banner {
  margin-top: 12px;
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
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}
.filter-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
}
.date-range {
  width: 236px;
}
.supplier {
  width: 150px;
}
.status {
  width: 104px;
}
.keyword {
  width: 168px;
}
.account-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
}
.code {
  font-size: 11px;
  color: #94a3b8;
}
.sub-line {
  font-size: 11px;
  color: #64748b;
  line-height: 1.5;
}
.sub-line.muted {
  color: #cbd5e1;
}
.sub-line.red {
  color: #b45309;
}
.pager {
  margin-top: 10px;
  display: flex;
  justify-content: flex-end;
}
.tone-zero {
  color: #64748b;
}
.tone-plus {
  color: #b91c1c;
}
.tone-minus {
  color: #b45309;
}
.tone-none {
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
.footnote code {
  background: #f1f5f9;
  border-radius: 4px;
  padding: 0 4px;
}
</style>
