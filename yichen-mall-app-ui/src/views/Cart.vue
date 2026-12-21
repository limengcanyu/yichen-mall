<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { hasDiscount } from '../utils/flashSale'
import { formatPrice } from '../utils/money'
import { type ShortageLine, shortText, shortagesOf } from '../utils/stock'
import { api } from '../api'
import {
  invalidLines,
  validLines,
  selectedLines,
  selectedTotal,
  isAllSelected,
  loadCart,
  removeLine,
  toggleSelect,
  toggleSelectAll,
  updateQuantity,
} from '../stores/cart'

const router = useRouter()
const failedIds = ref<Set<number>>(new Set())

function syncQuantity(skuId: number, value: number | string) {
  updateQuantity(skuId, Number(value))
}

async function remove(skuId: number) {
  await showConfirmDialog({ message: '确定移除该商品？' })
  await removeLine(skuId)
  showToast('已移除')
}

async function clearInvalid() {
  await showConfirmDialog({ message: `清理 ${invalidLines.value.length} 件失效商品？` })
  const removed: any = await api.delete('/cart/invalid')
  await loadCart()
  showToast(`已清理 ${Number(removed || 0)} 件`)
}

function checkout() {
  if (!selectedLines.value.length) return showToast('请先选择商品')
  const short = shortagesOf(selectedLines.value)
  if (short.length) return showToast(`${short[0].name} ${shortText(short[0])}`)
  sessionStorage.removeItem('buyNow')
  router.push('/checkout')
}

/** 进页面时数量超过库存的行：步进器会收窄数量，这里补一句说明，避免用户以为数量丢了 */
const clamped = ref<ShortageLine[]>([])

onMounted(async () => {
  await loadCart()
  clamped.value = shortagesOf(validLines.value)
})
</script>

<template>
  <div class="page cart">
    <van-nav-bar title="购物车" />
    <div v-if="clamped.length" class="stock-note">
      <van-icon name="warning-o" />
      <div class="stock-note-body">
        <div v-for="s in clamped" :key="s.skuId">
          {{ s.name }} 仅剩 {{ s.stock }} 件，已按库存调整数量
        </div>
      </div>
    </div>

    <div v-if="validLines.length" class="cart-list">
      <div v-for="line in validLines" :key="line.skuId" class="cart-item">
        <van-checkbox
          :model-value="line.selected"
          checked-color="#4f46e5"
          class="checkbox"
          @click="toggleSelect(line.skuId)"
        />
        <div class="item-cover">
          <img
            v-if="line.mainImage && !failedIds.has(line.skuId)"
            :src="line.mainImage"
            :alt="line.skuName"
            @error="failedIds.add(line.skuId)"
          />
          <div v-else class="goods-img">{{ (line.spuName || line.skuName)?.slice(0, 1) }}</div>
        </div>
        <div class="item-info">
          <div class="item-name">{{ line.spuName || line.skuName }}</div>
          <div class="item-sku muted">{{ line.skuName }}</div>
          <div class="item-bottom">
            <span class="price-wrap">
              <span class="price"
                ><span class="price-symbol">¥</span>{{ formatPrice(line.price) }}</span
              >
              <span v-if="hasDiscount(line.originPrice, line.price)" class="origin-price"
                >¥{{ formatPrice(line.originPrice) }}</span
              >
              <span v-if="hasDiscount(line.originPrice, line.price)" class="flash-tag">{{
                line.flashSaleName || '限时折扣'
              }}</span>
            </span>
            <van-stepper
              :model-value="line.quantity"
              :min="1"
              :max="line.stock"
              integer
              @update:model-value="v => syncQuantity(line.skuId, v)"
            />
          </div>
        </div>
        <van-icon name="delete-o" class="delete" @click="remove(line.skuId)" />
      </div>
    </div>
    <div v-else class="empty-tip">
      <van-icon name="cart-o" size="46" color="#d8dbe6" />
      <div style="margin-top: 12px">
        {{ invalidLines.length ? '购物车暂无有效商品' : '购物车还是空的' }}
      </div>
      <van-button
        type="primary"
        round
        size="small"
        style="margin-top: 16px"
        @click="router.push('/home')"
        >去逛逛</van-button
      >
    </div>

    <div v-if="invalidLines.length" class="invalid-block">
      <div class="invalid-head">
        <span>失效商品 {{ invalidLines.length }} 件</span>
        <span class="invalid-clear" @click="clearInvalid">清理失效商品</span>
      </div>
      <div v-for="line in invalidLines" :key="line.skuId" class="invalid-item">
        <div class="invalid-tag">失效</div>
        <div class="invalid-cover">
          <img
            v-if="line.mainImage && !failedIds.has(line.skuId)"
            :src="line.mainImage"
            :alt="line.skuName || ''"
            @error="failedIds.add(line.skuId)"
          />
          <div v-else class="goods-img">
            {{ (line.spuName || line.skuName || '?').slice(0, 1) }}
          </div>
        </div>
        <div class="invalid-info">
          <div class="invalid-name">{{ line.spuName || line.skuName || `SKU #${line.skuId}` }}</div>
          <div class="invalid-reason">{{ line.invalidReason || '商品已失效' }}</div>
        </div>
        <van-icon name="delete-o" class="delete" @click="remove(line.skuId)" />
      </div>
    </div>

    <div v-if="validLines.length" class="checkout-bar">
      <van-checkbox :model-value="isAllSelected" checked-color="#4f46e5" @click="toggleSelectAll">
        全选
      </van-checkbox>
      <div class="total">
        <span>合计</span>
        <span class="price"
          ><span class="price-symbol">¥</span
          ><span style="font-size: 20px">{{ formatPrice(selectedTotal) }}</span></span
        >
      </div>
      <van-button type="primary" round class="pay-btn" @click="checkout"
        >结算({{ selectedLines.length }})</van-button
      >
    </div>
  </div>
