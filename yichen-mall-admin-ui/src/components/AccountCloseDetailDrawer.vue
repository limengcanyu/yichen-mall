<template>
  <el-drawer
    :model-value="modelValue"
    :size="880"
    title="结账批次详情"
    @update:model-value="emit('update:modelValue', $event)"
    @open="load"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="detail">
        <div class="head">
          <div class="head-main">
            <span class="yc-mono close-no">{{ detail.close.closeNo }}</span>
            <el-tag size="small" effect="light" :type="closeStatusTagType(detail.close.status)">
              {{ detail.close.statusLabel }}
            </el-tag>
            <span class="muted">
              {{ detail.close.periodFrom }} → {{ detail.close.periodTo }} · {{ detail.close.scopeLabel }} ·
              {{ detail.close.accountCount }} 个账户
            </span>
          </div>
          <div class="head-actions">
            <el-button size="small" :icon="Download" :loading="exporting" @click="exportCsv">导出明细</el-button>
            <el-button
              size="small"
              type="warning"
              plain
              :icon="RefreshLeft"
              :disabled="detail.close.status !== CLOSE_STATUS_CLOSED"
              :loading="reopening"
              @click="reopen"
            >
              反结账
            </el-button>
          </div>
        </div>

        <div class="meta">
          <span>结账人 {{ detail.close.createdBy || '—' }}</span>
          <span>结账时间 {{ formatTime(detail.close.createdAt) }}</span>
          <span v-if="detail.close.remark">备注 {{ detail.close.remark }}</span>
        </div>

        <div v-if="detail.close.status === CLOSE_STATUS_REOPENED" class="banner info">
          已于 {{ formatTime(detail.close.reopenedAt) }} 由 {{ detail.close.reopenedBy || '—' }} 反结账：
          {{ detail.close.reopenReason || '—' }}。明细保留留痕，但这一期<strong>不再锁定、也不再作为日记账锚点</strong>。
        </div>
        <div v-else-if="varianceSum !== 0" class="banner warn">
          本批差异合计 {{ varianceText(varianceSum) }}：快照期末与实时期末不一致，
          通常是结账后发生了跨期退款。快照<strong>不回写</strong>，差异只在这里与日记账提示。
        </div>
        <div v-else class="banner ok">本批快照期末与实时期末一致，没有跨期差异。</div>

        <el-table :data="detail.items" row-key="accountId ?? -1" size="small" empty-text="这一批没有账户明细">
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="breakdown">
                <span>回款净额 <b class="tone-in">{{ formatMoney(row.receivedAmount) }}</b></span>
                <span>有效付款 <b class="tone-out">{{ formatMoney(row.paidAmount) }}</b></span>
                <span>有效费用 <b class="tone-out">{{ formatMoney(row.expenseAmount) }}</b></span>
                <span>有效转入 <b class="tone-in">{{ formatMoney(row.transferIn) }}</b></span>
                <span>有效转出 <b class="tone-out">{{ formatMoney(row.transferOut) }}</b></span>
                <span class="muted">区间 {{ row.dayCount }} 天</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="账户" min-width="180">
            <template #default="{ row }">
              <div class="account-cell">
                <span>{{ row.accountName || '（已删账户）' }}</span>
                <span v-if="row.accountCode" class="yc-mono code">{{ row.accountCode }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="期初" width="112" align="right">
            <template #default="{ row }">{{ formatMoney(row.openingBalance) }}</template>
          </el-table-column>
          <el-table-column label="流入" width="108" align="right">
            <template #default="{ row }">
              <span class="tone-in">{{ formatMoney(row.inflow) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="流出" width="108" align="right">
            <template #default="{ row }">
              <span class="tone-out">{{ formatMoney(row.outflow) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="快照期末" width="116" align="right">
            <template #default="{ row }"><b>{{ formatMoney(row.closingBalance) }}</b></template>
          </el-table-column>
          <el-table-column label="实时期末" width="116" align="right">
            <template #default="{ row }">{{ formatMoney(row.liveClosing) }}</template>
          </el-table-column>
          <el-table-column label="差异" width="104" align="right">
            <template #default="{ row }">
              <span :class="`tone-${varianceTone(row.variance)}`">{{ varianceText(row.variance) }}</span>
            </template>
          </el-table-column>
        </el-table>

        <div class="footnote">
          <p>
            <strong>五数取自日记账同一份算式</strong>：期初 / 流入 / 流出 / 期末与「资金账户 → 资金日记账」逐日累计一致，
            点开每行可看五来源分项（回款净额、付款、费用、转入、转出）。
          </p>
          <p>
            <strong>快照永不回写</strong>：账户改名不回刷本单的账户名；结账后才发生的跨期退款只让「实时期末」变小，
            差异列因此为正——这是「已认账」与「账又变了」的差额，不自动生成调整分录。
          </p>
          <p>
            <strong>反结账只剥最后一期</strong>：如果该账户还有更晚的已结账区间，必须先重开更晚那一期；
            反结账原因必填，明细不删除（留痕）。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty muted">结账批次不存在或已被删除</div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, RefreshLeft } from '@element-plus/icons-vue'
import { computed, ref } from 'vue'
import {
  adminAccountCloseDetail,
  adminAccountCloseReopen,
  exportAccountCloseCsv,
  type AccountCloseDetail,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import {
  CLOSE_STATUS_CLOSED,
  CLOSE_STATUS_REOPENED,
  closeStatusTagType,
  varianceText,
  varianceTone,
} from '../utils/accountClose'
import { formatMoney } from '../utils/purchaseAmount'

const props = defineProps<{ modelValue: boolean; closeId: number | null }>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  changed: []
}>()

const loading = ref(false)
const exporting = ref(false)
const reopening = ref(false)
const detail = ref<AccountCloseDetail | null>(null)

const varianceSum = computed(() => {
  let sum = 0
  for (const item of detail.value?.items ?? []) {
    sum += item.variance ?? 0
  }
  return Math.round(sum * 100) / 100
})

async function load() {
  if (!props.closeId) {
    detail.value = null
    return
  }
  loading.value = true
  try {
    detail.value = await adminAccountCloseDetail(props.closeId)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '结账批次加载失败')
    detail.value = null
  } finally {
    loading.value = false
  }
}

async function exportCsv() {
  if (!props.closeId || exporting.value) return
  exporting.value = true
  try {
    const file = await exportAccountCloseCsv(props.closeId)
    saveBlob(file.blob, file.fileName || `account-close-${props.closeId}.csv`)
    ElMessage.success('已导出批次明细')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  } finally {
    exporting.value = false
  }
}

async function reopen() {
  const row = detail.value?.close
  if (!row) return
  const reason = await askReason(row.closeNo)
  if (!reason) return
  reopening.value = true
  try {
    detail.value = await adminAccountCloseReopen(row.id, reason)
    ElMessage.success('已反结账，这一期不再锁定')
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '反结账失败')
  } finally {
    reopening.value = false
  }
}

async function askReason(closeNo: string): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(
      `反结账「${closeNo}」后，这一期不再锁定，区间内的付款 / 费用 / 转账可以重新登记，`
        + '日记账也不再以本批快照为锚点。明细会保留留痕。请填写原因。',
      '反结账',
      {
        confirmButtonText: '确认反结账',
        cancelButtonText: '取消',
        inputPlaceholder: '原因，最多 100 字',
        inputValidator: (value: string) => {
          const text = (value ?? '').trim()
          if (text === '') return '请填写反结账原因'
          return text.length > 100 ? '反结账原因最多 100 字' : true
        },
        type: 'warning',
      },
    )
    const text = (result.value ?? '').trim()
    return text === '' ? null : text
  } catch {
    return null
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
.close-no {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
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
.account-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
}
.code {
  font-size: 11px;
  color: #94a3b8;
}
.breakdown {
  display: flex;
  gap: 18px;
  flex-wrap: wrap;
  padding: 4px 12px 6px 48px;
  font-size: 12px;
  color: #64748b;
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
.tone-plus {
  color: #b45309;
}
.tone-minus {
  color: #b91c1c;
}
.tone-none {
  color: #94a3b8;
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
