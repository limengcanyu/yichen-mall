<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>评价管理</h1>
        <p>
          一眼看清店铺口碑，按评分 / 回复状态 / 有图 / 日期定位问题评价；隐藏后商品评分会同步重算
        </p>
      </div>
      <el-button :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
    </div>

    <!-- 店铺口碑汇总：口径固定为店铺全量，不随下方列表筛选变化 -->
    <div v-loading="summaryLoading" class="stats-grid">
      <div class="stat-card score-card">
        <span class="stat-label">平均评分</span>
        <div class="stat-value">{{ formatAvgScore(summary.avgScore) }}<small> / 5</small></div>
        <el-rate
          :model-value="Number(summary.avgScore) || 0"
          disabled
          allow-half
          size="small"
          class="stat-rate"
        />
        <span class="stat-foot">
          {{ summary.visible }} 条显示中 · {{ summary.hidden }} 条已隐藏
        </span>
      </div>

      <div class="stat-card">
        <span class="stat-label">好评率</span>
        <div class="stat-value">{{ formatPercent(summary.positiveRate) }}</div>
        <span class="stat-foot">好评 = 4~5 星，只算显示中评价</span>
      </div>

      <button
        type="button"
        class="stat-card actionable"
        :class="{ on: query.replied === 'no' }"
        @click="focusPending"
      >
        <span class="stat-label">待回复</span>
        <div class="stat-value">{{ summary.pendingReply }}</div>
        <span class="stat-foot">
          {{ query.replied === 'no' ? '正在只看待回复，点此取消' : '点击只看待回复评价' }}
        </span>
      </button>

      <div class="stat-card">
        <span class="stat-label">有图评价</span>
        <div class="stat-value">{{ summary.withImage }}</div>
        <span class="stat-foot">近 7 天新增 {{ summary.last7Days }} 条</span>
      </div>

      <div class="stat-card dist-card">
        <div class="dist-head">
          <span class="stat-label">星级分布</span>
          <span class="stat-foot">共 {{ summary.total }} 条</span>
        </div>
        <div v-for="row in starRowsCompact" :key="row.star" class="star-row">
          <span class="star-name">{{ row.star }} 星</span>
          <span class="star-track"><i :style="{ width: row.percent }" /></span>
          <span class="star-count">{{ row.count }}</span>
        </div>
      </div>
    </div>

    <!-- 评价奖励规则（M33）：一条规则不单开菜单，卡在列表上方，运营随时能看到「现在发几分」 -->
    <div v-loading="rewardLoading" class="yc-card reward-card">
      <div class="reward-main">
        <div class="reward-head">
          <span class="reward-title">评价奖励</span>
          <el-tag
            v-if="rewardRule"
            :type="rewardRule.enabled === 1 ? 'success' : 'info'"
            effect="light"
            round
          >
            {{ rewardRule.enabled === 1 ? '已启用' : '已停用' }}
          </el-tag>
          <el-tag v-else type="info" effect="plain" round>未配置</el-tag>
        </div>
        <p class="reward-desc">{{ rewardSummaryText(rewardRule) }}</p>
        <div class="reward-chips">
          <span class="reward-chip">
            文字评价 <b>{{ rewardRule?.basePoints ?? 0 }}</b> 积分
          </span>
          <span class="reward-chip">
            带图额外 <b>{{ rewardRule?.imagePoints ?? 0 }}</b> 积分
          </span>
          <span class="reward-chip preview">
            买家看到：{{ buyerRewardText || '（不显示提示）' }}
          </span>
        </div>
        <p class="reward-hint">
          只按「有没有图」发放，不看星级；隐藏评价、删除评价、整单退款都不回收已发积分
        </p>
      </div>
      <div class="reward-actions">
        <el-switch
          v-if="rewardRule"
          v-model="rewardEnabledSwitch"
          :loading="rewardSaving"
          active-text="启用"
          inactive-text="停用"
          @change="toggleReward"
        />
        <el-button :icon="Setting" @click="openRewardDrawer">编辑规则</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head comment-head">
        <div class="filters">
          <el-radio-group v-model="query.status" @change="onFilterChange">
            <el-radio-button :value="-1">全部</el-radio-button>
            <el-radio-button :value="1">显示中</el-radio-button>
            <el-radio-button :value="2">已隐藏</el-radio-button>
          </el-radio-group>

          <el-select
            v-model="query.score"
            class="score-select"
            placeholder="全部评分"
            @change="onFilterChange"
          >
            <el-option :value="0" label="全部评分" />
            <el-option v-for="s in [5, 4, 3, 2, 1]" :key="s" :value="s" :label="`${s} 星`" />
          </el-select>

          <el-select
            v-model="query.replied"
            class="reply-select"
            placeholder="回复状态"
            @change="onFilterChange"
          >
            <el-option value="all" label="全部回复状态" />
            <el-option value="no" label="仅待回复" />
            <el-option value="yes" label="仅已回复" />
          </el-select>

          <el-checkbox v-model="query.withImage" @change="onFilterChange">只看有图</el-checkbox>

          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            range-separator="至"
            class="range-picker"
            @change="onFilterChange"
          />

          <el-input
            v-model="query.keyword"
            placeholder="搜索评价内容 / 昵称 / 商品名"
            clearable
            class="search-input"
            :prefix-icon="Search"
            @keyup.enter="onFilterChange"
            @clear="onFilterChange"
          />

          <el-button v-if="activeCount > 0" link type="primary" @click="clearFilters">
            清除筛选（{{ activeCount }}）
          </el-button>
        </div>
        <span class="head-note">共 {{ total }} 条</span>
      </div>

      <div class="table-body">
        <el-table v-loading="loading" :data="records">
          <el-table-column label="商品" min-width="220">
            <template #default="{ row }">
              <div class="goods-cell">
                <div class="goods-thumb">
                  <!-- 演示商品的图是 H5 容器内的 /goods/*.svg，管理端拿不到时退化为首字占位 -->
                  <img
                    v-if="row.spuImage && !badThumbs[row.spuImage]"
                    :src="row.spuImage"
                    :alt="row.spuName"
                    @error="badThumbs[row.spuImage] = true"
                  />
                  <span v-else class="thumb-fallback">{{ (row.spuName || '易').slice(0, 1) }}</span>
                </div>
                <div class="goods-meta">
                  <span class="goods-name">{{ row.spuName }}</span>
                  <small class="yc-mono">订单 #{{ row.orderId }}</small>
                </div>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="评价" min-width="320">
            <template #default="{ row }">
              <div class="comment-cell">
                <div class="comment-top">
                  <el-rate :model-value="row.score" disabled size="small" />
                  <span v-if="replyState(row.reply) === 'pending'" class="rep-badge">待回复</span>
                </div>
                <p class="content">{{ row.content || '（仅评分，未填写内容）' }}</p>
                <div v-if="row.images?.length" class="thumbs">
                  <el-image
                    v-for="(img, i) in row.images"
                    :key="i"
                    :src="img"
                    :preview-src-list="row.images"
                    :initial-index="Number(i)"
                    fit="cover"
                    preview-teleported
                    class="thumb"
                  >
                    <template #error><div class="thumb-err">图</div></template>
                  </el-image>
                </div>
                <div v-if="row.reply" class="reply-line">商家回复：{{ row.reply }}</div>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="买家" width="130">
            <template #default="{ row }">
              <div class="buyer-cell">
                <span :class="{ muted: row.nickname === '匿名用户' }">{{ row.nickname }}</span>
                <small v-if="row.anonymous" class="tag-anon">匿名</small>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="奖励" width="92" align="center">
            <template #default="{ row }">
              <span :class="{ muted: !row.rewardPoints }" class="reward-cell">
                {{ rewardPointsText(row.rewardPoints) }}
              </span>
            </template>
          </el-table-column>

          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag :type="row.status === 1 ? 'success' : 'info'" effect="light" round>
                {{ row.status === 1 ? '显示中' : '已隐藏' }}
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column label="时间" min-width="160">
            <template #default="{ row }">
              <span class="muted">{{ (row.createdAt || '').replace('T', ' ') }}</span>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="170" align="right">
            <template #default="{ row }">
              <el-button link type="primary" :icon="ChatLineSquare" @click="openReply(row)"
                >回复</el-button
              >
              <el-button
                link
                :type="row.status === 1 ? 'warning' : 'success'"
                :icon="row.status === 1 ? Hide : View"
                @click="toggle(row)"
                >{{ row.status === 1 ? '隐藏' : '显示' }}</el-button
              >
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!loading && records.length === 0" class="empty-state">
          <el-icon><ChatDotRound /></el-icon>
          <p>{{ activeCount > 0 ? '当前筛选条件下没有评价' : '暂无评价' }}</p>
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

    <el-dialog v-model="replyVisible" title="回复评价" width="520px">
      <div v-if="current" class="reply-quote">
        <el-rate :model-value="current.score" disabled size="small" />
        <p>{{ current.content || '（仅评分）' }}</p>
        <small class="muted">—— {{ current.nickname }}</small>
      </div>
      <el-input
        v-model="replyText"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        placeholder="回复会展示在买家评价下方，语气友善一点更容易获得好感～"
      />
      <template #footer>
        <el-button @click="replyVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitReply">提交回复</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="rewardVisible" title="评价奖励规则" size="460px">
      <el-form label-width="96px" @submit.prevent>
        <el-form-item label="规则名称">
          <el-input v-model="rewardForm.name" placeholder="仅后台可见，如 评价有礼" maxlength="32" />
        </el-form-item>
        <el-form-item label="文字奖励">
          <el-input-number
            v-model="rewardForm.basePoints"
            :min="0"
            :max="10000"
            :step="5"
            controls-position="right"
          />
          <p class="field-hint">不带图也发的积分，0 表示只奖励带图评价</p>
        </el-form-item>
        <el-form-item label="带图奖励">
          <el-input-number
            v-model="rewardForm.imagePoints"
            :min="0"
            :max="10000"
            :step="5"
            controls-position="right"
          />
          <p class="field-hint">在文字奖励之外叠加，前者最多发到「文字 + 带图」</p>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="rewardForm.sortNo" :min="0" :max="9999" controls-position="right" />
          <p class="field-hint">多条规则时取最小者生效，单条规则可忽略</p>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="rewardForm.enabled" active-text="启用中" inactive-text="已停用" />
        </el-form-item>
        <el-form-item label="买家视角">
          <div class="preview-card">
            <div class="preview-title">评价页顶部提示</div>
            <div class="preview-body">
              {{ rewardText(rewardForm.basePoints, rewardForm.imagePoints) || '（不显示提示）' }}
            </div>
            <div class="preview-foot">
              单条评价最多 {{ rewardTotal(rewardForm.basePoints, rewardForm.imagePoints) }} 积分
            </div>
          </div>
        </el-form-item>
        <p v-for="err in rewardErrors" :key="err" class="preview-error">{{ err }}</p>
      </el-form>
      <template #footer>
        <el-button @click="rewardVisible = false">取消</el-button>
        <el-button type="primary" :loading="rewardSaving" :disabled="rewardErrors.length > 0" @click="saveReward">
          保存规则
        </el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ChatDotRound,
  ChatLineSquare,
  Hide,
  Refresh,
  Search,
  Setting,
  View,
} from '@element-plus/icons-vue'
import { api, adminCommentSummary, type CommentShopSummary } from '../api'
import {
  activeFilterCount,
  buildCommentParams,
  emptyCommentQuery,
  formatAvgScore,
  formatPercent,
  replyState,
  starRows,
  type CommentListQuery,
} from '../utils/commentAdmin'
import {
  formOfReward,
  rewardFormErrors,
  rewardPayload,
  rewardPointsText,
  rewardSummaryText,
  rewardText,
  rewardTotal,
  type CommentRewardRule,
  type RewardForm,
} from '../utils/commentReward'

const route = useRoute()
const loading = ref(false)
const summaryLoading = ref(false)
const saving = ref(false)
const records = ref<any[]>([])
const total = ref(0)
const query = reactive<CommentListQuery>(emptyCommentQuery())
/** 日期区间单独持有：el-date-picker 的值是数组，拼参数时再塞回查询对象 */
const dateRange = ref<any>(null)
const summary = ref<CommentShopSummary>({
  total: 0,
  visible: 0,
  hidden: 0,
  replied: 0,
  pendingReply: 0,
  withImage: 0,
  avgScore: 0,
  positiveRate: 0,
  dist: {},
  last7Days: 0,
})

