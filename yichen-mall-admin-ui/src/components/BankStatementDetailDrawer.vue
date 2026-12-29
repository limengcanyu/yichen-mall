<template>
  <el-drawer
    :model-value="modelValue"
    :size="1120"
    title="银行对账详情"
    @update:model-value="emit('update:modelValue', $event)"
    @open="load"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="head">
          <div class="head-main">
            <span class="yc-mono batch-no">{{ detail.batch.batchNo }}</span>
            <el-tag size="small" effect="light" :type="bankStatusTagType(detail.batch.status)">
              {{ detail.batch.statusLabel }}
            </el-tag>
            <span class="muted">
              {{ detail.batch.accountName || '（已删账户）' }} {{ detail.batch.accountCode || '' }} ·
              {{ detail.batch.periodFrom }} → {{ detail.batch.periodTo }} ·
              {{ matchedProgressText(detail.batch.matchedCount, detail.batch.lineCount) }}
            </span>
          </div>
          <div class="head-actions">
            <el-button
              size="small"
              type="primary"
              plain
              :icon="MagicStick"
              :disabled="detail.batch.status === BANK_STATUS_SETTLED"
              :loading="matching"
              @click="autoMatch"
            >
              自动勾对
            </el-button>
            <el-button size="small" :icon="Download" :loading="exporting" @click="exportCsv">导出明细</el-button>
            <el-button
              size="small"
              type="success"
              :icon="Finished"
              :disabled="settleBlockedReason(detail.batch, detail.reconcile) !== ''"
              :title="settleBlockedReason(detail.batch, detail.reconcile)"
              :loading="settling"
              @click="settle"
            >
              定稿
            </el-button>
            <el-button
              size="small"
              type="warning"
              plain
              :icon="RefreshLeft"
              :disabled="detail.batch.status !== BANK_STATUS_SETTLED"
              :loading="settling"
              @click="unsettle"
            >
              取消定稿
            </el-button>
          </div>
        </div>

        <div class="meta">
          <span>导入人 {{ detail.batch.createdBy || '—' }}</span>
          <span>导入时间 {{ formatTime(detail.batch.createdAt) }}</span>
          <span v-if="detail.batch.settledAt">定稿 {{ detail.batch.settledBy || '—' }} {{ formatTime(detail.batch.settledAt) }}</span>
          <span v-if="detail.batch.remark">备注 {{ detail.batch.remark }}</span>
        </div>

        <div class="banner" :class="reconcileBannerClass">
          {{ reconcileBannerText }}
        </div>

        <div class="reconcile">
          <div v-for="cell in reconcileCells" :key="cell.key" class="reconcile-cell" :class="`tone-${cell.tone}`">
            <span class="reconcile-label">{{ cell.label }}</span>
            <span class="reconcile-value">{{ cell.value }}</span>
            <span class="reconcile-note">{{ cell.note }}</span>
          </div>
        </div>

        <section class="block">
          <div class="block-head">
            <span class="block-title">银行流水（{{ detail.lines.length }} 行）</span>
            <span class="muted small">
              待勾 {{ detail.lines.filter((x) => x.matchSource === null).length }} 行 · 鼠标点「待勾」可从候选中挑一笔账内流水
            </span>
          </div>
          <el-table :data="detail.lines" row-key="id" size="small" empty-text="这一批没有银行流水">
            <el-table-column label="日期" width="98">
              <template #default="{ row }"><span class="yc-mono">{{ row.txnDate }}</span></template>
            </el-table-column>
            <el-table-column label="方向" width="62">
              <template #default="{ row }">
                <span :class="`tone-${directionTone(row.direction)}`">{{ row.directionLabel }}</span>
              </template>
            </el-table-column>
            <el-table-column label="金额" width="108" align="right">
              <template #default="{ row }">
                <b :class="`tone-${directionTone(row.direction)}`">{{ formatMoney(row.amount) }}</b>
              </template>
            </el-table-column>
            <el-table-column label="当日余额" width="108" align="right">
              <template #default="{ row }">
                {{ row.balanceAfter === null ? '—' : formatMoney(row.balanceAfter) }}
              </template>
            </el-table-column>
            <el-table-column label="对方" min-width="150">
              <template #default="{ row }">{{ row.counterparty || '—' }}</template>
            </el-table-column>
            <el-table-column label="摘要" min-width="110">
              <template #default="{ row }"><span class="muted">{{ row.summary || '—' }}</span></template>
            </el-table-column>
            <el-table-column label="流水号" width="136">
              <template #default="{ row }"><span class="yc-mono small">{{ row.bankTxnNo || '—' }}</span></template>
            </el-table-column>
            <el-table-column label="勾到的账内流水" min-width="220">
              <template #default="{ row }">
                <span v-if="matchCellText(row as BankStatementLine)" class="matched">
                  {{ matchCellText(row as BankStatementLine) }}
                </span>
                <el-button
                  v-else
                  link
                  type="primary"
                  :disabled="detail.batch.status === BANK_STATUS_SETTLED"
                  @click="openCandidates(row as BankStatementLine)"
                >
                  待勾 · 选候选
                </el-button>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="86" align="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.matchSource !== null"
                  link
                  type="danger"
                  :disabled="detail.batch.status === BANK_STATUS_SETTLED"
                  :loading="unmatching === row.id"
                  @click="unmatch(row as BankStatementLine)"
                >
                  取消勾对
                </el-button>
                <span v-else class="muted small">—</span>
              </template>
            </el-table-column>
          </el-table>
        </section>

        <section class="block">
          <div class="block-head">
            <span class="block-title">账有银无（{{ detail.bookOnly.length }} 笔）</span>
            <span class="muted small">区间内有效、且未被任何批次勾过的账内流水——银行还没做的部分</span>
          </div>
          <el-table :data="detail.bookOnly" size="small" empty-text="账内流水已全部被勾上，或区间内没有流水">
            <el-table-column label="来源" width="88">
              <template #default="{ row }">{{ row.sourceLabel }}</template>
            </el-table-column>
            <el-table-column label="单号" width="168">
              <template #default="{ row }"><span class="yc-mono">{{ row.refNo }}</span></template>
            </el-table-column>
            <el-table-column label="发生日期" width="104">
              <template #default="{ row }"><span class="yc-mono">{{ row.occurredOn || '—' }}</span></template>
            </el-table-column>
            <el-table-column label="方向" width="62">
              <template #default="{ row }">
                <span :class="`tone-${directionTone(row.direction)}`">{{ row.directionLabel }}</span>
              </template>
            </el-table-column>
            <el-table-column label="金额" width="112" align="right">
              <template #default="{ row }">{{ formatMoney(row.amount) }}</template>
            </el-table-column>
            <el-table-column label="关联方" min-width="160">
              <template #default="{ row }">{{ row.partyName || '—' }}</template>
            </el-table-column>
            <el-table-column label="备注" min-width="140">
              <template #default="{ row }"><span class="muted">{{ row.remark || '—' }}</span></template>
            </el-table-column>
          </el-table>
        </section>

        <div class="footnote">
          <p>
            <strong>差额 0 才能定稿</strong>：定稿要求导入时带了银行期末余额、且调整后银行与调整后账面相等；
            缺余额时差额显示为 `—`（不能假装平了）。
          </p>
          <p>
            <strong>勾对 1:1 且全局唯一</strong>：一笔账内流水只能被一个批次勾上；自动勾对只认「同账户 / 同方向 / 同金额 /
            日期差 ≤3 天 / 候选唯一」，多候选留手工，不猜。
          </p>
          <p>
            <strong>定稿冻结、不改余额</strong>：定稿后勾对与自动勾对都冻结，取消定稿即可继续；两者都不改账户余额，
            也不生成凭证。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty muted">对账批次不存在或已被删除</div>
    </div>

    <el-dialog v-model="candidatesVisible" title="选一笔账内流水勾对" width="620px" append-to-body>
      <div class="dialog-note">
        银行行：{{ formatMoney(activeLine?.amount) }} · {{ activeLine?.directionLabel }} · {{ activeLine?.txnDate }}
        {{ activeLine?.counterparty || '' }}
        <br />
        只列「同账户、未被任何批次勾过」的流水；方向与金额必须一致，日期差 ≤3 天。
      </div>
      <el-table v-loading="candidatesLoading" :data="candidates" size="small" empty-text="没有可勾的账内流水">
        <el-table-column label="来源" width="88">
          <template #default="{ row }">{{ row.sourceLabel }}</template>
        </el-table-column>
        <el-table-column label="单号" width="160">
          <template #default="{ row }"><span class="yc-mono">{{ row.refNo }}</span></template>
        </el-table-column>
        <el-table-column label="日期" width="104">
          <template #default="{ row }"><span class="yc-mono">{{ row.occurredOn || '—' }}</span></template>
        </el-table-column>
        <el-table-column label="金额" width="112" align="right">
          <template #default="{ row }">{{ formatMoney(row.amount) }}</template>
        </el-table-column>
        <el-table-column label="关联方" min-width="140">
          <template #default="{ row }">{{ row.partyName || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="76" align="right">
          <template #default="{ row }">
            <el-button link type="primary" :loading="matchingLine" @click="match(row as BankStatementFlow)">
              勾这行
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Download, Finished, MagicStick, RefreshLeft } from '@element-plus/icons-vue'
import { computed, ref } from 'vue'
import {
  adminBankStatementAutoMatch,
  adminBankStatementCandidates,
  adminBankStatementDetail,
  adminBankStatementMatch,
  adminBankStatementSettle,
  adminBankStatementUnmatch,
  adminBankStatementUnsettle,
  exportBankStatementCsv,
  type BankReconcileView,
  type BankStatementDetail,
  type BankStatementFlow,
  type BankStatementLine,
} from '../api'
import {
  BANK_STATUS_SETTLED,
  autoMatchText,
  bankStatusTagType,
  bankVarianceText,
  bankVarianceTone,
  directionTone,
  matchCellText,
  matchedProgressText,
  settleBlockedReason,
} from '../utils/bankStatement'
import { saveBlob } from '../utils/csvExport'
import { formatMoney } from '../utils/purchaseAmount'

