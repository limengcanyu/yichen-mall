<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>角色权限</h1>
        <p>
          管理员进后台能看到哪些页面、能点哪些按钮，由他绑定的「启用中的角色」决定。
          超级管理员不落角色，直接全部放行；改完即时生效，无需重新登录
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建角色</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head role-head">
        <div class="legend">
          <span class="legend-item"><i class="dot on" />启用 {{ enabledCount }} 个</span>
          <span class="legend-item"><i class="dot off" />停用 {{ rows.length - enabledCount }} 个</span>
          <span class="legend-item hint">内置角色不可删除，但可以改权限</span>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="id"
          empty-text="还没有角色，点右上角新建；新开子店铺会自动带四个内置角色"
        >
          <el-table-column label="角色" min-width="230">
            <template #default="{ row }">
              <div class="role-name">
                <span class="strong">{{ row.name }}</span>
                <el-tag v-if="row.builtIn" size="small" effect="plain" type="info">内置</el-tag>
              </div>
              <div class="muted role-remark">{{ row.remark || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="编码" width="150">
            <template #default="{ row }"
              ><span class="yc-mono strong">{{ row.code }}</span></template
            >
          </el-table-column>
          <el-table-column label="权限点" width="110" align="right">
            <template #default="{ row }">
              <span :class="row.permCount === 0 ? 'warn-text' : 'num'">{{ row.permCount }}</span>
            </template>
          </el-table-column>
          <el-table-column label="管理员" width="100" align="right">
            <template #default="{ row }"><span class="num">{{ row.userCount }}</span></template>
          </el-table-column>
          <el-table-column label="排序" width="80" align="center">
            <template #default="{ row }"><span class="muted">{{ row.sortNo }}</span></template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'" effect="plain">
                {{ row.status === 1 ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="200" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openPerms(row)">配置权限</el-button>
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
              <el-button
                link
                type="danger"
                :disabled="row.builtIn || row.userCount > 0"
                :title="deleteHint(row)"
                @click="remove(row)"
                >删除</el-button
              >
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- 配置权限 -->
    <el-drawer v-model="permVisible" :title="permTitle" size="720px">
      <div class="perm-bar">
        <div class="perm-count">
          已选 <b>{{ selected.length }}</b> / {{ totalPerms }} 个权限点
          <span v-if="selected.length === 0" class="warn-text">（空角色的管理员连工作台都进不去）</span>
        </div>
        <div>
          <el-button link type="primary" @click="selectAll(true)">全选</el-button>
          <el-button link type="primary" @click="selectAll(false)">清空</el-button>
        </div>
      </div>

      <div v-loading="permLoading" class="perm-groups">
        <div v-for="group in groups" :key="group.group" class="perm-group">
          <div class="perm-group-head">
            <el-checkbox
              :model-value="groupChecked(group)"
              :indeterminate="groupIndeterminate(group)"
              @change="checked => toggleGroup(group, !!checked)"
              >{{ group.group }}</el-checkbox
            >
            <span class="muted">{{ groupPerms(group).length }} / {{ group.perms.length }}</span>
          </div>
          <div class="perm-items">
            <el-checkbox-group v-model="selected">
              <el-checkbox
                v-for="perm in group.perms"
                :key="perm.code"
                :value="perm.code"
                class="perm-item"
              >
                <span>{{ perm.name }}</span>
                <span class="yc-mono perm-code">{{ perm.code }}</span>
              </el-checkbox>
            </el-checkbox-group>
          </div>
        </div>
      </div>

      <template #footer>
        <el-button @click="permVisible = false">取消</el-button>
        <el-button type="primary" :loading="permSaving" @click="savePerms">保存权限</el-button>
      </template>
    </el-drawer>

    <!-- 新建 / 编辑角色 -->
    <el-drawer v-model="formVisible" :title="editingId ? '编辑角色' : '新建角色'" size="460px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px" @submit.prevent>
        <el-form-item label="编码" prop="code">
          <el-input
            v-model="form.code"
            :disabled="!!editingId"
            placeholder="如 warehouse，保存时统一转小写"
            maxlength="32"
            show-word-limit
          />
          <p class="field-hint">
            小写字母开头，可含数字 / 下划线 / 短横线，2~32 位；创建后不可修改
          </p>
        </el-form-item>
        <el-form-item label="名称" prop="name">
          <el-input v-model="form.name" placeholder="如 仓储" maxlength="32" show-word-limit />
        </el-form-item>
        <el-form-item label="说明">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="2"
            maxlength="120"
            show-word-limit
            placeholder="这个角色负责哪些事，给配权限的人看"
          />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortNo" :min="0" :max="9999" />
          <p class="field-hint">数字越小越靠前，默认 10</p>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch
            v-model="form.status"
            :active-value="1"
            :inactive-value="0"
            active-text="启用"
            inactive-text="停用"
          />
          <p class="field-hint">停用后，绑了它的管理员立刻失去这些权限</p>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="formSaving" @click="submit">保存</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import {
  createRbacRole,
  deleteRbacRole,
  fetchPermissionGroups,
  getRbacRole,
  listRbacRoles,
  saveRbacRolePerms,
  updateRbacRole,
  type PermissionGroup,
  type RoleRowView,
} from '../api'

const rows = ref<RoleRowView[]>([])
const groups = ref<PermissionGroup[]>([])
const loading = ref(false)

const enabledCount = computed(() => rows.value.filter(row => row.status === 1).length)
const totalPerms = computed(() => groups.value.reduce((sum, group) => sum + group.perms.length, 0))

async function load() {
  loading.value = true
  try {
    const [roles, perms] = await Promise.all([listRbacRoles(), fetchPermissionGroups()])
    rows.value = roles
    groups.value = perms
  } catch {
    // 错误提示由 api 拦截器统一弹出
  } finally {
    loading.value = false
  }
}

function deleteHint(raw: any): string {
  const row = raw as RoleRowView
  if (row.builtIn) {
    return '内置角色不可删除'
  }
  if (row.userCount > 0) {
    return `还有 ${row.userCount} 个管理员绑着它，先解绑再删`
  }
  return ''
}

// ===== 配置权限 =====
const permVisible = ref(false)
const permLoading = ref(false)
const permSaving = ref(false)
const currentRole = ref<RoleRowView | null>(null)
const selected = ref<string[]>([])

const permTitle = computed(() =>
  currentRole.value ? `配置权限 · ${currentRole.value.name}` : '配置权限',
)

function groupPerms(group: PermissionGroup): string[] {
  return group.perms.filter(perm => selected.value.includes(perm.code)).map(perm => perm.code)
}

function groupChecked(group: PermissionGroup): boolean {
  const codes = group.perms.map(perm => perm.code)
  return codes.length > 0 && codes.every(code => selected.value.includes(code))
}

function groupIndeterminate(group: PermissionGroup): boolean {
  const picked = groupPerms(group).length
  return picked > 0 && picked < group.perms.length
}

function toggleGroup(group: PermissionGroup, checked: boolean) {
  const codes = group.perms.map(perm => perm.code)
  const rest = selected.value.filter(code => !codes.includes(code))
  selected.value = checked ? [...rest, ...codes] : rest
}

function selectAll(on: boolean) {
  selected.value = on ? groups.value.flatMap(group => group.perms.map(perm => perm.code)) : []
}

async function openPerms(raw: any) {
  const row = raw as RoleRowView
  currentRole.value = row
  permVisible.value = true
  permLoading.value = true
  selected.value = []
  try {
    const detail = await getRbacRole(row.id)
    selected.value = detail.perms
  } catch {
    permVisible.value = false
  } finally {
    permLoading.value = false
  }
}

async function savePerms() {
  if (!currentRole.value) return
  permSaving.value = true
  try {
    const detail = await saveRbacRolePerms(currentRole.value.id, selected.value)
    ElMessage.success(`已保存 ${detail.perms.length} 个权限点，相关管理员下次操作即生效`)
    permVisible.value = false
    await load()
  } catch {
    // 拦截器已提示
  } finally {
    permSaving.value = false
  }
}

// ===== 新建 / 编辑 =====
const formVisible = ref(false)
const formSaving = ref(false)
const editingId = ref<number | null>(null)
const formRef = ref<FormInstance>()
const form = reactive({ code: '', name: '', remark: '', sortNo: 10, status: 1 })

const rules: FormRules = {
  code: [
    { required: true, message: '请输入角色编码', trigger: 'blur' },
    {
      pattern: /^[a-z][a-z0-9_-]{1,31}$/,
      message: '小写字母开头，可含数字 / 下划线 / 短横线，2~32 位',
      trigger: 'blur',
    },
  ],
  name: [{ required: true, message: '请输入角色名称', trigger: 'blur' }],
}

function openCreate() {
  editingId.value = null
  form.code = ''
  form.name = ''
  form.remark = ''
  form.sortNo = (rows.value.length + 1) * 10
  form.status = 1
  formVisible.value = true
  formRef.value?.clearValidate()
}

function openEdit(raw: any) {
  const row = raw as RoleRowView
  editingId.value = row.id
  form.code = row.code
  form.name = row.name
  form.remark = row.remark || ''
  form.sortNo = row.sortNo
  form.status = row.status
  formVisible.value = true
  formRef.value?.clearValidate()
}

async function submit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  formSaving.value = true
  try {
    if (editingId.value) {
      await updateRbacRole(editingId.value, {
        name: form.name,
        remark: form.remark,
        sortNo: form.sortNo,
        status: form.status,
      })
      ElMessage.success('角色已更新')
    } else {
      const detail = await createRbacRole({
        code: form.code,
        name: form.name,
        remark: form.remark,
        sortNo: form.sortNo,
        status: form.status,
      })
      ElMessage.success(`角色已创建，接着给它勾权限（当前 0 个）`)
      formVisible.value = false
      await load()
      // 新建后直接进配置权限，省一次点击
      const created = rows.value.find(row => row.id === detail.role.id)
      if (created) {
        openPerms(created)
      }
      return
    }
    formVisible.value = false
    await load()
  } catch {
    // 拦截器已提示
  } finally {
    formSaving.value = false
  }
}

async function remove(raw: any) {
  const row = raw as RoleRowView
  const confirmed = await ElMessageBox.confirm(
    `删除角色「${row.name}」后，它的 ${row.permCount} 个权限点一起作废，确认删除？`,
    '删除角色',
    { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
  ).catch(() => false)
  if (!confirmed) return
  try {
    await deleteRbacRole(row.id)
    ElMessage.success('角色已删除')
    await load()
  } catch {
    // 拦截器已提示
  }
}

onMounted(load)
</script>

<style scoped>
.role-head {
  justify-content: space-between;
}
.legend {
  display: flex;
  align-items: center;
  gap: 16px;
  color: var(--yc-muted);
  font-size: 13px;
}
.legend .dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  margin-right: 6px;
}
.legend .dot.on {
  background: #10b981;
}
.legend .dot.off {
  background: #cbd5e1;
}
.legend .hint {
  color: #94a3b8;
}
.role-name {
  display: flex;
  align-items: center;
  gap: 8px;
}
.role-remark {
  font-size: 12px;
  margin-top: 2px;
}
.num {
  font-variant-numeric: tabular-nums;
}
.warn-text {
  color: #d97706;
  font-size: 12px;
}
.field-hint {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--yc-muted);
  line-height: 1.6;
}
.perm-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 0 12px;
  border-bottom: 1px solid var(--yc-border);
  font-size: 13px;
  color: var(--yc-muted);
}
.perm-count b {
  color: var(--yc-primary);
  font-size: 15px;
  margin: 0 2px;
}
.perm-groups {
  padding-top: 6px;
}
.perm-group {
  padding: 12px 0 4px;
  border-bottom: 1px dashed var(--yc-border);
}
.perm-group:last-child {
  border-bottom: none;
}
.perm-group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  color: var(--yc-muted);
}
.perm-items {
  padding: 6px 0 8px 24px;
}
.perm-items :deep(.el-checkbox-group) {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 2px 10px;
}
.perm-item {
  margin-right: 0;
  height: 30px;
  overflow: hidden;
}
.perm-item :deep(.el-checkbox__label) {
  display: flex;
  align-items: center;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
}
.perm-code {
  margin-left: 6px;
  font-size: 11px;
  color: #94a3b8;
  overflow: hidden;
  text-overflow: ellipsis;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
</style>
