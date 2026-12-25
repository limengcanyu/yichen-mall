<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>采购退货</h1>
        <p>
          把到货时<strong>拒收的件</strong>退给供应商留痕。拒收件从未入库，所以退货
          <strong>不动库存、不写库存流水</strong>，也不涉及退款与红字发票；退货单只能从具体补货单的
          拒收行发起（来源要能追到到货批次）
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head filter-head">
        <el-radio-group v-model="query.status" @change="onStatusChange">
          <el-radio-button :value="undefined">全部</el-radio-button>
          <el-radio-button :value="0">待退货</el-radio-button>
          <el-radio-button :value="1">已退货</el-radio-button>
          <el-radio-button :value="2">已取消</el-radio-button>
        </el-radio-group>
        <div class="head-right">
          <el-input
            v-model="query.keyword"
            placeholder="退货单号 / 补货单号"
            clearable
            maxlength="32"
            :prefix-icon="Search"
            class="kw-input"
            @keyup.enter="onSearch"
          />
          <el-date-picker
            v-model="range"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="创建起"
            end-placeholder="创建止"
            :clearable="true"
            class="range-picker"
            @change="onSearch"
          />
          <el-button type="primary" :icon="Search" :loading="loading" @click="onSearch"
            >查询</el-button
          >
          <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="id"
          empty-text="还没有退货单：到「补货建议」打开已到货单，在拒收后申请退货"
        >
          <el-table-column label="退货单号" width="180">
            <template #default="{ row }">
              <span class="yc-mono strong">{{ row.returnNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="来源补货单" width="170">
            <template #default="{ row }">
              <span class="yc-mono">{{ row.replenishNo }}</span>
              <div class="sub-line muted">{{ row.supplierName || '未指定供应商' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="件数" width="110">
            <template #default="{ row }">
              <strong>{{ row.totalQty }}</strong> 件
              <div class="sub-line muted">{{ row.itemCount }} 行</div>
            </template>
          </el-table-column>
          <el-table-column label="退货原因" min-width="200">
            <template #default="{ row }">
              <div class="reason-text">{{ row.reason || '—' }}</div>
              <div v-if="row.remark" class="sub-line muted">{{ row.remark }}</div>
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
                {{ row.createdBy || '—' }} · {{ formatDateTime(row.createdAt) }}
              </div>
              <div v-if="row.finishedAt" class="sub-line muted">
                {{ row.finishedBy || '—' }} 确认于 {{ formatDateTime(row.finishedAt) }}
              </div>
              <div v-else-if="row.canceledAt" class="sub-line muted">
                {{ row.canceledBy || '—' }} 取消于 {{ formatDateTime(row.canceledAt) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="196" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="showDetail(row as PurchaseReturnRow)"
                >详情</el-button
              >
              <el-button
                v-if="canConfirm(row.status)"
                link
                type="success"
                @click="confirm(row as PurchaseReturnRow)"
              >
                确认已退
              </el-button>
              <el-button
                v-if="canCancel(row.status)"
                link
                type="warning"
                @click="cancel(row as PurchaseReturnRow)"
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

    <el-drawer v-model="detail.visible" title="退货单详情" size="780px" destroy-on-close>
      <div v-loading="detail.loading" class="drawer-body">
        <template v-if="detail.data">
          <div class="detail-head">
            <div>
              <div class="detail-no yc-mono">{{ detail.data.order.returnNo }}</div>
              <div class="sub-line muted">
                来源补货单 <span class="yc-mono">{{ detail.data.order.replenishNo }}</span> ·
                {{ detail.data.order.supplierName || '未指定供应商' }}
              </div>
            </div>
            <el-tag size="small" effect="plain" :type="statusTagType(detail.data.order.status)">
              {{ statusText(detail.data.order.status) }}
            </el-tag>
          </div>

          <el-descriptions :column="2" border size="small" class="detail-desc">
            <el-descriptions-item label="退货件数">
              {{ detail.data.order.totalQty }} 件 / {{ detail.data.order.itemCount }} 行
            </el-descriptions-item>
            <el-descriptions-item label="退货原因">{{
              detail.data.order.reason || '—'
            }}</el-descriptions-item>
            <el-descriptions-item label="建单人">
              {{ detail.data.order.createdBy || '—' }} ·
              {{ formatDateTime(detail.data.order.createdAt) }}
            </el-descriptions-item>
            <el-descriptions-item label="收尾">
              <template v-if="detail.data.order.finishedAt">
                {{ detail.data.order.finishedBy || '—' }} 确认于
                {{ formatDateTime(detail.data.order.finishedAt) }}
              </template>
              <template v-else-if="detail.data.order.canceledAt">
                {{ detail.data.order.canceledBy || '—' }} 取消于
                {{ formatDateTime(detail.data.order.canceledAt) }}
              </template>
              <template v-else><span class="muted">还没收尾</span></template>
            </el-descriptions-item>
            <el-descriptions-item label="备注" :span="2">
              {{ detail.data.order.remark || '—' }}
            </el-descriptions-item>
          </el-descriptions>

          <div class="line-block">
            <div class="line-head">
              <h4>退货明细</h4>
              <span class="muted">{{ detailTotalText(detail.data.items) }}</span>
            </div>
            <el-table :data="detail.data.items" size="small" empty-text="没有明细">
              <el-table-column label="来源到货单" width="170">
                <template #default="{ row }">
                  <span class="yc-mono">{{ row.receiptNo || '—' }}</span>
                </template>
              </el-table-column>
              <el-table-column label="SKU · 名称" min-width="220">
                <template #default="{ row }">
                  <div class="yc-mono">{{ row.skuNo || '—' }}</div>
                  <div class="sub-line muted">{{ row.skuName || '—' }}</div>
                </template>
              </el-table-column>
              <el-table-column label="该批拒收" width="90" align="right">
                <template #default="{ row }">{{ Number(row.rejectedQty ?? 0) }}</template>
              </el-table-column>
              <el-table-column label="本次退" width="90" align="right">
                <template #default="{ row }"
                  ><strong>{{ row.returnQty }}</strong></template
                >
              </el-table-column>
            </el-table>
          </div>

          <p class="drawer-tip">
            退货单是建单时的快照；<strong>退货不冲减库存、不写库存流水</strong>（拒收件从未入库），
            也不涉及退款、应付冲减与红字发票，实际退货交接请线下与供应商完成。
          </p>
        </template>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="detail.visible = false">关闭</el-button>
          <el-button
            v-if="detail.data && canConfirm(detail.data.order.status)"
            type="success"
            @click="confirm(detail.data.order)"
          >
            确认已退
          </el-button>
          <el-button
            v-if="detail.data && canCancel(detail.data.order.status)"
            type="warning"
            @click="cancel(detail.data.order)"
          >
            取消
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, RefreshLeft, Search } from '@element-plus/icons-vue'
import {
  adminPurchaseReturnCancel,
  adminPurchaseReturnConfirm,
  adminPurchaseReturnDetail,
  adminPurchaseReturns,
  type PurchaseReturnDetail,
  type PurchaseReturnRow,
} from '../api'
import { formatDateTime } from '../utils/settlement'
import {
  canCancel,
  canConfirm,
  detailTotalText,
  statusTagType,
  statusText,
} from '../utils/purchaseReturn'

const rows = ref<PurchaseReturnRow[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({
  status: undefined as number | undefined,
  keyword: '',
  from: '',
  to: '',
  pageNo: 1,
  pageSize: 10,
})
const range = ref<[string, string] | null>(null)
const detail = reactive({
  visible: false,
  loading: false,
  data: null as PurchaseReturnDetail | null,
})

async function load() {
  loading.value = true
  try {
    const data = await adminPurchaseReturns({
      status: query.status,
      keyword: query.keyword.trim() || undefined,
      from: query.from || undefined,
      to: query.to || undefined,
      pageNo: query.pageNo,
      pageSize: query.pageSize,
    })
    rows.value = Array.isArray(data.records) ? data.records : []
    total.value = Number(data.total ?? 0)
  } finally {
    loading.value = false
  }
}

function onStatusChange() {
  query.pageNo = 1
  load()
}

function onSearch() {
  query.from = range.value?.[0] || ''
  query.to = range.value?.[1] || ''
  if (query.from && query.to && query.from > query.to) {
    ElMessage.warning('开始日期不能晚于结束日期')
    return
  }
  query.pageNo = 1
  load()
}

function resetQuery() {
  query.status = undefined
  query.keyword = ''
  query.from = ''
  query.to = ''
  range.value = null
  query.pageNo = 1
  load()
}

async function showDetail(row: PurchaseReturnRow) {
  detail.visible = true
  detail.loading = true
  detail.data = null
  try {
    detail.data = await adminPurchaseReturnDetail(row.id)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '加载详情失败')
  } finally {
    detail.loading = false
  }
}

async function confirm(row: PurchaseReturnRow) {
  await ElMessageBox.confirm(
    `确认 ${row.returnNo} 的 ${row.totalQty} 件拒收件已经交给供应商？确认后不能再取消。`,
    '确认已退',
    { type: 'warning', confirmButtonText: '确认已退', cancelButtonText: '取消' },
  )
  try {
    await adminPurchaseReturnConfirm(row.id)
    ElMessage.success('已标记为已退货')
    await refreshBoth()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '确认失败')
  }
}

async function cancel(row: PurchaseReturnRow) {
  await ElMessageBox.confirm(
    `取消 ${row.returnNo} 会把 ${row.totalQty} 件的可退额度释放回去，之后可以重新建单。`,
    '取消退货单',
    { type: 'warning', confirmButtonText: '取消退货单', cancelButtonText: '再想想' },
  )
  try {
    await adminPurchaseReturnCancel(row.id)
    ElMessage.success('已取消，额度已释放')
    await refreshBoth()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '取消失败')
  }
}

async function refreshBoth() {
  await load()
  if (detail.visible && detail.data) {
    detail.data = await adminPurchaseReturnDetail(detail.data.order.id)
  }
}

onMounted(load)
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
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
  width: 210px;
}
.range-picker {
  width: 240px;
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
.reason-text {
  font-size: 13px;
  color: #374151;
  line-height: 1.5;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 14px;
}
.drawer-body {
  padding: 0 4px;
}
.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.detail-no {
  font-size: 18px;
  font-weight: 700;
  color: #111827;
}
.detail-desc {
  margin-bottom: 16px;
}
.line-block {
  padding-top: 12px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.line-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}
.line-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: #111827;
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
