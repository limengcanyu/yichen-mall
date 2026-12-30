<template>
  <el-drawer
    :model-value="modelValue"
    :size="560"
    title="登记红冲"
    @update:model-value="emit('update:modelValue', $event)"
    @open="reset"
  >
    <div class="drawer-body">
      <template v-if="invoice">
        <div class="head">
          <div class="head-main">
            <span class="yc-mono">{{ invoice.orderNo }}</span>
            <span class="muted">蓝票 {{ invoice.invoiceNo || '—' }}</span>
          </div>
        </div>

        <div class="amount-grid">
          <div class="amount-card">
            <div class="label">票面金额</div>
            <div class="value">{{ money(invoice.amount) }}</div>
          </div>
          <div class="amount-card">
            <div class="label">退款合计</div>
            <div class="value">{{ money(invoice.refundedTotal) }}</div>
          </div>
          <div class="amount-card">
            <div class="label">已红冲</div>
            <div class="value">{{ money(invoice.redAmount) }}</div>
          </div>
          <div class="amount-card strong">
            <div class="label">可红冲</div>
            <div class="value">{{ money(cap) }}</div>
          </div>
        </div>

        <el-alert
          type="info"
          class="banner"
          :closable="false"
          show-icon
          title="红冲不改票面、不改票状态"
          description="登记只是把退款对应的金额冲掉：票面金额是开票事实，红冲是另一张凭证的事实。登记后不可撤销、不可删除，记错走「再开蓝票 + 再冲」。"
        />

        <el-form label-position="top" class="form">
          <el-form-item label="本次红冲金额" required>
            <el-input-number
              v-model="amount"
              :min="0"
              :max="cap"
              :precision="2"
              :step="1"
              controls-position="right"
              class="num"
            />
            <span class="hint">默认取可红冲全额 {{ money(cap) }}，可改小（部分红冲）</span>
          </el-form-item>
          <el-form-item label="红字发票号" required>
            <el-input v-model="redInvoiceNo" maxlength="64" placeholder="税控系统出具的红字发票号" />
          </el-form-item>
          <el-form-item label="红冲日期" required>
            <el-date-picker
              v-model="redDate"
              type="date"
              value-format="YYYY-MM-DD"
              :disabled-date="(d: Date) => d.getTime() > Date.now()"
              class="date"
            />
          </el-form-item>
          <el-form-item label="红冲原因" required>
            <el-input
              v-model="reason"
              type="textarea"
              :rows="3"
              maxlength="100"
              show-word-limit
              placeholder="例如：订单部分退款 200 元"
            />
          </el-form-item>
        </el-form>

        <div v-if="blocked !== ''" class="blocked">{{ blocked }}</div>
      </template>
      <el-empty v-else description="请选择一条已开票的申请" />
    </div>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="blocked !== ''" @click="submit">
        登记红冲
      </el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, ref } from 'vue'
import { adminOrderInvoiceRed, type OrderInvoiceRow } from '../api'
import { money, redFormBlockedReason } from '../utils/orderInvoiceRed'

const props = defineProps<{
  modelValue: boolean
  invoice: OrderInvoiceRow | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

const amount = ref<number | null>(null)
const redInvoiceNo = ref('')
const redDate = ref('')
const reason = ref('')
const saving = ref(false)

const cap = computed(() => (props.invoice ? props.invoice.redRemain : 0))

const blocked = computed(() =>
  redFormBlockedReason({
    amount: amount.value,
    redInvoiceNo: redInvoiceNo.value,
    redDate: redDate.value,
    reason: reason.value,
    today: today(),
    cap: cap.value,
  }),
)

function today(): string {
  const now = new Date()
  const mm = String(now.getMonth() + 1).padStart(2, '0')
  const dd = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${mm}-${dd}`
}

function reset() {
  amount.value = cap.value
  redInvoiceNo.value = ''
  redDate.value = today()
  reason.value = ''
}

async function submit() {
  if (!props.invoice || blocked.value !== '') return
  saving.value = true
  try {
    const result = await adminOrderInvoiceRed(props.invoice.id, {
      amount: amount.value ?? 0,
      redInvoiceNo: redInvoiceNo.value.trim(),
      redDate: redDate.value === '' ? undefined : redDate.value,
      reason: reason.value.trim(),
    })
    ElMessage.success(
      `已登记 ${result.redNo}：本次 ${money(result.amount)} 元，累计 ${result.redAmount} 元` +
        `，剩余 ${result.redRemain} 元`,
    )
    emit('update:modelValue', false)
    emit('saved')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记红冲失败')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.head-main {
  display: flex;
  align-items: baseline;
  gap: 10px;
}
.amount-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}
.amount-card {
  padding: 10px 12px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
}
.amount-card.strong {
  border-color: #bfdbfe;
  background: #f8fbff;
}
.amount-card .label {
  font-size: 12px;
  color: #94a3b8;
}
.amount-card .value {
  margin-top: 4px;
  font-size: 18px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.form {
  margin-top: 4px;
}
.num {
  width: 200px;
}
.date {
  width: 200px;
}
.hint {
  margin-left: 10px;
  font-size: 12px;
  color: #94a3b8;
}
.blocked {
  font-size: 12px;
  color: #b45309;
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 8px;
  padding: 8px 10px;
}
.muted {
  font-size: 12px;
  color: #94a3b8;
}
</style>
