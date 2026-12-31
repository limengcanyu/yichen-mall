<template>
  <el-drawer
    :model-value="modelValue"
    :size="720"
    title="登记预付"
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
        title="预付是资产：钱在这一刻从账户出去，之后到货变应付时，付款登记可以用它的余额冲抵（余额只减现金支出，不会扣两次）"
      />

      <div class="form-grid">
        <el-form-item label="供应商" required>
          <el-select v-model="supplierId" filterable class="full" placeholder="选择供应商">
            <el-option v-for="item in suppliers" :key="item.id" :label="item.name" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="预付金额" required>
          <el-input-number
            v-model="amount"
            :min="0.01"
            :max="99999999.99"
            :precision="2"
            :step="100"
            :controls="false"
            class="full"
            placeholder="0.00"
          />
        </el-form-item>
        <el-form-item label="付款日期" required>
          <el-date-picker
            v-model="payDate"
            type="date"
            value-format="YYYY-MM-DD"
            :disabled-date="isFuture"
            placeholder="不晚于今天"
            class="full"
          />
        </el-form-item>
        <el-form-item label="付款方式" required>
          <el-select v-model="method" class="full">
            <el-option
              v-for="item in PREPAY_METHOD_OPTIONS"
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
          <el-input v-model="remark" maxlength="200" show-word-limit placeholder="选填，如 转账流水号" />
        </el-form-item>
      </div>

      <div class="summary">
        <div class="sum-cell">
          <span class="muted">本次出账</span>
          <b class="out">{{ moneyText(amount || 0) }}</b>
        </div>
        <div class="sum-cell">
          <span class="muted">归户账户</span>
          <b>{{ accountNameOf }}</b>
        </div>
        <div class="sum-cell">
          <span class="muted">单号</span>
          <b class="muted">保存时生成（PP + 日期 + 6 位）</b>
        </div>
      </div>

      <div class="footnote">
        <p>
          <strong>钱只出一次</strong>：登记预付时账户余额立刻减「预付金额」；之后到货变成应付，
          付款登记时勾这张预付单冲抵，<strong>账户余额不再减冲抵部分</strong>，只减剩下的现金支出。
        </p>
        <p>
          <strong>什么时候不能作废</strong>：只要被任何一笔有效付款冲抵过（哪怕 1 分钱）就不能作废，
          得先撤销那些付款。作废后余额自动回升到账户上。
        </p>
        <p>
          <strong>落在已结账期会被拒</strong>：付款日期所在区间如果已经期末结账，登记会被拦下来，
          请改日期或先 reopen 那个期间。
        </p>
      </div>
    </div>

    <template #footer>
      <div class="footer">
        <span class="muted">金额最多两位小数，整数位不超过 8 位</span>
        <div>
          <el-button @click="emit('update:modelValue', false)">取消</el-button>
          <el-button type="primary" :loading="saving" @click="submit">确认登记</el-button>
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
  adminPrepaymentCreate,
  type PaymentAccountRow,
  type PrepaymentRow,
  type SupplierRow,
} from '../api'
import { accountOptionLabel, methodOfType, selectableAccounts } from '../utils/paymentAccount'
import { moneyText } from '../utils/payable'
import { PREPAY_METHOD_OPTIONS } from '../utils/prepayment'

const props = defineProps<{
  modelValue: boolean
  suppliers: SupplierRow[]
  presetSupplierId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  saved: [payload: { prepayNo: string; amount: number }]
}>()

const supplierId = ref<number | null>(null)
const amount = ref<number | null>(null)
const payDate = ref<string>(todayText())
const method = ref(1)
const accountId = ref<number | null>(null)
const accounts = ref<PaymentAccountRow[]>([])
const remark = ref('')
const saving = ref(false)

const accountNameOf = computed(
  () => accounts.value.find(item => item.id === accountId.value)?.name ?? '未归户',
)

watch(
  () => props.modelValue,
  visible => {
    if (!visible) {
      return
    }
    supplierId.value = props.presetSupplierId
    amount.value = null
    payDate.value = todayText()
    method.value = 1
    accountId.value = null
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

/** 付款日期不晚于今天：后端也会拒，这里只让人点不到未来日期。 */
function isFuture(date: Date): boolean {
  const end = new Date()
  end.setHours(23, 59, 59, 999)
  return date.getTime() > end.getTime()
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

function submit() {
  if (supplierId.value === null) {
    ElMessage.warning('请选择供应商')
    return
  }
  if ((amount.value ?? 0) <= 0) {
    ElMessage.warning('预付金额必须大于 0')
    return
  }
  void save()
}

async function save() {
  saving.value = true
  try {
    const row: PrepaymentRow = await adminPrepaymentCreate({
      supplierId: supplierId.value as number,
      amount: amount.value as number,
      payDate: payDate.value,
      accountId: accountId.value,
      method: method.value,
      remark: remark.value.trim() || undefined,
    })
    ElMessage.success(`已登记预付 ${row.prepayNo}，出账 ${moneyText(row.amount)}`)
    emit('saved', { prepayNo: row.prepayNo, amount: row.amount })
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记预付失败')
  } finally {
    saving.value = false
  }
}

watch(accountId, value => onAccountChange(value))
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
}
.head-alert {
  margin-bottom: 14px;
}
.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}
.full {
  width: 100%;
}
.summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 6px;
  padding: 12px 14px;
  border: 1px solid rgba(17, 24, 39, 0.06);
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
}
.sum-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.sum-cell b {
  font-size: 14px;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.sum-cell b.out {
  color: #b45309;
}
.muted {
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
.footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 12px;
}
</style>
