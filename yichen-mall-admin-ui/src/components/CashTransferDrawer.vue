<template>
  <el-drawer
    :model-value="modelValue"
    :size="560"
    title="登记转账"
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div class="drawer-body">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px" size="default">
        <el-form-item label="转出账户" prop="fromAccountId">
          <el-select v-model="form.fromAccountId" filterable placeholder="钱从哪个账户出" class="wide">
            <el-option
              v-for="item in fromOptions"
              :key="item.id"
              :label="`${item.name}（余额 ${formatBalance(item.balance)}）`"
              :value="item.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="转入账户" prop="toAccountId">
          <el-select v-model="form.toAccountId" filterable placeholder="钱进哪个账户" class="wide">
            <el-option
              v-for="item in toOptions"
              :key="item.id"
              :label="`${item.name}（余额 ${formatBalance(item.balance)}）`"
              :value="item.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="转账金额" prop="amount">
          <el-input v-model="form.amount" placeholder="如 30000.00，最多两位小数" class="wide">
            <template #prefix>¥</template>
          </el-input>
          <div class="hint">必须大于 0；超过两位小数会被直接拒绝（不四舍五入）。</div>
        </el-form-item>
        <el-form-item label="转账日期" prop="transferDate">
          <el-date-picker
            v-model="form.transferDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="不得晚于今天"
            class="wide"
            :disabled-date="disableFuture"
          />
        </el-form-item>
        <el-form-item label="经办人">
          <el-input v-model="form.handler" maxlength="32" placeholder="可选，最多 32 字" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="2"
            maxlength="200"
            show-word-limit
            placeholder="可选，最多 200 字。例：微信零钱提现到基本户"
          />
        </el-form-item>
      </el-form>

      <div class="preview">
        <div class="preview-title">搬完之后的余额</div>
        <div class="preview-row">
          <span>转出后</span>
          <span class="preview-value">
            {{ fromBalance === null ? '—（未选账户）' : formatBalance(balanceAfterTransfer(fromBalance, amountValue, 'out')) }}
          </span>
          <span class="preview-note">{{ fromName || '—' }}</span>
        </div>
        <div class="preview-row">
          <span>转入后</span>
          <span class="preview-value">
            {{ toBalance === null ? '—（未选账户）' : formatBalance(balanceAfterTransfer(toBalance, amountValue, 'in')) }}
          </span>
          <span class="preview-note">{{ toName || '—' }}</span>
        </div>
        <div v-if="balanceHint" class="preview-warn">{{ balanceHint }}</div>
        <div class="preview-note-line">
          余额合计不变：转出 −X 与转入 +X 相互抵消，只换「钱在哪个账户」。
        </div>
      </div>
    </div>

    <template #footer>
      <div class="footer">
        <el-button size="small" @click="emit('update:modelValue', false)">取消</el-button>
        <el-button size="small" type="primary" :loading="saving" @click="save">登记</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { computed, reactive, ref } from 'vue'
import { adminCashTransferCreate, adminPaymentAccountList, type PaymentAccountRow } from '../api'
import {
  balanceAfterTransfer,
  normalizeTransferAmount,
  transferAccountError,
  transferBalanceHint,
  transferDateHint,
  validateTransferAmount,
} from '../utils/cashTransfer'
import { formatBalance } from '../utils/paymentAccount'

defineProps<{ modelValue: boolean }>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

const formRef = ref<FormInstance>()
const saving = ref(false)
const accounts = ref<PaymentAccountRow[]>([])

const form = reactive<{
  fromAccountId: number | null
  toAccountId: number | null
  amount: string
  transferDate: string | null
  handler: string
  remark: string
}>({
  fromAccountId: null,
  toAccountId: null,
  amount: '',
  transferDate: null,
  handler: '',
  remark: '',
})

const rules: FormRules = {
  fromAccountId: [{ required: true, message: '请选择转出账户', trigger: 'change' }],
  toAccountId: [
    {
      validator: (_rule, value: number | null, callback) => {
        const error = transferAccountError(form.fromAccountId, value)
        if (error) {
          callback(new Error(error))
          return
        }
        callback()
      },
      trigger: 'change',
    },
  ],
  amount: [
    {
      validator: (_rule, value: string, callback) => {
        const error = validateTransferAmount(value)
        if (error) {
          callback(new Error(error))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  transferDate: [
    {
      validator: (_rule, value: string | null, callback) => {
        const error = transferDateHint(value, todayText())
        if (error) {
          callback(new Error(error))
          return
        }
        callback()
      },
      trigger: 'change',
    },
  ],
}

/** 转出侧排除已选的转入账户（同账户直接不让选，比报错更省一步）。 */
const fromOptions = computed(() => accounts.value.filter((x) => x.id !== form.toAccountId))
const toOptions = computed(() => accounts.value.filter((x) => x.id !== form.fromAccountId))

const fromAccount = computed(() => accounts.value.find((x) => x.id === form.fromAccountId) ?? null)
const toAccount = computed(() => accounts.value.find((x) => x.id === form.toAccountId) ?? null)
const fromBalance = computed(() => fromAccount.value?.balance ?? null)
const toBalance = computed(() => toAccount.value?.balance ?? null)
const fromName = computed(() => fromAccount.value?.name ?? '')
const toName = computed(() => toAccount.value?.name ?? '')
const amountValue = computed(() => normalizeTransferAmount(form.amount) ?? 0)
const balanceHint = computed(() => transferBalanceHint(fromBalance.value, amountValue.value))

function disableFuture(date: Date) {
  const today = new Date()
  today.setHours(23, 59, 59, 999)
  return date.getTime() > today.getTime()
}

function todayText(): string {
  const now = new Date()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${m}-${d}`
}

async function onOpen() {
  form.fromAccountId = null
  form.toAccountId = null
  form.amount = ''
  form.transferDate = todayText()
  form.handler = ''
  form.remark = ''
  formRef.value?.clearValidate()
  await loadAccounts()
}

async function loadAccounts() {
  try {
    // 只列启用账户：停用账户不能作为任何一侧（后端同一口径）
    const data = await adminPaymentAccountList({ status: 1, pageSize: 100 })
    accounts.value = data.rows
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户列表加载失败')
    accounts.value = []
  }
}

async function save() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) {
    return
  }
  const amount = normalizeTransferAmount(form.amount)
  if (amount === null) {
    ElMessage.warning('转账金额不合法')
    return
  }
  saving.value = true
  try {
    const created = await adminCashTransferCreate({
      fromAccountId: form.fromAccountId as number,
      toAccountId: form.toAccountId as number,
      amount,
      transferDate: form.transferDate as string,
      handler: form.handler.trim() === '' ? null : form.handler.trim(),
      remark: form.remark.trim() === '' ? null : form.remark.trim(),
    })
    ElMessage.success(`已登记 ${created.transferNo}`)
    emit('saved')
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记失败')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 8px;
}
.wide {
  width: 320px;
}
.hint {
  font-size: 12px;
  line-height: 1.7;
  color: #94a3b8;
}
.preview {
  margin: 8px 0 0;
  padding: 12px 14px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
}
.preview-title {
  font-size: 12px;
  font-weight: 600;
  color: #334155;
  margin-bottom: 8px;
}
.preview-row {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-size: 12px;
  color: #64748b;
  padding: 3px 0;
}
.preview-value {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.preview-note {
  color: #94a3b8;
}
.preview-warn {
  margin-top: 6px;
  font-size: 12px;
  color: #b45309;
}
.preview-note-line {
  margin-top: 8px;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.7;
}
.footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
