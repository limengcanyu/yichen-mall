<template>
  <el-drawer
    :model-value="modelValue"
    title="供应商交付明细"
    size="1120px"
    destroy-on-close
    @update:model-value="onVisible"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="detail-head">
          <div>
            <div class="detail-name">
              {{ detail.name }}
              <el-tag v-if="detail.supplierId === null" size="small" effect="plain" type="info">未指定</el-tag>
              <el-tag v-if="watchReasonOf(detail.metrics)" size="small" effect="light" type="warning">
                关注
              </el-tag>
            </div>
            <div class="sub-line muted">
              统计区间 <span class="yc-mono">{{ detail.label }}</span> · {{ detail.days }} 天
              <span v-if="detail.code" class="yc-mono"> · {{ detail.code }}</span>
            </div>
          </div>
        </div>

        <el-descriptions :column="4" border size="small" class="detail-desc">
          <el-descriptions-item label="准时率">
            <b :class="{ muted: detail.metrics.onTimeRate == null }">
              {{ percentText(detail.metrics.onTimeRate) }}
            </b>
            （{{ detail.metrics.onTimeOrders }} / {{ detail.metrics.withDueOrders }} 单）
          </el-descriptions-item>
          <el-descriptions-item label="交期覆盖率">
            {{ percentText(detail.metrics.coverRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="超期">
            {{ detail.metrics.lateOrders }} 单（{{ lateHintOf(detail.metrics) }}）
          </el-descriptions-item>
          <el-descriptions-item label="在途">
            {{ detail.metrics.pendingOrders }} 单
          </el-descriptions-item>
          <el-descriptions-item label="到货 / 入库">
            {{ detail.metrics.arrivedQty }} / {{ detail.metrics.receivedQty }} 件
          </el-descriptions-item>
          <el-descriptions-item label="拒收 / 已退">
            {{ detail.metrics.rejectedQty }} / {{ detail.metrics.returnedQty }} 件
          </el-descriptions-item>
          <el-descriptions-item label="拒收率">
            {{ percentText(detail.metrics.rejectRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="退货率">
            {{ percentText(detail.metrics.returnRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="交付周期">
            P50 {{ dayText(detail.metrics.p50Days) }} · P90 {{ dayText(detail.metrics.p90Days) }}
          </el-descriptions-item>
          <el-descriptions-item label="入库金额" :span="2">
            <span :class="{ muted: detail.metrics.receivedAmount == null }">
              ¥{{ amountText(detail.metrics.receivedAmount) }}
            </span>
            <span v-if="detail.metrics.missingCostRows > 0" class="cost-missing">
              （{{ detail.metrics.missingCostRows }} 行缺成本价）
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="待退件数">
            {{ detail.metrics.pendingReturnQty }} 件
          </el-descriptions-item>
        </el-descriptions>

        <div class="month-block">
          <div class="month-head">
            <h4>分月交付</h4>
            <span class="muted">柱高按区间内最大单数等比；悬停看拒收率与入库金额</span>
          </div>
          <div v-if="detail.months.length === 0" class="empty muted">本区间没有到货</div>
          <div v-else class="months">
            <div v-for="(bar, index) in bars" :key="bar.month" class="month-col">
              <div class="month-track">
                <div
                  class="month-bar"
                  :class="{ zero: bar.height === 0 }"
                  :style="{ height: bar.height + '%' }"
                  :title="monthTipOf(detail.months[index])"
                />
              </div>
              <span class="month-label">{{ bar.month.slice(5) }} 月</span>
              <span class="month-count muted">{{ detail.months[index].deliveredOrders }} 单</span>
            </div>
          </div>
        </div>

        <div class="line-block">
          <div class="line-head">
            <h4>单据清单</h4>
            <span class="muted">
              共 {{ detail.orders.length }} 条<span v-if="detail.ordersTruncated">（超过 50 条只显示前 50，
              去看列表页核对全量）</span>
            </span>
          </div>
          <div v-if="detail.orders.length === 0" class="empty muted">本区间没有到货单</div>
          <div v-else class="order-table">
            <div class="order-row order-head">
              <span>补货单号</span>
              <span class="num">下单</span>
              <span class="num">承诺到货</span>
              <span class="num">首到货</span>
              <span class="num">结果</span>
              <span class="num">到货</span>
              <span class="num">拒收</span>
              <span class="num">入库金额</span>
            </div>
            <div v-for="order in detail.orders" :key="order.replenishNo" class="order-row">
              <span class="yc-mono">{{ order.replenishNo }}</span>
              <span class="num">{{ dateTimeText(order.orderedAt) }}</span>
              <span class="num" :class="{ muted: !order.expectedDate }">
                {{ dueText(order.expectedDate) }}
              </span>
              <span class="num">{{ dateTimeText(order.firstArrivedAt) }}</span>
              <span class="num" :class="resultClassOf(order)">
                <b>{{ resultTextOf(order) }}</b>
              </span>
              <span class="num">{{ order.arrivedQty }}</span>
              <span class="num" :class="{ up: order.rejectedQty > 0 }">
                {{ order.rejectedQty || '—' }}
              </span>
              <span class="num" :class="{ muted: order.receivedAmount == null }">
                ¥{{ amountText(order.receivedAmount) }}
              </span>
            </div>
          </div>
        </div>
      </template>
      <div v-else-if="!loading" class="empty muted">没有可展示的明细</div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  adminSupplierEvalDetail,
  type SupplierEvalDetail,
  type SupplierEvalDetailOrder,
  type SupplierEvalMonthRow,
} from '../api'
import { formatAmount } from '../utils/money'
import {
  dateTimeText,
  dayText,
  dueText,
  lateDaysText,
  lateHintOf,
  monthBarsOf,
  percentText,
  watchReasonOf,
} from '../utils/supplierEval'

const props = defineProps<{
  modelValue: boolean
  /** null 表示「未指定供应商」组（请求时按 0 传） */
  supplierId: number | null
  supplierName: string
  days: number
}>()

const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>()

const loading = ref(false)
const detail = ref<SupplierEvalDetail | null>(null)
const bars = ref<{ month: string; height: number }[]>([])

function amountText(value: number | null | undefined): string {
  return value === null || value === undefined ? '—' : formatAmount(value)
}

function monthTipOf(row: SupplierEvalMonthRow): string {
  const amount = row.receivedAmount === null ? '—' : `¥${formatAmount(row.receivedAmount)}`
  return `${row.month} · ${row.deliveredOrders} 单（准时 ${row.onTimeOrders} / 超期 ${row.lateOrders}）`
    + ` · 拒收率 ${percentText(row.rejectRate)} · 入库 ${amount}`
}

/** 单据结果：没填交期是「未约定」（不进准时率），其余按超期天数分「准时 / 超期」。 */
function resultTextOf(order: SupplierEvalDetailOrder): string {
  if (!order.expectedDate) {
    return '未约定'
  }
  return order.lateDays > 0 ? `超期 ${lateDaysText(order.lateDays)}` : '准时'
}

function resultClassOf(order: SupplierEvalDetailOrder): Record<string, boolean> {
  if (!order.expectedDate) {
    return { muted: true }
  }
  return order.lateDays > 0 ? { up: true } : { ok: true }
}

function onVisible(value: boolean) {
  emit('update:modelValue', value)
}

async function load() {
  if (!props.modelValue) {
    return
  }
  loading.value = true
  try {
    detail.value = await adminSupplierEvalDetail(props.supplierId ?? 0, props.days)
    bars.value = monthBarsOf(detail.value.months)
  } catch (e) {
    detail.value = null
    bars.value = []
    ElMessage.error(e instanceof Error ? e.message : '明细加载失败')
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.modelValue, props.supplierId, props.days],
  () => {
    if (props.modelValue) {
      void load()
    }
  },
)
</script>

<style scoped>
.drawer-body {
  min-height: 240px;
  padding-bottom: 12px;
}
.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.detail-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 600;
  color: #0f172a;
}
.sub-line {
  margin-top: 4px;
  font-size: 12px;
}
.detail-desc {
  margin-bottom: 16px;
}
.cost-missing {
  color: #d97706;
  font-size: 12px;
}
.month-block {
  margin-bottom: 18px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
}
.month-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.month-head h4,
.line-head h4 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.months {
  display: flex;
  align-items: flex-end;
  gap: 14px;
  min-height: 120px;
  overflow-x: auto;
  padding-bottom: 4px;
}
.month-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  min-width: 44px;
}
.month-track {
  display: flex;
  align-items: flex-end;
  height: 100px;
  width: 24px;
  border-radius: 8px;
  background: #eef2f7;
  overflow: hidden;
}
.month-bar {
  width: 100%;
  border-radius: 8px;
  background: linear-gradient(180deg, #7dd3fc, #0ea5e9);
}
.month-bar.zero {
  background: #cbd5e1;
}
.month-label {
  font-size: 12px;
  color: #475569;
}
.month-count {
  font-size: 11px;
}
.line-block {
  margin-bottom: 12px;
}
.line-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  font-size: 12px;
}
.order-table {
  border-radius: 12px;
  overflow: hidden;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.order-row {
  display: grid;
  grid-template-columns: 190px 118px 104px 118px 84px 62px 62px 104px;
  align-items: center;
  gap: 10px;
  padding: 9px 12px;
  border-bottom: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 13px;
  color: #1f2937;
}
.order-row:last-child {
  border-bottom: none;
}
.order-head {
  font-size: 12px;
  color: #64748b;
  background: #f8fafc;
}
.order-row .num {
  text-align: right;
  white-space: nowrap;
}
.order-head .num {
  text-align: right;
}
.order-row .up {
  color: #dc2626;
}
.order-row .ok {
  color: #059669;
}
.empty {
  padding: 22px 0;
  text-align: center;
  font-size: 13px;
}
.muted {
  color: #94a3b8;
}
</style>
