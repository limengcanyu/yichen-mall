<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../api'
import GoodsCard from '../components/GoodsCard.vue'
import { type BannerItem, bannerBg, bannerRoute, normalizeBanners } from '../utils/banner'
import { countdownText, flashLinesOf, flashTitleOf, type FlashSaleView } from '../utils/flashSale'
import { formatPrice } from '../utils/money'
import { openPicker, shopLabelText } from '../stores/shop'
import { loadCart } from '../stores/cart'

const router = useRouter()
const categories = ref<any[]>([])
const goods = ref<any[]>([])
const keyword = ref('')
const loading = ref(false)

// 运营位由管理端维护，接口为空/失败时 normalizeBanners 回退默认三条
const banners = ref<BannerItem[]>(normalizeBanners([]))
const activeBanner = ref(0)

/** 进行中的限时折扣：接口为空/失败时整条不渲染（M31） */
const flashSales = ref<FlashSaleView[]>([])
const flashNow = ref(Date.now())
let flashClock: ReturnType<typeof setInterval> | null = null
const flashLines = computed(() => flashLinesOf(flashSales.value, flashNow.value).slice(0, 8))
const flashTitle = computed(() => flashTitleOf(flashSales.value))
const flashEnd = computed(() => flashLines.value[0]?.endTime || '')
const flashCountdown = computed(() =>
  flashLines.value.length ? countdownText(flashEnd.value, flashNow.value) : '',
)

function openFlash(spuId?: number | null) {
  if (spuId) router.push(`/product/${spuId}`)
}

function bannerStyle(index: number): Record<string, string> {
  const banner = banners.value[index]
  if (banner?.imageUrl) {
    return {
      backgroundImage: `linear-gradient(90deg,rgba(17,24,39,.45),rgba(17,24,39,.1)), url("${banner.imageUrl}")`,
      backgroundSize: 'cover',
      backgroundPosition: 'center',
    }
  }
  return { background: bannerBg(index) }
}

function openBanner(index: number) {
  const target = bannerRoute(banners.value[index])
  if (target) router.push(target)
}

async function loadData() {
  loading.value = true
  try {
    const [cats, list, bannerList, sales]: any = await Promise.all([
      api.get('/mall/categories'),
      // 首页推荐位按销量倒序（已付款件数口径），比「最新上架」更像真商城
      api.get('/mall/spus', { params: { pageNo: 1, pageSize: 20, sort: 'sales' } }),
      // 运营位是锦上添花：单独兜住异常，别拖累分类和商品
      api.get('/mall/banners').catch(() => []),
      api.get('/mall/flash-sales').catch(() => []),
    ])
    categories.value = cats || []
    goods.value = list?.records || []
    banners.value = normalizeBanners(bannerList)
    flashSales.value = sales || []
    if (activeBanner.value >= banners.value.length) activeBanner.value = 0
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
/** 切店后商品/分类/活动都换了，已挂载的首页要重新拉一遍 */
function onShopChanged() {
  loadData()
  loadCart()
}
onMounted(() => {
  loadData()
  flashClock = setInterval(() => (flashNow.value = Date.now()), 1000)
  window.addEventListener('yc:shop-changed', onShopChanged)
})
onUnmounted(() => {
  window.removeEventListener('yc:shop-changed', onShopChanged)
  if (flashClock) clearInterval(flashClock)
})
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
        <div class="shop-chip" @click="openPicker">
          <van-icon name="shop-o" size="13" />
          <span class="shop-chip-name">{{ shopLabelText }}</span>
          <van-icon name="arrow-down" size="10" />
        </div>
      </div>
      <div class="search-bar" @click="search">
        <van-icon name="search" size="16" color="#9aa0b4" />
        <span>搜索你想要的商品</span>
      </div>
    </header>

    <div class="banner-wrap">
      <div
        class="banner"
        :class="{ clickable: !!bannerRoute(banners[activeBanner]) }"
        :style="bannerStyle(activeBanner)"
        @click="openBanner(activeBanner)"
      >
        <div class="banner-title">{{ banners[activeBanner].title }}</div>
        <div class="banner-sub">{{ banners[activeBanner].subtitle }}</div>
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

    <div v-if="flashLines.length" class="flash-strip">
      <div class="flash-head">
        <span class="flash-badge">限时折扣</span>
        <span class="flash-title">{{ flashTitle }}</span>
        <span class="flash-count">{{ flashCountdown }}</span>
      </div>
      <div class="flash-items">
        <div v-for="l in flashLines" :key="l.skuId" class="flash-item" @click="openFlash(l.spuId)">
          <div class="flash-name">{{ l.spuName || l.skuName }}</div>
          <div class="flash-price">
            <span class="now">¥{{ formatPrice(l.promoPrice) }}</span>
            <span class="was">¥{{ formatPrice(l.originPrice) }}</span>
          </div>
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
      热销推荐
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
.shop-chip {
  display: flex;
  align-items: center;
  gap: 4px;
  max-width: 42%;
  padding: 6px 10px;
  border-radius: 999px;
  font-size: 12px;
  color: #fff;
  background: rgba(255, 255, 255, 0.18);
  border: 1px solid rgba(255, 255, 255, 0.28);
  cursor: pointer;
}
.shop-chip-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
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
.banner.clickable {
  cursor: pointer;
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
.flash-strip {
  margin: 12px 14px 0;
  border-radius: 14px;
  padding: 12px 14px;
  background: linear-gradient(135deg, #fff1e8, #ffe4e6);
  border: 1px solid #ffd9c7;
}
.flash-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.flash-badge {
  background: linear-gradient(135deg, #f97316, #ef4444);
  color: #fff;
  font-size: 11px;
  font-weight: 700;
  border-radius: 4px;
  padding: 2px 6px;
}
.flash-title {
  font-size: 13px;
  font-weight: 600;
  color: #7c2d12;
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.flash-count {
  font-size: 11px;
  color: #ea580c;
  white-space: nowrap;
}
.flash-items {
  margin-top: 10px;
  display: flex;
  gap: 8px;
  overflow-x: auto;
  padding-bottom: 2px;
}
.flash-item {
  flex: 0 0 116px;
  background: #fff;
  border-radius: 10px;
  padding: 8px;
  box-shadow: 0 2px 8px rgba(234, 88, 12, 0.08);
}
.flash-name {
  font-size: 12px;
  color: #3f4254;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.flash-price {
  margin-top: 4px;
  display: flex;
  align-items: baseline;
  gap: 4px;
}
.flash-price .now {
  color: #ef4444;
  font-weight: 700;
  font-size: 14px;
}
.flash-price .was {
  color: #a3a8b8;
  font-size: 11px;
  text-decoration: line-through;
}
</style>
