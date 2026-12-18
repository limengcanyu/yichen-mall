import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

// 开发代理到本地后端（yichen-mall-server 默认 8081）
export default defineConfig({
  plugins: [
    vue(),
    // Element Plus 按需引入：模板里的 <el-*> 与 v-loading 指令自动注册并注入样式，
    // 业务代码无需逐个 import，详见 docs/设计_M10-3_管理端包体瘦身.md
    Components({
      resolvers: [ElementPlusResolver({ directives: true })],
      dts: 'src/components.d.ts',
      dirs: [],
    }),
  ],
  server: {
    port: 5174,
    proxy: {
      '/api': {
        target: 'http://localhost:8081',
        changeOrigin: true,
      },
      '/uploads': {
        target: 'http://localhost:8081',
        changeOrigin: true,
      },
    },
  },
})
