<template>
  <el-drawer
    :model-value="modelValue"
    :size="560"
    title="登记预付退回"
    destroy-on-close
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="drawer-body">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="head-alert"
        title="退回是钱真的回来了：登记后账户余额立刻加回这笔钱；作废是假装没付过，两者语义不同"
      />

      <div v-if="prepayment" class="prepay-box">
        <div class="box-line">
          <span class="yc-mono strong">{{ prepayment.prepayNo }}</span>
          <el-tag size="small" :type="statusTagTypeOf(prepayment.status)" effect="light">
            {{ prepayment.statusLabel }}
          </el-tag>
        </div>
        <div class="muted box-meta">
          <span>{{ prepayment.supplierName }}</span>
          <span>预付日期 {{ dateText(prepayment.payDate) }}</span>
        </div>
        <div class="muted box-math">{{ refundMathTextOf(prepayment) }}</div>
      </div>

      <div class="form-grid">
        <el-form-item label="退回金额" required>
          <el-input-number
            v-model="amount"
            :min="0.01"
            :max="capAmount"
            :precision="2"
            :step="100"
            :controls="false"
            class="full"
            placeholder="0.00"
          />
        </el-form-item>
        <el-form-item label="退回日期" required>
          <el-date-picker
            v-model="refundDate"
            type="date"
            value-format="YYYY-MM-DD"
            :disabled-date="isDisabledDate"
            placeholder="不早于预付日、不晚于今天"
            class="full"
          />
        </el-form-item>
        <el-form-item label="退回方式" required>
          <el-select v-model="method" class="full">
            <el-option
              v-for="item in PREPAY_METHOD_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="收款账户">
          <el-select
            v-model="accountId"
            class="full"
            clearable
            placeholder="不选 = 未归户（不进任何账户余额）"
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
          <el-input v-model="remark" maxlength="200" show-word-limit placeholder="选填，如 退款流水号" />
        </el-form-item>
      </div>

      <div class="summary">
        <div class="sum-cell">
          <span class="muted">本次退回</span>
          <b class="in">{{ moneyText(amount || 0) }}</b>
        </div>
        <div class="sum-cell">
          <span class="muted">可退余额</span>
          <b>{{ moneyText(capAmount) }}</b>
        </div>
        <div class="sum-cell">
          <span class="muted">退回后余额</span>
          <b>{{ moneyText(restAmount) }}</b>
        </div>
      </div>

      <div v-if="errorText" class="banner warn">{{ errorText }}</div>

      <div class="footnote">
        <p>
          <strong>退回不动应付、不动库存</strong>：它只把「挂在供应商那儿的钱」收回账户，
          冲抵过的部分不受影响；部分退回后这张预付单仍是「有效」，冲抵上限自动变小。
        </p>
        <p>
          <strong>单号与日期</strong>：单号 <code>PR + 登记日 + 6 位</code>，登记后不可改；
          退回日期允许回填过去（真实到账日），但不能早于预付日。落在已结账期间的日期会被拒。
        </p>
        <p>
          <strong>撤销而不是删除</strong>：登记错了就在详情里撤销（要填原因），余额自动回退；
          有有效退回记录的单不能作废，两者不能互相替代。
        </p>
      </div>
    </div>

    <template #footer>
      <div class="footer">
        <span class="muted">金额最多两位小数，不能超过可退余额</span>
        <div>
          <el-button @click="emit('update:modelValue', false)">取消</el-button>
          <el-button type="primary" :loading="saving" @click="submit">确认退回</el-button>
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
  adminPrepaymentRefund,
  type PaymentAccountRow,
  type PrepaymentRow,
  type PrepaymentRefund,
} from '../api'
import { accountOptionLabel, methodOfType, selectableAccounts } from '../utils/paymentAccount'
import { dateText, moneyText } from '../utils/payable'
import {
  PREPAY_METHOD_OPTIONS,
  refundableOf,
  refundMathTextOf,
  statusTagTypeOf,
  validateRefundOf,
} from '../utils/prepayment'

