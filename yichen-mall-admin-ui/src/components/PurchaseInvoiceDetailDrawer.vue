<template>
  <el-drawer
    :model-value="modelValue"
    :size="900"
    title="发票详情"
    @update:model-value="emit('update:modelValue', $event)"
    @open="load"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="head">
          <div class="head-main">
            <span class="invoice-no yc-mono">{{ detail.invoice.invoiceNo }}</span>
            <el-tag size="small" effect="light" :type="invoiceStatusTagType(detail.invoice.status)">
              {{ detail.invoice.statusLabel }}
            </el-tag>
            <el-tag size="small" effect="light" :type="invoicePayTagType(detail.invoice.payStatus)">
              {{ detail.invoice.payStatusLabel }}
            </el-tag>
            <span class="muted">{{ detail.invoice.supplierName || '—' }}</span>
          </div>
          <div class="head-actions">
            <el-button
              size="small"
              type="danger"
              plain
              :disabled="voidBlockedReason(detail.invoice.status) !== ''"
              :title="voidBlockedReason(detail.invoice.status)"
              @click="voidInvoice"
            >
              作废
            </el-button>
            <el-button size="small" :icon="Refresh" @click="load">刷新</el-button>
          </div>
        </div>

        <div class="meta">
          <span>开票日期 <b>{{ detail.invoice.invoiceDate }}</b></span>
          <span>登记人 <b>{{ detail.invoice.createdBy || '—' }}</b></span>
          <span>登记时间 <b>{{ formatTime(detail.invoice.createdAt) }}</b></span>
          <span>覆盖到货单 <b>{{ detail.invoice.itemCount }}</b></span>
        </div>

        <div class="amounts">
          <div class="amount-card">
            <div class="amount-label">不含税金额</div>
            <div class="amount-value">{{ formatMoney(detail.invoice.amount) }}</div>
          </div>
          <div class="amount-card">
            <div class="amount-label">税率</div>
            <div class="amount-value">{{ detail.invoice.taxRate }}%</div>
          </div>
          <div class="amount-card">
            <div class="amount-label">税额</div>
            <div class="amount-value">{{ formatMoney(detail.invoice.taxAmount) }}</div>
          </div>
          <div class="amount-card">
            <div class="amount-label">价税合计</div>
            <div class="amount-value strong">{{ formatMoney(detail.invoice.totalAmount) }}</div>
          </div>
          <div class="amount-card pay-card">
            <div class="amount-label">已付（按票冲销）</div>
            <div class="amount-value">{{ formatMoney(detail.invoice.paidAmount) }}</div>
            <div class="amount-sub muted">未付 {{ formatMoney(detail.invoice.unpaidAmount) }}</div>
          </div>
        </div>

        <el-alert
          v-if="detail.voidedAt"
          class="banner"
          type="info"
          :closable="false"
          show-icon
          :title="`已于 ${formatTime(detail.voidedAt)} 由 ${detail.voidedBy || '—'} 作废：${detail.voidReason || '—'}（额度已释放）`"
        />

        <div v-if="detail.invoice.remark" class="remark">备注：{{ detail.invoice.remark }}</div>

        <section class="block">
          <div class="block-title">开票明细（一行 = 一张到货单的本次开票额）</div>
          <el-table :data="detail.items" row-key="id" size="small" empty-text="没有明细">
            <el-table-column label="到货单号" width="176">
              <template #default="{ row }"><span class="yc-mono">{{ row.receiptNo }}</span></template>
            </el-table-column>
            <el-table-column label="本行开票" width="104" align="right">
              <template #default="{ row }"><strong>{{ formatMoney(row.invoiceAmount) }}</strong></template>
            </el-table-column>
            <el-table-column label="本行已付" width="100" align="right">
              <template #default="{ row }">
                {{ formatMoney(row.paidAmount) }}
                <div class="small muted">剩余 {{ formatMoney(remainingOf(row.invoiceAmount, row.paidAmount)) }}</div>
              </template>
            </el-table-column>
            <el-table-column label="入库金额" width="104" align="right">
              <template #default="{ row }">{{ amountText(row.payableAmount) }}</template>
            </el-table-column>
            <el-table-column label="累计开票" width="104" align="right">
              <template #default="{ row }">{{ amountText(row.invoicedAmount) }}</template>
            </el-table-column>
            <el-table-column label="开票前待开" width="108" align="right">
              <template #default="{ row }"><span class="muted">{{ amountText(row.openBefore) }}</span></template>
            </el-table-column>
            <el-table-column label="累计价差" min-width="96" align="right">
              <template #default="{ row }">
                <span :class="`tone-${diffTone(row.diffAfter)}`">{{ diffText(row.diffAfter) }}</span>
              </template>
            </el-table-column>
          </el-table>
        </section>

        <div class="footnote">
          <p>
            <strong>开票前待开</strong>是「这张发票之前还能开多少」（= 入库金额 − 其它有效发票已开），
            便于回看当时为什么开这个数；<strong>累计价差</strong>是累计开票与入库金额的差，超开为正、欠开为负。
          </p>
          <p>
            发票金额是<strong>登记时的快照</strong>：之后改成本价、补到货金额都不会回刷这里；
            作废不改明细，只是把整张票置为已作废、额度释放。
          </p>
          <p>
            <strong>本行已付</strong>是「这张票在这张到货单上被付掉多少」（只认有效付款单），
            剩余 = 本行开票 − 已付，正是付款抽屉里「票级剩余」的同一个数；撤销付款会自动回落。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty">没有找到这张发票</div>
    </div>

    <template #footer>
      <div class="footer">
        <el-button size="small" @click="emit('update:modelValue', false)">关闭</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { ref } from 'vue'
