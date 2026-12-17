import { defineConfig } from 'vitest/config'

// 纯函数单测：不需要 jsdom / 组件挂载，node 环境足够
export default defineConfig({
  test: {
    environment: 'node',
    include: ['src/**/*.spec.ts'],
  },
})
