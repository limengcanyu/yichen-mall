<template>
  <div class="dashboard yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>工作台</h1>
        <p>{{ greeting }}，{{ username }}。这里是店铺今日概览。</p>
      </div>
      <div class="head-actions">
        <span class="today">{{ today }}</span>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新数据</el-button>
      </div>
    </div>

    <!-- 统计卡片 -->
    <div class="stat-grid">
      <div v-for="s in stats" :key="s.label" class="stat-card" :style="{ '--stat-color': s.color }">
        <div class="stat-icon">
          <el-icon><component :is="s.icon" /></el-icon>
        </div>
        <div class="stat-info">
          <span class="stat-label">{{ s.label }}</span>
          <strong class="stat-value">{{ s.value }}</strong>
          <span class="stat-hint">{{ s.hint }}</span>
        </div>
      </div>
    </div>

    <div class="chart-grid">
      <!-- 订单趋势 -->
      <div class="yc-card trend-card">
        <div class="yc-card-head">
          <h3>近 7 天订单趋势</h3>
          <span class="card-meta">按订单创建时间统计</span>
        </div>
        <div class="yc-card-body">
          <div class="bars">
            <div v-for="d in trend" :key="d.date" class="bar-col">
              <span class="bar-value">{{ d.count }}</span>
              <div class="bar-track">
                <div class="bar-fill" :style="{ height: barHeight(d.count) }" />
              </div>
              <span class="bar-label">{{ d.label }}</span>
            </div>
          </div>
        </div>
      </div>

      <!-- 订单状态分布 -->
      <div class="yc-card dist-card">
        <div class="yc-card-head">
          <h3>订单状态分布</h3>
          <span class="card-meta">最近 {{ orderRecords.length }} 单</span>
        </div>
        <div class="yc-card-body">
          <div v-for="s in distribution" :key="s.label" class="dist-row">
            <div class="dist-top">
              <span><i class="yc-dot" :class="s.dot" />{{ s.label }}</span>
              <strong>{{ s.count }}</strong>
            </div>
            <div class="dist-track">
              <div class="dist-fill" :class="s.dot" :style="{ width: percent(s.count) }" />
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="chart-grid lower">
      <!-- 最近订单 -->
      <div class="yc-card recent-card">
        <div class="yc-card-head">
          <h3>最近订单</h3>
          <router-link to="/orders" class="more-link">查看全部 →</router-link>
        </div>
        <el-table v-loading="loading" :data="recentOrders" size="small">
          <el-table-column prop="orderNo" label="订单号" min-width="180">
            <template #default="{ row }"
              ><span class="yc-mono">{{ row.orderNo }}</span></template
            >
          </el-table-column>
          <el-table-column prop="payAmount" label="金额(¥)" width="100" />
          <el-table-column label="状态" width="100">
            <template #default="{ row }"
              ><span class="status-pill" :class="statusClass(row.status)">{{
                statusLabel[row.status]
              }}</span></template
            >
          </el-table-column>
          <el-table-column prop="createdAt" label="创建时间" min-width="160" />
        </el-table>
        <div v-if="!loading && recentOrders.length === 0" class="empty-hint">
          暂无订单，去下一单吧
        </div>
      </div>

      <!-- 快捷操作 -->
      <div class="yc-card quick-card">
        <div class="yc-card-head"><h3>快捷操作</h3></div>
        <div class="yc-card-body quick-body">
          <router-link to="/products" class="quick-item">
            <span class="quick-icon indigo"
              ><el-icon><Plus /></el-icon
            ></span>
            <span><b>新增商品</b><small>创建 SPU 与 SKU 规格</small></span>
          </router-link>
          <router-link to="/categories" class="quick-item">
            <span class="quick-icon amber"
              ><el-icon><FolderOpened /></el-icon
            ></span>
            <span><b>管理分类</b><small>整理商品类目结构</small></span>
          </router-link>
          <router-link to="/orders" class="quick-item">
            <span class="quick-icon emerald"
              ><el-icon><Tickets /></el-icon
            ></span>
            <span><b>处理订单</b><small>发货与售后跟进</small></span>
          </router-link>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  Refresh,
  Plus,
  FolderOpened,
  Tickets,
  Box,
  Money,
  Clock,
  Goods,
} from '@element-plus/icons-vue'
import { api, currentUsername } from '../api'