const props = defineProps<{ modelValue: boolean; statementId: number | null }>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  changed: []
}>()

const loading = ref(false)
const matching = ref(false)
const matchingLine = ref(false)
const exporting = ref(false)
const settling = ref(false)
const unmatching = ref<number | null>(null)
const detail = ref<BankStatementDetail | null>(null)

const candidatesVisible = ref(false)
const candidatesLoading = ref(false)
const candidates = ref<BankStatementFlow[]>([])
const activeLine = ref<BankStatementLine | null>(null)

interface Cell {
  key: string
  label: string
  value: string
  note: string
  tone: 'plain' | 'in' | 'out' | 'zero' | 'minus' | 'none'
}

const reconcileCells = computed<Cell[]>(() => {
  const r: BankReconcileView | null = detail.value?.reconcile ?? null
  if (!r) return []
  return [
    {
      key: 'bank',
      label: '银行期末余额',
      value: r.statementBalance === null ? '—' : formatMoney(r.statementBalance),
      note: '对账单末行最后一个非空余额',
      tone: r.statementBalance === null ? 'none' : 'plain',
    },
    {
      key: 'bankOnly',
      label: '银有账无净额',
      value: bankVarianceText(r.bankOnlyNet),
      note: '未勾银行行：收入 − 支出',
      tone: bankVarianceTone(r.bankOnlyNet),
    },
    {
      key: 'adjustedBank',
      label: '调整后银行',
      value: r.adjustedBank === null ? '—' : formatMoney(r.adjustedBank),
      note: '银行期末 − 银有账无',
      tone: r.adjustedBank === null ? 'none' : 'plain',
    },
    {
      key: 'book',
      label: '账面期末余额',
      value: formatMoney(r.bookBalance),
      note: '资金日记账区间末（含结账快照）',
      tone: 'plain',
    },
    {
      key: 'bookOnly',
      label: '账有银无净额',
      value: bankVarianceText(r.bookOnlyNet),
      note: '未勾账内流水：流入 − 流出',
      tone: bankVarianceTone(r.bookOnlyNet),
    },
    {
      key: 'adjustedBook',
      label: '调整后账面',
      value: formatMoney(r.adjustedBook),
      note: '账面期末 − 账有银无',
      tone: 'plain',
    },
    {
      key: 'variance',
      label: '差额',
      value: bankVarianceText(r.variance),
      note: '调整后银行 − 调整后账面，0 才能定稿',
      tone: bankVarianceTone(r.variance),
    },
  ]
})

