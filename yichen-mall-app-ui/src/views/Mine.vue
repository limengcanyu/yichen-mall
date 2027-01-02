<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api, isMember, logoutMember, memberInfo, noticeUnreadCounts, resetIdentity } from '../api'
import { cartCount } from '../stores/cart'
import { openPicker, shopLabelText } from '../stores/shop'
import type { PointsView } from '../utils/points'
import pkg from '../../package.json'

/** 页脚版本直接取 package.json，避免硬编码版本号与发布版本脱节（此前停在 v0.81.0）。 */
const APP_VERSION = pkg.version

const router = useRouter()
const member = ref(memberInfo())
const logged = ref(isMember())
const stats = ref({ unpaid: 0, paid: 0, shipped: 0, completed: 0 })
/** 会员积分与等级（M32）：未登录或接口失败时为空，徽标整行隐藏。 */
const points = ref<PointsView | null>(null)
const levelText = computed(() => points.value?.levelName || '')
const pointsText = computed(() => `${points.value?.availablePoints ?? 0} 积分`)

const displayName = computed(() => {
  if (logged.value && member.value) return member.value.nickname || '易宸会员'
  return '未登录'
})
const subline = computed(() => {
  if (logged.value && member.value) return `${member.value.phone} · 会员 ID ${member.value.id}`
  return '登录后购物车与订单可跨设备同步'
})

const entries = [
  { label: '待支付', status: 0, icon: 'balance-o', color: '#ff8f1f' },
  { label: '待发货', status: 1, icon: 'bag-o', color: '#4f46e5' },
  { label: '待收货', status: 2, icon: 'logistics', color: '#0ea5e9' },
  { label: '已完成', status: 3, icon: 'passed', color: '#12b76a' },
]

const tools = [
  { label: '全部订单', icon: 'orders-o', path: '/orders' },
  { label: '每日签到', icon: 'calendar-o', path: '/sign-in' },
  { label: '我的收藏', icon: 'like-o', path: '/favorites' },
  { label: '浏览足迹', icon: 'clock-o', path: '/footprints' },
  { label: '我的优惠券', icon: 'coupon-o', path: '/coupons' },
  { label: '收货地址', icon: 'location-o', path: '/addresses' },
  { label: '购物车', icon: 'cart-o', path: '/cart' },
  { label: '浏览商品', icon: 'shop-o', path: '/home' },
]

async function loadStats() {
  try {
    const [a, b, c, d]: any = await Promise.all(
      [0, 1, 2, 3].map(s => api.get('/orders', { params: { pageNo: 1, pageSize: 1, status: s } })),
    )
    stats.value = {
      unpaid: a?.total || 0,
      paid: b?.total || 0,
      shipped: c?.total || 0,
      completed: d?.total || 0,
    }
  } catch {
    /* ignore */
  }
}

async function loadPoints() {
  if (!logged.value) {
    points.value = null
    return
  }
  try {
    points.value = (await api.get('/member/points')) as unknown as PointsView
  } catch {
    points.value = null
  }
}

/** 未读消息数（M93）：菜单右侧角标，拉不到就不显示。 */
const noticeUnread = ref(0)

async function loadNoticeUnread() {
  if (!logged.value) {
    noticeUnread.value = 0
    return
  }
  try {
    const counts = await noticeUnreadCounts()
    noticeUnread.value = counts?.total ?? 0
  } catch {
    noticeUnread.value = 0
  }
}

/** 每日签到（M34）：菜单右侧显示「今日已签」或「+N 积分」，拉不到就留空。 */
const signText = ref('')

async function loadSign() {
  if (!logged.value) {
    signText.value = ''
    return
  }
  try {
    const data: any = await api.get('/member/sign-in')
    signText.value = data?.todaySigned ? '今日已签' : `+${Number(data?.nextPoints ?? 0)} 积分`
  } catch {
    signText.value = ''
  }
}

async function doLogout() {
  await showConfirmDialog({
    title: '退出登录',
    message: '退出后回到游客身份，会员购物车与订单需重新登录后查看。',
  })
  await logoutMember()
  showToast('已退出登录')
  setTimeout(() => location.reload(), 400)
}

async function doReset() {
  await showConfirmDialog({
    title: '重置本机身份',
    message: '将清空本机游客标识与登录态，此前的游客购物车与订单将不可见。',
  })
  await resetIdentity()
  showToast('已重置身份')
  setTimeout(() => location.reload(), 400)
}

onMounted(() => {
  loadStats()
  loadPoints()
  loadSign()
  loadNoticeUnread()
  // 切店会清掉会员态；令牌过期降级等身份变化也走同一事件
  window.addEventListener('yc:identity-changed', refreshIdentity)
})

onUnmounted(() => {
  window.removeEventListener('yc:identity-changed', refreshIdentity)
})

/** 重新读本机身份并刷新依赖它的数据（切店登出、令牌过期） */
function refreshIdentity() {
  member.value = memberInfo()
  logged.value = isMember()
  loadStats()
  loadPoints()
  loadSign()
  loadNoticeUnread()
}
</script>

