<template>
  <el-drawer
    :model-value="modelValue"
    :size="720"
    title="登记付款"
    destroy-on-close
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="drawer-body">
      <div class="form-grid">
        <el-form-item label="供应商" required>
          <el-select
            v-model="supplierId"
            filterable
            placeholder="选择供应商后加载可付票据"
            class="full"
            @change="onSupplierChange"
          >
            <el-option
              v-for="item in suppliers"
              :key="item.id"
              :label="item.name"
              :value="item.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="付款时间" required>
          <el-date-picker
            v-model="paidAt"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择付款时间"
            class="full"
          />
        </el-form-item>
        <el-form-item label="付款方式" required>
          <el-select v-model="method" class="full">
            <el-option
              v-for="item in PAYMENT_METHOD_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="付款账户">
          <el-select
            v-model="accountId"
            class="full"
            clearable
            placeholder="不选 = 未指定账户"
            @change="onAccountChange"
          >
            <el-option
              v-for="item in accounts"
              :key="item.id"
              :label="accountOptionLabel(item)"
              :value="item.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input
            v-model="remark"
            maxlength="200"
            show-word-limit
            placeholder="选填，如 银行流水号"
          />
        </el-form-item>
        <el-form-item v-if="supplierId !== null" label="用预付冲抵" class="span-2">
          <div class="prepay-line">
            <el-select
              v-model="prepaymentId"
              clearable
              filterable
              class="prepay-select"
              :placeholder="
                prepayments.length === 0
                  ? '该供应商没有可用预付余额'
                  : '不冲抵（现金全额支付）'
              "
              @change="onPrepaymentChange"
            >
              <el-option
                v-for="item in prepayments"
                :key="item.id"
                :label="optionLabelOf(item)"
                :value="item.id"
              />
            </el-select>
            <el-input-number
              v-model="prepaidAmount"
              :min="0"
              :max="applyCap"
              :precision="2"
              :controls="false"
              class="prepay-amount"
              placeholder="冲抵 0.00"
            />
            <span class="muted prepay-cap">
              可用 {{ moneyText(selectedPrepayment?.balance) }} · 最多可抵
              {{ moneyText(applyCap) }}
            </span>
          </div>
          <div class="sub-line muted prepay-hint">
            {{ applyHintOf(selectedPrepayment, prepaidAmount, totalAmount) }}
          </div>
          <div v-if="applyError" class="sub-line up">{{ applyError }}</div>
        </el-form-item>
      </div>

      <div v-if="supplierId === null" class="empty muted">先选供应商，再填这次要冲哪些单据</div>
      <template v-else>
        <div class="tools">
          <span class="block-title">
            {{ requiresInvoice ? `可付票对（${tickets.length} 行 / ${ticketGroups.length} 张票）` : `可付到货单（${drafts.length}）` }}
          </span>
          <div class="tools-right">
            <span class="muted"
              >本次合计 <b class="total">{{ moneyText(totalAmount) }}</b></span
            >
            <el-button size="small" @click="fillAll">{{
              requiresInvoice ? '按票剩余填充' : '全部按未付额填充'
            }}</el-button>
            <el-button size="small" @click="clearAll">清空</el-button>
          </div>
        </div>

        <el-alert
          v-if="requiresInvoice"
          type="warning"
          :closable="false"
          show-icon
          class="invoice-alert"
          title="该供应商已开启见票付款：每行都要冲销到具体的发票上，上限取「票级剩余」与「该单未付」中的较小值"
        />

        <div v-if="loading" class="empty muted">加载中…</div>

        <template v-else-if="requiresInvoice">
          <div v-if="tickets.length === 0" class="empty muted">
            该供应商没有可付的票对（未付发票都已付清，或到货单本身没欠款）
          </div>
          <template v-else>
            <div v-for="group in ticketGroups" :key="group.invoiceId" class="ticket-group">
            <div class="ticket-head">
              <span class="ticket-no yc-mono">{{ group.invoiceNo }}</span>
              <span class="muted">开票 {{ group.invoiceDate }}</span>
              <span class="ticket-fig">票额 {{ moneyText(group.invoiceAmount) }}</span>
              <span class="ticket-fig">本票已付 {{ moneyText(group.paidAmount) }}</span>
              <span class="ticket-fig open">票级剩余 {{ moneyText(group.openAmount) }}</span>
            </div>
            <div class="pay-row pay-head ticket-row">
              <span>到货单号</span>
              <span class="num">票级剩余</span>
              <span class="num">本行可付</span>
              <span class="num">本次付款</span>
            </div>
            <div
              v-for="row in group.rows"
              :key="row.key"
              class="pay-row ticket-row"
              :class="{ 'row-focus': row.receiptId === presetReceiptId }"
            >
              <span>
                <span class="yc-mono">{{ row.receiptNo }}</span>
                <div class="sub-line muted">本票开票 {{ moneyText(row.invoiceAmount) }}</div>
              </span>
              <span class="num">{{ moneyText(row.pairOpen) }}</span>
              <span class="num">{{ moneyText(ticketCapOf(row)) }}</span>
              <span class="num">
                <el-input-number
                  v-model="tickets[row.index].amount"
                  :min="0"
                  :max="ticketCapOf(row)"
                  :precision="2"
                  :controls="false"
                  size="small"
                  placeholder="0.00"
                  class="amount-input"
                />
                  <div v-if="ticketErrorOf(row)" class="sub-line up">{{ ticketErrorOf(row) }}</div>
                </span>
              </div>
            </div>
          </template>
        </template>

        <template v-else>
          <div v-if="drafts.length === 0" class="empty muted">
            该供应商没有可付的到货单（可能都已付清，或有入库行缺成本价）
          </div>
          <div v-else class="pay-table">
            <div class="pay-row pay-head">
              <span>到货单号</span>
              <span class="num">应付</span>
              <span class="num">未付（上限）</span>
              <span class="num">本次付款</span>
            </div>
            <div
              v-for="(draft, index) in drafts"
              :key="draft.receiptId"
              class="pay-row"
              :class="{ 'row-focus': draft.receiptId === presetReceiptId }"
            >
              <span class="yc-mono">{{ draft.receiptNo }}</span>
              <span class="num muted">{{ moneyText(draft.payableAmount) }}</span>
              <span class="num">{{ moneyText(draft.unpaidAmount) }}</span>
              <span class="num">
                <el-input-number
                  v-model="drafts[index].amount"
                  :min="0"
                  :max="payCapOf(draft)"
                  :precision="2"
                  :controls="false"
                  size="small"
                  placeholder="0.00"
                  class="amount-input"
                />
                <div v-if="itemErrorOf(draft)" class="sub-line up">{{ itemErrorOf(draft) }}</div>
              </span>
            </div>
          </div>
        </template>

        <div class="footnote">
          <template v-if="requiresInvoice">
            <p>
              <strong>按票冲销</strong>：一行 = 一张发票在一张到货单上的开票额。上限取
              <strong>票级剩余</strong>（票额 − 本票对已付）与 <strong>该单未付</strong>（应付 − 已付）中的较小值，
              付款后这张票的「已付 / 未付」立即可查，月底能直接拉未付发票清单。
            </p>
            <p>
              <strong>只填要付的</strong>：同一张发票在同一张到货单上只能出现一次；填 0 或留空的行不提交。
              同一到货单被多张票覆盖时，各行合计别超过该单未付，服务端会再校验一次。
            </p>
          </template>
          <template v-else>
            <p>
              <strong>逐单冲销</strong>：每行金额不得超过该单当前未付额（未付 = 应付 − 已付），
              服务端在事务内还会再校验一次，超付整单回滚。
            </p>
            <p>
              <strong>只填要付的</strong>：同一张到货单在一笔付款里只能出现一次；填 0
              或留空的行不提交。 <strong>金额待补</strong>的单（有入库行缺成本价）不出现在列表里。
            </p>
          </template>
          <p>
            <strong>付款账户</strong>：只列启用账户，余额括号里带着（付超了是负数）。
            选中后会按类型默认带出方式（银行→转账、现金→现金、第三方→其它），仍可手改；
            不选就是「未指定账户」，这笔不进任何账户余额，页面上会提示还有多少没归户。
          </p>
        </div>
      </template>
    </div>

    <template #footer>
      <div class="footer">
        <span class="muted">
          {{ filledCount }} 行 · 合计 {{ moneyText(totalAmount) }}
          <template v-if="requiresInvoice && filledCount > 0"> · {{ filledInvoiceCount }} 张票</template>
        </span>
        <div>
          <el-button @click="emit('update:modelValue', false)">取消</el-button>
          <el-button
            type="primary"
            :loading="saving"
            :disabled="supplierId === null"
            @click="submit"
          >
            确认登记
          </el-button>
        </div>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  adminPaymentAccountList,
  adminPaymentCreate,
  adminPayableList,
  adminPrepaymentOptions,
  adminPurchaseInvoicePaymentOptions,
  type PaymentAccountRow,
  type PrepaymentRow,
  type SupplierRow,
} from '../api'
import {
  accountOptionLabel,
  methodOfType,
  selectableAccounts,
} from '../utils/paymentAccount'
import { applyCapOf, applyErrorOf, applyHintOf, optionLabelOf } from '../utils/prepayment'
import {
  PAYMENT_METHOD_OPTIONS,
  clearAmountsOf,
  fillTotalOf,
  fillTicketsOf,
  fillUnpaidOf,
  filledCountOf,
  itemErrorOf,
  moneyText,
  nowText,
  payCapOf,
  payErrorsOf,
  payItemsOf,
  payableDraftsOf,
  ticketCapOf,
  ticketDraftsOf,
  ticketErrorOf,
  ticketErrorsOf,
  ticketGroupsOf,
  ticketItemsOf,
  type PayItemDraft,
  type PayTicketDraft,
} from '../utils/payable'