const reconcileBannerClass = computed(() => {
  const r = detail.value?.reconcile
  if (!r) return 'info'
  if (r.statementBalance === null) return 'info'
  return Math.round((r.variance ?? 0) * 100) === 0 ? 'ok' : 'warn'
})

const reconcileBannerText = computed(() => {
  const r = detail.value?.reconcile
  if (!r) return ''
  if (r.statementBalance === null) {
    return '对账单没有可用期末余额（末行余额为空）：差额算不出来，也不能定稿；请换一份带余额的对账单，或先人工核对。'
  }
  if (Math.round((r.variance ?? 0) * 100) === 0) {
    return '调整后银行与调整后账面相等，差额为 0 —— 可以定稿；定稿后勾对冻结，取消定稿才能继续改。'
  }
  return `仍有差额 ${bankVarianceText(r.variance)}：先看「账有银无」里是否有银行还没处理的流水，`
    + '再看银行行里是否有账内没记的（银有账无）；这笔差错不平，定稿会被拒绝。'
})

async function load() {
  if (!props.statementId) {
    detail.value = null
    return
  }
  loading.value = true
  try {
    detail.value = await adminBankStatementDetail(props.statementId)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '对账批次加载失败')
    detail.value = null
  } finally {
    loading.value = false
  }
}

