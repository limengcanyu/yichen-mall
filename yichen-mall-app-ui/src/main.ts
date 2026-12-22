import { createApp } from 'vue'
// Vant 按需引入：组件由 unplugin-vue-components 自动注册并注入样式；
// showToast / showConfirmDialog / showImagePreview 是函数式调用不经模板，这里显式引入它们的样式。
import 'vant/es/toast/style'
import 'vant/es/dialog/style'
import 'vant/es/image-preview/style'
import './styles/theme.css'
import App from './App.vue'
import { router } from './router'
import { bootstrap } from './api'

bootstrap().finally(() => {
  createApp(App).use(router).mount('#app')
})
