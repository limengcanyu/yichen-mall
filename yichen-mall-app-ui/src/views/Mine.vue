<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api, currentUser, logout } from '../api'
import { cartCount } from '../stores/cart'

const router = useRouter()
const user = ref(currentUser())
const stats = ref({ unpaid: 0, paid: 0, shipped: 0, completed: 0 })

const displayName = computed(() => '游客 ' + (String(user.value.userId || '').replace('-', '').slice(0, 6) || '用户'))

const entries = [
  { label: '待支付', status: 0, icon: 'balance-o', color: '#ff8f1f' },
  { label: '待发货', status: 1, icon: 'bag-o', color: '#4f46e5' },
  { label: '待收货', status: 2, icon: 'logistics', color: '#0ea5e9' },
  { label: '已完成', status: 3, icon: 'passed', color: '#12b76a' },
]

const tools = [
  { label: '全部订单', icon: 'orders-o', path: '/orders' },
  { label: '购物车', icon: 'cart-o', path: '/cart' },
  { label: '浏览商品', icon: 'shop-o', path: '/home' },
]

async function loadStats() {
  try {
    const [a, b, c, d]: any = await Promise.all(
      [0, 1, 2, 3].map(s => api.get('/orders', { params: { pageNo: 1, pageSize: 1, status: s } })),
    )
    stats.value = {
      unpaid: a?.total || 0, paid: b?.total || 0, shipped: c?.total || 0, completed: d?.total || 0,
    }
  } catch { /* ignore */ }
}

async function resetIdentity() {
  await showConfirmDialog({ title: '重置游客身份', message: '将清空当前设备身份，此前的购物车与订单将不可见。' })
  await logout()
  showToast('已重置身份')
  setTimeout(() => location.reload(), 400)
}

onMounted(loadStats)
</script>

<template>
  <div class="page mine">
    <div class="profile">
      <div class="avatar">易</div>
      <div class="profile-info">
        <div class="profile-name">{{ displayName }}</div>
        <div class="profile-tag">游客模式 · 无需注册</div>
      </div>
    </div>

    <div class="order-panel">
      <div class="panel-head">
        <span class="panel-title">我的订单</span>
        <span class="section-more" @click="router.push('/orders')">全部订单 ›</span>
      </div>
      <div class="order-entries">
        <div v-for="e in entries" :key="e.label" class="entry" @click="router.push('/orders')">
          <div class="entry-icon" :style="{ color: e.color, background: e.color + '18' }">
            <van-icon :name="e.icon" size="20" />
            <span v-if="[stats.unpaid, stats.paid, stats.shipped, stats.completed][entries.indexOf(e)]" class="badge">
              {{ [stats.unpaid, stats.paid, stats.shipped, stats.completed][entries.indexOf(e)] }}
            </span>
          </div>
          <span class="entry-label">{{ e.label }}</span>
        </div>
      </div>
    </div>

    <div class="menu-card">
      <div v-for="t in tools" :key="t.label" class="menu-item" @click="router.push(t.path)">
        <van-icon :name="t.icon" size="18" color="#4f46e5" />
        <span>{{ t.label }}</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
      <div class="menu-item" @click="resetIdentity">
        <van-icon name="replay" size="18" color="#ff8f1f" />
        <span>重置游客身份</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
    </div>

    <div class="about">
      <div class="about-title">易宸商城 · YiChen Mall</div>
      <div class="about-sub">易用的电商底座 —— 简易之易，众星之宸</div>
      <div class="about-ver muted">v0.1.0 · 游客购物车 {{ cartCount }} 件</div>
    </div>
  </div>
</template>

<style scoped>
.profile {
  background: linear-gradient(135deg, #6366f1, #4f46e5 60%, #3730a3);
  padding: 30px 20px 34px;
  display: flex;
  align-items: center;
  gap: 14px;
  color: #fff;
  border-bottom-left-radius: 20px;
  border-bottom-right-radius: 20px;
}
.avatar {
  width: 56px; height: 56px; border-radius: 50%;
  background: rgba(255,255,255,.22);
  display: grid; place-items: center;
  font-size: 18px; font-weight: 800;
}
.profile-name { font-size: 18px; font-weight: 700; }
.profile-tag { font-size: 12px; opacity: .85; margin-top: 4px; }
.order-panel {
  background: #fff; margin: -18px 12px 0; border-radius: 14px;
  padding: 14px; position: relative; box-shadow: 0 4px 16px rgba(30,30,70,.06);
}
.panel-head { display: flex; align-items: center; margin-bottom: 12px; }
.panel-title { font-size: 14px; font-weight: 700; }
.order-entries { display: grid; grid-template-columns: repeat(4, 1fr); }
.entry { display: flex; flex-direction: column; align-items: center; gap: 8px; position: relative; }
.entry-icon { width: 42px; height: 42px; border-radius: 12px; display: grid; place-items: center; position: relative; }
.badge {
  position: absolute; top: -4px; right: -6px;
  background: var(--price); color: #fff;
  font-size: 10px; min-width: 16px; height: 16px; line-height: 16px;
  border-radius: 8px; text-align: center; padding: 0 4px;
}
.entry-label { font-size: 12px; color: #5a6072; }
.menu-card { background: #fff; margin: 10px 12px 0; border-radius: 14px; overflow: hidden; }
.menu-item {
  display: flex; align-items: center; gap: 12px;
  padding: 15px 16px; font-size: 14px;
  border-bottom: 1px solid var(--line);
}
.menu-item:last-child { border-bottom: none; }
.menu-item span { flex: 1; }
.about { text-align: center; padding: 30px 16px; }
.about-title { font-size: 14px; font-weight: 700; color: #3a3f52; }
.about-sub { font-size: 12px; color: var(--muted); margin-top: 6px; }
.about-ver { font-size: 11px; margin-top: 8px; }
</style>
