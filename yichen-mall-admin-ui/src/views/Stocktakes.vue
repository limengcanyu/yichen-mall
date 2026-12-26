<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>库存盘点</h1>
        <p>
          按<strong>账面快照 vs 实盘</strong
          >核对库存：建单时把当时库存拍照留痕，盘完提交审核、确认后 按<strong
            >差异 = 实盘 − 账面</strong
          >调整可用库存，并为每个有差异的 SKU 写一条
          <strong>盘点调整</strong>流水。盘点期间不锁库存，确认那一刻才按差异改数
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">新建盘点</el-button>
        <el-button :icon="TrendCharts" @click="trendVisible = true">差异分析</el-button>
        <el-button :icon="Collection" @click="reasonVisible = true">原因字典</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head filter-head">
        <el-radio-group v-model="query.status" @change="onStatusChange">
          <el-radio-button :value="undefined">全部</el-radio-button>
          <el-radio-button v-for="item in STOCKTAKE_STATUS" :key="item.value" :value="item.value">
            {{ item.label }}
          </el-radio-button>
        </el-radio-group>
        <div class="head-right">
          <el-input
            v-model="query.keyword"
            placeholder="盘点单号 / 名称"
            clearable
            maxlength="32"
            :prefix-icon="Search"
            class="kw-input"
            @keyup.enter="onSearch"
          />
          <el-button type="primary" :icon="Search" :loading="loading" @click="onSearch"
            >查询</el-button
          >
          <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
        </div>
      </div>

      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">盘点中</div>
          <div class="kpi-value">{{ summary.counting }}<small class="unit">张</small></div>
          <div class="kpi-sub">实盘还没填完 / 还没提交</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">待审核</div>
          <div class="kpi-value" :class="{ warn: summary.pending > 0 }">
            {{ summary.pending }}<small class="unit">张</small>
          </div>
          <div class="kpi-sub">填完待确认，确认才改库存</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">本月已完成</div>
          <div class="kpi-value">{{ summary.finishedThisMonth }}<small class="unit">张</small></div>
          <div class="kpi-sub">按确认时间落在本月统计</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">本月盘盈</div>
          <div class="kpi-value gain-text">
            +{{ formatQty(summary.monthGainQty) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">实盘多于账面的件数合计</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">本月盘亏</div>
          <div class="kpi-value" :class="{ warn: summary.monthLossQty > 0 }">
            -{{ formatQty(summary.monthLossQty) }}<small class="unit">件</small>
          </div>
          <div class="kpi-sub">实盘少于账面的件数合计</div>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="id"
          empty-text="还没有盘点单：点右上「新建盘点」，按分类或手工挑 SKU 生成一张"
        >
          <el-table-column label="盘点单号" width="190">
            <template #default="{ row }">
              <span class="yc-mono strong">{{ row.stocktakeNo }}</span>
              <div class="sub-line muted">{{ row.name }}</div>
            </template>
          </el-table-column>
          <el-table-column label="范围" min-width="190">
            <template #default="{ row }">
              <div>{{ row.scopeLabel }}</div>
              <div class="sub-line muted">{{ row.scopeRef || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="进度" width="130">
            <template #default="{ row }">
              <div class="yc-mono">{{ progressText(row.itemCount, row.countedCount) }}</div>
              <div class="sub-line muted">
                <template v-if="row.countedCount < row.itemCount">
                  还差 {{ row.itemCount - row.countedCount }} 行
                </template>
                <template v-else>全部盘完</template>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="盘盈 / 盘亏" width="130" align="right">
            <template #default="{ row }">
              <span :class="row.gainQty > 0 ? 'gain-text' : 'muted'">+{{ row.gainQty }}</span>
              /
              <span :class="row.lossQty > 0 ? 'loss-text' : 'muted'">-{{ row.lossQty }}</span>
              <div class="sub-line muted">{{ row.diffCount }} 行有差异</div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="96">
            <template #default="{ row }">
              <el-tag size="small" effect="plain" :type="statusTagType(row.status)">
                {{ statusText(row.status) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="建单 / 收尾" width="200">
            <template #default="{ row }">
              <div class="sub-line">
                {{ row.createdBy || '—' }} · {{ formatDateTime(row.startedAt) }}
              </div>
              <div v-if="row.finishedAt" class="sub-line muted">
                确认于 {{ formatDateTime(row.finishedAt) }}
              </div>
              <div v-else-if="row.submittedAt" class="sub-line muted">
                提交于 {{ formatDateTime(row.submittedAt) }}
              </div>
              <div v-else-if="row.canceledAt" class="sub-line muted">
                取消于 {{ formatDateTime(row.canceledAt) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="188" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="showDetail(row as StocktakeRow)"
                >详情</el-button
              >
              <el-button
                v-if="canConfirm(row.status)"
                link
                type="success"
                @click="quickConfirm(row as StocktakeRow)"
              >
                确认入账
              </el-button>
              <el-button
                v-if="canCancel(row.status)"
                link
                type="warning"
                @click="quickCancel(row as StocktakeRow)"
              >
                取消
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="pager">
          <el-pagination
            v-model:current-page="query.pageNo"
            v-model:page-size="query.pageSize"
            :total="total"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
            @change="load"
          />
        </div>
      </div>
    </div>

    <StocktakeDetailDrawer v-model="detailVisible" :stocktake-id="activeId" @changed="refreshAll" />
    <StocktakeTrendDrawer v-model="trendVisible" />
    <StocktakeReasonDrawer v-model="reasonVisible" @changed="refreshAll" />

    <el-drawer v-model="create.visible" title="新建盘点单" size="620px" destroy-on-close>
      <div class="drawer-body">
        <el-form label-position="top">
          <el-form-item label="盘点名称" required>
            <el-input
              v-model="create.name"
              maxlength="64"
              show-word-limit
              placeholder="例如：12 月末手机品类全盘"
            />
          </el-form-item>
          <el-form-item label="盘点范围" required>
            <el-radio-group v-model="create.scope">
              <el-radio-button
                v-for="item in STOCKTAKE_SCOPE"
                :key="item.value"
                :value="item.value"
              >
                {{ item.label }}
              </el-radio-button>
            </el-radio-group>
            <div class="form-hint">{{ scopeHint(create.scope) }}</div>
          </el-form-item>
          <el-form-item v-if="create.scope === 2" label="分类" required>
            <el-select
              v-model="create.categoryId"
              placeholder="选择分类（含所有子分类）"
              filterable
              class="full"
            >
              <el-option
                v-for="option in categoryOptions"
                :key="option.id"
                :label="option.name"
                :value="option.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item v-if="create.scope === 3" label="SKU" required>
            <el-select
              v-model="create.skuIds"
              multiple
              filterable
              remote
              reserve-keyword
              :remote-method="searchSkus"
              :loading="skuLoading"
              placeholder="按 SKU 编码 / 名称 / 商品名搜索"
              class="full"
            >
              <el-option
                v-for="option in skuOptions"
                :key="option.id"
                :label="`${option.skuNo} · ${option.skuName}`"
                :value="option.id"
              >
                <span class="yc-mono">{{ option.skuNo }}</span>
                <span class="option-sub">{{ option.skuName }}</span>
                <span class="option-sub muted">库存 {{ option.stock }}</span>
              </el-option>
            </el-select>
            <div class="form-hint">
              已选 {{ create.skuIds.length }} / 500 个；停用规格也能盘（清库存时用）
            </div>
          </el-form-item>
          <el-form-item label="备注">
            <el-input
              v-model="create.remark"
              type="textarea"
              :rows="3"
              maxlength="255"
              show-word-limit
              placeholder="盘点原因、参与人等（可空）"
            />
          </el-form-item>
        </el-form>
        <p class="drawer-tip">
          建单只做两件事：按范围<strong>快照当前库存</strong>生成明细、把单号发出去。
          库存不会被锁定，盘点中照常卖货；确认时按差异调整，所以「账面」和「当前库存」可能不同。
        </p>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="create.visible = false">取消</el-button>
          <el-button type="primary" :loading="create.saving" @click="submitCreate">
            生成盘点单
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Collection, Plus, Refresh, RefreshLeft, Search, TrendCharts } from '@element-plus/icons-vue'
import {
  api,
  adminSkuOptions,
  adminStocktakeCancel,
  adminStocktakeConfirm,
  adminStocktakeCreate,
  adminStocktakeSummary,
  adminStocktakes,
  type SkuOptionRow,
  type StocktakeRow,
  type StocktakeSummary,
} from '../api'
import { formatDateTime } from '../utils/settlement'
import { formatQty } from '../utils/supplierReconcile'
import {
  STOCKTAKE_SCOPE,
  STOCKTAKE_STATUS,
  canCancel,
  canConfirm,
  flattenCategories,
  progressText,
  scopeHint,
  statusTagType,
  statusText,
  type CategoryNodeLike,
} from '../utils/stocktake'
import StocktakeDetailDrawer from '../components/StocktakeDetailDrawer.vue'
import StocktakeTrendDrawer from '../components/StocktakeTrendDrawer.vue'
import StocktakeReasonDrawer from '../components/StocktakeReasonDrawer.vue'

const rows = ref<StocktakeRow[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({
  status: undefined as number | undefined,
  keyword: '',
  pageNo: 1,
  pageSize: 10,
})
const summary = ref<StocktakeSummary>({
  counting: 0,
  pending: 0,
  finishedThisMonth: 0,
  monthGainQty: 0,
  monthLossQty: 0,
})
const detailVisible = ref(false)
const trendVisible = ref(false)
const reasonVisible = ref(false)
const activeId = ref<number | null>(null)
const categoryOptions = ref<{ id: number; name: string; depth: number }[]>([])

const create = reactive({
  visible: false,
  saving: false,
  name: '',
  scope: 1,
  categoryId: undefined as number | undefined,
  skuIds: [] as number[],
  remark: '',
})
const skuOptions = ref<SkuOptionRow[]>([])
const skuLoading = ref(false)

async function load() {
  loading.value = true
  try {
    const data = await adminStocktakes({
      status: query.status,
      keyword: query.keyword.trim() || undefined,
      pageNo: query.pageNo,
      pageSize: query.pageSize,
    })
    rows.value = Array.isArray(data.records) ? data.records : []
    total.value = Number(data.total ?? 0)
  } finally {
    loading.value = false
  }
}

async function loadSummary() {
  try {
    summary.value = await adminStocktakeSummary()
  } catch {
    // KPI 失败不打断列表
  }
}

async function refreshAll() {
  await Promise.all([load(), loadSummary()])
}

async function loadCategories() {
  if (categoryOptions.value.length > 0) return
  try {
    const tree = (await api.get('/admin/categories/tree')) as unknown as CategoryNodeLike[] | null
    categoryOptions.value = flattenCategories(tree || [])
  } catch {
    categoryOptions.value = []
  }
}

function onStatusChange() {
  query.pageNo = 1
  load()
}

function onSearch() {
  query.pageNo = 1
  load()
}

function resetQuery() {
  query.status = undefined
  query.keyword = ''
  query.pageNo = 1
  load()
}

function showDetail(row: StocktakeRow) {
  activeId.value = row.id
  detailVisible.value = true
}

async function quickConfirm(row: StocktakeRow) {
  try {
    await ElMessageBox.confirm(
      `确认 ${row.stocktakeNo}：盘盈 ${row.gainQty} 件、盘亏 ${row.lossQty} 件（${row.diffCount} 行有差异）` +
        '会立即调整库存并写盘点流水，不可撤销。',
      '确认入账',
      { type: 'warning', confirmButtonText: '确认入账', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await adminStocktakeConfirm(row.id)
    ElMessage.success('已确认，库存已按差异调整')
    await refreshAll()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '确认失败')
  }
}

async function quickCancel(row: StocktakeRow) {
  try {
    await ElMessageBox.confirm(
      `取消 ${row.stocktakeNo} 后这张单作废，不影响库存；要盘只能重新建单。`,
      '取消盘点单',
      { type: 'warning', confirmButtonText: '取消单据', cancelButtonText: '再想想' },
    )
  } catch {
    return
  }
  try {
    await adminStocktakeCancel(row.id)
    ElMessage.success('已取消')
    await refreshAll()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '取消失败')
  }
}

function openCreate() {
  create.visible = true
  create.saving = false
  create.name = ''
  create.scope = 1
  create.categoryId = undefined
  create.skuIds = []
  create.remark = ''
  skuOptions.value = []
  loadCategories()
}

async function searchSkus(keyword: string) {
  skuLoading.value = true
  try {
    const data = await adminSkuOptions({
      keyword: keyword.trim() || undefined,
      pageNo: 1,
      pageSize: 20,
    })
    skuOptions.value = Array.isArray(data.records) ? data.records : []
  } catch {
    skuOptions.value = []
  } finally {
    skuLoading.value = false
  }
}

async function submitCreate() {
  const name = create.name.trim()
  if (name.length < 2 || name.length > 64) {
    ElMessage.warning('盘点名称必填，2~64 字')
    return
  }
  if (create.scope === 2 && !create.categoryId) {
    ElMessage.warning('请选择分类')
    return
  }
  if (create.scope === 3 && create.skuIds.length === 0) {
    ElMessage.warning('请选择至少一个 SKU')
    return
  }
  if (create.scope === 3 && create.skuIds.length > 500) {
    ElMessage.warning('一次最多选择 500 个 SKU')
    return
  }
  create.saving = true
  try {
    const created = await adminStocktakeCreate({
      name,
      scope: create.scope,
      categoryId: create.scope === 2 ? create.categoryId : undefined,
      skuIds: create.scope === 3 ? create.skuIds : undefined,
      remark: create.remark.trim() || undefined,
    })
    ElMessage.success(`已生成 ${created.stocktakeNo}，共 ${created.itemCount} 行；去填实盘吧`)
    create.visible = false
    await refreshAll()
    activeId.value = created.id
    detailVisible.value = true
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '建单失败')
  } finally {
    create.saving = false
  }
}

onMounted(refreshAll)
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
  flex-shrink: 0;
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
  gap: 10px;
  flex-wrap: wrap;
}
.kw-input {
  width: 220px;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 14px;
  padding: 0 20px 18px;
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
.kpi-value.warn {
  color: #d97706;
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
.gain-text {
  color: #047857;
  font-weight: 650;
}
.loss-text {
  color: #b91c1c;
  font-weight: 650;
}
.table-body {
  padding: 4px 20px 20px;
}
.strong {
  font-weight: 650;
  color: #111827;
}
.sub-line {
  font-size: 11px;
  line-height: 1.5;
  margin-top: 2px;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 14px;
}
.drawer-body {
  padding: 0 4px;
}
.form-hint {
  flex: 1 0 100%;
  margin-top: 6px;
  font-size: 12px;
  color: #9ca3af;
  line-height: 1.5;
}
.full {
  width: 100%;
}
.option-sub {
  margin-left: 8px;
  font-size: 12px;
}
.drawer-tip {
  margin: 14px 0 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
  color: #6b7280;
  line-height: 1.6;
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
