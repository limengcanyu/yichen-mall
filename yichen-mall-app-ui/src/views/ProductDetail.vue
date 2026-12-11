<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showToast } from 'vant'
import { api } from '../api'
import { addToCart } from '../stores/cart'

const route = useRoute()
const router = useRouter()
const goods = ref<any>(null)
const skuId = ref<number | null>(null)
const quantity = ref(1)
const showSku = ref(false)
const imgFailed = ref(false)

const chosenSku = computed(() => goods.value?.skus?.find((s: any) => s.id === skuId.value))

async function load() {
  try {
    goods.value = await api.get(`/mall/spus/${route.params.id}`)
    if (goods.value?.skus?.length) {
      skuId.value = goods.value.skus[0].id
    }
  } catch {
    showToast('商品不存在或已下架')
  }
}

function selectSku(id: number) {
  skuId.value = id
  showSku.value = false
}

async function doAddCart() {
  if (!skuId.value) return showToast('请选择规格')
  await addToCart(skuId.value, quantity.value)
  showToast('已加入购物车')
}

function buyNow() {
  if (!skuId.value) return showToast('请选择规格')
  sessionStorage.setItem('buyNow', JSON.stringify({ skuId: skuId.value, quantity: quantity.value }))
  router.push('/checkout')
}

onMounted(load)
</script>

<template>
  <div v-if="goods" class="page detail">
    <van-nav-bar title="商品详情" left-arrow @click-left="router.back()" />
    <div class="cover">
      <img
        v-if="goods.mainImage && !imgFailed"
        :src="goods.mainImage"
        :alt="goods.name"
        @error="imgFailed = true"
      />
      <div v-else class="goods-img" style="height: 100%; font-size: 60px">
        {{ goods.name?.slice(0, 1) }}
      </div>
    </div>

    <div class="price-block">
      <div class="price">
        <span class="price-symbol">¥</span
        ><span style="font-size: 28px">{{ Number(goods.price || 0).toFixed(2) }}</span>
      </div>
      <div class="sold muted">{{ goods.skus?.length || 0 }} 个规格可选</div>
    </div>
    <div class="title-block">
      <div class="goods-title">{{ goods.name }}</div>
      <div class="goods-sub muted">{{ goods.subTitle }}</div>
    </div>

    <div class="sku-select" @click="showSku = true">
      <span class="label">选择</span>
      <span class="value">{{ chosenSku?.name || '请选择规格' }}</span>
      <van-icon name="arrow" color="#c4c8d4" />
    </div>

    <div class="section-title">商品详情</div>
    <div class="desc">
      <p>{{ goods.subTitle || goods.name }}</p>
      <p>易宸商城精选好物，品质保障，放心购买。</p>
      <div class="desc-imgs">
        <img
          v-if="goods.mainImage && !imgFailed"
          :src="goods.mainImage"
          :alt="goods.name"
          loading="lazy"
        />
        <div v-else class="desc-empty">暂无详情图</div>
      </div>
    </div>

    <div style="height: 70px"></div>
    <div class="action-bar">
      <div class="action-icon" @click="router.push('/cart')">
        <van-icon name="cart-o" size="20" />
        <span>购物车</span>
      </div>
      <van-button type="warning" round class="btn-cart" @click="doAddCart">加入购物车</van-button>
      <van-button type="primary" round class="btn-buy" @click="buyNow">立即购买</van-button>
    </div>

    <van-popup v-model:show="showSku" position="bottom" round>
      <div class="sku-popup">
        <div class="sku-popup-head">
          <div>
            <div class="price">
              <span class="price-symbol">¥</span
              ><span style="font-size: 22px">{{ Number(chosenSku?.price || 0).toFixed(2) }}</span>
            </div>
            <div class="muted" style="font-size: 12px">库存 {{ chosenSku?.stock || 0 }} 件</div>
          </div>
          <van-icon name="cross" size="20" @click="showSku = false" />
        </div>
        <div class="sku-title">规格</div>
        <div class="sku-options">
          <div
            v-for="s in goods.skus"
            :key="s.id"
            class="sku-option"
            :class="{ active: s.id === skuId }"
            @click="selectSku(s.id)"
          >
            {{ s.name }}
          </div>
        </div>
        <div class="sku-quantity">
          <span>数量</span>
          <van-stepper v-model="quantity" :min="1" :max="chosenSku?.stock || 1" />
        </div>
        <van-button type="primary" block round @click="showSku = false">确定</van-button>
      </div>
    </van-popup>
  </div>
  <div v-else class="empty-tip">加载中...</div>
</template>

<style scoped>
.cover {
  width: 100%;
  aspect-ratio: 1;
  background: #f0f1f7;
}
.cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.price-block {
  background: linear-gradient(90deg, #fff1f0, #fff);
  padding: 12px 16px;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}
.sold {
  font-size: 12px;
}
.title-block {
  background: #fff;
  padding: 12px 16px;
}
.goods-title {
  font-size: 16px;
  font-weight: 700;
  line-height: 1.4;
}
.goods-sub {
  font-size: 13px;
  margin-top: 4px;
}
.sku-select {
  background: #fff;
  margin-top: 10px;
  padding: 14px 16px;
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 14px;
}
.sku-select .label {
  color: var(--muted);
}
.sku-select .value {
  flex: 1;
}
.desc {
  background: #fff;
  padding: 4px 16px 16px;
  font-size: 13px;
  line-height: 1.7;
  color: #5a6072;
}
.desc-imgs {
  margin-top: 10px;
  border-radius: 10px;
  overflow: hidden;
}
.desc-imgs img {
  display: block;
  width: 100%;
  border-radius: 10px;
}
.desc-empty {
  height: 120px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: var(--muted);
  background: #f7f8fc;
  border: 1px dashed var(--line);
  border-radius: 10px;
}
.action-bar {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  background: #fff;
  border-top: 1px solid var(--line);
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  z-index: 10;
}
.action-icon {
  display: flex;
  flex-direction: column;
  align-items: center;
  font-size: 10px;
  color: var(--muted);
  min-width: 42px;
}
.btn-cart {
  flex: 1;
}
.btn-buy {
  flex: 1;
}
.sku-popup {
  padding: 16px;
}
.sku-popup-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
}
.sku-title {
  font-size: 13px;
  color: var(--muted);
  margin: 16px 0 8px;
}
.sku-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.sku-option {
  padding: 8px 14px;
  border-radius: 16px;
  background: #f4f5fa;
  font-size: 13px;
  border: 1px solid transparent;
}
.sku-option.active {
  background: var(--brand-light);
  color: var(--brand);
  border-color: var(--brand);
  font-weight: 600;
}
.sku-quantity {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 18px 0;
  font-size: 14px;
}
</style>
