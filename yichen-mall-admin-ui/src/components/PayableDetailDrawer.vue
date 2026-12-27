<template>
  <el-drawer
    :model-value="modelValue"
    :size="1000"
    title="应付详情"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="head-card">
          <div class="head-main">
            <div class="head-line">
              <span class="yc-mono strong receipt-no">{{ detail.payable.receiptNo }}</span>
              <el-tag size="small" :type="statusTagTypeOf(detail.payable.status)" effect="light">
                {{ detail.payable.statusLabel }}
              </el-tag>
              <el-tag v-if="detail.payable.overdue" size="small" type="danger" effect="light">
                {{ overdueTextOf(detail.payable) }}
              </el-tag>
            </div>
            <div class="head-sub muted">
              补货单 <span class="yc-mono">{{ detail.payable.replenishNo }}</span> · 供应商
              {{ detail.payable.supplierName }} · 到货
              {{ dateTimeText(detail.payable.arrivedAt) }} · 到期 {{ dueTextOf(detail.payable) }}
            </div>
          </div>
          <div class="head-actions">
            <el-tooltip
              v-if="!canPayOf(detail.payable)"
              :content="payBlockReasonOf(detail.payable) || '不可付款'"
              placement="top"
            >
              <span class="disabled-btn">登记付款</span>
            </el-tooltip>
            <el-button v-else type="primary" :icon="Wallet" @click="pay">登记付款</el-button>
          </div>
        </div>

        <div class="amount-row">
          <div class="amount-card">
            <div class="amount-label">应付</div>
            <div class="amount-value" :class="{ muted: detail.payable.payableAmount == null }">
              {{ moneyText(detail.payable.payableAmount) }}
            </div>
          </div>
          <div class="amount-card">
            <div class="amount-label">已付</div>
            <div class="amount-value paid">{{ moneyText(detail.payable.paidAmount) }}</div>
          </div>
          <div class="amount-card">
            <div class="amount-label">未付</div>
            <div class="amount-value" :class="{ warn: (detail.payable.unpaidAmount ?? 0) > 0 }">
              {{ moneyText(detail.payable.unpaidAmount) }}
            </div>
          </div>
          <div class="amount-card">
            <div class="amount-label">付款进度</div>
            <div class="amount-value">{{ payProgressOf(detail.payable) }}%</div>
            <el-progress
              :percentage="payProgressOf(detail.payable)"
              :status="detail.payable.status === STATUS_PAID ? 'success' : undefined"
              :stroke-width="6"
              :show-text="false"
            />
          </div>
        </div>

        <div v-if="detail.payable.status === STATUS_PENDING_COST" class="pending-tip">
          这张到货单有 <strong>{{ detail.payable.missingCostRows }}</strong> 行入库明细缺成本价，
          金额算不出来（缺价不当作
          0），所以<strong>不能登记付款</strong>。先去商品里补成本价，再回来付款。
        </div>

        <section class="block">
          <div class="block-head">
            <span class="block-title">到货明细</span>
            <span class="muted">应付 =（合格 + 让步）× 下单成本价快照；拒收件不计</span>
          </div>
          <el-table :data="detail.lines" size="small" row-key="itemId" empty-text="没有明细行">
            <el-table-column label="SKU" min-width="220">
              <template #default="{ row }">
                <div class="yc-mono strong">{{ row.skuNo }}</div>
                <div class="sub-line muted">{{ row.skuName }}</div>
              </template>
            </el-table-column>
            <el-table-column label="到货" width="90" align="right">
              <template #default="{ row }">{{ row.arrivedQty }}</template>
            </el-table-column>
            <el-table-column label="入库" width="90" align="right">
              <template #default="{ row }">{{ row.receivedQty }}</template>
            </el-table-column>
            <el-table-column label="拒收" width="90" align="right">
              <template #default="{ row }">
                <span :class="{ up: row.rejectedQty > 0 }">{{ row.rejectedQty }}</span>
              </template>
            </el-table-column>
            <el-table-column label="成本价" width="110" align="right">
              <template #default="{ row }">
                <span :class="{ muted: row.unitPrice == null }">{{
                  moneyText(row.unitPrice)
                }}</span>
              </template>
            </el-table-column>
            <el-table-column label="行金额" width="130" align="right">
              <template #default="{ row }">
                <span :class="{ muted: row.lineAmount == null }">{{
                  moneyText(row.lineAmount)
                }}</span>
              </template>
            </el-table-column>
          </el-table>
        </section>

        <section class="block">
          <div class="block-head">
            <span class="block-title">付款记录</span>
            <span class="muted">含已撤销（撤了也留痕，金额不回填此处）</span>
          </div>
          <el-table
            :data="detail.payments"
            size="small"
            row-key="paymentId"
            empty-text="还没付过款"
          >
            <el-table-column label="付款单号" min-width="180">
              <template #default="{ row }">
                <span class="yc-mono">{{ row.paymentNo }}</span>
              </template>
            </el-table-column>
            <el-table-column label="付款时间" width="150">
              <template #default="{ row }">{{ dateTimeText(row.paidAt) }}</template>
            </el-table-column>
            <el-table-column label="金额" width="130" align="right">
              <template #default="{ row }">
                <span :class="{ 'voided-text': row.status === 1 }">{{
                  moneyText(row.amount)
                }}</span>
              </template>
            </el-table-column>
            <el-table-column label="方式" width="100">
              <template #default="{ row }">{{ row.methodLabel }}</template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="paymentStatusTagTypeOf(row.status)" effect="light">
                  {{ row.statusLabel }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="登记人" width="110">
              <template #default="{ row }">{{ row.createdBy || '—' }}</template>
            </el-table-column>
            <el-table-column label="备注 / 撤销原因" min-width="180">
              <template #default="{ row }">
                <span class="muted">{{ row.remark || '—' }}</span>
                <div v-if="row.voidReason" class="sub-line up">
                  撤销：{{ row.voidReason }}（{{ dateTimeText(row.voidedAt) }}）
                </div>
              </template>
            </el-table-column>
          </el-table>
        </section>

        <div class="footnote">
          <p>
            <strong>到期日</strong>：{{ dueTextOf(detail.payable) }}—— 账期
            {{
              paymentDaysTextOf(detail.payable.paymentDays)
            }}
            在到货时从供应商主数据快照下来，之后改供应商账期不回刷这张单。
          </p>
          <p>
            <strong>逾期</strong>：{{ overdueTextOf(detail.payable) }}。逾期 = 今天 &gt; 到期日
            且未付 &gt; 0，到期当天不算逾期。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty muted">应付记录不存在</div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Wallet } from '@element-plus/icons-vue'
import { adminPayableDetail, type PayableDetail } from '../api'
import {
  STATUS_PAID,
  STATUS_PENDING_COST,
  canPayOf,
  dateTimeText,
  dueTextOf,
  moneyText,
  overdueTextOf,
  payBlockReasonOf,
  payProgressOf,
  paymentDaysTextOf,
  paymentStatusTagTypeOf,
  statusTagTypeOf,
} from '../utils/payable'

const props = defineProps<{
  modelValue: boolean
  receiptId: number
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  pay: [payload: { supplierId: number | null; receiptId: number }]
}>()

const loading = ref(false)
const detail = ref<PayableDetail | null>(null)

watch(
  () => [props.modelValue, props.receiptId],
  () => {
    if (props.modelValue && props.receiptId > 0) {
      void load()
    }
  },
  { immediate: true },
)

async function load() {
  loading.value = true
  try {
    detail.value = await adminPayableDetail(props.receiptId)
  } catch (e) {
    detail.value = null
    ElMessage.error(e instanceof Error ? e.message : '应付详情加载失败')
  } finally {
    loading.value = false
  }
}

function pay() {
  const payable = detail.value?.payable
  if (!payable) {
    return
  }
  emit('pay', { supplierId: payable.supplierId, receiptId: payable.receiptId })
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
  min-height: 200px;
}
.head-card {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
}
.head-line {
  display: flex;
  align-items: center;
  gap: 8px;
}
.receipt-no {
  font-size: 16px;
}
.head-sub {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.6;
}
.head-actions {
  flex-shrink: 0;
}
.disabled-btn {
  display: inline-block;
  padding: 8px 15px;
  font-size: 12px;
  color: #cbd5e1;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  cursor: not-allowed;
}
.amount-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-top: 14px;
}
.amount-card {
  padding: 12px 14px;
  border-radius: 12px;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.amount-label {
  font-size: 12px;
  color: #64748b;
}
.amount-value {
  margin: 4px 0 6px;
  font-size: 20px;
  font-weight: 600;
  color: #0f172a;
}
.pending-tip {
  margin-top: 14px;
  padding: 10px 14px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  font-size: 12px;
  line-height: 1.7;
  color: #92400e;
}
.block {
  margin-top: 18px;
}
.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 8px;
  font-size: 13px;
}
.block-title {
  font-weight: 600;
  color: #0f172a;
}
.sub-line {
  font-size: 12px;
  margin-top: 2px;
}
.muted {
  color: #94a3b8;
}
.warn {
  color: #d97706;
}
.up {
  color: #dc2626;
}
.paid {
  color: #059669;
}
.voided-text {
  color: #94a3b8;
  text-decoration: line-through;
}
.empty {
  padding: 40px 0;
  text-align: center;
  font-size: 13px;
}
.footnote {
  margin-top: 16px;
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
</style>