const rewardRule = ref<CommentRewardRule | null>(null)
const rewardForm = reactive<RewardForm>(formOfReward(null))
const rewardVisible = ref(false)
const rewardLoading = ref(false)
const rewardSaving = ref(false)
/** 规则卡上的启停开关：与弹层里的表单分离，避免开关误改未保存的编辑 */
const rewardEnabledSwitch = ref(false)

const replyVisible = ref(false)
const replyText = ref('')
const current = ref<any>(null)
/** 加载失败的缩略图（相对路径的演示图在管理端不可达） */
const badThumbs = ref<Record<string, boolean>>({})

const activeCount = computed(() => activeFilterCount(effectiveQuery()))
const buyerRewardText = computed(() =>
  rewardText(rewardRule.value?.basePoints, rewardRule.value?.imagePoints),
)
const rewardErrors = computed(() => rewardFormErrors(rewardForm))
const starRowsCompact = computed(() => starRows(summary.value.dist, summary.value.visible))

/** 把日期区间并回查询对象，供参数拼装与筛选计数共用。 */
function effectiveQuery(): CommentListQuery {
  return {
    ...query,
    range: (dateRange.value as [string, string] | null | undefined) ?? null,
  }
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/comments', {
      params: buildCommentParams(effectiveQuery()),
    })
    records.value = data?.records || []
    total.value = data?.total || 0
  } finally {
    loading.value = false
  }
}