<template>
  <div class="page mine">
    <div class="shop-bar" @click="openPicker">
      <van-icon name="shop-o" size="14" color="#4f46e5" />
      <span class="shop-bar-name">当前店铺：{{ shopLabelText }}</span>
      <span class="shop-bar-switch">切换 ›</span>
    </div>
    <div class="profile">
      <div class="avatar">{{ logged ? '宸' : '易' }}</div>
      <div class="profile-info">
        <div class="profile-name">{{ displayName }}</div>
        <div class="profile-tag">{{ subline }}</div>
        <div v-if="logged && points" class="profile-badges" @click="router.push('/points')">
          <span v-if="levelText" class="badge-level">{{ levelText }}</span>
          <span class="badge-points">{{ pointsText }}</span>
          <van-icon name="arrow" size="10" />
        </div>
      </div>
      <van-button v-if="!logged" size="small" round class="login-cta" @click="router.push('/login')"
        >登录 / 注册</van-button
      >
      <van-button
        v-else
        size="small"
        round
        plain
        class="login-cta"
        @click="router.push('/addresses')"
        >地址簿</van-button
      >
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
            <span
              v-if="[stats.unpaid, stats.paid, stats.shipped, stats.completed][entries.indexOf(e)]"
              class="badge"
            >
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
        <span v-if="t.path === '/sign-in' && signText" class="menu-extra">{{ signText }}</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
      <div v-if="logged" class="menu-item" @click="router.push('/notices')">
        <van-icon name="chat-o" size="18" color="#0ea5e9" />
        <span>消息通知</span>
        <span v-if="noticeUnread" class="menu-extra unread-count">{{ noticeUnread }}</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
      <div v-if="logged" class="menu-item" @click="router.push('/consults')">
        <van-icon name="comment-o" size="18" color="#10b981" />
        <span>我的咨询</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
      <div v-if="logged" class="menu-item" @click="router.push('/points')">
        <van-icon name="gold-coin-o" size="18" color="#f59e0b" />
        <span>我的积分</span>
        <span class="menu-extra">{{ pointsText }}</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
      <div v-if="logged" class="menu-item" @click="doLogout">
        <van-icon name="revoke" size="18" color="#ff8f1f" />
        <span>退出登录</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
      <div v-else class="menu-item" @click="doReset">
        <van-icon name="replay" size="18" color="#9ca3af" />
        <span>重置本机游客身份</span>
        <van-icon name="arrow" color="#c4c8d4" />
      </div>
    </div>

    <div class="about">
      <div class="about-title">易宸商城 · YiChen Mall</div>
      <div class="about-sub">易用的电商底座 —— 简易之易，众星之宸</div>
      <div class="about-ver muted">v{{ APP_VERSION }} · 购物车 {{ cartCount }} 件</div>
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
.shop-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 9px 16px;
  background: #fff;
  font-size: 12px;
  color: #4a4f60;
  cursor: pointer;
}
.shop-bar-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.shop-bar-switch {
  color: #4f46e5;
  font-weight: 600;
}
.avatar {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.22);
  display: grid;
  place-items: center;
  font-size: 18px;
  font-weight: 800;
}
.profile-info {
  flex: 1;
  min-width: 0;
}
.profile-name {
  font-size: 18px;
  font-weight: 700;
}
.profile-tag {
  font-size: 12px;
  opacity: 0.85;
  margin-top: 4px;
}
.profile-badges {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  font-size: 11px;
  color: #fff;
}

.badge-level {
  padding: 1px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.22);
  border: 1px solid rgba(255, 255, 255, 0.32);
}

.badge-points {
  padding: 1px 8px;
  border-radius: 999px;
  background: rgba(245, 158, 11, 0.92);
  font-weight: 600;
}

.menu-extra {
  margin-left: auto;
  margin-right: 4px;
  font-size: 12px;
  color: #f59e0b;
}

/* 未读消息角标（M93）：与积分「+N」区分开，用红底白字 */
.menu-item .unread-count {
  flex: 0 0 auto;
  min-width: 18px;
  text-align: center;
  background: #ff5a5f;
  color: #fff;
  border-radius: 999px;
  padding: 1px 7px;
  font-size: 11px;
  line-height: 16px;
}

.login-cta {
  background: rgba(255, 255, 255, 0.16);
  border-color: rgba(255, 255, 255, 0.5);
  color: #fff;
  font-size: 12px;
}
.order-panel {
  background: #fff;
  margin: -18px 12px 0;
  border-radius: 14px;
  padding: 14px;
  position: relative;
  box-shadow: 0 4px 16px rgba(30, 30, 70, 0.06);
}
.panel-head {
  display: flex;
  align-items: center;
  margin-bottom: 12px;
}
.panel-title {
  font-size: 14px;
  font-weight: 700;
}
.order-entries {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
}
.entry {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  position: relative;
}
.entry-icon {
  width: 42px;
  height: 42px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  position: relative;
}
.badge {
  position: absolute;
  top: -4px;
  right: -6px;
  background: var(--price);
  color: #fff;
  font-size: 10px;
  min-width: 16px;
  height: 16px;
  line-height: 16px;
  border-radius: 8px;
  text-align: center;
  padding: 0 4px;
}
.entry-label {
  font-size: 12px;
  color: #5a6072;
}
.menu-card {
  background: #fff;
  margin: 10px 12px 0;
  border-radius: 14px;
  overflow: hidden;
}
.menu-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 15px 16px;
  font-size: 14px;
  border-bottom: 1px solid var(--line);
}
.menu-item:last-child {
  border-bottom: none;
}
.menu-item span {
  flex: 1;
}
.about {
  text-align: center;
  padding: 30px 16px;
}
.about-title {
  font-size: 14px;
  font-weight: 700;
  color: #3a3f52;
}
.about-sub {
  font-size: 12px;
  color: var(--muted);
  margin-top: 6px;
}
.about-ver {
  font-size: 11px;
  margin-top: 8px;
}
</style>
