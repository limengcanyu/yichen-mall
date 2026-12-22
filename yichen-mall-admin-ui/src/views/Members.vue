<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>会员</h1>
        <p>
          等级与积分都在交易域：等级按成长值现算（不落库），积分账户一人一行。
          这里只读，发积分靠会员真实下单支付，避免运营手改造成账实不符
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head filter-head">
        <div class="filter-left">
          <el-input
            v-model="query.keyword"
            placeholder="手机号或昵称"
            clearable
            class="search"
            :prefix-icon="Search"
            @keyup.enter="reload"
            @clear="reload"
          />
          <el-select
            v-model="query.levelCode"
            placeholder="全部等级"
            clearable
            class="level-select"
            @change="reload"
          >
            <el-option
              v-for="option in levelOpts"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
          <span class="muted">共 {{ total }} 位会员</span>
        </div>
        <div class="filter-right">
          <span class="legend-item"><i class="dot on" />积分随支付发放</span>
          <span class="legend-item"><i class="dot lock" />冻结＝未支付订单占用</span>
        </div>
      </div>
      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="id"
          empty-text="没有符合条件的会员"
          @row-click="openDetail"
        >
          <el-table-column label="会员" min-width="200">
            <template #default="{ row }">
              <div class="member-cell">
                <el-avatar :size="30" :src="row.avatar || undefined">{{
                  (row.nickname || '会').slice(0, 1)
                }}</el-avatar>
                <div class="member-meta">
                  <strong>{{ row.nickname || '未命名会员' }}</strong>
                  <small class="yc-mono">{{ row.phone || '—' }}</small>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="等级" width="130">
            <template #default="{ row }">
              <el-tag size="small" :type="levelTone(row.levelCode)" effect="dark">{{
                row.levelName || '普通会员'
              }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="成长值" width="110" align="right">
            <template #default="{ row }"
              ><span class="strong">{{ row.growth ?? 0 }}</span></template
            >
          </el-table-column>
          <el-table-column label="积分余额" width="160" align="right">
            <template #default="{ row }"
              ><span class="points">{{ pointsText(row.points, row.lockedPoints) }}</span></template
            >
          </el-table-column>
          <el-table-column label="注册时间" width="160">
            <template #default="{ row }"
              ><span class="muted">{{ dt(row.createdAt) }}</span></template
            >
          </el-table-column>
          <el-table-column label="操作" width="90" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click.stop="openDetail(row)">详情</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="pager">
          <el-pagination
            v-model:current-page="query.page"
            background
            layout="total, prev, pager, next"
            :total="total"
            :page-size="query.size"
            @current-change="load"
          />
        </div>
      </div>
    </div>

    <!-- 会员详情 -->
    <el-drawer v-model="detailVisible" title="会员详情" size="560px">
      <template v-if="detail">
        <div class="profile">
          <el-avatar :size="48" :src="detail.profile.avatar || undefined">{{
            (detail.profile.nickname || '会').slice(0, 1)
          }}</el-avatar>
          <div class="profile-meta">
            <div class="profile-name">
              {{ detail.profile.nickname || '未命名会员' }}
              <el-tag size="small" :type="levelTone(points.levelCode)" effect="dark">{{
                points.levelName || '普通会员'
              }}</el-tag>
            </div>
            <small class="yc-mono">{{ detail.profile.phone }}</small>
          </div>
        </div>

        <div class="level-card">
          <div class="level-row">
            <span>成长值 <strong>{{ points.growth ?? 0 }}</strong></span>
            <span class="muted"
              >当前 {{ rateLabel(points.pointRate) }}积分 · 100 积分抵 1 元</span
            >
          </div>
          <el-progress
            :percentage="levelProgress(points.growth, currentLevelMin, points.nextGrowthMin)"
            :stroke-width="8"
            :show-text="false"
            color="#6d28d9"
          />
          <p class="level-hint">
            {{ gapText || '已是最高档位' }}
          </p>
        </div>

        <div class="point-cards">
          <div class="point-card">
            <small>积分余额</small>
            <strong>{{ points.points ?? 0 }}</strong>
          </div>
          <div class="point-card">
            <small>可用积分</small>
            <strong>{{ points.availablePoints ?? 0 }}</strong>
          </div>
          <div class="point-card">
            <small>冻结积分</small>
            <strong class="locked">{{ points.lockedPoints ?? 0 }}</strong>
          </div>
        </div>

        <div class="section-title">最近积分流水</div>
        <el-table :data="detail.logs || []" size="small" empty-text="还没有积分流水">
          <el-table-column label="时间" width="132">
            <template #default="{ row }"
              ><span class="muted small">{{ dt(row.createdAt) }}</span></template
            >
          </el-table-column>
          <el-table-column prop="typeText" label="类型" width="82" />
          <el-table-column label="积分" width="76" align="right">
            <template #default="{ row }">
              <span :class="Number(row.points) >= 0 ? 'plus' : 'minus'">
                {{ Number(row.points) >= 0 ? '+' : '' }}{{ row.points }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="余额" width="72" align="right">
            <template #default="{ row }"
              ><span class="muted">{{ row.balanceAfter }}</span></template
            >
          </el-table-column>
          <el-table-column label="说明" min-width="150">
            <template #default="{ row }">
              <div class="log-remark" :title="row.remark">{{ row.remark || '—' }}</div>
              <div v-if="row.orderNo" class="yc-mono muted small ellipsis" :title="row.orderNo">
                {{ row.orderNo }}
              </div>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { api } from '../api'
import {
  growthGapText,
  levelOptions,
  levelProgress,
  levelTone,
  pointsText,
  rateLabel,
  type MemberLevel,
  type MemberPointsView,
} from '../utils/memberLevel'

const rows = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const levels = ref<MemberLevel[]>([])
const query = reactive({ keyword: '', levelCode: '' as string | undefined, page: 1, size: 20 })

const detailVisible = ref(false)
const detail = ref<any>(null)

const levelOpts = computed(() => levelOptions(levels.value))

const points = computed<MemberPointsView>(() => detail.value?.points || {})

/** 当前档位门槛：后端只回下一档门槛，本档门槛要在等级表里按 code 反查，用于画进度条。 */
const currentLevelMin = computed(() => {
  const code = points.value.levelCode
  const hit = levels.value.find(level => level.code === code)
  return hit ? Number(hit.growthMin ?? 0) : 0
})

const gapText = computed(() =>
  growthGapText(points.value.growth, points.value.nextGrowthMin, points.value.nextLevelName),
)

function dt(v: unknown) {
  if (!v) return '—'
  return String(v).replace('T', ' ')
}

async function loadLevels() {
  const data: any = await api.get('/admin/member-levels')
  levels.value = Array.isArray(data) ? data : []
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/members', {
      params: {
        keyword: query.keyword || undefined,
        levelCode: query.levelCode || undefined,
        page: query.page,
        size: query.size,
      },
    })
    rows.value = data?.records || []
    total.value = Number(data?.total || 0)
  } finally {
    loading.value = false
  }
}