const username = currentUsername()
const loading = ref(false)
const stats = ref<any[]>([])
const trend = ref<any[]>([])
const orderRecords = ref<any[]>([])
const productTotal = ref(0)
const categoryTotal = ref(0)
const pendingShip = ref(0)
const salesAmount = ref(0)

const statusLabel: Record<number, string> = {
  0: '待支付',
  1: '已支付',
  2: '已发货',
  3: '已完成',
  4: '已取消',
}
const recentOrders = computed(() => orderRecords.value.slice(0, 5))

const today = new Date().toLocaleDateString('zh-CN', {
  year: 'numeric',
  month: 'long',
  day: 'numeric',
  weekday: 'long',
})
const greeting = computed(() => {
  const h = new Date().getHours()
  return h < 6 ? '夜深了' : h < 11 ? '早上好' : h < 14 ? '中午好' : h < 18 ? '下午好' : '晚上好'
})

function statusClass(s: number) {
  return (
    ({ 0: 'amber', 1: 'blue', 2: 'purple', 3: 'green', 4: 'gray' } as Record<number, string>)[s] ||
    'gray'
  )
}

function countCategories(nodes: any[]): number {
  return nodes.reduce((sum, n) => sum + 1 + countCategories(n.children || []), 0)
}

function barHeight(count: number) {
  const max = Math.max(1, ...trend.value.map(d => d.count))
  return Math.max(6, Math.round((count / max) * 100)) + '%'
}

function percent(count: number) {
  const total = Math.max(1, orderRecords.value.length)
  return Math.round((count / total) * 100) + '%'
}

const distribution = computed(() => {
  const counts = [0, 1, 2, 3, 4].map(s => orderRecords.value.filter(o => o.status === s).length)
  return [
    { label: '待支付', count: counts[0], dot: 'amber' },
    { label: '已支付', count: counts[1], dot: 'blue' },
    { label: '已发货', count: counts[2], dot: 'purple' },
    { label: '已完成', count: counts[3], dot: 'green' },
    { label: '已取消', count: counts[4], dot: 'gray' },
  ]
})

