<template>
  <el-drawer
    :model-value="modelValue"
    title="盘点单详情"
    size="1400px"
    destroy-on-close
    @update:model-value="onVisible"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="detail-head">
          <div>
            <div class="detail-no yc-mono">{{ detail.stocktakeNo }}</div>
            <div class="detail-name">{{ detail.name }}</div>
            <div class="sub-line muted">{{ detail.scopeLabel }} · {{ detail.scopeRef || '—' }}</div>
          </div>
          <el-tag size="small" effect="plain" :type="statusTagType(detail.status)">
            {{ statusText(detail.status) }}
          </el-tag>
        </div>

        <el-descriptions :column="3" border size="small" class="detail-desc">
          <el-descriptions-item label="生成">
            {{ detail.createdBy || '—' }} · {{ formatDateTime(detail.startedAt) }}
          </el-descriptions-item>
          <el-descriptions-item label="提交">
            <template v-if="detail.submittedAt">
              {{ detail.submittedBy || '—' }} · {{ formatDateTime(detail.submittedAt) }}
            </template>
            <template v-else><span class="muted">还没提交</span></template>
          </el-descriptions-item>
          <el-descriptions-item label="收尾">
            <template v-if="detail.finishedAt">
              {{ formatDateTime(detail.finishedAt) }}
            </template>
            <template v-else-if="detail.canceledAt">
              {{ detail.canceledBy || '—' }} 取消于 {{ formatDateTime(detail.canceledAt) }}
            </template>
            <template v-else><span class="muted">还没收尾</span></template>
          </el-descriptions-item>
          <el-descriptions-item label="已盘 / 行数">
            {{ progressText(detail.itemCount, progress.countedCount) }}
            <span v-if="progress.missingCount > 0" class="warn-text">
              · 还差 {{ progress.missingCount }} 行
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="盘盈 / 盘亏">
            <span class="gain-text">+{{ progress.gainQty }}</span> /
            <span class="loss-text">-{{ progress.lossQty }}</span>
            <span class="muted">（{{ progress.diffCount }} 行有差异）</span>
          </el-descriptions-item>
          <el-descriptions-item label="备注">{{ detail.remark || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="line-block">
          <div class="line-head">
            <h4>盘点明细</h4>
            <span class="muted">
              账面是生成时的快照，当前库存是实时值（不一致说明这张单挂了一段时间）
            </span>
          </div>
          <el-table :data="rows" size="small" row-key="itemId" empty-text="没有明细">
            <el-table-column label="SKU · 名称" min-width="220">
              <template #default="{ row }">
                <div class="yc-mono">{{ row.skuNo }}</div>
                <div class="sub-line muted">{{ row.skuName }}</div>
              </template>
            </el-table-column>
            <el-table-column label="商品" min-width="150">
              <template #default="{ row }">
                <div class="reason-text">{{ row.spuName || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="账面" width="90" align="right">
              <template #default="{ row }">
                <span class="yc-mono">{{ row.bookQty }}</span>
              </template>
            </el-table-column>
            <el-table-column label="实盘" width="130" align="right">
              <template #default="{ row }">
                <el-input-number
                  v-if="editable"
                  v-model="row.countedQty"
                  :min="0"
                  :max="MAX_COUNTED_QTY"
                  :precision="0"
                  :controls="false"
                  size="small"
                  class="count-input"
                  placeholder="未盘"
                />
                <span v-else class="yc-mono">{{ row.countedQty ?? '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="差异" width="90" align="right">
              <template #default="{ row }">
                <strong :class="diffClass(row as unknown as EditRow)">{{
                  diffText(diffOf(row.bookQty, row.countedQty))
                }}</strong>
              </template>
            </el-table-column>
            <el-table-column label="当前库存" width="100" align="right">
              <template #default="{ row }">
                <span class="muted">{{ row.currentStock ?? '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="差异原因（备注）" min-width="196">
              <template #default="{ row }">
                <el-input
                  v-if="editable"
                  v-model="row.reason"
                  size="small"
                  maxlength="100"
                  placeholder="盘亏/盘盈原因，可空"
                />
                <div v-else class="reason-text">{{ row.reason || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="点差" width="90" align="right">
              <template #default="{ row }">
                <el-tooltip
                  v-if="row.currentStock !== null && row.currentStock !== undefined"
                  content="点开看这段期间卖了多少 / 补了多少"
                  placement="top"
                >
                  <button
                    type="button"
                    class="gap-btn"
                    :class="`tone-${gapTone(gapOf(row.bookQty, row.currentStock))}`"
                    @click="openGap(row as unknown as EditRow)"
                  >
                    {{ gapText(gapOf(row.bookQty, row.currentStock)) }}
                  </button>
                </el-tooltip>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
            <el-table-column label="归因" width="196">
              <template #default="{ row }">
                <el-select
                  v-if="assignable && canAssign(row as unknown as EditRow)"
                  v-model="row.reasonCode"
                  size="small"
                  clearable
                  filterable
                  placeholder="选原因（可空）"
                  class="reason-select"
                >
                  <el-option
                    v-for="option in reasonOptions(row as unknown as EditRow)"
                    :key="option.code"
                    :label="option.name"
                    :value="option.code"
                  />
                </el-select>
                <span v-else class="reason-text">
                  {{ reasonNameOf(row.reasonCode, reasons) }}
                </span>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <p class="drawer-tip">
          确认后按<strong>差异 = 实盘 − 账面</strong>调整可用库存，并为每个有差异的 SKU 写一条
          <strong>盘点调整（change_type=9）</strong
          >库存流水；单据一旦确认不可撤销。盘亏超出当前可用库存会整单拒绝。
          <br />
          <strong>归因</strong>只写原因编码（不改数量、不动库存、不写流水、不改单据状态），
          已完成的单也能后补；只有<strong>已盘且有差异</strong>的行可选，且要先保存实盘。
        </p>
      </template>
    </div>
    <template #footer>
      <div class="drawer-footer">
        <el-button @click="close">关闭</el-button>
        <el-button :icon="Download" :loading="exporting" @click="exportCsv">导出 CSV</el-button>
        <el-button
          v-if="assignable"
          type="primary"
          plain
          :loading="assigning"
          :disabled="reasonDirtyCount === 0"
          @click="saveReasons()"
        >
          保存归因{{ reasonDirtyCount > 0 ? `（${reasonDirtyCount} 行）` : '' }}
        </el-button>
        <el-button
          v-if="editable"
          type="primary"
          :loading="saving"
          :disabled="dirtyCount === 0"
          @click="save()"
        >
          保存实盘{{ dirtyCount > 0 ? `（${dirtyCount} 行）` : '' }}
        </el-button>
        <el-button v-if="canSubmit(detail?.status)" :loading="acting" @click="submit">
          提交审核
        </el-button>
        <el-button
          v-if="canConfirm(detail?.status)"
          type="success"
          :loading="acting"
          @click="confirm"
        >
          确认入账
        </el-button>
        <el-button
          v-if="canCancel(detail?.status)"
          type="warning"
          :loading="acting"
          @click="cancel"
        >
          取消单据
        </el-button>
      </div>
    </template>
  </el-drawer>
  <StocktakeGapDrawer
    v-model="gapVisible"
    :stocktake-id="stocktakeId"
    :row="gapRow"
    :as-of="gapAsOf"
  />
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download } from '@element-plus/icons-vue'
import {
  adminStocktakeCancel,
  adminStocktakeConfirm,
  adminStocktakeDetail,
  adminStocktakeGaps,
  adminStocktakeReasons,
  adminStocktakeSaveCounts,
  adminStocktakeSaveReasons,
  adminStocktakeSubmit,
  exportStocktakeCsv,
  type StocktakeDetail,
  type StocktakeGapRow,
  type StocktakeReasonRow,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import { formatDateTime } from '../utils/settlement'
import {
  MAX_COUNTED_QTY,
  canCancel,
  canConfirm,
  canEditCounts,
  canSubmit,
  diffOf,
  diffText,
  diffTone,
  progressText,
  statusTagType,
  statusText,
  submitBlockReason,
  summarizeItems,
  validateCountedQty,
} from '../utils/stocktake'
import {
  assignConflictOf,
  reasonNameOf,
  reasonOptionsOf,
} from '../utils/stocktakeReason'
import { gapOf, gapText, gapTone } from '../utils/stocktakeGap'
import StocktakeGapDrawer from './StocktakeGapDrawer.vue'

const props = defineProps<{ modelValue: boolean; stocktakeId: number | null }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; changed: [] }>()

interface EditRow {
  itemId: number
  skuId: number
  skuNo: string
  skuName: string
  spuName: string
  bookQty: number
  countedQty: number | null
  reason: string
  reasonCode: string
  currentStock: number | null
}

interface OriginRow {
  counted: number | null
  reason: string
  reasonCode: string
}

const detail = ref<StocktakeDetail | null>(null)
const rows = ref<EditRow[]>([])
const reasons = ref<StocktakeReasonRow[]>([])
const origin = ref<Map<number, OriginRow>>(new Map())
const loading = ref(false)
const saving = ref(false)
const assigning = ref(false)
const acting = ref(false)
const exporting = ref(false)
const gapVisible = ref(false)
const gapRow = ref<StocktakeGapRow | null>(null)
const gapAsOf = ref<string | null>(null)
const gapRows = ref<Map<number, StocktakeGapRow>>(new Map())

const editable = computed(() => canEditCounts(detail.value?.status))
const progress = computed(() => summarizeItems(rows.value))
const dirtyCount = computed(
  () =>
    rows.value.filter(row => {
      const base = origin.value.get(row.itemId)
      if (!base) return false
      return base.counted !== row.countedQty || base.reason !== row.reason
    }).length,
)
/** 已取消的单不能归因（后端同样拒绝）；1/2/3 都能，已完成单属于「事后补归因」。 */
const assignable = computed(() => !!detail.value && detail.value.status !== 4)
const reasonDirtyCount = computed(
  () => rows.value.filter(row => origin.value.get(row.itemId)?.reasonCode !== row.reasonCode).length,
)

/**
 * 该行**已落库**的差异：归因判定必须用落库值，不能用输入框里还没保存的数。
 *
 * <p>否则「刚填完实盘还没保存」的行会给出下拉，保存归因时被后端按旧值拒（或按新值算错方向）。
 */
function savedDiff(row: EditRow): number | null {
  const base = origin.value.get(row.itemId)
  if (!base) return null
  return diffOf(row.bookQty, base.counted)
}

/** 只有「已盘（已保存）且有差异」的行能归因，与后端 `PUT /{id}/reasons` 的准入一致。 */
function canAssign(row: EditRow): boolean {
  const diff = savedDiff(row)
  return diff !== null && diff !== 0
}

function reasonOptions(row: EditRow): StocktakeReasonRow[] {
  return reasonOptionsOf(reasons.value, savedDiff(row))
}

function applyDetail(data: StocktakeDetail) {
  detail.value = data
  rows.value = (data.items || []).map(item => ({
    itemId: item.id,
    skuId: item.skuId,
    skuNo: item.skuNo,
    skuName: item.skuName,
    spuName: item.spuName || '',
    bookQty: item.bookQty,
    countedQty: item.countedQty ?? null,
    reason: item.reason || '',
    reasonCode: item.reasonCode || '',
    currentStock: item.currentStock ?? null,
  }))
  const base = new Map<number, OriginRow>()
  for (const row of rows.value) {
    base.set(row.itemId, {
      counted: row.countedQty,
      reason: row.reason,
      reasonCode: row.reasonCode,
    })
  }
  origin.value = base
}

/**
 * 点差解释的行级数据（M65）：只在点开某一行的点差时整单拉一次，不跟详情一起加载。
 *
 * <p>列上显示的 `current − book` 直接用详情里的 `currentStock` 现算，
 * 点开才需要「按流水类型分组的期间变动」这份材料。
 */
async function loadGapRows(): Promise<void> {
  if (!props.stocktakeId) return
  const data = await adminStocktakeGaps(props.stocktakeId)
  const map = new Map<number, StocktakeGapRow>()
  for (const row of data.rows || []) map.set(row.itemId, row)
  gapRows.value = map
  gapAsOf.value = data.asOf || null
}

async function openGap(row: EditRow) {
  if (!props.stocktakeId) return
  if (gapRows.value.size === 0) {
    loading.value = true
    try {
      await loadGapRows()
    } catch (e) {
      ElMessage.error(e instanceof Error ? e.message : '加载点差失败')
      return
    } finally {
      loading.value = false
    }
  }
  const found = gapRows.value.get(row.itemId)
  if (!found) {
    ElMessage.warning('这张单的明细已变化，请重新打开详情')
    return
  }
  gapRow.value = found
  gapVisible.value = true
}

/** 字典拉不到不影响看详情，只是归因列退化成只读展示。 */
async function loadReasons() {
  try {
    reasons.value = (await adminStocktakeReasons()) || []
  } catch {
    reasons.value = []
  }
}

async function load() {
  if (!props.stocktakeId) return
  loading.value = true
  detail.value = null
  try {
    const [data] = await Promise.all([adminStocktakeDetail(props.stocktakeId), loadReasons()])
    applyDetail(data)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载详情失败')
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.modelValue, props.stocktakeId] as const,
  ([visible]) => {
    if (visible) load()
  },
  { immediate: true },
)

function diffClass(row: { bookQty: number; countedQty?: number | null }): string {
  const tone = diffTone(diffOf(row.bookQty, row.countedQty))
  return tone === 'gain' ? 'gain-text' : tone === 'loss' ? 'loss-text' : 'muted'
}

function onVisible(value: boolean) {
  emit('update:modelValue', value)
}

function close() {
  emit('update:modelValue', false)
}

/** 只提交改动行；返回是否全部保存成功（submit 会先调它）。 */
async function save(silent = false): Promise<boolean> {
  if (!detail.value || !props.stocktakeId) return false
  const dirty = rows.value.filter(row => {
    const base = origin.value.get(row.itemId)
    return !!base && (base.counted !== row.countedQty || base.reason !== row.reason)
  })
  if (dirty.length === 0) {
    if (!silent) ElMessage.info('实盘没有改动')
    return true
  }
  for (const row of dirty) {
    const invalid = validateCountedQty(row.countedQty)
    if (invalid) {
      ElMessage.warning(`${row.skuNo}：${invalid}`)
      return false
    }
  }
  saving.value = true
  try {
    const data = await adminStocktakeSaveCounts(props.stocktakeId, {
      items: dirty.map(row => ({
        itemId: row.itemId,
        countedQty: Number(row.countedQty),
        reason: row.reason.trim() || null,
      })),
    })
    applyDetail(data)
    if (!silent) ElMessage.success(`已保存 ${dirty.length} 行实盘`)
    return true
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '保存实盘失败')
    return false
  } finally {
    saving.value = false
  }
}

/**
 * 保存归因：与「保存实盘」是两个动作、两个端点（`PUT /reasons` vs `PUT /items`），互不触发。
 *
 * <p>实盘还有未保存的改动时直接拦住——归因的准入与方向都按落库的实盘算，
 * 两边交叉保存只会得到「以为归到盘盈、其实是盘亏」的脏数据。
 */
async function saveReasons() {
  if (!detail.value || !props.stocktakeId) return
  if (dirtyCount.value > 0) {
    ElMessage.warning('实盘还有改动没保存，请先点「保存实盘」再保存归因')
    return
  }
  const dirty = rows.value.filter(row => {
    const base = origin.value.get(row.itemId)
    return !!base && base.reasonCode !== row.reasonCode
  })
  if (dirty.length === 0) {
    ElMessage.info('归因没有改动')
    return
  }
  for (const row of dirty) {
    const conflict = assignConflictOf(row.reasonCode, savedDiff(row), reasons.value)
    if (conflict) {
      ElMessage.warning(`${row.skuNo}：${conflict}`)
      return
    }
  }
  assigning.value = true
  try {
    const data = await adminStocktakeSaveReasons(props.stocktakeId, {
      items: dirty.map(row => ({ itemId: row.itemId, reasonCode: row.reasonCode || '' })),
    })
    applyDetail(data)
    ElMessage.success(`已归因 ${dirty.length} 行`)
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '保存归因失败')
  } finally {
    assigning.value = false
  }
}

async function submit() {  if (!detail.value || !props.stocktakeId) return
  if (dirtyCount.value > 0) {
    const ok = await save(true)
    if (!ok) return
    if (dirtyCount.value > 0) return
  }
  const block = submitBlockReason(rows.value)
  if (block) {
    ElMessage.warning(block)
    return
  }
  try {
    await ElMessageBox.confirm(
      '提交后这张单进入待审核，实盘不能再改；确认才发现数填错就只能取消重盘。',
      '提交审核',
      { type: 'warning', confirmButtonText: '提交审核', cancelButtonText: '再想想' },
    )
  } catch {
    return
  }
  acting.value = true
  try {
    applyDetail(await adminStocktakeSubmit(props.stocktakeId))
    ElMessage.success('已提交审核')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '提交失败')
  } finally {
    acting.value = false
  }
}

async function confirm() {
  if (!detail.value || !props.stocktakeId) return
  const { gainQty, lossQty, diffCount } = progress.value
  try {
    await ElMessageBox.confirm(
      `确认后按差异调整库存：盘盈 +${gainQty} 件、盘亏 -${lossQty} 件（${diffCount} 行有差异），` +
        '并写盘点调整流水；确认不可撤销。',
      '确认入账',
      { type: 'warning', confirmButtonText: '确认入账', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  acting.value = true
  try {
    applyDetail(await adminStocktakeConfirm(props.stocktakeId))
    ElMessage.success('已确认，库存已按差异调整')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '确认失败')
  } finally {
    acting.value = false
  }
}

async function cancel() {
  if (!detail.value || !props.stocktakeId) return
  try {
    await ElMessageBox.confirm(
      '取消后这张单作废，已填的实盘保留在单据里但不会再影响库存；要盘只能重新建单。',
      '取消盘点单',
      { type: 'warning', confirmButtonText: '取消单据', cancelButtonText: '再想想' },
    )
  } catch {
    return
  }
  acting.value = true
  try {
    applyDetail(await adminStocktakeCancel(props.stocktakeId))
    ElMessage.success('已取消')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '取消失败')
  } finally {
    acting.value = false
  }
}

async function exportCsv() {
  if (!detail.value || exporting.value) return
  exporting.value = true
  try {
    const file = await exportStocktakeCsv(detail.value.id)
    const name = file.fileName || `stocktake-${detail.value.stocktakeNo}.csv`
    saveBlob(file.blob, name)
    ElMessage.success(`已导出 ${name}`)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  padding: 0 4px;
}
.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.detail-no {
  font-size: 18px;
  font-weight: 700;
  color: #111827;
}
.detail-name {
  margin-top: 2px;
  font-size: 14px;
  font-weight: 600;
  color: #374151;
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
.detail-desc {
  margin-bottom: 16px;
}
.line-block {
  padding-top: 12px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.line-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}
.line-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: #111827;
}
.reason-text {
  font-size: 13px;
  color: #374151;
  line-height: 1.5;
}
.gap-btn {
  border: none;
  background: transparent;
  padding: 0;
  font-size: 13px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  text-decoration: underline dotted;
  text-underline-offset: 3px;
}
.gap-btn:hover {
  opacity: 0.75;
}
.count-input {
  width: 100px;
}
.reason-select {
  width: 100%;
}
.gain-text {
  color: #047857;
  font-weight: 650;
}
.loss-text {
  color: #b91c1c;
  font-weight: 650;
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
.warn-text {
  color: #b45309;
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
</style>
