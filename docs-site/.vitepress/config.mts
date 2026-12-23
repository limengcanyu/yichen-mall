import { defineConfig } from 'vitepress'

export default defineConfig({
  title: '易宸商城 YiChen Mall',
  description: '易宸家族的开源电商系统 —— 简易之易，众星之宸',
  lang: 'zh-CN',
  lastUpdated: true,
  // GitHub Pages 发布在 /yichen-mall/ 子路径下，由 workflow 注入 DOCS_BASE；
  // 本地 vitepress dev 不设该变量，走根路径，访问更顺手。
  base: process.env.DOCS_BASE || '/',
  // 本地开发地址（localhost:8081/8082）在构建环境无法访问，属预期
  ignoreDeadLinks: 'localhostLinks',
  themeConfig: {
    nav: [
      { text: '指南', link: '/guide/quick-start' },
      { text: '架构', link: '/guide/architecture' },
      {
        text: '项目资料',
        items: [
          { text: '规划与路线图', link: '/guide/plan' },
          { text: '接口清单', link: '/guide/api' },
          { text: '版本说明', link: '/guide/releases' },
          { text: '全量体检报告', link: '/guide/audit' },
        ],
      },
      { text: 'FAQ', link: '/guide/faq' },
    ],
    sidebar: [
      {
        text: '开始',
        items: [
          { text: '项目介绍', link: '/' },
          { text: '快速开始', link: '/guide/quick-start' },
          { text: '演示导览', link: '/guide/demo' },
          { text: '部署指南', link: '/guide/deployment' },
        ],
      },
      {
        text: '深入',
        items: [
          { text: '架构与核心设计', link: '/guide/architecture' },
          { text: '接口清单', link: '/guide/api' },
          { text: '常见问题', link: '/guide/faq' },
        ],
      },
      {
        text: '项目资料',
        items: [
          { text: '规划与路线图', link: '/guide/plan' },
          { text: '版本说明', link: '/guide/releases' },
          { text: '全量体检报告', link: '/guide/audit' },
        ],
      },
    ],
    socialLinks: [{ icon: 'github', link: 'https://github.com/limengcanyu/yichen-mall' }],
    outline: { label: '本页目录', level: [2, 3] },
    docFooter: { prev: '上一篇', next: '下一篇' },
    returnToTopLabel: '回到顶部',
    search: { provider: 'local' },
  },
})
