<template>
  <!-- 中文 locale 由 ConfigProvider 下发（按需引入后不再 app.use(ElementPlus, { locale })） -->
  <el-config-provider :locale="zhCn">
    <router-view />
  </el-config-provider>
</template>

<script setup lang="ts">
import zhCn from 'element-plus/es/locale/lang/zh-cn'
</script>
