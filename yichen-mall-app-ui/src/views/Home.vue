<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../api'
import GoodsCard from '../components/GoodsCard.vue'

const router = useRouter()
const categories = ref<any[]>([])
const goods = ref<any[]>([])
const keyword = ref('')
const loading = ref(false)

const banners = [
  {
    title: '易用的电商底座',
    sub: '简易 · 变易 · 不易',
    bg: 'linear-gradient(135deg,#6366f1,#4338ca)',
  },
  { title: '新品上架', sub: '发现生活好物', bg: 'linear-gradient(135deg,#f97316,#ef4444)' },
  { title: '限时特惠', sub: '精选商品 放心购', bg: 'linear-gradient(135deg,#0ea5e9,#2563eb)' },
]
const activeBanner = ref(0)

async function loadData() {
  loading.value = true
  try {
    const [cats, list]: any = await Promise.all([
      api.get('/mall/categories'),
      api.get('/mall/spus', { params: { pageNo: 1, pageSize: 20 } }),
    ])
    categories.value = cats || []
    goods.value = list?.records || []
  } finally {
    loading.value = false
  }
}

function goCategory(id: number) {
  router.push({ path: '/category', query: { id: String(id) } })
}
const GRADIENTS = [
  'linear-gradient(135deg,#6366f1,#4338ca)',
  'linear-gradient(135deg,#f97316,#ea580c)',
  'linear-gradient(135deg,#06b6d4,#0284c7)',
  'linear-gradient(135deg,#10b981,#059669)',
  'linear-gradient(135deg,#ec4899,#db2777)',
]
function catGradient(i: number): string {
  return GRADIENTS[i % GRADIENTS.length]
}
function search() {
  router.push({ path: '/search', query: keyword.value ? { q: keyword.value } : {} })
}
onMounted(loadData)
</script>

<template>
  <div class="page home">
    <header class="hero">
      <div class="hero-top">
        <div class="brand">
          <span class="brand-mark">易</span>
          <div>
            <div class="brand-name">易宸商城</div>
            <div class="brand-slogan">易用的电商底座</div>
          </div>
        </div>
        <van-icon name="bell-o" size="20" color="#fff" />
      </div>
      <div class="search-bar" @click="search">
        <van-icon name="search" size="16" color="#9aa0b4" />
        <span>搜索你想要的商品</span>
      </div>
    </header>

    <div class="banner-wrap">
      <div class="banner" :style="{ background: banners[activeBanner].bg }">
        <div class="banner-title">{{ banners[activeBanner].title }}</div>
        <div class="banner-sub">{{ banners[activeBanner].sub }}</div>
        <div class="banner-dots">
          <i
            v-for="(b, i) in banners"
            :key="i"
            :class="{ on: i === activeBanner }"
            @click="activeBanner = i"
          ></i>
        </div>
      </div>
    </div>

    <div class="section-title">分类导航</div>
    <div class="category-grid">
      <div
        v-for="(c, i) in categories.slice(0, 10)"
        :key="c.id"
        class="category-item"
        @click="goCategory(c.id)"
      >
        <div class="cat-icon" :style="{ background: catGradient(i) }">{{ c.name.slice(0, 1) }}</div>
        <span>{{ c.name }}</span>
      </div>
      <div v-if="!categories.length" class="muted" style="font-size: 12px; padding: 10px">
        暂无分类
      </div>
    </div>

    <div class="section-title">
      为你推荐
      <span class="section-more" @click="search">查看全部 ›</span>
    </div>
    <div v-if="goods.length" class="goods-grid">
      <GoodsCard v-for="g in goods" :key="g.id" :goods="g" />
    </div>
    <div v-else-if="!loading" class="empty-tip">暂无上架商品，去管理后台上架一些吧</div>
    <van-loading v-if="loading" size="20px" style="display: block; margin: 30px auto" />
  </div>
</template>

<style scoped>
.hero {
  background: linear-gradient(135deg, #6366f1 0%, #4f46e5 55%, #3730a3 100%);
  padding: 20px 16px 42px;
  color: #fff;
  border-bottom-left-radius: 20px;
  border-bottom-right-radius: 20px;
}
.hero-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
}
.brand-mark {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.2);
  display: grid;
  place-items: center;
  font-size: 18px;
  font-weight: 800;
}
.brand-name {
  font-size: 17px;
  font-weight: 700;
}
.brand-slogan {
  font-size: 11px;
  opacity: 0.8;
  margin-top: 1px;
}
.search-bar {
  margin-top: 18px;
  background: #fff;
  border-radius: 20px;
  height: 36px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 14px;
  color: #9aa0b4;
  font-size: 13px;
}
.banner-wrap {
  margin: -30px 14px 0;
  position: relative;
  z-index: 2;
}
.banner {
  height: 120px;
  border-radius: 14px;
  padding: 22px 20px;
  color: #fff;
  position: relative;
  box-shadow: 0 8px 20px rgba(79, 70, 229, 0.2);
}
.banner-title {
  font-size: 22px;
  font-weight: 800;
}
.banner-sub {
  font-size: 13px;
  opacity: 0.85;
  margin-top: 6px;
}
.banner-dots {
  position: absolute;
  bottom: 12px;
  right: 16px;
  display: flex;
  gap: 5px;
}
.banner-dots i {
  width: 6px;
  height: 6px;
  border-radius: 3px;
  background: rgba(255, 255, 255, 0.5);
}
.banner-dots i.on {
  width: 16px;
  background: #fff;
}
.category-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 10px 4px;
  padding: 4px 14px 6px;
}
.category-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  font-size: 11px;
}
.cat-icon {
  width: 44px;
  height: 44px;
  border-radius: 14px;
  color: #fff;
  display: grid;
  place-items: center;
  font-size: 18px;
  font-weight: 700;
  box-shadow: 0 4px 10px rgba(79, 70, 229, 0.18);
}
.goods-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
  padding: 0 14px;
}
</style>