async function load() {
  loading.value = true
  try {
    const [spus, cats, toShip, orders] = await Promise.all([
      api.get('/admin/spus', { params: { pageNo: 1, pageSize: 1 } }) as Promise<any>,
      api.get('/admin/categories/tree') as Promise<any>,
      api.get('/admin/orders', { params: { pageNo: 1, pageSize: 1, status: 1 } }) as Promise<any>,
      api.get('/admin/orders', { params: { pageNo: 1, pageSize: 100 } }) as Promise<any>,
    ])
    productTotal.value = Number(spus.total || 0)
    categoryTotal.value = countCategories(cats || [])
    pendingShip.value = Number(toShip.total || 0)
    orderRecords.value = orders.records || []
    salesAmount.value = orderRecords.value
      .filter(o => o.status >= 1 && o.status <= 3)
      .reduce((sum, o) => sum + Number(o.payAmount || 0), 0)

    stats.value = [
      {
        label: '商品总数',
        value: productTotal.value,
        hint: '在库商品 SPU',
        icon: Goods,
        color: '#4f46e5',
      },
      {
        label: '分类总数',
        value: categoryTotal.value,
        hint: '含所有层级',
        icon: Box,
        color: '#f59e0b',
      },
      {
        label: '待发货订单',
        value: pendingShip.value,
        hint: '需尽快处理',
        icon: Clock,
        color: '#8b5cf6',
      },
      {
        label: '累计交易额',
        value: '¥' + salesAmount.value.toLocaleString('zh-CN', { maximumFractionDigits: 2 }),
        hint: '最近 100 单统计',
        icon: Money,
        color: '#10b981',
      },
    ]

    // 近 7 天趋势（按 createdAt 日期分组）
    const days: { date: string; label: string; count: number }[] = []
    for (let i = 6; i >= 0; i--) {
      const d = new Date()
      d.setDate(d.getDate() - i)
      const key = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
      days.push({
        date: key,
        label: i === 0 ? '今天' : `${d.getMonth() + 1}/${d.getDate()}`,
        count: 0,
      })
    }
    for (const o of orderRecords.value) {
      const hit = days.find(d => d.date === String(o.createdAt || '').slice(0, 10))
      if (hit) hit.count++
    }
    trend.value = days
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 14px;
}
.today {
  font-size: 12px;
  color: var(--yc-muted);
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 18px;
}
.stat-card {
  display: flex;
  align-items: center;
  gap: 15px;
  padding: 20px;
  background: #fff;
  border: 1px solid var(--yc-border);
  border-radius: 14px;
  box-shadow: var(--yc-shadow);
  transition:
    transform 0.18s ease,
    box-shadow 0.18s ease;
}
.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 12px 28px rgba(16, 24, 40, 0.09);
}
.stat-icon {
  display: grid;
  place-items: center;
  width: 50px;
  height: 50px;
  flex-shrink: 0;
  border-radius: 13px;
  font-size: 22px;
  color: var(--stat-color);
  background: color-mix(in srgb, var(--stat-color) 12%, white);
}
.stat-info {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.stat-label {
  font-size: 12px;
  color: var(--yc-muted);
}
.stat-value {
  font-size: 24px;
  font-weight: 750;
  letter-spacing: -0.5px;
  white-space: nowrap;
}
.stat-hint {
  font-size: 11px;
  color: #a1a7b5;
}

.chart-grid {
  display: grid;
  grid-template-columns: 1.25fr 1fr;
  gap: 18px;
  margin-bottom: 18px;
}
.chart-grid.lower {
  grid-template-columns: 1.6fr 1fr;
}
.card-meta {
  font-size: 11px;
  color: #9ca3af;
}

.bars {
  display: flex;
  align-items: flex-end;
  justify-content: space-around;
  height: 190px;
  gap: 12px;
}
.bar-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  flex: 1;
  height: 100%;
}
.bar-value {
  font-size: 11px;
  color: #6b7280;
  margin-bottom: 5px;
  font-weight: 600;
}
.bar-track {
  width: 100%;
  max-width: 44px;
  flex: 1;
  display: flex;
  align-items: flex-end;
  background: #f5f6fa;
  border-radius: 8px 8px 4px 4px;
  overflow: hidden;
}
.bar-fill {
  width: 100%;
  border-radius: 8px 8px 4px 4px;
  background: linear-gradient(180deg, #818cf8, #4f46e5);
  transition: height 0.5s ease;
}
.bar-label {
  margin-top: 9px;
  font-size: 11px;
  color: #9ca3af;
}

.dist-row {
  margin-bottom: 17px;
}
.dist-row:last-child {
  margin-bottom: 0;
}
.dist-top {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  margin-bottom: 7px;
}
.dist-top strong {
  font-size: 12px;
}
.dist-track {
  height: 7px;
  border-radius: 99px;
  background: #f1f2f7;
  overflow: hidden;
}
.dist-fill {
  height: 100%;
  border-radius: 99px;
  transition: width 0.5s ease;
}
.dist-fill.green {
  background: #10b981;
}
.dist-fill.blue,
.dist-fill.primary {
  background: #3b82f6;
}
.dist-fill.purple {
  background: #8b5cf6;
}
.dist-fill.amber {
  background: #f59e0b;
}
.dist-fill.gray {
  background: #9ca3af;
}

.status-pill {
  display: inline-flex;
  align-items: center;
  padding: 3px 9px;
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

.more-link {
  color: #4f46e5;
  font-size: 12px;
  text-decoration: none;
  font-weight: 600;
}
.more-link:hover {
  text-decoration: underline;
}
.empty-hint {
  padding: 30px;
  text-align: center;
  color: #9ca3af;
  font-size: 13px;
}

.quick-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.quick-item {
  display: flex;
  align-items: center;
  gap: 13px;
  padding: 13px 14px;
  border: 1px solid var(--yc-border);
  border-radius: 11px;
  text-decoration: none;
  color: var(--yc-ink);
  transition: all 0.18s ease;
}
.quick-item:hover {
  border-color: #c7d2fe;
  background: #fafaff;
  transform: translateX(3px);
}
.quick-item span:last-child {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.quick-item b {
  font-size: 13px;
}
.quick-item small {
  font-size: 11px;
  color: #9ca3af;
}
.quick-icon {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border-radius: 10px;
  font-size: 17px;
  flex-shrink: 0;
}
.quick-icon.indigo {
  background: #eef2ff;
  color: #4f46e5;
}
.quick-icon.amber {
  background: #fffbeb;
  color: #d97706;
}
.quick-icon.emerald {
  background: #ecfdf5;
  color: #059669;
}

@media (max-width: 1200px) {
  .stat-grid {
    grid-template-columns: repeat(2, 1fr);
  }
  .chart-grid,
  .chart-grid.lower {
    grid-template-columns: 1fr;
  }
}
</style>
