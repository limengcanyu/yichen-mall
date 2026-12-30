<template>
  <el-drawer
    :model-value="modelValue"
    :size="700"
    title="登记红字发票"
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="head">
          <span class="invoice-no yc-mono">{{ detail.invoice.invoiceNo }}</span>
          <span class="muted">{{ detail.invoice.supplierName || '—' }} · 开票 {{ detail.invoice.invoiceDate }}</span>
        </div>

        <div class="amounts">
          <div class="amount-card">
            <div class="amount-label">票面（不含税）</div>
            <div class="amount-value">{{ formatMoney(detail.invoice.amount) }}</div>
          </div>
          <div class="amount-card">
            <div class="amount-label">已红冲</div>
            <div class="amount-value">{{ formatMoney(detail.invoice.redAmount) }}</div>
          </div>
          <div class="amount-card">
            <div class="amount-label">还可冲（整票）</div>
            <div class="amount-value strong">{{ formatMoney(detail.redCap) }}</div>
          </div>
        </div>

        <el-form label-width="92px" size="default" class="form">
          <el-form-item label="红字发票号" required>
            <el-input v-model="redInvoiceNo" maxlength="64" placeholder="供应商红字发票号，例如 HZ20261230001" />
            <div class="hint">2~64 字，同一供应商内不能与已有红字发票重号。</div>
          </el-form-item>
          <el-form-item label="红冲日期" required>
            <el-date-picker
              v-model="redDate"
              type="date"
              value-format="YYYY-MM-DD"
              :disabled-date="disabledDate"
              placeholder="不早于原票开票日、不晚于今天"
              class="date"
            />
          </el-form-item>
          <el-form-item label="红冲原因" required>
            <el-input v-model="reason" maxlength="100" placeholder="例如：金额开错，供应商重开" />
          </el-form-item>
          <el-form-item label="备注">
            <el-input v-model="remark" type="textarea" :rows="2" maxlength="255" show-word-limit placeholder="可选" />
          </el-form-item>
        </el-form>

        <section class="block">
          <div class="block-head">
            <span class="block-title">逐行红冲（按到货单）</span>
            <span class="muted small">一行只能冲「本行开票 − 已红冲」，留空表示这次不冲这一行</span>
          </div>
          <el-table
            :data="lines"
            row-key="invoiceItemId"
            size="small"
            max-height="260"
            empty-text="这张票的每一行都已经冲满了"
          >
            <el-table-column label="到货单号" width="168">
              <template #default="{ row }"><span class="yc-mono">{{ row.receiptNo }}</span></template>
            </el-table-column>
            <el-table-column label="本行开票" width="96" align="right">
              <template #default="{ row }">{{ formatMoney(row.invoiceAmount) }}</template>
            </el-table-column>
            <el-table-column label="已红冲" width="96" align="right">
              <template #default="{ row }"><span class="muted">{{ formatMoney(row.redAmount) }}</span></template>
            </el-table-column>
            <el-table-column label="可再冲" width="96" align="right">
              <template #default="{ row }"><strong>{{ formatMoney(row.redCap) }}</strong></template>
            </el-table-column>
            <el-table-column label="本次红冲额" min-width="132" align="right">
              <template #default="{ row }">
                <el-input-number
                  v-model="row.amount"
                  :min="0.01"
                  :max="row.redCap"
                  :precision="2"
                  :step="10"
                  size="small"
                  controls-position="right"
                  placeholder="0.00"
                  class="amount-input"
                />
              </template>
            </el-table-column>
          </el-table>
        </section>

        <div class="totals">
          <span>红冲不含税 <strong>{{ formatMoney(total) }}</strong></span>
          <span>税额 <strong>{{ formatMoney(tax) }}</strong></span>
          <span class="muted small">税率按原票 {{ detail.invoice.taxRate }}% 重算</span>
        </div>

        <div v-if="blocked !== '' && touched" class="block-reason">{{ blocked }}</div>

        <div class="footnote">
          <p>
            <strong>逐行红冲</strong>：红冲额落在蓝字明细行上，不按比例摊到各到货单；红冲后
            「有效票已开票额」自动降为净额，可开票额度恢复、见票付款上限随之下降。
          </p>
          <p>
            <strong>不改票面、不改票状态</strong>：蓝字发票是开票事实，红冲只累加明细已冲额并留一张红字单；红冲不可撤销。
            已付超过净票额的部分留在台账上作「超付」提示——付款不因红冲而回退。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty">没有找到这张发票</div>
    </div>

    <template #footer>
      <div class="footer">
        <el-button size="small" @click="emit('update:modelValue', false)">取消</el-button>
        <el-button
          size="small"
          type="primary"
          :loading="saving"
          :disabled="blocked !== ''"
          :title="blocked"
          @click="save"
        >
          登记红冲
        </el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, ref } from 'vue'
