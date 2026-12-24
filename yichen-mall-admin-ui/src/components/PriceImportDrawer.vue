<template>
  <el-drawer
    :model-value="modelValue"
    :title="step === 'done' ? '改价完成' : '批量改价'"
    size="min(880px, 94vw)"
    @update:model-value="emit('update:modelValue', $event)"
    @closed="reset"
  >
    <div v-if="step !== 'done'" class="import-hint">
      <p>
        列固定为 <code>skuNo,price</code>：价格大于 0、最多两位小数（超两位直接拒绝，不做四舍五入）。
        可直接用「导出当前库存」的文件只改 <code>price</code> 列回传，多余列会被忽略。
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
        <el-table-column label="规格" min-width="130" show-overflow-tooltip>
          <template #default="{ row }">{{ row.skuName || '—' }}</template>
        </el-table-column>
        <el-table-column label="当前 → 目标" width="190">
          <template #default="{ row }">
            <span class="yc-mono" :class="{ 'is-bad': !row.valid }">{{ transitionText(row) }}</span>
            <span v-if="row.valid" class="sign" :class="`sign-${rowTone(row)}`">{{ directionSign(rowTone(row)) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="结论" min-width="170">
          <template #default="{ row }">
            <span v-if="row.valid" class="ok-text">
              {{ rowTone(row) === 'same' ? '与当前价相同' : '可执行' }}
            </span>
            <span v-else class="bad-text row-note">{{ row.message }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="drawer-actions">
        <el-button @click="backToPick">重新选择</el-button>
        <el-button type="primary" :loading="busy" :disabled="!executable" @click="doImport">确认改价</el-button>
      </div>
    </div>

    <div v-else class="done-area">
      <div class="stat-row">
        <div class="stat-card tone-new">
          <span class="stat-value">{{ result?.adjusted ?? 0 }}</span>
          <span class="stat-label">已改价规格</span>
        </div>
        <div class="stat-card tone-update">
          <span class="stat-value">{{ result?.raised ?? 0 }}</span>
          <span class="stat-label">其中涨价</span>
        </div>
        <div class="stat-card tone-update">
          <span class="stat-value">{{ result?.lowered ?? 0 }}</span>
          <span class="stat-label">其中降价</span>
        </div>
        <div class="stat-card tone-neutral">
          <span class="stat-value">{{ result?.unchanged ?? 0 }}</span>
          <span class="stat-label">价格未变</span>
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
import type { PriceImportReport, PriceImportResult } from '../utils/priceImport'
import {
  canExecute,
  directionSign,
  previewCards,
  previewSentence,
  resultSentence,
  rowTone,
  transitionText,
} from '../utils/priceImport'

defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; imported: [] }>()

const step = ref<'pick' | 'preview' | 'done'>('pick')
const busy = ref(false)
const errorText = ref('')
const fileName = ref('')
const fileSize = ref(0)
const picked = ref<File | null>(null)
const report = ref<PriceImportReport | null>(null)
const result = ref<PriceImportResult | null>(null)

const executable = computed(() => canExecute(report.value))
const rows = computed(() => report.value?.rows ?? [])
const cards = computed(() => previewCards(report.value))
const sentence = computed(() => previewSentence(report.value))
const doneSentence = computed(() => resultSentence(result.value))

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
    report.value = (await api.post('/admin/skus/price/import/preview', body)) as unknown as PriceImportReport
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
    result.value = (await api.post('/admin/skus/price/import', body)) as unknown as PriceImportResult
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
    const resp = await axios.get('/api/admin/skus/price/import-template', {
      headers: { Authorization: `Bearer ${localStorage.getItem(TOKEN_KEY) || ''}` },
      responseType: 'blob',
    })
    const name = fileNameFromDisposition(resp.headers['content-disposition']) || 'sku-price-import-template.csv'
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
  color: var(--yc-text-3, #8a93a3);
}

.pick-title {
  margin: 4px 0 0;
  font-size: 14px;
  color: var(--yc-text-1, #1f2733);
}

.pick-note {
  margin: 0;
  font-size: 12px;
  color: var(--yc-text-3, #8a93a3);
}

.pick-error {
  margin: 10px 0 0;
  font-size: 12.5px;
  color: var(--el-color-danger, #f56c6c);
}

.file-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border-radius: 8px;
  background: var(--yc-bg-soft, #f6f7f9);
  font-size: 12.5px;
  color: var(--yc-text-2, #5b6472);
  margin-bottom: 12px;
}

.file-name {
  font-family: var(--yc-font-mono, ui-monospace, monospace);
}

.file-size {
  color: var(--yc-text-3, #8a93a3);
}

.stat-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 10px;
  margin-bottom: 10px;
}

.stat-card {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--yc-bg-soft, #f6f7f9);
}

.stat-value {
  font-size: 20px;
  font-weight: 600;
  font-family: var(--yc-font-mono, ui-monospace, monospace);
}

.stat-label {
  font-size: 12px;
  color: var(--yc-text-3, #8a93a3);
}

.tone-new .stat-value {
  color: var(--el-color-primary, #409eff);
}

.tone-update .stat-value {
  color: var(--el-color-warning, #e6a23c);
}

.tone-error .stat-value {
  color: var(--el-color-danger, #f56c6c);
}

.stat-sentence {
  margin: 0 0 12px;
  font-size: 12.5px;
  color: var(--yc-text-2, #5b6472);
}

.stat-sentence.is-error {
  color: var(--el-color-danger, #f56c6c);
}

.sign {
  margin-left: 6px;
  font-weight: 700;
}

.sign-up {
  color: var(--el-color-danger, #f56c6c);
}

.sign-down {
  color: var(--el-color-success, #67c23a);
}

.sign-same {
  color: var(--yc-text-3, #8a93a3);
}

.ok-text {
  color: var(--el-color-success, #67c23a);
}

.bad-text {
  color: var(--el-color-danger, #f56c6c);
}

.is-bad {
  color: var(--yc-text-3, #8a93a3);
}

.row-note {
  font-size: 12.5px;
}

.drawer-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 16px;
}
</style>