const props = defineProps<{
  modelValue: boolean
  suppliers: SupplierRow[]
  presetSupplierId: number | null
  presetReceiptId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  saved: [payload: { paymentNo: string; amount: number }]
}>()

const supplierId = ref<number | null>(null)
const paidAt = ref(nowText())
const method = ref(1)
const accountId = ref<number | null>(null)
const accounts = ref<PaymentAccountRow[]>([])
const remark = ref('')
const loading = ref(false)
const saving = ref(false)
/** 见票付款关闭：按到货单冲销（M71 老路径） */
const drafts = ref<PayItemDraft[]>([])
/** 见票付款开启：按票对冲销（M80） */
const tickets = ref<PayTicketDraft[]>([])
/** 该供应商仍有余额的预付单（M84），选中后用它冲抵本次付款 */
const prepayments = ref<PrepaymentRow[]>([])
const prepaymentId = ref<number | null>(null)
const prepaidAmount = ref<number | null>(null)

/** 选中的供应商是否开了见票付款：决定「按到货单」还是「按票」两种填法。 */
const requiresInvoice = computed(
  () => props.suppliers.find(item => item.id === supplierId.value)?.payRequiresInvoice === true,
)
const ticketGroups = computed(() => ticketGroupsOf(tickets.value))
const totalAmount = computed(() => fillTotalOf(requiresInvoice.value ? tickets.value : drafts.value))
const filledCount = computed(() => filledCountOf(requiresInvoice.value ? tickets.value : drafts.value))
const filledInvoiceCount = computed(
  () => new Set(tickets.value.filter(draft => (draft.amount ?? 0) > 0).map(draft => draft.invoiceId)).size,
)
const selectedPrepayment = computed(
  () => prepayments.value.find(item => item.id === prepaymentId.value) ?? null,
)
/** 冲抵上限 = min(预付余额, 本次合计)：两层额度都不能破 */
const applyCap = computed(() => applyCapOf(selectedPrepayment.value, totalAmount.value))
/** 冲抵框的第一层校验与服务端同口径（服务端用条件 UPDATE 再兜一次） */
const applyError = computed(() =>
  applyErrorOf(selectedPrepayment.value, prepaidAmount.value, totalAmount.value),
)