function reload() {
  query.page = 1
  load()
}

async function openDetail(row: any) {
  detailVisible.value = true
  try {
    detail.value = await api.get(`/admin/members/${row.id}`)
  } catch {
    detailVisible.value = false
  }
}

onMounted(async () => {
  await loadLevels()
  await load()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
  align-items: center;
}
.search {
  width: 200px;
}
.level-select {
  width: 170px;
}
.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.filter-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.filter-right {
  display: flex;
  gap: 16px;
  font-size: 12px;
  color: var(--yc-muted);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #d1d5db;
}
.dot.on {
  background: #10b981;
}
.dot.lock {
  background: #f59e0b;
}
.table-body {
  padding: 6px 20px 20px;
}
.member-cell {
  display: flex;
  align-items: center;
  gap: 10px;
}
.member-meta {
  display: flex;
  flex-direction: column;
  gap: 1px;
  line-height: 1.3;
}
.member-meta strong {
  font-weight: 600;
  color: #111827;
  font-size: 13px;
}
.member-meta small {
  font-size: 11px;
  color: #9ca3af;
}
.strong {
  font-weight: 650;
  color: #111827;
}
.points {
  font-weight: 600;
  color: #6d28d9;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.small {
  font-size: 11px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 14px;
}
.profile {
  display: flex;
  align-items: center;
  gap: 14px;
  padding-bottom: 16px;
  border-bottom: 1px solid #f3f4f6;
}
.profile-meta {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.profile-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 650;
  color: #111827;
}
.level-card {
  margin: 16px 0;
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(180deg, #f5f3ff, #ffffff);
  border: 1px solid #ede9fe;
}
.level-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 10px;
  font-size: 13px;
  color: #4b5563;
}
.level-row strong {
  font-size: 18px;
  color: #6d28d9;
  margin-left: 4px;
}
.level-hint {
  margin: 8px 0 0;
  font-size: 12px;
  color: #7c3aed;
}
.point-cards {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.point-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 14px;
  border-radius: 10px;
  background: #f9fafb;
  border: 1px solid #f3f4f6;
}
.point-card small {
  font-size: 11px;
  color: #9ca3af;
}
.point-card strong {
  font-size: 20px;
  color: #111827;
  font-variant-numeric: tabular-nums;
}
.point-card strong.locked {
  color: #d97706;
}
.section-title {
  margin: 20px 0 8px;
  font-size: 13px;
  font-weight: 650;
  color: #374151;
}
.plus {
  color: #059669;
  font-variant-numeric: tabular-nums;
}
.minus {
  color: #dc2626;
  font-variant-numeric: tabular-nums;
}
.log-remark {
  font-size: 12px;
  color: #374151;
}
.ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