import {
  adminPurchaseInvoiceDetail,
  adminPurchaseInvoiceRed,
  type PurchaseInvoiceDetail,
} from '../api'
import { amountText, INVOICE_STATUS_ACTIVE, taxAmountOf } from '../utils/purchaseInvoice'
import { redCapOf, redDraftBlockedReason, sumRedAmounts } from '../utils/purchaseInvoiceRed'
import { formatMoney } from '../utils/purchaseAmount'

const props = defineProps<{
  modelValue: boolean
  invoiceId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

interface RedLine {
  invoiceItemId: number
  receiptNo: string
  invoiceAmount: number
  redAmount: number
  redCap: number
  amount: number | undefined
}

const detail = ref<PurchaseInvoiceDetail | null>(null)
const loading = ref(false)
const saving = ref(false)
const touched = ref(false)
const redInvoiceNo = ref('')
const redDate = ref('')
const reason = ref('')
const remark = ref('')
const lines = ref<RedLine[]>([])

const today = new Date().toISOString().slice(0, 10)
const total = computed(() => sumRedAmounts(lines.value))
const tax = computed(() => taxAmountOf(total.value, detail.value?.invoice.taxRate ?? 0))
const blocked = computed(() =>
  redDraftBlockedReason({
    redInvoiceNo: redInvoiceNo.value,
    redDate: redDate.value,
    today,
    invoiceDate: detail.value?.invoice.invoiceDate ?? '',
    reason: reason.value,
    lines: lines.value.map(line => ({
      invoiceItemId: line.invoiceItemId,
      amount: line.amount,
      redCap: line.redCap,
    })),
  }),
)

/** 日期下界原票开票日、上界今天；两者都越界时禁用（disabled-date 只拿得到日期本身）。 */
function disabledDate(date: Date): boolean {
  const value = `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
  if (value > today) return true
  const invoiceDate = detail.value?.invoice.invoiceDate ?? ''
  return invoiceDate !== '' && value < invoiceDate
}

async function onOpen() {
  redInvoiceNo.value = ''
  redDate.value = today
  reason.value = ''
  remark.value = ''
  lines.value = []
  touched.value = false
  detail.value = null
  if (!props.invoiceId) return
  loading.value = true
  try {
    const data = await adminPurchaseInvoiceDetail(props.invoiceId)
    detail.value = data
    lines.value = data.items.map(item => ({
      invoiceItemId: item.id,
      receiptNo: item.receiptNo,
      invoiceAmount: item.invoiceAmount,
      redAmount: item.redAmount,
      redCap: redCapOf({ invoiceAmount: item.invoiceAmount, redAmount: item.redAmount }),
      amount: undefined,
    })).filter(line => line.redCap > 0)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '发票详情加载失败')
    detail.value = null
  } finally {
    loading.value = false
    touched.value = true
  }
}

async function save() {
  if (blocked.value !== '') {
    ElMessage.warning(blocked.value)
    return
  }
  if (!detail.value) return
  if (detail.value.invoice.status !== INVOICE_STATUS_ACTIVE) {
    ElMessage.warning('只有有效发票可以登记红冲')
    return
  }
  const filled = lines.value.filter(line => line.amount !== undefined && line.amount !== null && line.amount > 0)
  saving.value = true
  try {
    const saved = await adminPurchaseInvoiceRed(detail.value.invoice.id, {
      amount: sumRedAmounts(filled),
      redInvoiceNo: redInvoiceNo.value.trim(),
      redDate: redDate.value,
      reason: reason.value.trim(),
      remark: remark.value.trim() === '' ? undefined : remark.value.trim(),
      items: filled.map(line => ({ invoiceItemId: line.invoiceItemId, amount: line.amount as number })),
    })
    ElMessage.success(
      `已登记红字发票「${redInvoiceNo.value.trim()}」：本票累计已红冲 ${formatMoney(saved.invoice.redAmount)} 元`
      + `（还可冲 ${amountText(saved.redCap)}）`,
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
  padding: 0 20px 8px;
}
.head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.invoice-no {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.amounts {
  margin-top: 10px;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.amount-card {
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
}
.amount-label {
  font-size: 12px;
  color: #94a3b8;
}
.amount-value {
  margin-top: 2px;
  font-size: 18px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.amount-value.strong {
  color: #b45309;
}
.form {
  margin-top: 12px;
}
.date {
  width: 200px;
}
.hint {
  margin-top: 2px;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.6;
}
.block {
  margin-top: 6px;
}
.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}
.amount-input {
  width: 122px;
}
.totals {
  margin-top: 10px;
  display: flex;
  gap: 16px;
  align-items: baseline;
  justify-content: flex-end;
  font-size: 12px;
  color: #64748b;
}
.totals strong {
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.block-reason {
  margin-top: 12px;
  padding: 8px 12px;
  border-radius: 8px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  color: #b45309;
  font-size: 12px;
}
.small {
  font-size: 11px;
}
.muted {
  color: #94a3b8;
}
.empty {
  padding: 40px 0;
  text-align: center;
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
.footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
