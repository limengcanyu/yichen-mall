<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>操作留痕</h1>
        <p>
          管理端此前的写操作只有业务日志——「谁把成本价改了、谁把库存调了、谁同意了售后」查不到人。
          这一页把<strong>动钱、动物、动权限、动单据状态</strong>的 12 个动作统一留痕：
          成功也记、失败也记，明细里的密码类字段一律打码；只本店可见
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" :loading="exporting" @click="exportCsv">导出 CSV</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card stat-strip">
      <div class="stat">
        <span class="label">统计区间</span>
        <strong>近 {{ summary?.days ?? days }} 天</strong>
      </div>
      <div class="stat">
        <span class="label">留痕条数</span>
        <strong>{{ summary?.total ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">其中失败</span>
        <strong :class="{ danger: (summary?.failed ?? 0) > 0 }">{{ summary?.failed ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">操作人数</span>
        <strong>{{ summary?.operators ?? 0 }}</strong>
      </div>
      <div class="stat">
        <span class="label">今日新增</span>
        <strong>{{ summary?.todayTotal ?? 0 }}</strong>
      </div>
      <div class="stat hint">
        <span class="label">口径</span>
        <span class="text">
          摘要写「谁把什么从 A 改成 B」，明细带改前改后值；失败的操作同样留痕，错误原因在详情里
        </span>
      </div>
    </div>

    <div class="split">
      <div class="yc-card block">
        <div class="yc-card-head">
          <strong>按模块分布</strong>
          <span class="tip">点一行按该模块筛选</span>
        </div>
        <div v-if="byModule.length === 0" class="empty-line">本期还没有留痕</div>
        <div
          v-for="item in byModule"
          :key="item.module"
          class="dist"
          :class="{ active: filters.module === item.module }"
          @click="pickModule(item.module)"
        >
          <span class="dist-name">{{ item.moduleName }}</span>
          <span class="dist-bar">
            <i
              class="fill"
              :style="{ width: barWidth(item.count) + '%' }"
              :class="{ danger: item.failed > 0 }"
            />
          </span>
          <span class="dist-count">{{ item.count }} 条</span>
          <span v-if="item.failed > 0" class="dist-fail danger">失败 {{ item.failed }}</span>
        </div>
      </div>

      <div class="yc-card block">
        <div class="yc-card-head">
          <strong>操作人排行</strong>
          <span class="tip">前 5 位</span>
        </div>
        <div v-if="topOperators.length === 0" class="empty-line">暂无</div>
        <div v-for="(item, index) in topOperators" :key="item.operatorName" class="op-line">
          <span class="rank">{{ index + 1 }}</span>
          <span class="op-name">{{ item.operatorName }}</span>
          <span class="op-count">{{ item.count }} 条</span>
          <span v-if="item.failed > 0" class="op-fail danger">失败 {{ item.failed }}</span>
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
            <el-radio-button :value="90">近 90 天</el-radio-button>
          </el-radio-group>
          <el-select
            v-model="filters.module"
            placeholder="全部模块"
            clearable
            class="mini-select"
            @change="onModuleChange"
          >
            <el-option
              v-for="item in modules"
              :key="item.module"
              :label="item.moduleName"
              :value="item.module"
            />
          </el-select>
          <el-select
            v-model="filters.action"
            placeholder="全部动作"
            clearable
            filterable
            class="act-select"
            @change="reload"
          >
            <el-option
              v-for="item in actionOptions"
              :key="item.action"
              :label="actionLabel(item)"
              :value="item.action"
            />
          </el-select>
          <el-select
            v-model="filters.status"
            placeholder="全部结果"
            clearable
            class="mini-select"
            @change="reload"
          >
            <el-option label="成功" :value="1" />
            <el-option label="失败" :value="0" />
          </el-select>
          <el-input
            v-model="filters.keyword"
            placeholder="搜摘要或单号"
            clearable
            class="kw-input"
            :prefix-icon="Search"
            @keyup.enter="reload"
            @clear="reload"
          />
          <el-button type="primary" :icon="Search" @click="reload">查询</el-button>
        </div>
        <div class="head-right">
          <span class="tip">只本店可见；平台超管看到的是平台自营店的留痕</span>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="rows"
        class="log-table"
        empty-text="本期没有符合条件的留痕"
        @row-click="openDetail"
      >
        <el-table-column label="时间" width="118">
          <template #default="{ row }">
            <span class="t-line">{{ shortTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="模块" width="64">
          <template #default="{ row }">{{ row.moduleName }}</template>
        </el-table-column>
        <el-table-column label="动作" width="96">
          <template #default="{ row }">
            <span class="act">{{ row.actionName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作人" width="88">
          <template #default="{ row }">
            <div class="t-line">{{ row.operatorName }}</div>
            <div class="t-sub">{{ roleLabel(row.role) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="对象" width="126" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="mono">{{ targetText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="摘要" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="t-line">{{ summaryText(row) }}</div>
            <div v-if="row.errorMsg" class="t-sub danger">{{ row.errorMsg }}</div>
          </template>
        </el-table-column>
        <el-table-column label="结果" width="84">
          <template #default="{ row }">
            <el-tag size="small" :type="statusTagType(row.status)">
              {{ statusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="70" align="right">
          <template #default="{ row }">{{ costText(row.costMs) }}</template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="page.no"
          :page-size="page.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="loadLogs"
        />
      </div>
    </div>

    <el-drawer v-model="detailVisible" :size="720" title="留痕详情">
      <template v-if="current">
        <div class="detail-head">
          <el-tag size="small" :type="current.status === 0 ? 'danger' : 'success'">
            {{ statusText(current.status) }}
          </el-tag>
          <strong>{{ current.moduleName }} · {{ current.actionName }}</strong>
          <span class="mono">{{ current.action }}</span>
        </div>

        <div class="detail-block">
          <div class="kv">
            <span class="k">发生时间</span>
            <span class="v">{{ fullTime(current.createdAt) }}</span>
          </div>
          <div class="kv">
            <span class="k">操作人</span>
            <span class="v">
              {{ current.operatorName }}
              <el-tag size="small" effect="plain">{{ roleLabel(current.role) }}</el-tag>
              <span v-if="current.operatorId" class="muted">id {{ current.operatorId }}</span>
            </span>
          </div>
          <div class="kv">
            <span class="k">请求</span>
            <span class="v mono">
              {{ current.httpMethod || '—' }} {{ current.requestUri || '—' }}
            </span>
          </div>
          <div class="kv">
            <span class="k">耗时</span>
            <span class="v">{{ costText(current.costMs) }}</span>
          </div>
          <div class="kv">
            <span class="k">对象</span>
            <span class="v mono">
              {{ current.targetType || '—' }}
              <template v-if="current.targetNo"> · {{ current.targetNo }}</template>
              <template v-if="current.targetId"> · id {{ current.targetId }}</template>
            </span>
          </div>
        </div>

        <div class="detail-block">
          <div class="block-title">摘要</div>
          <div class="summary">{{ summaryText(current) }}</div>
        </div>

        <div v-if="lines.length > 0" class="detail-block">
          <div class="block-title">明细</div>
          <div v-for="line in lines" :key="line" class="detail-line mono">{{ line }}</div>
        </div>

        <div v-if="current.errorMsg" class="detail-block">
          <div class="block-title">失败原因</div>
          <div class="error-text">{{ current.errorMsg }}</div>
        </div>

        <div class="detail-foot">
          <span class="muted">留痕不可编辑、不可删除，用于事后追责与合规核对</span>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, Refresh, Search } from '@element-plus/icons-vue'
import {
  adminOperLogActions,
  adminOperLogs,
  adminOperLogSummary,
  exportOperLogsCsv,
  type OperLogAction,
  type OperLogRow,
  type OperLogSummary,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import {
  actionLabel,
  actionsOf,
  costText,
  detailLines,
  fullTime,
  modulesOf,
  queryOf,
  roleLabel,
  shortTime,
  statusTagType,
  statusText,
  summaryText,
  targetText,
} from '../utils/operLog'

const days = ref(7)
const loading = ref(false)
const exporting = ref(false)
const summary = ref<OperLogSummary | null>(null)
const actions = ref<OperLogAction[]>([])
const rows = ref<OperLogRow[]>([])
const total = ref(0)
const filters = ref<{
  module: string
  action: string
  status: number | null
  keyword: string
}>({ module: '', action: '', status: null, keyword: '' })
const page = ref({ no: 1, size: 20 })
const detailVisible = ref(false)
const current = ref<OperLogRow | null>(null)

const byModule = computed(() => summary.value?.byModule ?? [])
const topOperators = computed(() => summary.value?.topOperators ?? [])
const modules = computed(() => modulesOf(actions.value))
const actionOptions = computed(() => actionsOf(actions.value, filters.value.module))
const lines = computed(() => detailLines(current.value?.detail))

/** 模块条的宽度：按最大计数等比缩放，最小 6% 让个位数也看得见。 */
function barWidth(count: number): number {
  const max = Math.max(1, ...byModule.value.map(item => item.count))
  return Math.max(6, Math.round((count / max) * 100))
}

const query = computed(() => queryOf(filters.value, days.value, page.value.no, page.value.size))

async function load() {
  loading.value = true
  try {
    const [head, list] = await Promise.all([
      adminOperLogSummary(days.value),
      adminOperLogActions(days.value),
    ])
    summary.value = head
    actions.value = list || []
    await loadLogs()
  } finally {
    loading.value = false
  }
}

async function loadLogs() {
  const data = await adminOperLogs(query.value)
  rows.value = data.records || []
  total.value = data.total || 0
}

/** 切区间/筛选都回第一页，否则会停在第 5 页看到空表。 */
async function reload() {
  page.value.no = 1
  loading.value = true
  try {
    const [head, list] = await Promise.all([
      adminOperLogSummary(days.value),
      adminOperLogActions(days.value),
    ])
    summary.value = head
    actions.value = list || []
    await loadLogs()
  } finally {
    loading.value = false
  }
}

/** 换模块要把动作清掉：旧动作可能不属于新模块，留着会筛出 0 条。 */
async function onModuleChange() {
  filters.value.action = ''
  await reload()
}

async function pickModule(module: string) {
  filters.value.module = filters.value.module === module ? '' : module
  await onModuleChange()
}

function openDetail(row: OperLogRow) {
  current.value = row
  detailVisible.value = true
}

async function exportCsv() {
  exporting.value = true
  try {
    const file = await exportOperLogsCsv(query.value)
    saveBlob(file.blob, file.fileName || 'oper-logs.csv')
  } catch {
    ElMessage.error('导出失败，请缩小时间范围后重试')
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

.split {
  display: grid;
  grid-template-columns: 1.35fr 1fr;
  gap: 14px;
  margin-bottom: 14px;
}

.block {
  padding: 14px 18px 10px;
}

.block .yc-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.tip {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.empty-line {
  color: var(--yc-text-muted, #909399);
  font-size: 13px;
  padding: 6px 0 10px;
}

.dist {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 5px 6px;
  border-radius: 4px;
  cursor: pointer;
  font-size: 13px;
}

.dist:hover {
  background: var(--el-fill-color-light);
}

.dist.active {
  background: var(--el-color-primary-light-9);
}

.dist-name {
  width: 46px;
  color: var(--el-text-color-regular);
}

.dist-bar {
  flex: 1;
  height: 8px;
  background: var(--el-fill-color);
  border-radius: 4px;
  overflow: hidden;
}

.dist-bar .fill {
  display: block;
  height: 100%;
  background: var(--el-color-primary-light-3);
}

.dist-bar .fill.danger {
  background: var(--el-color-danger-light-3);
}

.dist-count {
  width: 56px;
  text-align: right;
}

.dist-fail {
  width: 62px;
  text-align: right;
  font-size: 12px;
}

.op-line {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 5px 6px;
  font-size: 13px;
}

.op-line .rank {
  width: 18px;
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.op-name {
  flex: 1;
}

.op-count {
  width: 56px;
  text-align: right;
}

.op-fail {
  width: 62px;
  text-align: right;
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

.mini-select {
  width: 112px;
}

.act-select {
  width: 208px;
}

.kw-input {
  width: 188px;
}

.log-table {
  width: 100%;
}

.log-table :deep(.el-table__row) {
  cursor: pointer;
}

.pager {
  display: flex;
  justify-content: flex-end;
  padding: 12px 4px 0;
}

.t-line {
  font-size: 13px;
  color: var(--el-text-color-regular);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.t-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.act {
  font-weight: 600;
}

.mono {
  font-family: var(--yc-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
}

.danger {
  color: var(--el-color-danger);
}

.muted {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.detail-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}

.detail-head strong {
  font-size: 15px;
}

.detail-block {
  border-top: 1px solid var(--el-border-color-lighter);
  padding: 12px 0;
}

.detail-block:first-of-type {
  border-top: none;
}

.kv {
  display: flex;
  gap: 12px;
  padding: 3px 0;
  font-size: 13px;
}

.kv .k {
  width: 68px;
  flex: none;
  color: var(--yc-text-muted, #909399);
}

.kv .v {
  flex: 1;
  word-break: break-all;
}

.block-title {
  font-size: 12px;
  color: var(--yc-text-muted, #909399);
  margin-bottom: 6px;
}

.summary {
  font-size: 14px;
  line-height: 1.6;
}

.detail-line {
  padding: 2px 0;
  color: var(--el-text-color-regular);
}

.error-text {
  color: var(--el-color-danger);
  font-size: 13px;
  line-height: 1.6;
  word-break: break-all;
}

.detail-foot {
  border-top: 1px solid var(--el-border-color-lighter);
  padding-top: 12px;
}
</style>
