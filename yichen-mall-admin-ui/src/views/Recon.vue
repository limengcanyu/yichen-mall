<template>
  <div class="recon-page yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>支付对账</h1>
        <p>
          按渠道与账期把渠道账单与库内成功支付单逐笔比对，只标记差异、不动金额：看板告诉你卖了多少，对账告诉你钱到没到齐
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Plus" @click="openRun">执行对账</el-button>
        <el-button :icon="Upload" @click="openImport">导入对账单</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <!-- 汇总：只按当前页数据统计，口径写在卡片下面 -->
    <div class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">待处理批次</div>
        <div class="kpi-value" :class="{ warn: stats.pending > 0 }">{{ stats.pending }}</div>
        <div class="kpi-sub">当前页有差异待处理的批次</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">差异笔数</div>
        <div class="kpi-value" :class="{ warn: stats.diffTotal > 0 }">{{ stats.diffTotal }}</div>
        <div class="kpi-sub">当前页三类差异合计</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">差额合计</div>
        <div class="kpi-value">¥{{ formatAmount(stats.diffAmountTotal) }}</div>
        <div class="kpi-sub">当前页差额绝对值之和</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">最近对账</div>
        <div class="kpi-value small">{{ formatDateTime(stats.lastOperatedAt) }}</div>
        <div class="kpi-sub">当前页最近一次执行时间</div>
      </div>
    </div>

    <!-- 筛选 -->
    <div class="filter-bar yc-card">
      <div class="filter-field">
        <label>状态</label>
        <el-radio-group v-model="query.status" size="default">
          <el-radio-button :value="-1">全部</el-radio-button>
          <el-radio-button :value="0">待处理</el-radio-button>
          <el-radio-button :value="1">已平账</el-radio-button>
          <el-radio-button :value="2">已处理完</el-radio-button>
          <el-radio-button :value="9">已作废</el-radio-button>
        </el-radio-group>
      </div>
      <div class="filter-field narrow">
        <label>渠道</label>
        <el-select v-model="query.channel" placeholder="全部渠道" clearable>
          <el-option
            v-for="item in CHANNEL_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
      </div>
      <div class="filter-field wide">
        <label>账期</label>
        <el-date-picker
          v-model="query.range"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="起始日"
          end-placeholder="截止日"
          unlink-panels
        />
      </div>
      <div class="filter-actions">
        <el-button type="primary" :icon="Search" @click="doSearch">查询</el-button>
        <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
      </div>
      <div class="filter-total">共 <strong>{{ total }}</strong> 个对账批次</div>
    </div>

    <div class="yc-card table-card">
      <div class="yc-card-head">
        <h3>对账批次</h3>
        <span class="head-note">账期倒序 · 汇总为执行时的快照，处理差异不改金额</span>
      </div>
      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="records"
          row-key="id"
          empty-text="还没有对账批次，点右上角按渠道与账期执行一次"
        >
          <el-table-column label="单号 · 渠道" min-width="250">
            <template #default="{ row }">
              <button type="button" class="link" @click="openDetail(row as ReconBatchItem)">
                {{ row.reconNo }}
              </button>
              <small v-if="needsAttention(row)" class="attention-tag">有差异待处理</small>
              <div class="sub-line">
                <span class="yc-mono">{{ row.channel }}</span>
                <span class="muted">· {{ row.reconDate }} · {{ row.sourceLabel }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="库内" min-width="128" align="right">
            <template #default="{ row }">
              {{ row.localCount }} 笔<small class="amount-inline"
                >/ ¥{{ formatAmount(row.localAmount) }}</small
              >
            </template>
          </el-table-column>
          <el-table-column label="渠道" min-width="128" align="right">
            <template #default="{ row }">
              {{ row.channelCount }} 笔<small class="amount-inline"
                >/ ¥{{ formatAmount(row.channelAmount) }}</small
              >
            </template>
          </el-table-column>
          <el-table-column label="一致 / 差异" min-width="116" align="right">
            <template #default="{ row }">
              <span class="matched">{{ row.matchedCount }} 一致</span>
              <span class="diff" :class="{ warn: row.diffCount > 0 }">{{ row.diffCount }} 差异</span>
            </template>
          </el-table-column>
          <el-table-column label="差额" min-width="104" align="right">
            <template #default="{ row }">
              <span :class="{ warn: Number(row.diffAmount) !== 0 }">{{
                signedAmount(row.diffAmount)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="96">
            <template #default="{ row }">
              <span class="status-pill" :class="statusTone(row.status)">{{ row.statusLabel }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="208" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as ReconBatchItem)">详情</el-button>
              <el-button
                v-if="row.diffCount > 0"
                link
                type="warning"
                @click="openDetail(row as ReconBatchItem)"
                >差异</el-button
              >
              <el-button
                v-if="row.diffCount > 0"
                link
                type="success"
                @click="exportOne(row as ReconBatchItem)"
                >导出</el-button
              >
              <el-button
                v-if="canVoid(row.status)"
                link
                type="danger"
                @click="voidRow(row as ReconBatchItem)"
                >作废</el-button
              >
            </template>
          </el-table-column>
        </el-table>
        <div class="pager">
          <el-pagination
            v-model:current-page="query.pageNo"
            v-model:page-size="query.pageSize"
            background
            layout="total, sizes, prev, pager, next"
            :page-sizes="[10, 20, 50]"
            :total="total"
            @current-change="load"
            @size-change="onSizeChange"
          />
        </div>
      </div>
    </div>

    <!-- 执行对账：渠道 + 账期 + 可选注入（仅模拟渠道） -->
    <el-drawer
      v-model="runVisible"
      title="执行对账"
      size="min(580px, 94vw)"
      :close-on-click-modal="false"
    >
      <div class="form-block">
        <label class="form-label">支付渠道</label>
        <el-select v-model="runForm.channel" placeholder="选择渠道">
          <el-option
            v-for="item in CHANNEL_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
            :disabled="!item.ready"
          />
        </el-select>
        <p v-if="!channelReady" class="form-hint warn-hint">
          该渠道还没接对账单下载，执行会直接报业务错误；先用模拟渠道 mock 跑通流程
        </p>
      </div>

      <div class="form-block">
        <label class="form-label">账期日</label>
        <el-date-picker
          v-model="runForm.reconDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择账期日（含当天全天）"
        />
        <p class="form-hint">
          按支付成功时间落在账期日 00:00 — 次日 00:00 取库内支付单；同一渠道同一账期只能有一份非作废批次
        </p>
      </div>

      <div v-if="runForm.channel === 'mock'" class="form-block">
        <label class="form-label">注入差异（仅演示与回归用）</label>
        <el-checkbox-group v-model="runInject">
          <el-checkbox v-for="item in INJECT_ITEMS" :key="item.value" :value="item.value">
            {{ item.label }}
          </el-checkbox>
        </el-checkbox-group>
        <p class="form-hint">{{ injectHint }}</p>
      </div>

      <div class="form-block">
        <label class="form-label">备注（可选）</label>
        <el-input
          v-model="runForm.remark"
          type="textarea"
          :rows="2"
          maxlength="200"
          show-word-limit
          placeholder="例如：每日例行对账"
        />
      </div>

      <div v-if="runPreview" class="preview-box">
        <div class="preview-title">将要执行</div>
        <p>{{ runPreview }}</p>
      </div>

      <template #footer>
        <div class="drawer-footer">
          <el-button @click="runVisible = false">取消</el-button>
          <el-button
            type="primary"
            :loading="running"
            :disabled="!runForm.channel || !runForm.reconDate"
            @click="submitRun"
            >执行对账</el-button
          >
        </div>
      </template>
    </el-drawer>

    <!-- 导入渠道对账单 -->
    <el-drawer
      v-model="importVisible"
      title="导入对账单"
      size="min(580px, 94vw)"
      :close-on-click-modal="false"
    >
      <div class="form-block">
        <label class="form-label">支付渠道</label>
        <el-select v-model="importForm.channel" placeholder="选择渠道">
          <el-option
            v-for="item in CHANNEL_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
            :disabled="!item.ready"
          />
        </el-select>
      </div>

      <div class="form-block">
        <label class="form-label">账期日</label>
        <el-date-picker
          v-model="importForm.reconDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择账期日（含当天全天）"
        />
      </div>

      <div class="form-block">
        <label class="form-label">渠道对账单 CSV</label>
        <input
          ref="fileInput"
          class="file-input"
          type="file"
          accept=".csv,text/csv"
          @change="onFileChange"
        />
        <p v-if="importForm.file" class="file-note">
          已选 {{ importForm.file.name }} · {{ prettyBytes(importForm.file.size) }}
        </p>
        <p v-if="fileError" class="form-hint warn-hint">{{ fileError }}</p>
        <p class="form-hint">表头必须含 outTradeNo,channelTradeNo,amount,paidAt（顺序无关）；单文件 ≤2MB、≤5000 行</p>
      </div>

      <div class="sample-box">
        <div class="preview-title">对账单示例</div>
        <pre class="sample">outTradeNo,channelTradeNo,amount,paidAt
PAY20261224000001,MOCKPAY20261224000001,329.00,2026-12-24 10:12:33
PAY20261224000002,MOCKPAY20261224000002,199.00,2026-12-24 11:03:08</pre>
      </div>

      <div class="form-block">
        <label class="form-label">备注（可选）</label>
        <el-input
          v-model="importForm.remark"
          type="textarea"
          :rows="2"
          maxlength="200"
          show-word-limit
          placeholder="例如：渠道后台导出 12-24 对账单"
        />
      </div>

      <template #footer>
        <div class="drawer-footer">
          <el-button @click="importVisible = false">取消</el-button>
          <el-button
            type="primary"
            :loading="importing"
            :disabled="!importForm.channel || !importForm.reconDate || !importForm.file || !!fileError"
            @click="submitImport"
            >导入并对账</el-button
          >
        </div>
      </template>
    </el-drawer>

    <!-- 详情：结论句 + 汇总 + 分型 + 差异列表 -->
    <el-drawer
      v-model="detailVisible"
      :title="detail ? detail.batch.reconNo : '对账详情'"
      size="min(920px, 96vw)"
    >
      <div v-if="detail" class="detail-block">
        <div class="sentence" :class="{ warn: detail.pendingCount > 0 }">
          {{ batchSentence(detail.batch) }}
        </div>
        <p class="invariant-note">
          汇总口径：一致 + 差异 = 并集；并集 = 库内笔数 + 渠道笔数 − 两边都有的单号数（金额不符的单号也算「两边都有」）
        </p>

        <el-descriptions :column="2" border class="detail-desc">
          <el-descriptions-item label="渠道">
            <span class="yc-mono">{{ detail.batch.channel }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="账期">{{ detail.batch.reconDate }}</el-descriptions-item>
          <el-descriptions-item label="来源">{{ detail.batch.sourceLabel }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <span class="status-pill" :class="statusTone(detail.batch.status)">{{
              detail.batch.statusLabel
            }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="库内"
            >{{ detail.batch.localCount }} 笔 / ¥{{ formatAmount(detail.batch.localAmount) }}</el-descriptions-item
          >
          <el-descriptions-item label="渠道"
            >{{ detail.batch.channelCount }} 笔 / ¥{{
              formatAmount(detail.batch.channelAmount)
            }}</el-descriptions-item
          >
          <el-descriptions-item label="逐笔一致">{{ detail.batch.matchedCount }} 笔</el-descriptions-item>
          <el-descriptions-item label="差异">
            {{ detail.batch.diffCount }} 笔（待处理 {{ detail.pendingCount }}）
          </el-descriptions-item>
          <el-descriptions-item label="差额合计">
            <span :class="{ warn: Number(detail.batch.diffAmount) !== 0 }">{{
              signedAmount(detail.batch.diffAmount)
            }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="执行人">{{ detail.batch.operatedBy || '—' }}</el-descriptions-item>
          <el-descriptions-item label="执行时间">{{
            formatDateTime(detail.batch.operatedAt)
          }}</el-descriptions-item>
          <el-descriptions-item label="作废">
            {{ detail.batch.voidedBy ? `${detail.batch.voidedBy} · ${formatDateTime(detail.batch.voidedAt)}` : '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="备注" :span="2">{{
            detail.batch.remark || '—'
          }}</el-descriptions-item>
        </el-descriptions>

        <div v-if="detail.totalCount > 0" class="type-chips">
          <button
            type="button"
            class="type-chip"
            :class="{ active: diffFilter.diffType === undefined }"
            @click="pickType(undefined)"
          >
            全部 {{ detail.totalCount }}
          </button>
          <button
            v-for="item in detail.byType"
            :key="item.diffType"
            type="button"
            class="type-chip"
            :class="[typeTone(item.diffType), { active: diffFilter.diffType === item.diffType }]"
            @click="pickType(item.diffType)"
          >
            {{ typeChipText(item) }}
          </button>
        </div>

        <div class="diff-head">
          <h4>差异明细</h4>
          <el-radio-group v-model="diffFilter.status" size="small" @change="reloadDiffs">
            <el-radio-button :value="-1">全部</el-radio-button>
            <el-radio-button :value="0">待处理</el-radio-button>
            <el-radio-button :value="1">已处理</el-radio-button>
            <el-radio-button :value="2">已忽略</el-radio-button>
          </el-radio-group>
        </div>

        <el-table
          v-loading="diffsLoading"
          :data="diffs"
          row-key="id"
          empty-text="没有符合条件的差异"
          class="diff-table"
        >
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="diff-hint">{{ diffHint(row as ReconDiffItem) }}</div>
              <div v-if="row.remark" class="diff-remark">处理备注：{{ row.remark }}</div>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="98">
            <template #default="{ row }">
              <span class="type-pill" :class="typeTone(row.diffType)">{{ row.diffTypeLabel }}</span>
            </template>
          </el-table-column>
          <el-table-column label="单号" min-width="180">
            <template #default="{ row }">
              <div class="yc-mono small-mono">{{ row.payNo || '（库内无）' }}</div>
              <div class="sub-line">
                <span>单 {{ row.orderNo || '—' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="渠道流水号" min-width="160">
            <template #default="{ row }">
              <span class="yc-mono small-mono">{{ row.channelTradeNo || '（渠道无）' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="库内 / 渠道" min-width="130" align="right">
            <template #default="{ row }">
              <div>¥{{ formatAmount(row.localAmount) }}</div>
              <div class="muted">¥{{ formatAmount(row.channelAmount) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="差额" width="88" align="right">
            <template #default="{ row }">
              <span :class="{ warn: Number(row.diffAmount) !== 0 }">{{
                signedAmount(row.diffAmount)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="处理" width="132" fixed="right">
            <template #default="{ row }">
              <span
                v-if="row.status !== 0"
                class="status-pill"
                :class="diffStatusTone(row.status)"
                >{{ row.statusLabel }}</span
              >
              <template v-else>
                <el-button link type="success" @click="handleDiff(row as ReconDiffItem, 1)"
                  >已处理</el-button
                >
                <el-button link type="info" @click="handleDiff(row as ReconDiffItem, 2)"
                  >忽略</el-button
                >
              </template>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="diffTotal > 0" class="pager">
          <el-pagination
            v-model:current-page="diffFilter.pageNo"
            v-model:page-size="diffFilter.pageSize"
            background
            layout="total, prev, pager, next"
            :total="diffTotal"
            @current-change="loadDiffs"
          />
        </div>
      </div>

      <template #footer>
        <div class="drawer-footer">
          <el-button @click="detailVisible = false">关闭</el-button>
          <el-button
            v-if="detail && detail.batch.diffCount > 0"
            type="success"
            :icon="Download"
            :loading="exporting"
            @click="exportOne(detail.batch)"
            >导出差异</el-button
          >
          <el-button
            v-if="detail && canVoid(detail.batch.status)"
            type="danger"
            plain
            @click="voidRow(detail.batch)"
            >作废批次</el-button
          >
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Plus, Refresh, RefreshLeft, Search, Upload } from '@element-plus/icons-vue'
import {
  adminReconBatch,
  adminReconBatches,
  adminReconDiffs,
  adminReconHandle,
  adminReconImport,
  adminReconRun,
  adminReconVoid,
  exportReconDiffsCsv,
  type ReconBatchItem,
  type ReconBatchQuery,
  type ReconDiffItem,
  type ReconDiffQuery,
} from '../api'
import { CHANNEL_OPTIONS, INJECT_ITEMS } from '../utils/recon'
import {
  batchSentence,
  canVoid,
  diffHint,
  diffStatusTone,
  injectText,
  listStats,
  needsAttention,
  parseInject,
  signedAmount,
  statusTone,
  typeChipText,
  typeTone,
} from '../utils/recon'
import { formatAmount } from '../utils/money'
import { formatDateTime } from '../utils/settlement'
import { checkCsvFile, prettyBytes, saveBlob } from '../utils/csvExport'

type Range = [string, string] | null

const records = ref<ReconBatchItem[]>([])
const total = ref(0)
const loading = ref(false)

const query = reactive({
  status: -1,
  channel: '' as string,
  range: null as Range,
  pageNo: 1,
  pageSize: 20,
})

const stats = computed(() => listStats(records.value))

/** 本地日期（yyyy-MM-dd）：与后端 LocalDate 同一天口径，不用 UTC 以免跨时区偏一天。 */
function localDate(offsetDays = 0): string {
  const d = new Date()
  d.setDate(d.getDate() + offsetDays)
  const pad = (n: number) => (n < 10 ? `0${n}` : String(n))
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

async function load() {
  loading.value = true
  try {
    const params: ReconBatchQuery = { pageNo: query.pageNo, pageSize: query.pageSize }
    if (query.status >= 0) {
      params.status = query.status
    }
    if (query.channel) {
      params.channel = query.channel
    }
    const range = query.range
    if (range && range[0] && range[1]) {
      params.from = range[0]
      params.to = range[1]
    }
    const data = await adminReconBatches(params)
    records.value = data.records || []
    total.value = Number(data.total || 0)
  } finally {
    loading.value = false
  }
}

function doSearch() {
  query.pageNo = 1
  load()
}

function resetQuery() {
  query.status = -1
  query.channel = ''
  query.range = null
  query.pageNo = 1
  load()
}

function onSizeChange() {
  query.pageNo = 1
  load()
}

// ---------- 执行对账 ----------

const runVisible = ref(false)
const running = ref(false)
const runInject = ref<string[]>([])
const runForm = reactive({ channel: 'mock', reconDate: localDate(-1), remark: '' })

const channelReady = computed(
  () => CHANNEL_OPTIONS.find(item => item.value === runForm.channel)?.ready === true,
)

const injectHint = computed(() => {
  if (!runInject.value.length) {
    return '不勾选即「只比不造差异」：渠道账单严格等于库内，多用于验证正常链路'
  }
  const hints = INJECT_ITEMS.filter(item => runInject.value.includes(item.value)).map(i => i.hint)
  return `${injectText(runInject.value)}：${hints.join('；')}`
})

const runPreview = computed(() => {
  if (!runForm.channel || !runForm.reconDate) {
    return ''
  }
  const inject = runInject.value.length ? `，注入 ${parseInject(runInject.value.join(',')).length} 类差异` : ''
  return `将以 ${runForm.channel} 渠道账单与库内 ${runForm.reconDate} 当天成功支付单逐笔比对${inject}；执行后金额与差异固化，只能处理和作废`
})

function openRun() {
  runForm.channel = 'mock'
  runForm.reconDate = localDate(-1)
  runForm.remark = ''
  runInject.value = []
  runVisible.value = true
}

async function submitRun() {
  if (!runForm.channel || !runForm.reconDate) {
    return
  }
  running.value = true
  try {
    const detail = await adminReconRun({
      channel: runForm.channel,
      reconDate: runForm.reconDate,
      inject: runInject.value.length ? runInject.value.join(',') : undefined,
      remark: runForm.remark.trim() || undefined,
    })
    ElMessage.success(
      detail.batch.diffCount > 0
        ? `已生成 ${detail.batch.reconNo}：${detail.batch.diffCount} 笔差异待处理`
        : `已生成 ${detail.batch.reconNo}：${detail.batch.matchedCount} 笔逐笔一致`,
    )
    runVisible.value = false
    query.pageNo = 1
    await load()
    openDetailByDetail(detail)
  } finally {
    running.value = false
  }
}

// ---------- 导入对账单 ----------

const importVisible = ref(false)
const importing = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)
const importForm = reactive<{ channel: string; reconDate: string; remark: string; file: File | null }>({
  channel: 'mock',
  reconDate: localDate(-1),
  remark: '',
  file: null,
})

const fileError = computed(() => {
  const file = importForm.file
  if (!file) {
    return ''
  }
  const error = checkCsvFile({ name: file.name, size: file.size })
  if (error) {
    return error
  }
  return /\.csv$/i.test(file.name) ? '' : '只支持 .csv 文件'
})

function openImport() {
  importForm.channel = 'mock'
  importForm.reconDate = localDate(-1)
  importForm.remark = ''
  importForm.file = null
  if (fileInput.value) {
    fileInput.value.value = ''
  }
  importVisible.value = true
}

function onFileChange(event: Event) {
  const target = event.target as HTMLInputElement
  importForm.file = target.files && target.files.length ? target.files[0] : null
}

async function submitImport() {
  if (!importForm.channel || !importForm.reconDate || !importForm.file || fileError.value) {
    return
  }
  importing.value = true
  try {
    const detail = await adminReconImport({
      channel: importForm.channel,
      reconDate: importForm.reconDate,
      remark: importForm.remark.trim() || undefined,
      file: importForm.file,
    })
    ElMessage.success(
      detail.batch.diffCount > 0
        ? `已导入并对账 ${detail.batch.reconNo}：${detail.batch.diffCount} 笔差异`
        : `已导入并对账 ${detail.batch.reconNo}：${detail.batch.matchedCount} 笔逐笔一致`,
    )
    importVisible.value = false
    query.pageNo = 1
    await load()
    openDetailByDetail(detail)
  } finally {
    importing.value = false
  }
}

// ---------- 详情与差异 ----------

const detailVisible = ref(false)
const detail = ref<Awaited<ReturnType<typeof adminReconBatch>> | null>(null)
const diffs = ref<ReconDiffItem[]>([])
const diffTotal = ref(0)
const diffsLoading = ref(false)
const diffFilter = reactive({ diffType: undefined as number | undefined, status: -1, pageNo: 1, pageSize: 10 })

function openDetailByDetail(view: NonNullable<typeof detail.value>) {
  detail.value = view
  diffFilter.diffType = undefined
  diffFilter.status = -1
  diffFilter.pageNo = 1
  detailVisible.value = true
  loadDiffs()
}

async function openDetail(row: ReconBatchItem) {
  const view = await adminReconBatch(row.id)
  openDetailByDetail(view)
}

async function reloadDetail(id: number) {
  detail.value = await adminReconBatch(id)
  await loadDiffs()
}

async function loadDiffs() {
  if (!detail.value) {
    return
  }
  diffsLoading.value = true
  try {
    const params: ReconDiffQuery = { pageNo: diffFilter.pageNo, pageSize: diffFilter.pageSize }
    if (diffFilter.diffType !== undefined) {
      params.diffType = diffFilter.diffType
    }
    if (diffFilter.status >= 0) {
      params.status = diffFilter.status
    }
    const data = await adminReconDiffs(detail.value.batch.id, params)
    diffs.value = data.records || []
    diffTotal.value = Number(data.total || 0)
  } finally {
    diffsLoading.value = false
  }
}

function pickType(diffType: number | undefined) {
  diffFilter.diffType = diffType
  diffFilter.pageNo = 1
  loadDiffs()
}

function reloadDiffs() {
  diffFilter.pageNo = 1
  loadDiffs()
}

/** 差异处理备注：取消返回 null，留空返回空串（后端把空串当没填）。 */
async function askDiffRemark(action: 1 | 2): Promise<string | null> {
  const title = action === 1 ? '标记已处理' : '忽略该差异'
  const prompt =
    action === 1
      ? '写一句怎么处理的（例如：渠道补单，线下已入账），最长 200 字：'
      : '写一句为什么忽略（例如：金额差 0.01 已与渠道确认为四舍五入），最长 200 字：'
  try {
    const { value } = await ElMessageBox.prompt(prompt, title, {
      type: action === 1 ? 'success' : 'info',
      confirmButtonText: title,
      cancelButtonText: '取消',
      inputPlaceholder: '可留空',
      inputValidator: (v: string) => (v || '').length <= 200 || '备注最多 200 字',
    })
    return (value || '').trim()
  } catch {
    return null
  }
}

/** 作废原因：取消返回 null，留空返回空串（后端把空串当没填）。 */
async function askVoidRemark(row: ReconBatchItem): Promise<string | null> {
  try {
    const { value } = await ElMessageBox.prompt(
      `作废后 ${row.reconNo} 不再计入对账，同渠道同账期可以重新对账。写个原因方便以后追溯：`,
      '作废对账批次',
      {
        type: 'warning',
        confirmButtonText: '作废',
        cancelButtonText: '取消',
        inputPlaceholder: '例如：渠道账单拉错了账期（可留空）',
        inputValidator: (v: string) => (v || '').length <= 200 || '备注最多 200 字',
      },
    )
    return (value || '').trim()
  } catch {
    return null
  }
}

async function handleDiff(row: ReconDiffItem, action: 1 | 2) {
  const remark = await askDiffRemark(action)
  if (remark === null) {
    return
  }
  const updated = await adminReconHandle(row.id, {
    action,
    remark: remark || undefined,
  })
  ElMessage.success(`差异 #${updated.id} 已${updated.statusLabel}`)
  if (detail.value) {
    await reloadDetail(detail.value.batch.id)
  }
  await load()
}

async function voidRow(row: ReconBatchItem) {
  const remark = await askVoidRemark(row)
  if (remark === null) {
    return
  }
  const updated = await adminReconVoid(row.id, remark || undefined)
  ElMessage.success(`${updated.reconNo} 已作废`)
  if (detail.value && detail.value.batch.id === updated.id) {
    detail.value = await adminReconBatch(updated.id)
  }
  await load()
}

// ---------- 导出 ----------

const exporting = ref(false)

async function exportOne(batch: ReconBatchItem) {
  exporting.value = true
  try {
    const result = await exportReconDiffsCsv(batch.id)
    const name = result.fileName || `recon-diffs-${batch.reconNo}.csv`
    saveBlob(result.blob, name)
    ElMessage.success(`已导出 ${name}`)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  } finally {
    exporting.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 18px;
}
.kpi-card {
  padding: 18px 20px;
  border-radius: 14px;
  background: #fff;
  border: 1px solid rgba(17, 24, 39, 0.06);
  box-shadow: 0 10px 30px -24px rgba(17, 24, 39, 0.4);
}
.kpi-label {
  font-size: 12px;
  color: var(--yc-muted);
  font-weight: 600;
}
.kpi-value {
  margin-top: 8px;
  font-size: 26px;
  font-weight: 700;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.kpi-value.small {
  font-size: 16px;
  font-weight: 600;
}
.kpi-value.warn {
  color: #d97706;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 11px;
  color: #9ca3af;
}

.filter-bar {
  display: flex;
  align-items: flex-end;
  gap: 18px;
  padding: 18px 20px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}
.filter-field {
  min-width: 300px;
}
.filter-field.narrow {
  min-width: 150px;
}
.filter-field.wide {
  min-width: 300px;
}
.filter-field label {
  display: block;
  margin-bottom: 7px;
  font-size: 11px;
  font-weight: 600;
  color: var(--yc-muted);
}
.filter-field :deep(.el-date-editor),
.filter-field :deep(.el-select) {
  width: 100%;
}
.filter-actions {
  display: flex;
  gap: 8px;
}
.filter-total {
  margin-left: auto;
  font-size: 12px;
  color: #9ca3af;
}
.filter-total strong {
  color: #4f46e5;
  font-size: 15px;
}

.table-card .table-body {
  padding: 4px 20px 20px !important;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
}
.link {
  padding: 0;
  border: 0;
  background: none;
  color: #4f46e5;
  font-family: var(--yc-mono-font, ui-monospace, monospace);
  font-size: 12px;
  cursor: pointer;
}
.link:hover {
  text-decoration: underline;
}
.sub-line {
  margin-top: 2px;
  font-size: 11px;
  color: #6b7280;
  display: flex;
  gap: 4px;
  align-items: center;
}
.attention-tag {
  display: inline-block;
  margin-left: 8px;
  padding: 2px 6px;
  border-radius: 5px;
  background: #fffbeb;
  color: #b45309;
  font-size: 10px;
  font-weight: 600;
}
.amount-inline {
  margin-left: 2px;
  font-size: 11px;
  color: #9ca3af;
}
.matched {
  font-size: 12px;
  color: #6b7280;
}
.diff {
  margin-left: 6px;
  font-size: 12px;
  color: #9ca3af;
}
.diff.warn {
  color: #b91c1c;
  font-weight: 600;
}
.warn {
  color: #b91c1c;
}
.muted {
  color: #9ca3af;
}
.status-pill {
  display: inline-flex;
  align-items: center;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.status-pill.warn {
  background: #fffbeb;
  color: #b45309;
}
.status-pill.ok {
  background: #ecfdf5;
  color: #047857;
}
.status-pill.danger {
  background: #fef2f2;
  color: #b91c1c;
}
.status-pill.muted {
  background: #f3f4f6;
  color: #6b7280;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 18px;
}

.form-block {
  margin-bottom: 20px;
}
.form-label {
  display: block;
  margin-bottom: 8px;
  font-size: 12px;
  font-weight: 600;
  color: var(--yc-muted);
}
.form-block :deep(.el-select),
.form-block :deep(.el-date-editor) {
  width: 100%;
}
.form-hint {
  margin: 8px 0 0;
  font-size: 11px;
  color: #9ca3af;
  line-height: 1.7;
}
.warn-hint {
  color: #b45309;
}
.file-input {
  display: block;
  width: 100%;
  padding: 10px 12px;
  border: 1px dashed rgba(79, 70, 229, 0.35);
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
  color: #374151;
  cursor: pointer;
}
.file-note {
  margin: 8px 0 0;
  font-size: 12px;
  color: #047857;
}
.sample-box {
  margin-bottom: 20px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px dashed rgba(79, 70, 229, 0.28);
}
.sample {
  margin: 6px 0 0;
  font-size: 11px;
  line-height: 1.7;
  color: #374151;
  font-family: var(--yc-mono-font, ui-monospace, monospace);
  overflow-x: auto;
}
.preview-box {
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  border: 1px dashed rgba(79, 70, 229, 0.28);
}
.preview-title {
  font-size: 11px;
  font-weight: 600;
  color: #4f46e5;
  margin-bottom: 6px;
}
.preview-box p {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  color: #374151;
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.detail-block .sentence {
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
  font-size: 13px;
  line-height: 1.8;
  color: #111827;
}
.detail-block .sentence.warn {
  background: #fffbeb;
  color: #92400e;
}
.invariant-note {
  margin: 10px 0 0;
  font-size: 11px;
  color: #9ca3af;
  line-height: 1.7;
}
.detail-desc {
  margin-top: 14px;
}
.type-chips {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 16px;
}
.type-chip {
  padding: 6px 12px;
  border-radius: 999px;
  border: 1px solid rgba(17, 24, 39, 0.1);
  background: #fff;
  font-size: 12px;
  color: #4b5563;
  cursor: pointer;
}
.type-chip.warn {
  border-color: rgba(217, 119, 6, 0.35);
  color: #b45309;
}
.type-chip.danger {
  border-color: rgba(185, 28, 28, 0.3);
  color: #b91c1c;
}
.type-chip.active {
  background: #eef2ff;
  border-color: #4f46e5;
  color: #4338ca;
  font-weight: 600;
}
.diff-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 18px 0 10px;
}
.diff-head h4 {
  margin: 0;
  font-size: 13px;
  color: #111827;
}
.diff-table :deep(.el-table__expanded-cell) {
  background: #f8fafc;
}
.diff-hint {
  padding: 4px 8px 4px 44px;
  font-size: 12px;
  line-height: 1.7;
  color: #4b5563;
}
.diff-remark {
  padding: 0 8px 6px 44px;
  font-size: 12px;
  color: #047857;
}
.type-pill {
  display: inline-flex;
  padding: 3px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.type-pill.warn {
  background: #fffbeb;
  color: #b45309;
}
.type-pill.danger {
  background: #fef2f2;
  color: #b91c1c;
}
.type-pill.muted {
  background: #f3f4f6;
  color: #6b7280;
}
.small-mono {
  font-size: 11px;
}

@media (max-width: 1200px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .filter-field,
  .filter-field.wide {
    min-width: 220px;
  }
  .filter-total {
    margin-left: 0;
  }
}
</style>
