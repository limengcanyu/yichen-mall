<template>
  <el-drawer
    :model-value="modelValue"
    :title="step === 'done' ? '导入完成' : '批量导入商品'"
    size="660px"
    @update:model-value="emit('update:modelValue', $event)"
    @closed="reset"
  >
    <div class="import-hint">
      <p>
        CSV 一行一个规格，<strong>商品级字段只填在该商品首行</strong>；商品编码留空即新建，
        库存列仅对新建规格生效（已有规格请走「调库存」）。
      </p>
      <el-button link type="primary" :icon="Download" @click="downloadTemplate">下载模板</el-button>
    </div>

    <!-- 第一步：选文件 -->
    <div v-if="step === 'pick'" class="pick-area">
      <el-upload
        drag
        accept=".csv"
        :auto-upload="false"
        :show-file-list="false"
        :on-change="onPick"
      >
        <div class="pick-inner">
          <el-icon class="pick-icon"><UploadFilled /></el-icon>
          <p class="pick-title">把 CSV 拖到这里，或点击选择文件</p>
          <p class="pick-note">单文件 ≤2MB、≤500 数据行；表头需含 spuName / skuName / price</p>
        </div>
      </el-upload>
      <p v-if="errorText" class="pick-error">{{ errorText }}</p>
    </div>

    <!-- 第二步：预览 -->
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
      <p class="stat-sentence" :class="{ 'is-error': blocked }">{{ sentence }}</p>

      <div v-if="warnings.length" class="warn-block">
        <button type="button" class="warn-toggle" @click="showWarnings = !showWarnings">
          <el-icon><Warning /></el-icon>
          {{ warnings.length }} 条提示（不影响导入）
          <span class="warn-arrow">{{ showWarnings ? '收起' : '展开' }}</span>
        </button>
        <ul v-if="showWarnings" class="warn-list">
          <li v-for="(item, index) in warnings" :key="index">
            第 {{ item.line }} 行：{{ issueText([item]) }}
          </li>
        </ul>
      </div>

      <div v-if="errorRows.length" class="error-block">
        <h4>需要修正的行（{{ errorRows.length }}）</h4>
        <el-table :data="errorRows" size="small" max-height="320" row-key="line">
          <el-table-column label="行号" width="76">
            <template #default="{ row }"><span class="yc-mono">#{{ row.line }}</span></template>
          </el-table-column>
          <el-table-column label="问题" min-width="300">
            <template #default="{ row }">{{ issueText(row.items) }}</template>
          </el-table-column>
        </el-table>
      </div>

      <div class="drawer-actions">
        <el-button @click="backToPick">重新选择</el-button>
        <el-button type="primary" :loading="busy" :disabled="blocked" @click="doImport">
          确认导入
        </el-button>
      </div>
    </div>

    <!-- 第三步：结果 -->
    <div v-else class="done-area">
      <div class="stat-row">
        <div v-for="card in doneCards" :key="card.key" class="stat-card" :class="`tone-${card.tone}`">
          <span class="stat-value">{{ card.value }}</span>
          <span class="stat-label">{{ card.label }}</span>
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
import { Download, Document, UploadFilled, Warning } from '@element-plus/icons-vue'
import { api, TOKEN_KEY } from '../api'
import { checkCsvFile, fileNameFromDisposition, prettyBytes, saveBlob } from '../utils/csvExport'
import type { ImportReport, ImportResult } from '../utils/importReport'
import {
  hasBlockingError,
  issueText,
  issuesByLine,
  previewCards,
  previewSentence,
  resultCards,
  resultSentence,
} from '../utils/importReport'

defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; imported: [] }>()

const step = ref<'pick' | 'preview' | 'done'>('pick')
const busy = ref(false)
const errorText = ref('')
const fileName = ref('')
const fileSize = ref(0)
const picked = ref<File | null>(null)
const report = ref<ImportReport | null>(null)
const result = ref<ImportResult | null>(null)
const showWarnings = ref(false)

const blocked = computed(() => hasBlockingError(report.value))
const cards = computed(() => previewCards(report.value))
const sentence = computed(() => previewSentence(report.value))
const errorRows = computed(() => issuesByLine(report.value?.errors))
const warnings = computed(() => report.value?.warnings ?? [])
const doneCards = computed(() => resultCards(result.value))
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
  showWarnings.value = false
}

function backToPick() {
  step.value = 'pick'
  report.value = null
  result.value = null
  errorText.value = ''
  showWarnings.value = false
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
  await preview(file)
}

async function preview(file: File) {
  busy.value = true
  try {
    const body = new FormData()
    body.append('file', file)
    report.value = (await api.post('/admin/spus/import/preview', body)) as unknown as ImportReport
    step.value = 'preview'
  } catch {
    // 拦截器已提示具体原因（缺列 / 超行数 / 编码不存在等），这里只留在选文件态
    backToPick()
  } finally {
    busy.value = false
  }
}

async function doImport() {
  if (!picked.value || blocked.value) {
    return
  }
  busy.value = true
  try {
    const body = new FormData()
    body.append('file', picked.value)
    result.value = (await api.post('/admin/spus/import', body)) as unknown as ImportResult
    step.value = 'done'
    ElMessage.success('导入完成')
    emit('imported')
  } finally {
    busy.value = false
  }
}

async function downloadTemplate() {
  try {
    // 下载走裸 axios：api 实例会把响应当 R<T> 解包，二进制会解析失败
    const resp = await axios.get('/api/admin/spus/import-template', {
      headers: { Authorization: `Bearer ${localStorage.getItem(TOKEN_KEY) || ''}` },
      responseType: 'blob',
    })
    const name = fileNameFromDisposition(resp.headers['content-disposition']) || 'spu-import-template.csv'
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
  margin: 0 0 14px;
  font-size: 12.5px;
  color: var(--yc-text-2, #5b6472);
}

.stat-sentence.is-error {
  color: var(--yc-danger, #d4342c);
}

.warn-block {
  margin-bottom: 14px;
}

.warn-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0;
  border: 0;
  background: none;
  font-size: 12.5px;
  color: var(--yc-warning, #d98600);
  cursor: pointer;
}

.warn-arrow {
  color: var(--yc-text-3, #98a1b0);
  text-decoration: underline;
}

.warn-list {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--yc-text-2, #5b6472);
}

.error-block h4 {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
}

.drawer-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
}
</style>
