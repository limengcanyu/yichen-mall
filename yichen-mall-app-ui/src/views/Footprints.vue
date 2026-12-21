<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { clearFootprints, isMember, myFootprints } from '../api'
import {
  canOpenDetail,
  emptyText,
  footprintCountText,
  groupByDay,
  loginRequiredText,
  offShelfText,
  viewCountText,
} from '../utils/favorite'
import { formatPrice } from '../utils/money'

const router = useRouter()
const logged = ref(isMember())
const items = ref<any[]>([])
const total = ref(0)
const pageNo = ref(1)
const loading = ref(false)

const groups = computed(() => groupByDay(items.value, 'viewedAt'))
const hasMore = computed(() => items.value.length < total.value)

onMounted(load)

async function load(reset = true) {
  if (!logged.value) return
  loading.value = true
  try {
    if (reset) pageNo.value = 1
    const data: any = await myFootprints(pageNo.value, 20)
    const records = data?.records || []
    items.value = reset ? records : [...items.value, ...records]
    total.value = Number(data?.total || 0)
  } catch {
    if (reset) items.value = []
  } finally {
    loading.value = false
  }
}

async function loadMore() {
  pageNo.value += 1
  await load(false)
}

function open(item: any) {
  if (!canOpenDetail(item)) return showToast('商品已下架')
  router.push(`/product/${item.spuId}`)
}

async function clearAll() {
  if (!items.value.length) return
  try {
    await showConfirmDialog({
      title: '清空足迹',
      message: '清空后不再保留浏览记录，收藏不受影响。',
      confirmButtonText: '清空',
    })
  } catch {
    return
  }
  try {
    const data: any = await clearFootprints()
    items.value = []
    total.value = 0
    showToast(`已清空 ${data?.cleared ?? 0} 条足迹`)
  } catch {
    /* 拦截器已 toast */
  }
}
</script>

<template>
  <div class="page footprints">
    <van-nav-bar title="浏览足迹" left-arrow @click-left="router.back()">
      <template v-if="logged && items.length" #right>
        <span class="nav-clear" @click="clearAll">清空</span>
      </template>
    </van-nav-bar>

    <div v-if="!logged" class="guest-card">
      <van-icon name="clock-o" size="44" color="#c4c8d4" />
      <div class="guest-title">{{ loginRequiredText('footprints') }}</div>
      <van-button type="primary" round size="small" @click="router.push('/login')"
        >去登录</van-button
      >
    </div>

    <template v-else>
      <div v-if="items.length" class="fp-head">
        <span>{{ footprintCountText(total) }}</span>
        <span class="fp-limit">按最近浏览时间排序 · 只保留最近 200 条</span>
      </div>

      <div v-for="group in groups" :key="group.key" class="fp-group">
        <div class="fp-day">{{ group.label }}</div>
        <div class="fp-list">
          <div
            v-for="item in group.items"
            :key="item.spuId"
            class="fp-card"
            :class="{ off: !item.onSale }"
            @click="open(item)"
          >
            <div class="thumb">
              <img v-if="item.mainImage" :src="item.mainImage" :alt="item.name" loading="lazy" />
              <div v-else class="thumb-fallback">{{ (item.name || '商')[0] }}</div>
            </div>
            <div class="fp-main">
              <div class="fp-name">{{ item.name }}</div>
              <div class="fp-meta">
                <span class="fp-price"
                  ><span class="price-symbol">¥</span>{{ formatPrice(item.price) }}</span
                >
                <span v-if="offShelfText(item)" class="off-tag">{{ offShelfText(item) }}</span>
                <span v-if="viewCountText(item.viewCount)" class="fp-view">{{
                  viewCountText(item.viewCount)
                }}</span>
              </div>
            </div>
            <van-icon name="arrow" color="#c4c8d4" />
          </div>
        </div>
      </div>

      <div v-if="!items.length && !loading" class="empty-card">
        <van-icon name="clock-o" size="44" color="#c4c8d4" />
        <div class="guest-title">{{ emptyText('footprints') }}</div>
        <van-button size="small" round plain type="primary" @click="router.push('/home')"
          >去逛逛</van-button
        >
      </div>

      <van-button
        v-if="hasMore"
        size="small"
        plain
        round
        block
        class="more-btn"
        :loading="loading"
        @click="loadMore"
        >加载更多足迹</van-button
      >
    </template>
  </div>
</template>

<style scoped>
.nav-clear {
  font-size: 13px;
  color: var(--price);
}
.fp-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 16px 2px;
  font-size: 12px;
  color: var(--muted);
}
.fp-limit {
  font-size: 10px;
  opacity: 0.8;
}
.fp-group {
  margin-top: 10px;
}
.fp-day {
  font-size: 12px;
  font-weight: 600;
  color: #5a6072;
  padding: 4px 16px 8px;
}
.fp-list {
  background: #fff;
  margin: 0 12px;
  border-radius: 14px;
  overflow: hidden;
  box-shadow: 0 4px 14px rgba(30, 30, 70, 0.05);
}
.fp-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border-bottom: 1px solid var(--line);
}
.fp-card:last-child {
  border-bottom: none;
}
.fp-card.off .thumb,
.fp-card.off .fp-main {
  opacity: 0.55;
}
.thumb {
  width: 62px;
  height: 62px;
  border-radius: 10px;
  overflow: hidden;
  flex-shrink: 0;
  background: #f0f1f7;
}
.thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.thumb-fallback {
  width: 100%;
  height: 100%;
  display: grid;
  place-items: center;
  font-size: 22px;
  color: #c4c8d4;
}
.fp-main {
  flex: 1;
  min-width: 0;
}
.fp-name {
  font-size: 14px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.fp-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}
.fp-price {
  font-size: 14px;
  font-weight: 700;
  color: var(--price);
}
.fp-view {
  font-size: 10px;
  color: var(--muted);
}
.off-tag {
  font-size: 10px;
  color: #8a90a5;
  background: #f0f1f7;
  border-radius: 8px;
  padding: 1px 6px;
}
.guest-card,
.empty-card {
  margin: 40px 24px 0;
  padding: 34px 20px;
  background: #fff;
  border-radius: 16px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  box-shadow: 0 6px 20px rgba(30, 30, 70, 0.05);
}
.guest-title {
  font-size: 13px;
  color: var(--muted);
  text-align: center;
}
.more-btn {
  margin: 12px 16px 0;
  width: calc(100% - 32px);
  color: var(--muted);
  border-color: var(--line);
}
</style>
