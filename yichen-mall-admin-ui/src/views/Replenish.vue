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
          <el-table-column label="供应商" width="140">
            <template #default="{ row }">
              <span :class="{ 'supplier-off': skuSupplierWarn(row as ReplenishPreviewRow) }">{{
                skuSupplierText(row as ReplenishPreviewRow)
              }}</span>
            </template>
          </el-table-column>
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
          <el-table-column label="供应商" width="150">
            <template #default="{ row }">
              <span :class="{ muted: !row.supplierName }">{{
                supplierLabel((row as ReplenishOrderItem).supplierName)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="明细" width="88" align="right">
            <template #default="{ row }">{{ row.itemCount }} 行</template>
          </el-table-column>
          <el-table-column label="已到 / 建议" width="126" align="right">
            <template #default="{ row }">
              <strong>{{ row.arrivedQty }}</strong> / {{ row.totalQty }} 件
              <div class="sub-line muted">剩 {{ row.remainQty }} 件</div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="124">
            <template #default="{ row }">
              <span class="status-chip" :class="statusTone(row.status)">{{ row.statusLabel }}</span>
              <div v-if="row.status === 1" class="sub-line muted">
                下单 {{ shortTime(row.orderedAt) }}
              </div>
              <div v-else-if="row.status === 4 && row.receivedAt" class="sub-line muted">
                齐于 {{ shortTime(row.receivedAt) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="备注" min-width="160">
            <template #default="{ row }">
              <span class="muted">{{ row.remark || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="336" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDetail(row as ReplenishOrderItem)">详情</el-button>
              <el-button
                v-if="canReceive(row.status)"
                link
                type="success"
                @click="openReceiptFromRow(row as ReplenishOrderItem)"
              >
                登记到货
              </el-button>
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
          <div>
            <span class="muted">供应商</span>
            <strong :class="{ 'supplier-off': !detail.data.order.supplierName }">{{
              supplierLabel(detail.data.order.supplierName)
            }}</strong>
          </div>
          <div><span class="muted">明细行</span><strong>{{ detail.data.order.itemCount }}</strong></div>
          <div><span class="muted">建议总量</span><strong>{{ detail.data.order.totalQty }} 件</strong></div>
          <div>
            <span class="muted">到货进度</span>
            <strong>{{ arrivalProgressText(detail.data.order) }}</strong>
          </div>
          <div>
            <span class="muted">标记已下单</span>
            <strong>{{ detail.data.order.orderedAt ? formatDateTime(detail.data.order.orderedAt) : '—' }}</strong>
          </div>
        </div>
        <p v-if="detail.data.order.remark" class="detail-remark">备注：{{ detail.data.order.remark }}</p>
        <el-table :data="detail.data.items" size="small" empty-text="没有明细">
          <el-table-column label="SKU · 商品" min-width="170">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.skuNo }}</span>
              <div class="sub-line muted">{{ row.skuName }} · {{ row.spuName }}</div>
            </template>
          </el-table-column>
          <el-table-column label="建议" width="64" align="right">
            <template #default="{ row }"><strong>{{ row.suggestQty }}</strong></template>
          </el-table-column>
          <el-table-column label="已到" width="60" align="right">
            <template #default="{ row }">{{ row.arrivedQty }}</template>
          </el-table-column>
          <el-table-column label="剩余" width="60" align="right">
            <template #default="{ row }">
              <span :class="{ 'remain-zero': row.remainQty === 0 }">{{ row.remainQty }}</span>
            </template>
          </el-table-column>
          <el-table-column label="可售" width="60" align="right" prop="availableStock" />
          <el-table-column label="日均" width="64" align="right">
            <template #default="{ row }">
              {{ formatDaily(row.dailySales) }}
              <div class="sub-line muted">{{ row.coverDays }} 天</div>
            </template>
          </el-table-column>
          <el-table-column label="安全" width="60" align="right" prop="safetyStock" />
          <el-table-column label="起订" width="60" align="right" prop="minOrderQty" />
        </el-table>

        <div class="receipt-block">
          <div class="receipt-head">
            <h4>到货记录</h4>
            <span class="muted">
              {{ detail.data.receipts.length }} 次登记 · 共 {{ detail.data.order.arrivedQty }} 件
            </span>
          </div>
          <el-empty
            v-if="!detail.data.receipts.length"
            description="还没有登记到货（标记已下单后货到了再登记）"
            :image-size="56"
          />
          <el-timeline v-else class="receipt-timeline">
            <el-timeline-item
              v-for="entry in detail.data.receipts"
              :key="entry.id"
              :timestamp="formatDateTime(entry.createdAt)"
              placement="top"
            >
              <div class="receipt-line">
                <span class="yc-mono">{{ entry.receiptNo }}</span>
                <strong>{{ entry.arrivedQty }} 件</strong>
                <span class="muted">{{ entry.createdBy || '—' }}</span>
              </div>
              <div class="sub-line muted">
                {{ receiptLineText(entry) }}
                <template v-if="entry.remark"> · {{ entry.remark }}</template>
              </div>
            </el-timeline-item>
          </el-timeline>
        </div>
        <p class="drawer-tip">
          这张单是生成时的快照：之后卖货、改参数、调库存都不会回刷它；<strong>补货单本身不改库存</strong>，
          只有「登记到货」才真入库（可用 +n 并写「采购入库」流水）。
        </p>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <el-button :icon="Download" :loading="exporting" @click="exportDetail">导出明细 CSV</el-button>
          <el-button
            v-if="detail.data && canReceive(detail.data.order.status)"
            type="success"
            @click="openReceipt(detail.data.order, detail.data.items, true)"
          >
            登记到货
          </el-button>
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

    <!-- 登记到货（M56）：登记一件就真入库一件 -->
    <el-drawer v-model="receipt.visible" title="登记采购到货" size="640px" destroy-on-close>
      <div class="drawer-body">
        <p class="drawer-tip">
          登记一件就真入库一件：可用库存 +n 并写「采购入库」流水。默认按剩余量填满，也可以只到一部分；
          超过剩余可到会被服务端拒绝，<strong>不做冲销</strong>（数错请去「库存流水」用批量调库存，留人工调整流水）。
        </p>
        <div v-if="receipt.order" class="receipt-order">
          <span class="yc-mono">{{ receipt.order.replenishNo }}</span>
          <span class="muted">{{ arrivalProgressText(receipt.order) }}</span>
        </div>
        <el-table :data="receipt.rows" size="small" empty-text="没有剩余可到的明细">
          <el-table-column label="SKU · 商品" min-width="180">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.skuNo }}</span>
              <div class="sub-line muted">{{ row.skuName }}</div>
            </template>
          </el-table-column>
          <el-table-column label="建议" width="66" align="right" prop="suggestQty" />
          <el-table-column label="已到" width="66" align="right" prop="arrivedQty" />
          <el-table-column label="可到" width="66" align="right" prop="remainQty" />
          <el-table-column label="本次到货" width="152">
            <template #default="{ row }">
              <el-input v-model="row.qty" size="small" inputmode="numeric" placeholder="0" />
              <div v-if="receiveQtyError(row as ReceiptDraft)" class="field-error">
                {{ receiveQtyError(row as ReceiptDraft) }}
              </div>
            </template>
          </el-table-column>
        </el-table>
        <el-input
          v-model="receipt.remark"
          class="receipt-remark"
          type="textarea"
          :rows="2"
          maxlength="200"
          show-word-limit
          placeholder="备注（例如物流单号、破损情况），可留空"
        />
        <p class="drawer-tip">本次合计 <strong>{{ receiptValue }}</strong> 件；空白行表示这一行暂时不到。</p>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="receipt.visible = false">取消</el-button>
          <el-button
            type="primary"
            :loading="receiving"
            :disabled="!receiptSubmittable"
            @click="submitReceipt"
          >
            登记到货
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
  adminReplenishCreateReceipt,
  adminReplenishMarkOrdered,
  adminReplenishOrderDetail,
  adminReplenishOrders,
  adminReplenishPreview,
  adminReplenishRules,
  adminReplenishSaveRules,
  exportReplenishCsv,
  type ReplenishOrderDetail,
  type ReplenishOrderItem,
  type ReplenishOrderLine,
  type ReplenishReceipt,
  type ReplenishPreview,
  type ReplenishPreviewRow,
  type ReplenishRuleItem,
} from '../api'
import {
  SALES_DAY_OPTIONS,
  STATUS_OPTIONS,
  arrivalProgressText,
  canReceive,
  canSubmitReceipt,
  coverDaysHint,
  coverSentence,
  createSentence,
  formatDaily,
  noRuleLowSentence,
  parseCoverDays,
  receiptDefaults,
  receiptPayload,
  receiptTotal,
  receiveQtyError,
  receiveSentence,
  rowSelectable,
  salesDaysHint,
  selectAllState,
  selectedSummary,
  skippedSentence,
  statusTone,
  supplierGroupCount,
  suggestQtyLocal,
  type ReceiptDraft,
} from '../utils/replenish'
import { formatDateTime } from '../utils/settlement'
import { saveBlob } from '../utils/csvExport'
import { skuSupplierText, skuSupplierWarn, supplierLabel } from '../utils/supplier'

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

const receiving = ref(false)
const receipt = reactive({
  visible: false,
  order: null as ReplenishOrderItem | null,
  rows: [] as ReceiptDraft[],
  remark: '',
  /** 从详情抽屉进来的：提交后回到详情，方便核对到货记录。 */
  backToDetail: false,
})

const coverHint = computed(() => coverDaysHint(coverInput.value))
const selected = computed(() => selectedSummary(preview.value.rows, selectedIds.value))
const selectState = computed(() => selectAllState(preview.value.rows, selectedIds.value))
const canBatchRule = computed(() => selectedIds.value.length > 0 || selectState.value !== 'none')
const receiptValue = computed(() => receiptTotal(receipt.rows))
const receiptSubmittable = computed(() => canSubmitReceipt(receipt.rows))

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
  const groups = supplierGroupCount(preview.value.rows, selectedIds.value)
  const splitNote =
    groups > 1
      ? `将按供应商拆成 ${groups} 张补货单（选中的 ${count} 个 SKU 分属 ${groups} 组，未指定供应商单独成单）`
      : `将为选中的 ${count} 个 SKU 生成一张补货单`
  try {
    await ElMessageBox.confirm(
      `${splitNote}，服务端会按当前规则与销量再算一次（前端合计 ${qty} 件仅供参考）。补货单不改库存。`,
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
    // 拆成多张时顶层 orderId 为 null（M57），成功与否看 orderCount/orders 而不是单号
    const madeOrders = (result.orderCount ?? 0) > 0 || (result.orders?.length ?? 0) > 0
    if (result.orderId || madeOrders) {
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

async function showDetail(orderId: number) {
  detail.visible = true
  detail.data = null
  try {
    detail.data = await adminReplenishOrderDetail(orderId)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载详情失败')
  }
}

async function openDetail(order: ReplenishOrderItem) {
  await showDetail(order.id)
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

/** 列表状态列副行只放得下 '12-25 11:02' 这么长。 */
function shortTime(value?: string | null): string {
  const full = formatDateTime(value)
  // formatDateTime 是 'YYYY-MM-DD HH:mm'，去掉年份
  return full.length >= 16 ? full.slice(5) : full
}

/** 到货记录一行的明细摘要：'SP000100-1000 × 10、SP000100-1001 × 5'。 */
function receiptLineText(receiptRow: ReplenishReceipt): string {
  if (!receiptRow.items.length) return '无明细'
  return receiptRow.items.map(item => `${item.skuNo || item.skuName} × ${item.arrivedQty}`).join('、')
}

/** 打开登记到货抽屉：默认把剩余量填满（最常碰到的就是一次到齐）。 */
function openReceipt(order: ReplenishOrderItem, items: ReplenishOrderLine[], fromDetail = false) {
  if (!canReceive(order.status)) {
    ElMessage.warning('只有「已下单」「部分到货」的补货单可以登记到货')
    return
  }
  const rows = receiptDefaults(items)
  if (!rows.length) {
    ElMessage.info('这张单没有剩余可到的明细')
    return
  }
  receipt.order = order
  receipt.rows = rows
  receipt.remark = ''
  receipt.backToDetail = fromDetail
  // 详情与登记上下叠着两层抽屉会把背景压成一条缝，从详情进来的先把它收起来
  if (fromDetail) detail.visible = false
  receipt.visible = true
}

/** 列表行没有明细，先拉一次详情再开抽屉。 */
async function openReceiptFromRow(order: ReplenishOrderItem) {
  try {
    const data = await adminReplenishOrderDetail(order.id)
    openReceipt(data.order, data.items)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载明细失败')
  }
}

async function submitReceipt() {
  if (!receipt.order) return
  if (!receiptSubmittable.value) {
    ElMessage.warning('请先修正到货件数（空白行表示这一行暂时不到）')
    return
  }
  const orderId = receipt.order.id
  receiving.value = true
  try {
    const result = await adminReplenishCreateReceipt(orderId, {
      items: receiptPayload(receipt.rows),
      remark: receipt.remark.trim() || undefined,
    })
    ElMessage.success(receiveSentence(result))
    receipt.visible = false
    await Promise.all([loadOrders(), loadPendingCount(), loadPreview()])
    if (receipt.backToDetail) {
      await new Promise(resolve => setTimeout(resolve, 220))
      await showDetail(orderId)
    } else if (detail.visible) {
      detail.data = await adminReplenishOrderDetail(orderId)
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '登记到货失败')
  } finally {
    receiving.value = false
  }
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
.supplier-off {
  color: #b45309;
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
.remain-zero {
  color: #15803d;
  font-weight: 600;
}
.receipt-block {
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.receipt-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}
.receipt-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: #111827;
}
.receipt-head .muted {
  font-size: 12px;
}
.receipt-timeline {
  padding-left: 2px;
  margin-top: 6px;
}
.receipt-line {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-size: 13px;
}
.receipt-line strong {
  color: #15803d;
}
.receipt-order {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  padding: 8px 12px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 13px;
}
.receipt-remark {
  margin-top: 12px;
}
.field-error {
  margin-top: 4px;
  font-size: 11px;
  color: #dc2626;
  line-height: 1.4;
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
