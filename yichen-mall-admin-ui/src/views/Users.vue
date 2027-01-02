<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>管理员</h1>
        <p>
          给管理员分配角色，他就拥有这些角色权限点的并集。超级管理员不落角色、直接全部放行；
          为免把自己锁在门外，不能修改自己的角色，也不能把最后一个能管权限的人降掉
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head user-head">
        <div class="legend">
          <span class="legend-item">共 {{ rows.length }} 个管理员</span>
          <span class="legend-item">超级管理员 {{ superCount }} 个 · 走角色授权 {{ rows.length - superCount }} 个</span>
        </div>
        <span class="muted tiny">管理员账号本身的新增 / 停用不在本页，仍按原运维方式处理</span>
      </div>

      <div class="table-body">
        <el-table v-loading="loading" :data="rows" row-key="id" empty-text="没有管理员">
          <el-table-column label="账号" min-width="200">
            <template #default="{ row }">
              <div class="user-name">
                <span class="strong">{{ row.username }}</span>
                <el-tag v-if="isSelf(row)" size="small" effect="plain">当前登录</el-tag>
              </div>
              <div class="muted tiny">{{ row.nickname || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="140">
            <template #default="{ row }">
              <el-tag v-if="row.superAdmin" size="small" type="warning" effect="plain">
                超级管理员
              </el-tag>
              <span v-else class="muted">普通管理员</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'" effect="plain">
                {{ row.status === 1 ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="角色" min-width="260">
            <template #default="{ row }">
              <div v-if="row.roles.length" class="role-tags">
                <el-tag
                  v-for="role in row.roles"
                  :key="role.id"
                  size="small"
                  effect="plain"
                  type="primary"
                  >{{ role.name }}</el-tag
                >
              </div>
              <span v-else class="muted">
                {{ row.superAdmin ? '超管不需要角色' : '未分配角色（登录后无任何页面权限）' }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="140" align="right">
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                :disabled="row.superAdmin || isSelf(row)"
                :title="assignHint(row)"
                @click="openAssign(row)"
                >分配角色</el-button
              >
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer v-model="assignVisible" :title="assignTitle" size="520px">
      <div class="assign-tip">
        勾选后保存即整组覆盖（不是追加）：没勾的角色会被收回，相关管理员下次操作时生效
      </div>
      <div v-loading="assignLoading" class="role-list">
        <el-checkbox-group v-model="checkedRoleIds">
          <label v-for="role in roles" :key="role.id" class="role-row">
            <el-checkbox :value="role.id" :disabled="role.status !== 1">
              <span class="strong">{{ role.name }}</span>
              <span class="yc-mono role-code">{{ role.code }}</span>
              <span class="muted tiny role-meta">
                {{ role.permCount }} 个权限点 · {{ role.userCount }} 人
                <template v-if="role.builtIn"> · 内置</template>
                <template v-if="role.status !== 1"> · 已停用（绑了也不生效）</template>
              </span>
            </el-checkbox>
          </label>
        </el-checkbox-group>
        <el-empty v-if="roles.length === 0" description="还没有角色，先到「角色权限」页建一个" />
      </div>
      <template #footer>
        <el-button @click="assignVisible = false">取消</el-button>
        <el-button type="primary" :loading="assignSaving" @click="saveAssign">保存</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import {
  currentUsername,
  listAdminUsers,
  listRbacRoles,
  saveAdminUserRoles,
  type AdminUserRowView,
  type RoleRowView,
} from '../api'

const rows = ref<AdminUserRowView[]>([])
const roles = ref<RoleRowView[]>([])
const loading = ref(false)

const superCount = computed(() => rows.value.filter(row => row.superAdmin).length)

function isSelf(raw: any): boolean {
  return (raw as AdminUserRowView).username === currentUsername()
}

function assignHint(raw: any): string {
  const row = raw as AdminUserRowView
  if (row.superAdmin) {
    return '超级管理员不需要角色（也不参与角色分配）'
  }
  if (isSelf(row)) {
    return '不能修改自己的角色，请让其他管理员操作'
  }
  return ''
}

async function load() {
  loading.value = true
  try {
    const [users, roleRows] = await Promise.all([listAdminUsers(), listRbacRoles()])
    rows.value = users
    roles.value = roleRows
  } catch {
    // 错误提示由 api 拦截器统一弹出
  } finally {
    loading.value = false
  }
}

const assignVisible = ref(false)
const assignLoading = ref(false)
const assignSaving = ref(false)
const target = ref<AdminUserRowView | null>(null)
const checkedRoleIds = ref<number[]>([])

const assignTitle = computed(() =>
  target.value ? `分配角色 · ${target.value.username}` : '分配角色',
)

async function openAssign(raw: any) {
  const row = raw as AdminUserRowView
  target.value = row
  assignVisible.value = true
  assignLoading.value = true
  checkedRoleIds.value = []
  try {
    // 列表里的 roles 是实时值，但保存前重拉一次，避免两个人同时改同一个人
    const fresh = await listAdminUsers()
    rows.value = fresh
    const latest = fresh.find(item => item.id === row.id)
    checkedRoleIds.value = latest ? latest.roles.map(role => role.id) : []
  } catch {
    assignVisible.value = false
  } finally {
    assignLoading.value = false
  }
}

async function saveAssign() {
  if (!target.value) return
  assignSaving.value = true
  try {
    const saved = await saveAdminUserRoles(target.value.id, checkedRoleIds.value)
    ElMessage.success(
      saved.roles.length
        ? `已分配 ${saved.roles.length} 个角色，该管理员下次操作即按新权限校验`
        : '已收回全部角色，该管理员将无法进入后台',
    )
    assignVisible.value = false
    await load()
  } catch {
    // 拦截器已提示
  } finally {
    assignSaving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.user-head {
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px;
}
.legend {
  display: flex;
  align-items: center;
  gap: 16px;
  color: var(--yc-muted);
  font-size: 13px;
}
.user-name {
  display: flex;
  align-items: center;
  gap: 8px;
}
.tiny {
  font-size: 12px;
}
.role-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.assign-tip {
  padding: 10px 12px;
  margin-bottom: 12px;
  background: #f8fafc;
  border-left: 3px solid var(--yc-primary);
  color: var(--yc-muted);
  font-size: 12px;
  line-height: 1.7;
}
.role-list {
  min-height: 80px;
}
.role-row {
  display: block;
  padding: 8px 0;
  border-bottom: 1px dashed var(--yc-border);
}
.role-row:last-child {
  border-bottom: none;
}
.role-code {
  margin-left: 6px;
  font-size: 12px;
  color: #64748b;
}
.role-meta {
  margin-left: 10px;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
</style>
