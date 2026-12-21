<template>
  <div class="dashboard yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>工作台</h1>
        <p>
          {{ greeting }}，{{ username }}。{{ rangeText }}成交
          <b class="head-strong">¥{{ formatAmount(metrics.gmv) }}</b>
        </p>
      </div>
      <div class="head-actions">
        <el-radio-group v-model="days" size="small" @change="onDaysChange">
          <el-radio-button :value="1">今天</el-radio-button>
          <el-radio-button :value="7">近 7 天</el-radio-button>
          <el-radio-button :value="30">近 30 天</el-radio-button>
        </el-radio-group>
        <span class="today">{{ today }}</span>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新数据</el-button>
      </div>
    </div>

    <!-- 待办：全量累计，点击直达处理页 -->
    <div class="todo-grid">
      <router-link
        v-for="t in todoCards"
        :key="t.label"
        :to="t.to"
        class="todo-card"
        :class="{ zero: t.count === 0 }"
      >
        <span class="todo-icon" :class="t.tone">
          <el-icon><component :is="t.icon" /></el-icon>
        </span>
        <span class="todo-body">
          <span class="todo-count">{{ t.count }}</span>
          <span class="todo-label">{{ t.label }}</span>
        </span>
      </router-link>
    </div>

    <div class="asset-line">
      <span
        >在库商品 <b>{{ productTotal }}</b> 个</span
      >
      <i />
      <span
        >分类 <b>{{ categoryTotal }}</b> 个</span
      >
      <i />
      <span
        >累计订单 <b>{{ overview?.orderTotal || 0 }}</b> 单</span
      >
      <i />
      <span
        >累计交易额 <b>¥{{ formatAmount(overview?.salesAmount || 0) }}</b></span
      >
    </div>

    <!-- KPI：区间口径 + 环比 -->
    <div class="kpi-grid">
      <div v-for="k in kpiCards" :key="k.label" class="kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">{{ k.label }}</span>
          <span v-if="k.change !== undefined" class="kpi-change" :class="changeClass(k.change)">
            {{ changeText(k.change) }}
          </span>
        </div>
        <div class="kpi-value">{{ k.value }}</div>
        <div class="kpi-sub">{{ k.sub }}</div>
      </div>
    </div>

    <div class="chart-grid">
      <!-- GMV 趋势：柱高按 GMV，柱顶显示付款单数 -->
      <div class="yc-card trend-card">
        <div class="yc-card-head">
          <h3>GMV 趋势</h3>
          <span class="card-meta">按支付时间统计 · 柱顶为当日付款单数</span>
        </div>
        <div class="yc-card-body">
          <div class="bars-scroll">
            <div class="bars" :class="{ single: days === 1 }" :style="{ minWidth: barsMinWidth }">
              <div
                v-for="d in trendPoints"
                :key="d.date"
                class="bar-col"
                :title="`${d.date} 付款 ${d.orders} 单 · ¥${formatAmount(d.gmv)}`"
              >
                <span class="bar-value">{{ d.orders }}</span>
                <div class="bar-track">
                  <div class="bar-fill" :style="{ height: d.height }" />
                </div>
                <span class="bar-label">{{ d.label }}</span>
              </div>
            </div>
          </div>
          <div v-if="metrics.paidOrders === 0" class="empty-hint">所选区间还没有已付款订单</div>
        </div>
      </div>

      <!-- 订单状态分布 -->
      <div class="yc-card dist-card">
        <div class="yc-card-head">
          <h3>订单状态分布</h3>
          <span class="card-meta">累计 {{ overview?.orderTotal || 0 }} 单</span>
        </div>
        <div class="yc-card-body">
          <div v-for="s in distribution" :key="s.label" class="dist-row">
            <div class="dist-top">
              <span><i class="yc-dot" :class="s.dot" />{{ s.label }}</span>
              <strong>{{ s.count }}</strong>
            </div>
            <div class="dist-track">
              <div class="dist-fill" :class="s.dot" :style="{ width: s.percent }" />
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="lower-grid">
      <!-- 热销 Top 5 -->
      <div class="yc-card">
        <div class="yc-card-head">
          <h3>热销 Top 5</h3>
          <span class="card-meta">按已付款件数</span>
        </div>
        <div class="yc-card-body">
          <div v-if="hotProducts.length === 0" class="empty-hint">{{ rangeText }}还没有成交</div>
          <ul v-else class="rank-list">
            <li v-for="(p, i) in hotProducts" :key="p.spuId">
              <span class="rank-no" :class="rankClass(i)">{{ i + 1 }}</span>
              <span class="rank-name" :title="p.spuName">{{ p.spuName }}</span>
              <span class="rank-qty">{{ p.quantity }} 件</span>
              <span class="rank-amount">¥{{ formatAmount(p.amount) }}</span>
            </li>
          </ul>
        </div>
      </div>

      <!-- 低库存 -->
      <div class="yc-card">
        <div class="yc-card-head">
          <h3>低库存</h3>
          <span class="card-meta">可售 ≤ {{ lowStockThreshold }} 的 SKU</span>
        </div>
        <div class="yc-card-body">
          <div v-if="lowStock.length === 0" class="empty-hint">库存都健康</div>
          <ul v-else class="stock-list">
            <li v-for="s in lowStock" :key="s.skuId">
              <span class="stock-main">
                <b :title="s.skuName">{{ s.skuName }}</b>
                <small :title="s.spuName">{{ s.spuName }}</small>
              </span>
              <span class="stock-badge" :class="stockClass(s.available)">剩 {{ s.available }}</span>
              <span class="stock-locked">锁 {{ s.locked }}</span>
            </li>
          </ul>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Refresh, Box, ChatDotRound, Clock, Money, Wallet, Warning } from '@element-plus/icons-vue'
