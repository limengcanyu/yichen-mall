import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import Components from 'unplugin-vue-components/vite'
import { VantResolver } from 'unplugin-vue-components/resolvers'

// 买家前台 H5：开发代理到本地后端，端口 5175
export default defineConfig({
  plugins: [
    vue(),
    // Vant 按需引入：模板里的 <van-*> 自动注册并注入对应组件样式，
    // 业务代码无需逐个 import，详见 docs/设计_M36-性能与依赖收口.md
    Components({
      resolvers: [VantResolver()],
      dts: 'src/components.d.ts',
      dirs: [],
    }),
  ],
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
