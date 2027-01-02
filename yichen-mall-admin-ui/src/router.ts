import { createRouter, createWebHashHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { isLoggedIn, isPlatformAdmin } from './api'
import { MENUS, menuOfPath } from './utils/menus'
import { canPage, firstPermittedPath, loadPermState } from './utils/rbac'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/login', component: () => import('./views/Login.vue') },
    {
      path: '/',
      component: () => import('./views/Layout.vue'),
      redirect: '/dashboard',
      children: [
        {
          path: 'dashboard',
          component: () => import('./views/Dashboard.vue'),
          meta: { title: '工作台', icon: '📊' },
        },
        {
          path: 'categories',
          component: () => import('./views/Categories.vue'),
          meta: { title: '分类管理' },
        },
        {
          path: 'products',
          component: () => import('./views/Products.vue'),
          meta: { title: '商品管理' },
        },
        {
          path: 'orders',
          component: () => import('./views/Orders.vue'),
          meta: { title: '订单管理' },
        },
        {
          path: 'coupons',
          component: () => import('./views/Coupons.vue'),
          meta: { title: '优惠券' },
        },
        {
          path: 'point-exchanges',
          component: () => import('./views/PointExchanges.vue'),
          meta: { title: '积分兑券' },
        },
        {
          path: 'promotions',
          component: () => import('./views/Promotions.vue'),
          meta: { title: '满减活动' },
        },
        {
          path: 'flash-sales',
          component: () => import('./views/FlashSales.vue'),
          meta: { title: '限时折扣' },
        },
        {
          path: 'discount-review',
          component: () => import('./views/DiscountReview.vue'),
          meta: { title: '让利复盘' },
        },
        {
          path: 'freight',
          component: () => import('./views/FreightRule.vue'),
          meta: { title: '运费规则' },
        },
        {
          path: 'refunds',
          component: () => import('./views/Refunds.vue'),
          meta: { title: '售后与退款' },
        },
        {
          path: 'refund-reasons',
          component: () => import('./views/RefundReasons.vue'),
          meta: { title: '售后原因' },
        },
        {
          path: 'refund-analysis',
          component: () => import('./views/RefundAnalysis.vue'),
          meta: { title: '售后归因' },
        },
        {
          path: 'banners',
          component: () => import('./views/Banners.vue'),
          meta: { title: '首页运营位' },
        },
        {
          path: 'stock-logs',
          component: () => import('./views/StockLogs.vue'),
          meta: { title: '库存流水' },
        },
        {
          path: 'stocktakes',
          component: () => import('./views/Stocktakes.vue'),
          meta: { title: '库存盘点' },
        },
        {
          path: 'inventory-turnover',
          component: () => import('./views/InventoryTurnover.vue'),
          meta: { title: '库存周转' },
        },
        {
          path: 'suppliers',
          component: () => import('./views/Suppliers.vue'),
          meta: { title: '供应商' },
        },
        {
          path: 'replenish',
          component: () => import('./views/Replenish.vue'),
          meta: { title: '补货建议' },
        },
        {
          path: 'purchase-returns',
          component: () => import('./views/PurchaseReturn.vue'),
          meta: { title: '采购退货' },
        },
        {
          path: 'supplier-reconcile',
          component: () => import('./views/SupplierReconcile.vue'),
          meta: { title: '供应商对账' },
        },
        {
          path: 'supplier-eval',
          component: () => import('./views/SupplierEval.vue'),
          meta: { title: '交付绩效' },
        },
        {
          path: 'supplier-quality',
          component: () => import('./views/SupplierQuality.vue'),
          meta: { title: '质量分级' },
        },
        {
          path: 'payables',
          component: () => import('./views/Payables.vue'),
          meta: { title: '应付账期' },
        },
        {
          path: 'prepayments',
          component: () => import('./views/Prepayments.vue'),
          meta: { title: '预付账款' },
        },
        {
          path: 'payment-accounts',
          component: () => import('./views/PaymentAccounts.vue'),
          meta: { title: '资金账户' },
        },
        {
          path: 'expenses',
          component: () => import('./views/Expenses.vue'),
          meta: { title: '费用支出' },
        },
        {
          path: 'cash-transfers',
          component: () => import('./views/CashTransfers.vue'),
          meta: { title: '账户转账' },
        },
        {
          path: 'account-closes',
          component: () => import('./views/AccountCloses.vue'),
          meta: { title: '期末结账' },
        },
        {
          path: 'bank-statements',
          component: () => import('./views/BankStatements.vue'),
          meta: { title: '银行对账' },
        },
        {
          path: 'purchase-invoices',
          component: () => import('./views/PurchaseInvoices.vue'),
          meta: { title: '采购发票' },
        },
        {
          path: 'job-runs',
          component: () => import('./views/JobRuns.vue'),
          meta: { title: '定时任务' },
        },
        {
          path: 'oper-logs',
          component: () => import('./views/OperLogs.vue'),
          meta: { title: '操作留痕' },
        },
        {
          path: 'consistency',
          component: () => import('./views/Consistency.vue'),
          meta: { title: '一致性巡检' },
        },
        {
          path: 'notices',
          component: () => import('./views/Notices.vue'),
          meta: { title: '消息通知' },
        },
        {
          path: 'exports',
          component: () => import('./views/Exports.vue'),
          meta: { title: '数据导出' },
        },
        {
          path: 'order-invoices',
          component: () => import('./views/OrderInvoices.vue'),
          meta: { title: '订单开票' },
        },
        {
          path: 'settlements',
          component: () => import('./views/Settlements.vue'),
          meta: { title: '店铺结算' },
        },
        {
          path: 'recon',
          component: () => import('./views/Recon.vue'),
          meta: { title: '支付对账' },
        },
        {
          path: 'comments',
          component: () => import('./views/Comments.vue'),
          meta: { title: '评价管理' },
        },
        {
          path: 'consults',
          component: () => import('./views/Consults.vue'),
          meta: { title: '商品咨询' },
        },
        {
          path: 'members',
          component: () => import('./views/Members.vue'),
          meta: { title: '会员' },
        },
        {
          path: 'member-levels',
          component: () => import('./views/MemberLevels.vue'),
          meta: { title: '会员等级' },
        },
        {
          path: 'member-rfm',
          component: () => import('./views/MemberRfm.vue'),
          meta: { title: '会员分群' },
        },
        {
          path: 'tenants',
          component: () => import('./views/Tenants.vue'),
          // platformOnly：只有平台自营的管理员能进，子店铺直达也被挡回工作台
          meta: { title: '店铺管理', platformOnly: true },
        },
        {
          path: 'shops',
          component: () => import('./views/ShopDashboard.vue'),
          // platformOnly：跨店数字只给平台超管，子店铺直达被挡回工作台（后端另有 403 兜底）
          meta: { title: '店铺运营', platformOnly: true },
        },
        // M91：角色与管理员，权限点见 utils/menus.ts 的 rbac:manage
        {
          path: 'roles',
          component: () => import('./views/Roles.vue'),
          meta: { title: '角色权限' },
        },
        {
          path: 'users',
          component: () => import('./views/Users.vue'),
          meta: { title: '管理员' },
        },
      ],
    },
    // 没有任何页面权限时的落点（不参与权限判断，但要有登录态）
    { path: '/no-permission', component: () => import('./views/NoPermission.vue') },
    // 兜底：未匹配的路径回工作台，避免白屏
    { path: '/:pathMatch(.*)*', redirect: '/dashboard' },
  ],
})

router.beforeEach(to => {
  if (to.path !== '/login' && !isLoggedIn()) {
    return '/login'
  }
  if (to.path === '/login' && isLoggedIn()) {
    return '/'
  }
  if (to.path === '/no-permission') {
    return true
  }
  const entry = menuOfPath(to.path)
  const state = loadPermState()
  const platformAdmin = isPlatformAdmin()
  // 平台专属页面先判店（与后端 tenant 段一致），再看权限点
  if (entry?.platformOnly && !platformAdmin) {
    ElMessage.warning('该页面仅平台自营管理员可访问')
    return fallbackPath(state, platformAdmin)
  }
  if (!canPage(state, entry?.perm)) {
    ElMessage.warning(
      entry?.perm
        ? `无权访问「${entry.title}」（${entry.perm}），请联系店铺管理员分配权限`
        : '无权访问该页面',
    )
    return fallbackPath(state, platformAdmin)
  }
  return true
})

/** 被挡下之后去哪儿：第一个有权限的页面；一个都没有就去无权限页，避免来回弹。 */
function fallbackPath(state: ReturnType<typeof loadPermState>, platformAdmin: boolean): string {
  return firstPermittedPath(MENUS, state, platformAdmin) || '/no-permission'
}

export default router
