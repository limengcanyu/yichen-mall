import { createApp } from 'vue'
import Vant from 'vant'
import 'vant/lib/index.css'
import './styles/theme.css'
import App from './App.vue'
import { router } from './router'
import { bootstrap } from './api'

bootstrap().finally(() => {
  createApp(App).use(Vant).use(router).mount('#app')
})