import { adminDashboard, api, currentUsername, type DashboardOverview } from '../api'
import { formatAmount } from '../utils/money'
import { ORDER_STATUS_DOT, ORDER_STATUS_TEXT } from '../utils/orderStatus'
import {
  DASHBOARD_DAYS_KEY,
  changeClass,
  changeText,
  dayLabel,
  formatRate,
  normalizeDays,
  rankClass,
  stockClass,
  trendBarHeight,
  type DashboardDays,
} from '../utils/dashboard'

/** 与后端 `yichen.mall.dashboard.low-stock-threshold` 默认值保持一致，仅用于文案。 */
const lowStockThreshold = 10

const username = currentUsername()
const loading = ref(false)
const days = ref<DashboardDays>(normalizeDays(localStorage.getItem(DASHBOARD_DAYS_KEY)))
const overview = ref<DashboardOverview | null>(null)
const productTotal = ref(0)
const categoryTotal = ref(0)

const metrics = computed(() => overview.value?.metrics ?? emptyMetrics())

const todayKey = computed(() => {
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
})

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

const rangeText = computed(() => (days.value === 1 ? '今天' : `近 ${days.value} 天`))
const hotProducts = computed(() => overview.value?.hotProducts ?? [])
const lowStock = computed(() => overview.value?.lowStock ?? [])
const barsMinWidth = computed(() => (days.value === 30 ? '900px' : '100%'))

const trendPoints = computed(() => {
  const points = overview.value?.trend ?? []
  const max = Math.max(1, ...points.map(p => Number(p.gmv) || 0))
  // 30 天时列宽不足，隔 3 天标一次日期，其余靠 hover 提示
  const step = points.length > 14 ? 3 : 1
  return points.map((p, i) => ({
    date: p.date,
    orders: p.orders,
    gmv: Number(p.gmv) || 0,
    label: i % step === 0 || i === points.length - 1 ? dayLabel(p.date, todayKey.value) : '',
    height: trendBarHeight(p.gmv, max),
  }))
})

const kpiCards = computed(() => {
  const m = metrics.value
  const compare = m.compare || { gmv: null, netGmv: null, paidOrders: null, aov: null }
  return [
    {
      label: 'GMV',
      value: `¥${formatAmount(m.gmv)}`,
      sub: `净 GMV ¥${formatAmount(m.netGmv)}`,
      change: compare.gmv,
    },
    {
      label: '付款订单',
      value: `${m.paidOrders}`,
      sub: `区间下单 ${m.orders} 单`,
      change: compare.paidOrders,
    },
    {
      label: '客单价',
      value: `¥${formatAmount(m.aov)}`,
      sub: 'GMV / 付款单数',
      change: compare.aov,
    },
    {
      label: '支付转化率',
      value: formatRate(m.payRate),
      sub: '付款单数 / 下单数',
      change: undefined,
    },
    {
      label: '退款率',
      value: formatRate(m.refundRate),
      sub: `退款 ¥${formatAmount(m.refundAmount)}`,
      change: undefined,
    },
    {
      label: '新增会员',
      value: `${m.newMembers}`,
      sub: `收藏 ${m.favorites} · 浏览 ${m.viewUsers} 人`,
      change: undefined,
    },
  ]
})

