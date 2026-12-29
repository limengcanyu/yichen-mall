<template>
  <el-drawer
    :model-value="modelValue"
    :size="640"
    title="导入银行对账单"
    @update:model-value="emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div class="drawer-body">
      <el-form label-width="88px" size="default">
        <el-form-item label="对账账户" required>
          <el-select v-model="accountId" filterable placeholder="选一个资金账户" class="wide" @change="onAccountChange">
            <el-option
              v-for="item in accounts"
              :key="item.id"
              :label="item.name"
              :value="item.id"
            >
              <span class="option-name">{{ item.name }}</span>
              <span class="option-note">{{ item.code }} · 余额 {{ formatMoney(item.balance) }}</span>
            </el-option>
          </el-select>
          <div class="hint">
            停用账户也能导入（历史对账），只是预览会多一条提示；账户选项里不出现的就是已停用。
          </div>
        </el-form-item>
        <el-form-item label="对账单">
          <el-upload
            drag
            accept=".csv"
            :auto-upload="false"
            :show-file-list="false"
            :on-change="onPick"
            class="uploader"
          >
            <div class="pick-inner">
              <el-icon class="pick-icon"><UploadFilled /></el-icon>
              <p class="pick-title">{{ fileName || '把银行导出的 CSV 拖到这里，或点击选择' }}</p>
              <p class="pick-note">
                表头 7 列：txnDate,direction,amount,balanceAfter,counterparty,summary,bankTxnNo
                · 单文件 ≤2MB、≤2000 行
              </p>
            </div>
          </el-upload>
        </el-form-item>
        <el-form-item label="备注">
          <el-input
            v-model="remark"
            type="textarea"
            :rows="2"
            maxlength="255"
            show-word-limit
            placeholder="可选，最多 255 字。例：2026 年 12 月招商银行对账单"
          />
        </el-form-item>
      </el-form>

      <div v-if="previewing" class="muted small">正在解析文件…</div>
      <div v-if="preview" class="preview">
        <div class="preview-head">
          <span class="preview-title">导入预览</span>
          <el-tag size="small" effect="light" :type="preview.valid ? 'success' : 'danger'">
            {{ preview.valid ? '可导入' : `${preview.errors.length} 处错误` }}
          </el-tag>
        </div>
        <div class="preview-line">{{ previewSummary(preview) }}</div>

        <div v-for="(text, index) in preview.errors" :key="`e${index}`" class="preview-error">
          {{ text }}
        </div>
        <div v-for="(text, index) in preview.warnings" :key="`w${index}`" class="preview-warn">
          {{ text }}
        </div>

        <el-table v-if="preview.sample.length" :data="preview.sample" size="small" class="sample">
          <el-table-column label="日期" width="100">
            <template #default="{ row }"><span class="yc-mono">{{ row.txnDate }}</span></template>
          </el-table-column>
          <el-table-column label="方向" width="64">
            <template #default="{ row }">
              <span :class="`tone-${directionTone(row.direction)}`">{{ row.directionLabel }}</span>
            </template>
          </el-table-column>
          <el-table-column label="金额" width="104" align="right">
            <template #default="{ row }">
              <span :class="`tone-${directionTone(row.direction)}`">{{ formatMoney(row.amount) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="对方 / 摘要" min-width="150">
            <template #default="{ row }">
              <div class="account-cell">
                <span>{{ row.counterparty || '—' }}</span>
                <span class="muted small">{{ row.summary || '—' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="流水号" width="132">
            <template #default="{ row }"><span class="yc-mono small">{{ row.bankTxnNo || '—' }}</span></template>
          </el-table-column>
        </el-table>
        <div v-if="preview.lineCount > preview.sample.length" class="muted small">
          仅展示前 {{ preview.sample.length }} 行，共 {{ preview.lineCount }} 行
        </div>
      </div>

      <div class="footnote">
        <p>
          <strong>导入不勾对</strong>：建批只落银行流水，勾对要靠随后的「自动勾对」或手工勾，
          所以误导入可以整批删掉（未勾对、未定稿时）。
        </p>
        <p>
          <strong>期末余额取末行</strong>：银行期末余额 = 日期最晚那行里最后一个非空余额；留空则不参与定稿（差额显示为 —）。
        </p>
      </div>
    </div>

    <template #footer>
      <div class="footer">
        <el-button size="small" @click="emit('update:modelValue', false)">取消</el-button>
        <el-button
          size="small"
          type="primary"
          :loading="saving"
          :disabled="!canImport"
          @click="save"
        >
          {{ preview ? `导入 ${preview.lineCount} 行` : '导入' }}
        </el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import type { UploadFile } from 'element-plus'
import { UploadFilled } from '@element-plus/icons-vue'
import { computed, ref } from 'vue'
import {
  adminBankStatementCreate,
  adminBankStatementPreview,
  adminPaymentAccountList,
  type BankStatementPreview,
  type PaymentAccountRow,
} from '../api'
import { directionTone, previewSummary } from '../utils/bankStatement'
import { formatMoney } from '../utils/purchaseAmount'

defineProps<{ modelValue: boolean }>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  saved: []
}>()

const accounts = ref<PaymentAccountRow[]>([])
const accountId = ref<number | null>(null)
const file = ref<File | null>(null)
const fileName = ref('')
const remark = ref('')
const preview = ref<BankStatementPreview | null>(null)
const previewing = ref(false)
const saving = ref(false)

const canImport = computed(() => preview.value !== null && preview.value.valid && !saving.value)

async function onOpen() {
  accountId.value = null
  file.value = null
  fileName.value = ''
  remark.value = ''
  preview.value = null
  await loadAccounts()
}

async function loadAccounts() {
  try {
    const data = await adminPaymentAccountList({ status: 1, pageSize: 100 })
    accounts.value = data.rows
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '账户列表加载失败')
    accounts.value = []
  }
}

async function onPick(uploadFile: UploadFile) {
  const raw = uploadFile.raw
  if (!raw) return
  if (raw.size > 2 * 1024 * 1024) {
    ElMessage.warning('文件不能超过 2MB')
    return
  }
  file.value = raw
  fileName.value = raw.name
  if (accountId.value) {
    await runPreview()
  } else {
    preview.value = null
  }
}

async function onAccountChange() {
  if (accountId.value && file.value) {
    await runPreview()
  } else if (preview.value) {
    preview.value = null
  }
}

async function runPreview() {
  if (!accountId.value || !file.value) return
  previewing.value = true
  try {
    preview.value = await adminBankStatementPreview(accountId.value, file.value)
  } catch (e) {
    preview.value = null
    ElMessage.error(e instanceof Error ? e.message : '预览失败')
  } finally {
    previewing.value = false
  }
}

async function save() {
  if (!accountId.value || !file.value || !preview.value?.valid) return
  saving.value = true
  try {
    const detail = await adminBankStatementCreate({
      accountId: accountId.value,
      remark: remark.value.trim() === '' ? undefined : remark.value.trim(),
      file: file.value,
    })
    ElMessage.success(`已导入 ${detail.batch.batchNo}（${detail.batch.lineCount} 行）`)
    emit('saved')
    emit('update:modelValue', false)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导入失败')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 8px;
}
.wide {
  width: 400px;
}
.option-name {
  margin-right: 8px;
}
.option-note {
  font-size: 12px;
  color: #94a3b8;
}
.hint {
  font-size: 12px;
  line-height: 1.7;
  color: #94a3b8;
}
.uploader {
  width: 100%;
}
.uploader :deep(.el-upload),
.uploader :deep(.el-upload-dragger) {
  width: 100%;
}
.uploader :deep(.el-upload-dragger) {
  padding: 26px 16px;
}
.pick-inner {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}
.pick-icon {
  font-size: 30px;
  color: #98a1b0;
}
.pick-title {
  margin: 0;
  font-size: 13px;
  color: #2b3038;
}
.pick-note {
  margin: 0;
  font-size: 11px;
  line-height: 1.6;
  color: #98a1b0;
}
.preview {
  margin: 4px 0 0;
  padding: 12px 14px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
}
.preview-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.preview-title {
  font-size: 12px;
  font-weight: 600;
  color: #334155;
}
.preview-line {
  font-size: 12px;
  color: #64748b;
  line-height: 1.8;
}
.preview-error {
  font-size: 12px;
  color: #b91c1c;
  line-height: 1.7;
}
.preview-warn {
  font-size: 12px;
  color: #b45309;
  line-height: 1.7;
}
.sample {
  margin-top: 8px;
}
.account-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.45;
}
.small {
  font-size: 11px;
}
.muted {
  color: #94a3b8;
}
.tone-in {
  color: #15803d;
}
.tone-out {
  color: #b91c1c;
}
.footnote {
  margin-top: 12px;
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
.footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
