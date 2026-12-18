<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>退款审核</h1>
        <p>整单退款：同意即原路退款并回补库存，拒绝需填理由并归还订单到申请前状态</p>
      </div>
      <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
    </div>

    <!-- 概览 -->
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
            <el-radio-button :value="-1">全部</el-radio-button>
            <el-radio-button :value="0">待审核</el-radio-button>
            <el-radio-button :value="1">已退款</el-radio-button>
            <el-radio-button :value="2">已拒绝</el-radio-button>
            <el-radio-button :value="3">已撤销</el-radio-button>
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
        <el-table v-loading="loading" :data="records" row-key="id">
          <el-table-column label="退款单" min-width="200">
            <template #default="{ row }">
              <div class="cell-stack">
                <span class="yc-mono strong">{{ row.refundNo }}</span>
                <small>订单 {{ row.orderNo }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="退款金额" width="120">
            <template #default="{ row }"
              ><strong class="amount">¥{{ formatAmount(row.amount) }}</strong></template
            >
          </el-table-column>
          <el-table-column label="原因" min-width="180">
            <template #default="{ row }">
              <div class="cell-stack">
                <span>{{ row.reason }}</span>
                <small v-if="row.description" class="clamp">{{ row.description }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span class="status-pill" :class="refundStatusDot(row.status)">
                <i class="yc-dot" :class="refundStatusDot(row.status)" />{{
                  refundStatusText(row.status)
                }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="申请时间" min-width="165">
            <template #default="{ row }"
              ><span class="muted">{{ dt(row.applyTime) }}</span></template
            >
          </el-table-column>
          <el-table-column label="审核人" width="110">
            <template #default="{ row }">
              <span class="operator">{{ row.operator || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="230" align="right">
            <template #default="{ row }">
              <el-button link type="primary" :icon="View" @click="openDetail(row)">详情</el-button>
              <template v-if="canAuditRefund(row.status)">
                <el-button link type="success" :icon="CircleCheck" @click="doApprove(row)"
                  >同意</el-button
                >
                <el-button link type="danger" :icon="CircleClose" @click="doReject(row)"
                  >拒绝</el-button
                >
              </template>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!loading && records.length === 0" class="empty-state">
          <el-icon><Tickets /></el-icon>
          <p>该状态下暂无退款单</p>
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

    <!-- 退款单详情 -->
    <el-drawer v-model="detailVisible" title="退款单详情" size="480px">
      <template v-if="detail">
        <div class="detail-head">
          <div>
            <span class="yc-mono strong">{{ detail.refundNo }}</span>
            <p>订单 {{ detail.orderNo }}</p>
          </div>
          <span class="status-pill" :class="refundStatusDot(detail.status)">
            <i class="yc-dot" :class="refundStatusDot(detail.status)" />{{
              refundStatusText(detail.status)
            }}
          </span>
        </div>
        <el-descriptions :column="1" border class="detail-desc">
          <el-descriptions-item label="退款金额">
            <strong class="amount">¥{{ formatAmount(detail.amount) }}</strong>
          </el-descriptions-item>
          <el-descriptions-item label="退款原因">{{ detail.reason }}</el-descriptions-item>
          <el-descriptions-item label="补充说明">
            {{ detail.description || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="申请前订单状态">
            {{ orderStatusText(detail.orderStatusBefore) }}
          </el-descriptions-item>
          <el-descriptions-item label="申请时间">{{ dt(detail.applyTime) }}</el-descriptions-item>
          <el-descriptions-item label="审核时间">{{ dt(detail.auditTime) }}</el-descriptions-item>
          <el-descriptions-item label="到账时间">{{ dt(detail.refundTime) }}</el-descriptions-item>
          <el-descriptions-item label="退款渠道">
            {{ detail.channel || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="渠道退款号">
            <span class="yc-mono">{{ detail.channelRefundNo || '—' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="审核人">{{ detail.operator || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.rejectReason" label="拒绝理由">
            {{ detail.rejectReason }}
          </el-descriptions-item>
        </el-descriptions>

        <div class="drawer-actions">
          <el-button
            v-if="canAuditRefund(detail.status)"
            type="success"
            :icon="CircleCheck"
            @click="doApprove(detail)"
            >同意退款</el-button
          >
          <el-button
            v-if="canAuditRefund(detail.status)"
            type="danger"
            plain
            :icon="CircleClose"
            @click="doReject(detail)"
            >拒绝退款</el-button
          >
          <el-button
            v-if="detail.orderNo"
            link
            type="primary"
            @click="router.push({ path: '/orders', query: { orderNo: detail.orderNo } })"
            >查看订单</el-button
          >
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Refresh,
  Search,
  View,
  Tickets,
  CircleCheck,
  CircleClose,
  Wallet,
  Files,
  Checked,
} from '@element-plus/icons-vue'
import { api } from '../api'
import { formatAmount } from '../utils/money'
import { orderStatusText } from '../utils/orderStatus'
import { canAuditRefund, refundStatusDot, refundStatusText } from '../utils/refundStatus'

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

async function countOf(status?: number) {
  const res: any = await api.get('/admin/refunds', {
    params: { pageNo: 1, pageSize: 1, status },
  })
  return Number(res.total || 0)
}

function setFilter(status?: number) {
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

function doSearch() {
  query.pageNo = 1
  load()
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/refunds', {
      params: {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        status: query.status,
        orderNo: query.orderNo.trim() || undefined,
      },
    })
    records.value = data.records || []
    total.value = Number(data.total || 0)

    const counts = await Promise.all([countOf(), countOf(0), countOf(1), countOf(2), countOf(3)])
    overview.value = [
      { label: '全部退款', value: counts[0], color: '#4f46e5', icon: Files, status: undefined },
      { label: '待审核', value: counts[1], color: '#f59e0b', icon: Wallet, status: 0 },
      { label: '已退款', value: counts[2], color: '#10b981', icon: Checked, status: 1 },
      { label: '已拒绝', value: counts[3], color: '#f43f5e', icon: CircleClose, status: 2 },
    ]
  } finally {
    loading.value = false
  }
}

/** 后端返回 ISO 时间串（2026-12-18T14:08:15），列表里换成空格分隔更易读。 */
function dt(v: unknown) {
  if (v === null || v === undefined || v === '') return '—'
  return String(v).replace('T', ' ')
}

function openDetail(row: any) {
  detail.value = row
  detailVisible.value = true
}

async function doApprove(row: any) {
  await ElMessageBox.confirm(
    `同意退款 ¥${formatAmount(row.amount)}？资金将原路退回，商品库存自动回补。`,
    '同意退款',
    { type: 'warning', confirmButtonText: '确认退款', cancelButtonText: '再想想' },
  )
  await api.post(`/admin/refunds/${row.id}/approve`)
  ElMessage.success('退款已完成')
  detailVisible.value = false
  await load()
}

async function doReject(row: any) {
  const { value } = await ElMessageBox.prompt('请填写拒绝理由，买家可在订单详情看到', '拒绝退款', {
    type: 'warning',
    confirmButtonText: '确认拒绝',
    cancelButtonText: '取消',
    inputType: 'textarea',
    inputPlaceholder: '例如：商品已拆封使用，不符合退款条件',
    inputValidator: (v: string) => {
      const text = (v || '').trim()
      if (!text) return '拒绝理由不能为空'
      if (text.length > 200) return '拒绝理由不超过 200 字'
      return true
    },
  })
  await api.post(`/admin/refunds/${row.id}/reject`, { rejectReason: value.trim() })
  ElMessage.success('已拒绝退款')
  detailVisible.value = false
  await load()
}

onMounted(load)
</script>

<style scoped>
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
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
  font-size: 12px;
  color: var(--yc-muted);
}
.stat-box strong {
  font-size: 21px;
  font-variant-numeric: tabular-nums;
  color: #111827;
}
.order-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 14px;
}
.order-search {
  width: 220px;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
  white-space: nowrap;
}
.table-body {
  padding: 4px 20px 20px;
}
.cell-stack {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.cell-stack small {
  font-size: 11px;
  color: #9ca3af;
}
.cell-stack .clamp {
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.strong {
  font-weight: 650;
  color: #111827;
}
.amount {
  color: #dc2626;
  font-variant-numeric: tabular-nums;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.operator {
  font-family: var(--yc-mono-font, ui-monospace, monospace);
  font-size: 12px;
  color: #6b7280;
  white-space: nowrap;
}
.status-tabs {
  overflow-x: auto;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 18px;
}
.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}
.detail-head p {
  margin: 4px 0 0;
  font-size: 12px;
  color: #9ca3af;
}
.detail-desc :deep(.el-descriptions__label) {
  width: 120px;
  color: #6b7280;
}
.drawer-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 20px;
}
</style>
