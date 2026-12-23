<template>
  <el-drawer
    :model-value="modelValue"
    :title="step === 'done' ? '库存调整完成' : '批量调库存'"
    size="min(900px, 94vw)"
    @update:model-value="emit('update:modelValue', $event)"
    @closed="reset"
  >
    <div v-if="step !== 'done'" class="import-hint">
      <p>
        列固定为 <code>skuNo,mode,value</code>：<strong>SET</strong> 覆盖为绝对值、<strong>DELTA</strong> 增减（可为负）。
        先用「导出当前库存」拿到真实编码，改完另存 CSV 回传即可。
      </p>
      <el-button link type="primary" :icon="Download" @click="downloadTemplate">下载模板</el-button>
    </div>

    <div v-if="step === 'pick'" class="pick-area">
      <el-upload drag accept=".csv" :auto-upload="false" :show-file-list="false" :on-change="onPick">
        <div class="pick-inner">
          <el-icon class="pick-icon"><UploadFilled /></el-icon>
          <p class="pick-title">把 CSV 拖到这里，或点击选择文件</p>
          <p class="pick-note">单文件 ≤2MB、≤500 行；同一编码在文件里只能出现一次</p>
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
      <p class="stat-sentence" :class="{ 'is-error': !executable }">{{ sentence }}</p>

      <el-table v-if="rows.length" :data="rows" size="small" max-height="360" row-key="line">
        <el-table-column label="行" width="50">
          <template #default="{ row }"><span class="yc-mono">#{{ row.line }}</span></template>
        </el-table-column>
        <el-table-column label="规格编码" width="150">
          <template #default="{ row }">
            <span class="yc-mono">{{ row.skuNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="规格" min-width="120" show-overflow-tooltip>
          <template #default="{ row }">{{ row.skuName || '—' }}</template>
        </el-table-column>
        <el-table-column label="方式" width="62">
          <template #default="{ row }">{{ modeText(row.mode) }}</template>
        </el-table-column>
        <el-table-column label="调整值" width="72">
          <template #default="{ row }">
            <span v-if="row.value !== null && row.value !== undefined" class="yc-mono">{{ row.value }}</span>
            <span v-else class="yc-muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="当前 → 目标" width="118">
          <template #default="{ row }">
            <span class="yc-mono" :class="{ 'is-bad': !row.valid }">{{ transitionText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="结论" min-width="170">
          <template #default="{ row }">
            <span v-if="row.valid" class="ok-text">可执行</span>
            <span v-else class="bad-text row-note">{{ row.message }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="drawer-actions">
        <el-button @click="backToPick">重新选择</el-button>
        <el-button type="primary" :loading="busy" :disabled="!executable" @click="doImport">确认调整</el-button>
      </div>
    </div>

    <div v-else class="done-area">
      <div class="stat-row">
        <div class="stat-card tone-new">
          <span class="stat-value">{{ result?.adjusted ?? 0 }}</span>
          <span class="stat-label">已调整规格</span>
        </div>
        <div class="stat-card tone-update">
          <span class="stat-value">{{ netText }}</span>
          <span class="stat-label">库存净变化</span>
        </div>
      </div>
      <p class="stat-sentence">{{ doneSentence }}</p>

      <div class="drawer-actions">
        <el-button @click="backToPick">再导入一个文件</el-button>
        <el-button type="primary" @click="emit('update:modelValue', false)">完成</el-button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import axios from 'axios'
import { ElMessage } from 'element-plus'
import { Download, Document, UploadFilled } from '@element-plus/icons-vue'
import { api, TOKEN_KEY } from '../api'
import { checkCsvFile, fileNameFromDisposition, prettyBytes, saveBlob } from '../utils/csvExport'
import type { StockImportReport, StockImportResult } from '../utils/stockImport'
import {
  canExecute,
  modeText,
  previewCards,
  previewSentence,
  resultSentence,
  transitionText,
} from '../utils/stockImport'

defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; imported: [] }>()

const step = ref<'pick' | 'preview' | 'done'>('pick')
const busy = ref(false)
const errorText = ref('')
const fileName = ref('')
const fileSize = ref(0)
const picked = ref<File | null>(null)
const report = ref<StockImportReport | null>(null)
const result = ref<StockImportResult | null>(null)

const executable = computed(() => canExecute(report.value))
const rows = computed(() => report.value?.rows ?? [])
const cards = computed(() => previewCards(report.value))
const sentence = computed(() => previewSentence(report.value))
const doneSentence = computed(() => resultSentence(result.value))
const netText = computed(() => {
  const net = result.value?.netChange ?? 0
  return net > 0 ? `+${net}` : String(net)
})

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
    report.value = (await api.post('/admin/skus/stock/import/preview', body)) as unknown as StockImportReport
    step.value = 'preview'
  } catch {
    // 拦截器已提示具体原因（缺列 / 超行数等），留在选文件态
    backToPick()
  } finally {
    busy.value = false
  }
}

async function doImport() {
  if (!picked.value || !executable.value) {
    return
  }
  busy.value = true
  try {
    const body = new FormData()
    body.append('file', picked.value)
    result.value = (await api.post('/admin/skus/stock/import', body)) as unknown as StockImportResult
    step.value = 'done'
    ElMessage.success(doneSentence.value)
    emit('imported')
  } finally {
    busy.value = false
  }
}

async function downloadTemplate() {
  try {
    // 下载走裸 axios：api 实例会把响应当 R<T> 解包，二进制会解析失败
    const resp = await axios.get('/api/admin/skus/stock/import-template', {
      headers: { Authorization: `Bearer ${localStorage.getItem(TOKEN_KEY) || ''}` },
      responseType: 'blob',
    })
    const name = fileNameFromDisposition(resp.headers['content-disposition']) || 'sku-stock-import-template.csv'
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

.stat-card.tone-update {
  border-left-color: var(--yc-primary, #2f6bff);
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

.stat-sentence.is-error {
  color: var(--yc-danger, #d4342c);
}

.is-bad {
  color: var(--yc-danger, #d4342c);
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

.done-area .stat-row {
  grid-template-columns: repeat(2, minmax(0, 260px));
}

.drawer-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
}
</style>
