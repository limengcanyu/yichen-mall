<template>
  <div class="replenish-page yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>补货建议</h1>
        <p>
          按「近 N 天日均 × 覆盖天数 + 安全库存 − 可售」算该补多少，勾选后生成补货单留痕；
          补货单只是采购意向，<strong>不动库存</strong>，入库仍走商品管理的调库存
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Setting" :disabled="!canBatchRule" @click="openBatchRule">
          批量设置参数{{ selectedIds.length ? `（${selectedIds.length}）` : '' }}
        </el-button>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </div>
    </div>

    <div class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">待下单补货单</div>
        <div class="kpi-value" :class="{ warn: pendingOrders > 0 }">{{ pendingOrders }}</div>
        <div class="kpi-sub">还没标记「已下单」的单子</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">建议补货 SKU</div>
        <div class="kpi-value" :class="{ warn: preview.suggestCount > 0 }">{{ preview.suggestCount }}</div>
        <div class="kpi-sub">{{ salesDaysHint(preview.salesDays || query.salesDays) }}</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">建议补货总量</div>
        <div class="kpi-value">{{ preview.suggestQty }}<small class="unit">件</small></div>
        <div class="kpi-sub">已按各 SKU 起订量取整</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">未配规则的低库存</div>
        <div class="kpi-value" :class="{ warn: preview.noRuleLowCount > 0 }">{{ preview.noRuleLowCount }}</div>
        <div class="kpi-sub">{{ noRuleLowSentence(preview.noRuleLowCount) }}</div>
      </div>
    </div>

    <div class="filter-bar yc-card">
      <div class="filter-field narrow">
        <label>销售窗口</label>
        <el-radio-group v-model="query.salesDays" @change="loadPreview">
          <el-radio-button v-for="d in SALES_DAY_OPTIONS" :key="d" :value="d">近 {{ d }} 天</el-radio-button>
        </el-radio-group>
      </div>
      <div class="filter-field narrow">
        <label>覆盖天数（留空按各 SKU）</label>
        <el-input
          v-model="coverInput"
          placeholder="15"
          clearable
          :class="{ invalid: !!coverHint }"
          @keyup.enter="loadPreview"
        />
        <div v-if="coverHint" class="field-hint">{{ coverHint }}</div>
      </div>
      <div class="filter-field">
        <label>关键词</label>
        <el-input
          v-model="query.keyword"
          placeholder="SKU 编码 / 规格名 / 商品名"
          clearable
          :prefix-icon="Search"
          @keyup.enter="loadPreview"
        />
      </div>
      <div class="filter-field switch-field">
        <label>只看缺货</label>
        <el-switch v-model="query.onlyLow" active-text="只显示建议量 > 0" @change="loadPreview" />
      </div>
      <div class="filter-actions">
        <el-button type="primary" :icon="Search" :loading="loading" @click="loadPreview">查询</el-button>
        <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
      </div>
      <div class="filter-total">
        共 <strong>{{ preview.rows.length }}</strong> 行 · 已选
        <strong>{{ selected.qty }}</strong> 件
      </div>
    </div>

    <div class="yc-card table-card">
      <div class="yc-card-head">
        <h3>补货建议</h3>
        <span class="head-note">建议量按服务端口径实时算；勾选后生成补货单会再算一次，前端数值不作数</span>
        <el-button
          type="primary"
          :icon="Plus"
          :disabled="!selectedIds.length"
          :loading="creating"
          @click="generateOrder"
        >
          生成补货单（{{ selected.count }} 个 / {{ selected.qty }} 件）
        </el-button>
      </div>
      <div class="table-body">
        <el-table
          ref="tableRef"
          v-loading="loading"
          :data="preview.rows"
          row-key="skuId"
          :empty-text="preview.noRuleLowCount > 0
            ? `还没有可算的 SKU：先给 ${preview.noRuleLowCount} 个低库存 SKU 设置补货参数`
            : '当前条件下没有 SKU 需要补货'"
          @selection-change="onSelectionChange"
        >
          <el-table-column type="selection" width="46" :selectable="rowSelectable" />
          <el-table-column label="SKU · 商品" min-width="250">
            <template #default="{ row }">
              <div class="sku-main">
                <span class="yc-mono">{{ row.skuNo }}</span>
                <span v-if="!row.hasRule" class="rule-tag">未配参数</span>
              </div>
              <div class="sub-line">
                <span>{{ row.skuName }}</span>
                <span class="muted">· {{ row.spuName }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="可售" width="88" align="right">
            <template #default="{ row }">
              <span :class="{ 'low-stock': row.availableStock <= 10 }">{{ row.availableStock }}</span>
            </template>
          </el-table-column>
          <el-table-column label="日均销量" width="96" align="right">
            <template #default="{ row }">{{ formatDaily(row.dailySales) }}</template>
          </el-table-column>
          <el-table-column label="覆盖/安全" width="112" align="right">
            <template #default="{ row }">
              {{ row.coverDays }} 天<small class="amount-inline">/ 安全 {{ row.safetyStock }}</small>
            </template>
          </el-table-column>
          <el-table-column label="起订量" width="80" align="right" prop="minOrderQty" />
          <el-table-column label="建议补货" width="104" align="right">
            <template #default="{ row }">
              <strong :class="{ 'suggest-strong': row.suggestQty > 0 }">{{ row.suggestQty }}</strong>
              <small class="unit">件</small>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="120" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openRule(row as ReplenishPreviewRow)">
                {{ row.hasRule ? '改参数' : '设置参数' }}
              </el-button>
            </template>
          </el-table-column>
          <template #append>
            <div class="table-foot-note">
              建议量 = ceil(日均 × 覆盖天数) + 安全库存 − 可售，再按起订量向上取整；日均保留 2 位小数后再乘
            </div>
          </template>
        </el-table>
      </div>
    </div>

    <div class="yc-card table-card orders-card">
      <div class="yc-card-head">
        <h3>补货单</h3>
        <el-radio-group v-model="orderQuery.status" size="small" @change="loadOrders">
          <el-radio-button v-for="item in STATUS_OPTIONS" :key="item.value" :value="item.value">
            {{ item.label }}
          </el-radio-button>
        </el-radio-group>
        <span class="head-note">生成即快照，之后改规则或卖货都不回刷历史单</span>
      </div>
      <div class="table-body">
        <el-table v-loading="orderLoading" :data="orders" row-key="id" empty-text="还没有补货单">
          <el-table-column label="单号 · 生成" min-width="230">
            <template #default="{ row }">
              <button type="button" class="link" @click="openDetail(row as ReplenishOrderItem)">
                {{ row.replenishNo }}
              </button>
              <div class="sub-line">
                <span class="muted">{{ row.createdBy || '—' }} · {{ formatDateTime(row.createdAt) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="明细" width="88" align="right">
            <template #default="{ row }">{{ row.itemCount }} 行</template>
          </el-table-column>
          <el-table-column label="建议总量" width="104" align="right">
            <template #default="{ row }">{{ row.totalQty }} 件</template>
          </el-table-column>
          <el-table-column label="状态" width="112">
            <template #default="{ row }">
              <span class="status-chip" :class="statusTone(row.status)">{{ row.statusLabel }}</span>
              <div v-if="row.status === 1" class="sub-line muted">
                {{ row.orderedBy || '—' }} · {{ formatDateTime(row.orderedAt) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="备注" min-width="160">
            <template #default="{ row }">
              <span class="muted">{{ row.remark || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="240" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as ReplenishOrderItem)">详情</el-button>
              <el-button v-if="row.status === 0" link type="success" @click="markOrdered(row as ReplenishOrderItem)">
                标记已下单
              </el-button>
              <el-button v-if="row.status === 0" link type="warning" @click="cancelOrder(row as ReplenishOrderItem)">
                取消
              </el-button>
              <el-button link @click="exportOrder(row as ReplenishOrderItem)">导出</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="pager">
          <el-pagination
            v-model:current-page="orderQuery.pageNo"
            :page-size="orderQuery.pageSize"
            :total="orderTotal"
            layout="total, prev, pager, next"
            @current-change="loadOrders"
          />
        </div>
      </div>
    </div>

    <!-- 规则抽屉：单条与批量共用 -->
    <el-drawer v-model="ruleDrawer.visible" :title="ruleDrawer.title" size="620px" destroy-on-close>
      <div class="drawer-body">
        <p class="drawer-tip">
          参数决定「备多少才安全」：目标件数 = ceil(日均 × 覆盖天数) + 安全库存，缺口再按起订量向上取整。
          停用的 SKU 不会再出现在建议里。
        </p>
        <div v-for="draft in ruleDrawer.drafts" :key="draft.skuId" class="draft-card">
          <div class="draft-head">
            <div>
              <span class="yc-mono">{{ draft.skuNo || `SKU ${draft.skuId}` }}</span>
              <span class="muted"> · {{ draft.skuName }} · {{ draft.spuName }}</span>
            </div>
            <span class="muted small">可售 {{ draft.availableStock }} / 日均 {{ formatDaily(draft.dailySales) }}</span>
          </div>
          <div class="draft-grid">
            <div class="draft-field">
              <label>安全库存</label>
              <el-input-number v-model="draft.safetyStock" :min="0" :max="999999" controls-position="right" />
            </div>
            <div class="draft-field">
              <label>覆盖天数</label>
              <el-input-number v-model="draft.coverDays" :min="1" :max="90" controls-position="right" />
            </div>
            <div class="draft-field">
              <label>起订量</label>
              <el-input-number v-model="draft.minOrderQty" :min="1" :max="9999" controls-position="right" />
            </div>
            <div class="draft-field">
              <label>启用</label>
              <el-switch v-model="draft.enabled" :active-value="1" :inactive-value="0" />
            </div>
            <div class="draft-field wide">
              <label>备注</label>
              <el-input v-model="draft.remark" maxlength="200" show-word-limit placeholder="例如：供应商 3 天到货" />
            </div>
          </div>
          <div class="draft-preview">
            按这组参数算：<strong>{{ draftPreview(draft) }} 件</strong>
            <span class="muted">（{{ draftSentence(draft) }}）</span>
          </div>
        </div>
        <div v-if="!ruleDrawer.drafts.length" class="muted">没有可编辑的 SKU</div>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="ruleDrawer.visible = false">取消</el-button>
          <el-button type="primary" :loading="savingRules" :disabled="!ruleDrawer.drafts.length" @click="saveRules">
            保存参数（{{ ruleDrawer.drafts.length }}）
          </el-button>
        </div>
      </template>
    </el-drawer>

    <!-- 补货单详情 -->
    <el-drawer v-model="detail.visible" title="补货单详情" size="720px" destroy-on-close>
      <div v-if="detail.data" class="drawer-body">
        <div class="detail-head">
          <div>
            <div class="detail-no">{{ detail.data.order.replenishNo }}</div>
            <div class="sub-line muted">
              {{ detail.data.order.createdBy || '—' }} 生成于 {{ formatDateTime(detail.data.order.createdAt) }}
              · 销售窗口 {{ detail.data.order.salesDays }} 天
            </div>
          </div>
          <span class="status-chip" :class="statusTone(detail.data.order.status)">
            {{ detail.data.order.statusLabel }}
          </span>
        </div>
        <div class="detail-facts">
          <div><span class="muted">明细行</span><strong>{{ detail.data.order.itemCount }}</strong></div>
          <div><span class="muted">建议总量</span><strong>{{ detail.data.order.totalQty }} 件</strong></div>
          <div>
            <span class="muted">标记已下单</span>
            <strong>{{ detail.data.order.orderedAt ? formatDateTime(detail.data.order.orderedAt) : '—' }}</strong>
          </div>
        </div>
        <p v-if="detail.data.order.remark" class="detail-remark">备注：{{ detail.data.order.remark }}</p>
        <el-table :data="detail.data.items" size="small" empty-text="没有明细">
          <el-table-column label="SKU · 商品" min-width="200">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.skuNo }}</span>
              <div class="sub-line muted">{{ row.skuName }} · {{ row.spuName }}</div>
            </template>
          </el-table-column>
          <el-table-column label="可售" width="72" align="right" prop="availableStock" />
          <el-table-column label="日均" width="76" align="right">
            <template #default="{ row }">{{ formatDaily(row.dailySales) }}</template>
          </el-table-column>
          <el-table-column label="覆盖" width="72" align="right">
            <template #default="{ row }">{{ row.coverDays }} 天</template>
          </el-table-column>
          <el-table-column label="安全" width="72" align="right" prop="safetyStock" />
          <el-table-column label="起订" width="72" align="right" prop="minOrderQty" />
          <el-table-column label="建议" width="80" align="right">
            <template #default="{ row }"><strong>{{ row.suggestQty }}</strong></template>
          </el-table-column>
        </el-table>
        <p class="drawer-tip">
          这张单是生成时的快照：之后卖货、改参数、调库存都不会回刷它；<strong>它也不会改任何库存</strong>。
        </p>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <el-button :icon="Download" :loading="exporting" @click="exportDetail">导出明细 CSV</el-button>
          <el-button
            v-if="detail.data?.order.status === 0"
            type="warning"
            @click="cancelOrder(detail.data.order)"
          >
            取消
          </el-button>
          <el-button
            v-if="detail.data?.order.status === 0"
            type="primary"
            @click="markOrdered(detail.data.order)"
          >
            标记已下单
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Plus, Refresh, RefreshLeft, Search, Setting } from '@element-plus/icons-vue'
import {
  adminReplenishCancel,
  adminReplenishCreateOrder,
  adminReplenishMarkOrdered,
  adminReplenishOrderDetail,
  adminReplenishOrders,
  adminReplenishPreview,
  adminReplenishRules,
  adminReplenishSaveRules,
  exportReplenishCsv,
  type ReplenishOrderDetail,
  type ReplenishOrderItem,
  type ReplenishPreview,
  type ReplenishPreviewRow,
  type ReplenishRuleItem,
} from '../api'
import {
  SALES_DAY_OPTIONS,
  STATUS_OPTIONS,
  coverDaysHint,
  coverSentence,
  createSentence,
  formatDaily,
  noRuleLowSentence,
  parseCoverDays,
  rowSelectable,
  salesDaysHint,
  selectAllState,
  selectedSummary,
  skippedSentence,
  statusTone,
  suggestQtyLocal,
} from '../utils/replenish'
import { formatDateTime } from '../utils/settlement'
import { saveBlob } from '../utils/csvExport'

interface RuleDraft {
  skuId: number
  skuNo: string
  skuName: string
  spuName: string
  availableStock: number
  dailySales: number
  safetyStock: number
  coverDays: number
  minOrderQty: number
  enabled: number
  remark: string
}

const loading = ref(false)
const orderLoading = ref(false)
const creating = ref(false)
const savingRules = ref(false)
const exporting = ref(false)
const pendingOrders = ref(0)
const orderTotal = ref(0)
const orders = ref<ReplenishOrderItem[]>([])
const selectedIds = ref<number[]>([])
const coverInput = ref('')
const tableRef = ref()

const query = reactive({ salesDays: 30, keyword: '', onlyLow: false })
const orderQuery = reactive({ status: -1, pageNo: 1, pageSize: 10 })

const preview = ref<ReplenishPreview>({
  suggestCount: 0,
  suggestQty: 0,
  noRuleLowCount: 0,
  salesDays: 30,
  rows: [],
})

const ruleDrawer = reactive({
  visible: false,
  title: '设置补货参数',
  drafts: [] as RuleDraft[],
})

const detail = reactive({
  visible: false,
  data: null as ReplenishOrderDetail | null,
})

const coverHint = computed(() => coverDaysHint(coverInput.value))
const selected = computed(() => selectedSummary(preview.value.rows, selectedIds.value))
const selectState = computed(() => selectAllState(preview.value.rows, selectedIds.value))
const canBatchRule = computed(() => selectedIds.value.length > 0 || selectState.value !== 'none')

function onSelectionChange(rows: ReplenishPreviewRow[]) {
  selectedIds.value = rows.map(r => r.skuId)
}

function reloadAll() {
  loadPreview()
  loadOrders()
  loadPendingCount()
}

async function loadPreview() {
  if (coverHint.value) {
    ElMessage.warning(coverHint.value)
    return
  }
  loading.value = true
  try {
    const params: { salesDays: number; keyword?: string; onlyLow?: boolean; coverDays?: number } = {
      salesDays: query.salesDays,
    }
    const keyword = query.keyword.trim()
    if (keyword) params.keyword = keyword
    if (query.onlyLow) params.onlyLow = true
    const cover = parseCoverDays(coverInput.value)
    if (cover !== null) params.coverDays = cover
    preview.value = await adminReplenishPreview(params)
    // 服务端已过滤，本地选中项要跟着收敛，避免勾了看不见的行
    const visible = new Set(preview.value.rows.map(r => r.skuId))
    selectedIds.value = selectedIds.value.filter(id => visible.has(id))
    syncTableSelection()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载补货建议失败')
  } finally {
    loading.value = false
  }
}

/** el-table 勾选状态由组件自己维护，刷新数据后按 selectedIds 回填（静默，不再触发 selection-change 抖动）。 */
function syncTableSelection() {
  const table = tableRef.value
  if (!table) return
  table.clearSelection()
  for (const row of preview.value.rows as ReplenishPreviewRow[]) {
    if (selectedIds.value.includes(row.skuId) && rowSelectable(row)) {
      table.toggleRowSelection(row, true)
    }
  }
}

function resetQuery() {
  query.salesDays = 30
  query.keyword = ''
  query.onlyLow = false
  coverInput.value = ''
  selectedIds.value = []
  loadPreview()
}

async function loadOrders() {
  orderLoading.value = true
  try {
    const params: { status?: number; pageNo: number; pageSize: number } = {
      pageNo: orderQuery.pageNo,
      pageSize: orderQuery.pageSize,
    }
    if (orderQuery.status >= 0) params.status = orderQuery.status
    const page = await adminReplenishOrders(params)
    orders.value = page.records
    orderTotal.value = page.total
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载补货单失败')
  } finally {
    orderLoading.value = false
  }
}

async function loadPendingCount() {
  try {
    const page = await adminReplenishOrders({ status: 0, pageNo: 1, pageSize: 1 })
    pendingOrders.value = page.total
  } catch {
    pendingOrders.value = 0
  }
}

async function generateOrder() {
  if (!selectedIds.value.length) return
  const { count, qty } = selected.value
  try {
    await ElMessageBox.confirm(
      `将为选中的 ${count} 个 SKU 生成一张补货单，服务端会按当前规则与销量再算一次（前端合计 ${qty} 件仅供参考）。补货单不改库存。`,
      '生成补货单',
      { type: 'warning', confirmButtonText: '生成', cancelButtonText: '再看看' },
    )
  } catch {
    return
  }
  creating.value = true
  try {
    const result = await adminReplenishCreateOrder({
      skuIds: selectedIds.value,
      salesDays: query.salesDays,
    })
    const skipped = skippedSentence(result.skipped)
    if (result.orderId) {
      ElMessage.success(createSentence(result) + (skipped ? `；${skipped}` : ''))
    } else {
      ElMessage.warning(`${createSentence(result)}${skipped ? `；${skipped}` : ''}`)
    }
    selectedIds.value = []
    await Promise.all([loadPreview(), loadOrders(), loadPendingCount()])
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '生成补货单失败')
  } finally {
    creating.value = false
  }
}

/** 打开规则抽屉：单行来自预览行，批量来自勾选；已有规则的值用规则表回填（含备注）。 */
async function openRule(row: ReplenishPreviewRow) {
  await openRules([row], `设置补货参数 · ${row.skuNo}`)
}

async function openBatchRule() {
  const rows = preview.value.rows.filter(r => selectedIds.value.includes(r.skuId))
  if (!rows.length) {
    ElMessage.warning('先勾选要设置参数的 SKU')
    return
  }
  await openRules(rows, `批量设置补货参数 · ${rows.length} 个 SKU`)
}

async function openRules(rows: ReplenishPreviewRow[], title: string) {
  let existing = new Map<number, ReplenishRuleItem>()
  try {
    const page = await adminReplenishRules({ pageSize: 100 })
    existing = new Map(page.records.map(r => [r.skuId, r]))
  } catch {
    // 规则表拉不到不阻塞：按默认值编辑，保存时后端会 upsert
  }
  ruleDrawer.drafts = rows.map(row => {
    const rule = existing.get(row.skuId)
    return {
      skuId: row.skuId,
      skuNo: row.skuNo || rule?.skuNo || '',
      skuName: row.skuName || rule?.skuName || '',
      spuName: row.spuName || rule?.spuName || '',
      availableStock: Number(row.availableStock ?? rule?.availableStock ?? 0),
      dailySales: Number(row.dailySales ?? rule?.dailySales ?? 0),
      safetyStock: rule?.safetyStock ?? 5,
      coverDays: rule?.coverDays ?? 15,
      minOrderQty: rule?.minOrderQty ?? 1,
      enabled: rule?.enabled ?? 1,
      remark: rule?.remark || '',
    }
  })
  ruleDrawer.title = title
  ruleDrawer.visible = true
}

function draftPreview(draft: RuleDraft): number {
  return suggestQtyLocal(draft)
}

function draftSentence(draft: RuleDraft): string {
  return coverSentence({ ...draft, suggestQty: suggestQtyLocal(draft) })
}

async function saveRules() {
  savingRules.value = true
  try {
    const items = ruleDrawer.drafts.map(draft => ({
      skuId: draft.skuId,
      safetyStock: draft.safetyStock,
      coverDays: draft.coverDays,
      minOrderQty: draft.minOrderQty,
      enabled: draft.enabled,
      remark: draft.remark,
    }))
    const saved = await adminReplenishSaveRules(items)
    ElMessage.success(`已保存 ${saved} 条补货参数`)
    ruleDrawer.visible = false
    await loadPreview()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '保存失败')
  } finally {
    savingRules.value = false
  }
}

async function openDetail(order: ReplenishOrderItem) {
  detail.visible = true
  detail.data = null
  try {
    detail.data = await adminReplenishOrderDetail(order.id)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载详情失败')
  }
}

/** 带备注输入的确认框：取消返回 null，确认返回（可能为空的）备注。 */
async function askRemark(options: {
  title: string
  message: string
  confirmText: string
  cancelText: string
  placeholder: string
  type?: 'warning' | 'info'
}): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(options.message, options.title, {
      confirmButtonText: options.confirmText,
      cancelButtonText: options.cancelText,
      inputPlaceholder: options.placeholder,
      type: options.type ?? 'info',
      inputValidator: (value: string) => (value || '').length <= 200 || '备注最多 200 字',
    })
    return result.value || ''
  } catch {
    return null
  }
}

