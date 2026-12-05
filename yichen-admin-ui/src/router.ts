import { createRouter, createWebHashHistory } from 'vue-router'
import { isLoggedIn } from './api'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/login', component: () => import('./views/Login.vue') },
    {
      path: '/',
      component: () => import('./views/Layout.vue'),
      redirect: '/categories',
      children: [
        { path: 'categories', component: () => import('./views/Categories.vue') },
        { path: 'products', component: () => import('./views/Products.vue') },
        { path: 'orders', component: () => import('./views/Orders.vue') },
      ],
    },
  ],
})

router.beforeEach(to => {
  if (to.path !== '/login' && !isLoggedIn()) {
    return '/login'
  }
  if (to.path === '/login' && isLoggedIn()) {
    return '/'
  }
  return true
})

export default router
