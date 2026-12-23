<template>
  <div class="shop-dashboard yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>店铺运营</h1>
        <p>
          {{ rangeText }}全平台成交
          <b class="head-strong">¥{{ formatAmount(total?.gmv || 0) }}</b>
          ，共 <b>{{ shops.length }}</b> 家店铺
        </p>
      </div>
      <div class="head-actions">
        <el-radio-group v-model="days" size="small" @change="onDaysChange">
          <el-radio-button :value="1">今天</el-radio-button>
          <el-radio-button :value="7">近 7 天</el-radio-button>
          <el-radio-button :value="30">近 30 天</el-radio-button>
        </el-radio-group>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新数据</el-button>
      </div>
    </div>

    <div v-if="loadError" class="yc-card error-card">
      <p>{{ loadError }}</p>
    </div>

    <!-- 汇总：全平台口径，比率按汇总值重算（不是各店平均） -->
    <div class="kpi-grid">
      <div
        v-for="k in kpiCards"
        :key="k.label"
        class="kpi-card"
        :class="{ clickable: k.to }"
        @click="k.to && router.push(k.to)"
      >
        <div class="kpi-top">
          <span class="kpi-label">{{ k.label }}</span>
          <span v-if="k.to" class="kpi-link">去处理 →</span>
        </div>
        <div class="kpi-value" :class="{ warn: k.warn }">{{ k.value }}</div>
        <div class="kpi-sub">{{ k.sub }}</div>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head">
        <h3>店铺排行</h3>
        <span class="rank-hint">按 {{ sortLabel }} 降序 · 点表头可切换排序</span>
      </div>

      <el-table v-loading="loading" :data="sortedRows" class="shop-table" row-key="id">
        <el-table-column label="店铺" min-width="200">
          <template #default="{ row }">
            <div class="shop-cell">
              <span class="shop-name">{{ row.name }}</span>
              <span class="shop-code">{{ row.code }}</span>
              <span v-if="healthTags(row as ShopRow).length" class="tag-row">
                <span
                  v-for="tag in healthTags(row as ShopRow)"
                  :key="tag"
                  class="shop-tag"
                  :class="`tone-${tagTone(tag)}`"
                  >{{ tag }}</span
                >
              </span>
            </div>
          </template>
        </el-table-column>

        <el-table-column min-width="150">
          <template #header>
            <span class="sortable" :class="{ active: sortKey === 'gmv' }" @click="sortBy('gmv')"
              >GMV</span
            >
          </template>
          <template #default="{ row }">
            <div class="gmv-cell">
              <span class="strong">¥{{ formatAmount(row.gmv) }}</span>
              <span v-if="sharePercent(row.gmv, total?.gmv) > 0" class="share-bar"
                ><i :style="{ width: shareWidth(row.gmv, total?.gmv) }"
              /></span>
              <span class="share-text">{{ sharePercent(row.gmv, total?.gmv) }}%</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="净 GMV" min-width="100">
          <template #default="{ row }">¥{{ formatAmount(row.netGmv) }}</template>
        </el-table-column>

        <el-table-column label="退款率" min-width="88">
          <template #default="{ row }">
            <span :class="{ warn: row.refundRate >= 10 }">{{ formatRate(row.refundRate) }}</span>
          </template>
        </el-table-column>

        <el-table-column min-width="88">
          <template #header>
            <span
              class="sortable"
              :class="{ active: sortKey === 'paidOrders' }"
              @click="sortBy('paidOrders')"
              >付款单</span
            >
          </template>
          <template #default="{ row }">{{ row.paidOrders }}</template>
        </el-table-column>

        <el-table-column label="客单价" min-width="92">
          <template #default="{ row }">¥{{ formatAmount(row.aov) }}</template>
        </el-table-column>

        <el-table-column label="新增会员" min-width="88">
          <template #default="{ row }">
            <span :class="{ muted: !row.newMembers }">{{ row.newMembers }}</span>
          </template>
        </el-table-column>

        <el-table-column min-width="92">
          <template #header>
            <span
              class="sortable"
              :class="{ active: sortKey === 'memberTotal' }"
              @click="sortBy('memberTotal')"
              >会员总数</span
            >
          </template>
          <template #default="{ row }">
            <span :class="{ muted: !row.memberTotal }">{{ row.memberTotal }}</span>
          </template>
        </el-table-column>

        <el-table-column label="在售商品" min-width="88">
          <template #default="{ row }">
            <span :class="{ muted: !row.onSaleSpus }">{{ supplyText(row.onSaleSpus) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="待办" min-width="150">
          <template #default="{ row }">
            <span v-if="todoBadges(row as ShopRow).length" class="todo-tags">
              <span v-for="b in todoBadges(row as ShopRow)" :key="b.label" class="todo-tag">
                {{ b.label }} {{ b.count }}
              </span>
            </span>
            <span v-else class="muted">无待办</span>
          </template>
        </el-table-column>

        <template #empty>
          <span class="muted">暂无店铺数据</span>
        </template>
      </el-table>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { adminShopDashboard, type ShopDashboardView } from '../api'
import {
  DASHBOARD_DAYS_KEY,
  formatRate,
  normalizeDays,
  type DashboardDays,
} from '../utils/dashboard'
import { formatAmount } from '../utils/money'
import {
  healthTags,
  sharePercent,
  shareWidth,
  sortRows,
  supplyText,
  tagTone,
  todoBadges,
  type ShopRow,
  type ShopSortKey,
} from '../utils/shopDashboard'

const router = useRouter()
const days = ref<DashboardDays>(normalizeDays(localStorage.getItem(DASHBOARD_DAYS_KEY)))
const loading = ref(false)
const loadError = ref('')
const view = ref<ShopDashboardView | null>(null)
const sortKey = ref<ShopSortKey>('gmv')

const total = computed(() => view.value?.total)
const shops = computed<ShopRow[]>(() => view.value?.shops || [])
const sortedRows = computed(() => sortRows(shops.value, sortKey.value))
const rangeText = computed(() => view.value?.range.label || '近 7 天')

const SORT_LABELS: Record<ShopSortKey, string> = {
  gmv: 'GMV',
  paidOrders: '付款单',
  memberTotal: '会员总数',
}
const sortLabel = computed(() => SORT_LABELS[sortKey.value])

const kpiCards = computed(() => {
  const t = total.value
  return [
    {
      label: '全平台 GMV',
      value: `¥${formatAmount(t?.gmv || 0)}`,
      sub: `净成交 ¥${formatAmount(t?.netGmv || 0)}`,
    },
    {
      label: '退款率',
      value: formatRate(t?.refundRate || 0),
      sub: `退款 ¥${formatAmount(t?.refundAmount || 0)}`,
    },
    {
      label: '付款单',
      value: String(t?.paidOrders || 0),
      sub: `下单 ${t?.orders || 0} 单 · 客单价 ¥${formatAmount(t?.aov || 0)}`,
    },
    {
      label: '新增会员',
      value: String(t?.newMembers || 0),
      sub: `会员总数 ${t?.memberTotal || 0} 人`,
    },
    {
      label: '即将到期店铺',
      value: String(t?.todos?.expiringShops || 0),
      sub: (t?.todos?.expiringShops || 0) > 0 ? '30 天内到期，点击去续期' : '暂无临期店铺',
      to: '/tenants?expiring=true',
      warn: (t?.todos?.expiringShops || 0) > 0,
    },
  ]
})

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    view.value = await adminShopDashboard(days.value)
  } catch (e: any) {
    // 子店管理员直达时后端返回 403 业务码，这里只做展示兜底（正常路径已被路由守卫挡住）
    loadError.value = e?.msg || e?.message || '加载失败'
    view.value = null
    ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
}

function onDaysChange(value: string | number | boolean | undefined) {
  days.value = normalizeDays(value)
  localStorage.setItem(DASHBOARD_DAYS_KEY, String(days.value))
  load()
}

function sortBy(key: ShopSortKey) {
  // 再次点击同一列回到默认的 GMV 顺序
  sortKey.value = sortKey.value === key ? 'gmv' : key
}

onMounted(load)
</script>

<style scoped>
.shop-dashboard {
  padding: 4px 2px;
}

.head-strong {
  color: var(--yc-ink);
  font-weight: 700;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.error-card {
  padding: 16px 20px;
  margin-bottom: 16px;
  color: var(--el-color-danger);
  font-size: 13px;
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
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

.kpi-label {
  font-size: 12px;
  color: var(--yc-muted);
}

.kpi-card.clickable {
  cursor: pointer;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.kpi-card.clickable:hover {
  border-color: #fdba74;
  box-shadow: 0 4px 14px rgb(249 115 22 / 12%);
}

.kpi-link {
  font-size: 11px;
  color: #ea580c;
}

.kpi-value.warn {
  color: #ea580c;
}

.kpi-value {
  margin-top: 6px;
  font-size: 22px;
  font-weight: 750;
  letter-spacing: -0.5px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kpi-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--yc-muted);
}

.rank-hint {
  font-size: 12px;
  color: var(--yc-muted);
}

.shop-table {
  padding: 6px 8px 10px;
}

.shop-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.shop-name {
  font-weight: 600;
}

.shop-code {
  font-size: 12px;
  color: var(--yc-muted);
  font-family: var(--el-font-family-mono, ui-monospace);
}

.tag-row {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
}

.shop-tag {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11px;
  line-height: 17px;
}

.tone-brand {
  background: rgba(64, 158, 255, 0.12);
  color: #2f6bd8;
}

.tone-danger {
  background: rgba(245, 108, 108, 0.14);
  color: #d94a4a;
}

.tone-warn {
  background: rgba(230, 162, 60, 0.16);
  color: #b87817;
}

.tone-muted {
  background: rgba(144, 147, 153, 0.16);
  color: #6b7075;
}

.sortable {
  cursor: pointer;
  user-select: none;
}

.sortable.active {
  color: var(--el-color-primary);
  font-weight: 600;
}

.gmv-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.gmv-cell .strong {
  font-weight: 650;
}

.share-bar {
  display: block;
  height: 4px;
  border-radius: 2px;
  background: rgba(64, 158, 255, 0.14);
  overflow: hidden;
}

.share-bar i {
  display: block;
  height: 100%;
  border-radius: 2px;
  background: linear-gradient(90deg, #6aa9ff, #2f6bd8);
}

.share-text {
  font-size: 11px;
  color: var(--yc-muted);
}

.muted {
  color: var(--yc-muted);
}

.warn {
  color: #d94a4a;
  font-weight: 600;
}

.todo-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.todo-tag {
  padding: 1px 7px;
  border-radius: 6px;
  font-size: 11px;
  background: rgba(230, 162, 60, 0.14);
  color: #b87817;
}

@media (max-width: 1400px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