async function loadSummary() {
  summaryLoading.value = true
  try {
    summary.value = await adminCommentSummary()
  } finally {
    summaryLoading.value = false
  }
}

/** 评价奖励规则（M33）：与列表分开加载，规则接口慢也不挡列表。 */
async function loadReward() {
  rewardLoading.value = true
  try {
    const data: any = await api.get('/admin/comment-reward-rule')
    rewardRule.value = data ?? null
    rewardEnabledSwitch.value = Number(data?.enabled ?? 0) === 1
  } finally {
    rewardLoading.value = false
  }
}

function openRewardDrawer() {
  Object.assign(rewardForm, formOfReward(rewardRule.value))
  rewardVisible.value = true
}

/** 规则卡开关：只改 enabled，其余字段沿用当前规则。 */
async function toggleReward(next: boolean | string | number) {
  const enabled = next === true
  rewardSaving.value = true
  try {
    await api.put('/admin/comment-reward-rule', {
      name: rewardRule.value?.name || '评价有礼',
      basePoints: Number(rewardRule.value?.basePoints ?? 0),
      imagePoints: Number(rewardRule.value?.imagePoints ?? 0),
      sortNo: Number(rewardRule.value?.sortNo ?? 10),
      enabled: enabled ? 1 : 0,
    })
    ElMessage.success(enabled ? '已启用评价奖励' : '已停用评价奖励')
    await loadReward()
  } catch (e) {
    // 失败回滚开关，避免界面显示与实际规则不一致
    rewardEnabledSwitch.value = !enabled
    throw e
  } finally {
    rewardSaving.value = false
  }
}

