<template>
  <el-drawer
    :model-value="modelValue"
    title="供应商质量明细"
    size="1200px"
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
              <el-tag size="small" :type="gradeTagTypeOf(detail.grade)" :effect="detail.grade ? 'light' : 'plain'">
                {{ gradeTextOf(detail.grade) }}
              </el-tag>
              <el-tag v-if="watchReasonOf(rowLikeDetail)" size="small" effect="light" type="warning">关注</el-tag>
            </div>
            <div class="sub-line muted">
              统计区间 <span class="yc-mono">{{ detail.label }}</span> · {{ detail.days }} 天
              <span v-if="detail.code" class="yc-mono"> · {{ detail.code }}</span>
              <span v-if="sampleHintOf(detail.metrics)"> · {{ sampleHintOf(detail.metrics) }}</span>
            </div>
          </div>
          <div class="trend-box" :class="trendClassOf(detail.trend)" :title="compareTipOf(detail.metrics, detail.prev)">
            <span class="trend-main">{{ trendTextOf(detail.trend) }}</span>
            <span class="trend-sub muted">
              拒收率 {{ percentText(detail.metrics.rejectRate) }}
              <template v-if="detail.prev.rejectRate != null">← 上期 {{ percentText(detail.prev.rejectRate) }}</template>
              <template v-if="detail.gradeChange != null">· {{ gradeChangeTextOf(detail.gradeChange) }}</template>
            </span>
          </div>
        </div>

        <div class="three-block">
          <div class="three-head">
            <h4>三分构成</h4>
            <span class="muted">按件数，三段之和 = 到货件数；三率之和恒 100</span>
          </div>
          <div class="tp-bar">
            <span
              v-for="part in threeParts"
              :key="part.key"
              class="tp-seg"
              :class="part.key"
              :style="{ width: part.width + '%' }"
              :title="`${part.label} ${part.qty} 件（${part.rate}）`"
            />
          </div>
          <div class="tp-legend">
            <span v-for="part in threeParts" :key="part.key" class="tp-item">
              <i class="dot" :class="part.key" />
              {{ part.label }} <b>{{ part.qty }} 件</b> <em>{{ part.rate }}</em>
            </span>
          </div>
        </div>

        <el-descriptions :column="4" border size="small" class="detail-desc">
          <el-descriptions-item label="到货 / 入库">
            {{ detail.metrics.arrivedQty }} / {{ detail.metrics.receivedQty }} 件
          </el-descriptions-item>
          <el-descriptions-item label="入库率（对照 M69）">
            {{ percentText(detail.metrics.receiveRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="拒收 / 已退">
            {{ detail.metrics.rejectedQty }} / {{ detail.metrics.returnedQty }} 件
          </el-descriptions-item>
          <el-descriptions-item label="待退件数">
            {{ detail.metrics.pendingReturnQty }} 件
          </el-descriptions-item>
          <el-descriptions-item label="合格率">
            <b :class="{ muted: detail.metrics.qualifiedRate == null }">
              {{ percentText(detail.metrics.qualifiedRate) }}
            </b>
          </el-descriptions-item>
          <el-descriptions-item label="让步率">
            {{ percentText(detail.metrics.concedeRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="退货率">
            {{ percentText(detail.metrics.returnRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="待退率">
            {{ percentText(detail.metrics.pendingReturnRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="上期到货">
            {{ qtyText(detail.prev.arrivedQty) }}
          </el-descriptions-item>
          <el-descriptions-item label="上期拒收率">
            {{ percentText(detail.prev.rejectRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="上期让步率">
            {{ percentText(detail.prev.concedeRate) }}
          </el-descriptions-item>
          <el-descriptions-item label="入库金额">
            <span :class="{ muted: detail.metrics.receivedAmount == null }">
              ¥{{ amountText(detail.metrics.receivedAmount) }}
            </span>
            <span v-if="detail.metrics.missingCostRows > 0" class="cost-missing">
              （{{ detail.metrics.missingCostRows }} 行缺成本价）
            </span>
          </el-descriptions-item>
        </el-descriptions>

        <div class="month-block">
          <div class="month-head">
            <h4>分月质量</h4>
            <span class="muted">
              红 = 拒收率、黄 = 让步率，共用比例尺；悬停看三分件数
              <template v-if="bars.length === 1">（本区间只有 1 个月，未形成趋势）</template>
            </span>
          </div>
          <div v-if="bars.length === 0" class="empty muted">本区间没有到货</div>
          <div v-else class="months">
            <div v-for="(bar, index) in bars" :key="bar.month" class="month-col">
              <div class="month-track" :title="monthTipOf(detail.months[index])">
                <span class="month-bar concede" :style="{ height: bar.concedeHeight + '%' }" />
                <span class="month-bar reject" :style="{ height: bar.rejectHeight + '%' }" />
              </div>
              <span class="month-label">{{ bar.month }}</span>
              <span class="month-count muted">{{ bar.arrivedQty }} 件</span>
            </div>
          </div>
        </div>

        <div class="line-block">
          <div class="line-head">
            <h4>到货明细行</h4>
            <span class="muted">
              共 {{ detail.rows.length }} 行（拒收件倒序）<span v-if="detail.rowsTruncated">，超过 100 行只显示前 100</span>
            </span>
          </div>
          <div v-if="detail.rows.length === 0" class="empty muted">本区间没有到货</div>
          <div v-else class="line-table">
            <div class="line-row line-head-row">
              <span>补货单号</span>
              <span>SKU</span>
              <span class="num">到货时间</span>
              <span class="num">到货</span>
              <span class="num">合格</span>
              <span class="num">让步</span>
              <span class="num">拒收</span>
              <span class="num">金额</span>
              <span class="num">状态</span>
            </div>
            <div
              v-for="line in detail.rows"
              :key="line.replenishNo + line.skuNo + line.arrivedAt"
              class="line-row"
              :class="'tone-' + rowToneOf(line)"
            >
              <span class="yc-mono">{{ line.replenishNo }}</span>
              <span class="sku-cell">
                <span class="yc-mono">{{ line.skuNo || '—' }}</span>
                <span class="muted">{{ line.skuName }}</span>
              </span>
              <span class="num">{{ dateTimeText(line.arrivedAt) }}</span>
              <span class="num">{{ line.arrivedQty }}</span>
              <span class="num">{{ line.qualifiedQty }}</span>
              <span class="num" :class="{ warn: line.concededQty > 0 }">{{ line.concededQty || '—' }}</span>
              <span class="num" :class="{ up: line.rejectedQty > 0 }">{{ line.rejectedQty || '—' }}</span>
              <span class="num" :class="{ muted: line.amount == null }">¥{{ amountText(line.amount) }}</span>
              <span class="num note" :class="{ up: line.rejectedQty > 0, warn: rowToneOf(line) === 'concede' }">
                {{ rowNoteOf(line) }}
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
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  adminSupplierQualityDetail,
  type SupplierQualityDetail,
  type SupplierQualityRow,
} from '../api'
import {
  amountText,
  compareTipOf,
  dateTimeText,
  gradeChangeTextOf,
  gradeTagTypeOf,
  gradeTextOf,
  monthBarsOf,
  monthTipOf,
  percentText,
  qtyText,
  rowNoteOf,
  rowToneOf,
  sampleHintOf,
  threePartOf,
  trendClassOf,
  trendTextOf,
  watchReasonOf,
} from '../utils/supplierQuality'

const props = defineProps<{
  modelValue: boolean
  /** null 表示「未指定供应商」组（请求时按 0 传） */
  supplierId: number | null
  supplierName: string
  days: number
}>()

const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>()

const loading = ref(false)
const detail = ref<SupplierQualityDetail | null>(null)

const threeParts = computed(() => threePartOf(detail.value?.metrics))
const bars = computed(() => monthBarsOf(detail.value?.months))
/** watchReasonOf 吃的是排行榜行结构，详情里字段同名，这里做一次窄化适配。 */
const rowLikeDetail = computed<SupplierQualityRow | null>(() => {
  const d = detail.value
  if (!d) {
    return null
  }
  return {
    supplierId: d.supplierId,
    code: d.code,
    name: d.name,
    grade: d.grade,
    metrics: d.metrics,
    prev: d.prev,
    trend: d.trend,
    gradeChange: d.gradeChange,
    watch: d.grade === 'C' || d.trend === 2,
  }
})

function onVisible(value: boolean) {
  emit('update:modelValue', value)
}

async function load() {
  if (!props.modelValue) {
    return
  }
  loading.value = true
  try {
    detail.value = await adminSupplierQualityDetail(props.supplierId ?? 0, props.days)
  } catch (e) {
    detail.value = null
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
.trend-box {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  white-space: nowrap;
  padding: 8px 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
}
.trend-main {
  font-size: 14px;
  font-weight: 600;
}
.trend-box.improved .trend-main {
  color: #059669;
}
.trend-box.worse .trend-main {
  color: #dc2626;
}
.trend-box.muted .trend-main {
  color: #94a3b8;
}
.trend-sub {
  font-size: 12px;
}
.three-block {
  margin-bottom: 16px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.05);
}
.three-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  font-size: 12px;
}
.three-head h4,
.month-head h4,
.line-head h4 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.tp-bar {
  display: flex;
  height: 14px;
  border-radius: 999px;
  overflow: hidden;
  background: #eef2f7;
}
.tp-seg {
  display: block;
  height: 100%;
}
.tp-seg.qualified {
  background: linear-gradient(90deg, #34d399, #10b981);
}
.tp-seg.conceded {
  background: linear-gradient(90deg, #fbbf24, #f59e0b);
}
.tp-seg.rejected {
  background: linear-gradient(90deg, #f87171, #dc2626);
}
.tp-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  margin-top: 10px;
  font-size: 13px;
  color: #334155;
}
.tp-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.tp-item b {
  color: #0f172a;
}
.tp-item em {
  font-style: normal;
  font-size: 12px;
  color: #94a3b8;
}
.tp-item .dot {
  width: 9px;
  height: 9px;
  border-radius: 999px;
  display: inline-block;
}
.tp-item .dot.qualified {
  background: #10b981;
}
.tp-item .dot.conceded {
  background: #f59e0b;
}
.tp-item .dot.rejected {
  background: #dc2626;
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
  font-size: 12px;
}
.months {
  display: flex;
  align-items: flex-end;
  gap: 18px;
  min-height: 130px;
  overflow-x: auto;
  padding-bottom: 4px;
}
.month-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  min-width: 56px;
}
.month-track {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  gap: 3px;
  height: 100px;
  padding: 0 4px;
  border-radius: 8px;
  background: #eef2f7;
}
.month-bar {
  width: 12px;
  border-radius: 6px 6px 0 0;
  min-height: 0;
}
.month-bar.concede {
  background: linear-gradient(180deg, #fcd34d, #f59e0b);
}
.month-bar.reject {
  background: linear-gradient(180deg, #f87171, #dc2626);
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
.line-table {
  border-radius: 12px;
  overflow: hidden;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.line-row {
  display: grid;
  grid-template-columns: 176px minmax(180px, 1.3fr) 128px 62px 62px 62px 62px 110px 92px;
  align-items: center;
  gap: 10px;
  padding: 9px 12px;
  border-bottom: 1px solid rgba(17, 24, 39, 0.06);
  font-size: 13px;
  color: #1f2937;
}
.line-row:last-child {
  border-bottom: none;
}
.line-head-row {
  font-size: 12px;
  color: #64748b;
  background: #f8fafc;
}
.line-row.tone-reject {
  background: #fef2f2;
}
.line-row.tone-concede {
  background: #fffbeb;
}
.line-row .num {
  text-align: right;
  white-space: nowrap;
}
.line-row .up {
  color: #dc2626;
  font-weight: 600;
}
.line-row .warn {
  color: #d97706;
}
.line-row .muted {
  color: #94a3b8;
}
.line-row .note {
  font-size: 12px;
}
.sku-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  font-size: 12px;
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