const todoCards = computed(() => {
  const t = overview.value?.todos
  return [
    { label: '待发货', count: t?.pendingShip ?? 0, to: '/orders', icon: Clock, tone: 'indigo' },
    { label: '待审退款', count: t?.pendingRefund ?? 0, to: '/refunds', icon: Money, tone: 'rose' },
    { label: '待补发', count: t?.pendingReship ?? 0, to: '/refunds', icon: Box, tone: 'purple' },
    {
      label: '待买家补款',
      count: t?.pendingDiffPay ?? 0,
      to: '/refunds',
      icon: Wallet,
      tone: 'amber',
    },
    {
      label: '待回复评价',
      count: t?.pendingReplyComments ?? 0,
      // 直达评价页「仅待回复」筛选
      to: { path: '/comments', query: { replied: 'no' } },
      icon: ChatDotRound,
      tone: 'sky',
    },
    {
      label: '低库存 SKU',
      count: t?.lowStockCount ?? 0,
      to: '/products',
      icon: Warning,
      tone: 'orange',
    },
  ]
})

const distribution = computed(() => {
  const counts = overview.value?.statusCounts || {}
  const total = Math.max(1, Number(overview.value?.orderTotal || 0))
  return [0, 1, 2, 3, 4, 5, 6].map(s => {
    const count = Number(counts[String(s)] || 0)
    return {
      label: ORDER_STATUS_TEXT[s],
      count,
      dot: ORDER_STATUS_DOT[s],
      percent: Math.round((count / total) * 100) + '%',
    }
  })
})

function emptyMetrics(): DashboardOverview['metrics'] {
  return {
    gmv: 0,
    netGmv: 0,
    orders: 0,
    paidOrders: 0,
    aov: 0,
    payRate: 0,
    refundAmount: 0,
    refundRate: 0,
    newMembers: 0,
    favorites: 0,
    viewUsers: 0,
    compare: { gmv: null, netGmv: null, paidOrders: null, aov: null },
  }
}

function countCategories(nodes: any[]): number {
  return nodes.reduce((sum, n) => sum + 1 + countCategories(n.children || []), 0)
}

async function load() {
  loading.value = true
  try {
    const [data, spus, cats] = await Promise.all([
      adminDashboard(days.value),
      api.get('/admin/spus', { params: { pageNo: 1, pageSize: 1 } }) as Promise<any>,
      api.get('/admin/categories/tree') as Promise<any>,
    ])
    overview.value = data
    productTotal.value = Number(spus.total || 0)
    categoryTotal.value = countCategories(cats || [])
  } finally {
    loading.value = false
  }
}

function onDaysChange(value: string | number | boolean | undefined) {
  days.value = normalizeDays(value)
  localStorage.setItem(DASHBOARD_DAYS_KEY, String(days.value))
  load()
}

onMounted(load)
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 14px;
}
.head-strong {
  color: #4f46e5;
}
.today {
  font-size: 12px;
  color: var(--yc-muted);
}

/* 待办条 */
.todo-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 12px;
}
.todo-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 13px 15px;
  border: 1px solid var(--yc-border);
  border-radius: 12px;
  background: #fff;
  text-decoration: none;
  color: inherit;
  box-shadow: var(--yc-shadow);
  transition:
    transform 0.16s ease,
    border-color 0.16s ease;
}
.todo-card:hover {
  transform: translateY(-1px);
  border-color: #c7d2fe;
}
.todo-card.zero {
  opacity: 0.62;
}
.todo-icon {
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  font-size: 16px;
  flex-shrink: 0;
}
.todo-icon.indigo {
  background: #eef2ff;
  color: #4f46e5;
}
.todo-icon.rose {
  background: #fff1f2;
  color: #e11d48;
}
.todo-icon.purple {
  background: #f5f3ff;
  color: #7c3aed;
}
.todo-icon.amber {
  background: #fffbeb;
  color: #d97706;
}
.todo-icon.orange {
  background: #fff7ed;
  color: #ea580c;
}
.todo-icon.sky {
  background: #ecfeff;
  color: #0891b2;
}
.todo-body {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}
.todo-count {
  font-size: 20px;
  font-weight: 750;
  letter-spacing: -0.4px;
  line-height: 1.1;
}
.todo-label {
  font-size: 11px;
  color: var(--yc-muted);
  white-space: nowrap;
}

