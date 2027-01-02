<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { isMember, myConsults, type MineConsult } from '../api'
import {
  CONSULT_TABS,
  consultTime,
  mineEmptyHint,
  noReplyHint,
  replyPreview,
  statusLabel,
} from '../utils/consult'

const router = useRouter()
const logged = ref(isMember())
const loading = ref(false)
const activeTab = ref<number | null>(null)
const rows = ref<MineConsult[]>([])
const total = ref(0)
const page = ref(1)
const size = 10

const hasMore = computed(() => rows.value.length < total.value)

onMounted(async () => {
  if (!logged.value) return
  await reload()
})

async function fetchPage(reset: boolean) {
  loading.value = true
  try {
    if (reset) {
      page.value = 1
      rows.value = []
    }
    const data = await myConsults({ status: activeTab.value, pageNo: page.value, pageSize: size })
    rows.value = page.value === 1 ? data.records : [...rows.value, ...data.records]
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

async function reload() {
  await fetchPage(true)
}

async function loadMore() {
  page.value += 1
  await fetchPage(false)
}

async function onTab(value: number | null) {
  activeTab.value = value
  await reload()
}
</script>

<template>
  <div class="page consults">
    <van-nav-bar title="我的咨询" left-arrow @click-left="router.back()" />

    <div v-if="!logged" class="empty">
      <van-icon name="chat-o" size="40" />
      <div class="empty-text">登录会员后可以查看自己问过的商品问题</div>
      <van-button type="primary" round size="small" @click="router.push('/login')">去登录</van-button>
    </div>

    <template v-else>
      <div class="tab-row">
        <div
          v-for="tab in CONSULT_TABS"
          :key="String(tab.value)"
          class="tab-pill"
          :class="{ active: activeTab === tab.value }"
          @click="onTab(tab.value)"
        >
          {{ tab.label }}
        </div>
      </div>

      <div v-if="!rows.length && !loading" class="empty">
        <van-icon name="chat-o" size="40" />
        <div class="empty-text">{{ mineEmptyHint(activeTab) }}</div>
        <van-button type="primary" round size="small" @click="router.push('/home')">去逛逛</van-button>
      </div>

      <div
        v-for="row in rows"
        :key="row.id"
        class="consult-card"
        @click="router.push(`/product/${row.spuId}`)"
      >
        <div class="card-head">
          <img v-if="row.mainImage" :src="row.mainImage" class="thumb" alt="商品图" />
          <div class="head-main">
            <div class="spu-name">{{ row.spuName }}</div>
            <div class="meta">
              <span class="cat" :class="`st-${row.status}`">{{ row.statusName || statusLabel(row.status) }}</span>
              <span class="time">{{ consultTime(row.createdAt) }}</span>
            </div>
          </div>
        </div>
        <div class="question">问：{{ row.question }}</div>
        <div v-if="row.replyContent" class="reply">
          <div class="reply-head">
            <span class="who">商家回复</span>
            <span class="time">{{ consultTime(row.repliedAt) }}</span>
          </div>
          <div class="reply-text">{{ replyPreview(row.replyContent, 80) }}</div>
        </div>
        <div v-else class="waiting">{{ noReplyHint(row.status) }}</div>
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
.consults {
  background: #f5f6fa;
  min-height: 100vh;
  padding-bottom: 24px;
}
.tab-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px 4px;
  flex-wrap: wrap;
}
.tab-pill {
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
.consult-card {
  margin: 10px 14px 0;
  padding: 12px 14px;
  background: #fff;
  border-radius: 12px;
  cursor: pointer;
}
.card-head {
  display: flex;
  gap: 10px;
}
.thumb {
  width: 52px;
  height: 52px;
  border-radius: 8px;
  object-fit: cover;
  flex: 0 0 52px;
  background: #f0f1f6;
}
.head-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
}
.spu-name {
  font-size: 14px;
  color: #1f2430;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.meta {
  display: flex;
  align-items: center;
  gap: 8px;
}
.cat {
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #fff4e6;
  color: #ff8f1f;
}
.cat.st-1 {
  background: #e9f8ef;
  color: #12b76a;
}
.cat.st-2 {
  background: #f1f2f6;
  color: #9ca3af;
}
.time {
  font-size: 11px;
  color: #9ca3af;
}
.question {
  margin-top: 10px;
  font-size: 13px;
  line-height: 1.6;
  color: #4a4f60;
  word-break: break-word;
}
.reply {
  margin-top: 8px;
  padding: 8px 10px;
  background: #f7f8fc;
  border-radius: 8px;
}
.reply-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.reply-head .who {
  font-size: 11px;
  color: #4f46e5;
}
.reply-head .time {
  margin-left: auto;
}
.reply-text {
  margin-top: 4px;
  font-size: 13px;
  line-height: 1.6;
  color: #1f2430;
  word-break: break-word;
}
.waiting {
  margin-top: 8px;
  font-size: 12px;
  color: #9ca3af;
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
  text-align: center;
  line-height: 1.6;
}
</style>
