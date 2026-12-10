<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import GoodsCard from '../components/GoodsCard.vue'

const route = useRoute()
const router = useRouter()
const keyword = ref((route.query.q as string) || '')
const goods = ref<any[]>([])
const searched = ref(false)
const loading = ref(false)

const hotWords = ['手机', '耳机', '衬衫', '零食', '家居', '运动']

async function search() {
  if (!keyword.value.trim()) return
  loading.value = true
  searched.value = true
  try {
    const data: any = await api.get('/mall/spus', {
      params: { pageNo: 1, pageSize: 50, keyword: keyword.value.trim() },
    })
    goods.value = data?.records || []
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
      <div v-if="goods.length" class="goods-grid">
        <GoodsCard v-for="g in goods" :key="g.id" :goods="g" />
      </div>
      <div v-else class="empty-tip">没有找到「{{ keyword }}」相关商品</div>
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
