<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>一致性巡检</h1>
        <p>
          交易链路有一批跨表不变量（售后额度、库存锁定量、积分余额与流水、券发放计数、到货三数、预付三数、包裹发件），
          平时全靠业务代码顺手维护——漏半边就静默失效，且从来没地方体检。这一页把 <strong>15 项只读检查</strong>
          一次跑完：每项给出违规条数、前 5 条样本，以及<strong>出了事该去哪页修</strong>。巡检不改任何数据。
        </p>
      </div>
      <div class="head-actions">
        <el-button
          v-if="canRun"
          type="primary"
          :icon="Search"
          :loading="running"
          @click="runNow"
        >
          立即巡检
        </el-button>
        <el-tooltip v-else content="需要 system:manage 权限（本页只给查看）" placement="bottom">
          <span>
            <el-button type="primary" :icon="Search" disabled>立即巡检</el-button>
          </span>
        </el-tooltip>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card stat-strip">
      <div class="stat">
        <span class="label">执行项数</span>
        <strong>{{ report?.total ?? items.length }}</strong>
      </div>
      <div class="stat">
        <span class="label">通过</span>
        <strong>{{ report?.passed ?? 0 }}</strong>
      </div>
      <div class="stat">
        <span class="label">发现异常</span>
        <strong :class="{ danger: (report?.violated ?? 0) > 0 }">{{ report?.violated ?? 0 }}</strong>
      </div>
      <div class="stat">
        <span class="label">没跑成功</span>
        <strong :class="{ danger: (report?.failed ?? 0) > 0 }">{{ report?.failed ?? 0 }}</strong>
      </div>
      <div class="stat">
        <span class="label">耗时</span>
        <strong>{{ elapsedText(report?.elapsedMs) }}</strong>
      </div>
      <div class="stat">
        <span class="label">上次巡检</span>
        <strong>{{ shortMoment(report?.ranAt) }}</strong>
      </div>
      <div class="stat hint">
        <span class="label">口径</span>
        <span class="text">
          {{ report ? summarize(report) : '尚未巡检，点右上「立即巡检」跑一遍' }}；定时任务每 6 小时一轮，
          结果同时记在「定时任务」页的「一致性巡检」卡上
        </span>
      </div>
    </div>

    <div v-if="report && (report.violated > 0 || report.failed > 0)" class="yc-card alert-strip">
      <div class="alert-head">
        <el-icon><WarningFilled /></el-icon>
        <strong>{{ summarize(report) }}</strong>
        <span class="sub">异常项已排到各域最前，展开卡片看前 5 条样本与该去哪修</span>
      </div>
    </div>

    <div v-loading="loading">
      <section v-for="group in groups" :key="group.domain" class="domain-block">
        <div class="domain-head">
          <h3>{{ group.label }}</h3>
          <span class="count">
            {{ group.items.length }} 项 / 异常 {{ violatedIn(group.items) }}
          </span>
        </div>

        <div class="card-grid">
          <div
            v-for="item in group.items"
            :key="item.code"
            class="yc-card check-card"
            :class="[`is-${stateOf(item)}`, { expanded: expanded.has(item.code) }]"
          >
            <div class="check-head">
              <div class="title-line">
                <el-tag size="small" :type="severityType(item.severity)" effect="dark">
                  {{ item.severityLabel }}
                </el-tag>
                <strong>{{ item.title }}</strong>
              </div>
              <el-tag size="small" :type="stateTag(item)" effect="plain">
                {{ resultText(item) }}
              </el-tag>
            </div>

            <div class="code-line">{{ item.code }}</div>

            <div class="check-desc" :class="{ clamped: !expanded.has(item.code) }">
              {{ item.description }}
            </div>

            <div v-if="item.error" class="error-box">
              {{ item.error }}
            </div>

            <div v-else-if="item.count && item.count > 0" class="samples">
              <el-table :data="item.samples" size="small" border max-height="220" class="sample-table">
                <el-table-column
                  v-for="column in sampleColumns(item.samples)"
                  :key="column"
                  :prop="column"
                  :label="column"
                  min-width="118"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">{{ cellText(row[column]) }}</template>
                </el-table-column>
              </el-table>
              <div v-if="item.count > item.samples.length" class="sample-more">
                共 {{ item.count }} 条，这里只列前 {{ item.samples.length }} 条
              </div>
            </div>

            <div class="check-foot">
              <span class="hint-text">
                <el-icon><Location /></el-icon>
                {{ item.hint }}
              </span>
              <el-button link type="primary" size="small" @click="toggle(item.code)">
                {{ expanded.has(item.code) ? '收起' : '展开口径' }}
              </el-button>
            </div>
          </div>
        </div>
      </section>
    </div>

    <div class="yc-card foot-note">
      <strong>只读，不修数据</strong>：巡检全是 SELECT，不改任何业务表、不落巡检结果表、不自动修复；
      「发现异常」是提示证据，修哪张表由人按 hint 去对应页面处理。
      第 11 项（超时未关单）与第 15 项（幂等占位）的判定线来自配置
      <code>yichen.mall.order.timeout-minutes</code> 与 <code>yichen.mall.consistency.stuck-minutes</code>，
      调大配置后历史单据会短暂「合规」——这是有意的，判定跟随配置。
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Location, Refresh, Search, WarningFilled } from '@element-plus/icons-vue'
import {
  adminConsistencyItems,
  adminConsistencyRun,
  type ConsistencyCheck,
  type ConsistencyItem,
  type ConsistencyReport,
} from '../api'
import { can, loadPermState } from '../utils/rbac'
import {
  cellText,
  elapsedText,
  groupByDomain,
  resultText,
  sampleColumns,
  severityType,
  stateOf,
  summarize,
} from '../utils/consistency'
import { shortMoment } from '../utils/jobRuns'

