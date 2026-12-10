import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发代理到本地后端（yichen-mall-server 默认 8081）
export default defineConfig({
  plugins: [vue()],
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
