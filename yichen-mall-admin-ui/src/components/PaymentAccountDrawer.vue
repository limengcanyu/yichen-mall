<template>
  <el-drawer
    :model-value="modelValue"
    :size="560"
    :title="isEdit ? '编辑资金账户' : '新建资金账户'"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div class="drawer-body">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px" size="small">
        <el-form-item v-if="!isEdit" label="账户编码">
          <el-input
            v-model="form.code"
            maxlength="32"
            placeholder="留空自动生成 AC0001"
            class="mono"
          />
          <div class="hint">{{ ACCOUNT_CODE_RULE }}</div>
        </el-form-item>
        <el-form-item v-else label="账户编码">
          <span class="yc-mono">{{ account?.code || '—' }}</span>
          <div class="hint">编码建后不可改（改名会保留历史付款单上的名称快照）</div>
        </el-form-item>

        <el-form-item label="账户名称" prop="name">
          <el-input v-model="form.name" maxlength="64" placeholder="如 招商银行基本户 / 现金备用金" />
        </el-form-item>

        <el-form-item label="类型" prop="type">
          <el-radio-group v-model="form.type">
            <el-radio-button v-for="item in ACCOUNT_TYPE_OPTIONS" :key="item.value" :value="item.value">
              {{ item.label }}
            </el-radio-button>
          </el-radio-group>
          <div class="hint">
            {{
              bankNameRequired(form.type)
                ? '银行账户要填开户行；登记付款时会默认带出「银行转账」'
                : '现金/第三方不填开户行；登记付款时默认带出现金 / 其它'
            }}
          </div>
        </el-form-item>

        <el-form-item v-if="bankNameRequired(form.type)" label="开户行" prop="bankName">
          <el-input v-model="form.bankName" maxlength="64" placeholder="如 招商银行上海分行" />
        </el-form-item>

        <el-form-item label="账号">
          <el-input v-model="form.accountNo" maxlength="64" placeholder="可选，库里明文存、页面只显示末四位" />
        </el-form-item>

        <el-form-item label="收款渠道">
          <el-select v-model="form.channelCode" clearable placeholder="不绑定 = 不接收回款" class="channel">
            <el-option v-for="item in CHANNEL_OPTIONS" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
          <div class="hint">
            绑定后，该渠道支付成功的回款自动归到这个账户；一个渠道只能绑一个账户。
          </div>
        </el-form-item>

        <el-form-item label="期初余额">
          <el-input-number
            v-model="form.openingBalance"
            :precision="2"
            :step="100"
            :controls="false"
            class="num"
            placeholder="0.00"
          />
          <div class="hint">
            余额 = 期初 + 回款 − 有效付款 − 有效费用（现算，不落库）；付超了会显示负数，系统不拦
          </div>
        </el-form-item>

        <el-form-item label="期初日期">
          <el-date-picker
            v-model="form.openingDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="可选"
            :disabled-date="disableFuture"
            class="date"
          />
          <div class="hint">{{ openingDateHint(form.openingDate) }}</div>
        </el-form-item>

        <el-form-item label="排序">
          <el-input-number v-model="form.sortNo" :min="0" :max="9999" :step="10" class="num" />
          <div class="hint">小的在前（付款登记下拉也按这个顺序）</div>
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
          {{ isEdit ? '保存' : '新建' }}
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
  adminPaymentAccountCreate,
  adminPaymentAccountUpdate,
  type PaymentAccountRow,
  type PaymentAccountSaveBody,
} from '../api'
import {
  ACCOUNT_CODE_RULE,
  ACCOUNT_TYPE_BANK,
  ACCOUNT_TYPE_OPTIONS,
  bankNameRequired,
  normalizeAccountCode,
  openingDateHint,
  validateAccountCode,
} from '../utils/paymentAccount'
import { CHANNEL_OPTIONS, normalizeChannel, validateChannel } from '../utils/cashJournal'

const props = defineProps<{
  modelValue: boolean
  account: PaymentAccountRow | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

const isEdit = computed(() => !!props.account)
const formRef = ref<FormInstance>()
const saving = ref(false)

const form = reactive<{
  code: string
  name: string
  type: number
  bankName: string
  accountNo: string
  channelCode: string
  openingBalance: number | null
  openingDate: string | null
  sortNo: number | null
  remark: string
}>({
  code: '',
  name: '',
  type: ACCOUNT_TYPE_BANK,
  bankName: '',
  accountNo: '',
  channelCode: '',
  openingBalance: 0,
  openingDate: null,
  sortNo: 10,
  remark: '',
})

const rules: FormRules = {
  name: [{ required: true, message: '请填写账户名称', trigger: 'blur' }],
  type: [{ required: true, message: '请选择账户类型', trigger: 'change' }],
  bankName: [
    {
      validator: (_rule, value: string, callback) => {
        if (bankNameRequired(form.type) && !(value ?? '').trim()) {
          callback(new Error('银行账户请填写开户行'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

function disableFuture(date: Date) {
  const today = new Date()
  today.setHours(23, 59, 59, 999)
  return date.getTime() > today.getTime()
}

function onOpen() {
  const account = props.account
  form.code = account?.code ?? ''
  form.name = account?.name ?? ''
  form.type = account?.type ?? ACCOUNT_TYPE_BANK
  form.bankName = account?.bankName ?? ''
  form.accountNo = ''
  form.channelCode = account?.channelCode ?? ''
  form.openingBalance = account?.openingBalance ?? 0
  form.openingDate = account?.openingDate ?? null
  form.sortNo = account?.sortNo ?? 10
  form.remark = account?.remark ?? ''
  formRef.value?.clearValidate()
}

async function save() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) {
    return
  }
  if (!isEdit.value) {
    const codeError = validateAccountCode(form.code)
    if (codeError) {
      ElMessage.warning(codeError)
      return
    }
  }
  const channelError = validateChannel(form.channelCode)
  if (channelError) {
    ElMessage.warning(channelError)
    return
  }
  const body: PaymentAccountSaveBody = {
    name: form.name.trim(),
    type: form.type,
    bankName: bankNameRequired(form.type) ? form.bankName.trim() : null,
    accountNo: form.accountNo.trim() === '' ? null : form.accountNo.trim(),
    channelCode: normalizeChannel(form.channelCode),
    openingBalance: form.openingBalance ?? 0,
    openingDate: form.openingDate,
    sortNo: form.sortNo ?? 0,
    remark: form.remark.trim() === '' ? null : form.remark.trim(),
  }
  if (!isEdit.value) {
    body.code = normalizeAccountCode(form.code)
  }
  saving.value = true
  try {
    if (isEdit.value && props.account) {
      await adminPaymentAccountUpdate(props.account.id, body)
      ElMessage.success('已保存')
    } else {
      const created = await adminPaymentAccountCreate(body)
      ElMessage.success(`已新建账户 ${created.code ?? created.name}`)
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
.hint {
  font-size: 12px;
  line-height: 1.7;
  color: #94a3b8;
}
.num {
  width: 160px;
}
.channel {
  width: 200px;
}
.date {
  width: 160px;
}
.mono :deep(input) {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
