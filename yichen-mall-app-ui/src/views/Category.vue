<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import { formatPrice } from '../utils/money'

const route = useRoute()
const router = useRouter()
const categories = ref<any[]>([])
const activeId = ref<number | null>(null)
const goods = ref<any[]>([])
const loading = ref(false)
const failedIds = ref<Set<number>>(new Set())

async function loadCats() {
  const data: any = await api.get('/mall/categories')
  categories.value = data || []
  const qid = Number(route.query.id)
  if (qid && categories.value.some(c => c.id === qid)) {
    activeId.value = qid
  } else if (categories.value.length) {
    activeId.value = categories.value[0].id
  }
  await loadGoods()
}

async function loadGoods() {
  loading.value = true
  try {
    const data: any = await api.get('/mall/spus', {
      params: { pageNo: 1, pageSize: 50, categoryId: activeId.value || undefined },
    })
    goods.value = data?.records || []
  } finally {
    loading.value = false
  }
}

function pick(id: number) {
  activeId.value = id
  loadGoods()
}
function search() {
  router.push('/search')
}

watch(
  () => route.query.id,
  () => loadCats(),
)
onMounted(loadCats)
</script>

<template>
  <div class="page category">
    <van-nav-bar title="商品分类" @click-right="search">
      <template #right><van-icon name="search" size="18" /></template>
    </van-nav-bar>
    <div class="cat-layout">
      <aside class="cat-side">
        <div
          v-for="c in categories"
          :key="c.id"
          class="cat-side-item"
          :class="{ active: c.id === activeId }"
          @click="pick(c.id)"
        >
          {{ c.name }}
        </div>
        <div v-if="!categories.length" class="empty-tip" style="padding: 20px 8px; font-size: 12px">
          暂无分类
        </div>
      </aside>
      <main class="cat-main">
        <div class="cat-head">
          {{ categories.find(c => c.id === activeId)?.name || '全部商品' }}
        </div>
        <van-loading v-if="loading" size="20px" style="display: block; margin: 40px auto" />
        <div v-else-if="goods.length" class="goods-list">
          <div
            v-for="g in goods"
            :key="g.id"
            class="goods-row"
            @click="router.push(`/product/${g.id}`)"
          >
            <div class="row-cover">
              <img
                v-if="g.mainImage && !failedIds.has(g.id)"
                :src="g.mainImage"
                :alt="g.name"
                @error="failedIds.add(g.id)"
              />
              <div v-else class="goods-img">{{ g.name?.slice(0, 1) }}</div>
            </div>
            <div class="row-info">
              <div class="row-name">{{ g.name }}</div>
              <div class="row-sub muted">{{ g.subTitle }}</div>
              <div class="row-bottom">
                <span class="price"
                  ><span class="price-symbol">¥</span>{{ formatPrice(g.price) }}</span
                >
                <van-icon name="arrow" color="#c4c8d4" />
              </div>
            </div>
          </div>
        </div>
        <div v-else class="empty-tip">该分类暂无商品</div>
      </main>
    </div>
  </div>
</template>

<style scoped>
.cat-layout {
  display: flex;
  height: calc(100vh - 46px - 52px);
}
.cat-side {
  width: 92px;
  background: #f1f2f8;
  overflow-y: auto;
  flex-shrink: 0;
}
.cat-side-item {
  padding: 14px 8px;
  text-align: center;
  font-size: 13px;
  color: #61677c;
  position: relative;
}
.cat-side-item.active {
  background: #fff;
  color: var(--brand);
  font-weight: 700;
}
.cat-side-item.active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  transform: translateY(-50%);
  width: 3px;
  height: 18px;
  background: var(--brand);
  border-radius: 0 2px 2px 0;
}
.cat-main {
  flex: 1;
  overflow-y: auto;
  padding: 0 12px 20px;
}
.cat-head {
  font-size: 13px;
  font-weight: 700;
  padding: 12px 2px;
}
.goods-row {
  display: flex;
  gap: 10px;
  padding: 8px 0;
  border-bottom: 1px solid var(--line);
}
.row-cover {
  width: 84px;
  height: 84px;
  border-radius: 8px;
  overflow: hidden;
  flex-shrink: 0;
}
.row-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.row-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.row-name {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.4;
}
.row-sub {
  font-size: 12px;
  margin-top: 4px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.row-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: auto;
}
</style>
