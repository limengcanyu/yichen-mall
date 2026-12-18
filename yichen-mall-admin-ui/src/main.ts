import { createApp } from 'vue'
// Element Plus 按需引入：组件与指令由 unplugin-vue-components 自动注册并注入样式；
// ElMessage / ElMessageBox 是函数式调用不经模板，这里显式引入它们各自的样式。
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'
import './styles/theme.css'
import App from './App.vue'
import router from './router'

createApp(App).use(router).mount('#app')