async function saveReward() {
  if (rewardErrors.value.length > 0) {
    ElMessage.warning(rewardErrors.value[0])
    return
  }
  rewardSaving.value = true
  try {
    await api.put('/admin/comment-reward-rule', rewardPayload(rewardForm))
    ElMessage.success('规则已保存，只对之后的新评价生效')
    rewardVisible.value = false
    await loadReward()
  } finally {
    rewardSaving.value = false
  }
}

/** 列表与汇总一起刷：隐藏 / 回复都会改汇总口径。 */
async function reload() {
  await Promise.all([load(), loadSummary()])
}

function onFilterChange() {
  query.pageNo = 1
  load()
}

/** 汇总卡与工作台待办都走这里：切到「仅待回复」。 */
function focusPending() {
  query.replied = query.replied === 'no' ? 'all' : 'no'
  onFilterChange()
}

function clearFilters() {
  Object.assign(query, emptyCommentQuery())
  dateRange.value = null
  onFilterChange()
}

async function toggle(row: any) {
  const hiding = row.status === 1
  try {
    await ElMessageBox.confirm(
      hiding
        ? '隐藏后该评价不再展示，且商品评分会重新计算，确定隐藏？'
        : '重新显示该评价，商品评分会一并恢复，确定？',
      hiding ? '隐藏评价' : '显示评价',
      { type: 'warning' },
    )
  } catch {
    return
  }
  await api.put(`/admin/comments/${row.id}/status`, { status: hiding ? 2 : 1 })
  ElMessage.success(hiding ? '已隐藏' : '已显示')
  reload()
}

