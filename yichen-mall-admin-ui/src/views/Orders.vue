<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>订单管理</h1>
        <p>跟踪订单履约进度，处理支付、发货与取消</p>
      </div>
      <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
    </div>

    <!-- 订单概览 -->
    <div class="stat-grid">
      <div
        v-for="s in overview"
        :key="s.label"
        class="stat-box"
        :style="{ '--c': s.color }"
        @click="setFilter(s.status)"
      >
        <div class="stat-box-icon">
          <el-icon><component :is="s.icon" /></el-icon>
        </div>
        <div>
          <span>{{ s.label }}</span><strong>{{ s.value }}</strong>
        </div>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head order-head">
        <div class="status-tabs">
          <el-radio-group v-model="tabStatus" @change="onTabChange">
            <el-radio-button :value="-1">全部订单</el-radio-button>
            <el-radio-button :value="0">待支付</el-radio-button>
            <el-radio-button :value="1">待发货</el-radio-button>
            <el-radio-button :value="2">已发货</el-radio-button>
            <el-radio-button :value="3">已完成</el-radio-button>
            <el-radio-button :value="4">已取消</el-radio-button>
            <el-radio-button :value="5">退款中</el-radio-button>
            <el-radio-button :value="6">已退款</el-radio-button>
          </el-radio-group>
        </div>
        <div class="head-right">
          <el-input
            v-model="query.orderNo"
            placeholder="按订单号过滤"
            clearable
            :prefix-icon="Search"
            class="order-search"
            @keyup.enter="doSearch"
          />
          <span class="head-note">共 {{ total }} 单</span>
        </div>
      </div>
      <div class="table-body">
        <el-table v-loading="loading" :data="records">
          <el-table-column label="订单信息" min-width="220">
            <template #default="{ row }">
              <div class="order-cell">
                <span class="yc-mono order-no">{{ row.orderNo }}</span>
                <small>创建于 {{ row.createdAt || '-' }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="实付金额" width="120">
            <template #default="{ row }"
              ><strong class="amount">¥{{ formatAmount(row.payAmount) }}</strong></template
            >
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span class="status-pill" :class="orderStatusDot(row.status)">
                <i class="yc-dot" :class="orderStatusDot(row.status)" />{{
                  orderStatusText(row.status)
                }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="售后" width="120">
            <template #default="{ row }">
              <el-tag
                v-if="row.afterSaleQuantity > 0"
                size="small"
                :type="row.afterSaleInProgress ? 'warning' : 'info'"
                effect="plain"
                class="after-sale-tag"
                @click="router.push({ path: '/refunds', query: { orderNo: row.orderNo } })"
              >
                售后 {{ row.afterSaleQuantity }} 件
              </el-tag>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="支付时间" min-width="165">
            <template #default="{ row }"
              ><span class="muted">{{ row.payTime || '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="发货信息" min-width="200">
            <template #default="{ row }">
              <template v-if="row.shipNo">
                <div class="ship-cell">
                  <span>{{ row.shipCompany }}</span>
                  <span class="yc-mono">{{ row.shipNo }}</span>
                </div>
                <span class="muted ship-time">{{ row.shipTime || '—' }}</span>
              </template>
              <span v-else class="muted">{{ row.shipTime || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="180" align="right">
            <template #default="{ row }">
              <el-button link type="primary" :icon="View" @click="openDetail(row.id)"
                >详情</el-button
              >
              <el-button
                v-if="row.status === 1"
                link
                type="success"
                :icon="Van"
                @click="openShip(row)"
                >发货</el-button
              >
              <el-button
                v-if="row.status === 0"
                link
                type="danger"
                :icon="CircleClose"
                @click="doCancel(row)"
                >取消</el-button
              >
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!loading && records.length === 0" class="empty-state">
          <el-icon><Tickets /></el-icon>
          <p>该状态下暂无订单</p>
        </div>

        <div class="pager">
          <el-pagination
            v-model:current-page="query.pageNo"
            background
            layout="total, prev, pager, next"
            :total="total"
            :page-size="query.pageSize"
            @current-change="load"
          />
        </div>
      </div>
    </div>

    <!-- 订单详情 -->
    <el-dialog v-model="detailVisible" title="订单详情" width="720px">
      <template v-if="detail">
        <div class="detail-head">
          <div>
            <span class="yc-mono">{{ detail.orderNo }}</span>
            <p>创建于 {{ detail.createdAt }}</p>
          </div>
          <span class="status-pill" :class="orderStatusDot(detail.status)">{{
            orderStatusText(detail.status)
          }}</span>
        </div>
        <el-descriptions
          :column="detail.finishTime || detail.shipTime ? 2 : 3"
          border
          class="detail-desc"
        >
          <el-descriptions-item label="实付金额"
            ><strong>¥{{ formatAmount(detail.payAmount) }}</strong></el-descriptions-item
          >
          <el-descriptions-item label="支付方式">{{
            detail.status === 0 ? '待支付' : '模拟支付'
          }}</el-descriptions-item>
          <el-descriptions-item label="支付时间">{{ detail.payTime || '-' }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.shipTime" label="发货时间">{{
            detail.shipTime
          }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.shipNo" label="承运商">{{
            detail.shipCompany
          }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.shipNo" label="运单号">
            <span class="yc-mono">{{ detail.shipNo }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.autoConfirmAt" label="预计自动确认">
            {{ detail.autoConfirmAt }}（发货后 {{ detail.autoConfirmDays }} 天）
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.finishTime" label="确认收货">{{
            detail.finishTime
          }}</el-descriptions-item>
          <el-descriptions-item label="备注" :span="3">{{
            detail.remark || '无'
          }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.afterSaleCount" label="售后" :span="3">
            <router-link :to="{ path: '/refunds', query: { orderNo: detail.orderNo } }">
              共 {{ detail.afterSaleCount }} 条售后单、{{ detail.afterSaleQuantity }} 件商品{{
                detail.afterSaleInProgress ? '（处理中）' : ''
              }}，查看详情 →
            </router-link>
          </el-descriptions-item>
        </el-descriptions>

        <div class="section-title">履约进度</div>
        <el-timeline class="timeline">
          <el-timeline-item
            v-for="(step, i) in timeline(detail)"
            :key="i"
            :timestamp="step.time"
            :color="step.done ? '#4f46e5' : '#d1d5db'"
            :hollow="!step.done"
          >
            {{ step.text }}
          </el-timeline-item>
        </el-timeline>

        <div class="section-title">商品明细</div>
        <el-table :data="detail?.items || []" size="small">
          <el-table-column prop="skuName" label="商品规格" />
          <el-table-column label="单价(¥)" width="100"
            ><template #default="{ row }">¥{{ row.skuPrice }}</template></el-table-column
          >
          <el-table-column prop="quantity" label="数量" width="70" />
          <el-table-column label="小计(¥)" width="100"
            ><template #default="{ row }"
              ><b>¥{{ formatAmount(row.totalAmount) }}</b></template
            ></el-table-column
          >
        </el-table>
      </template>
    </el-dialog>

    <!-- 发货登记物流 -->
    <el-dialog v-model="shipVisible" title="订单发货" width="440px">
      <p class="ship-tip">
        订单 <span class="yc-mono">{{ shipForm.orderNo }}</span> 发货后买家可在订单详情查看物流单号。
      </p>
      <el-form label-width="80px" @submit.prevent>
        <el-form-item label="快递公司" required>
          <el-select
            v-model="shipForm.company"
            filterable
            allow-create
            default-first-option
            placeholder="选择或直接输入快递公司"
            class="ship-select"
          >
            <el-option v-for="c in SHIP_COMPANIES" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="运单号" required>
          <el-input
            v-model="shipForm.trackingNo"
            placeholder="4–64 位字母、数字或短横线"
            maxlength="64"
            clearable
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="shipVisible = false">取消</el-button>
        <el-button type="primary" :loading="shipSubmitting" @click="submitShip"
          >确认发货</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Refresh,
  View,
  Van,
  CircleClose,
  Tickets,
  Files,
  Search,
  Wallet,
  CircleCheck,
  RefreshLeft,
} from '@element-plus/icons-vue'
import { api } from '../api'
import { formatAmount } from '../utils/money'
import { SHIP_COMPANIES, validateShipInput } from '../utils/shipment'
import { orderStatusDot, orderStatusText } from '../utils/orderStatus'

const route = useRoute()
const router = useRouter()
const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({
  pageNo: 1,
  pageSize: 10,
  status: undefined as number | undefined,
  orderNo: '',
})
const tabStatus = ref(-1)
const overview = ref<any[]>([])
const detailVisible = ref(false)
const detail = ref<any>(null)

const shipVisible = ref(false)
const shipSubmitting = ref(false)
const shipForm = reactive({ id: 0, orderNo: '', company: '顺丰速运', trackingNo: '' })

function setFilter(status: number | undefined) {
  tabStatus.value = status ?? -1
  query.status = status
  query.pageNo = 1
  load()
}

function onTabChange(v: string | number | boolean | undefined) {
  const status = Number(v ?? -1)
  query.status = status === -1 ? undefined : status
  query.pageNo = 1
  load()
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/orders', {
      params: {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        status: query.status,
        orderNo: query.orderNo.trim() || undefined,
      },
    })
    records.value = data.records
    total.value = Number(data.total)

    const counts = await Promise.all(
      [0, 1, 2, 3, 4, 5, 6].map(async s => {
        const res: any = await api.get('/admin/orders', {
          params: { pageNo: 1, pageSize: 1, status: s },
        })
        return Number(res.total || 0)
      }),
    )
    overview.value = [
      {
        label: '全部订单',
        value: counts.reduce((a, b) => a + b, 0),
        color: '#4f46e5',
        icon: Files,
        status: undefined,
      },
      { label: '待支付', value: counts[0], color: '#f59e0b', icon: Wallet, status: 0 },
      { label: '待发货', value: counts[1], color: '#8b5cf6', icon: Van, status: 1 },
      { label: '已完成', value: counts[3], color: '#10b981', icon: CircleCheck, status: 3 },
      { label: '退款中', value: counts[5], color: '#f43f5e', icon: RefreshLeft, status: 5 },
    ]
  } finally {
    loading.value = false
  }
}

function timeline(d: any) {
  const s = d.status
  // 退款中/已退款：资金流程优先，不再展示发货与收货节点
  if (s === 5 || s === 6) {
    return [
      { text: '订单创建', time: d.createdAt || '-', done: true },
      { text: '买家完成支付', time: d.payTime || '-', done: true },
      { text: '买家申请退款', time: '—', done: true },
      { text: s === 6 ? '退款完成' : '等待商家审核', time: '—', done: s === 6 },
    ]
  }
  return [
    { text: '订单创建', time: d.createdAt || '-', done: true },
    { text: '买家完成支付', time: d.payTime || '-', done: s >= 1 && s !== 4 },
    { text: '商家发货', time: s >= 2 && s !== 4 ? d.shipTime || '—' : '-', done: s >= 2 && s !== 4 },
    { text: '交易完成', time: s === 3 ? d.finishTime || '—' : '-', done: s === 3 },
  ]
}

async function openDetail(id: number) {
  detail.value = await api.get(`/admin/orders/${id}`)
  detailVisible.value = true
}

function openShip(row: any) {
  shipForm.id = row.id
  shipForm.orderNo = row.orderNo
  shipForm.company = row.shipCompany || '顺丰速运'
  shipForm.trackingNo = ''
  shipVisible.value = true
}

async function submitShip() {
  const check = validateShipInput(shipForm.company, shipForm.trackingNo)
  if (!check.ok) {
    ElMessage.warning(check.message || '请检查发货信息')
    return
  }
  shipSubmitting.value = true
  try {
    await api.put(`/admin/orders/${shipForm.id}/ship`, {
      company: check.company,
      trackingNo: check.trackingNo,
    })
    ElMessage.success('已发货，买家可在订单详情查看物流')
    shipVisible.value = false
    await load()
  } finally {
    shipSubmitting.value = false
  }
}

async function doCancel(row: any) {
  await ElMessageBox.confirm(`取消订单 ${row.orderNo}？锁定库存将回补。`, '取消确认', {
    type: 'warning',
    confirmButtonText: '确认取消',
    cancelButtonText: '返回',
  })
  await api.put(`/admin/orders/${row.id}/cancel`)
  await load()
}

function doSearch() {
  query.pageNo = 1
  load()
}

onMounted(() => {
  // 从退款审核页「查看订单」带订单号跳进来时，直接按单号过滤
  const orderNo = route.query.orderNo
  if (typeof orderNo === 'string') query.orderNo = orderNo
  load()
})
</script>

<style scoped>
.stat-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 14px;
  margin-bottom: 18px;
}
.stat-box {
  display: flex;
  align-items: center;
  gap: 13px;
  padding: 15px 18px;
  cursor: pointer;
  background: #fff;
  border: 1px solid var(--yc-border);
  border-radius: 12px;
  box-shadow: var(--yc-shadow);
  transition:
    transform 0.18s ease,
    border-color 0.18s ease;
}
.stat-box:hover {
  transform: translateY(-2px);
  border-color: color-mix(in srgb, var(--c) 40%, white);
}
.stat-box-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 11px;
  background: color-mix(in srgb, var(--c) 12%, white);
  color: var(--c);
  font-size: 18px;
}
.stat-box div:last-child {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stat-box span {
  font-size: 11px;
  color: var(--yc-muted);
}
.stat-box strong {
  font-size: 21px;
  font-weight: 700;
}
.order-search {
  width: 220px;
}
.ship-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 12px;
}
.ship-cell .yc-mono {
  font-size: 11px;
  color: var(--yc-muted);
}
.ship-time {
  font-size: 11px;
}
.ship-tip {
  margin: 0 0 14px;
  font-size: 12px;
  color: var(--yc-muted);
}
.ship-select {
  width: 100%;
}
.order-head {
  flex-wrap: wrap;
  gap: 12px;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 12px;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
  white-space: nowrap;
}
.table-body {
  padding: 4px 20px 20px !important;
}
.order-cell {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.order-no {
  font-weight: 600;
  color: #374151;
}
.order-cell small {
  font-size: 11px;
  color: #9ca3af;
}
.amount {
  font-size: 14px;
  font-weight: 700;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 4px 10px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
}
.status-pill.amber {
  background: #fef3c7;
  color: #b45309;
}
.status-pill.blue {
  background: #dbeafe;
  color: #1d4ed8;
}
.status-pill.purple {
  background: #ede9fe;
  color: #6d28d9;
}
.status-pill.green {
  background: #d1fae5;
  color: #047857;
}
.status-pill.gray {
  background: #f3f4f6;
  color: #6b7280;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 18px;
}
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 46px 0 20px;
  color: #9ca3af;
}
.empty-state .el-icon {
  font-size: 42px;
  color: #c7d2fe;
  margin-bottom: 10px;
}
.empty-state p {
  font-size: 13px;
  margin: 0;
}

.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 18px;
  margin: -22px -24px 20px;
  background: linear-gradient(120deg, #eef2ff, #faf5ff);
  border-radius: 4px;
}
.detail-head p {
  margin: 6px 0 0;
  font-size: 11px;
  color: var(--yc-muted);
}
.detail-desc {
  margin-bottom: 22px;
}
.section-title {
  font-size: 13px;
  font-weight: 650;
  margin: 20px 0 14px;
}
.timeline {
  padding-left: 4px;
}
@media (max-width: 1100px) {
  .stat-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
