<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>售后归因</h1>
        <p>
          售后原因字典从 M22 就落了快照，但没有任何一页回答「<strong>为什么退</strong>」——
          看板只有一个整体退款率，涨了不知道是「不想要了」还是「质量问题」。
          这一页按<strong>原因 × SKU × 主供应商</strong>摊开：件数（跨仅退款 / 退货退款 / 换货可比）、
          实退金额、涉及 SKU 与占比，按<strong>申请时间</strong>归集
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" :loading="exporting" @click="exportCsv">导出明细 CSV</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head filter-head">
        <div class="left-tools">
          <el-radio-group v-model="preset" @change="onPresetChange">
            <el-radio-button :value="7">近 7 天</el-radio-button>
            <el-radio-button :value="30">近 30 天</el-radio-button>
            <el-radio-button :value="90">近 90 天</el-radio-button>
            <el-radio-button :value="0">自定义</el-radio-button>
          </el-radio-group>
          <el-button link type="primary" :icon="RefreshLeft" @click="resetQuery">重置</el-button>
        </div>
        <div class="head-right">
          <el-date-picker
            v-model="range"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="申请起"
            end-placeholder="申请止"
            :clearable="false"
            class="range-picker"
            @change="onSearch"
          />
          <el-select
            v-model="filters.type"
            placeholder="全部类型"
            clearable
            class="type-select"
            @change="onSearch"
          >
            <el-option
              v-for="t in TYPE_OPTIONS"
              :key="t.value"
              :label="t.label"
              :value="t.value"
            />
          </el-select>
          <el-select
            v-model="filters.reasonCode"
            placeholder="全部原因"
            clearable
            class="reason-select"
            @change="onSearch"
          >
            <el-option label="未分类（含历史空码）" :value="UNCLASSIFIED" />
            <el-option
              v-for="r in reasonOptions"
              :key="r.code"
              :label="r.name"
              :value="r.code"
            />
          </el-select>
          <el-input
            v-model="filters.keyword"
            placeholder="SKU 编码 / 名称 / 商品名"
            clearable
            maxlength="32"
            :prefix-icon="Search"
            class="kw-input"
            @keyup.enter="onSearch"
          />
          <el-button type="primary" :icon="Search" :loading="loading" @click="onSearch"
            >查询</el-button
          >
        </div>
      </div>

      <div class="range-line">
        统计区间 <span class="yc-mono">{{ range[0] }} ~ {{ range[1] }}</span>
        <span class="muted">
          · 按<strong>申请时间</strong>归集；已拒绝 / 已撤销 / 已超时关闭的售后不计（售后未成立）
        </span>
      </div>
    </div>

    <div v-loading="loading" class="yc-card">
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">售后笔数</div>
          <div class="kpi-value">{{ summary?.refundCount ?? 0 }}<small class="unit">单</small></div>
          <div class="kpi-sub">只算售后成立的单</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">实退金额</div>
          <div class="kpi-value">¥{{ moneyText(summary?.refundAmount) }}</div>
          <div class="kpi-sub">换货不计金额</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">售后件数</div>
          <div class="kpi-value">{{ summary?.refundQty ?? 0 }}<small class="unit">件</small></div>
          <div class="kpi-sub">其中换货 {{ summary?.exchangeQty ?? 0 }} 件</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">涉及 SKU</div>
          <div class="kpi-value">{{ summary?.skuCount ?? 0 }}<small class="unit">个</small></div>
          <div class="kpi-sub">按售后明细去重</div>
        </div>
        <div class="kpi-card" :class="{ warn: (summary?.unclassifiedCount ?? 0) > 0 }">
          <div class="kpi-label">未分类笔数</div>
          <div class="kpi-value">{{ summary?.unclassifiedCount ?? 0 }}<small class="unit">单</small></div>
          <div class="kpi-sub">原因码为空或字典失效</div>
        </div>
      </div>

      <div class="gap-line">
        商品金额合计 <span class="yc-mono">¥{{ moneyText(summary?.skuAmount) }}</span>
        <span class="muted">· 与实退金额</span>
        <span class="yc-mono gap-chip" :class="`gap-${gapDirection(summary?.amountGap)}`">
          {{ gapText(summary?.amountGap) }}
        </span>
        <span class="muted">
          · 差额来自优惠 / 积分在单头与明细之间的分摊、换货归 0 与历史手工单，两套金额互不折算
        </span>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head">
        <div>
          原因分布
          <span class="muted">· 占比按件数（换货金额为 0，用金额做分母会把它稀释成 0.0%）</span>
        </div>
      </div>
      <el-table
        :data="summary?.reasons ?? []"
        size="small"
        border
        empty-text="区间内没有售后"
      >
        <el-table-column label="原因" width="268">
          <template #default="{ row }">
            <div class="reason-cell">
              <el-tag :type="row.code ? 'primary' : 'info'" size="small" effect="plain">
                {{ reasonNameOf(row) }}
              </el-tag>
              <span class="yc-mono code-hint">{{ row.code || '—' }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="件数" prop="qty" width="90" align="right" />
        <el-table-column label="金额（实退）" width="130" align="right">
          <template #default="{ row }">
            <span class="yc-mono">{{ moneyText(row.amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="笔数" prop="count" width="90" align="right" />
        <el-table-column label="涉及 SKU" prop="skuCount" width="110" align="right" />
        <el-table-column label="件数占比" min-width="190">
          <template #default="{ row }">
            <div class="ratio-cell">
              <div class="ratio-bar">
                <span :style="{ width: `${barWidth(row.ratio)}%` }" />
              </div>
              <span class="yc-mono ratio-text">{{ ratioText(row.ratio) }}</span>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="yc-card">
      <div class="yc-card-head">
        <div>
          SKU 排行
          <span class="muted">
            · 按件数降序（换货金额恒 0，只按金额排会把它全沉底）；共 {{ ranking?.total ?? 0 }} 个 SKU
          </span>
        </div>
      </div>
      <el-table
        :data="ranking?.rows ?? []"
        size="small"
        border
        empty-text="区间内没有售后"
      >
        <el-table-column label="SKU 编码" width="132">
          <template #default="{ row }">
            <span class="yc-mono">{{ row.skuNo || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="SKU / 商品" min-width="168" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="sku-name">{{ row.skuName }}</div>
            <div class="spu-name">{{ row.spuName }}</div>
          </template>
        </el-table-column>
        <el-table-column label="主供应商" width="112">
          <template #default="{ row }">
            <span :class="{ 'sup-none': !row.supplierName }">{{ supplierText(row.supplierName) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="件数" prop="qty" width="72" align="right" />
        <el-table-column label="金额（商品）" width="112" align="right">
          <template #default="{ row }">
            <span class="yc-mono">{{ moneyText(row.amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="笔数" prop="count" width="72" align="right" />
        <el-table-column label="最常见原因" width="144">
          <template #default="{ row }">
            <el-tag :type="row.topReason ? 'primary' : 'info'" size="small" effect="plain">
              {{ row.topReasonName || '未分类' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最近申请" width="108">
          <template #default="{ row }">
            <span class="yc-mono" :title="row.lastApplyTime">{{ shortMoment(row.lastApplyTime) }}</span>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="ranking?.truncated" class="truncated-line">
        只显示前 {{ ranking.rows.length }} 个 SKU（共 {{ ranking.total }} 个），
        用上方关键字缩小范围，或导出明细 CSV 看全量
      </div>
    </div>

    <div class="foot-note">
      <p>
        <strong>时间口径</strong>：本页按售后<strong>申请时间</strong>（apply_time，空则 created_at）归集；
        工作台与结算按<strong>退款到账时间</strong>（refund_time）归集资金金额。
        两者天然不等（申请在前、到账在后，跨区间的单各落一头），<strong>不可直接对比</strong>，也不许互相改写。
      </p>
      <p>
        <strong>状态口径</strong>：只计 待审核 / 已退款 / 待买家退货 / 待商家收货 / 待商家补发 / 换货完成 /
        待买家补款；已拒绝、已撤销、已超时关闭都是「售后没成立」的终态，计入会让没发生的事情污染原因分布。
      </p>
      <p>
        <strong>金额口径</strong>：实退金额取售后单头（换货恒 0）；商品金额取明细「成交单价 × 件数」并给换货归 0。
        两者实测并不相等（换货单明细有价格快照、走优惠的退款单单头被收敛），所以差额单独展示、不做分摊。
      </p>
      <p>
        <strong>不做退款率</strong>：还缺一个唯一的「已付款销售件数」分母（订单明细 / 商品销量 / GMV 三个候选口径
        互不一致），硬做就是第二套数字，留到专门一期。
      </p>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, Refresh, RefreshLeft, Search } from '@element-plus/icons-vue'
import {
  adminRefundAnalysisSkus,
  adminRefundAnalysisSummary,
  api,
  exportRefundAnalysisCsv,
  type RefundAnalysisSkuPage,
  type RefundAnalysisSummary,
} from '../api'
import { saveBlob } from '../utils/csvExport'
import {
  TYPE_OPTIONS,
  UNCLASSIFIED,
  barWidth,
  filterParams,
  gapDirection,
  gapText,
  moneyText,
  rangeOfDays,
  ratioText,
  reasonNameOf,
  shortMoment,
  supplierText,
  validateRange,
} from '../utils/refundAnalysis'

const preset = ref(30)
const range = ref<[string, string]>([rangeOfDays(30).from, rangeOfDays(30).to])
const filters = ref<{ type: number | null; reasonCode: string; keyword: string }>({
  type: null,
  reasonCode: '',
  keyword: '',
})

const summary = ref<RefundAnalysisSummary | null>(null)
const ranking = ref<RefundAnalysisSkuPage | null>(null)
const reasonOptions = ref<{ code: string; name: string }[]>([])
const loading = ref(false)
const exporting = ref(false)

const currentType = computed(() => filters.value.type)

function onPresetChange(value: string | number | boolean | undefined) {
  const days = Number(value)
  if (days > 0) {
    const next = rangeOfDays(days)
    range.value = [next.from, next.to]
  }
  load()
}

function onSearch() {
  preset.value = 0
  load()
}

function resetQuery() {
  preset.value = 30
  const next = rangeOfDays(30)
  range.value = [next.from, next.to]
  filters.value = { type: null, reasonCode: '', keyword: '' }
  load()
}

async function load() {
  const [from, to] = range.value
  const message = validateRange(from, to)
  if (message) {
    ElMessage.warning(message)
    return
  }
  loading.value = true
  try {
    const params = filterParams({
      from,
      to,
      type: currentType.value,
      reasonCode: filters.value.reasonCode,
    })
    const [head, rows] = await Promise.all([
      adminRefundAnalysisSummary(params),
      adminRefundAnalysisSkus({ ...params, keyword: filters.value.keyword }),
    ])
    summary.value = head
    ranking.value = rows
  } finally {
    loading.value = false
  }
}

async function loadReasons() {
  // 字典可能为空（新租户未播种），失败不打断页面
  try {
    // 字典端点的 enabled 是 1/0 的整数开关，不是 boolean（传 true 会 500 "系统繁忙"）
    const data: any = await api.get('/admin/refund-reasons', { params: { enabled: 1 } })
    const rows = Array.isArray(data) ? data : (data?.records ?? data?.rows ?? [])
    reasonOptions.value = rows
      .filter((r: any) => r && r.code)
      .map((r: any) => ({ code: String(r.code), name: String(r.name ?? r.code) }))
  } catch {
    reasonOptions.value = []
  }
}

async function exportCsv() {
  const [from, to] = range.value
  const message = validateRange(from, to)
  if (message) {
    ElMessage.warning(message)
    return
  }
  exporting.value = true
  try {
    const params = filterParams({
      from,
      to,
      type: currentType.value,
      reasonCode: filters.value.reasonCode,
    })
    const file = await exportRefundAnalysisCsv(params)
    saveBlob(file.blob, file.fileName || `refund-analysis-${from}-${to}.csv`)
  } catch (e: any) {
    ElMessage.error(e?.message || '导出失败')
  } finally {
    exporting.value = false
  }
}

onMounted(() => {
  loadReasons()
  load()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
}
.left-tools {
  display: flex;
  align-items: center;
  gap: 12px;
}
.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding-bottom: 8px;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.range-line {
  padding: 0 20px 12px;
  font-size: 12px;
  color: #6b7280;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 14px;
  padding: 2px 20px 16px;
}
.kpi-card {
  padding: 16px 18px;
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
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.kpi-value .unit {
  margin-left: 3px;
  font-size: 12px;
  font-weight: 500;
  color: #9ca3af;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.5;
  color: #9ca3af;
}
.muted {
  color: #8a919f;
  font-weight: 400;
}
.range-picker {
  width: 206px;
}
.type-select {
  width: 116px;
}
.reason-select {
  width: 176px;
}
.kw-input {
  width: 156px;
}
.gap-line {
  padding: 0 18px 16px;
  font-size: 13px;
  color: var(--yc-text-2, #5b6270);
}
.gap-chip {
  margin: 0 6px;
  font-weight: 600;
}
.gap-up {
  color: #b26a00;
}
.gap-down {
  color: #c0392b;
}
.gap-zero {
  color: #8a919f;
}
.reason-cell {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}
.code-hint {
  font-size: 11px;
  color: #9aa0b4;
}
.ratio-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ratio-bar {
  flex: 1;
  height: 8px;
  background: #eef1f5;
  border-radius: 4px;
  overflow: hidden;
}
.ratio-bar > span {
  display: block;
  height: 100%;
  background: linear-gradient(90deg, #2f6b4f, #6aa47f);
  border-radius: 4px;
}
.ratio-text {
  width: 52px;
  text-align: right;
  font-size: 12px;
}
.sku-name {
  font-size: 13px;
  font-weight: 600;
  color: #111827;
}
.spu-name {
  font-size: 11px;
  line-height: 1.5;
  color: #9aa0b4;
}
.sup-none {
  color: #9aa0b4;
}
.kpi-card.warn .kpi-value {
  color: #b26a00;
}
.truncated-line {
  padding: 10px 18px 0;
  font-size: 12px;
  color: #8a919f;
}
.foot-note {
  padding: 4px 4px 18px;
  font-size: 12px;
  line-height: 1.8;
  color: #77809a;
}
.foot-note p {
  margin: 0 0 4px;
}
.foot-note strong {
  color: #5b6270;
}
</style>
