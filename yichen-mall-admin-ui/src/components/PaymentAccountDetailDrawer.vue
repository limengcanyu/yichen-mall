<template>
  <el-drawer
    :model-value="modelValue"
    :size="1240"
    title="账户详情 · 资金流水 · 日记账"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
    @open="loadAll"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="account">
        <div class="head">
          <div class="head-main">
            <div class="name-line">
              <span class="strong name">{{ account.name }}</span>
              <span class="yc-mono code">{{ account.code || '—' }}</span>
              <el-tag size="small" effect="plain">{{ account.typeLabel }}</el-tag>
              <el-tag v-if="account.channelCode" size="small" type="warning" effect="light">
                {{ account.channelLabel }}
              </el-tag>
              <el-tag size="small" :type="accountStatusTagType(account.status)" effect="light">
                {{ account.statusLabel }}
              </el-tag>
            </div>
            <div class="meta muted">
              <span v-if="account.bankName">开户行 {{ account.bankName }}</span>
              <span v-else>未填开户行</span>
              <span>账号 {{ account.accountNoMasked || '—' }}</span>
              <span>期初 {{ formatBalance(account.openingBalance) }}（{{ account.openingDate || '未填日期' }}）</span>
            </div>
          </div>
          <div class="head-money">
            <div class="money-label">当前余额</div>
            <div class="money-value" :class="`tone-${balanceTone(account.balance)}`">
              {{ formatBalance(account.balance) }}
            </div>
            <div class="muted money-sub">
              期初 + 已收 {{ formatBalance(account.receivedAmount) }} − 已付
              {{ formatBalance(account.paidAmount) }} − 费用 {{ formatBalance(account.expenseAmount) }}
              <template v-if="(account.prepaidAmount ?? 0) !== 0">
                − 预付 {{ formatBalance(account.prepaidAmount) }}
              </template>
              <template v-if="(account.refundedAmount ?? 0) !== 0">
                + 退回 {{ formatBalance(account.refundedAmount) }}
              </template>
              <template v-if="(account.transferInAmount ?? 0) !== 0 || (account.transferOutAmount ?? 0) !== 0">
                · 转入 {{ formatBalance(account.transferInAmount) }} / 转出
                {{ formatBalance(account.transferOutAmount) }}
              </template>
            </div>
          </div>
        </div>

        <div v-if="balanceTone(account.balance) === 'negative'" class="banner warn">
          余额为负：这个账户的有效流出已经超过期初 + 回款 + 转入。付款、费用与转出都是既成事实，
          系统不拦也不改期初，请核对是否漏记了期初、充值，或有没有支出漏选账户。
        </div>

        <div class="detail-grid">
          <div class="cell"><span class="muted">收款渠道</span><b>{{ channelLabelOf(account.channelCode) }}</b></div>
          <div class="cell"><span class="muted">有效付款</span><b>{{ account.paymentCount }} 笔</b></div>
          <div class="cell"><span class="muted">排序</span><b>{{ account.sortNo ?? 0 }}</b></div>
          <div class="cell"><span class="muted">备注</span><b>{{ account.remark || '—' }}</b></div>
        </div>

        <el-tabs v-model="tab" class="tabs">
          <el-tab-pane label="资金流水" name="flows">
            <div class="tools">
              <el-date-picker
                v-model="from"
                type="date"
                size="small"
                value-format="YYYY-MM-DD"
                placeholder="起（默认期初日期）"
                class="date"
              />
              <span class="muted">→</span>
              <el-date-picker
                v-model="to"
                type="date"
                size="small"
                value-format="YYYY-MM-DD"
                placeholder="止（默认今天）"
                class="date"
              />
              <el-select v-model="source" size="small" class="source" @change="reloadFlows">
                <el-option
                  v-for="item in SOURCE_OPTIONS"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <el-button size="small" type="primary" :icon="Search" @click="reloadFlows">查询</el-button>
              <el-button size="small" :icon="Refresh" :loading="flowLoading" @click="loadFlows">刷新</el-button>
              <span class="muted">
                共 {{ flowTotal }} 笔 · 区间 {{ rangeText(flowPage?.from, flowPage?.to) }} · 已收
                {{ formatBalance(flowPage?.receivedTotal) }} / 已付 {{ formatBalance(flowPage?.paidTotal) }} /
                费用 {{ formatBalance(flowPage?.expenseTotal) }} / 转入
                {{ formatBalance(flowPage?.transferInTotal) }} / 转出 {{ formatBalance(flowPage?.transferOutTotal) }}
                / 预付 {{ formatBalance(flowPage?.prepaidTotal) }} / 退回
                {{ formatBalance(flowPage?.refundedTotal) }}
              </span>
            </div>

            <el-table
              v-loading="flowLoading"
              :data="flowRows"
              row-key="key"
              size="small"
              empty-text="这段区间没有流水"
            >
              <el-table-column label="来源" width="96">
                <template #default="{ row }">
                  <el-tag size="small" effect="light" :type="row.tagType">{{ row.sourceLabel }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="时间" width="126" prop="timeText" />
              <el-table-column label="单号 / 关联方" min-width="230">
                <template #default="{ row }">
                  <span class="yc-mono">{{ row.summaryText }}</span>
                </template>
              </el-table-column>
              <el-table-column label="分类" width="94" prop="methodText" />
              <el-table-column label="金额" width="116" align="right">
                <template #default="{ row }">
                  <span :class="[`tone-${row.tone}`, { 'voided-text': row.voided }]">{{ row.amountText }}</span>
                </template>
              </el-table-column>
              <el-table-column label="冲销" width="82" prop="itemText" />
              <el-table-column label="状态" width="86">
                <template #default="{ row }">
                  <el-tag size="small" effect="light" :type="row.statusTag">{{ row.statusLabel }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="备注 / 撤销原因" min-width="160">
                <template #default="{ row }">
                  <span :class="{ up: row.voided }">{{ row.remarkText }}</span>
                </template>
              </el-table-column>
            </el-table>

            <div class="pager">
              <el-pagination
                v-model:current-page="pageNo"
                :page-size="pageSize"
                :total="flowTotal"
                layout="total, prev, pager, next"
                small
                background
                @current-change="loadFlows"
              />
            </div>
          </el-tab-pane>

          <el-tab-pane label="资金日记账" name="journal">
            <div class="tools">
              <el-radio-group v-model="journalDays" size="small" @change="onJournalDays">
                <el-radio-button v-for="option in JOURNAL_DAY_OPTIONS" :key="option" :value="option">
                  {{ journalDaysLabel(option) }}
                </el-radio-button>
              </el-radio-group>
              <span class="muted">区间 {{ rangeText(journalData?.from, journalData?.to) }}</span>
              <el-button size="small" :icon="Refresh" :loading="journalLoading" @click="loadJournal">
                刷新
              </el-button>
            </div>

            <div v-loading="journalLoading" class="journal-sum">
              <div class="sum-cell">
                <span class="muted">区间期初</span><b>{{ formatBalance(journalData?.openingBalance) }}</b>
              </div>
              <div class="sum-cell">
                <span class="muted">流入</span>
                <b class="tone-in">{{ formatSignedAmount(journalData?.inflowTotal) }}</b>
              </div>
              <div class="sum-cell">
                <span class="muted">流出（付款 + 费用）</span>
                <b class="tone-out">{{ outflowText }}</b>
              </div>
              <div class="sum-cell">
                <span class="muted">净变动</span>
                <b :class="`tone-${amountTone(journalData?.netChange)}`">
                  {{ formatSignedAmount(journalData?.netChange) }}
                </b>
              </div>
              <div class="sum-cell">
                <span class="muted">区间期末</span><b>{{ formatBalance(journalData?.endBalance) }}</b>
              </div>
            </div>

            <div
              v-if="journalBanner.text"
              class="banner"
              :class="journalBanner.type === 'ok' ? 'ok' : 'warn'"
            >
              {{ journalBanner.text }}
            </div>

            <el-table
              :data="journalRows"
              row-key="day"
              size="small"
              :row-class-name="journalRowClass"
              empty-text="这段时间没有流水"
              max-height="420"
            >
              <el-table-column label="日期" width="122">
                <template #default="{ row }">
                  <div class="day-cell">
                    <span class="yc-mono">{{ row.day }}</span>
                    <span v-if="row.closed" class="close-flag">
                      <el-icon><Lock /></el-icon>已结账
                    </span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="日初" width="118" align="right" prop="openingText" />
              <el-table-column label="流入" width="112" align="right">
                <template #default="{ row }">
                  <span :class="{ muted: row.idle }">{{ row.inflowText }}</span>
                </template>
              </el-table-column>
              <el-table-column label="流出" width="112" align="right">
                <template #default="{ row }">
                  <span :class="{ muted: row.idle }">{{ row.outflowText }}</span>
                </template>
              </el-table-column>
              <el-table-column label="日末" width="118" align="right">
                <template #default="{ row }">
                  <span :class="`tone-${row.closingTone}`">{{ row.closingText }}</span>
                </template>
              </el-table-column>
              <el-table-column label="说明" min-width="150">
                <template #default="{ row }">
                  <span :class="{ muted: row.idle }">{{ row.flowText }}</span>
                </template>
              </el-table-column>
              <el-table-column label="快照 / 差异" width="124" align="right">
                <template #default="{ row }">
                  <template v-if="row.snapshotText">
                    <div>{{ row.snapshotText }}</div>
                    <div :class="`snap-${row.varianceTone}`">{{ row.varianceText }}</div>
                  </template>
                  <span v-else class="muted">—</span>
                </template>
              </el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>

        <div class="footnote">
          <p>
            <strong>余额八来源现算</strong>：余额 = 期初 + 回款净额 − 有效付款（现金部分）− 有效费用 − 有效预付
            + 有效预付退回 + 有效转入 − 有效转出。付款冲抵预付只搬挂账、不重复扣钱（那笔钱在登记预付时就出去了），
            退回是钱真回来了所以加项；撤销付款 / 撤销费用 / 撤销转账 / 作废预付 / 撤销退回、订单退款
            都会让余额自动回算；账上不存余额列，也不写反向流水。
          </p>
          <p>
            <strong>流水含已撤销</strong>：撤销单仍在流水里（灰字 + 删除线 + 撤销原因），金额不计入对应合计；
            区间左闭右开，起缺省取账户期初日期，止缺省取今天。
          </p>
          <p>
            <strong>日记账不断档</strong>：区间内没发生额的日子也占一行（灰字「无发生额」），
            逐日「日末 = 日初 + 流入 − 流出」严格累加，最后一天必须等于账户当前余额。
            跨日退款会回溯历史日记账——日记账是「按当前状态重算」，不是冻结快照。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty muted">账户不存在或已被删除</div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Lock, Refresh, Search } from '@element-plus/icons-vue'
import { computed, ref } from 'vue'
import {
  adminPaymentAccountDetail,
  adminPaymentAccountFlows,
  adminPaymentAccountJournal,
  type PaymentAccountDetail,
  type PaymentAccountFlowPage,
  type PaymentAccountJournal,
} from '../api'
import {
  accountStatusTagType,
  balanceTone,
  flowItemText,
  flowRemarkText,
  flowStatusTagType,
  formatBalance,
  rangeText,
} from '../utils/paymentAccount'
import {
  JOURNAL_DAY_OPTIONS,
  amountTone,
  channelLabelOf,
  dayFlowText,
  dayTone,
  flowAmountOf,
  flowMethodText,
  flowSourceTagType,
  flowSummaryText,
  flowTimeText,
  formatSignedAmount,
  journalDaysLabel,
} from '../utils/cashJournal'
import { journalCloseBanner, varianceText, varianceTone } from '../utils/accountClose'

const props = defineProps<{
  modelValue: boolean
  accountId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
}>()

/** 来源值 0 表示「不筛」：后端只认 1/2/3/4/5/7，其余（含 0 与内部编号 6）一律归一成不过滤。 */
const SOURCE_PAYMENT = 2
const SOURCE_ALL = 0
const SOURCE_TRANSFER = 4
const SOURCE_PREPAYMENT = 5
const SOURCE_PREPAYMENT_REFUND = 7
const SOURCE_OPTIONS = [
  { value: SOURCE_ALL, label: '全部来源' },
  { value: 1, label: '销售回款' },
  { value: SOURCE_PAYMENT, label: '采购付款' },
  { value: 3, label: '费用支出' },
  { value: SOURCE_TRANSFER, label: '账户调拨' },
  { value: SOURCE_PREPAYMENT, label: '预付支出' },
  { value: SOURCE_PREPAYMENT_REFUND, label: '预付退回' },
]

const pageSize = 20
const loading = ref(false)
const flowLoading = ref(false)
const journalLoading = ref(false)
const tab = ref<'flows' | 'journal'>('flows')
const detail = ref<PaymentAccountDetail | null>(null)
const flowPage = ref<PaymentAccountFlowPage | null>(null)
const flowTotal = ref(0)
const pageNo = ref(1)
const from = ref<string | null>(null)
const to = ref<string | null>(null)
const source = ref<number>(SOURCE_ALL)
const journalDays = ref(30)
const journalData = ref<PaymentAccountJournal | null>(null)

const account = computed(() => detail.value?.account ?? null)

/** 三来源流水拍平成表格行，把文案/色阶/线型一次性算好。 */
const flowRows = computed(() =>
  (flowPage.value?.rows ?? []).map((flow) => {
    const amount = flowAmountOf(flow)
    return {
      key: `${flow.source}-${flow.refId ?? 'x'}`,
      sourceLabel: flow.sourceLabel,
      tagType: flowSourceTagType(flow.source),
      timeText: flowTimeText(flow),
      summaryText: flowSummaryText(flow),
      methodText: flowMethodText(flow),
      amountText: formatSignedAmount(amount),
      tone: amountTone(amount),
      voided: flow.status === 1,
      itemText: flow.source === SOURCE_PAYMENT ? flowItemText(flow.itemCount) : '—',
      statusLabel: flow.statusLabel,
      statusTag: flowStatusTagType(flow.status),
      remarkText: flowRemarkText(flow),
    }
  }),
)

const journalRows = computed(() =>
  (journalData.value?.rows ?? []).map((day) => ({
    day: day.day,
    openingText: formatBalance(day.opening),
    inflowText: day.inflow ? formatBalance(day.inflow) : '—',
    outflowText: day.outflow ? formatBalance(day.outflow) : '—',
    closingText: formatBalance(day.closing),
    closingTone: amountTone(day.closing),
    flowText: dayFlowText(day),
    idle: dayTone(day) === 'idle',
    closed: day.closed === true,
    snapshotText: day.snapshotClosing === null || day.snapshotClosing === undefined
      ? ''
      : formatBalance(day.snapshotClosing),
    varianceTone: varianceTone(day.variance),
    varianceText: varianceText(day.variance),
  })),
)

/** 日记账 banner：已结账按快照给绿/黄两态，未结账沿用「期末 = 当前余额」校验（M75）。 */
const journalBanner = computed(() => journalCloseBanner(journalData.value, account.value?.balance))

/** 流出汇总：有发生额才带 `-`，0 显示 `0.00`（直接拼 `-` 会写出 `-0.00`）。 */
const outflowText = computed(() => {
  const value = journalData.value?.outflowTotal ?? 0
  return value > 0 ? `-${formatBalance(value)}` : formatBalance(0)
})

async function loadAll() {
  pageNo.value = 1
  from.value = null
  to.value = null
  source.value = SOURCE_ALL
  tab.value = 'flows'
  journalDays.value = 30
  detail.value = null
  flowPage.value = null
  flowTotal.value = 0
  journalData.value = null
  await loadDetail()
  await loadFlows()
  await loadJournal()
}

async function loadDetail() {
  if (!props.accountId) {
    detail.value = null
    return
  }
  loading.value = true
  try {
    detail.value = await adminPaymentAccountDetail(props.accountId)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户详情加载失败')
    detail.value = null
  } finally {
    loading.value = false
  }
}

function reloadFlows() {
  pageNo.value = 1
  void loadFlows()
}

async function loadFlows() {
  if (!props.accountId) {
    flowPage.value = null
    flowTotal.value = 0
    return
  }
  flowLoading.value = true
  try {
    const page = await adminPaymentAccountFlows(props.accountId, {
      from: from.value ?? undefined,
      to: to.value ?? undefined,
      source: source.value === SOURCE_ALL ? undefined : source.value,
      pageNo: pageNo.value,
      pageSize,
    })
    flowPage.value = page
    flowTotal.value = page.total
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户流水加载失败')
    flowPage.value = null
    flowTotal.value = 0
  } finally {
    flowLoading.value = false
  }
}

function onJournalDays() {
  void loadJournal()
}

async function loadJournal() {
  if (!props.accountId) {
    journalData.value = null
    return
  }
  journalLoading.value = true
  try {
    journalData.value = await adminPaymentAccountJournal(props.accountId, journalRange())
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '资金日记账加载失败')
    journalData.value = null
  } finally {
    journalLoading.value = false
  }
}

/** 前端按「今天往回 N 天」给区间，后端仍会夹到账户期初日。 */
function journalRange(): { from: string; to: string } {
  const today = new Date()
  const start = new Date(today.getTime())
  start.setDate(start.getDate() - (journalDays.value - 1))
  return { from: isoOf(start), to: isoOf(today) }
}

function isoOf(date: Date): string {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

/** 无发生额的日子淡色，方便一眼看出哪天空着。 */
function journalRowClass({ row }: { row: { idle: boolean } }) {
  return row.idle ? 'row-idle' : ''
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
}
.head {
  display: flex;
  justify-content: space-between;
  gap: 20px;
  padding: 12px 16px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
}
.name-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.name {
  font-size: 16px;
}
.code {
  font-size: 12px;
  color: #64748b;
}
.meta {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 12px;
  margin-top: 6px;
}
.head-money {
  text-align: right;
  min-width: 240px;
}
.money-label {
  font-size: 12px;
  color: #94a3b8;
}
.money-value {
  font-size: 22px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  margin: 2px 0;
}
.money-sub {
  font-size: 12px;
}
.tone-negative,
.tone-out {
  color: #dc2626;
}
.tone-zero {
  color: #94a3b8;
}
.tone-positive {
  color: #0f172a;
}
.tone-in {
  color: #2563eb;
}
.banner {
  margin-top: 10px;
  padding: 8px 12px;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.7;
}
.banner.warn {
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #b91c1c;
}
.banner.ok {
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  color: #15803d;
}
.day-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
}
.close-flag {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 11px;
  color: #b45309;
}
.snap-zero {
  color: #15803d;
}
.snap-plus {
  color: #b45309;
}
.snap-minus {
  color: #b91c1c;
}
.snap-none {
  color: #94a3b8;
}
.detail-grid {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  margin-top: 10px;
}
.cell {
  display: flex;
  gap: 8px;
  font-size: 12px;
  padding: 6px 10px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
}
.tabs {
  margin-top: 12px;
}
.tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
  font-size: 12px;
}
.date {
  width: 150px;
}
.source {
  width: 118px;
}
.journal-sum {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.sum-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 138px;
  padding: 8px 12px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  font-size: 12px;
}
.sum-cell b {
  font-size: 15px;
  font-variant-numeric: tabular-nums;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 10px;
}
.muted {
  color: #94a3b8;
}
.up {
  color: #b91c1c;
}
.voided-text {
  color: #94a3b8;
  text-decoration: line-through;
}
:deep(.row-idle) td {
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
.footnote strong {
  color: #334155;
}
</style>
