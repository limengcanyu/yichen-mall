import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 买家前台 H5：开发代理到本地后端，端口 5175
export default defineConfig({
  plugins: [vue()],
  server: {
    host: '0.0.0.0',
    port: 5175,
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
