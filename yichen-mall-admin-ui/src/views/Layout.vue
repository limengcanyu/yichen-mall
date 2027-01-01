<template>
  <el-container class="layout">
    <!-- 侧边栏 -->
    <el-aside :width="collapsed ? '72px' : '236px'" class="aside">
      <div class="aside-logo" :class="{ mini: collapsed }">
        <span class="logo-mark">易</span>
        <span v-if="!collapsed" class="logo-text">易宸 <small>YiChen</small></span>
      </div>

      <div v-if="!collapsed" class="menu-caption">工作台</div>
      <el-menu
        :default-active="$route.path"
        :collapse="collapsed"
        :collapse-transition="false"
        router
        class="side-menu"
      >
        <el-menu-item v-for="m in visibleMenus" :key="m.path" :index="m.path">
          <el-icon><component :is="m.icon" /></el-icon>
          <template #title>{{ m.title }}</template>
        </el-menu-item>
      </el-menu>

      <div class="aside-bottom">
        <div v-if="!collapsed" class="version-chip">
          <span class="pulse" /> v{{ appVersion }} · 开源版
        </div>
        <button
          class="collapse-btn"
          :title="collapsed ? '展开' : '收起'"
          @click="collapsed = !collapsed"
        >
          <el-icon><component :is="collapsed ? Expand : Fold" /></el-icon>
        </button>
      </div>
    </el-aside>

    <el-container class="main-wrap">
      <!-- 顶栏 -->
      <el-header class="topbar">
        <div class="crumb">
          <el-icon class="crumb-home"><House /></el-icon>
          <span class="crumb-root">{{ shopName }}</span>
          <span v-if="shopCode" class="crumb-code">{{ shopCode }}</span>
          <span class="crumb-sep">/</span>
          <span class="crumb-current">{{ currentTitle }}</span>
        </div>
        <div class="top-actions">
          <span class="slogan">易于打理 · 宸揽全局</span>
          <el-tooltip content="通知" placement="bottom">
            <button class="icon-btn">
              <el-icon><Bell /></el-icon><i class="notify-dot" />
            </button>
          </el-tooltip>
          <el-divider direction="vertical" />
          <el-dropdown trigger="click" @command="onCommand">
            <div class="user-chip">
              <span class="user-avatar">{{ username.slice(0, 1).toUpperCase() }}</span>
              <span class="user-name">{{ username }}</span>
              <el-icon class="user-arrow"><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="user" :icon="UserFilled">{{
                  username
                }}</el-dropdown-item>
                <el-dropdown-item command="password" divided :icon="Lock"
                  >修改密码</el-dropdown-item
                >
                <el-dropdown-item command="logout" :icon="SwitchButton">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>

      <el-main class="content">
        <router-view v-slot="{ Component }">
          <transition name="fade" mode="out-in">
            <component :is="Component" />
          </transition>
        </router-view>
      </el-main>
    </el-container>

    <el-dialog v-model="passwordVisible" title="修改密码" width="420px">
      <el-form label-width="88px" @submit.prevent>
        <el-form-item label="原密码">
          <el-input v-model="passwordForm.oldPassword" type="password" show-password />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input
            v-model="passwordForm.newPassword"
            type="password"
            show-password
            placeholder="8-32 位"
          />
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input v-model="passwordForm.confirmPassword" type="password" show-password />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordVisible = false">取消</el-button>
        <el-button type="primary" :loading="passwordSaving" @click="submitPassword">
          确认修改
        </el-button>
      </template>
    </el-dialog>
  </el-container>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  ArrowDown,
  Bell,
  ChatDotRound,
  DataAnalysis,
  DataLine,
  Timer,
  Discount,
  Expand,
  Fold,
  FolderOpened,
  Goods,
  OfficeBuilding,
  House,
  List,
  Lock,
  PictureFilled,
  RefreshLeft,
  Shop,
  Switch,
  SwitchButton,
  Ticket,
  Coin,
  Medal,
  Tickets,
  User,
  UserFilled,
  Van,
  AlarmClock,
  Money,
  TrendCharts,
  Download,
  Wallet,
  Box,
  TakeawayBox,
  Files,
  CircleCheck,
  Calendar,
  CreditCard,
  Finished,
  Document,
  Message,
  PieChart,
  Clock,
} from '@element-plus/icons-vue'
import { api, currentTenant, currentUsername, isPlatformAdmin, logout } from '../api'

const appVersion = __APP_VERSION__

