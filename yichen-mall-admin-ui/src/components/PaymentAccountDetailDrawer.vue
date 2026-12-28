<template>
  <el-drawer
    :model-value="modelValue"
    :size="1200"
    title="账户详情与资金流水"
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
              已付 {{ formatBalance(account.paidAmount) }} · {{ account.paymentCount }} 笔有效付款
            </div>
          </div>
        </div>

        <div v-if="balanceTone(account.balance) === 'negative'" class="banner warn">
          余额为负：这个账户的有效付款已经超过期初余额。付款是既成事实，系统不拦也不改期初，
          请核对是否漏记了期初或充值。
        </div>

        <div class="detail-grid">
          <div class="cell"><span class="muted">排序</span><b>{{ account.sortNo ?? 0 }}</b></div>
          <div class="cell"><span class="muted">备注</span><b>{{ account.remark || '—' }}</b></div>
        </div>

        <section class="block">
          <div class="block-head">
            <span class="block-title">资金流水</span>
            <span class="muted">
              付款单粒度，含已撤销（撤销只改状态、行仍留着，否则账面差额查不出原因）
            </span>
          </div>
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
            <el-button size="small" type="primary" :icon="Search" @click="reloadFlows">查询</el-button>
            <span class="muted">
              共 {{ flowTotal }} 笔 · 区间 {{ rangeText(flowPage?.from, flowPage?.to) }}
            </span>
            <el-button size="small" :icon="Refresh" :loading="flowLoading" @click="loadFlows">
              刷新
            </el-button>
          </div>

          <el-table
            v-loading="flowLoading"
            :data="flows"
            row-key="paymentId"
            size="small"
            empty-text="这段区间没有流水"
          >
            <el-table-column label="付款时间" width="132">
              <template #default="{ row }">{{ formatPaidAt(row.paidAt) }}</template>
            </el-table-column>
            <el-table-column label="付款单号" min-width="150">
              <template #default="{ row }">
                <span class="yc-mono strong">{{ row.paymentNo }}</span>
              </template>
            </el-table-column>
            <el-table-column label="供应商" min-width="140">
              <template #default="{ row }">{{ row.supplierName || '—' }}</template>
            </el-table-column>
            <el-table-column label="金额" width="110" align="right">
              <template #default="{ row }">
                <span :class="{ 'voided-text': row.status === 1 }">{{ formatBalance(row.amount) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="方式" width="88">
              <template #default="{ row }">{{ row.methodLabel }}</template>
            </el-table-column>
            <el-table-column label="冲销" width="90">
              <template #default="{ row }">{{ flowItemText(row.itemCount) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="92">
              <template #default="{ row }">
                <el-tag size="small" effect="light" :type="flowStatusTagType(row.status)">
                  {{ row.statusLabel }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="备注" min-width="150">
              <template #default="{ row }">
                <span :class="{ up: row.status === 1 }">{{ flowRemarkText(row as PaymentAccountFlow) }}</span>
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
        </section>

        <div class="footnote">
          <p>
            <strong>余额现算</strong>：余额 = 期初余额 − 该账户有效付款合计，撤销的付款自动回加；
            账上不存余额列，也不写反向流水，期初改了余额立刻跟着变。
          </p>
          <p>
            <strong>流水含已撤销</strong>：撤销单仍在流水里（标红 + 撤销原因），金额不计入已付合计；
            区间按付款时间左闭右开，起缺省取账户期初日期（为空取 1970-01-01），止缺省取今天。
          </p>
          <p>
            <strong>不拦负余额</strong>：付款是已发生的财务事实，系统不因余额不足拒绝登记，
            只把负数标红。核对差额先看有没有付款「未指定账户」。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty muted">账户不存在或已被删除</div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ref } from 'vue'
import {
  adminPaymentAccountDetail,
  adminPaymentAccountFlows,
  type PaymentAccountDetail,
  type PaymentAccountFlow,
  type PaymentAccountFlowPage,
} from '../api'
import {
  accountStatusTagType,
  balanceTone,
  flowItemText,
  flowRemarkText,
  flowStatusTagType,
  formatBalance,
  formatPaidAt,
  rangeText,
} from '../utils/paymentAccount'

const props = defineProps<{
  modelValue: boolean
  accountId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
}>()

const pageSize = 20
const loading = ref(false)
const flowLoading = ref(false)
const detail = ref<PaymentAccountDetail | null>(null)
const flowPage = ref<PaymentAccountFlowPage | null>(null)
const flows = ref<PaymentAccountFlow[]>([])
const flowTotal = ref(0)
const pageNo = ref(1)
const from = ref<string | null>(null)
const to = ref<string | null>(null)

const account = ref<PaymentAccountDetail['account'] | null>(null)

async function loadAll() {
  pageNo.value = 1
  from.value = null
  to.value = null
  await loadDetail()
  await loadFlows()
}

async function loadDetail() {
  if (!props.accountId) {
    account.value = null
    return
  }
  loading.value = true
  try {
    detail.value = await adminPaymentAccountDetail(props.accountId)
    account.value = detail.value.account
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户详情加载失败')
    account.value = null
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
    flows.value = []
    flowTotal.value = 0
    return
  }
  flowLoading.value = true
  try {
    const page = await adminPaymentAccountFlows(props.accountId, {
      from: from.value ?? undefined,
      to: to.value ?? undefined,
      pageNo: pageNo.value,
      pageSize,
    })
    flowPage.value = page
    flows.value = page.rows
    flowTotal.value = page.total
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户流水加载失败')
    flows.value = []
    flowTotal.value = 0
  } finally {
    flowLoading.value = false
  }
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
  min-width: 200px;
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
.tone-negative {
  color: #dc2626;
}
.tone-zero {
  color: #94a3b8;
}
.tone-positive {
  color: #0f172a;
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
.block {
  margin-top: 14px;
}
.block-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 8px;
  font-size: 12px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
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
