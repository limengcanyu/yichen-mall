<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>资金账户</h1>
        <p>
          应付台账回答「欠了多久」，这一页回答<strong>钱在哪个账户里进出</strong>。账户是主数据，
          余额<strong>不落库、现算</strong>（期初 + 回款净额 − 有效付款 − 有效费用 − 有效预付 + 有效预付退回
          + 有效转入 − 有效转出），
          撤销付款/费用/转账、订单退款自动回加；收款渠道绑到账户后，<strong>支付成功的回款自动归户</strong>，
          没绑渠道的散在「未归户回款」里；余额下面的「已结账至」来自<strong>期末结账</strong>，
          已结账日期不能再记付款 / 费用 / 转账
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">新建账户</el-button>
        <el-button :icon="Switch" @click="goTransfers">账户转账</el-button>
        <el-button :icon="Money" @click="goBankStatements">银行对账</el-button>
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
          <div class="kpi-sub">期初 + 已收 − 已付 − 费用 − 预付 + 退回 + 转入 − 转出（付超了出现负数）</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">账户已收合计</div>
          <div class="kpi-value in">{{ formatBalance(totals.receivedTotal) }}</div>
          <div class="kpi-sub">
            回款净额（成功支付 − 订单已退）
            <span v-if="receivedGap > 0" class="up">· 未归户 {{ formatBalance(receivedGap) }}</span>
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">账户已付合计</div>
          <div class="kpi-value paid">{{ formatBalance(totals.paidTotal) }}</div>
          <div class="kpi-sub">
            只算挂到账户上的有效付款（现金口径：已扣预付冲抵，登记预付的支出另计）
            <span v-if="paidGap > 0" class="up">· 未指定 {{ formatBalance(paidGap) }}</span>
          </div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">账户费用合计</div>
          <div class="kpi-value">{{ formatBalance(totals.expenseTotal) }}</div>
          <div class="kpi-sub">房租/水电/工资/物流/办公/营销/其他</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">区间净流量（{{ totals.label }}）</div>
          <div class="kpi-value" :class="`tone-${amountTone(totals.windowNet)}`">
            {{ formatSignedAmount(totals.windowNet) }}
          </div>
          <div class="kpi-sub">
            流入 {{ formatBalance(totals.windowReceived) }} + 转入 {{ formatBalance(totals.windowTransferIn) }}
            − 流出 {{ formatBalance(totals.windowPaid + totals.windowExpense) }} − 转出
            {{ formatBalance(totals.windowTransferOut) }}
            <span v-if="(totals.windowTransferIn ?? 0) !== 0" class="muted">（搬钱两边抵消，不影响净额）</span>
          </div>
        </div>
      </div>

      <div v-if="paidGap > 0 || receivedGap > 0" class="banner">
        <span v-if="paidGap > 0">{{ unassignedHint(paidGap) }}。</span>
        <span v-if="receivedGap > 0">{{ unassignedReceivedHint(receivedGap) }}。</span>
        两端都要归户，账户余额才等于「真正进出的钱」。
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
          <el-table-column label="账户" min-width="150">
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
          <el-table-column label="收款渠道" width="84">
            <template #default="{ row }">
              <span :class="{ muted: !row.channelCode }">{{ row.channelLabel || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="期初余额" width="88" align="right">
            <template #default="{ row }">{{ formatBalance(row.openingBalance) }}</template>
          </el-table-column>
          <el-table-column label="已收" width="84" align="right">
            <template #default="{ row }">
              <span :class="{ muted: row.receivedAmount === 0 }">{{ formatBalance(row.receivedAmount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="已付" width="84" align="right">
            <template #default="{ row }">
              <span :class="{ muted: row.paidAmount === 0 }">{{ formatBalance(row.paidAmount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="费用" width="84" align="right">
            <template #default="{ row }">
              <span :class="{ muted: row.expenseAmount === 0 }">{{ formatBalance(row.expenseAmount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="余额" min-width="112" align="right">
            <template #default="{ row }">
              <div :class="`tone-${balanceTone(row.balance)}`">{{ formatBalance(row.balance) }}</div>
              <div v-if="(row.transferInAmount ?? 0) !== 0 || (row.transferOutAmount ?? 0) !== 0" class="muted transfer-sub">
                转入 {{ formatBalance(row.transferInAmount) }} · 转出 {{ formatBalance(row.transferOutAmount) }}
              </div>
              <div v-if="(row.prepaidAmount ?? 0) !== 0" class="muted transfer-sub">
                预付 {{ formatBalance(row.prepaidAmount) }}
              </div>
              <div v-if="(row.refundedAmount ?? 0) !== 0" class="muted transfer-sub">
                退回 {{ formatBalance(row.refundedAmount) }}
              </div>
              <div v-if="row.closedUntil" class="muted transfer-sub close-sub">
                {{ closedUntilText(row.closedUntil) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="笔数" width="46" align="right">
            <template #default="{ row }">{{ row.paymentCount }}</template>
          </el-table-column>
          <el-table-column label="期初日" width="96">
            <template #default="{ row }">
              <span class="muted">{{ row.openingDate || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="132" align="right">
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
          <strong>余额现算不落库</strong>：余额 = 期初余额 + 回款净额 − 该账户有效付款合计 − 有效费用合计
          − 有效预付合计 + 有效预付退回合计
          + 有效转入 − 有效转出。
          撤销一笔付款或费用、订单退款，余额立刻根据条件自动回算；改期初余额，余额跟着变。
          账上不存余额列，也不写反向流水——避免「流水与余额两张账对不上」。
        </p>
        <p>
          <strong>回款按净额归集</strong>：回款只算成功的支付单，并扣掉订单已退金额（不足 0 按 0）。
          退款不单独生成流水行，所以<strong>跨日退款会回溯历史日记账的期末</strong>——日记账是「当前状态重算」而不是冻结快照。
        </p>
        <p>
          <strong>一渠道一账户</strong>：模拟支付 / 微信 / 支付宝 各自只能绑一个账户（否则同一笔回款归到哪个户说不清）；
          渠道留空 = 不接收回款，这些支付单落在「未归户回款」里，不计入任何账户余额。
        </p>
        <p>
          <strong>未指定账户照旧可付款</strong>：M71 之前的付款单没有账户，不回填（回填假账户等于伪造资金去向），
          显示「未指定账户」；它们不出现在任何账户的余额里，只在区间流出与未归户差额里。
        </p>
        <p>
          <strong>负余额不拦</strong>：付款与费用都是既成财务事实，余额不足时系统不会拒绝登记（拦下来只会让人去改期初造假），
          只把负数标红，核对时先查有没有付款漏选账户、费用漏选账户。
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
import { Money, Plus, Refresh, Search, Switch } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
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
import { closedUntilText } from '../utils/accountClose'
import {
  amountTone,
  formatSignedAmount,
  unassignedReceivedGap,
  unassignedReceivedHint,
} from '../utils/cashJournal'

const pageSize = 20

const router = useRouter()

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
  receivedTotal: 0,
  expenseTotal: 0,
  shopReceivedTotal: 0,
  unassignedReceived: 0,
  windowReceived: 0,
  windowPaid: 0,
  windowExpense: 0,
  windowTransferIn: 0,
  windowTransferOut: 0,
  windowNet: 0,
})

const drawerVisible = ref(false)
const editing = ref<PaymentAccountRow | null>(null)
const detailVisible = ref(false)
const detailId = ref<number | null>(null)

/** 全店已付里没归到账户的部分：全店已付累计 − 账户已付合计（累计对累计，不能再拿区间流出做差）。 */
const paidGap = computed(() => unassignedGap(totals.value.shopPaidTotal, totals.value.paidTotal))
/** 全店已收里没归到账户的部分：全店已收 − 账户已收合计。 */
const receivedGap = computed(() =>
  unassignedReceivedGap(totals.value.shopReceivedTotal, totals.value.receivedTotal),
)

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

/** 跳到独立的「账户转账」页：搬钱是两账户的事，放账户页里做会让人只改一边。 */
function goTransfers() {
  void router.push('/cash-transfers')
}

/** 银行对账在账户页也不带筛：本页台账是全部账户，筛单选反而会让人以为只对这一个 */
function goBankStatements() {
  void router.push('/bank-statements')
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
  /* 6 张卡在 1280 宽下排 3 列 × 2 行，避免第 5/6 张被挤出可视区（同 M46 的列宽教训） */
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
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
.kpi-value.in {
  color: #2563eb;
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
.transfer-sub {
  font-size: 11px;
  line-height: 1.4;
}
</style>
