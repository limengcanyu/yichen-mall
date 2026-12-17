<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { formatPrice } from '../utils/money'

const props = defineProps<{ goods: any }>()
const router = useRouter()
const imgFailed = ref(false)

function open() {
  router.push(`/product/${props.goods.id}`)
}

function imageUrl(goods: any): string {
  return goods.mainImage || ''
}

function initial(goods: any): string {
  return (goods.name || '易').trim().slice(0, 1)
}
</script>

<template>
  <div class="goods-card" @click="open">
    <div class="goods-cover">
      <img
        v-if="imageUrl(goods) && !imgFailed"
        :src="imageUrl(goods)"
        :alt="goods.name"
        @error="imgFailed = true"
      />
      <div v-else class="goods-img">{{ initial(goods) }}</div>
    </div>
    <div class="goods-info">
      <div class="goods-name">{{ goods.name }}</div>
      <div v-if="goods.subTitle" class="goods-sub">{{ goods.subTitle }}</div>
      <div v-if="goods.commentCount" class="goods-score">
        <van-icon name="star" color="#ffb400" size="10" />
        <span class="score-val">{{ Number(goods.score || 0).toFixed(1) }}</span>
        <span class="muted">· {{ goods.commentCount }} 条评价</span>
      </div>
      <div class="goods-bottom">
        <span class="price"
          ><span class="price-symbol">¥</span
          ><span class="price-int">{{ formatPrice(goods.price) }}</span></span
        >
        <span v-if="goods.soldCount" class="sold muted">已售 {{ goods.soldCount }}</span>
        <van-icon name="cart-o" class="cart-icon" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.goods-card {
  background: var(--card);
  border-radius: 12px;
  overflow: hidden;
  box-shadow: 0 2px 10px rgba(30, 30, 70, 0.04);
}
.goods-cover {
  width: 100%;
  aspect-ratio: 1;
  overflow: hidden;
  background: #f0f1f7;
}
.goods-info {
  padding: 8px 10px 10px;
}
.goods-name {
  font-size: 13px;
  line-height: 1.4;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.goods-sub {
  font-size: 11px;
  color: var(--muted);
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.goods-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 6px;
}
.sold {
  margin-left: auto;
  margin-right: 6px;
  font-size: 11px;
}
.goods-score {
  display: flex;
  align-items: center;
  gap: 2px;
  font-size: 11px;
  margin-top: 3px;
}
.score-val {
  color: #ffb400;
  font-weight: 600;
}
.cart-icon {
  color: var(--brand);
  font-size: 18px;
}
</style>
