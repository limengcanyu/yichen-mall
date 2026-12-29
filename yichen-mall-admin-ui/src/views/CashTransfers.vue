<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>账户转账</h1>
        <p>
          账户之间搬钱：微信提现到银行、取现、存现。一张单同时记<strong>转出腿与转入腿</strong>，
          余额 = 期初 + 回款 − 付款 − 费用 <strong>+ 转入 − 转出</strong>。
          搬钱只改变「钱在哪个账户」，<strong>不改变余额合计</strong>（Σ转入 = Σ转出）。
          <strong>撤销只改状态</strong>：不删行、不写反向流水，两侧余额自动回补
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Switch" @click="openCreate">登记转账</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">区间转出 = 转入（{{ rangeLabel }}）</div>
          <div class="kpi-value">{{ formatBalance(totals.turnedOut) }}</div>
          <div class="kpi-sub">
            {{ totals.from && totals.to ? `${totals.from} ~ ${totals.to}` : '按筛选区间' }} · 只算未撤销的单
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">有效转账笔数</div>
          <div class="kpi-value">{{ totals.transferCount }}</div>
          <div class="kpi-sub">双边等额 · 不改余额合计</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">已撤销笔数</div>
          <div class="kpi-value muted">{{ totals.voidedCount }}</div>
          <div class="kpi-sub">行内可见撤销原因 · 不计入合计</div>
        </div>
      </div>

      <el-alert
        v-if="mismatch"
        class="banner"
        type="error"
        :closable="false"
        show-icon
        :title="mismatch"
      />
      <el-alert
        v-else
        class="banner"
        type="success"
        :closable="false"
        show-icon
        :title="`区间恒等式成立：转入 = 转出 = ${formatBalance(totals.turnedIn)}，搬钱没有改变余额合计`"
      />

      <section class="block">
        <div class="block-head">
          <span class="block-title">转账明细</span>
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
              <el-option
                v-for="item in accounts"
                :key="item.id"
                :label="item.name"
                :value="item.id"
              />
            </el-select>
            <el-select v-model="status" size="small" class="status" @change="reload">
              <el-option label="全部状态" :value="ALL_STATUS" />
              <el-option label="有效" :value="TRANSFER_STATUS_ACTIVE" />
              <el-option label="已撤销" :value="TRANSFER_STATUS_VOIDED" />
            </el-select>
            <el-input
              v-model="keyword"
              size="small"
              placeholder="单号 / 经办人 / 备注"
              clearable
              maxlength="32"
              class="search-input"
              @keyup.enter="reload"
              @clear="reload"
            >
              <template #append>
                <el-button :icon="Search" @click="reload" />
              </template>
            </el-input>
          </span>
        </div>

        <el-table :data="rows" row-key="id" size="small" empty-text="这段区间没有转账">
          <el-table-column label="转账单号" width="148">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.transferNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="方向（转出 → 转入）" min-width="240">
            <template #default="{ row }">
              <span class="pair">
                <span :class="{ 'voided-text': row.status === TRANSFER_STATUS_VOIDED }">
                  {{ row.fromAccountName || '（已删）' }}
                </span>
                <span class="arrow">→</span>
                <span :class="{ 'voided-text': row.status === TRANSFER_STATUS_VOIDED }">
                  {{ row.toAccountName || '（已删）' }}
                </span>
              </span>
            </template>
          </el-table-column>
          <el-table-column label="金额" width="104" align="right">
            <template #default="{ row }">
              <span :class="{ 'voided-text': row.status === TRANSFER_STATUS_VOIDED }">
                {{ formatBalance(row.amount) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="转账日期" width="96">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.transferDate || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="经办人" width="84">
            <template #default="{ row }">{{ row.handler || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="76">
            <template #default="{ row }">
              <el-tag size="small" effect="light" :type="transferStatusTagType(row.status)">
                {{ row.statusLabel }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="备注 / 撤销原因" min-width="168">
            <template #default="{ row }">
              <span :class="{ up: row.status === TRANSFER_STATUS_VOIDED }">
                {{ transferRemarkText(row as CashTransferRow) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="60" align="right">
            <template #default="{ row }">
              <span class="ops">
                <el-button
                  link
                  type="danger"
                  :disabled="row.status === TRANSFER_STATUS_VOIDED"
                  @click="voidTransfer(row as CashTransferRow)"
                >
                  撤销
                </el-button>
              </span>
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
          <strong>搬钱不改全店金额</strong>：转入与转出是同一张单的两侧，所以区间内
          Σ转入 = Σ转出 恒成立，余额合计不受影响；撤销也同时回补两侧，不会出现「一边回了一边没回」。
        </p>
        <p>
          <strong>流水里能看到两支</strong>：资金账户详情的「资金流水」会为同一笔转账出两条
          （转出方一条流出、转入方一条流入），来源标签都是「账户调拨」，点进去是同一张单。
        </p>
        <p>
          <strong>账户名是快照</strong>：单里存的是登记当时的账户名，账户改名不回刷历史单（对账要看当时的凭证）；
          账户被删除时详情里对应余额显示为空，行仍保留。
        </p>
        <p>
          <strong>手续费不挂转账</strong>：提现手续费请单独登「费用支出」（科目选其他或物流），
          这样费用能按科目汇总，也不会污染转账的两侧等额关系。
        </p>
      </div>
    </div>

    <CashTransferDrawer v-model="drawerVisible" @saved="load" />
  </div>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Search, Switch } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'
import {
  adminCashTransferList,
  adminCashTransferVoid,
  adminPaymentAccountList,
  type CashTransferRow,
  type CashTransferTotals,
  type PaymentAccountRow,
} from '../api'
import CashTransferDrawer from '../components/CashTransferDrawer.vue'
import {
  TRANSFER_STATUS_ACTIVE,
  TRANSFER_STATUS_VOIDED,
  transferDefaultRange,
  transferRemarkText,
  transferSidesMismatch,
  transferStatusTagType,
} from '../utils/cashTransfer'
import { formatBalance } from '../utils/paymentAccount'

const pageSize = 20
/** 「全部」占位值：后端把非 0/1 的状态归一成不筛。 */
const ALL_STATUS = 9

const loading = ref(false)
const pageNo = ref(1)
const total = ref(0)
const rows = ref<CashTransferRow[]>([])
const keyword = ref('')
const accountId = ref(0)
const status = ref<number>(ALL_STATUS)
const range = ref<[string, string] | null>(null)
const accounts = ref<PaymentAccountRow[]>([])
const totals = ref<CashTransferTotals>({
  from: '',
  to: '',
  turnedOut: 0,
  turnedIn: 0,
  transferCount: 0,
  voidedCount: 0,
})

const drawerVisible = ref(false)

const rangeLabel = computed(() => {
  const from = (totals.value.from ?? '').trim()
  const to = (totals.value.to ?? '').trim()
  if (!from || !to) return '近 30 天'
  return from === to ? from : `${from} 起`
})

const mismatch = computed(() => transferSidesMismatch(totals.value))

onMounted(async () => {
  const span = transferDefaultRange(todayText())
  range.value = [span.from, span.to]
  await loadAccounts()
  void load()
})

function todayText(): string {
  const now = new Date()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${m}-${d}`
}

function reload() {
  pageNo.value = 1
  void load()
}

async function loadAccounts() {
  try {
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
    const text = keyword.value.trim()
    const data = await adminCashTransferList({
      from: range.value?.[0],
      to: range.value?.[1],
      keyword: text === '' ? undefined : text,
      // 选了具体账户就同时按转出、转入两侧过滤（后端是两个条件 AND 叠加，这里只用一侧语义）
      fromAccountId: accountId.value === 0 ? undefined : accountId.value,
      status: status.value === ALL_STATUS ? undefined : status.value,
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = data.rows
    total.value = data.total
    totals.value = data.totals
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '转账列表加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  drawerVisible.value = true
}

async function voidTransfer(row: CashTransferRow) {
  const reason = await askVoidReason(row)
  if (!reason) return
  try {
    await adminCashTransferVoid(row.id, reason)
    ElMessage.success('已撤销，两侧余额已回补')
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '撤销失败')
  }
}

async function askVoidReason(row: CashTransferRow): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(
      `撤销「${row.transferNo}」（${row.fromAccountName} → ${row.toAccountName} `
        + `${formatBalance(row.amount)}）后，这笔转账不再改变两侧账户余额，但行仍保留在列表里。请填写撤销原因。`,
      '撤销转账',
      {
        confirmButtonText: '确认撤销',
        cancelButtonText: '取消',
        inputPlaceholder: '撤销原因，最多 100 字',
        inputValidator: (value: string) => ((value ?? '').trim() ? true : '请填写撤销原因'),
        type: 'warning',
      },
    )
    const text = (result.value ?? '').trim()
    return text === '' ? null : text
  } catch {
    return null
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
.kpi-value.muted {
  color: #94a3b8;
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
.search-input {
  width: 200px;
}
.pair {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.arrow {
  color: #94a3b8;
}
.ops :deep(.el-button + .el-button) {
  margin-left: 6px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
}
.voided-text {
  color: #94a3b8;
  text-decoration: line-through;
}
.up {
  color: #b91c1c;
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