</template>

<style scoped>
.cart-list {
  padding: 10px 12px 80px;
}
.cart-item {
  display: flex;
  align-items: center;
  gap: 8px;
  background: #fff;
  border-radius: 12px;
  padding: 12px 10px;
  margin-bottom: 10px;
}
.checkbox {
  flex-shrink: 0;
}
.item-cover {
  width: 68px;
  height: 68px;
  border-radius: 8px;
  overflow: hidden;
  flex-shrink: 0;
}
.item-info {
  flex: 1;
  min-width: 0;
}
.item-name {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.4;
}
.item-sku {
  font-size: 11px;
  margin-top: 2px;
}
.stock-note {
  display: flex;
  gap: 6px;
  margin: 10px 12px 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #b91c1c;
  font-size: 12px;
  line-height: 1.6;
}
.stock-note-body {
  flex: 1;
}
.price-wrap {
  display: flex;
  align-items: baseline;
  gap: 6px;
  flex-wrap: wrap;
}
.origin-price {
  color: #a3a8b8;
  font-size: 12px;
  text-decoration: line-through;
}
.flash-tag {
  background: linear-gradient(135deg, #f97316, #ef4444);
  color: #fff;
  font-size: 10px;
  border-radius: 4px;
  padding: 1px 5px;
  line-height: 1.5;
}
.item-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
}
.delete {
  color: #b9bdca;
  font-size: 18px;
  flex-shrink: 0;
}
.invalid-block {
  margin: 0 12px 80px;
  background: #fff;
  border-radius: 12px;
  padding: 10px 12px;
}
.invalid-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  font-weight: 700;
  color: #6b7280;
  padding-bottom: 8px;
}
.invalid-clear {
  font-size: 12px;
  font-weight: 600;
  color: var(--brand);
}
.invalid-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 0;
  border-top: 1px dashed #eef0f5;
  opacity: 0.75;
}
.invalid-tag {
  flex-shrink: 0;
  padding: 2px 6px;
  border-radius: 4px;
  background: #f3f4f6;
  color: #9ca3af;
  font-size: 10px;
}
.invalid-cover {
  width: 54px;
  height: 54px;
  border-radius: 8px;
  overflow: hidden;
  flex-shrink: 0;
  filter: grayscale(1);
}
.invalid-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.invalid-info {
  flex: 1;
  min-width: 0;
}
.invalid-name {
  font-size: 13px;
  color: #6b7280;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.invalid-reason {
  margin-top: 3px;
  font-size: 11px;
  color: #9ca3af;
}
.checkout-bar {
  position: absolute;
  bottom: 52px;
  left: 0;
  right: 0;
  background: #fff;
  border-top: 1px solid var(--line);
  padding: 10px 14px;
  display: flex;
  align-items: center;
  gap: 10px;
  z-index: 9;
  font-size: 13px;
}
.total {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}
.pay-btn {
  padding: 0 18px;
}
</style>