const props = defineProps<{
  modelValue: boolean
  prepayment: PrepaymentRow | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  saved: [payload: { refundNo: string; amount: number }]
}>()

const amount = ref<number | null>(null)
const refundDate = ref<string>(todayText())
const method = ref(1)
const accountId = ref<number | null>(null)
const accounts = ref<PaymentAccountRow[]>([])
const remark = ref('')
const saving = ref(false)

const capAmount = computed(() => refundableOf(props.prepayment))
const restAmount = computed(() => {
  const rest = Math.round(capAmount.value * 100) - Math.round((amount.value ?? 0) * 100)
  return Math.max(0, rest) / 100
})
const errorText = computed(() =>
  validateRefundOf(props.prepayment, amount.value, refundDate.value, todayText()),
)

watch(
  () => props.modelValue,
  visible => {
    if (!visible) {
      return
    }
    amount.value = null
    refundDate.value = todayText()
    method.value = props.prepayment?.method ?? 1
    accountId.value = props.prepayment?.accountId ?? null
    remark.value = ''
    void loadAccounts()
  },
  { immediate: true },
)

function todayText(): string {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
}

/** 退回日期不能晚于今天，也不能早于预付日（后端同口径，这里只让人点不到）。 */
function isDisabledDate(date: Date): boolean {
  const end = new Date()
  end.setHours(23, 59, 59, 999)
  if (date.getTime() > end.getTime()) {
    return true
  }
  const payDate = (props.prepayment?.payDate ?? '').slice(0, 10)
  if (!payDate) {
    return false
  }
  const start = new Date(`${payDate}T00:00:00`)
  return date.getTime() < start.getTime()
}

async function loadAccounts() {
  try {
    const page = await adminPaymentAccountList({ pageNo: 1, pageSize: 50 })
    accounts.value = selectableAccounts(page.rows)
  } catch {
    accounts.value = []
  }
}

function onAccountChange(value: number | null) {
  const account = accounts.value.find(item => item.id === value)
  if (account) {
    method.value = methodOfType(account.type)
  }
}

watch(accountId, value => onAccountChange(value))

function submit() {
  if (props.prepayment === null) {
    ElMessage.warning('预付单不存在')
    return
  }
  const problem = errorText.value
  if (problem) {
    ElMessage.warning(problem)
    return
  }
  void save()
}

async function save() {
  if (props.prepayment === null) {
    return
  }
  saving.value = true
  try {
    const row: PrepaymentRefund = await adminPrepaymentRefund(props.prepayment.id, {
      amount: amount.value as number,
      refundDate: refundDate.value,
      accountId: accountId.value,
      method: method.value,
      remark: remark.value.trim() || undefined,
    })
    ElMessage.success(`已登记退回 ${row.refundNo}，收回 ${moneyText(row.amount)}`)
    emit('saved', { refundNo: row.refundNo, amount: row.amount })
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记退回失败')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
}
.head-alert {
  margin-bottom: 12px;
}
.prepay-box {
  padding: 10px 12px;
  margin-bottom: 14px;
  border: 1px solid rgba(17, 24, 39, 0.06);
  border-radius: 10px;
  background: #f8fafc;
}
.box-line {
  display: flex;
  align-items: center;
  gap: 8px;
}
.strong {
  font-weight: 600;
}
.box-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 4px;
  font-size: 12px;
}
.box-math {
  margin-top: 6px;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 16px;
}
.form-grid :deep(.el-form-item) {
  margin-bottom: 14px;
}
.full {
  width: 100%;
}
.summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin: 6px 0 12px;
}
.sum-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 12px;
}
.sum-cell b {
  font-size: 15px;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.sum-cell b.in {
  color: #059669;
}
.banner {
  padding: 10px 12px;
  border-radius: 10px;
  font-size: 12px;
  line-height: 1.6;
}
.banner.warn {
  background: #fffbeb;
  color: #b45309;
  border: 1px solid #fde68a;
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
.footnote code {
  background: #f1f5f9;
  padding: 0 4px;
  border-radius: 4px;
}
.muted {
  color: #94a3b8;
}
.footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 12px;
}
</style>