const route = useRoute()
const router = useRouter()
const collapsed = ref(false)
const username = currentUsername()
const tenant = currentTenant()
/** 顶栏左侧展示当前店名；没有店铺信息（升级前的老令牌）回落品牌名 */
const shopName = tenant?.name || '易宸商城'
/** 子店铺额外挂一个编码 chip，方便确认自己登的是哪家店 */
const shopCode = tenant && tenant.id !== 0 ? tenant.code : ''

const menus: { path: string; title: string; icon: any; platformOnly?: boolean }[] = [
  { path: '/dashboard', title: '工作台', icon: DataAnalysis },
  { path: '/categories', title: '分类管理', icon: FolderOpened },
  { path: '/products', title: '商品管理', icon: Goods },
  { path: '/suppliers', title: '供应商', icon: OfficeBuilding },
  { path: '/orders', title: '订单管理', icon: List },
  { path: '/refunds', title: '售后与退款', icon: RefreshLeft },
  { path: '/refund-reasons', title: '售后原因', icon: Tickets },
  { path: '/refund-analysis', title: '售后归因', icon: PieChart },
  { path: '/coupons', title: '优惠券', icon: Ticket },
  { path: '/point-exchanges', title: '积分兑券', icon: Coin },
  { path: '/promotions', title: '满减活动', icon: Discount },
  { path: '/flash-sales', title: '限时折扣', icon: AlarmClock },
  { path: '/discount-review', title: '让利复盘', icon: Money },
  { path: '/freight', title: '运费规则', icon: Van },
  { path: '/banners', title: '首页运营位', icon: PictureFilled },
  { path: '/stock-logs', title: '库存流水', icon: Tickets },
  { path: '/stocktakes', title: '库存盘点', icon: Files },
  { path: '/replenish', title: '补货建议', icon: Box },
  { path: '/purchase-returns', title: '采购退货', icon: TakeawayBox },
  { path: '/supplier-reconcile', title: '供应商对账', icon: DataLine },
  { path: '/supplier-eval', title: '交付绩效', icon: Timer },
  { path: '/supplier-quality', title: '质量分级', icon: CircleCheck },
  { path: '/payables', title: '应付账期', icon: Calendar },
  { path: '/prepayments', title: '预付账款', icon: Message },
  { path: '/payment-accounts', title: '资金账户', icon: CreditCard },
  { path: '/expenses', title: '费用支出', icon: Coin },
  { path: '/cash-transfers', title: '账户转账', icon: Switch },
  { path: '/account-closes', title: '期末结账', icon: Finished },
  { path: '/bank-statements', title: '银行对账', icon: Money },
  { path: '/purchase-invoices', title: '采购发票', icon: Tickets },
  { path: '/job-runs', title: '定时任务', icon: Clock },
  { path: '/oper-logs', title: '操作留痕', icon: Tickets },
  { path: '/exports', title: '数据导出', icon: Download },
  { path: '/order-invoices', title: '订单开票', icon: Document },
  { path: '/recon', title: '支付对账', icon: Wallet },
  { path: '/comments', title: '评价管理', icon: ChatDotRound },
  { path: '/members', title: '会员', icon: User },
  { path: '/member-levels', title: '会员等级', icon: Medal },
  { path: '/member-rfm', title: '会员分群', icon: UserFilled },
  { path: '/tenants', title: '店铺管理', icon: Shop, platformOnly: true },
  { path: '/shops', title: '店铺运营', icon: TrendCharts, platformOnly: true },
]

/** 店铺管理只有平台超管能看到；后端另有 403 兜底，这里只是不给入口 */
const visibleMenus = computed(() => menus.filter(m => !m.platformOnly || isPlatformAdmin()))

const currentTitle = computed(() => menus.find(m => m.path === route.path)?.title || '工作台')

const passwordVisible = ref(false)
const passwordSaving = ref(false)
const passwordForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

function onCommand(cmd: string) {
  if (cmd === 'password') {
    passwordForm.oldPassword = ''
    passwordForm.newPassword = ''
    passwordForm.confirmPassword = ''
    passwordVisible.value = true
  } else if (cmd === 'logout') {
    logout()
    router.push('/login')
  }
}

