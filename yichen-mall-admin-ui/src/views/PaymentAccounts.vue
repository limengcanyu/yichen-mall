<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>资金账户</h1>
        <p>
          应付台账回答「欠了多久」，这一页回答<strong>钱从哪个账户出</strong>。账户是主数据，
          余额<strong>不落库、现算</strong>（期初 − 有效付款合计），撤销付款自动回加；
          登记付款时可以选账户，<strong>不选就是「未指定账户」</strong>，不计入任何账户余额，
          页面用「全店已付累计 − 账户已付合计」把没归户的部分摊在明面上
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">新建账户</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">账户数</div>
          <div class="kpi-value">{{ totals.accountCount }}</div>
          <div class="kpi-sub">
            启用 {{ totals.enabledCount }} · 停用 {{ totals.accountCount - totals.enabledCount }}
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">余额合计</div>
          <div class="kpi-value" :class="{ up: totals.balanceTotal < 0 }">
            {{ formatBalance(totals.balanceTotal) }}
          </div>
          <div class="kpi-sub">期初合计 − 账户已付合计（付超了会出现负数）</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">账户已付合计</div>
          <div class="kpi-value paid">{{ formatBalance(totals.paidTotal) }}</div>
          <div class="kpi-sub">只算挂到账户上的有效付款</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">区间流出（{{ totals.label }}）</div>
          <div class="kpi-value">{{ formatBalance(totals.windowPaid) }}</div>
          <div class="kpi-sub">
            全店有效付款，含未归户
            <span v-if="gap > 0" class="up">· 未归户 {{ formatBalance(gap) }}</span>
          </div>
        </div>
      </div>

      <div v-if="gap > 0" class="banner">
        {{ unassignedHint(gap) }}：登记付款时选一个账户，这部分资金去向才能对上账。
      </div>

      <section class="block">
        <div class="block-head">
          <span class="block-title">账户列表</span>
          <span class="filter-bar">
            <el-radio-group v-model="days" size="small" @change="onDaysChange">
              <el-radio-button
                v-for="option in ACCOUNT_DAY_OPTIONS"
                :key="option"
                :value="option"
              >
                {{ daysLabel(option) }}
              </el-radio-button>
            </el-radio-group>
            <el-input
              v-model="keyword"
              size="small"
              placeholder="编码 / 名称"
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
            <el-select v-model="status" size="small" class="status-select" @change="reload">
              <el-option
                v-for="item in statusOptions"
                :key="String(item.value)"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
            <span class="muted">共 {{ total }} 个</span>
          </span>
        </div>

        <el-table
          :data="rows"
          row-key="id"
          size="small"
          empty-text="还没有账户，先建一个吧"
          class="clickable"
          @row-click="openDetail"
        >
          <el-table-column label="账户" min-width="176">
            <template #default="{ row }">
              <div class="name-line">
                <span class="strong">{{ row.name }}</span>
                <el-tag size="small" effect="plain">{{ row.typeLabel }}</el-tag>
                <el-tag size="small" :type="accountStatusTagType(row.status)" effect="light">
                  {{ row.statusLabel }}
                </el-tag>
              </div>
              <div class="sub-line muted">
                <span class="yc-mono">{{ row.code || '—' }}</span>
                <span v-if="row.remark">· {{ row.remark }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="开户行" min-width="104">
            <template #default="{ row }">{{ row.bankName || '—' }}</template>
          </el-table-column>
          <el-table-column label="账号" width="92">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.accountNoMasked || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="期初余额" width="88" align="right">
            <template #default="{ row }">{{ formatBalance(row.openingBalance) }}</template>
          </el-table-column>
          <el-table-column label="已付" width="84" align="right">
            <template #default="{ row }">
              <span :class="{ muted: row.paidAmount === 0 }">{{ formatBalance(row.paidAmount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="余额" width="96" align="right">
            <template #default="{ row }">
              <span :class="`tone-${balanceTone(row.balance)}`">{{ formatBalance(row.balance) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="笔数" width="48" align="right">
            <template #default="{ row }">{{ row.paymentCount }}</template>
          </el-table-column>
          <el-table-column label="期初日" width="96">
            <template #default="{ row }">
              <span class="muted">{{ row.openingDate || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="160" align="right">
            <template #default="{ row }">
              <span class="ops">
              <el-button link type="primary" @click.stop="openDetail(row as PaymentAccountRow)">
                详情
              </el-button>
              <el-button link type="primary" @click.stop="openEdit(row as PaymentAccountRow)">
                编辑
              </el-button>
              <el-button
                link
                :type="row.status === ACCOUNT_STATUS_DISABLED ? 'success' : 'warning'"
                @click.stop="toggleStatus(row as PaymentAccountRow)"
              >
                {{ row.status === ACCOUNT_STATUS_DISABLED ? '启用' : '停用' }}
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
          <strong>余额现算不落库</strong>：余额 = 期初余额 − 该账户有效付款合计。撤销一笔付款，余额立刻回加；
          改期初余额，余额跟着变。账上不存余额列，也不写反向流水——避免「流水与余额两张账对不上」。
        </p>
        <p>
          <strong>账户可选、方式独立</strong>：付款单的「付款方式（转账/现金/其它）」与「账户」是两个维度，
          选中账户只会默认带出方式，仍可手改；服务端不按账户类型硬校验方式。
        </p>
        <p>
          <strong>未指定账户照旧可付款</strong>：M71 之前的付款单没有账户，不回填（回填假账户等于伪造资金去向），
          显示「未指定账户」；它们不出现在任何账户的余额里，只在区间流出里。
        </p>
        <p>
          <strong>负余额不拦</strong>：付款是既成财务事实，余额不足时系统不会拒绝登记（拦下来只会让人去改期初造假），
          只把负数标红，核对时先查有没有付款漏选账户。
        </p>
        <p>
          <strong>账号脱敏</strong>：库里明文存（对账需要），接口与页面一律只显示末四位。
        </p>
      </div>
    </div>

    <PaymentAccountDrawer
      v-model="drawerVisible"
      :account="editing"
      @saved="onSaved"
    />
    <PaymentAccountDetailDrawer v-model="detailVisible" :account-id="detailId" />
  </div>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'
import {
  adminPaymentAccountList,
  adminPaymentAccountStatus,
  type PaymentAccountRow,
  type PaymentAccountTotals,
} from '../api'
import PaymentAccountDrawer from '../components/PaymentAccountDrawer.vue'
import PaymentAccountDetailDrawer from '../components/PaymentAccountDetailDrawer.vue'
import {
  ACCOUNT_ALL_STATUS,
  ACCOUNT_DAY_OPTIONS,
  ACCOUNT_STATUS_DISABLED,
  ACCOUNT_STATUS_ENABLED,
  ACCOUNT_STATUS_OPTIONS,
  accountStatusTagType,
  balanceTone,
  daysLabel,
  formatBalance,
  unassignedGap,
  unassignedHint,
} from '../utils/paymentAccount'

const pageSize = 20

const loading = ref(false)
const days = ref(30)
const keyword = ref('')
const status = ref<number>(ACCOUNT_ALL_STATUS)
/** 「全部」用 0 占位：选项值是 number（不带 null），后端会把 0 归一成不筛。 */
const statusOptions = ACCOUNT_STATUS_OPTIONS.map(item => ({
  value: item.value ?? ACCOUNT_ALL_STATUS,
  label: item.label,
}))
const pageNo = ref(1)
const total = ref(0)
const rows = ref<PaymentAccountRow[]>([])
const totals = ref<PaymentAccountTotals>({
  days: 30,
  label: '近 30 天',
  accountCount: 0,
  enabledCount: 0,
  balanceTotal: 0,
  paidTotal: 0,
  shopPaidTotal: 0,
  windowPaid: 0,
})

const drawerVisible = ref(false)
const editing = ref<PaymentAccountRow | null>(null)
const detailVisible = ref(false)
const detailId = ref<number | null>(null)

/** 全店已付里没归到账户的部分：全店已付累计 − 账户已付合计（两者都是累计口径，不能再拿区间流出做差）。 */
const gap = computed(() => unassignedGap(totals.value.shopPaidTotal, totals.value.paidTotal))

onMounted(load)

function onDaysChange() {
  pageNo.value = 1
  void load()
}

function reload() {
  pageNo.value = 1
  void load()
}

async function load() {
  loading.value = true
  try {
    const text = keyword.value.trim()
    const data = await adminPaymentAccountList({
      days: days.value,
      keyword: text === '' ? undefined : text,
      status: status.value === ACCOUNT_ALL_STATUS ? undefined : status.value,
      pageNo: pageNo.value,
      pageSize,
    })
    rows.value = data.rows
    total.value = data.total
    totals.value = data.totals
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户列表加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  drawerVisible.value = true
}

function openEdit(row: PaymentAccountRow) {
  editing.value = row
  drawerVisible.value = true
}

function openDetail(row: PaymentAccountRow) {
  detailId.value = row.id
  detailVisible.value = true
}

function onSaved() {
  void load()
}

async function toggleStatus(row: PaymentAccountRow) {
  const target = row.status === ACCOUNT_STATUS_DISABLED ? ACCOUNT_STATUS_ENABLED : ACCOUNT_STATUS_DISABLED
  const action = target === ACCOUNT_STATUS_DISABLED ? '停用' : '启用'
  if (target === ACCOUNT_STATUS_DISABLED) {
    try {
      await ElMessageBox.confirm(
        `停用「${row.name}」后，登记付款时不能再选它；已挂该账户的付款、余额与流水照常统计。`,
        '停用账户',
        { confirmButtonText: '确认停用', cancelButtonText: '取消', type: 'warning' },
      )
    } catch {
      return
    }
  }
  try {
    await adminPaymentAccountStatus(row.id, target)
    ElMessage.success(`已${action}`)
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : `${action}失败`)
  }
}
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
.kpi-value.paid {
  color: #16a34a;
}
.kpi-value.up,
.up {
  color: #dc2626;
}
.kpi-value.muted,
.muted {
  color: #94a3b8;
}
.kpi-sub {
  font-size: 12px;
  color: #64748b;
  line-height: 1.6;
}
.banner {
  margin-top: 12px;
  padding: 8px 12px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.7;
  color: #92400e;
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
.search-input {
  width: 220px;
}
.status-select {
  width: 100px;
}
.name-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.strong {
  font-weight: 600;
}
.sub-line {
  font-size: 12px;
  margin-top: 2px;
}
.clickable :deep(tbody tr) {
  cursor: pointer;
}
.tone-negative {
  color: #dc2626;
  font-weight: 600;
}
.tone-zero {
  color: #94a3b8;
}
.tone-positive {
  color: #0f172a;
}
.ops :deep(.el-button + .el-button) {
  margin-left: 6px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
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
