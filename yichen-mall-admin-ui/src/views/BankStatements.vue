<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>银行对账</h1>
        <p>
          导入银行流水后与账内资金流水<strong>逐笔勾对</strong>，出具 ERP 标准的<strong>银行存款余额调节表</strong>：
          银有账无 / 账有银无各自从本侧期末里减掉，差额为 0 才能定稿。定稿只是「认了这一期」，
          <strong>不会回写账户余额</strong>——账户余额仍由付款 / 费用 / 转账 / 回款四来源算出。
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Upload" @click="openUpload">导入对账单</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">对账批次</div>
          <div class="kpi-value">{{ totals.batchCount }}</div>
          <div class="kpi-sub">含已定稿 · 已定稿不算作废</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">未定稿批次</div>
          <div class="kpi-value">{{ totals.openCount }}</div>
          <div class="kpi-sub">定稿要求差额为 0</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">待勾对行数</div>
          <div class="kpi-value">{{ totals.pendingLines }}</div>
          <div class="kpi-sub">所有未定稿批次的未勾行合计</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">最近一期差额</div>
          <div class="kpi-value" :class="`tone-${bankVarianceTone(totals.latestVariance)}`">
            {{ bankVarianceText(totals.latestVariance) }}
          </div>
          <div class="kpi-sub">
            {{ totals.latestBatchNo ? `最近一期 ${totals.latestBatchNo}` : '还没有导入过对账单' }}
          </div>
        </div>
      </div>

      <el-alert
        v-if="totals.latestVariance !== null && bankVarianceTone(totals.latestVariance) !== 'zero'"
        class="banner"
        type="warning"
        :closable="false"
        show-icon
        :title="`最近一期仍有差额 ${bankVarianceText(totals.latestVariance)}：差额分两类——银有账无（银行记了、账内没记）与账有银无（账内记了、银行还没做）；查清后才能定稿`"
      />
      <el-alert
        v-else-if="totals.batchCount > 0"
        class="banner"
        type="success"
        :closable="false"
        show-icon
        :title="`最近一期已平（${totals.latestBatchNo}）：差额为 0 即可定稿，定稿后勾对冻结、取消定稿才能改`"
      />

      <section class="block">
        <div class="block-head">
          <span class="block-title">对账批次</span>
          <span class="filter-bar">
            <el-date-picker
              v-model="range"
              type="daterange"
              size="small"
              value-format="YYYY-MM-DD"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              range-separator="→"
              class="date-range"
              @change="reload"
            />
            <el-select v-model="accountId" size="small" class="account" placeholder="账户" @change="reload">
              <el-option label="全部账户" :value="0" />
              <el-option v-for="item in accounts" :key="item.id" :label="item.name" :value="item.id" />
            </el-select>
            <el-select v-model="status" size="small" class="status" @change="reload">
              <el-option label="全部状态" :value="ALL_STATUS" />
              <el-option label="对账中" :value="BANK_STATUS_OPEN" />
              <el-option label="已定稿" :value="BANK_STATUS_SETTLED" />
            </el-select>
          </span>
        </div>

        <el-table :data="rows" row-key="id" size="small" empty-text="还没有导入过对账单">
          <el-table-column label="批次号" width="160">
            <template #default="{ row }">
              <div class="account-cell">
                <span class="yc-mono">{{ row.batchNo }}</span>
                <span class="muted code">{{ row.createdBy || '—' }} · {{ formatTime(row.createdAt).slice(5) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="账户" min-width="140">
            <template #default="{ row }">
              <div class="account-cell">
                <span>{{ row.accountName || '（已删账户）' }}</span>
                <span v-if="row.accountCode" class="yc-mono code">{{ row.accountCode }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="区间" width="188">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.periodFrom }} → {{ row.periodTo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="勾对进度" width="84" align="right">
            <template #default="{ row }">
              <span :class="{ muted: row.matchedCount === 0 }">{{ matchedProgressText(row.matchedCount, row.lineCount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="银行期末" width="104" align="right">
            <template #default="{ row }">
              {{ row.statementBalance === null ? '—' : formatMoney(row.statementBalance) }}
            </template>
          </el-table-column>
          <el-table-column label="状态" width="84">
            <template #default="{ row }">
              <el-tag size="small" effect="light" :type="bankStatusTagType(row.status)">{{ row.statusLabel }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="备注" min-width="88">
            <template #default="{ row }"><span class="muted">{{ row.remark || '—' }}</span></template>
          </el-table-column>
          <el-table-column label="操作" width="144" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as BankStatementRow)">对账</el-button>
              <el-button link @click="exportRow(row as BankStatementRow)">导出</el-button>
              <el-button
                link
                type="danger"
                :disabled="deleteBlockedReason(row as BankStatementRow, row.matchedCount) !== ''"
                :title="deleteBlockedReason(row as BankStatementRow, row.matchedCount)"
                @click="removeRow(row as BankStatementRow)"
              >
                删除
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
          <strong>不写第二套余额</strong>：调节表左（银行）取导入的期末余额，右（账面）取「资金账户 → 资金日记账」的区间期末，
          五个数都能逐项对上；余额本身仍由付款 / 费用 / 转账 / 回款四来源算出，<strong>对账单不会反写账户余额</strong>。
        </p>
        <p>
          <strong>两个净额都从本侧减</strong>：银有账无与账有银无都是「只有一边记了」的影响，
          各自从本侧期末里减掉之后两边才可比；账内已记 300 付款、银行还没扣，体现为「账有银无 = −300」，调整后账面因此变大。
        </p>
        <p>
          <strong>勾对是 1:1 且全局唯一</strong>：一笔账内流水只能被一个批次的一行勾上，同一银行行也只能勾一笔；
          自动勾对只认「同账户 / 同方向 / 同金额 / 日期差 ≤3 天 / 候选唯一」，多候选留手工，不猜。
        </p>
        <p>
          <strong>定稿冻结不改余额</strong>：定稿要求填了银行期末余额且差额为 0；定稿后勾对冻结，
          要改先取消定稿——取消不改任何账内数据。
        </p>
      </div>
    </div>

    <BankStatementUploadDrawer v-model="uploadVisible" @saved="onSaved" />
    <BankStatementDetailDrawer v-model="detailVisible" :statement-id="detailId" @changed="load" />
  </div>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Upload } from '@element-plus/icons-vue'
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import {
  adminBankStatementDelete,
  adminBankStatementList,
  adminPaymentAccountList,
  exportBankStatementCsv,
  type BankStatementRow,
  type BankStatementTotals,
  type PaymentAccountRow,
} from '../api'
import BankStatementUploadDrawer from '../components/BankStatementUploadDrawer.vue'
import BankStatementDetailDrawer from '../components/BankStatementDetailDrawer.vue'
import {
  BANK_STATUS_OPEN,
  BANK_STATUS_SETTLED,
  bankStatusTagType,
  bankVarianceText,
  bankVarianceTone,
  deleteBlockedReason,
  matchedProgressText,
} from '../utils/bankStatement'
import { saveBlob } from '../utils/csvExport'
import { formatMoney } from '../utils/purchaseAmount'

const pageSize = 20
/** 「全部」占位值：后端把 1/2 以外的状态归一成不筛。 */
const ALL_STATUS = 9

const route = useRoute()
const loading = ref(false)
const pageNo = ref(1)
const total = ref(0)
const rows = ref<BankStatementRow[]>([])
const accountId = ref(0)
const status = ref<number>(ALL_STATUS)
const range = ref<[string, string] | null>(null)
const accounts = ref<PaymentAccountRow[]>([])
const totals = ref<BankStatementTotals>({
  batchCount: 0,
  openCount: 0,
  pendingLines: 0,
  latestBatchNo: null,
  latestVariance: null,
})

const uploadVisible = ref(false)
const detailVisible = ref(false)
const detailId = ref<number | null>(null)

onMounted(async () => {
  // 账户页「银行对账」带 accountId 进来时直接筛到该账户
  const fromQuery = Number(route.query.accountId)
  if (Number.isFinite(fromQuery) && fromQuery > 0) accountId.value = fromQuery
  await loadAccounts()
  void load()
})

function reload() {
  pageNo.value = 1
  void load()
}

async function loadAccounts() {
  try {
    // 筛选要能查到「曾经对过账但后来停用」的账户，所以不带 status
    const data = await adminPaymentAccountList({ pageSize: 100 })
    accounts.value = data.rows
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户列表加载失败')
    accounts.value = []
  }
}

async function load() {
  loading.value = true
  try {
    const data = await adminBankStatementList({
      // 0 是「全部账户」占位，不能当 id 传（后端会把 0 当真实 id 查空）
      accountId: accountId.value === 0 ? undefined : accountId.value,
      status: status.value === ALL_STATUS ? undefined : status.value,
      from: range.value?.[0],
      to: range.value?.[1],
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = data.rows
    total.value = data.total
    totals.value = data.totals
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '对账批次加载失败')
  } finally {
    loading.value = false
  }
}

function openUpload() {
  uploadVisible.value = true
}

function openDetail(row: BankStatementRow) {
  detailId.value = row.id
  detailVisible.value = true
}

async function onSaved() {
  pageNo.value = 1
  await load()
}

async function removeRow(row: BankStatementRow) {
  const blocked = deleteBlockedReason(row, row.matchedCount)
  if (blocked !== '') {
    ElMessage.warning(blocked)
    return
  }
  try {
    await ElMessageBox.confirm(
      `删除对账批次「${row.batchNo}」会连它的 ${row.lineCount} 行银行流水一起删掉（不删任何账内流水）。`,
      '删除批次',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await adminBankStatementDelete(row.id)
    ElMessage.success(`已删除 ${row.batchNo}`)
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '删除失败')
  }
}

async function exportRow(row: BankStatementRow) {
  try {
    const file = await exportBankStatementCsv(row.id)
    saveBlob(file.blob, file.fileName || `bank-statement-${row.batchNo}.csv`)
    ElMessage.success(`已导出 ${row.batchNo}`)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  }
}

function formatTime(value: string | null | undefined): string {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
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
  grid-template-columns: repeat(4, minmax(0, 1fr));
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
.account {
  width: 140px;
}
.status {
  width: 104px;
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
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
}
.tone-zero {
  color: #15803d;
}
.tone-minus {
  color: #b91c1c;
}
.tone-none {
  color: #94a3b8;
}
.muted {
  color: #94a3b8;
}
.footnote {
  margin-top: 16px;
  font-size: 12px;
  line-height: 1.8;
  color: #64748b;
}
.footnote p {
  margin: 4px 0;
}
.footnote strong {
  color: #334155;
}
</style>
