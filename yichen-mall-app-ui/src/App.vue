<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { cartCount, loadCart } from './stores/cart'
import { onMounted } from 'vue'

const route = useRoute()
const active = ref('home')
const showTabBar = computed(() => !!(route.meta as any).tab)

watch(
  () => route.path,
  path => {
    const tabs = ['/home', '/category', '/cart', '/mine']
    if (tabs.includes(path)) active.value = path
  },
  { immediate: true },
)

onMounted(() => {
  loadCart()
})
</script>

<template>
  <div class="app-shell">
    <div class="phone">
      <div class="phone-notch"></div>
      <div class="page-body" :class="{ 'with-tab': showTabBar }">
        <router-view />
      </div>
      <van-tabbar
        v-if="showTabBar"
        v-model="active"
        route
        active-color="#4f46e5"
        inactive-color="#9aa0b4"
        class="mall-tabbar"
        placeholder
        safe-area-inset-bottom
      >
        <van-tabbar-item to="/home" icon="home-o">首页</van-tabbar-item>
        <van-tabbar-item to="/category" icon="apps-o">分类</van-tabbar-item>
        <van-tabbar-item to="/cart" icon="cart-o" :badge="cartCount || undefined"
          >购物车</van-tabbar-item
        >
        <van-tabbar-item to="/mine" icon="user-o">我的</van-tabbar-item>
      </van-tabbar>
    </div>
  </div>
</template>

<style scoped>
.app-shell {
  min-height: 100vh;
  background: radial-gradient(circle at 20% 0%, #eef0ff 0, #f6f7fb 40%, #f0f2f7 100%);
  display: flex;
  justify-content: center;
  align-items: flex-start;
}
.phone {
  width: 100%;
  max-width: 430px;
  min-height: 100vh;
  background: #f7f8fc;
  position: relative;
  box-shadow: 0 0 40px rgba(40, 40, 90, 0.08);
  overflow: hidden;
}
.phone-notch {
  display: none;
}
.page-body {
  min-height: 100vh;
}
.page-body.with-tab {
  padding-bottom: 50px;
}
@media (min-width: 500px) {
  .app-shell {
    padding: 24px 0;
    align-items: center;
  }
  .phone {
    height: calc(100vh - 48px);
    min-height: 640px;
    border-radius: 32px;
    box-shadow: 0 24px 70px rgba(40, 40, 90, 0.22);
    display: flex;
    flex-direction: column;
  }
  .phone-notch {
    display: block;
    position: absolute;
    top: 0;
    left: 50%;
    transform: translateX(-50%);
    width: 110px;
    height: 18px;
    background: #1d1f2b;
    border-bottom-left-radius: 12px;
    border-bottom-right-radius: 12px;
    z-index: 20;
  }
  .page-body {
    flex: 1;
    overflow-y: auto;
    min-height: 0;
  }
}
</style>
