<template>
  <el-drawer
    :model-value="modelValue"
    :size="560"
    :title="isEdit ? '编辑费用' : '登记费用'"
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div class="drawer-body">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px" size="default">
        <el-form-item label="费用科目" prop="category">
          <el-select v-model="form.category" placeholder="选择科目" class="wide">
            <el-option
              v-for="item in EXPENSE_CATEGORY_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="支出金额" prop="amount">
          <el-input v-model="form.amount" placeholder="如 3000.00，最多两位小数" class="wide">
            <template #prefix>¥</template>
          </el-input>
          <div class="hint">必须大于 0；超过两位小数会被直接拒绝（不四舍五入）。</div>
        </el-form-item>
        <el-form-item label="支出账户" prop="accountId">
          <el-select v-model="form.accountId" filterable placeholder="选择账户" class="wide">
            <el-option
              v-for="item in accounts"
              :key="item.id"
              :label="`${item.name}（余额 ${formatBalance(item.balance)}）`"
              :value="item.id"
            />
          </el-select>
          <div class="hint">
            只能选启用账户；没有可选账户时先去「资金账户」建一个。
          </div>
        </el-form-item>
        <el-form-item label="费用日期" prop="expenseDate">
          <el-date-picker
            v-model="form.expenseDate"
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
            placeholder="可选，最多 200 字"
          />
        </el-form-item>
      </el-form>
    </div>

    <template #footer>
      <div class="footer">
        <el-button size="small" @click="emit('update:modelValue', false)">取消</el-button>
        <el-button size="small" type="primary" :loading="saving" @click="save">
          {{ isEdit ? '保存' : '登记' }}
        </el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { computed, reactive, ref } from 'vue'
import {
  adminExpenseCreate,
  adminExpenseUpdate,
  adminPaymentAccountList,
  type ExpenseRow,
  type ExpenseSaveBody,
  type PaymentAccountRow,
} from '../api'
import { EXPENSE_CATEGORY_OPTIONS, normalizeExpenseAmount, validateExpenseAmount } from '../utils/cashJournal'
import { formatBalance } from '../utils/paymentAccount'

const props = defineProps<{
  modelValue: boolean
  expense: ExpenseRow | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

const isEdit = computed(() => !!props.expense)
const formRef = ref<FormInstance>()
const saving = ref(false)
const accounts = ref<PaymentAccountRow[]>([])

const form = reactive<{
  category: number | null
  amount: string
  accountId: number | null
  expenseDate: string | null
  handler: string
  remark: string
}>({
  category: null,
  amount: '',
  accountId: null,
  expenseDate: null,
  handler: '',
  remark: '',
})

const rules: FormRules = {
  category: [{ required: true, message: '请选择费用科目', trigger: 'change' }],
  amount: [
    {
      validator: (_rule, value: string, callback) => {
        const error = validateExpenseAmount(value)
        if (error) {
          callback(new Error(error))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  accountId: [{ required: true, message: '请选择支出账户', trigger: 'change' }],
  expenseDate: [{ required: true, message: '请选择费用发生日期', trigger: 'change' }],
}

function disableFuture(date: Date) {
  const today = new Date()
  today.setHours(23, 59, 59, 999)
  return date.getTime() > today.getTime()
}

async function onOpen() {
  form.category = props.expense?.category ?? null
  form.amount = props.expense ? String(props.expense.amount ?? '') : ''
  form.accountId = props.expense?.accountId ?? null
  form.expenseDate = props.expense?.expenseDate ?? todayText()
  form.handler = props.expense?.handler ?? ''
  form.remark = props.expense?.remark ?? ''
  formRef.value?.clearValidate()
  await loadAccounts()
}

function todayText(): string {
  const now = new Date()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${m}-${d}`
}

async function loadAccounts() {
  try {
    const data = await adminPaymentAccountList({ status: 1, pageSize: 100 })
    accounts.value = data.rows
    // 编辑已撤销账户的历史费用时，账户可能已停用：补进下拉，避免「读不出当前值」
    const current = props.expense
    if (current?.accountId && !accounts.value.some((x) => x.id === current.accountId)) {
      accounts.value = [
        ...accounts.value,
        {
          id: current.accountId,
          name: current.accountName ?? '（已停用账户）',
          balance: 0,
        } as PaymentAccountRow,
      ]
    }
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
  const amount = normalizeExpenseAmount(form.amount)
  if (amount === null) {
    ElMessage.warning('支出金额不合法')
    return
  }
  const body: ExpenseSaveBody = {
    category: form.category as number,
    amount,
    accountId: form.accountId as number,
    expenseDate: form.expenseDate as string,
    handler: form.handler.trim() === '' ? null : form.handler.trim(),
    remark: form.remark.trim() === '' ? null : form.remark.trim(),
  }
  saving.value = true
  try {
    if (isEdit.value && props.expense) {
      await adminExpenseUpdate(props.expense.id, body)
      ElMessage.success('已保存')
    } else {
      const created = await adminExpenseCreate(body)
      ElMessage.success(`已登记 ${created.expenseNo}`)
    }
    emit('saved')
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '保存失败')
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
.footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