async function submitPassword() {
  if (!passwordForm.oldPassword) {
    ElMessage.warning('请输入原密码')
    return
  }
  if (passwordForm.newPassword.length < 8 || passwordForm.newPassword.length > 32) {
    ElMessage.warning('新密码长度需为 8-32 位')
    return
  }
  if (passwordForm.newPassword !== passwordForm.confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  passwordSaving.value = true
  try {
    await api.put('/auth/password', {
      oldPassword: passwordForm.oldPassword,
      newPassword: passwordForm.newPassword,
    })
    passwordVisible.value = false
    ElMessage.success('密码已修改，请使用新密码重新登录')
    logout()
    router.push('/login')
  } catch {
    // 错误提示由 api 拦截器统一弹出，这里只需结束 loading
  } finally {
    passwordSaving.value = false
  }
}
</script>

<style scoped>
.layout {
  height: 100vh;
}

/* 侧边栏 */
.aside {
  background: linear-gradient(180deg, #141832 0%, #1e2140 100%);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transition: width 0.25s ease;
}
.aside-logo {
  height: 68px;
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 0 20px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  white-space: nowrap;
}
.aside-logo.mini {
  padding: 0 16px;
}
.logo-mark {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  border-radius: 10px;
  background: linear-gradient(135deg, #fbbf24, #f59e0b);
  color: #1e1b4b;
  font-weight: 800;
  font-size: 18px;
  box-shadow: 0 4px 14px rgba(245, 158, 11, 0.28);
}
.logo-text {
  color: #fff;
  font-size: 17px;
  font-weight: 700;
  letter-spacing: 0.5px;
}
.logo-text small {
  font-size: 10px;
  font-weight: 400;
  color: #8b93bd;
  letter-spacing: 1px;
  margin-left: 3px;
}

.menu-caption {
  padding: 22px 24px 8px;
  color: #6b739e;
  font-size: 11px;
  letter-spacing: 2px;
}
.side-menu {
  background: transparent;
  border-right: none;
  padding: 0 10px;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: #a8afd0;
  --el-menu-hover-bg-color: rgba(255, 255, 255, 0.07);
  --el-menu-active-color: #fff;
  --el-menu-item-height: 44px;
}
.side-menu :deep(.el-menu-item) {
  border-radius: 9px;
  margin: 3px 0;
  font-size: 13px;
  font-weight: 500;
}
.side-menu :deep(.el-menu-item.is-active) {
  background: linear-gradient(90deg, rgba(99, 102, 241, 0.95), rgba(79, 70, 229, 0.75));
  color: #fff;
  box-shadow: 0 6px 18px rgba(79, 70, 229, 0.35);
}
.side-menu :deep(.el-menu-item .el-icon) {
  font-size: 17px;
}

.aside-bottom {
  margin-top: auto;
  padding: 14px 16px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.version-chip {
  flex: 1;
  font-size: 11px;
  color: #98a0c8;
  white-space: nowrap;
  display: flex;
  align-items: center;
  gap: 7px;
}
.pulse {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #34d399;
  box-shadow: 0 0 0 3px rgba(52, 211, 153, 0.18);
}
.collapse-btn {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  flex-shrink: 0;
  border: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.04);
  color: #a8afd0;
  cursor: pointer;
}
.collapse-btn:hover {
  background: rgba(255, 255, 255, 0.1);
  color: #fff;
}

/* 顶栏 */
.main-wrap {
  min-width: 0;
}
.topbar {
  height: 68px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: #fff;
  border-bottom: 1px solid var(--yc-border);
  padding: 0 26px;
}
.crumb {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 13px;
}
.crumb-home {
  color: #818cf8;
  font-size: 16px;
}
.crumb-root {
  color: #9ca3af;
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.crumb-code {
  padding: 1px 7px;
  border-radius: 6px;
  background: #eef2ff;
  color: #4f46e5;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.4px;
}
.crumb-sep {
  color: #d1d5db;
}
.crumb-current {
  color: #111827;
  font-weight: 650;
}
.top-actions {
  display: flex;
  align-items: center;
  gap: 14px;
}
.slogan {
  font-size: 12px;
  color: #9ca3af;
  letter-spacing: 0.5px;
}
.icon-btn {
  position: relative;
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: #6b7280;
  cursor: pointer;
}
.icon-btn:hover {
  background: #f3f4f8;
  color: #4f46e5;
}
.notify-dot {
  position: absolute;
  top: 7px;
  right: 7px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #f87171;
  border: 1px solid #fff;
}
.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  padding: 4px 6px;
  border-radius: 10px;
}
.user-chip:hover {
  background: #f5f6fa;
}
.user-avatar {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 10px;
  background: linear-gradient(135deg, #818cf8, #4f46e5);
  color: #fff;
  font-size: 13px;
  font-weight: 700;
}
.user-name {
  font-size: 13px;
  font-weight: 600;
}
.user-arrow {
  color: #9ca3af;
  font-size: 12px;
}

/* 内容区 */
.content {
  padding: 24px 26px 32px;
  background: var(--yc-bg);
  overflow-y: auto;
}
.fade-enter-active,
.fade-leave-active {
  transition:
    opacity 0.18s ease,
    transform 0.18s ease;
}
.fade-enter-from {
  opacity: 0;
  transform: translateY(5px);
}
.fade-leave-to {
  opacity: 0;
}
</style>
