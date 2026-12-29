<template>
  <el-drawer
    :model-value="modelValue"
    :size="600"
    title="期末结账"
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div class="drawer-body">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="88px" size="default">
        <el-form-item label="结账区间" prop="range">
          <el-date-picker
            v-model="form.range"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            range-separator="→"
            class="wide"
            :disabled-date="disableFuture"
          />
          <div class="hint">
            两端都含；默认上一个自然月。区间最长 {{ CLOSE_MAX_DAYS }} 天，且不能结未来的账。
            {{ rangeDays > 0 ? `当前区间 ${rangeDays} 天。` : '' }}
          </div>
        </el-form-item>
        <el-form-item label="结账账户" prop="accountIds">
          <el-select
            v-model="form.accountIds"
            multiple
            filterable
            collapse-tags
            collapse-tags-tooltip
            placeholder="留空 = 全部启用账户"
            class="wide"
          >
            <el-option
              v-for="item in accounts"
              :key="item.id"
              :label="item.name"
              :value="item.id"
            >
              <span class="option-name">{{ item.name }}</span>
              <span class="option-note">{{ accountCloseHint(item.balance, item.closedUntil) }}</span>
            </el-option>
          </el-select>
          <div class="hint">
            留空即「全部启用账户」一次结清；已停用账户只能按 id 单独挑（默认列表里不出现）。
          </div>
        </el-form-item>
        <el-form-item label="备注">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="2"
            maxlength="255"
            show-word-limit
            placeholder="可选，最多 255 字。例：2026 年 11 月账"
          />
        </el-form-item>
      </el-form>

      <div class="preview">
        <div class="preview-title">结账会锁住什么</div>
        <div class="preview-line">
          · 区间内这些账户<strong>不能再登记付款 / 费用 / 转账</strong>；要记必须先把日期改到未结账的日子，或先反结账。
        </div>
        <div class="preview-line">
          · <strong>回款归户不拦</strong>：落在已结账日期的回款会跳过归户（只告警），钱留在「未归户」，反结账后再归。
        </div>
        <div class="preview-line">
          · <strong>快照永不回写</strong>：结账后发生的跨期退款只体现为「差异 = 快照期末 − 实时期末」，本页与日记账都只提示、不自动调整。
        </div>
        <div v-if="selectedHint" class="preview-warn">{{ selectedHint }}</div>
      </div>
    </div>

    <template #footer>
      <div class="footer">
        <el-button size="small" @click="emit('update:modelValue', false)">取消</el-button>
        <el-button size="small" type="primary" :loading="saving" @click="save">结账</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { computed, reactive, ref } from 'vue'
import { adminAccountCloseCreate, adminPaymentAccountList, type PaymentAccountRow } from '../api'
import {
  CLOSE_MAX_DAYS,
  accountCloseHint,
  closeRangeDays,
  closeRangeError,
  defaultCloseRange,
} from '../utils/accountClose'

defineProps<{ modelValue: boolean }>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

const formRef = ref<FormInstance>()
const saving = ref(false)
const accounts = ref<PaymentAccountRow[]>([])

const form = reactive<{
  range: [string, string] | null
  accountIds: number[]
  remark: string
}>({
  range: null,
  accountIds: [],
  remark: '',
})

const rules: FormRules = {
  range: [
    {
      validator: (_rule, value: [string, string] | null, callback) => {
        const error = closeRangeError(value?.[0], value?.[1], todayText())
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

const rangeDays = computed(() => closeRangeDays(form.range?.[0], form.range?.[1]))

/** 已选账户里还有「已结账至」跨在本区间内的，提示可能撞重叠。 */
const selectedHint = computed(() => {
  const from = form.range?.[0]
  if (!from || form.accountIds.length === 0) return ''
  const hits = accounts.value.filter(
    (item) => form.accountIds.includes(item.id) && (item.closedUntil ?? '') >= from,
  )
  if (hits.length === 0) return ''
  return `${hits.map((x) => x.name).join('、')} 的已结账截止日不早于本区间起点，`
    + '若区间有交集会被后端整批拒绝（同一日期不能结两次）'
})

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
  const span = defaultCloseRange(todayText())
  form.range = span.from && span.to ? [span.from, span.to] : null
  form.accountIds = []
  form.remark = ''
  formRef.value?.clearValidate()
  await loadAccounts()
}

async function loadAccounts() {
  try {
    // 只列启用账户：停用账户不会出现在「全部启用」里，也不该被随手结进去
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
  const [from, to] = form.range as [string, string]
  saving.value = true
  try {
    const created = await adminAccountCloseCreate({
      accountIds: form.accountIds.length === 0 ? null : [...form.accountIds],
      from,
      to,
      remark: form.remark.trim() === '' ? null : form.remark.trim(),
    })
    ElMessage.success(`已结账 ${created.close.closeNo}（${created.close.accountCount} 个账户）`)
    emit('saved')
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '结账失败')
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
  width: 380px;
}
.hint {
  font-size: 12px;
  line-height: 1.7;
  color: #94a3b8;
}
.option-name {
  margin-right: 8px;
}
.option-note {
  font-size: 12px;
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
.preview-line {
  font-size: 12px;
  color: #64748b;
  line-height: 1.8;
}
.preview-line strong {
  color: #334155;
}
.preview-warn {
  margin-top: 6px;
  font-size: 12px;
  color: #b45309;
  line-height: 1.7;
}
.footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