async function autoMatch() {
  if (!props.statementId || matching.value) return
  matching.value = true
  try {
    const result = await adminBankStatementAutoMatch(props.statementId)
    ElMessage.success(autoMatchText(result))
    await load()
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '自动勾对失败')
  } finally {
    matching.value = false
  }
}

async function openCandidates(line: BankStatementLine) {
  if (!props.statementId) return
  activeLine.value = line
  candidates.value = []
  candidatesVisible.value = true
  candidatesLoading.value = true
  try {
    candidates.value = await adminBankStatementCandidates(props.statementId, line.id)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '候选加载失败')
  } finally {
    candidatesLoading.value = false
  }
}

async function match(flow: BankStatementFlow) {
  const line = activeLine.value
  if (!line || matchingLine.value) return
  matchingLine.value = true
  try {
    detail.value = await adminBankStatementMatch(line.id, { source: flow.source, refId: flow.refId })
    candidatesVisible.value = false
    ElMessage.success(`已勾上 ${flow.refNo}`)
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '勾对失败')
  } finally {
    matchingLine.value = false
  }
}

async function unmatch(line: BankStatementLine) {
  if (unmatching.value !== null) return
  unmatching.value = line.id
  try {
    detail.value = await adminBankStatementUnmatch(line.id)
    ElMessage.success('已取消勾对')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '取消勾对失败')
  } finally {
    unmatching.value = null
  }
}

async function settle() {
  if (!props.statementId || settling.value) return
  settling.value = true
  try {
    detail.value = await adminBankStatementSettle(props.statementId)
    ElMessage.success('已定稿，勾对冻结')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '定稿失败')
  } finally {
    settling.value = false
  }
}

async function unsettle() {
  if (!props.statementId || settling.value) return
  settling.value = true
  try {
    detail.value = await adminBankStatementUnsettle(props.statementId)
    ElMessage.success('已取消定稿，可以继续勾对')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '取消定稿失败')
  } finally {
    settling.value = false
  }
}

async function exportCsv() {
  if (!props.statementId || exporting.value) return
  exporting.value = true
  try {
    const file = await exportBankStatementCsv(props.statementId)
    saveBlob(file.blob, file.fileName || `bank-statement-${props.statementId}.csv`)
    ElMessage.success('已导出批次明细')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  } finally {
    exporting.value = false
  }
}

function formatTime(value: string | null | undefined): string {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 19)
}
</script>

<style scoped>
.drawer-body {
  padding: 0 20px 8px;
}
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.head-main {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.batch-no {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.meta {
  margin-top: 6px;
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  font-size: 12px;
  color: #64748b;
}
.banner {
  margin: 10px 0;
  padding: 8px 12px;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.7;
}
.banner.ok {
  background: #f0fdf4;
  color: #15803d;
}
.banner.warn {
  background: #fffbeb;
  color: #b45309;
}
.banner.info {
  background: #f8fafc;
  color: #475569;
}
.reconcile {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 8px;
}
.reconcile-cell {
  padding: 8px 10px;
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.reconcile-label {
  font-size: 11px;
  color: #94a3b8;
}
.reconcile-value {
  font-size: 15px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.reconcile-note {
  font-size: 10.5px;
  color: #94a3b8;
  line-height: 1.5;
}
.block {
  margin-top: 14px;
}
.block-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}
.matched {
  font-size: 12px;
  color: #2563eb;
}
.dialog-note {
  font-size: 12px;
  line-height: 1.7;
  color: #64748b;
  margin-bottom: 8px;
}
.tone-plain {
  color: #0f172a;
}
.tone-in {
  color: #15803d;
}
.tone-out {
  color: #b91c1c;
}
.tone-zero {
  color: #15803d;
}
.tone-minus {
  color: #b91c1c;
}
.tone-none {
  color: #94a3b8;
}
.small {
  font-size: 11px;
}
.muted {
  color: #94a3b8;
}
.empty {
  padding: 40px 0;
  text-align: center;
}
.footnote {
  margin-top: 14px;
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
