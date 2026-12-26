<template>
  <el-drawer
    :model-value="modelValue"
    title="点差解释"
    size="720px"
    destroy-on-close
    @update:model-value="onVisible"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="row">
        <div class="gap-head">
          <div class="head-main">
            <div class="gap-no yc-mono">{{ row.skuNo }}</div>
            <div class="gap-name">{{ row.skuName }}</div>
            <div class="sub-line muted">{{ row.spuName || '—' }}</div>
          </div>
          <span class="gap-chip" :class="`tone-${tone}`">{{ gapText(gap) }}</span>
        </div>

        <div class="triple">
          <div class="triple-card">
            <div class="triple-label">账面快照</div>
            <div class="triple-value">{{ row.bookQty }}<small class="unit">件</small></div>
            <div class="triple-sub">建单时的 stock，之后不回刷</div>
          </div>
          <div class="triple-card">
            <div class="triple-label">期间变动</div>
            <div class="triple-value" :class="`tone-${toneOfChange}`">
              {{ signedQty(row.sumChange) }}<small class="unit">件</small>
            </div>
            <div class="triple-sub">建单之后，可用库存增量合计</div>
          </div>
          <div class="triple-card">
            <div class="triple-label">当前库存</div>
            <div class="triple-value">
              {{ row.currentStock ?? '—' }}<small class="unit">件</small>
            </div>
            <div class="triple-sub">{{ asOfTextMeta }}</div>
          </div>
        </div>

        <div class="equation" :class="`state-${state}`">{{ equationText(row) }}</div>
        <div v-if="lockedText" class="locked-line muted">{{ lockedText }}</div>

        <div class="block">
          <div class="block-head">
            <h4>期间变动（按流水类型）</h4>
            <span class="muted">件数按可用库存增量求和，最亏的排在前面</span>
          </div>
          <div v-if="buckets.length === 0" class="empty-line muted">建单后没有任何库存变动</div>
          <div v-else class="bucket-list">
            <div v-for="bucket in buckets" :key="bucket.type" class="bucket-row">
              <span class="bucket-type">{{ bucket.label }}</span>
              <span v-if="isStocktakeBucket(bucket.type)" class="bucket-pill">本次盘点</span>
              <span v-else class="bucket-pill is-empty"></span>
              <span class="bucket-lines muted">{{ bucket.lineCount }} 笔</span>
              <span class="bucket-qty" :class="`tone-${toneOf(bucket.qty)}`">
                {{ signedQty(bucket.qty) }}
              </span>
            </div>
          </div>
        </div>

        <div class="block">
          <div class="block-head">
            <h4>期间流水</h4>
            <span class="muted">{{ logCountText }}</span>
          </div>
          <el-table
            v-if="logs.length > 0"
            :data="logs"
            size="small"
            row-key="id"
            max-height="300"
            empty-text="没有流水"
          >
            <el-table-column label="时间" width="132">
              <template #default="{ row: log }">
                <span class="yc-mono time-text">{{ formatDateTime(log.createdAt) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="类型" width="96">
              <template #default="{ row: log }">
                <el-tag size="small" effect="plain" :type="tagTypeOf(log.changeType)">
                  {{ log.changeTypeLabel }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="可用" width="72" align="right">
              <template #default="{ row: log }">
                <span :class="`tone-${toneOf(log.changeQty)}`">{{ signedQty(log.changeQty) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="锁定" width="72" align="right">
              <template #default="{ row: log }">
                <span class="muted">{{ signedQty(log.lockedQty) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="变更后" width="80" align="right">
              <template #default="{ row: log }">
                <span class="yc-mono">{{ log.stockAfter ?? '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="单号" min-width="150">
              <template #default="{ row: log }">
                <span class="yc-mono sub-line">{{ log.orderNo || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作人 / 备注" min-width="150">
              <template #default="{ row: log }">
                <div class="sub-line muted">{{ log.operator || '—' }}</div>
                <div class="sub-line muted">{{ log.remark || '—' }}</div>
              </template>
            </el-table-column>
          </el-table>
          <div v-else class="empty-line muted">{{ emptyText }}</div>
          <p v-if="logsTruncated" class="limit-line muted">
            {{ truncatedText(limit) }}
          </p>
        </div>

        <p class="drawer-tip">
          <strong>差异量</strong>（实盘 − 账面）与<strong>点差</strong>（当前 −
          账面）是两件事：差异量是数错了多少，点差是这张单挂着的期间买卖了多少。确认时按差异量做增量调整，
          所以点差会留在库存里。<strong>差额</strong>是流水解释不了的部分（流水写失败只告警不阻断），
          这里如实显示、不做修补。
        </p>
      </template>
    </div>
    <template #footer>
      <div class="drawer-footer">
        <el-button @click="close">关闭</el-button>
        <el-button v-if="canLoadMore" :loading="loading" @click="loadLogs(MAX_LIMIT)">
          加载更多（最近 {{ MAX_LIMIT }} 条）
        </el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { adminStocktakeGapLogs, type StocktakeGapLogRow, type StocktakeGapRow } from '../api'
import { formatDateTime } from '../utils/settlement'
import { stockLogTypeMeta } from '../utils/stockLogType'
import {
  asOfText,
  emptyLogText,
  equationState,
  equationText,
  gapOf,
  gapText,
  gapTone,
  isStocktakeBucket,
  lockedHint,
  signedQty,
  sortedBuckets,
  truncatedText,
} from '../utils/stocktakeGap'

const props = defineProps<{
  modelValue: boolean
  stocktakeId: number | null
  row: StocktakeGapRow | null
  asOf?: string | null
}>()
const emit = defineEmits<{ 'update:modelValue': [boolean] }>()

const DEFAULT_LIMIT = 100
const MAX_LIMIT = 200

const logs = ref<StocktakeGapLogRow[]>([])
const limit = ref(DEFAULT_LIMIT)
const logsTruncated = ref(false)
const loading = ref(false)

const gap = computed(() => (props.row ? gapOf(props.row.bookQty, props.row.currentStock) : null))
const tone = computed(() => gapTone(gap.value))
const toneOfChange = computed(() => toneOf(props.row?.sumChange))
const state = computed(() => (props.row ? equationState(props.row) : 'unknown'))
const buckets = computed(() => sortedBuckets(props.row?.buckets || []))
const lockedText = computed(() => lockedHint(props.row?.sumLocked))
const emptyText = computed(() => emptyLogText())
const asOfTextMeta = computed(() => asOfText(props.asOf) || '实时值')
const logCountText = computed(() =>
  logs.value.length === 0 ? '没有流水' : `共 ${logs.value.length} 条（时间正序）`,
)
const canLoadMore = computed(() => limit.value < MAX_LIMIT)

function toneOf(qty?: number | null): string {
  if (qty === null || qty === undefined || qty === 0) return 'even'
  return qty > 0 ? 'gain' : 'loss'
}

function tagTypeOf(type: number): 'success' | 'warning' | 'info' | 'primary' {
  const color = stockLogTypeMeta(type).color
  if (color === 'green') return 'success'
  if (color === 'amber') return 'warning'
  if (color === 'gray') return 'info'
  return 'primary'
}

async function loadLogs(nextLimit: number) {
  if (!props.stocktakeId || !props.row) return
  loading.value = true
  try {
    const data = await adminStocktakeGapLogs(props.stocktakeId, props.row.itemId, nextLimit)
    logs.value = data.rows || []
    limit.value = nextLimit
    logsTruncated.value = !!data.truncated
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载期间流水失败')
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.modelValue, props.row?.itemId] as const,
  ([visible]) => {
    if (visible && props.row) {
      logs.value = []
      logsTruncated.value = false
      limit.value = DEFAULT_LIMIT
      loadLogs(DEFAULT_LIMIT)
    }
  },
  { immediate: true },
)

function onVisible(value: boolean) {
  emit('update:modelValue', value)
}

function close() {
  emit('update:modelValue', false)
}
</script>

<style scoped>
.drawer-body {
  padding: 0 4px;
}
.gap-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.head-main {
  min-width: 0;
}
.gap-no {
  font-size: 16px;
  font-weight: 700;
  color: #111827;
}
.gap-name {
  margin-top: 2px;
  font-size: 14px;
  font-weight: 600;
  color: #374151;
}
.gap-chip {
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(17, 24, 39, 0.05);
  font-size: 14px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.sub-line {
  font-size: 11px;
  line-height: 1.5;
  margin-top: 2px;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.triple {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.triple-card {
  padding: 10px 12px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px solid rgba(17, 24, 39, 0.06);
}
.triple-label {
  font-size: 12px;
  color: #6b7280;
}
.triple-value {
  margin-top: 2px;
  font-size: 20px;
  font-weight: 700;
  color: #111827;
  font-variant-numeric: tabular-nums;
}
.triple-value .unit {
  margin-left: 2px;
  font-size: 11px;
  font-weight: 500;
  color: #9ca3af;
}
.triple-sub {
  margin-top: 2px;
  font-size: 11px;
  color: #9ca3af;
  line-height: 1.5;
}
.equation {
  margin-top: 10px;
  padding: 8px 12px;
  border-radius: 10px;
  font-size: 13px;
  line-height: 1.6;
}
.state-balanced {
  background: rgba(4, 120, 87, 0.08);
  color: #047857;
}
.state-missing {
  background: rgba(180, 83, 9, 0.1);
  color: #b45309;
}
.state-unknown {
  background: rgba(17, 24, 39, 0.05);
  color: #6b7280;
}
.locked-line {
  margin-top: 4px;
  line-height: 1.5;
}
.block {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}
.block-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: #111827;
}
.bucket-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.bucket-row {
  display: grid;
  grid-template-columns: 96px 76px minmax(0, 1fr) 72px;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border-radius: 10px;
  background: #f8fafc;
}
.bucket-type {
  font-size: 13px;
  font-weight: 600;
  color: #111827;
}
.bucket-pill {
  justify-self: start;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(13, 148, 136, 0.12);
  color: #0f766e;
  font-size: 10px;
  font-weight: 600;
}
.bucket-pill.is-empty {
  background: transparent;
}
.bucket-lines {
  font-size: 11px;
}
.bucket-qty {
  text-align: right;
  font-size: 14px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.empty-line {
  padding: 16px 0;
  text-align: center;
}
.time-text {
  font-size: 11px;
}
.limit-line {
  margin: 6px 0 0;
}
.drawer-tip {
  margin: 14px 0 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
  color: #6b7280;
  line-height: 1.6;
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.tone-gain {
  color: #047857;
}
.tone-loss {
  color: #b91c1c;
}
.tone-even {
  color: #6b7280;
}
.tone-none {
  color: #9ca3af;
}
</style>
