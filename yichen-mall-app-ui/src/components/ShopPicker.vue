<script setup lang="ts">
import { computed } from 'vue'
import { showConfirmDialog } from 'vant'
import { isMember } from '../api'
import { type ShopOption, sameShop, shopLabel, shouldLogoutOnSwitch } from '../utils/shop'

const props = defineProps<{
  show: boolean
  shops: ShopOption[]
  current: ShopOption | null
}>()

const emit = defineEmits<{
  (e: 'update:show', value: boolean): void
  (e: 'select', shop: ShopOption): void
  (e: 'skip'): void
}>()

const visible = computed({
  get: () => props.show,
  set: (v: boolean) => emit('update:show', v),
})

function isCurrent(item: ShopOption): boolean {
  return sameShop(item, props.current)
}

async function pick(item: ShopOption) {
  if (isCurrent(item)) {
    visible.value = false
    return
  }
  // 会员是「店内会员」：换店等于换账号，先说清楚再动
  if (shouldLogoutOnSwitch(props.current, item, isMember())) {
    try {
      await showConfirmDialog({
        title: '切换店铺需重新登录',
        message: `会员账号属于单个店铺，切换到「${shopLabel(item)}」将退出当前登录，可稍后在新店铺重新登录。`,
        confirmButtonText: '切换并退出',
        cancelButtonText: '再想想',
      })
    } catch {
      return
    }
  }
  emit('select', item)
}
</script>

<template>
  <van-popup
    v-model:show="visible"
    position="bottom"
    round
    class="shop-popup"
    :style="{ paddingBottom: '16px' }"
  >
    <div class="picker">
      <div class="picker-head">
        <div class="picker-title">选择店铺</div>
        <div class="picker-sub">不同店铺的商品、购物车与订单相互独立</div>
      </div>

      <div class="shop-list">
        <div
          v-for="s in shops"
          :key="s.code"
          class="shop-item"
          :class="{ active: isCurrent(s) }"
          @click="pick(s)"
        >
          <div class="shop-avatar" :class="{ platform: s.platform }">{{ s.name.slice(0, 1) }}</div>
          <div class="shop-info">
            <div class="shop-name">{{ s.name }}</div>
            <div class="shop-meta">
              <span v-if="s.platform" class="tag-platform">平台自营</span>
              <span v-else class="tag-code">{{ s.code }}</span>
            </div>
          </div>
          <van-icon v-if="isCurrent(s)" name="success" color="#4f46e5" size="18" />
        </div>
      </div>

      <div class="picker-foot">
        <van-button block plain round @click="emit('skip')">暂不选择，进入平台自营</van-button>
      </div>
    </div>
  </van-popup>
</template>

<style scoped>
/* 桌面宽屏下与手机壳同宽居中（不用 transform，避免盖掉 Vant 的滑入动画） */
.shop-popup {
  left: 0;
  right: 0;
  margin: 0 auto;
  max-width: 430px;
}
.picker {
  padding: 20px 16px 4px;
}
.picker-head {
  margin-bottom: 14px;
}
.picker-title {
  font-size: 17px;
  font-weight: 700;
  color: #1d1f2b;
}
.picker-sub {
  margin-top: 4px;
  font-size: 12px;
  color: #8a90a2;
}
.shop-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 52vh;
  overflow-y: auto;
}
.shop-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border-radius: 14px;
  background: #f7f8fc;
  border: 1px solid transparent;
  cursor: pointer;
}
.shop-item.active {
  background: #eef0ff;
  border-color: #c7ccff;
}
.shop-avatar {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #10b981, #059669);
  flex: none;
}
.shop-avatar.platform {
  background: linear-gradient(135deg, #6366f1, #4338ca);
}
.shop-info {
  flex: 1;
  min-width: 0;
}
.shop-name {
  font-size: 14px;
  font-weight: 600;
  color: #1d1f2b;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.shop-meta {
  margin-top: 3px;
  font-size: 11px;
}
.tag-platform {
  color: #4f46e5;
}
.tag-code {
  color: #9aa0b4;
}
.picker-foot {
  margin-top: 14px;
}
</style>