async function markOrdered(order: ReplenishOrderItem) {
  const remark = await askRemark({
    title: '标记已下单',
    message: '标记已下单可留一句备注（例如采购单号），留空也行',
    confirmText: '标记',
    cancelText: '取消',
    placeholder: '采购单号 / 预计到货',
  })
  if (remark === null) return
  try {
    await adminReplenishMarkOrdered(order.id, remark || undefined)
    ElMessage.success('已标记为已下单')
    await Promise.all([loadOrders(), loadPendingCount()])
    if (detail.visible) detail.data = await adminReplenishOrderDetail(order.id)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '操作失败')
  }
}

async function cancelOrder(order: ReplenishOrderItem) {
  const remark = await askRemark({
    title: '取消补货单',
    message: '确认取消这张补货单？可留一句原因',
    confirmText: '取消补货单',
    cancelText: '返回',
    placeholder: '例如：计划变更',
    type: 'warning',
  })
  if (remark === null) return
  try {
    await adminReplenishCancel(order.id, remark || undefined)
    ElMessage.success('已取消')
    await Promise.all([loadOrders(), loadPendingCount()])
    if (detail.visible) detail.data = await adminReplenishOrderDetail(order.id)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '操作失败')
  }
}

async function exportOrder(order: ReplenishOrderItem) {
  exporting.value = true
  try {
    const result = await exportReplenishCsv(order.id)
    const name = result.fileName || `replenish-${order.replenishNo}.csv`
    saveBlob(result.blob, name)
    ElMessage.success(`已导出 ${name}`)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '导出失败')
  } finally {
    exporting.value = false
  }
}