watch(
  () => props.modelValue,
  visible => {
    if (!visible) {
      return
    }
    paidAt.value = nowText()
    method.value = 1
    accountId.value = null
    remark.value = ''
    drafts.value = []
    tickets.value = []
    prepayments.value = []
    prepaymentId.value = null
    prepaidAmount.value = null
    supplierId.value = props.presetSupplierId
    void loadAccounts()
    if (supplierId.value !== null) {
      void loadDrafts()
    }
  },
  { immediate: true },
)

/** 账户只列启用的（停用的不能再选进新付款单），余额一并带出来让人当场看见付超。 */
async function loadAccounts() {
  try {
    const page = await adminPaymentAccountList({ pageNo: 1, pageSize: 50 })
    accounts.value = selectableAccounts(page.rows)
  } catch {
    accounts.value = []
  }
}

/** 选中账户 → 默认带出付款方式；清空则不动方式（方式与账户是两个维度）。 */
function onAccountChange(value: number | null) {
  const account = accounts.value.find(x => x.id === value)
  if (account) {
    method.value = methodOfType(account.type)
  }
}

async function onSupplierChange() {
  drafts.value = []
  tickets.value = []
  prepayments.value = []
  prepaymentId.value = null
  prepaidAmount.value = null
  await loadDrafts()
  await loadPrepayments()
}

