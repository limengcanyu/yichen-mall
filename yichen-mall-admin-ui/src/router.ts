import { createRouter, createWebHashHistory } from 'vue-router'
import { isLoggedIn, isPlatformAdmin } from './api'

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
      ],
    },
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
  if (to.meta.platformOnly && !isPlatformAdmin()) {
    return '/dashboard'
  }
  return true
})

export default router
