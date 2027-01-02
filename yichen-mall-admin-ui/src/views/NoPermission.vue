<template>
  <div class="yc-fade no-perm">
    <el-icon class="big-lock"><Lock /></el-icon>
    <h1>当前账号没有任何页面权限</h1>
    <p>
      这个管理员既不是超级管理员，也没有绑定任何启用中的角色，所以后台页面一个都进不去。
      请联系店铺管理员在「管理员」页给他分配角色。
    </p>
    <div class="actions">
      <el-button :icon="Refresh" @click="retry">重新获取权限</el-button>
      <el-button type="primary" :icon="SwitchButton" @click="signOut">退出登录</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { Lock, Refresh, SwitchButton } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { fetchMyPermissions, isPlatformAdmin, logout } from '../api'
import { clearPermState, firstPermittedPath, loadPermState, savePermState } from '../utils/rbac'
import { MENUS } from '../utils/menus'

const router = useRouter()

/** 管理员刚配好权限时不用重新登录：重拉一次就能进 */
async function retry() {
  try {
    savePermState(await fetchMyPermissions())
    const next = firstPermittedPath(MENUS, loadPermState(), isPlatformAdmin())
    if (!next) {
      ElMessage.warning('仍然没有可访问的页面，请让管理员确认角色是启用状态')
      return
    }
    router.replace(next)
  } catch {
    clearPermState()
  }
}

function signOut() {
  logout()
  clearPermState()
  router.replace('/login')
}
</script>

<style scoped>
.no-perm {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: calc(100vh - 160px);
  text-align: center;
}
.big-lock {
  font-size: 42px;
  color: var(--yc-muted);
  margin-bottom: 16px;
}
.no-perm h1 {
  font-size: 20px;
  font-weight: 600;
  color: var(--yc-ink);
  margin: 0 0 10px;
}
.no-perm p {
  max-width: 520px;
  line-height: 1.75;
  color: var(--yc-muted);
  margin: 0 0 22px;
}
.actions {
  display: flex;
  gap: 10px;
}
</style>