/** 预付选项：只出仍有余额的有效单，老的排在前面（先付先抵）。 */
async function loadPrepayments() {
  if (supplierId.value === null) {
    prepayments.value = []
    return
  }
  try {
    prepayments.value = await adminPrepaymentOptions(supplierId.value)
  } catch {
    prepayments.value = []
  }
}

/** 选中预付单就把能抵的额度填满（上限已取两层较小值），仍可手改小。 */
function onPrepaymentChange(value: number | null) {
  if (value === null) {
    prepaidAmount.value = null
    return
  }
  prepaidAmount.value = applyCapOf(
    prepayments.value.find(item => item.id === value) ?? null,
    totalAmount.value,
  )
}

async function loadDrafts() {
  if (supplierId.value === null) {
    return
  }
  loading.value = true
  try {
    if (requiresInvoice.value) {
      await loadTickets()
    } else {
      await loadReceipts()
    }
  } catch (e) {
    drafts.value = []
    tickets.value = []
    ElMessage.error(e instanceof Error ? e.message : '可付单据加载失败')
  } finally {
    loading.value = false
  }
}

/** 见票付款关闭：按到货单的未付额填（M71）。 */
async function loadReceipts() {
  const page = await adminPayableList({
    supplierId: supplierId.value ?? undefined,
    pageNo: 1,
    pageSize: 100,
  })
  drafts.value = payableDraftsOf(page.records, false)
  // 从详情/台账点「付款」进来时，把目标单的未付额先填好，其余留空
  if (props.presetReceiptId !== null) {
    drafts.value = drafts.value.map(draft =>
      draft.receiptId === props.presetReceiptId ? { ...draft, amount: payCapOf(draft) } : draft,
    )
    if (drafts.value.every(draft => draft.receiptId !== props.presetReceiptId)) {
      ElMessage.warning('该到货单已不在可付范围（可能已付清或有缺价行）')
    }
  }
}

/** 见票付款开启：按票对填（M80），后端已把两层上限算好。 */
async function loadTickets() {
  const options = await adminPurchaseInvoicePaymentOptions({
    supplierId: supplierId.value ?? undefined,
    limit: 100,
  })
  tickets.value = ticketDraftsOf(options.records)
  if (props.presetReceiptId === null) {
    return
  }
  const target = tickets.value.filter(draft => draft.receiptId === props.presetReceiptId)
  if (target.length === 0) {
    ElMessage.warning('该到货单已不在可付范围（可能已付清或没有未付发票）')
    return
  }
  // 只有该单被一张票覆盖时才自动填满；多张票时不预填，避免各行合计超过该单未付
  if (target.length === 1) {
    tickets.value = tickets.value.map(draft =>
      draft.receiptId === props.presetReceiptId ? { ...draft, amount: ticketCapOf(draft) } : draft,
    )
  }
}

/** 冲抵提交前的第一层拦截：金额 > 0 但没选单、超余额、超合计。 */
function prepayIssueOf(): string | null {
  const error = applyError.value
  if (error) {
    return error
  }
  const amount = Math.round((prepaidAmount.value ?? 0) * 100) / 100
  if (amount > 0 && prepaymentId.value === null) {
    return '请先选择要冲抵的预付单'
  }
  return null
}

/** 提交体里的预付两字段：同给同不给（一个 0 一个 null 会被后端拒绝）。 */
function prepayPayloadOf(): { prepaymentId: number | null; prepaidAmount: number | null } {
  const amount = Math.round((prepaidAmount.value ?? 0) * 100) / 100
  if (amount <= 0 || prepaymentId.value === null) {
    return { prepaymentId: null, prepaidAmount: null }
  }
  return { prepaymentId: prepaymentId.value, prepaidAmount: amount }
}

/** 成功提示补一句现金支出：人最关心「账上到底少了多少」。 */
function prepayResultTextOf(result: { prepaidAmount: number; cashAmount: number }): string {
  if (!(result.prepaidAmount > 0)) {
    return ''
  }
  return `，其中冲抵预付 ${moneyText(result.prepaidAmount)}，现金支出 ${moneyText(result.cashAmount)}`
}