import {
  adminPurchaseInvoiceDetail,
  adminPurchaseInvoiceVoid,
  type PurchaseInvoiceDetail,
} from '../api'
import {
  amountText,
  diffText,
  diffTone,
  invoicePayTagType,
  invoiceStatusTagType,
  voidBlockedReason,
} from '../utils/purchaseInvoice'
import { formatMoney } from '../utils/purchaseAmount'

const props = defineProps<{
  modelValue: boolean
  invoiceId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  changed: []
}>()

const detail = ref<PurchaseInvoiceDetail | null>(null)
const loading = ref(false)

/** 票对剩余 = 本行开票 − 本行已付，负数收敛为 0（与后端 pairCapOf 同口径）。 */
function remainingOf(invoiceAmount: number | null | undefined, paid: number | null | undefined): number {
  const rest = (invoiceAmount ?? 0) - (paid ?? 0)
  return rest > 0 ? Math.round(rest * 100) / 100 : 0
}

function formatTime(value: string | null | undefined): string {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
}

async function load() {
  if (!props.invoiceId) {
    detail.value = null
    return
  }
  loading.value = true
  try {
    detail.value = await adminPurchaseInvoiceDetail(props.invoiceId)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '发票详情加载失败')
    detail.value = null
  } finally {
    loading.value = false
  }
}

/** 弹作废原因输入框：取消返回 null，确认返回 trim 后的原因。 */
async function promptVoidReason(message: string): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(message, '作废发票', {
      confirmButtonText: '作废',
      cancelButtonText: '取消',
      inputPlaceholder: '例如：发票号开错，供应商重开',
      inputValidator: (value: string) => (value && value.trim() !== '' ? true : '请填写作废原因'),
    })
    return result.value.trim()
  } catch {
    return null
  }
}

async function voidInvoice() {
  if (!detail.value) return
  const blocked = voidBlockedReason(detail.value.invoice.status)
  if (blocked !== '') {
    ElMessage.warning(blocked)
    return
  }
  const reason = await promptVoidReason(
    `作废「${detail.value.invoice.invoiceNo}」后额度自动释放（明细保留、可重新登记同号）。请填作废原因：`,
  )
  if (reason === null) return
  try {
    detail.value = await adminPurchaseInvoiceVoid(detail.value.invoice.id, { reason })
    ElMessage.success('已作废')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '作废失败')
  }
}
</script>

<style scoped>
.drawer-body {
  padding: 0 20px 8px;
  min-height: 200px;
}
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.head-main {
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
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.meta {
  margin-top: 6px;
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  font-size: 12px;
  color: #64748b;
}
.meta b {
  color: #0f172a;
  font-weight: 500;
}
.amounts {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}
.pay-card {
  background: #f8fafc;
}
.amount-sub {
  margin-top: 2px;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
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
.banner {
  margin-top: 12px;
}
.remark {
  margin-top: 10px;
  font-size: 12px;
  color: #64748b;
  line-height: 1.7;
}
.block {
  margin-top: 14px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  margin-bottom: 8px;
}
.tone-zero {
  color: #64748b;
}
.tone-plus {
  color: #b91c1c;
}
.tone-minus {
  color: #b45309;
}
.tone-none {
  color: #94a3b8;
}
.muted {
  color: #94a3b8;
}
.small {
  font-size: 11px;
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
