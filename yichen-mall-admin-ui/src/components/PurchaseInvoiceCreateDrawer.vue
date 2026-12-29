<template>
  <el-drawer
    :model-value="modelValue"
    :size="760"
    title="登记采购发票"
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div class="drawer-body">
      <el-form label-width="92px" size="default">
        <el-form-item label="供应商" required>
          <el-select v-model="supplierId" filterable placeholder="选一家供应商" class="wide" @change="onSupplierChange">
            <el-option v-for="item in suppliers" :key="item.id" :label="item.name" :value="item.id">
              <span class="option-name">{{ item.name }}</span>
              <span class="option-note">{{ item.code || '—' }} · 账期 {{ item.paymentDays }} 天</span>
            </el-option>
          </el-select>
          <div class="hint">一张发票只对一家供应商；未指定供应商的到货单不能开票。</div>
        </el-form-item>
        <el-form-item label="发票号" required>
          <el-input v-model="invoiceNo" maxlength="32" placeholder="供应商发票号，例如 FP20261228001" />
        </el-form-item>
        <el-form-item label="开票日期" required>
          <el-date-picker
            v-model="invoiceDate"
            type="date"
            value-format="YYYY-MM-DD"
            :disabled-date="isFuture"
            placeholder="不晚于今天"
            class="date"
          />
        </el-form-item>
        <el-form-item label="税率" required>
          <el-select v-model="taxRate" class="rate">
            <el-option v-for="rate in INVOICE_TAX_RATES" :key="rate" :label="`${rate}%`" :value="rate" />
          </el-select>
          <div class="hint">只收 0 / 6 / 9 / 13 四档；税额 = 不含税 × 税率 / 100，2 位四舍五入。</div>
        </el-form-item>
        <el-form-item label="备注">
          <el-input
            v-model="remark"
            type="textarea"
            :rows="2"
            maxlength="255"
            show-word-limit
            placeholder="可选，最多 255 字"
          />
        </el-form-item>
      </el-form>

      <section class="block">
        <div class="block-head">
          <span class="block-title">可开票到货单</span>
          <span class="muted small">
            <template v-if="supplierId">
              待开 {{ openTotals.receiptCount }} 张 · 合计 {{ formatMoney(openTotals.openAmount) }}
              <template v-if="openTotals.pendingCostCount > 0">
                · {{ openTotals.pendingCostCount }} 张金额待补（不进清单）
              </template>
            </template>
            <template v-else>先选供应商</template>
          </span>
        </div>
        <el-table
          ref="tableRef"
          v-loading="loadingOpen"
          :data="openRows"
          row-key="receiptId"
          size="small"
          max-height="240"
          empty-text="这家供应商当前没有待开票的到货单"
          @selection-change="onSelectionChange"
        >
          <el-table-column type="selection" width="40" reserve-selection />
          <el-table-column label="到货单号" width="168">
            <template #default="{ row }"><span class="yc-mono">{{ row.receiptNo }}</span></template>
          </el-table-column>
          <el-table-column label="到货时间" width="140">
            <template #default="{ row }"><span class="yc-mono small">{{ formatTime(row.arrivedAt) }}</span></template>
          </el-table-column>
          <el-table-column label="入库金额" width="110" align="right">
            <template #default="{ row }">{{ formatMoney(row.payableAmount) }}</template>
          </el-table-column>
          <el-table-column label="已开票" width="110" align="right">
            <template #default="{ row }"><span class="muted">{{ formatMoney(row.invoicedAmount) }}</span></template>
          </el-table-column>
          <el-table-column label="待开票" min-width="110" align="right">
            <template #default="{ row }"><strong>{{ formatMoney(row.openAmount) }}</strong></template>
          </el-table-column>
        </el-table>
      </section>

      <section v-if="lines.length > 0" class="block">
        <div class="block-head">
          <span class="block-title">本次开票（{{ lines.length }} 张到货单）</span>
          <span class="muted small">默认按待开票额全额开，可逐行改小；合计 {{ formatMoney(totals.amount) }}</span>
        </div>
        <el-table :data="lines" row-key="receiptId" size="small" max-height="220">
          <el-table-column label="到货单号" width="168">
            <template #default="{ row }"><span class="yc-mono">{{ row.receiptNo }}</span></template>
          </el-table-column>
          <el-table-column label="待开票额" width="110" align="right">
            <template #default="{ row }"><span class="muted">{{ formatMoney(row.openAmount) }}</span></template>
          </el-table-column>
          <el-table-column label="本次开票（不含税）" min-width="150" align="right">
            <template #default="{ row }">
              <el-input-number
                v-model="row.amount"
                :min="0.01"
                :max="roundUp(row.openAmount)"
                :precision="2"
                :step="100"
                size="small"
                controls-position="right"
                class="amount-input"
              />
            </template>
          </el-table-column>
          <el-table-column label="移除" width="64" align="right">
            <template #default="{ row }">
              <el-button link type="danger" @click="removeLine(row.receiptId)">移除</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="totals">
          <span>不含税 <strong>{{ formatMoney(totals.amount) }}</strong></span>
          <span>税额 <strong>{{ formatMoney(totals.tax) }}</strong></span>
          <span>价税合计 <strong>{{ formatMoney(totals.total) }}</strong></span>
        </div>
      </section>

      <div v-if="blocked !== '' && touched" class="block-reason">{{ blocked }}</div>

      <div class="footnote">
        <p>
          <strong>逐单不超待开票额</strong>：待开票 = 入库金额 − 该单其它有效发票已开，允许 1 分容差；
          超了后端会拒绝并给出「待开票 X 元，本次 Y 元」。
        </p>
        <p>
          <strong>金额服务端重算</strong>：不含税 = Σ 明细，税额 = 不含税 × 税率 / 100（2 位四舍五入），价税合计 = 两者相加。
          前端这里的数字只是填的时候的预估。
        </p>
      </div>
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
          登记发票
        </el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, ref } from 'vue'
