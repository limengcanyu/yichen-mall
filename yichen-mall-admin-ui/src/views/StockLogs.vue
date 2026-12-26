<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>库存流水</h1>
        <p>
          每次库存变动留痕：下单锁定、支付扣减、取消回补、人工调整、采购入库、盘点调整
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" :loading="exporting" @click="doExport">导出当前库存</el-button>
        <el-button :icon="Upload" @click="stockImportVisible = true">批量调库存</el-button>
        <el-button :icon="Money" @click="priceImportVisible = true">批量改价</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <!-- 筛选栏 -->
    <div class="filter-bar yc-card">
      <div class="filter-field narrow">
        <label>SKU ID</label>
        <el-input
          v-model="query.skuId"
          placeholder="按 SKU 过滤"
          clearable
          @keyup.enter="doSearch"
        />
      </div>
      <div class="filter-field">
        <label>订单号</label>
        <el-input
          v-model="query.orderNo"
          placeholder="按订单号过滤"
          clearable
          :prefix-icon="Search"
          @keyup.enter="doSearch"
        />
      </div>
      <div class="filter-field narrow">
        <label>变更类型</label>
        <el-select v-model="query.changeType" placeholder="全部类型" clearable>
          <el-option
            v-for="(meta, code) in STOCK_LOG_TYPE"
            :key="code"
            :label="meta.label"
            :value="Number(code)"
          />
        </el-select>
      </div>
      <div class="filter-actions">
        <el-button type="primary" :icon="Search" @click="doSearch">查询</el-button>
        <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
      </div>
      <div class="filter-total">
        共 <strong>{{ total }}</strong> 条流水
      </div>
    </div>

    <div class="yc-card table-card">
      <div class="yc-card-head">
        <h3>流水明细</h3>
        <span class="head-note">按时间倒序 · 变更量正负号表示增减</span>
      </div>
      <div class="table-body">
        <el-table v-loading="loading" :data="records" row-key="id" empty-text="暂无流水记录">
          <el-table-column prop="id" label="ID" width="70">
            <template #default="{ row }"
              ><span class="yc-mono">#{{ row.id }}</span></template
            >
          </el-table-column>
          <el-table-column label="时间" min-width="165">
            <template #default="{ row }"
              ><span class="muted">{{ row.createdAt || '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="SKU" min-width="150">
            <template #default="{ row }">
              <div class="sku-cell">
                <span class="yc-mono">#{{ row.skuId }}</span>
                <small>SPU #{{ row.spuId }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="110">
            <template #default="{ row }">
              <span class="type-pill" :class="stockLogTypeMeta(row.changeType).color">{{
                stockLogTypeMeta(row.changeType).label
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="可用变更" width="100" align="right">
            <template #default="{ row }">
              <span class="qty" :class="qtyClass(row.changeQty)">{{
                formatSigned(row.changeQty)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="锁定变更" width="100" align="right">
            <template #default="{ row }">
              <span class="qty" :class="qtyClass(row.lockedQty)">{{
                formatSigned(row.lockedQty)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="变更后可用" width="110" align="right">
            <template #default="{ row }"
              ><span class="yc-mono">{{ row.stockAfter ?? '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="变更后锁定" width="110" align="right">
            <template #default="{ row }"
              ><span class="yc-mono">{{ row.lockedStockAfter ?? '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="订单号" min-width="170">
            <template #default="{ row }">
              <span v-if="row.orderNo" class="yc-mono">{{ row.orderNo }}</span>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作人" min-width="120">
            <template #default="{ row }"
              ><span class="operator">{{ row.operator || '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="备注" min-width="160">
            <template #default="{ row }"
              ><span class="muted">{{ row.remark || '—' }}</span></template
            >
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

    <StockImportDrawer v-model="stockImportVisible" @imported="load" />
    <PriceImportDrawer v-model="priceImportVisible" @imported="load" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import axios from 'axios'
import { ElMessage } from 'element-plus'
import { Download, Money, Refresh, RefreshLeft, Search, Upload } from '@element-plus/icons-vue'
import StockImportDrawer from '../components/StockImportDrawer.vue'
import PriceImportDrawer from '../components/PriceImportDrawer.vue'
import { api, TOKEN_KEY } from '../api'
import { fileNameFromDisposition, saveBlob } from '../utils/csvExport'
import { STOCK_LOG_TYPE, stockLogTypeMeta } from '../utils/stockLogType'
import { formatSigned } from '../utils/number'

const route = useRoute()
const router = useRouter()

const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const exporting = ref(false)
const stockImportVisible = ref(false)
const priceImportVisible = ref(false)

const query = reactive({
  pageNo: 1,
  pageSize: 20,
  skuId: '' as string,
  orderNo: '' as string,
  changeType: undefined as number | undefined,
})

function qtyClass(v: unknown) {
  const n = Number(v)
  if (!Number.isFinite(n) || n === 0) return 'zero'
  return n > 0 ? 'up' : 'down'
}

async function load() {
  loading.value = true
  try {
    const params: Record<string, unknown> = {
      pageNo: query.pageNo,
      pageSize: query.pageSize,
    }
    const skuId = String(query.skuId || '').trim()
    if (skuId) {
      if (!/^\d+$/.test(skuId)) {
        ElMessage.warning('SKU ID 只能填数字')
        return
      }
      params.skuId = skuId
    }
    const orderNo = query.orderNo.trim()
    if (orderNo) params.orderNo = orderNo
    if (query.changeType !== undefined) params.changeType = query.changeType

    const data: any = await api.get('/admin/stock-logs', { params })
    records.value = data.records || []
    total.value = Number(data.total || 0)
  } finally {
    loading.value = false
  }
}

async function doExport() {
  if (exporting.value) {
    return
  }
  exporting.value = true
  try {
    // 下载走裸 axios：api 实例会把响应当 R<T> 解包，二进制会解析失败
    const resp = await axios.get('/api/admin/skus/export', {
      headers: { Authorization: `Bearer ${localStorage.getItem(TOKEN_KEY) || ''}` },
      responseType: 'blob',
    })
    const name = fileNameFromDisposition(resp.headers['content-disposition']) || 'skus-stock.csv'
    saveBlob(resp.data, name)
    ElMessage.success('已导出当前库存')
  } catch {
    ElMessage.error('导出失败，请稍后再试')
  } finally {
    exporting.value = false
  }
}

function doSearch() {
  query.pageNo = 1
  load()
}

function onSizeChange() {
  query.pageNo = 1
  load()
}

function resetQuery() {
  query.skuId = ''
  query.orderNo = ''
  query.changeType = undefined
  query.pageNo = 1
  if (route.query.skuId || route.query.orderNo) {
    router.replace({ path: '/stock-logs' })
  }
  load()
}

function applyRouteQuery() {
  const skuId = route.query.skuId
  const orderNo = route.query.orderNo
  query.skuId = typeof skuId === 'string' ? skuId : ''
  query.orderNo = typeof orderNo === 'string' ? orderNo : ''
  query.changeType = undefined
  query.pageNo = 1
  load()
}

onMounted(applyRouteQuery)

// 已在页面时从商品页再次带 skuId 跳进来，也要重新筛选
watch(
  () => route.query,
  () => {
    if (route.path !== '/stock-logs') return
    applyRouteQuery()
  },
)
</script>

<style scoped>
.filter-bar {
  display: flex;
  align-items: flex-end;
  gap: 18px;
  padding: 18px 20px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}
.filter-field {
  min-width: 210px;
}
.filter-field.narrow {
  min-width: 150px;
}
.filter-field label {
  display: block;
  margin-bottom: 7px;
  font-size: 11px;
  font-weight: 600;
  color: var(--yc-muted);
}
.filter-field :deep(.el-input__wrapper),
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
.sku-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.sku-cell small {
  font-size: 11px;
  color: #9ca3af;
}
.type-pill {
  display: inline-flex;
  align-items: center;
  padding: 4px 9px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
}
.type-pill.amber {
  background: #fffbeb;
  color: #b45309;
}
.type-pill.blue {
  background: #eff6ff;
  color: #1d4ed8;
}
.type-pill.green {
  background: #ecfdf5;
  color: #047857;
}
.type-pill.purple {
  background: #f5f3ff;
  color: #6d28d9;
}
.type-pill.teal {
  background: #f0fdfa;
  color: #0f766e;
}
.type-pill.gray {
  background: #f3f4f6;
  color: #6b7280;
}
.qty {
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}
.qty.up {
  color: #047857;
}
.qty.down {
  color: #dc2626;
}
.qty.zero {
  color: #9ca3af;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.operator {
  font-family: var(--yc-mono-font, ui-monospace, monospace);
  font-size: 12px;
  color: #6b7280;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 18px;
}
@media (max-width: 1100px) {
  .filter-field {
    min-width: 160px;
  }
  .filter-total {
    margin-left: 0;
  }
}
</style>
