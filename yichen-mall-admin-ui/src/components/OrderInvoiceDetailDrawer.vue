<template>
  <el-drawer
    :model-value="modelValue"
    :size="760"
    title="开票申请详情"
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
            <span class="muted">{{ detail.invoice.titleTypeLabel }} · {{ detail.invoice.invoiceTypeLabel }}</span>
          </div>
          <el-button size="small" :icon="Refresh" @click="load">刷新</el-button>
        </div>

        <div class="amount-grid">
          <div class="amount-card">
            <div class="label">实付金额</div>
            <div class="value">{{ money(detail.payAmount) }}</div>
          </div>
          <div class="amount-card">
            <div class="label">已退商品额</div>
            <div class="value">{{ money(detail.refundedAmount) }}</div>
          </div>
          <div class="amount-card">
            <div class="label">已退运费</div>
            <div class="value">{{ money(detail.refundedFreight) }}</div>
          </div>
          <div class="amount-card">
            <div class="label">退款合计</div>
            <div class="value">{{ money(detail.refundedTotal) }}</div>
          </div>
          <div class="amount-card" :class="{ warn: amountChanged(detail.invoice.amount, detail.payable) }">
            <div class="label">此刻可开票</div>
            <div class="value">{{ money(detail.payable) }}</div>
          </div>
          <div class="amount-card" :class="{ red: detail.invoice.redAmount > 0 }">
            <div class="label">已红冲</div>
            <div class="value">{{ money(detail.invoice.redAmount) }}</div>
          </div>
        </div>

        <el-alert
          v-if="amountChanged(detail.invoice.amount, detail.payable)"
          type="warning"
          class="banner"
          :closable="false"
          show-icon
          :title="`申请金额 ${money(detail.invoice.amount)} 元，此刻可开票 ${money(detail.payable)} 元`"
          description="退款后金额已变：直接开票会被服务端拒绝，需要买家撤销后按新净额重新申请。"
        />

        <section class="block">
          <div class="block-title">申请信息</div>
          <div class="info-grid">
            <div class="info-line"><span class="k">订单状态</span><span class="v">{{ detail.orderStatusLabel }}</span></div>
            <div class="info-line"><span class="k">申请金额</span><span class="v">{{ money(detail.invoice.amount) }}</span></div>
            <div class="info-line"><span class="k">发票抬头</span><span class="v">{{ detail.invoice.title }}</span></div>
            <div class="info-line"><span class="k">税号</span><span class="v yc-mono">{{ detail.invoice.taxNo || '—' }}</span></div>
            <div class="info-line"><span class="k">接收邮箱</span><span class="v">{{ detail.invoice.email }}</span></div>
            <div class="info-line"><span class="k">发票类型</span><span class="v">{{ detail.invoice.invoiceTypeLabel }}</span></div>
            <div class="info-line"><span class="k">申请时间</span><span class="v">{{ formatTime(detail.invoice.createdAt) }}</span></div>
            <div v-if="detail.invoice.remark" class="info-line">
              <span class="k">买家备注</span><span class="v">{{ detail.invoice.remark }}</span>
            </div>
          </div>
        </section>

        <section v-if="detail.invoice.status === INVOICE_STATUS_ISSUED" class="block">
          <div class="block-title">开票结果</div>
          <div class="info-grid">
            <div class="info-line">
              <span class="k">发票号</span><span class="v yc-mono">{{ detail.invoice.invoiceNo || '—' }}</span>
            </div>
            <div class="info-line"><span class="k">开票日期</span><span class="v">{{ detail.invoice.issuedAt || '—' }}</span></div>
            <div class="info-line"><span class="k">开票人</span><span class="v">{{ detail.invoice.issuedBy || '—' }}</span></div>
            <div v-if="detail.invoice.invoiceUrl" class="info-line">
              <span class="k">发票链接</span>
              <span class="v"><a :href="detail.invoice.invoiceUrl" target="_blank" rel="noreferrer">{{ detail.invoice.invoiceUrl }}</a></span>
            </div>
          </div>
        </section>

        <section v-if="detail.invoice.status === INVOICE_STATUS_REJECTED" class="block">
          <div class="block-title">驳回记录</div>
          <div class="info-grid">
            <div class="info-line"><span class="k">驳回原因</span><span class="v">{{ detail.invoice.rejectReason || '—' }}</span></div>
            <div class="info-line"><span class="k">驳回人</span><span class="v">{{ detail.invoice.rejectedBy || '—' }}</span></div>
            <div class="info-line"><span class="k">驳回时间</span><span class="v">{{ formatTime(detail.invoice.rejectedAt) }}</span></div>
          </div>
        </section>

        <section v-if="detail.invoice.status === INVOICE_STATUS_CANCELED" class="block">
          <div class="block-title">撤销记录</div>
          <div class="info-grid">
            <div class="info-line"><span class="k">撤销时间</span><span class="v">{{ formatTime(detail.invoice.canceledAt) }}</span></div>
          </div>
        </section>

        <section v-if="detail.invoice.status === INVOICE_STATUS_ISSUED" class="block">
          <div class="block-head">
            <div class="block-title">红冲记录</div>
            <el-tag size="small" effect="plain" :type="redTagType(detail.invoice.redStatus)">
              {{ detail.invoice.redStatusLabel }}
            </el-tag>
          </div>
          <div v-if="detail.reds.length === 0" class="empty-line">
            <template v-if="detail.invoice.redStatus === RED_NONE">
              订单尚未发生退款，无需红冲。
            </template>
            <template v-else>
              还有 {{ money(detail.invoice.redRemain) }} 元可红冲 —— 在台账点「红冲」登记红字发票。
            </template>
          </div>
          <el-table v-else :data="detail.reds" size="small" row-key="id">
            <el-table-column label="红冲单号" min-width="140">
              <template #default="{ row }"><span class="yc-mono">{{ row.redNo }}</span></template>
            </el-table-column>
            <el-table-column label="红冲金额" width="104" align="right">
              <template #default="{ row }"><strong>{{ money(row.amount) }}</strong></template>
            </el-table-column>
            <el-table-column label="红字发票号" min-width="160">
              <template #default="{ row }"><span class="yc-mono">{{ row.redInvoiceNo }}</span></template>
            </el-table-column>
            <el-table-column label="红冲日期" width="104">
              <template #default="{ row }">{{ row.redDate }}</template>
            </el-table-column>
            <el-table-column label="原因" min-width="150" show-overflow-tooltip>
              <template #default="{ row }">{{ row.reason }}</template>
            </el-table-column>
            <el-table-column label="登记人" width="92">
              <template #default="{ row }">{{ row.createdBy || '—' }}</template>
            </el-table-column>
          </el-table>
          <div v-if="detail.reds.length > 0 && detail.invoice.redRemain > 0" class="empty-line">
            还有 {{ money(detail.invoice.redRemain) }} 元可红冲。
          </div>
        </section>

        <div class="footnote">
          可开票额 = 实付 − 已退商品额 − 已退运费（含运费）；开票只改申请状态，不动订单、库存、积分与券。
          开票后退款的，可红冲额 = min(票面, 退款合计) − 已红冲，红冲只登记、不改票面与票状态。
        </div>
      </template>
      <el-empty v-else description="申请不存在或已失效" />
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { ref } from 'vue'
import { adminOrderInvoiceDetail, type OrderInvoiceDetail } from '../api'
import {
  INVOICE_STATUS_CANCELED,
  INVOICE_STATUS_ISSUED,
  INVOICE_STATUS_REJECTED,
  amountChanged,
  invoiceStatusTagType,
  money,
} from '../utils/orderInvoice'
import { RED_NONE, redTagType } from '../utils/orderInvoiceRed'