import {
  adminPurchaseInvoiceCreate,
  adminPurchaseInvoiceOpenReceipts,
  adminSuppliers,
  type PurchaseInvoiceOpenReceipt,
  type SupplierRow,
} from '../api'
import {
  INVOICE_TOLERANCE,
  INVOICE_TAX_RATES,
  draftBlockedReason,
  draftTotals,
} from '../utils/purchaseInvoice'
import { formatMoney } from '../utils/purchaseAmount'

defineProps<{ modelValue: boolean }>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

interface DraftLine {
  receiptId: number
  receiptNo: string
  amount: number
  openAmount: number
}

const suppliers = ref<SupplierRow[]>([])
const openRows = ref<PurchaseInvoiceOpenReceipt[]>([])
const openTotals = ref({ receiptCount: 0, openAmount: 0, pendingCostCount: 0 })
const loadingOpen = ref(false)
const supplierId = ref<number | null>(null)
const invoiceNo = ref('')
const invoiceDate = ref('')
const taxRate = ref(13)
const remark = ref('')
const lines = ref<DraftLine[]>([])
const saving = ref(false)
const touched = ref(false)
const tableRef = ref()

const totals = computed(() => draftTotals(lines.value, taxRate.value))
const today = new Date().toISOString().slice(0, 10)
const blocked = computed(() =>
  draftBlockedReason({
    supplierId: supplierId.value,
    invoiceNo: invoiceNo.value,
    invoiceDate: invoiceDate.value,
    taxRate: taxRate.value,
    today,
    lines: lines.value.map(line => ({
      receiptId: line.receiptId,
      amount: line.amount,
      openAmount: line.openAmount,
    })),
  }),
)

function isFuture(date: Date): boolean {
  return date.getTime() > Date.now()
}

/** 输入上限：待开票额 + 1 分容差（后端同口径），保留两位。 */
function roundUp(value: number): number {
  return Math.round((value + INVOICE_TOLERANCE) * 100) / 100
}

async function onOpen() {
  supplierId.value = null
  invoiceNo.value = ''
  invoiceDate.value = today
  taxRate.value = 13
  remark.value = ''
  lines.value = []
  openRows.value = []
  openTotals.value = { receiptCount: 0, openAmount: 0, pendingCostCount: 0 }
  touched.value = false
  tableRef.value?.clearSelection()
  await loadSuppliers()
}

async function loadSuppliers() {
  try {
    const data = await adminSuppliers({ pageSize: 100 })
    suppliers.value = data.records
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '供应商列表加载失败')
    suppliers.value = []
  }
}

async function onSupplierChange() {
  lines.value = []
  await loadOpen()
}

async function loadOpen() {
  if (!supplierId.value) {
    openRows.value = []
    return
  }
  loadingOpen.value = true
  try {
    const data = await adminPurchaseInvoiceOpenReceipts({ supplierId: supplierId.value, limit: 200 })
    openRows.value = data.records
    openTotals.value = data.totals
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '可开票到货单加载失败')
    openRows.value = []
  } finally {
    loadingOpen.value = false
    touched.value = true
  }
}

function onSelectionChange(selected: PurchaseInvoiceOpenReceipt[]) {
  touched.value = true
  const existing = new Map(lines.value.map(line => [line.receiptId, line]))
  const next: DraftLine[] = []
  for (const row of selected) {
    const kept = existing.get(row.receiptId)
    next.push(kept ?? {
      receiptId: row.receiptId,
      receiptNo: row.receiptNo,
      amount: row.openAmount,
      openAmount: row.openAmount,
    })
  }
  lines.value = next
}

function removeLine(receiptId: number) {
  lines.value = lines.value.filter(line => line.receiptId !== receiptId)
  const row = openRows.value.find(item => item.receiptId === receiptId)
  if (row) tableRef.value?.toggleRowSelection(row, false)
}

async function save() {
  if (blocked.value !== '') {
    ElMessage.warning(blocked.value)
    return
  }
  saving.value = true
  try {
    const result = await adminPurchaseInvoiceCreate({
      supplierId: supplierId.value as number,
      invoiceNo: invoiceNo.value.trim(),
      invoiceDate: invoiceDate.value,
      taxRate: taxRate.value,
      remark: remark.value.trim() === '' ? undefined : remark.value.trim(),
      items: lines.value.map(line => ({ receiptId: line.receiptId, amount: line.amount })),
    })
    ElMessage.success(
      `已登记「${result.invoiceNo}」：不含税 ${formatMoney(result.amount)} + 税额 ${formatMoney(result.taxAmount)}`
      + ` = ${formatMoney(result.totalAmount)}，覆盖 ${result.itemCount} 张到货单`,
    )
    emit('update:modelValue', false)
    emit('saved')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记失败')
  } finally {
    saving.value = false
  }
}

/** 到货时间只到分钟就够（登记看的是日期）；与页面其他处同一展示口径。 */
function formatTime(value: string | null | undefined): string {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
}
</script>



<style scoped>
.drawer-body {
  padding: 0 20px 8px;
}
.wide {
  width: 100%;
}
.date {
  width: 200px;
}
.rate {
  width: 120px;
}
.option-name {
  margin-right: 8px;
}
.option-note {
  color: #94a3b8;
  font-size: 12px;
}
.hint {
  margin-top: 2px;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.6;
}
.block {
  margin-top: 14px;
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
  width: 132px;
}
.totals {
  margin-top: 8px;
  display: flex;
  gap: 18px;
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
