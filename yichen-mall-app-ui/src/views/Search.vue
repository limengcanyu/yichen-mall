<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import GoodsCard from '../components/GoodsCard.vue'
import CatalogFilter from '../components/CatalogFilter.vue'
import {
  DEFAULT_FILTER,
  buildCatalogParams,
  formatPriceRange,
  hasMore,
  type CatalogFilterState,
} from '../utils/catalog'

const route = useRoute()
const router = useRouter()
const keyword = ref((route.query.q as string) || '')
const goods = ref<any[]>([])
const searched = ref(false)
const loading = ref(false)
const loadingMore = ref(false)
const filters = ref<CatalogFilterState>({ ...DEFAULT_FILTER })
const pageNo = ref(1)
const total = ref(0)

const finished = computed(() => !hasMore(goods.value.length, total.value))
const rangeText = computed(() => formatPriceRange(filters.value.minPrice, filters.value.maxPrice))

const hotWords = ['手机', '耳机', '衬衫', '零食', '家居', '运动']

async function fetchPage(reset: boolean) {
  if (reset) {
    pageNo.value = 1
    goods.value = []
    total.value = 0
  }
  const data: any = await api.get('/mall/spus', {
    params: buildCatalogParams({ keyword: keyword.value, ...filters.value }, pageNo.value),
  })
  const records = data?.records || []
  total.value = data?.total || 0
  goods.value = reset ? records : goods.value.concat(records)
}

async function search() {
  if (!keyword.value.trim()) return
  searched.value = true
  loading.value = true
  try {
    await fetchPage(true)
  } finally {
    loading.value = false
  }
}

async function loadMore() {
  pageNo.value += 1
  try {
    await fetchPage(false)
  } finally {
    loadingMore.value = false
  }
}

async function onFilterChange(value: CatalogFilterState) {
  filters.value = value
  if (!searched.value) return
  loading.value = true
  try {
    await fetchPage(true)
  } finally {
    loading.value = false
  }
}

function useHot(w: string) {
  keyword.value = w
  search()
}

onMounted(() => {
  if (keyword.value) search()
})
</script>

<template>
  <div class="page search">
    <van-nav-bar left-arrow @click-left="router.back()">
      <template #title>
        <div class="search-box">
          <van-icon name="search" size="15" color="#9aa0b4" />
          <input v-model="keyword" placeholder="搜索商品" autofocus @keyup.enter="search" />
        </div>
      </template>
      <template #right>
        <span class="search-btn" @click="search">搜索</span>
      </template>
    </van-nav-bar>

    <div v-if="!searched">
      <div class="section-title">热门搜索</div>
      <div class="hot-words">
        <span v-for="w in hotWords" :key="w" class="hot-word" @click="useHot(w)">{{ w }}</span>
      </div>
    </div>

    <van-loading v-if="loading" size="20px" style="display: block; margin: 40px auto" />
    <template v-else-if="searched">
      <CatalogFilter
        :sort="filters.sort"
        :min-price="filters.minPrice"
        :max-price="filters.maxPrice"
        @change="onFilterChange"
      />
      <div v-if="goods.length" class="goods-grid">
        <GoodsCard v-for="g in goods" :key="g.id" :goods="g" />
      </div>
      <div v-else class="empty-tip">
        {{ rangeText ? `没有符合「${rangeText}」的商品` : `没有找到「${keyword}」相关商品` }}
      </div>
      <van-list
        v-if="goods.length"
        v-model:loading="loadingMore"
        :finished="finished"
        finished-text="没有更多了"
        @load="loadMore"
      />
    </template>
  </div>
</template>

<style scoped>
.search-box {
  display: flex;
  align-items: center;
  gap: 6px;
  background: #f2f3f8;
  border-radius: 16px;
  height: 32px;
  padding: 0 12px;
}
.search-box input {
  border: none;
  outline: none;
  background: transparent;
  font-size: 13px;
  width: 100%;
}
.search-btn {
  color: var(--brand);
  font-size: 14px;
  font-weight: 600;
}
.hot-words {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  padding: 0 14px;
}
.hot-word {
  padding: 7px 14px;
  background: #fff;
  border-radius: 16px;
  font-size: 13px;
  color: #5a6072;
}
.goods-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
  padding: 12px 14px;
}
</style>