/* 资产行 */
.asset-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 16px;
  font-size: 12px;
  color: var(--yc-muted);
}
.asset-line b {
  color: var(--yc-ink);
  font-weight: 650;
}
.asset-line i {
  width: 1px;
  height: 11px;
  background: var(--yc-border);
}

/* KPI */
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 18px;
}
.kpi-card {
  padding: 15px 16px;
  background: #fff;
  border: 1px solid var(--yc-border);
  border-radius: 13px;
  box-shadow: var(--yc-shadow);
}
.kpi-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 7px;
}
.kpi-label {
  font-size: 12px;
  color: var(--yc-muted);
  white-space: nowrap;
}
.kpi-change {
  font-size: 11px;
  font-weight: 650;
  padding: 1px 5px;
  border-radius: 5px;
}
.kpi-change.up {
  color: #047857;
  background: #d1fae5;
}
.kpi-change.down {
  color: #b91c1c;
  background: #fee2e2;
}
.kpi-change.flat {
  color: #6b7280;
  background: #f3f4f6;
}
.kpi-value {
  font-size: 22px;
  font-weight: 750;
  letter-spacing: -0.5px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.kpi-sub {
  margin-top: 4px;
  font-size: 11px;
  color: #a1a7b5;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 图表 */
.chart-grid {
  display: grid;
  grid-template-columns: 1.55fr 1fr;
  gap: 18px;
  margin-bottom: 18px;
}
/* 30 天柱状图靠内部横向滚动，卡片本身不能被 min-content 撑宽 */
.chart-grid > .yc-card {
  min-width: 0;
}
.trend-card {
  display: flex;
  flex-direction: column;
}
.trend-card :deep(.yc-card-body) {
  flex: 1;
  display: flex;
  flex-direction: column;
}
.card-meta {
  font-size: 11px;
  color: #9ca3af;
}
.bars-scroll {
  flex: 1;
  display: flex;
  overflow-x: auto;
  padding-bottom: 4px;
}
.bars {
  display: flex;
  align-items: flex-end;
  justify-content: space-around;
  flex: 1;
  min-height: 190px;
  gap: 8px;
}
/* 今天只有一个数据点：柱体放宽，避免一根细柱漂在中间 */
.bars.single .bar-track {
  max-width: 112px;
}
.bar-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  flex: 1;
  height: 100%;
  min-width: 14px;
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
  white-space: nowrap;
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
.dist-fill.rose {
  background: #f43f5e;
}

/* 底部两列 */
.lower-grid {
  display: grid;
  grid-template-columns: 1.2fr 1fr;
  gap: 18px;
}
.rank-list,
.stock-list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.rank-list li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px dashed #f1f2f7;
  font-size: 13px;
}
.rank-list li:last-child,
.stock-list li:last-child {
  border-bottom: none;
}
.rank-no {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 7px;
  font-size: 11px;
  font-weight: 700;
  color: #6b7280;
  background: #f3f4f6;
  flex-shrink: 0;
}
.rank-no.gold {
  color: #92400e;
  background: #fef3c7;
}
.rank-no.silver {
  color: #475569;
  background: #e2e8f0;
}
.rank-no.bronze {
  color: #9a3412;
  background: #ffedd5;
}
.rank-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rank-qty {
  font-size: 12px;
  color: var(--yc-muted);
  white-space: nowrap;
}
.rank-amount {
  width: 92px;
  text-align: right;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}
.stock-list li {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px dashed #f1f2f7;
}
.stock-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;
}
.stock-main b {
  font-size: 13px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stock-main small {
  font-size: 11px;
  color: #9ca3af;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stock-badge {
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 650;
  white-space: nowrap;
}
.stock-badge.out {
  color: #b91c1c;
  background: #fee2e2;
}
.stock-badge.low {
  color: #b45309;
  background: #fef3c7;
}
.stock-badge.warn {
  color: #92400e;
  background: #fffbeb;
}
.stock-locked {
  font-size: 11px;
  color: #9ca3af;
  width: 44px;
  text-align: right;
  white-space: nowrap;
}
.empty-hint {
  padding: 26px;
  text-align: center;
  color: #9ca3af;
  font-size: 13px;
}

@media (max-width: 1400px) {
  .kpi-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 1200px) {
  .todo-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .chart-grid,
  .lower-grid {
    grid-template-columns: 1fr;
  }
}
</style>
