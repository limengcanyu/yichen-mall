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
            placeholder="选择供应商后加载可付到货单"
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
      </div>

      <div v-if="supplierId === null" class="empty muted">先选供应商，再填这次要冲哪些到货单</div>
      <template v-else>
        <div class="tools">
          <span class="block-title">可付到货单（{{ drafts.length }}）</span>
          <div class="tools-right">
            <span class="muted"
              >本次合计 <b class="total">{{ moneyText(totalAmount) }}</b></span
            >
            <el-button size="small" @click="fillAll">全部按未付额填充</el-button>
            <el-button size="small" @click="clearAll">清空</el-button>
          </div>
        </div>

        <el-alert
          v-if="requiresInvoice"
          type="warning"
          :closable="false"
          show-icon
          class="invoice-alert"
          title="该供应商已开启见票付款：每行只能冲销已开票（不含税）的金额，超出会被服务端拒绝"
        />

        <div v-if="loading" class="empty muted">加载中…</div>
        <div v-else-if="drafts.length === 0" class="empty muted">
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
            <span class="num muted">
              {{ moneyText(draft.payableAmount) }}
              <div v-if="requiresInvoice" class="sub-line muted">
                已开票 {{ moneyText(draft.invoicedAmount) }}
              </div>
            </span>
            <span class="num">
              {{ moneyText(requiresInvoice ? payCapOf(draft) : draft.unpaidAmount) }}
              <div v-if="requiresInvoice && payCapOf(draft) < (draft.unpaidAmount ?? 0)" class="sub-line up">
                被票卡住
              </div>
            </span>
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

        <div class="footnote">
          <p>
            <strong>逐单冲销</strong>：每行金额不得超过该单当前未付额（未付 = 应付 − 已付），
            服务端在事务内还会再校验一次，超付整单回滚。
          </p>
          <p>
            <strong>只填要付的</strong>：同一张到货单在一笔付款里只能出现一次；填 0
            或留空的行不提交。 <strong>金额待补</strong>的单（有入库行缺成本价）不出现在列表里。
          </p>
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
        <span class="muted">{{ filledCount }} 行 · 合计 {{ moneyText(totalAmount) }}</span>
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
  type PaymentAccountRow,
  type SupplierRow,
} from '../api'
import {
  accountOptionLabel,
  methodOfType,
  selectableAccounts,
} from '../utils/paymentAccount'
import {
  PAYMENT_METHOD_OPTIONS,
  clearAmountsOf,
  fillTotalOf,
  fillUnpaidOf,
  filledCountOf,
  itemErrorOf,
  payCapOf,
  moneyText,
  nowText,
  payErrorsOf,
  payItemsOf,
  payableDraftsOf,
  type PayItemDraft,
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
const drafts = ref<PayItemDraft[]>([])

const totalAmount = computed(() => fillTotalOf(drafts.value))
/** 选中的供应商是否开了见票付款（M79）：决定行上限取「未付」还是「已开票」。 */
const requiresInvoice = computed(
  () => props.suppliers.find(item => item.id === supplierId.value)?.payRequiresInvoice === true,
)
const filledCount = computed(() => filledCountOf(drafts.value))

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
  await loadDrafts()
}

async function loadDrafts() {
  if (supplierId.value === null) {
    return
  }
  loading.value = true
  try {
    const page = await adminPayableList({ supplierId: supplierId.value, pageNo: 1, pageSize: 100 })
    drafts.value = payableDraftsOf(page.records, requiresInvoice.value)
    // 从详情/台账点「付款」进来时，把目标单的未付额先填好，其余留空
    if (props.presetReceiptId !== null) {
      drafts.value = drafts.value.map(draft =>
        draft.receiptId === props.presetReceiptId
          ? { ...draft, amount: payCapOf(draft) }
          : draft,
      )
      if (drafts.value.every(draft => draft.receiptId !== props.presetReceiptId)) {
        ElMessage.warning('该到货单已不在可付范围（可能已付清或有缺价行）')
      }
    }
  } catch (e) {
    drafts.value = []
    ElMessage.error(e instanceof Error ? e.message : '可付到货单加载失败')
  } finally {
    loading.value = false
  }
}

function fillAll() {
  drafts.value = fillUnpaidOf(drafts.value)
}

function clearAll() {
  drafts.value = clearAmountsOf(drafts.value)
}

async function submit() {
  if (supplierId.value === null) {
    return
  }
  const errors = payErrorsOf(drafts.value)
  if (errors.length > 0) {
    ElMessage.warning(errors[0])
    return
  }
  const items = payItemsOf(drafts.value)
  saving.value = true
  try {
    const result = await adminPaymentCreate({
      supplierId: supplierId.value,
      paidAt: paidAt.value,
      method: method.value,
      accountId: accountId.value,
      remark: remark.value.trim() || undefined,
      items,
    })
    ElMessage.success(`已登记付款 ${result.paymentNo}，冲销 ${result.itemCount} 张到货单`)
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
