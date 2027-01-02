<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'
import {
  isMember,
  myNotices,
  noticeUnreadCounts,
  readAllNotices,
  readNotice,
  type NoticeItem,
  type NoticeUnreadCounts,
} from '../api'
import { NOTICE_TABS, canReadAll, categoryLabel, noticeLink, noticeTime, typeLabel } from '../utils/notice'

const router = useRouter()
const logged = ref(isMember())
const loading = ref(false)
const activeTab = ref(0)
const unreadOnly = ref(false)
const counts = ref<NoticeUnreadCounts | null>(null)
const rows = ref<NoticeItem[]>([])
const total = ref(0)
const page = ref(1)
const size = 20

const hasMore = computed(() => rows.value.length < total.value)
const tabs = computed(() =>
  NOTICE_TABS.map(tab => ({
    ...tab,
    badge: tab.value === 0 ? counts.value?.total ?? 0 : unreadOf(tab.value),
  })),
)

function unreadOf(category: number): number {
  if (category === 1) return counts.value?.trade ?? 0
  if (category === 2) return counts.value?.aftersale ?? 0
  if (category === 3) return counts.value?.member ?? 0
  return 0
}

onMounted(async () => {
  if (!logged.value) return
  await Promise.all([loadCounts(), reload()])
})

async function loadCounts() {
  try {
    counts.value = await noticeUnreadCounts()
  } catch {
    counts.value = null
  }
}

async function fetchPage(reset: boolean) {
  loading.value = true
  try {
    const data = await myNotices({
      category: activeTab.value || null,
      unreadOnly: unreadOnly.value,
      page: reset ? 1 : page.value,
      size,
    })
    rows.value = reset ? data.records || [] : rows.value.concat(data.records || [])
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

async function reload() {
  page.value = 1
  await fetchPage(true)
}

/** Vant 的「加载更多」：没有下一页时不能把页码加上去，否则会停在空页。 */
async function loadMore() {
  if (!hasMore.value || loading.value) return
  page.value += 1
  await fetchPage(false)
}

async function onTab(value: number) {
  activeTab.value = value
  await reload()
}

async function toggleUnread() {
  unreadOnly.value = !unreadOnly.value
  await reload()
}

/** 点一条：先标已读（幂等），再按业务归属跳转；跳不动也留下已读状态。 */
async function open(row: NoticeItem) {
  if (!row.read) {
    try {
      await readNotice(row.id)
      row.read = true
      row.readAt = new Date().toISOString().slice(0, 19)
      await loadCounts()
    } catch {
      /* 已读失败不阻断查看 */
    }
  }
  const link = noticeLink(row)
  if (link) router.push(link)
}

async function readAll() {
  if (!canReadAll(counts.value)) return
  try {
    const updated = await readAllNotices()
    showToast(updated > 0 ? `已标为已读 ${updated} 条` : '没有未读消息')
    await Promise.all([loadCounts(), reload()])
  } catch {
    showToast('操作失败，请稍后重试')
  }
}
</script>

<template>
  <div class="page notices">
    <van-nav-bar title="我的消息" left-arrow @click-left="router.back()">
      <template v-if="logged" #right>
        <span class="nav-action" :class="{ dim: !canReadAll(counts) }" @click="readAll">全部已读</span>
      </template>
    </van-nav-bar>

    <div v-if="!logged" class="empty">
      <van-icon name="chat-o" size="40" />
      <div class="empty-text">登录后查看订单与售后的消息通知</div>
      <van-button type="primary" round size="small" @click="router.push('/login')">去登录</van-button>
    </div>

    <template v-else>
      <div class="tab-row">
        <div
          v-for="tab in tabs"
          :key="tab.value"
          class="tab-pill"
          :class="{ active: activeTab === tab.value }"
          @click="onTab(tab.value)"
        >
          {{ tab.label }}
          <span v-if="tab.badge" class="pill-count">{{ tab.badge }}</span>
        </div>
        <div class="unread-toggle" :class="{ on: unreadOnly }" @click="toggleUnread">
          <van-icon :name="unreadOnly ? 'checked' : 'circle'" size="12" />
          只看未读
        </div>
      </div>

      <div v-if="!rows.length && !loading" class="empty">
        <van-icon name="chat-o" size="40" />
        <div class="empty-text">{{ unreadOnly ? '没有未读消息' : '还没有消息，下单后会自动通知你' }}</div>
      </div>

      <div
        v-for="row in rows"
        :key="row.id"
        class="notice-card"
        :class="{ unread: !row.read }"
        @click="open(row)"
      >
        <div class="notice-head">
          <span class="cat" :class="`cat-${row.category}`">{{ categoryLabel(row.category) }}</span>
          <strong class="title">{{ row.title }}</strong>
          <span v-if="!row.read" class="dot" />
        </div>
        <div class="content">{{ row.content }}</div>
        <div class="meta">
          <span class="kind">{{ typeLabel(row) }}</span>
          <span v-if="row.bizNo" class="no">{{ row.bizNo }}</span>
          <span class="time">{{ noticeTime(row.createdAt) }}</span>
        </div>
      </div>

      <div v-if="rows.length" class="more">
        <van-button
          v-if="hasMore"
          size="small"
          round
          plain
          type="primary"
          :loading="loading"
          @click="loadMore"
          >加载更多</van-button
        >
        <span v-else class="muted">共 {{ total }} 条，没有更多了</span>
      </div>
    </template>
  </div>
</template>

<style scoped>
.notices {
  background: #f5f6fa;
  min-height: 100vh;
  padding-bottom: 24px;
}
.nav-action {
  color: #4f46e5;
  font-size: 13px;
}
.nav-action.dim {
  color: #c4c8d4;
}
.tab-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px 4px;
  flex-wrap: wrap;
}
.tab-pill {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 5px 12px;
  border-radius: 999px;
  background: #fff;
  font-size: 13px;
  color: #4a4f60;
  cursor: pointer;
}
.tab-pill.active {
  background: #4f46e5;
  color: #fff;
}
.pill-count {
  font-size: 11px;
  padding: 0 5px;
  border-radius: 999px;
  background: #ff5a5f;
  color: #fff;
}
.unread-toggle {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: #9ca3af;
  cursor: pointer;
}
.unread-toggle.on {
  color: #4f46e5;
}
.notice-card {
  margin: 10px 14px 0;
  padding: 12px 14px;
  background: #fff;
  border-radius: 12px;
  cursor: pointer;
}
.notice-card.unread {
  box-shadow: inset 3px 0 0 #4f46e5;
}
.notice-head {
  display: flex;
  align-items: center;
  gap: 6px;
}
.cat {
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #eef1ff;
  color: #4f46e5;
}
.cat.cat-2 {
  background: #fff4e6;
  color: #ff8f1f;
}
.cat.cat-3 {
  background: #e9f8ef;
  color: #12b76a;
}
.title {
  flex: 1;
  font-size: 14px;
  color: #1f2430;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #ff5a5f;
}
.content {
  margin-top: 6px;
  font-size: 13px;
  line-height: 1.6;
  color: #4a4f60;
}
.meta {
  margin-top: 8px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  color: #9ca3af;
}
.meta .no {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.meta .time {
  margin-left: auto;
}
.more {
  display: flex;
  justify-content: center;
  padding: 14px 0 4px;
}
.muted {
  font-size: 12px;
  color: #9ca3af;
}
.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 60px 24px;
  color: #9ca3af;
}
.empty-text {
  font-size: 13px;
}
</style>