function exportDetail() {
  if (detail.data) exportOrder(detail.data.order)
}

onMounted(reloadAll)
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
.kpi-value.warn {
  color: #d97706;
}
.kpi-sub {
  margin-top: 6px;
  font-size: 11px;
  color: #9ca3af;
  line-height: 1.5;
}
.unit {
  margin-left: 3px;
  font-size: 12px;
  font-weight: 500;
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
  min-width: 240px;
}
.filter-field.narrow {
  min-width: 200px;
}
.filter-field.switch-field {
  min-width: 170px;
}
.filter-field label {
  display: block;
  margin-bottom: 7px;
  font-size: 11px;
  font-weight: 600;
  color: var(--yc-muted);
}
.filter-field.invalid :deep(.el-input__wrapper) {
  box-shadow: 0 0 0 1px #ef4444 inset;
}
.field-hint {
  margin-top: 5px;
  font-size: 11px;
  color: #ef4444;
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
.table-card .yc-card-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.table-card .yc-card-head .head-note {
  margin-right: auto;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
}
.table-foot-note {
  padding: 10px 4px 2px;
  font-size: 11px;
  color: #9ca3af;
}
.orders-card {
  margin-top: 18px;
}
.sku-main {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rule-tag {
  padding: 1px 6px;
  border-radius: 999px;
  background: #fef3c7;
  color: #b45309;
  font-size: 10px;
  font-weight: 600;
}
.sub-line {
  margin-top: 2px;
  font-size: 12px;
}
.muted {
  color: #9ca3af;
}
.small {
  font-size: 11px;
}
.amount-inline {
  margin-left: 2px;
  color: #9ca3af;
}
.low-stock {
  color: #dc2626;
  font-weight: 600;
}
.suggest-strong {
  color: #b45309;
  font-size: 15px;
}
.link {
  border: 0;
  background: none;
  padding: 0;
  color: #4f46e5;
  font-family: var(--yc-mono-font, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 13px;
  cursor: pointer;
}
.link:hover {
  text-decoration: underline;
}
.status-chip {
  display: inline-block;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.status-chip.warn {
  background: #fef3c7;
  color: #b45309;
}
.status-chip.ok {
  background: #dcfce7;
  color: #15803d;
}
.status-chip.muted {
  background: #f3f4f6;
  color: #6b7280;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 14px;
}

.drawer-body {
  padding: 0 4px;
}
.drawer-tip {
  margin: 0 0 14px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
  color: #6b7280;
  line-height: 1.6;
}
.draft-card {
  margin-bottom: 14px;
  padding: 14px 16px;
  border-radius: 12px;
  border: 1px solid rgba(17, 24, 39, 0.07);
  background: #fff;
}
.draft-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  font-size: 13px;
}
.draft-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.draft-field.wide {
  grid-column: span 4;
}
.draft-field label {
  display: block;
  margin-bottom: 5px;
  font-size: 11px;
  font-weight: 600;
  color: var(--yc-muted);
}
.draft-field :deep(.el-input-number) {
  width: 100%;
}
.draft-preview {
  margin-top: 12px;
  font-size: 12px;
  color: #374151;
}
.draft-preview strong {
  color: #4f46e5;
}

.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.detail-no {
  font-family: var(--yc-mono-font, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 17px;
  font-weight: 700;
}
.detail-facts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin: 14px 0;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f8fafc;
}
.detail-facts span {
  display: block;
  font-size: 11px;
}
.detail-facts strong {
  display: block;
  margin-top: 4px;
  font-size: 15px;
}
.detail-remark {
  margin: 0 0 12px;
  font-size: 12px;
  color: #4b5563;
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