const props = defineProps<{
  modelValue: boolean
  invoiceId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  changed: []
}>()

const detail = ref<OrderInvoiceDetail | null>(null)
const loading = ref(false)

function formatTime(value: string | null | undefined): string {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 19)
}

async function load() {
  emit('changed')
  if (props.invoiceId === null) return
  loading.value = true
  try {
    detail.value = await adminOrderInvoiceDetail(props.invoiceId)
  } catch (e) {
    detail.value = null
    ElMessage.error(e instanceof Error ? e.message : '申请详情加载失败')
  } finally {
    loading.value = false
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
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}
.head-main {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.amount-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.amount-card {
  padding: 10px 12px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
}
.amount-card.warn {
  border-color: #fde68a;
  background: #fffbeb;
}
.amount-card.red {
  border-color: #fecaca;
  background: #fef2f2;
}
.block-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}
.block-head .block-title {
  margin-bottom: 0;
}
.empty-line {
  font-size: 12px;
  color: #94a3b8;
  padding: 6px 2px;
}
.label {
  font-size: 12px;
  color: #94a3b8;
}
.value {
  font-size: 18px;
  font-weight: 600;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
  margin-top: 2px;
}
.banner {
  margin-top: 10px;
}
.block {
  margin-top: 16px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  margin-bottom: 6px;
}
.info-grid {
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
  width: 76px;
  flex-shrink: 0;
}
.v {
  color: #334155;
  word-break: break-all;
}
.footnote {
  margin-top: 16px;
  font-size: 12px;
  line-height: 1.8;
  color: #64748b;
}
.muted {
  color: #94a3b8;
}
</style>
