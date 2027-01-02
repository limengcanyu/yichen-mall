<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>消息通知</h1>
        <p>
          买家侧此前只有状态变化、没有一句人话：付完款、发了货、退货通过、退款到账、换货补发，
          全靠自己回订单页看。这一页是<strong>站内通知的只读台账</strong>——每条消息发给谁、属于哪类、
          对应哪张单、买家读没读，都在这里核对。发送只发生在业务状态流转成功的那一刻
          （<strong>首发发货才发、追加包裹不重复打扰</strong>），管理端<strong>不提供补发、群发与删除</strong>。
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
        <span class="label">发出条数</span>
        <strong>{{ summary?.total ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">未读</span>
        <strong :class="{ warn: (summary?.unread ?? 0) > 0 }">{{ summary?.unread ?? 0 }} 条</strong>
      </div>
      <div class="stat">
        <span class="label">已读率</span>
        <strong>{{ rateText(summary?.readRate) }}</strong>
      </div>
      <div class="stat">
        <span class="label">收件会员</span>
        <strong>{{ summary?.members ?? 0 }} 人</strong>
      </div>
      <div class="stat hint">
        <span class="label">口径</span>
        <span class="text">
          {{ summary ? summarize(summary) : '加载中…' }}；只给注册会员发，
          游客下单不发（收件人是稳定负数 id，直接丢弃）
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
            v-model="filters.type"
            placeholder="全部事件"
            clearable
            class="type-select"
            @change="reload"
          >
            <el-option
              v-for="item in TYPE_OPTIONS"
              :key="item.type"
              :label="`${categoryLabel(item.category)} · ${item.label}`"
              :value="item.type"
            />
          </el-select>
          <el-select
            v-model="filters.read"
            placeholder="全部状态"
            clearable
            class="mini-select"
            @change="reload"
            @clear="filters.read = null"
          >
            <el-option label="未读" :value="0" />
            <el-option label="已读" :value="1" />
          </el-select>
          <el-input
            v-model="filters.memberKeyword"
            placeholder="会员手机号或昵称"
            clearable
            class="kw-input"
            :prefix-icon="Search"
            @keyup.enter="reload"
            @clear="reload"
          />
          <el-input
            v-model="filters.bizNo"
            placeholder="业务单号"
            clearable
            class="kw-input"
            @keyup.enter="reload"
            @clear="reload"
          />
          <el-button type="primary" :icon="Search" @click="reload">查询</el-button>
        </div>
        <div class="head-right">
          <span class="tip">搜一个不存在的手机号会得到空表，不会退化成全店消息</span>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="rows"
        class="notice-table"
        empty-text="本期没有符合条件的通知"
        @row-click="openDetail"
      >
        <el-table-column label="时间" width="118">
          <template #default="{ row }">
            <span class="t-line">{{ shortTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="分类" width="72">
          <template #default="{ row }">
            <el-tag size="small" :type="categoryTagType(row.category)" effect="plain">
              {{ categoryLabel(row.category) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="事件" width="108">
          <template #default="{ row }">
            <span class="event">{{ row.typeName || typeLabel(row.type) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="收件会员" width="168" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="t-line">{{ recipientText(row) }}</div>
            <div v-if="row.memberId" class="t-sub mono">会员 #{{ row.memberId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="标题 / 正文" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="t-line">{{ row.title }}</div>
            <div class="t-sub">{{ row.content }}</div>
          </template>
        </el-table-column>
        <el-table-column label="业务单号" width="148" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="mono">{{ bizText(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="84">
          <template #default="{ row }">
            <el-tag size="small" :type="readTagType(row.read)">{{ readText(row.read) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="读于" width="110">
          <template #default="{ row }">
            <span class="t-sub">{{ row.readAt ? shortTime(row.readAt) : '—' }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="page.no"
          :page-size="page.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="loadNotices"
        />
      </div>
    </div>

    <el-drawer v-model="detailVisible" :size="720" title="通知详情">
      <template v-if="current">
        <div class="detail-head">
          <el-tag size="small" :type="categoryTagType(current.category)" effect="plain">
            {{ categoryLabel(current.category) }}
          </el-tag>
          <strong>{{ current.typeName || typeLabel(current.type) }}</strong>
          <el-tag size="small" :type="readTagType(current.read)">{{ readText(current.read) }}</el-tag>
          <span class="mono">{{ current.type }}</span>
        </div>

        <div class="detail-block">
          <div class="kv">
            <span class="k">发出时间</span>
            <span class="v">{{ fullTime(current.createdAt) }}</span>
          </div>
          <div class="kv">
            <span class="k">收件会员</span>
            <span class="v">
              {{ recipientText(current) }}
              <span v-if="current.memberId" class="muted">会员 #{{ current.memberId }}</span>
            </span>
          </div>
          <div class="kv">
            <span class="k">业务对象</span>
            <span class="v">
              {{ bizTypeText(current.bizType) }}
              <span v-if="current.bizNo" class="mono"> · {{ current.bizNo }}</span>
            </span>
          </div>
          <div class="kv">
            <span class="k">已读时间</span>
            <span class="v">{{ current.readAt ? fullTime(current.readAt) : '买家还没读' }}</span>
          </div>
        </div>

        <div class="detail-block">
          <div class="block-title">标题</div>
          <div class="summary">{{ current.title }}</div>
        </div>

        <div class="detail-block">
          <div class="block-title">正文</div>
          <div class="content-text">{{ current.content }}</div>
        </div>

        <div class="detail-foot">
          <span class="muted">
            通知是业务旁路：状态流转成功后才发，发放失败只记日志不回滚业务；
            重复回调与追加包裹都不会再发第二条
          </span>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import {
  adminNotices,
  adminNoticeSummary,
  type AdminNoticeRow,
  type AdminNoticeSummary,
} from '../api'
import { fullTime, shortTime } from '../utils/operLog'
import {
  bizTypeText,
  bizText,
  categoryLabel,
  categoryTagType,
  daysText,
  queryOf,
  rateText,
  readTagType,
  readText,
  recipientText,
  summarize,
  typeLabel,
  TYPE_OPTIONS,
  type NoticeFilters,
} from '../utils/notices'

const days = ref(7)
const loading = ref(false)
const summary = ref<AdminNoticeSummary | null>(null)
const rows = ref<AdminNoticeRow[]>([])
const total = ref(0)
const filters = ref<NoticeFilters>({ memberKeyword: '', type: '', bizNo: '', read: null })
const page = ref({ no: 1, size: 20 })
const detailVisible = ref(false)
const current = ref<AdminNoticeRow | null>(null)

async function loadNotices() {
  const data = await adminNotices(queryOf(filters.value, days.value, page.value.no, page.value.size))
  rows.value = data.records || []
  total.value = data.total || 0
}

async function load() {
  loading.value = true
  try {
    summary.value = await adminNoticeSummary(days.value)
    await loadNotices()
  } finally {
    loading.value = false
  }
}

/** 切区间/筛选都回第一页，否则会停在第 5 页看到空表。 */
async function reload() {
  page.value.no = 1
  loading.value = true
  try {
    summary.value = await adminNoticeSummary(days.value)
    await loadNotices()
  } finally {
    loading.value = false
  }
}

function openDetail(row: AdminNoticeRow) {
  current.value = row
  detailVisible.value = true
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
  width: 112px;
}

.type-select {
  width: 208px;
}

.kw-input {
  width: 176px;
}

.tip {
  color: var(--yc-text-muted, #909399);
  font-size: 12px;
}

.notice-table {
  width: 100%;
}

.notice-table :deep(.el-table__row) {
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
  font-size: 12px;
  color: var(--el-text-color-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.event {
  font-weight: 600;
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
  gap: 8px;
  margin-bottom: 14px;
}

.detail-head strong {
  font-size: 15px;
}

.detail-block {
  border-top: 1px solid var(--el-border-color-lighter);
  padding: 12px 0;
}

.detail-block:first-of-type {
  border-top: none;
}

.kv {
  display: flex;
  gap: 12px;
  padding: 3px 0;
  font-size: 13px;
}

.kv .k {
  width: 68px;
  flex: none;
  color: var(--yc-text-muted, #909399);
}

.kv .v {
  flex: 1;
  word-break: break-all;
}

.block-title {
  font-size: 12px;
  color: var(--yc-text-muted, #909399);
  margin-bottom: 6px;
}

.summary {
  font-size: 14px;
  line-height: 1.6;
}

.content-text {
  font-size: 13px;
  line-height: 1.7;
  color: var(--el-text-color-regular);
  white-space: pre-wrap;
}

.detail-foot {
  border-top: 1px solid var(--el-border-color-lighter);
  padding-top: 12px;
}
</style>
