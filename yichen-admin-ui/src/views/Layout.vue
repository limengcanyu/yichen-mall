<template>
  <el-container class="layout">
    <el-aside width="200px">
      <div class="logo">易宸管理后台</div>
      <el-menu :default-active="$route.path" router>
        <el-menu-item index="/categories">分类管理</el-menu-item>
        <el-menu-item index="/products">商品管理</el-menu-item>
        <el-menu-item index="/orders">订单管理</el-menu-item>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="header">
        <span />
        <span>
          {{ username }}
          <el-button link type="danger" @click="doLogout">退出</el-button>
        </span>
      </el-header>
      <el-main>
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'
import { currentUsername, logout } from '../api'

const router = useRouter()
const username = currentUsername()

function doLogout() {
  logout()
  router.push('/login')
}
</script>

<style scoped>
.layout {
  height: 100vh;
}
.logo {
  height: 60px;
  line-height: 60px;
  text-align: center;
  font-weight: bold;
  color: #fff;
  background: #409eff;
}
.el-aside {
  background: #fff;
}
.header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-bottom: 1px solid #e4e7ed;
  background: #fff;
}
</style>
