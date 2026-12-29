<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>期末结账</h1>
        <p>
          按区间把资金账户的<strong>期初 / 流入 / 流出 / 期末</strong>冻结成快照，并<strong>锁住这些日期</strong>：
          已结账的付款、费用、转账不能再登记。快照<strong>永不回写</strong>，结账后才发生的跨期退款
          只体现为「差异 = 快照期末 − 实时期末」，本页只提示、不自动调整。
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Lock" @click="openCreate">期末结账</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">已结账期数</div>
          <div class="kpi-value">{{ totals.closedCount }}</div>
          <div class="kpi-sub">
            已重开 {{ totals.reopenedCount }} 期 · 重开的不锁账、不做锚点
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">已结账覆盖截止日</div>
          <div class="kpi-value">{{ totals.closedUntil || '未结账' }}</div>
          <div class="kpi-sub">
            {{ totals.latestCloseNo ? `最近一期 ${totals.latestCloseNo}` : '还没有结过账' }}
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">最近一期差异合计</div>
          <div class="kpi-value" :class="`tone-${varianceTone(totals.latestVariance)}`">
            {{ varianceText(totals.latestVariance) }}
          </div>
          <div class="kpi-sub">快照期末 − 实时期末 · 跨期退款为正</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">最近一期账户数</div>
          <div class="kpi-value">{{ totals.latestAccountCount }}</div>
          <div class="kpi-sub">「全部账户」= 建单时的启用账户数</div>
        </div>
      </div>

      <el-alert
        v-if="totals.latestVariance && varianceTone(totals.latestVariance) !== 'zero'"
        class="banner"
        type="warning"
        :closable="false"
        show-icon
        :title="`最近一期出现跨期差异 ${varianceText(totals.latestVariance)}：快照不回写，差异只提示，建议点开详情核对是哪几笔跨期退款`"
      />
      <el-alert
        v-else-if="totals.closedCount > 0"
        class="banner"
        type="success"
        :closable="false"
        show-icon
        :title="`已结账至 ${totals.closedUntil}：这些日期内的付款 / 费用 / 转账已锁定，回款归户遇到锁账只跳过并告警`"
      />

      <section class="block">
        <div class="block-head">
          <span class="block-title">结账批次</span>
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
              <el-option label="已结账" :value="CLOSE_STATUS_CLOSED" />
              <el-option label="已重开" :value="CLOSE_STATUS_REOPENED" />
            </el-select>
          </span>
        </div>

        <el-table :data="rows" row-key="id" size="small" empty-text="这段区间没有结过账">
          <el-table-column label="结账单号" width="152">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.closeNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="区间（两端都含）" width="196">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.periodFrom }} → {{ row.periodTo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="范围" width="92">
            <template #default="{ row }">{{ row.scopeLabel }}</template>
          </el-table-column>
          <el-table-column label="账户数" width="76" align="right">
            <template #default="{ row }">{{ row.accountCount }}</template>
          </el-table-column>
          <el-table-column label="结账人" width="88">
            <template #default="{ row }">{{ row.createdBy || '—' }}</template>
          </el-table-column>
          <el-table-column label="结账时间" width="136">
            <template #default="{ row }">
              <span class="yc-mono">{{ formatTime(row.createdAt) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="84">
            <template #default="{ row }">
              <el-tag size="small" effect="light" :type="closeStatusTagType(row.status)">
                {{ row.statusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="备注 / 反结账原因" min-width="150">
            <template #default="{ row }">
              <span :class="{ muted: row.status === CLOSE_STATUS_REOPENED }">
                {{ row.status === CLOSE_STATUS_REOPENED ? `反结账：${row.reopenReason || '—'}` : (row.remark || '—') }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="104" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as AccountCloseRow)">详情</el-button>
              <el-button link @click="exportRow(row as AccountCloseRow)">导出</el-button>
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
          <strong>结账不写第二套口径</strong>：快照的期初 / 流入 / 流出 / 期末就取自日记账同一份逐日聚合，
          五来源分项（回款净额、付款、费用、转入、转出）也在详情里，能逐项对上「这个数是怎么来的」。
        </p>
        <p>
          <strong>锁账不阻断交易</strong>：付款 / 费用 / 转账落在已结账日期会被拒（提示先反结账或改日期）；
          回款归户遇到锁账只<strong>跳过并告警</strong>，钱留在「未归户」，人工反结账后再归——不为了锁账把回款丢掉。
        </p>
        <p>
          <strong>只剥最后一期</strong>：反结账要求该账户没有更晚的已结账区间（否则历史会出现「中间挖空」），
          原因必填 ≤100 字，明细不删留痕；重开的那期不再锁定、也不再作为日记账锚点。
        </p>
        <p>
          <strong>只结资金账</strong>：这里冻结的是资金账户口径（不含库存、不含应收应付），
          也不做损益结转与科目凭证——那属于会计总账的范畴。
        </p>
      </div>
    </div>

    <AccountCloseDrawer v-model="drawerVisible" @saved="onSaved" />
    <AccountCloseDetailDrawer
      v-model="detailVisible"
      :close-id="detailId"
      @changed="load"
    />
  </div>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Lock, Refresh } from '@element-plus/icons-vue'
import { onMounted, ref } from 'vue'
import {
  adminAccountCloseList,
  adminPaymentAccountList,
  exportAccountCloseCsv,
  type AccountCloseRow,
  type AccountCloseTotals,
  type PaymentAccountRow,
} from '../api'
import AccountCloseDrawer from '../components/AccountCloseDrawer.vue'
import AccountCloseDetailDrawer from '../components/AccountCloseDetailDrawer.vue'
import {
  CLOSE_STATUS_CLOSED,
  CLOSE_STATUS_REOPENED,
  closeStatusTagType,
  varianceText,
  varianceTone,
} from '../utils/accountClose'
import { saveBlob } from '../utils/csvExport'

const pageSize = 20
/** 「全部」占位值：后端把 1/2 以外的状态归一成不筛。 */
const ALL_STATUS = 9

const loading = ref(false)
const pageNo = ref(1)
const total = ref(0)
const rows = ref<AccountCloseRow[]>([])
const accountId = ref(0)
const status = ref<number>(ALL_STATUS)
const range = ref<[string, string] | null>(null)
const accounts = ref<PaymentAccountRow[]>([])
const totals = ref<AccountCloseTotals>({
  closedCount: 0,
  reopenedCount: 0,
  closedUntil: null,
  latestCloseNo: null,
  latestAccountCount: 0,
  latestVariance: 0,
})

const drawerVisible = ref(false)
const detailVisible = ref(false)
const detailId = ref<number | null>(null)

onMounted(async () => {
  await loadAccounts()
  void load()
})

function reload() {
  pageNo.value = 1
  void load()
}

async function loadAccounts() {
  try {
    // 筛选要能查到「曾经结过账但后来停用」的账户，所以不带 status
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
    const data = await adminAccountCloseList({
      from: range.value?.[0],
      to: range.value?.[1],
      accountId: accountId.value === 0 ? undefined : accountId.value,
      status: status.value === ALL_STATUS ? undefined : status.value,
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = data.rows
    total.value = data.total
    totals.value = data.totals
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '结账批次加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  drawerVisible.value = true
}

function openDetail(row: AccountCloseRow) {
  detailId.value = row.id
  detailVisible.value = true
}

async function onSaved() {
  pageNo.value = 1
  await load()
}

async function exportRow(row: AccountCloseRow) {
  try {
    const file = await exportAccountCloseCsv(row.id)
    saveBlob(file.blob, file.fileName || `account-close-${row.closeNo}.csv`)
    ElMessage.success(`已导出 ${row.closeNo}`)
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
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
}
.tone-zero {
  color: #15803d;
}
.tone-plus {
  color: #b45309;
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