function fillAll() {
  if (requiresInvoice.value) {
    tickets.value = fillTicketsOf(tickets.value)
    return
  }
  drafts.value = fillUnpaidOf(drafts.value)
}

function clearAll() {
  drafts.value = clearAmountsOf(drafts.value)
  tickets.value = clearAmountsOf(tickets.value)
}

async function submit() {
  if (supplierId.value === null) {
    return
  }
  if (requiresInvoice.value) {
    await submitTickets()
    return
  }
  const errors = payErrorsOf(drafts.value)
  if (errors.length > 0) {
    ElMessage.warning(errors[0])
    return
  }
  const prepayIssue = prepayIssueOf()
  if (prepayIssue) {
    ElMessage.warning(prepayIssue)
    return
  }
  saving.value = true
  try {
    const result = await adminPaymentCreate({
      supplierId: supplierId.value,
      paidAt: paidAt.value,
      method: method.value,
      accountId: accountId.value,
      remark: remark.value.trim() || undefined,
      ...prepayPayloadOf(),
      items: payItemsOf(drafts.value),
    })
    ElMessage.success(
      `已登记付款 ${result.paymentNo}，冲销 ${result.itemCount} 张到货单` + prepayResultTextOf(result),
    )
    emit('saved', { paymentNo: result.paymentNo, amount: result.amount })
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记付款失败')
  } finally {
    saving.value = false
  }
}

async function submitTickets() {
  const errors = ticketErrorsOf(tickets.value)
  if (errors.length > 0) {
    ElMessage.warning(errors[0])
    return
  }
  const prepayIssue = prepayIssueOf()
  if (prepayIssue) {
    ElMessage.warning(prepayIssue)
    return
  }
  saving.value = true
  try {
    const items = ticketItemsOf(tickets.value)
    const result = await adminPaymentCreate({
      supplierId: supplierId.value as number,
      paidAt: paidAt.value,
      method: method.value,
      accountId: accountId.value,
      remark: remark.value.trim() || undefined,
      ...prepayPayloadOf(),
      items,
    })
    const invoiceCount = new Set(items.map(item => item.invoiceId)).size
    ElMessage.success(
      `已登记付款 ${result.paymentNo}，冲销 ${result.itemCount} 个票对（${invoiceCount} 张发票）` +
        prepayResultTextOf(result),
    )
    emit('saved', { paymentNo: result.paymentNo, amount: result.amount })
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记付款失败')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
}
.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}
.span-2 {
  grid-column: span 2;
}
.prepay-line {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.prepay-select {
  width: 300px;
}
.prepay-amount {
  width: 130px;
}
.prepay-cap {
  font-size: 12px;
}
.prepay-hint {
  margin-top: 4px;
}
.full {
  width: 100%;
}
.tools {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 6px 0 8px;
}
.tools-right {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}
.total {
  color: #0f172a;
  font-size: 14px;
}
.invoice-alert {
  margin-bottom: 10px;
}

.pay-table {
  border: 1px solid rgba(17, 24, 39, 0.06);
  border-radius: 10px;
  overflow: hidden;
}
.pay-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 100px 120px 150px;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  font-size: 12px;
  border-top: 1px solid rgba(17, 24, 39, 0.05);
}
.pay-row.pay-head {
  border-top: none;
  background: #f8fafc;
  font-weight: 600;
  color: #475569;
}
.pay-row.row-focus {
  background: #eff6ff;
}
.num {
  text-align: right;
}
.amount-input {
  width: 130px;
}
.sub-line {
  font-size: 11px;
  margin-top: 2px;
}
.muted {
  color: #94a3b8;
}
.up {
  color: #dc2626;
}
.empty {
  padding: 32px 0;
  text-align: center;
  font-size: 13px;
}

.ticket-group {
  border: 1px solid rgba(17, 24, 39, 0.08);
  border-radius: 10px;
  overflow: hidden;
  margin-bottom: 10px;
}
.ticket-head {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  padding: 7px 12px;
  background: #f1f5f9;
  font-size: 12px;
}
.ticket-no {
  font-weight: 600;
  color: #0f172a;
}
.ticket-fig {
  color: #475569;
  font-variant-numeric: tabular-nums;
}
.ticket-fig.open {
  color: #b45309;
  font-weight: 600;
}
.ticket-row {
  grid-template-columns: minmax(0, 1fr) 100px 100px 150px;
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
.footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 12px;
}
</style>