function openReply(row: any) {
  current.value = row
  replyText.value = row.reply || ''
  replyVisible.value = true
}

async function submitReply() {
  if (!replyText.value.trim()) {
    ElMessage.warning('回复内容不能为空')
    return
  }
  saving.value = true
  try {
    await api.put(`/admin/comments/${current.value.id}/reply`, { reply: replyText.value.trim() })
    ElMessage.success('回复成功')
    replyVisible.value = false
    reload()
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  // 工作台「待回复评价」卡直达：/comments?replied=no
  if (route.query.replied === 'no') query.replied = 'no'
  reload()
  loadReward()
})
</script>

<style scoped>
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr)) minmax(0, 1.35fr);
  gap: 14px;
  margin-bottom: 16px;
}
.stat-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 16px 18px;
  background: #fff;
  border: 1px solid #eef0f6;
  border-radius: 14px;
  text-align: left;
  font: inherit;
}
.stat-card.actionable {
  cursor: pointer;
  transition:
    border-color 0.16s ease,
    box-shadow 0.16s ease;
}
.stat-card.actionable:hover {
  border-color: #c7d2fe;
  box-shadow: 0 6px 18px rgba(79, 70, 229, 0.08);
}
.stat-card.on {
  border-color: #6366f1;
  box-shadow: 0 0 0 3px rgba(99, 102, 241, 0.12);
}
.stat-label {
  font-size: 12px;
  color: #9ca3af;
}
.stat-value {
  font-size: 26px;
  font-weight: 750;
  color: #111827;
  line-height: 1.15;
}
.stat-value small {
  font-size: 13px;
  font-weight: 500;
  color: #9ca3af;
}
.stat-rate {
  margin-top: -2px;
}
.stat-foot {
  font-size: 11px;
  color: #9ca3af;
  line-height: 1.5;
}
.score-card .stat-value {
  color: #4f46e5;
}
.dist-card {
  gap: 6px;
}
.dist-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.star-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  color: #6b7280;
}
.star-name {
  width: 30px;
  flex-shrink: 0;
}
.star-track {
  flex: 1;
  height: 6px;
  border-radius: 99px;
  background: #f1f2f8;
  overflow: hidden;
}
.star-track i {
  display: block;
  height: 100%;
  border-radius: 99px;
  background: linear-gradient(90deg, #818cf8, #6366f1);
}
.star-count {
  width: 26px;
  text-align: right;
  flex-shrink: 0;
  color: #9ca3af;
  font-variant-numeric: tabular-nums;
}
.comment-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.score-select,
.reply-select {
  width: 128px;
}
.range-picker {
  width: 232px;
}
.search-input {
  width: 240px;
}
.head-note {
  font-size: 12px;
  color: #9ca3af;
}
.goods-cell {
  display: flex;
  align-items: center;
  gap: 10px;
}
.goods-thumb {
  width: 42px;
  height: 42px;
  border-radius: 9px;
  overflow: hidden;
  flex-shrink: 0;
  background: #f3f4f8;
  display: grid;
  place-items: center;
}
.goods-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.thumb-err {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  font-size: 11px;
  color: #b6bccd;
  background: #f3f4f8;
}
.thumb-fallback {
  font-size: 16px;
  font-weight: 700;
  color: #a5adcb;
}
.goods-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.goods-name {
  font-size: 13px;
  font-weight: 600;
  color: #111827;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.goods-meta small {
  font-size: 11px;
  color: #9ca3af;
}
.comment-cell {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.comment-top {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rep-badge {
  font-size: 10px;
  color: #b45309;
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 6px;
  padding: 0 5px;
  line-height: 16px;
}
.content {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: #4b5563;
  word-break: break-word;
}
.thumbs {
  display: flex;
  gap: 6px;
}
.thumb {
  width: 46px;
  height: 46px;
  border-radius: 7px;
  cursor: zoom-in;
}
.reply-line {
  font-size: 12px;
  color: #4f46e5;
  background: #eef0ff;
  border-radius: 7px;
  padding: 5px 8px;
  line-height: 1.5;
}
.buyer-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.tag-anon {
  font-size: 10px;
  color: #9ca3af;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  padding: 0 4px;
}
.reply-quote {
  background: #f7f8fc;
  border-radius: 10px;
  padding: 10px 12px;
  margin-bottom: 12px;
}
.reply-quote p {
  margin: 6px 0 4px;
  font-size: 13px;
  color: #4b5563;
  line-height: 1.6;
}

.reward-card {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18px;
  padding: 16px 18px;
  margin-bottom: 16px;
}
.reward-main {
  min-width: 0;
}
.reward-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.reward-title {
  font-size: 14px;
  font-weight: 600;
  color: #111827;
}
.reward-desc {
  margin: 6px 0 8px;
  font-size: 13px;
  color: #4b5563;
}
.reward-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.reward-chip {
  padding: 3px 9px;
  font-size: 12px;
  color: #4b5563;
  background: #f7f8fc;
  border: 1px solid #eef0f6;
  border-radius: 999px;
}
.reward-chip b {
  color: #b45309;
  font-weight: 600;
}
.reward-chip.preview {
  color: #92400e;
  background: #fffbeb;
  border-color: #fde68a;
}
.reward-hint {
  margin: 8px 0 0;
  font-size: 11px;
  color: #9ca3af;
}
.reward-actions {
  display: flex;
  flex: none;
  align-items: center;
  gap: 12px;
}
.reward-cell {
  font-size: 12px;
  font-weight: 600;
  color: #b45309;
}
.field-hint {
  width: 100%;
  margin: 4px 0 0;
  font-size: 11px;
  line-height: 1.5;
  color: #9ca3af;
}
.preview-card {
  width: 100%;
  padding: 10px 12px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px dashed #fde68a;
}
.preview-title {
  font-size: 11px;
  color: #b45309;
  margin-bottom: 6px;
}
.preview-body {
  font-size: 13px;
  color: #374151;
}
.preview-foot {
  margin-top: 6px;
  font-size: 11px;
  color: #9ca3af;
}
.preview-error {
  margin: 0 0 4px 96px;
  font-size: 12px;
  color: #dc2626;
}
@media (max-width: 1100px) {
  .reward-card {
    flex-direction: column;
  }
}
@media (max-width: 1440px) {
  .stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .dist-card {
    grid-column: 1 / -1;
  }
}
</style>