const items = ref<ConsistencyItem[]>([])
const report = ref<ConsistencyReport | null>(null)
const loading = ref(false)
const running = ref(false)
const expanded = ref(new Set<string>())
/** 后端给的是清单（无结果）时也要能展示，所以按 code 合并结果。 */
const checks = computed<ConsistencyCheck[]>(() => {
  if (report.value) return report.value.items
  return items.value.map(item => ({ ...item, count: null, samples: [], error: null }))
})
const groups = computed(() => groupByDomain(sortWithinDomain(checks.value)))
const canRun = computed(() => can(loadPermState(), 'system:manage'))

/** 已出结果的域内：异常与失败排在前面，其余保持清单顺序。 */
function sortWithinDomain(list: ConsistencyCheck[]): ConsistencyCheck[] {
  const rank = (item: ConsistencyCheck) => {
    const state = stateOf(item)
    if (state === 'failed') return 0
    if (state === 'violated') return 1
    return 2
  }
  return [...list].sort((a, b) => rank(a) - rank(b))
}

function violatedIn(list: ConsistencyCheck[]): number {
  return list.filter(item => stateOf(item) !== 'ok').length
}

function stateTag(item: ConsistencyCheck): 'success' | 'danger' | 'warning' | 'info' {
  const state = stateOf(item)
  if (state === 'ok') return 'success'
  return state === 'failed' ? 'warning' : 'danger'
}

function toggle(code: string) {
  const next = new Set(expanded.value)
  if (next.has(code)) next.delete(code)
  else next.add(code)
  expanded.value = next
}

async function load() {
  loading.value = true
  try {
    items.value = await adminConsistencyItems()
  } finally {
    loading.value = false
  }
}

async function runNow() {
  if (!canRun.value) return
  running.value = true
  try {
    const data = await adminConsistencyRun()
    report.value = data
    if (data.violated > 0 || data.failed > 0) {
      ElMessage.warning(summarize(data))
    } else {
      ElMessage.success(`${summarize(data)}（${elapsedText(data.elapsedMs)}）`)
    }
  } finally {
    running.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.stat-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  align-items: center;
  padding: 14px 18px;
  margin-bottom: 14px;
}

.stat-strip .stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.stat-strip .stat.hint {
  flex: 1;
  min-width: 260px;
}

.stat-strip .label {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.stat-strip strong {
  font-size: 16px;
}

.stat-strip strong.danger {
  color: var(--el-color-danger);
}

.stat-strip .hint .text {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
  line-height: 1.5;
}

.alert-strip {
  padding: 12px 18px;
  margin-bottom: 14px;
  border-left: 3px solid var(--el-color-danger);
}

.alert-head {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--el-color-danger);
  font-size: 13px;
}

.alert-head .sub {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.domain-block {
  margin-bottom: 18px;
}

.domain-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin: 0 0 8px 2px;
}

.domain-head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
}

.domain-head .count {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(330px, 1fr));
  gap: 14px;
}

.check-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px 16px;
  border-left: 3px solid var(--el-color-success);
}

.check-card.is-violated {
  border-left-color: var(--el-color-danger);
}

.check-card.is-failed {
  border-left-color: var(--el-color-warning);
}

.check-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.title-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.title-line strong {
  font-size: 14px;
  line-height: 1.35;
}

.code-line {
  color: var(--yc-text-muted, #909399);
  font-family: var(--yc-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 11px;
}

.check-desc {
  color: var(--yc-text-muted, #606266);
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-line;
}

.check-desc.clamped {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.error-box {
  padding: 8px 10px;
  border-radius: 4px;
  background: var(--el-color-warning-light-9, #fdf6ec);
  color: var(--el-color-warning-dark-2, #b88230);
  font-size: 12px;
  line-height: 1.5;
  word-break: break-all;
}

.samples {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

/* 表头不折行：`locked_stock` 这类长列名折成两行会把行高撑乱，宁可横向滚动 */
.sample-table :deep(.el-table__header th .cell) {
  white-space: nowrap;
}

.sample-table :deep(.el-table__body td .cell) {
  font-size: 12px;
}

.sample-more {
  color: var(--yc-text-muted, #909399);
  font-size: 11px;
  text-align: right;
}

.check-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: auto;
  padding-top: 4px;
}

.hint-text {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
  min-width: 0;
}

.foot-note {
  padding: 14px 18px;
  color: var(--yc-text-muted, #606266);
  font-size: 12px;
  line-height: 1.7;
}

.foot-note code {
  padding: 1px 4px;
  border-radius: 3px;
  background: var(--el-fill-color-light, #f5f7fa);
  font-family: var(--yc-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 11px;
}
</style>
