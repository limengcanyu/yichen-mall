<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { isMember, myFavorites, removeFavorite } from '../api'
import { canOpenDetail, emptyText, loginRequiredText, offShelfText } from '../utils/favorite'
import { formatPrice } from '../utils/money'

const router = useRouter()
const logged = ref(isMember())
const items = ref<any[]>([])
const total = ref(0)
const pageNo = ref(1)
const loading = ref(false)
const removingId = ref<number | null>(null)

const hasMore = computed(() => items.value.length < total.value)
const countText = computed(() => (total.value > 0 ? `共 ${total.value} 件` : ''))

onMounted(load)

async function load(reset = true) {
  if (!logged.value) return
  loading.value = true
  try {
    if (reset) pageNo.value = 1
    const data: any = await myFavorites(pageNo.value, 20)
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

async function cancelFavorite(item: any) {
  if (removingId.value) return
  try {
    await showConfirmDialog({ title: '取消收藏', message: `不再收藏「${item.name}」？` })
  } catch {
    return
  }
  removingId.value = item.spuId
  try {
    await removeFavorite(item.spuId)
    items.value = items.value.filter(i => i.spuId !== item.spuId)
    total.value = Math.max(0, total.value - 1)
    showToast('已取消收藏')
  } catch {
    /* 拦截器已 toast */
  } finally {
    removingId.value = null
  }
}
</script>

<template>
  <div class="page favorites">
    <van-nav-bar title="我的收藏" left-arrow @click-left="router.back()">
      <template v-if="logged" #right>
        <span class="nav-count">{{ countText }}</span>
      </template>
    </van-nav-bar>

    <div v-if="!logged" class="guest-card">
      <van-icon name="like-o" size="44" color="#c4c8d4" />
      <div class="guest-title">{{ loginRequiredText('favorites') }}</div>
      <van-button type="primary" round size="small" @click="router.push('/login')"
        >去登录</van-button
      >
    </div>

    <template v-else>
      <div v-if="items.length" class="fav-list">
        <div
          v-for="item in items"
          :key="item.spuId"
          class="fav-card"
          :class="{ off: !item.onSale }"
          @click="open(item)"
        >
          <div class="thumb">
            <img v-if="item.mainImage" :src="item.mainImage" :alt="item.name" loading="lazy" />
            <div v-else class="thumb-fallback">{{ (item.name || '商')[0] }}</div>
          </div>
          <div class="fav-main">
            <div class="fav-name">{{ item.name }}</div>
            <div v-if="item.subTitle" class="fav-sub">{{ item.subTitle }}</div>
            <div class="fav-foot">
              <span class="fav-price"
                ><span class="price-symbol">¥</span>{{ formatPrice(item.price) }}</span
              >
              <span v-if="offShelfText(item)" class="off-tag">{{ offShelfText(item) }}</span>
              <span v-else class="fav-sold">已售 {{ item.soldCount || 0 }}</span>
            </div>
          </div>
          <van-button
            size="mini"
            plain
            round
            class="fav-btn"
            :loading="removingId === item.spuId"
            @click.stop="cancelFavorite(item)"
            >取消收藏</van-button
          >
        </div>
      </div>

      <div v-else-if="!loading" class="empty-card">
        <van-icon name="like-o" size="44" color="#c4c8d4" />
        <div class="guest-title">{{ emptyText('favorites') }}</div>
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
        >加载更多收藏</van-button
      >
    </template>
  </div>
</template>

<style scoped>
.nav-count {
  font-size: 12px;
  color: var(--muted);
}
.fav-list {
  padding: 10px 12px 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.fav-card {
  display: flex;
  align-items: center;
  gap: 12px;
  background: #fff;
  border-radius: 14px;
  padding: 12px;
  box-shadow: 0 4px 14px rgba(30, 30, 70, 0.05);
}
.fav-card.off .thumb,
.fav-card.off .fav-main {
  opacity: 0.55;
}
.thumb {
  width: 82px;
  height: 82px;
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
  font-size: 26px;
  color: #c4c8d4;
}
.fav-main {
  flex: 1;
  min-width: 0;
}
.fav-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--ink);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.fav-sub {
  font-size: 12px;
  color: var(--muted);
  margin-top: 3px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.fav-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}
.fav-price {
  font-size: 15px;
  font-weight: 700;
  color: var(--price);
}
.fav-sold {
  font-size: 11px;
  color: var(--muted);
}
.off-tag {
  font-size: 10px;
  color: #8a90a5;
  background: #f0f1f7;
  border-radius: 8px;
  padding: 1px 6px;
}
.fav-btn {
  flex-shrink: 0;
  color: var(--muted);
  border-color: var(--line);
  font-size: 11px;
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
