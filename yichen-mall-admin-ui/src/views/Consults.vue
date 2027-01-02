<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>商品咨询</h1>
        <p>
          买家在商品详情页问「175 穿 L 会不会短」，之前站内没有地方可问，
          只能靠站外渠道；这一页是<strong>一问一答的承接台</strong>：谁问了什么商品、
          问了多久没人回、回了什么，都在这里。回复只做一次、<strong>回复后不可修改</strong>
          （改口会让买家收到的站内通知与页面内容对不上），回复成功会给提问会员发一条站内消息。
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card stat-strip">
      <div class="stat">
        <span class="label">统计区间</span>
        <strong>{{ daysText(summary?.days ?? days) }}</strong>
      </div>
      <div class="stat">
        <span class="label">咨询总数</span>
        <strong>{{ summary?.total ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">待回复</span>
        <strong :class="{ warn: (summary?.pending ?? 0) > 0 }">{{ summary?.pending ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">回复率</span>
        <strong>{{ rateText(summary?.replyRate) }}</strong>
      </div>
      <div class="stat">
        <span class="label">平均回复时长</span>
        <strong>{{ hoursText(summary?.avgReplyHours) }}</strong>
      </div>
      <div class="stat hint">
        <span class="label">口径</span>
        <span class="text">
          {{ summary ? summarize(summary) : '加载中…' }}；回复率的分母是窗口内全部咨询（含待回复与已关闭），
          只统计会员提问（游客没有稳定收件人）
        </span>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head filter-head">
        <div class="left-tools">
          <el-radio-group v-model="days" @change="reload">
            <el-radio-button :value="1">近 1 天</el-radio-button>
            <el-radio-button :value="7">近 7 天</el-radio-button>
            <el-radio-button :value="30">近 30 天</el-radio-button>
            <el-radio-button :value="90">近 90 天</el-radio-button>
          </el-radio-group>
          <el-select
            v-model="filters.status"
            placeholder="全部状态"
            clearable
            class="mini-select"
            @change="reload"
            @clear="reload"
          >
            <el-option
              v-for="item in STATUS_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <el-input
            v-model="filters.keyword"
            placeholder="问题 / 回复 / 商品名"
            clearable
            class="kw-input"
            :prefix-icon="Search"
            @keyup.enter="reload"
            @clear="reload"
          />
          <el-button type="primary" :icon="Search" @click="reload">查询</el-button>
        </div>
        <div class="head-right">
          <span class="tip">同一会员对同一商品同时只能有一条待回复</span>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="rows"
        class="consult-table"
        row-key="id"
        empty-text="本期没有符合条件的咨询"
        @row-click="rowClick"
      >
        <el-table-column label="提问时间" width="122">
          <template #default="{ row }">
            <span class="t-line">{{ shortTime(row.createdAt) }}</span>
            <span class="t-sub mono">{{ row.consultNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="商品" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="t-line">{{ row.spuName }}</div>
            <div v-if="row.skuId" class="t-sub mono">规格 #{{ row.skuId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="会员" width="132" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="t-line">{{ memberText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="问题" min-width="160" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="t-line">{{ row.question }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="86">
          <template #default="{ row }">
            <el-tag size="small" :type="statusTagType(row.status)" effect="plain">
              {{ row.statusName || statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="回复人" width="84" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="t-sub">{{ row.repliedBy || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="回复时间" width="112">
          <template #default="{ row }">
            <span class="t-sub">{{ row.repliedAt ? shortTime(row.repliedAt) : '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="126" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="needsReply(row)"
              link
              type="primary"
              @click.stop="openReply(asRow(row))"
            >回复</el-button>
            <el-button v-else link type="primary" @click.stop="openReply(asRow(row))">查看</el-button>
            <el-button
              v-if="row.status !== 2"
              link
              type="danger"
              @click.stop="closeConsult(asRow(row))"
            >关闭</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="page.no"
          :page-size="page.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="loadConsults"
        />
      </div>
    </div>

    <el-drawer v-model="drawerVisible" :size="720" :title="drawerTitle">
      <template v-if="current">
        <div class="detail-head">
          <el-tag size="small" :type="statusTagType(current.status)" effect="plain">
            {{ current.statusName || statusLabel(current.status) }}
          </el-tag>
          <strong class="mono">{{ current.consultNo }}</strong>
          <span class="muted">{{ fullTime(current.createdAt) }} 提问</span>
        </div>

        <div class="detail-block">
          <div class="kv">
            <span class="k">商品</span>
            <span class="v">
              {{ current.spuName }}
              <span v-if="current.skuId" class="muted mono"> · 规格 #{{ current.skuId }}</span>
            </span>
          </div>
          <div class="kv">
            <span class="k">提问会员</span>
            <span class="v">{{ memberText(current) }} <span class="muted">会员 #{{ current.memberId }}</span></span>
          </div>
          <div class="kv">
            <span class="k">回复人</span>
            <span class="v">{{ current.repliedBy || '—' }}</span>
          </div>
          <div class="kv">
            <span class="k">回复时间</span>
            <span class="v">{{ current.repliedAt ? fullTime(current.repliedAt) : '—' }}</span>
          </div>
        </div>

        <div class="detail-block">
          <div class="block-title">买家问题</div>
          <div class="question-text">{{ current.question }}</div>
        </div>

        <div v-if="current.replyContent" class="detail-block">
          <div class="block-title">商家回复（不可修改）</div>
          <div class="content-text">{{ current.replyContent }}</div>
        </div>

        <div v-if="current.status === 0" class="detail-block">
          <div class="block-title">回复买家</div>
          <el-input
            v-model="replyContent"
            type="textarea"
            :rows="4"
            maxlength="1000"
            show-word-limit
            placeholder="例如：175 / 65kg 建议 M 码，L 码会略松"
          />
          <div class="reply-hint">
            回复一次性提交、不可修改；提交成功后会给提问会员发一条站内消息（分类「会员」）。
            尺寸、型号、使用场景这类问题直接答具体建议，比「请咨询客服」有用。
          </div>
        </div>

        <div v-if="current.status === 2" class="detail-block">
          <span class="muted">这条咨询已关闭，不能再回复，也不会再出现在商品详情页的「问大家」里。</span>
        </div>

        <div class="detail-foot">
          <el-button v-if="current.status !== 2" @click="closeConsult(current)">关闭咨询</el-button>
          <el-button
            v-if="current.status === 0"
            type="primary"
            :loading="submitting"
            @click="submitReply"
          >提交回复</el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  adminConsultClose,
  adminConsultReply,
  adminConsults,
  adminConsultSummary,
  type AdminConsultRow,
  type AdminConsultSummary,
} from '../api'
import { fullTime, shortTime } from '../utils/operLog'
import {
  daysText,
  hoursText,
  memberText,
  needsReply,
  queryOf,
  rateText,
  statusLabel,
  statusTagType,
  summarize,
  STATUS_OPTIONS,
} from '../utils/consults'

const days = ref(7)
const loading = ref(false)
const submitting = ref(false)
const summary = ref<AdminConsultSummary | null>(null)
const rows = ref<AdminConsultRow[]>([])
const total = ref(0)
const filters = ref<{ status: number | null; keyword: string }>({ status: null, keyword: '' })
const page = ref({ no: 1, size: 20 })
const drawerVisible = ref(false)
const current = ref<AdminConsultRow | null>(null)
const replyContent = ref('')

const drawerTitle = computed(() => (current.value && needsReply(current.value) ? '回复咨询' : '咨询详情'))

async function loadConsults() {
  const data = await adminConsults(queryOf(filters.value, days.value, page.value.no, page.value.size))
  rows.value = data.records || []
  total.value = data.total || 0
}

async function load() {
  loading.value = true
  try {
    summary.value = await adminConsultSummary(days.value)
    await loadConsults()
  } finally {
    loading.value = false
  }
}

/** 切区间/筛选都回第一页，否则会停在第 5 页看到空表。 */
async function reload() {
  page.value.no = 1
  await load()
}

/** el-table 的 slot row 是 DefaultRow，模板层统一在这里转一次，业务函数拿到的是精确类型。 */
function asRow(row: unknown): AdminConsultRow {
  return row as AdminConsultRow
}

function rowClick(row: unknown) {
  openReply(asRow(row))
}

function openReply(row: AdminConsultRow) {
  current.value = row
  replyContent.value = ''
  drawerVisible.value = true
}

async function submitReply() {
  if (!current.value) return
  const content = replyContent.value.trim()
  if (!content) {
    ElMessage.warning('请先写回复内容')
    return
  }
  submitting.value = true
  try {
    await adminConsultReply(current.value.id, content)
    ElMessage.success('已回复，买家会收到一条站内消息')
    drawerVisible.value = false
    await reload()
  } finally {
    submitting.value = false
  }
}

async function closeConsult(row: AdminConsultRow) {
  await ElMessageBox.confirm(
    '关闭后不能再回复，也不会再出现在商品详情页的「问大家」里。确定关闭吗？',
    '关闭咨询',
    { type: 'warning', confirmButtonText: '关闭咨询', cancelButtonText: '再想想' },
  )
  await adminConsultClose(row.id)
  ElMessage.success('已关闭')
  drawerVisible.value = false
  await reload()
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

.stat-strip .hint .text {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
  line-height: 1.5;
}

.warn {
  color: var(--el-color-warning);
}

.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: 10px;
}

.left-tools {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.head-right {
  margin-left: auto;
}

.mini-select {
  width: 120px;
}

.kw-input {
  width: 200px;
}

.tip {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.consult-table {
  width: 100%;
}

.consult-table :deep(.el-table__row) {
  cursor: pointer;
}

.pager {
  display: flex;
  justify-content: flex-end;
  padding: 12px 4px 0;
}

.t-line {
  font-size: 13px;
  color: var(--el-text-color-regular);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.t-sub {
  display: block;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.mono {
  font-family: var(--yc-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
}

.muted {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.detail-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}

.detail-block {
  margin-bottom: 16px;
}

.block-title {
  font-size: 12px;
  color: var(--yc-text-muted, #909399);
  margin-bottom: 6px;
}

.kv {
  display: flex;
  gap: 10px;
  font-size: 13px;
  line-height: 2;
}

.kv .k {
  flex: 0 0 72px;
  color: var(--yc-text-muted, #909399);
}

.question-text,
.content-text {
  font-size: 13px;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--el-fill-color-light);
  border-radius: 6px;
  padding: 10px 12px;
}

.reply-hint {
  margin-top: 8px;
  font-size: 12px;
  color: var(--yc-text-muted, #909399);
  line-height: 1.6;
}

.detail-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px solid var(--el-border-color-lighter);
}
</style>
