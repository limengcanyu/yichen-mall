<template>
  <el-drawer
    :model-value="modelValue"
    :size="560"
    title="开票"
    @update:model-value="emit('update:modelValue', $event)"
    @open="load"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="head">
          <div class="head-main">
            <span class="yc-mono">{{ detail.invoice.orderNo }}</span>
            <el-tag size="small" effect="light" :type="invoiceStatusTagType(detail.invoice.status)">
              {{ detail.invoice.statusLabel }}
            </el-tag>
          </div>
          <span class="muted">{{ detail.invoice.titleTypeLabel }} · {{ detail.invoice.invoiceTypeLabel }}</span>
        </div>

        <div class="amount-cards">
          <div class="amount-card">
            <div class="label">申请金额（快照）</div>
            <div class="value">{{ money(detail.invoice.amount) }}</div>
          </div>
          <div class="amount-card" :class="{ warn: amountChanged(detail.invoice.amount, detail.payable) }">
            <div class="label">此刻可开票</div>
            <div class="value">{{ money(detail.payable) }}</div>
          </div>
        </div>

        <el-alert
          v-if="amountChanged(detail.invoice.amount, detail.payable)"
          type="error"
          class="banner"
          :closable="false"
          show-icon
          title="订单在申请后发生了退款，金额已变"
          :description="`服务端会按此刻可开票额 ${money(detail.payable)} 元比对快照，不一致直接拒绝。请驳回或让买家撤销后按新净额重新申请。`"
        />

        <div class="info-grid">
          <div class="info-line"><span class="k">抬头</span><span class="v">{{ detail.invoice.title }}</span></div>
          <div class="info-line">
            <span class="k">税号</span><span class="v yc-mono">{{ detail.invoice.taxNo || '—' }}</span>
          </div>
          <div class="info-line"><span class="k">接收邮箱</span><span class="v">{{ detail.invoice.email }}</span></div>
          <div class="info-line">
            <span class="k">订单状态</span>
            <span class="v">{{ detail.orderStatusLabel }}（实付 {{ money(detail.payAmount) }}）</span>
          </div>
          <div v-if="detail.invoice.remark" class="info-line">
            <span class="k">买家备注</span><span class="v">{{ detail.invoice.remark }}</span>
          </div>
        </div>

        <el-form label-width="92px" size="small" class="form">
          <el-form-item label="发票号" required>
            <el-input v-model="form.invoiceNo" maxlength="64" placeholder="税控 / 电子发票平台出具的真实号码" />
          </el-form-item>
          <el-form-item label="发票类型">
            <el-select v-model="form.invoiceType" class="full">
              <el-option label="电子普通发票" :value="INVOICE_TYPE_NORMAL" />
              <el-option label="增值税专用发票" :value="INVOICE_TYPE_SPECIAL" />
            </el-select>
          </el-form-item>
          <el-form-item label="开票日期">
            <el-date-picker
              v-model="form.issuedAt"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="默认今天，不能晚于今天"
              class="full"
            />
          </el-form-item>
          <el-form-item label="发票链接">
            <el-input v-model="form.invoiceUrl" maxlength="512" placeholder="PDF / OFD 链接，可空" />
          </el-form-item>
        </el-form>

        <div class="hint">
          开票后申请进入「已开票」，买家在订单详情能看到发票号与链接；金额是快照，之后改订单不回刷这张票。
        </div>

        <p v-if="blocked !== ''" class="blocked">{{ blocked }}</p>
      </template>
      <el-empty v-else description="申请不存在或已失效" />
    </div>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="blocked !== ''" @click="submit">确认开票</el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, reactive, ref } from 'vue'
import {
  adminOrderInvoiceDetail,
  adminOrderInvoiceIssue,
  type OrderInvoiceDetail,
} from '../api'
import {
  INVOICE_TYPE_NORMAL,
  INVOICE_TYPE_SPECIAL,
  amountChanged,
  invoiceStatusTagType,
  issueBlockedReason,
  issueFormBlockedReason,
  money,
} from '../utils/orderInvoice'

const props = defineProps<{
  modelValue: boolean
  invoiceId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

const detail = ref<OrderInvoiceDetail | null>(null)
const loading = ref(false)
const saving = ref(false)

const form = reactive({
  invoiceNo: '',
  invoiceType: INVOICE_TYPE_NORMAL as number,
  issuedAt: today(),
  invoiceUrl: '',
})

function today(): string {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
}

const blocked = computed(() => {
  if (!detail.value) return '申请不存在'
  const stateBlocked = issueBlockedReason(detail.value.invoice.status)
  if (stateBlocked !== '') return stateBlocked
  if (amountChanged(detail.value.invoice.amount, detail.value.payable)) {
    return `金额已变（快照 ${money(detail.value.invoice.amount)} / 此刻 ${money(detail.value.payable)}），不能开票`
  }
  return issueFormBlockedReason({ ...form, today: today() })
})

async function load() {
  if (props.invoiceId === null) return
  loading.value = true
  try {
    const data = await adminOrderInvoiceDetail(props.invoiceId)
    detail.value = data
    form.invoiceNo = data.invoice.invoiceNo || ''
    form.invoiceType = data.invoice.invoiceType || INVOICE_TYPE_NORMAL
    form.issuedAt = data.invoice.issuedAt || today()
    form.invoiceUrl = data.invoice.invoiceUrl || ''
  } catch (e) {
    detail.value = null
    ElMessage.error(e instanceof Error ? e.message : '申请详情加载失败')
  } finally {
    loading.value = false
  }
}

async function submit() {
  if (!detail.value || props.invoiceId === null) return
  if (blocked.value !== '') {
    ElMessage.warning(blocked.value)
    return
  }
  saving.value = true
  try {
    await adminOrderInvoiceIssue(props.invoiceId, {
      invoiceNo: form.invoiceNo.trim(),
      invoiceType: form.invoiceType,
      issuedAt: form.issuedAt || undefined,
      invoiceUrl: form.invoiceUrl.trim() || undefined,
    })
    ElMessage.success('已开票')
    emit('saved')
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '开票失败')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  min-height: 240px;
}
.head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.head-main {
  display: flex;
  align-items: center;
  gap: 8px;
}
.amount-cards {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.amount-card {
  padding: 10px 12px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
}
.amount-card.warn {
  border-color: #fecaca;
  background: #fef2f2;
}
.label {
  font-size: 12px;
  color: #94a3b8;
}
.value {
  font-size: 20px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
  margin-top: 2px;
}
.banner {
  margin-top: 10px;
}
.info-grid {
  margin-top: 12px;
  padding: 10px 12px;
  background: #f8fafc;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.9;
}
.info-line {
  display: flex;
  gap: 8px;
}
.k {
  color: #94a3b8;
  width: 64px;
  flex-shrink: 0;
}
.v {
  color: #334155;
  word-break: break-all;
}
.form {
  margin-top: 14px;
}
.full {
  width: 100%;
}
.hint {
  font-size: 12px;
  color: #64748b;
  line-height: 1.7;
}
.blocked {
  margin-top: 8px;
  font-size: 12px;
  color: #b91c1c;
}
.muted {
  color: #94a3b8;
}
</style>
