<template>
  <div class="settlement-page yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>店铺结算</h1>
        <p>按区间把已付款订单与已完成退款聚成一张快照，确认后金额不再变：看板告诉你卖了多少，结算单告诉你该结多少</p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">生成结算单</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <!-- 汇总：只按当前页数据统计，口径写在卡片下面 -->
    <div class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">待确认</div>
        <div class="kpi-value warn">{{ stats.pending }}</div>
        <div class="kpi-sub">张等待确认的结算单</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">应结合计</div>
        <div class="kpi-value">¥{{ formatAmount(stats.activeSettle) }}</div>
        <div class="kpi-sub">当前页非作废单合计</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">区间未走完</div>
        <div class="kpi-value" :class="{ warn: stats.partial > 0 }">{{ stats.partial }}</div>
        <div class="kpi-sub">含今天或未来，金额只是快照</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">最近处理</div>
        <div class="kpi-value small">{{ formatDateTime(stats.lastActionAt) }}</div>
        <div class="kpi-sub">当前页最近一次确认/作废</div>
      </div>
    </div>

    <!-- 筛选 -->
    <div class="filter-bar yc-card">
      <div class="filter-field">
        <label>状态</label>
        <el-radio-group v-model="query.status" size="default">
          <el-radio-button :value="-1">全部</el-radio-button>
          <el-radio-button :value="0">待确认</el-radio-button>
          <el-radio-button :value="1">已确认</el-radio-button>
          <el-radio-button :value="2">已作废</el-radio-button>
        </el-radio-group>
      </div>
      <div class="filter-field wide">
        <label>开始日期</label>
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
      <div class="filter-total">共 <strong>{{ total }}</strong> 张结算单</div>
    </div>

    <div class="yc-card table-card">
      <div class="yc-card-head">
        <h3>结算单</h3>
        <span class="head-note">区间倒序 · 金额为生成时的快照，确认后不可改数</span>
      </div>
      <div class="table-body">
        <el-table v-loading="loading" :data="records" row-key="id" empty-text="还没有结算单，点右上角按区间生成一张">
          <el-table-column label="单号 · 区间" min-width="250">
            <template #default="{ row }">
              <button type="button" class="link" @click="openDetail(row as SettlementRow)">
                {{ row.settleNo }}
              </button>
              <small v-if="row.partial" class="partial-tag">未走完</small>
              <div class="sub-line">
                <span class="yc-mono">{{ periodText(row.periodStart, row.periodEnd) }}</span>
                <span class="muted">· {{ row.orderCount }} 单已付款</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="GMV" min-width="116" align="right">
            <template #default="{ row }">¥{{ formatAmount(row.gmv) }}</template>
          </el-table-column>
          <el-table-column label="退款" min-width="140" align="right">
            <template #default="{ row }">
              <span :class="{ muted: !row.refundCount }">
                {{ row.refundCount }} 单 / ¥{{ formatAmount(row.refundAmount) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="净 GMV" min-width="116" align="right">
            <template #default="{ row }"
              ><span class="strong">¥{{ formatAmount(row.netGmv) }}</span></template
            >
          </el-table-column>
          <el-table-column label="佣金" min-width="104" align="right">
            <template #default="{ row }"
              >¥{{ formatAmount(row.commissionAmount) }}<small class="rate"
                >{{ ratePercent(row.commissionRate) }}%</small
              ></template
            >
          </el-table-column>
          <el-table-column label="应结" min-width="122" align="right">
            <template #default="{ row }"
              ><span class="settle-amount">¥{{ formatAmount(row.settleAmount) }}</span></template
            >
          </el-table-column>
          <el-table-column label="状态" width="94">
            <template #default="{ row }">
              <span class="status-pill" :class="statusTone(row.status)">{{
                statusLabel(row.status)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="168" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as SettlementRow)"
                >详情</el-button
              >
              <el-button
                v-if="canTransit(row.status)"
                link
                type="success"
                @click="confirmRow(row as SettlementRow)"
                >确认</el-button
              >
              <el-button
                v-if="canTransit(row.status)"
                link
                type="danger"
                @click="voidRow(row as SettlementRow)"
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

    <!-- 生成：选区间 + 备注，先看结论句再落库 -->
    <el-drawer
      v-model="createVisible"
      title="生成结算单"
      size="min(560px, 94vw)"
      :close-on-click-modal="false"
    >
      <div class="form-block">
        <label class="form-label">完整月份</label>
        <div class="month-chips">
          <button
            v-for="month in months"
            :key="month"
            type="button"
            class="month-chip"
            :class="{ active: quickMonth === month }"
            @click="pickMonth(month)"
          >
            {{ month }}
          </button>
          <span class="chip-hint">点一下填入整月区间（不含当月）</span>
        </div>
      </div>

      <div class="form-block">
        <label class="form-label">结算区间</label>
        <el-date-picker
          v-model="createRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="开始日期（含）"
          end-placeholder="结束日期（含，提交时自动次日）"
          unlink-panels
          @change="quickMonth = ''"
        />
        <p class="form-hint">
          区间按「开始日 00:00 起、结束日次日 00:00 止」聚合；最长 366 天，结束日不能晚于明天
        </p>
      </div>

      <div class="form-block">
        <label class="form-label">备注（可选）</label>
        <el-input
          v-model="createRemark"
          type="textarea"
          :rows="2"
          maxlength="200"
          show-word-limit
          placeholder="例如：2026 年 11 月结算"
        />
      </div>

      <div v-if="preview" class="preview-box">
        <div class="preview-title">将要生成</div>
        <p>{{ preview }}</p>
      </div>

      <template #footer>
        <div class="drawer-footer">
          <el-button @click="createVisible = false">取消</el-button>
          <el-button type="primary" :loading="creating" :disabled="!canCreate" @click="submitCreate"
            >生成结算单</el-button
          >
        </div>
      </template>
    </el-drawer>

    <!-- 详情：一句话结论 + 明细 + 处理动作 -->
    <el-drawer
      v-model="detailVisible"
      :title="detail ? detail.settleNo : '结算单详情'"
      size="min(620px, 94vw)"
    >
      <div v-if="detail" class="detail-block">
        <div class="sentence" :class="{ warn: detail.partial }">{{ sentence }}</div>
        <p v-if="partialHint(detail)" class="partial-hint">{{ partialHint(detail) }}</p>

        <el-descriptions :column="2" border class="detail-desc">
          <el-descriptions-item label="区间">{{
            periodText(detail.periodStart, detail.periodEnd)
          }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <span class="status-pill" :class="statusTone(detail.status)">{{
              statusLabel(detail.status)
            }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="已付款订单">{{ detail.orderCount }} 单</el-descriptions-item>
          <el-descriptions-item label="GMV">¥{{ formatAmount(detail.gmv) }}</el-descriptions-item>
          <el-descriptions-item label="退款"
            >{{ detail.refundCount }} 单 / ¥{{ formatAmount(detail.refundAmount) }}</el-descriptions-item
          >
          <el-descriptions-item label="净 GMV"
            >¥{{ formatAmount(detail.netGmv) }}</el-descriptions-item
          >
          <el-descriptions-item label="佣金率"
            >{{ ratePercent(detail.commissionRate) }}%</el-descriptions-item
          >
          <el-descriptions-item label="佣金"
            >¥{{ formatAmount(detail.commissionAmount) }}</el-descriptions-item
          >
          <el-descriptions-item label="应结金额">
            <span class="settle-amount">¥{{ formatAmount(detail.settleAmount) }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="创建时间">{{
            formatDateTime(detail.createdAt)
          }}</el-descriptions-item>
          <el-descriptions-item label="处理人">{{ detail.settledBy || '—' }}</el-descriptions-item>
          <el-descriptions-item label="处理时间">{{
            formatDateTime(detail.settledAt)
          }}</el-descriptions-item>
          <el-descriptions-item label="备注" :span="2">{{
            detail.remark || '—'
          }}</el-descriptions-item>
        </el-descriptions>
      </div>

      <template #footer>
        <div class="drawer-footer">
          <el-button @click="detailVisible = false">关闭</el-button>
          <template v-if="detail && canTransit(detail.status)">
            <el-button type="danger" plain @click="voidRow(detail)">作废</el-button>
            <el-button type="primary" @click="confirmRow(detail)">确认结算</el-button>
          </template>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, RefreshLeft, Search } from '@element-plus/icons-vue'
import {
  adminConfirmSettlement,
  adminCreateSettlement,
  adminSettlements,
  adminVoidSettlement,
  type SettlementItem,
  type SettlementQuery as SettlementQueryParams,
} from '../api'
import { formatAmount } from '../utils/money'
import {
  addDays,
  canTransit,
  formatDateTime,
  lastMonth,
  listStats,
  monthBounds,
  partialHint,
  periodText,
  ratePercent,
  recentMonths,
  settlementSentence,
  statusLabel,
  statusTone,
  validatePeriod,
  type SettlementRow,
} from '../utils/settlement'

type Range = [string, string] | null

const records = ref<SettlementItem[]>([])
const total = ref(0)
const loading = ref(false)
const creating = ref(false)

const query = reactive({
  status: -1,
  range: null as Range,
  pageNo: 1,
  pageSize: 20,
})

const createVisible = ref(false)
const createRange = ref<Range>(null)
const createRemark = ref('')
const quickMonth = ref('')

const detailVisible = ref(false)
const detail = ref<SettlementItem | null>(null)

/** 本地日期（yyyy-MM-dd）：与后端 LocalDate.now() 同一天口径，不用 UTC 以免跨时区偏一天。 */
function today(): string {
  const d = new Date()
  const pad = (n: number) => (n < 10 ? `0${n}` : String(n))
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

const months = computed(() => recentMonths(today(), 6))

const stats = computed(() => listStats(records.value as SettlementRow[]))

const sentence = computed(() => (detail.value ? settlementSentence(detail.value) : ''))

const preview = computed(() => {
  const range = createRange.value
  if (!range || !range[0] || !range[1]) {
    return ''
  }
  const start = range[0]
  const end = addDays(range[1], 1)
  const error = validatePeriod({ start, end, today: today() })
  if (error) {
    return error
  }
  return `将以 [${start} 00:00, ${end} 00:00) 聚合已付款订单与已完成退款，生成一张待确认的快照单`
})

const canCreate = computed(() => {
  const range = createRange.value
  if (!range || !range[0] || !range[1]) {
    return false
  }
  return validatePeriod({ start: range[0], end: addDays(range[1], 1), today: today() }) === ''
})

async function load() {
  loading.value = true
  try {
    const params: SettlementQueryParams = {
      pageNo: query.pageNo,
      pageSize: query.pageSize,
    }
    if (query.status >= 0) {
      params.status = query.status
    }
    const range = query.range
    if (range && range[0] && range[1]) {
      params.from = range[0]
      params.to = range[1]
    }
    const data = await adminSettlements(params)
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
  query.range = null
  query.pageNo = 1
  load()
}

function onSizeChange() {
  query.pageNo = 1
  load()
}

function openCreate() {
  const month = lastMonth(today())
  createRange.value = [monthBounds(month).start, addDays(monthBounds(month).end, -1)]
  quickMonth.value = month
  createRemark.value = ''
  createVisible.value = true
}

function pickMonth(month: string) {
  const bounds = monthBounds(month)
  createRange.value = [bounds.start, addDays(bounds.end, -1)]
  quickMonth.value = month
}

async function submitCreate() {
  const range = createRange.value
  if (!range || !range[0] || !range[1]) {
    return
  }
  const start = range[0]
  const end = addDays(range[1], 1)
  const error = validatePeriod({ start, end, today: today() })
  if (error) {
    ElMessage.warning(error)
    return
  }
  creating.value = true
  try {
    const created = await adminCreateSettlement({
      periodStart: start,
      periodEnd: end,
      remark: createRemark.value.trim() || undefined,
    })
    ElMessage.success(`已生成 ${created.settleNo}`)
    createVisible.value = false
    query.pageNo = 1
    await load()
  } finally {
    creating.value = false
  }
}

function openDetail(row: SettlementRow) {
  detail.value = row as unknown as SettlementItem
  detailVisible.value = true
}

async function confirmRow(row: SettlementRow | SettlementItem) {
  try {
    await ElMessageBox.confirm(
      `确认后 ${row.settleNo} 的金额不再变动，同区间不能再生成新的结算单。`,
      '确认结算',
      { type: 'warning', confirmButtonText: '确认', cancelButtonText: '再想想' },
    )
  } catch {
    return
  }
  const updated = await adminConfirmSettlement(row.id)
  ElMessage.success(`${updated.settleNo} 已确认`)
  await afterAction(updated)
}

async function voidRow(row: SettlementRow | SettlementItem) {
  const remark = await askVoidRemark()
  if (remark === null) {
    return
  }
  const updated = await adminVoidSettlement(row.id, remark || undefined)
  ElMessage.success(`${updated.settleNo} 已作废`)
  await afterAction(updated)
}

/** 作废原因：取消返回 null，留空返回空串（后端会把空串当没填，保留原备注）。 */
async function askVoidRemark(): Promise<string | null> {
  try {
    const { value } = await ElMessageBox.prompt(
      '作废后同区间可以重新生成一张，写个原因方便以后对账：',
      '作废结算单',
      {
        type: 'warning',
        confirmButtonText: '作废',
        cancelButtonText: '取消',
        inputPlaceholder: '例如：金额口径调整（可留空）',
        inputValidator: (v: string) => (v || '').length <= 200 || '备注最多 200 字',
      },
    )
    return (value || '').trim()
  } catch {
    return null
  }
}

async function afterAction(updated: SettlementItem) {
  if (detail.value && detail.value.id === updated.id) {
    detail.value = updated
  }
  await load()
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
  min-width: 280px;
}
.filter-field.wide {
  min-width: 320px;
}
.filter-field label {
  display: block;
  margin-bottom: 7px;
  font-size: 11px;
  font-weight: 600;
  color: var(--yc-muted);
}
.filter-field :deep(.el-date-editor) {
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
.rate {
  margin-left: 4px;
  font-size: 10px;
  color: #9ca3af;
}
.partial-tag {
  display: inline-block;
  margin-left: 8px;
  padding: 2px 6px;
  border-radius: 5px;
  background: #fffbeb;
  color: #b45309;
  font-size: 10px;
  font-weight: 600;
}
.settle-amount {
  font-weight: 700;
  color: #047857;
  font-variant-numeric: tabular-nums;
}
.strong {
  font-weight: 650;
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
.form-block :deep(.el-date-editor) {
  width: 100%;
}
.form-hint {
  margin: 8px 0 0;
  font-size: 11px;
  color: #9ca3af;
}
.month-chips {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.month-chip {
  min-width: 72px;
  text-align: center;
  padding: 6px 10px;
  border-radius: 999px;
  border: 1px solid rgba(17, 24, 39, 0.1);
  background: #fff;
  font-size: 12px;
  font-family: var(--yc-mono-font, ui-monospace, monospace);
  color: #4b5563;
  cursor: pointer;
}
.month-chip.active {
  border-color: #4f46e5;
  background: #eef2ff;
  color: #4338ca;
  font-weight: 600;
}
.chip-hint {
  font-size: 11px;
  color: #9ca3af;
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
.partial-hint {
  margin: 10px 0 0;
  font-size: 12px;
  color: #b45309;
}
.detail-desc {
  margin-top: 16px;
}

@media (max-width: 1100px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .filter-field,
  .filter-field.wide {
    min-width: 200px;
  }
  .filter-total {
    margin-left: 0;
  }
}
</style>
