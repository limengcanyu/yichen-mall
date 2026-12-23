<template>
  <el-drawer
    :model-value="modelValue"
    :title="step === 'done' ? '批量发货结果' : '批量发货'"
    size="min(720px, 94vw)"
    @update:model-value="emit('update:modelValue', $event)"
    @closed="reset"
  >
    <div v-if="step !== 'done'" class="import-hint">
      <p>
        一行一单，列固定为 <code>orderNo,company,trackingNo</code>。<strong>只做整单发完</strong>：一个运单号 = 一个包裹 = 该单剩余全部件数；要拆分包裹请回列表用单笔「追加发货」。
      </p>
      <el-button link type="primary" :icon="Download" @click="downloadTemplate">下载模板</el-button>
    </div>

    <div v-if="step === 'pick'" class="pick-area">
      <el-upload drag accept=".csv" :auto-upload="false" :show-file-list="false" :on-change="onPick">
        <div class="pick-inner">
          <el-icon class="pick-icon"><UploadFilled /></el-icon>
          <p class="pick-title">把打单软件导出的 CSV 拖到这里，或点击选择</p>
          <p class="pick-note">单文件 ≤2MB、≤500 行；文件内订单号与运单号都不能重复</p>
        </div>
      </el-upload>
      <p v-if="errorText" class="pick-error">{{ errorText }}</p>
    </div>

    <div v-else-if="step === 'preview'" class="preview-area">
      <div class="file-chip">
        <el-icon><Document /></el-icon>
        <span class="file-name">{{ fileName }}</span>
        <span class="file-size">{{ prettyBytes(fileSize) }}</span>
      </div>

      <div class="stat-row">
        <div v-for="card in cards" :key="card.key" class="stat-card" :class="`tone-${card.tone}`">
          <span class="stat-value">{{ card.value }}</span>
          <span class="stat-label">{{ card.label }}</span>
        </div>
      </div>
      <p class="stat-sentence" :class="{ 'is-warn': (report?.invalid ?? 0) > 0 }">{{ sentence }}</p>

      <el-table
        v-if="rows.length"
        :data="rows"
        size="small"
        max-height="340"
        row-key="line"
        :row-class-name="rowClass"
      >
        <el-table-column label="行" width="44">
          <template #default="{ row }"><span class="yc-mono">#{{ row.line }}</span></template>
        </el-table-column>
        <el-table-column label="订单号" width="170" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="yc-mono order-no">{{ row.orderNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="58">
          <template #default="{ row }">{{ row.statusText || '—' }}</template>
        </el-table-column>
        <el-table-column label="件数" width="56">
          <template #default="{ row }">
            <span class="yc-mono">{{ shipItemText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="承运商" width="78" show-overflow-tooltip>
          <template #default="{ row }">{{ row.company || '—' }}</template>
        </el-table-column>
        <el-table-column label="运单号" width="112" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="yc-mono">{{ row.trackingNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="结论" min-width="154">
          <template #default="{ row }">
            <span v-if="row.valid" class="ok-text">可发货</span>
            <span v-else class="bad-text row-note">{{ shipRowVerdict(row) }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="drawer-actions">
        <el-button @click="backToPick">重新选择</el-button>
        <el-button type="primary" :loading="busy" :disabled="!executable" @click="doImport">
          {{ buttonText }}
        </el-button>
      </div>
    </div>

    <div v-else class="done-area">
      <div class="stat-row three">
        <div v-for="card in resultCards" :key="card.key" class="stat-card" :class="`tone-${card.tone}`">
          <span class="stat-value">{{ card.value }}</span>
          <span class="stat-label">{{ card.label }}</span>
        </div>
      </div>
      <p class="stat-sentence">{{ resultSentence }}</p>

      <el-table :data="result?.items ?? []" size="small" max-height="360">
        <el-table-column label="订单号" width="196">
          <template #default="{ row }">
            <span class="yc-mono order-no">{{ row.orderNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="结果" width="82">
          <template #default="{ row }">
            <span class="result-pill" :class="`tone-${shipResultTone(row.result)}`">
              {{ resultLabel(row.result) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="说明" min-width="240">
          <template #default="{ row }">
            <span class="row-note">{{ shipResultMessage(row) }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="drawer-actions">
        <el-button @click="backToPick">再导一个文件</el-button>
        <el-button type="primary" @click="emit('update:modelValue', false)">完成</el-button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import axios from 'axios'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Document, UploadFilled } from '@element-plus/icons-vue'
import { api, TOKEN_KEY } from '../api'
import { checkCsvFile, fileNameFromDisposition, prettyBytes, saveBlob } from '../utils/csvExport'
import type {
  ShipImportReport,
  ShipImportResult,
  ShipImportRow,
  ShipResult,
} from '../utils/shipImport'
import {
  shipButtonText,
  shipCanExecute,
  shipItemText,
  shipPreviewCards,
  shipPreviewSentence,
  shipResultCards,
  shipResultMessage,
  shipResultSentence,
  shipResultTone,
  shipRowTone,
  shipRowVerdict,
} from '../utils/shipImport'

defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; imported: [] }>()

const step = ref<'pick' | 'preview' | 'done'>('pick')
const busy = ref(false)
const errorText = ref('')
const fileName = ref('')
const fileSize = ref(0)
const picked = ref<File | null>(null)
const report = ref<ShipImportReport | null>(null)
const result = ref<ShipImportResult | null>(null)

const executable = computed(() => shipCanExecute(report.value))
const rows = computed(() => report.value?.rows ?? [])
const cards = computed(() => shipPreviewCards(report.value))
const sentence = computed(() => shipPreviewSentence(report.value))
const buttonText = computed(() => shipButtonText(report.value))
const resultCards = computed(() => shipResultCards(result.value))
const resultSentence = computed(() => shipResultSentence(result.value))

function reset() {
  step.value = 'pick'
  busy.value = false
  errorText.value = ''
  fileName.value = ''
  fileSize.value = 0
  picked.value = null
  report.value = null
  result.value = null
}

function backToPick() {
  step.value = 'pick'
  errorText.value = ''
  report.value = null
  result.value = null
}

function rowClass({ row }: { row: ShipImportRow }) {
  const tone = shipRowTone(row)
  return tone === 'ok' ? '' : `row-${tone}`
}

/** 结果标签中文：与后端三分一一对应。 */
function resultLabel(value: ShipResult): string {
  if (value === 'SUCCESS') {
    return '已发货'
  }
  return value === 'SKIPPED' ? '跳过' : '失败'
}

async function onPick(upload: { raw?: File; name?: string; size?: number }) {
  const file = upload.raw
  if (!file) {
    return
  }
  const invalid = checkCsvFile({ name: upload.name || file.name, size: upload.size ?? file.size })
  if (invalid) {
    errorText.value = invalid
    return
  }
  errorText.value = ''
  fileName.value = file.name
  fileSize.value = file.size
  picked.value = file
  busy.value = true
  try {
    const body = new FormData()
    body.append('file', file)
    report.value = (await api.post('/admin/orders/ship/import/preview', body)) as unknown as ShipImportReport
    step.value = 'preview'
  } catch {
    // 拦截器已提示具体原因（缺列 / 超行数 / 空文件），留在选文件态
    backToPick()
  } finally {
    busy.value = false
  }
}

async function doImport() {
  if (!picked.value || !executable.value) {
    return
  }
  const count = report.value?.valid ?? 0
  const invalid = report.value?.invalid ?? 0
  try {
    await ElMessageBox.confirm(
      invalid > 0
        ? `将发货 ${count} 单，另 ${invalid} 行会被跳过（订单状态不符或订单号有问题）。发货后买家立即可见包裹，不可撤销。`
        : `将发货 ${count} 单，发货后买家立即可见包裹，不可撤销。`,
      '确认批量发货',
      { type: 'warning', confirmButtonText: `发货 ${count} 单`, cancelButtonText: '再看看' },
    )
  } catch {
    return
  }
  busy.value = true
  try {
    const body = new FormData()
    body.append('file', picked.value)
    result.value = (await api.post('/admin/orders/ship/import', body)) as unknown as ShipImportResult
    step.value = 'done'
    if (result.value.succeeded > 0) {
      ElMessage.success(`已发货 ${result.value.succeeded} 单`)
    } else {
      ElMessage.warning('没有订单被发货，请查看逐行说明')
    }
    emit('imported')
  } finally {
    busy.value = false
  }
}

async function downloadTemplate() {
  try {
    // 下载走裸 axios：api 实例会把响应当 R<T> 解包，二进制会解析失败
    const resp = await axios.get('/api/admin/orders/ship/import-template', {
      headers: { Authorization: `Bearer ${localStorage.getItem(TOKEN_KEY) || ''}` },
      responseType: 'blob',
    })
    const name =
      fileNameFromDisposition(resp.headers['content-disposition']) || 'ship-import-template.csv'
    saveBlob(resp.data, name)
  } catch {
    ElMessage.error('模板下载失败，请稍后再试')
  }
}
</script>

<style scoped>
.import-hint {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--yc-bg-soft, #f6f7f9);
  margin-bottom: 16px;
}

.import-hint p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--yc-text-2, #5b6472);
}

.import-hint code {
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(0, 0, 0, 0.05);
  font-family: var(--yc-font-mono, ui-monospace, monospace);
  font-size: 12px;
}

.import-hint strong {
  color: var(--yc-text-1, #2b3038);
}

.pick-area :deep(.el-upload-dragger) {
  padding: 34px 16px;
}

.pick-inner {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
}

.pick-icon {
  font-size: 34px;
  color: var(--yc-text-3, #98a1b0);
}

.pick-title {
  margin: 0;
  font-size: 14px;
  color: var(--yc-text-1, #2b3038);
}

.pick-note {
  margin: 0;
  font-size: 12px;
  color: var(--yc-text-3, #98a1b0);
}

.pick-error {
  margin: 10px 0 0;
  font-size: 12.5px;
  color: var(--yc-danger, #d4342c);
}

.file-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  border-radius: 8px;
  border: 1px solid var(--yc-border, #e6e8ec);
  font-size: 13px;
}

.file-name {
  font-family: var(--yc-font-mono, ui-monospace, monospace);
}

.file-size {
  margin-left: auto;
  color: var(--yc-text-3, #98a1b0);
  font-size: 12px;
}

.stat-row {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
  margin: 14px 0 8px;
}

.stat-row.three {
  grid-template-columns: repeat(3, 1fr);
}

.stat-card {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--yc-bg-soft, #f6f7f9);
  border-left: 3px solid transparent;
}

.stat-card.tone-new {
  border-left-color: var(--yc-success, #17a673);
}

.stat-card.tone-warn {
  border-left-color: #f59e0b;
}

.stat-card.tone-error {
  border-left-color: var(--yc-danger, #d4342c);
}

.stat-value {
  font-size: 22px;
  font-weight: 600;
  line-height: 1.2;
}

.stat-label {
  font-size: 12px;
  color: var(--yc-text-3, #98a1b0);
}

.stat-sentence {
  margin: 0 0 12px;
  font-size: 12.5px;
  color: var(--yc-text-2, #5b6472);
}

.stat-sentence.is-warn {
  color: #b45309;
}

.order-no {
  font-size: 12px;
  white-space: nowrap;
}

.ok-text {
  font-size: 12.5px;
  color: var(--yc-success, #17a673);
}

.bad-text {
  font-size: 12.5px;
  color: var(--yc-danger, #d4342c);
}

.row-note {
  display: block;
  line-height: 1.45;
  white-space: normal;
  word-break: break-word;
}

.result-pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 12px;
  line-height: 1.6;
}

.result-pill.tone-new {
  color: #0f7a55;
  background: rgba(23, 166, 115, 0.12);
}

.result-pill.tone-warn {
  color: #b45309;
  background: rgba(245, 158, 11, 0.14);
}

.result-pill.tone-error {
  color: var(--yc-danger, #d4342c);
  background: rgba(212, 52, 44, 0.1);
}

.drawer-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
}

/* 无效行整行淡红，状态类问题淡黄：一眼分出「改表」与「看一眼订单」 */
:deep(.el-table__row.row-skip) td {
  background: rgba(245, 158, 11, 0.06);
}

:deep(.el-table__row.row-bad) td {
  background: rgba(212, 52, 44, 0.05);
}
</style>
