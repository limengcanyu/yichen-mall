import { createRouter, createWebHashHistory } from 'vue-router'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', redirect: '/home' },
    { path: '/home', component: () => import('./views/Home.vue'), meta: { tab: true } },
    { path: '/category', component: () => import('./views/Category.vue'), meta: { tab: true } },
    { path: '/cart', component: () => import('./views/Cart.vue'), meta: { tab: true } },
    { path: '/mine', component: () => import('./views/Mine.vue'), meta: { tab: true } },
    { path: '/product/:id', component: () => import('./views/ProductDetail.vue') },
    { path: '/checkout', component: () => import('./views/Checkout.vue') },
    { path: '/pay/:orderId', component: () => import('./views/Pay.vue') },
    { path: '/orders', component: () => import('./views/Orders.vue') },
    { path: '/order/:id', component: () => import('./views/OrderDetail.vue') },
    { path: '/comment/:orderId', component: () => import('./views/Comment.vue') },
    { path: '/search', component: () => import('./views/Search.vue') },
    { path: '/login', component: () => import('./views/Login.vue') },
    { path: '/addresses', component: () => import('./views/Addresses.vue') },
    { path: '/coupons', component: () => import('./views/Coupons.vue') },
    { path: '/points', component: () => import('./views/Points.vue') },
    { path: '/notices', component: () => import('./views/Notices.vue') },
    { path: '/consults', component: () => import('./views/Consults.vue') },
    { path: '/point-exchange', component: () => import('./views/PointExchange.vue') },
    { path: '/sign-in', component: () => import('./views/SignIn.vue') },
    { path: '/favorites', component: () => import('./views/Favorites.vue') },
    { path: '/footprints', component: () => import('./views/Footprints.vue') },
    // 兜底：手输/历史遗留的错误 hash 回首页，避免白屏
    { path: '/:pathMatch(.*)*', redirect: '/home' },
  ],
  scrollBehavior() {
    return { top: 0 }
  },
})
