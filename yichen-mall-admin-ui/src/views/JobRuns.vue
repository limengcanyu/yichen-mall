<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>定时任务</h1>
        <p>
          关单 / 自动确认收货 / 关超时售后 / 店铺到期停用 / 一致性巡检这五个任务，此前只在「有影响」时打一行日志——
          没人能回答<strong>跑没跑、失败没、影响几单</strong>，也没法手动补跑一次。
          这一页给出每个任务最近一次的快照与累计成功率，列出<strong>手动执行、失败、有影响</strong>的流水，
          并允许立即执行一次
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" :loading="exporting" @click="exportCsv">导出流水 CSV</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card stat-strip">
      <div class="stat">
        <span class="label">统计区间</span>
        <strong>近 {{ stats?.days ?? days }} 天</strong>
      </div>
      <div class="stat">
        <span class="label">有事流水</span>
        <strong>{{ stats?.runs ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">其中失败</span>
        <strong :class="{ danger: (stats?.failures ?? 0) > 0 }">{{ stats?.failures ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">累计影响单数</span>
        <strong>{{ stats?.affected ?? 0 }}</strong>
      </div>
      <div class="stat hint">
        <span class="label">口径</span>
        <span class="text">
          成功率只看累计执行次数（含空跑成功）；流水只记有事的那几次，不能用它算成功率
        </span>
      </div>
    </div>

    <div class="card-grid">
      <div
        v-for="card in cards"
        :key="card.taskCode"
        class="yc-card job-card"
        :class="{ 'is-failed': card.lastError, 'is-idle': !card.hasRun }"
      >
        <div class="job-head">
          <div class="job-title">
            <strong>{{ card.taskName }}</strong>
            <el-tag size="small" :type="card.scope === 2 ? 'warning' : 'info'" effect="plain">
              {{ scopeText(card.scope) }}
            </el-tag>
          </div>
          <div class="job-status">
            <el-tag v-if="!card.hasRun" size="small" type="info">未运行</el-tag>
            <el-tag v-else-if="unfinished(card)" size="small" type="warning">未完成</el-tag>
            <el-tag v-else-if="card.lastStatus === 3" size="small" type="danger">失败</el-tag>
            <el-tag v-else size="small" type="success">成功</el-tag>
          </div>
        </div>

        <div v-if="card.hasRun" class="job-meta">
          <div class="line">
            <span class="k">最近执行</span>
            <span class="v">{{ shortMoment(card.lastStartedAt) }}</span>
            <el-tag size="small" effect="plain">{{ triggerText(card.lastTriggerType) }}</el-tag>
          </div>
          <div class="line">
            <span class="k">耗时</span>
            <span class="v">{{ card.lastDurationMs ?? 0 }} ms</span>
            <span class="k">店铺</span>
            <span class="v">{{ card.lastTenantCount ?? 0 }}</span>
            <span class="k">影响</span>
            <span class="v">{{ card.lastAffectedCount ?? 0 }}</span>
          </div>
          <div class="line">
            <span class="k">累计</span>
            <span class="v">
              {{ card.totalRuns }} 次 / 失败 {{ card.failedRuns }}
              <template v-if="card.consecutiveFailures > 0">
                / 连续失败
                <strong class="danger">{{ card.consecutiveFailures }}</strong>
              </template>
            </span>
          </div>
        </div>
        <div v-else class="job-meta empty">
          <span>应用启动后第一次触发才会计数；也可以点下方「立即执行」补一次</span>
        </div>

        <div class="rate-row">
          <span class="k">成功率</span>
          <el-progress
            v-if="card.successRate !== null"
            class="rate-bar"
            :percentage="Math.min(card.successRate, 100)"
            :stroke-width="8"
            :status="card.successRate >= 99 ? 'success' : card.successRate >= 90 ? 'warning' : 'exception'"
            :show-text="false"
          />
          <span class="v">{{ rateText(card.successRate) }}</span>
        </div>

        <div class="job-detail" :class="{ danger: !!card.lastError }">
          {{ card.lastError ? '失败: ' + card.lastError : card.lastDetail || '暂无摘要' }}
        </div>

        <div class="job-foot">
          <el-button
            size="small"
            type="primary"
            :loading="running === card.taskCode"
            @click="runNow(card)"
          >
            立即执行
          </el-button>
          <span v-if="card.scope === 2" class="foot-tip">全局任务仅平台超管可手动执行</span>
        </div>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head filter-head">
        <div class="left-tools">
          <el-radio-group v-model="days" @change="reload">
            <el-radio-button :value="1">近 1 天</el-radio-button>
            <el-radio-button :value="7">近 7 天</el-radio-button>
            <el-radio-button :value="30">近 30 天</el-radio-button>
          </el-radio-group>
          <el-select
            v-model="filters.taskCode"
            placeholder="全部任务"
            clearable
            class="task-select"
            @change="reload"
          >
            <el-option
              v-for="card in cards"
              :key="card.taskCode"
              :label="card.taskName"
              :value="card.taskCode"
            />
          </el-select>
          <el-select
            v-model="filters.status"
            placeholder="全部结果"
            clearable
            class="mini-select"
            @change="reload"
          >
            <el-option label="成功" :value="2" />
            <el-option label="失败" :value="3" />
          </el-select>
          <el-select
            v-model="filters.triggerType"
            placeholder="全部触发"
            clearable
            class="mini-select"
            @change="reload"
          >
            <el-option label="定时" :value="1" />
            <el-option label="手动" :value="2" />
          </el-select>
        </div>
        <div class="head-right">
          <span class="tip">空跑成功的定时执行不入流水，避免每分钟四行噪音</span>
        </div>
      </div>

      <el-table v-loading="loading" :data="rows" class="run-table" empty-text="本期没有手动执行、失败或有影响的记录">
        <el-table-column label="开始时间 / 操作人" width="132">
          <template #default="{ row }">
            <div class="t-line">{{ shortMoment(row.startedAt) }}</div>
            <div class="t-sub">{{ row.operator }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="taskName" label="任务" width="112" />
        <el-table-column label="触发·结果 · 摘要" min-width="150">
          <template #default="{ row }">
            <span class="brief" :class="row.status === 3 ? 'danger' : row.triggerType === 2 ? 'manual' : 'ok'">
              {{ triggerText(row.triggerType) }}·{{ statusText(row.status) }}
            </span>
            <span :class="{ danger: !!row.error }">{{ messageText({ error: row.error, detail: row.detail }) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="62" align="right">
          <template #default="{ row }">{{ row.durationMs }} ms</template>
        </el-table-column>
        <el-table-column label="店铺" width="52" align="right">
          <template #default="{ row }">{{ row.tenantCount }}</template>
        </el-table-column>
        <el-table-column label="影响" width="52" align="right">
          <template #default="{ row }">
            <strong :class="{ danger: row.affectedCount > 0 }">{{ row.affectedCount }}</strong>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="page.no"
          :page-size="page.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="loadRuns"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Refresh } from '@element-plus/icons-vue'
import {
  adminJobRuns,
  adminJobRunsSummary,
  exportJobRunsCsv,
  runJobOnce,
  type JobRunCard,
  type JobRunQuery,
  type JobRunRow,
  type JobRunStats,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import {
  messageText,
  rateText,
  scopeText,
  shortMoment,
  statusText,
  triggerText,
  unfinished,
} from '../utils/jobRuns'

const days = ref(7)
const loading = ref(false)
const exporting = ref(false)
const running = ref('')
const cards = ref<JobRunCard[]>([])
const stats = ref<JobRunStats | null>(null)
const rows = ref<JobRunRow[]>([])
const total = ref(0)
const filters = ref<{ taskCode: string; status: number | null; triggerType: number | null }>({
  taskCode: '',
  status: null,
  triggerType: null,
})
const page = ref({ no: 1, size: 20 })

const query = computed<JobRunQuery>(() => ({
  taskCode: filters.value.taskCode || undefined,
  status: filters.value.status,
  triggerType: filters.value.triggerType,
  days: days.value,
  pageNo: page.value.no,
  pageSize: page.value.size,
}))

async function load() {
  loading.value = true
  try {
    const summary = await adminJobRunsSummary(days.value)
    cards.value = summary.cards || []
    stats.value = summary.stats || null
    await loadRuns()
  } finally {
    loading.value = false
  }
}

async function loadRuns() {
  const data = await adminJobRuns(query.value)
  rows.value = data.records || []
  total.value = data.total || 0
}

/** 切换区间/筛选后回到第一页再拉，否则会停在第 5 页看到空表。 */
async function reload() {
  page.value.no = 1
  loading.value = true
  try {
    const summary = await adminJobRunsSummary(days.value)
    cards.value = summary.cards || []
    stats.value = summary.stats || null
    await loadRuns()
  } finally {
    loading.value = false
  }
}

async function runNow(card: JobRunCard) {
  const scopeText = card.scope === 2 ? '该任务作用于全部店铺' : '只跑当前店铺，不会动别的店'
  try {
    await ElMessageBox.confirm(
      `将立即执行「${card.taskName}」一次（${scopeText}）。任务本身幂等，重复执行只会让影响数为 0。`,
      '手动执行确认',
      { type: 'warning', confirmButtonText: '执行', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  running.value = card.taskCode
  try {
    const result = await runJobOnce(card.taskCode)
    if (result.status === 3) {
      ElMessage.error(`执行失败：${result.error || '未知原因'}`)
    } else {
      ElMessage.success(`${card.taskName}：${result.detail || '已执行'}（${result.durationMs} ms）`)
    }
    await load()
  } finally {
    running.value = ''
  }
}

async function exportCsv() {
  exporting.value = true
  try {
    const file = await exportJobRunsCsv(query.value)
    saveBlob(file.blob, file.fileName || 'job-runs.csv')
  } finally {
    exporting.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.stat-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  align-items: center;
  padding: 14px 18px;
  margin-bottom: 14px;
}

.stat-strip .stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.stat-strip .stat.hint {
  flex: 1;
  min-width: 240px;
}

.stat-strip .label {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.stat-strip strong {
  font-size: 16px;
}

.stat-strip .hint .text {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
  line-height: 1.5;
}

.card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(300px, 1fr));
  gap: 14px;
  margin-bottom: 14px;
}

.job-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 18px;
  border-left: 3px solid var(--el-color-success);
}

.job-card.is-idle {
  border-left-color: var(--el-color-info);
}

.job-card.is-failed {
  border-left-color: var(--el-color-danger);
}

.job-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.job-title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.job-title strong {
  font-size: 15px;
}

.job-meta {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 13px;
}

.job-meta.empty {
  color: var(--yc-text-muted, #909399);
}

.job-meta .line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.job-meta .k,
.rate-row .k {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.rate-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.rate-bar {
  flex: 1;
}

.rate-row .v {
  font-size: 13px;
  min-width: 46px;
  text-align: right;
}

.job-detail {
  font-size: 12px;
  line-height: 1.5;
  color: var(--yc-text-muted, #606266);
  min-height: 32px;
}

.job-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
}

.foot-tip {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.left-tools {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.task-select {
  width: 150px;
}

.mini-select {
  width: 118px;
}

.filter-head .tip {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.run-table {
  width: 100%;
}

.pager {
  display: flex;
  justify-content: flex-end;
  padding: 12px 4px 0;
}

.danger {
  color: var(--el-color-danger);
}

.ok {
  color: var(--el-color-success);
}

.manual {
  color: var(--el-color-primary);
  font-weight: 600;
}

.brief {
  font-weight: 600;
  margin-right: 4px;
}

.t-line {
  font-size: 12px;
  color: var(--el-text-color-regular);
}

.t-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
