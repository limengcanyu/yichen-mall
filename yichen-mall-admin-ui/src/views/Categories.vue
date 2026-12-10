<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>分类管理</h1>
        <p>维护商品类目结构，支持多级分类与级联操作</p>
      </div>
      <el-button type="primary" :icon="Plus" @click="openCreate()">新增顶级分类</el-button>
    </div>

    <div class="mini-stats">
      <div class="mini-stat">
        <span>全部类目</span><strong>{{ flatCount }}</strong>
      </div>
      <div class="mini-stat">
        <span>顶级分类</span><strong>{{ tree.length }}</strong>
      </div>
      <div class="mini-stat">
        <span>子分类</span><strong>{{ flatCount - tree.length }}</strong>
      </div>
      <div class="mini-stat tip">
        <el-icon><InfoFilled /></el-icon><span>提示：删除父分类前请先删除其子分类</span>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head">
        <h3>类目结构</h3>
        <span class="head-note">共 {{ flatCount }} 个节点</span>
      </div>
      <div class="yc-card-body table-body">
        <el-table
          v-loading="loading"
          :data="tree"
          row-key="id"
          :tree-props="{ children: 'children' }"
          default-expand-all
        >
          <el-table-column label="分类名称" min-width="260">
            <template #default="{ row }">
              <div class="cat-name">
                <span class="cat-icon" :class="{ child: !!row.parentId }">
                  <el-icon v-if="row.parentId"><Files /></el-icon>
                  <el-icon v-else><FolderOpened /></el-icon>
                </span>
                <span class="cat-title">{{ row.name }}</span>
                <el-tag v-if="!row.parentId" size="small" effect="plain" type="info">顶级</el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="id" label="ID" width="90">
            <template #default="{ row }"
              ><span class="yc-mono">#{{ row.id }}</span></template
            >
          </el-table-column>
          <el-table-column label="排序" width="80">
            <template #default="{ row }">{{ row.sort ?? 0 }}</template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span class="state"
                ><i class="yc-dot" :class="row.status === 0 ? 'gray' : 'green'" />{{
                  row.status === 0 ? '停用' : '启用'
                }}</span
              >
            </template>
          </el-table-column>
          <el-table-column label="操作" width="230" align="right">
            <template #default="{ row }">
              <el-button link type="primary" :icon="Plus" @click="openCreate(row.id)"
                >子类</el-button
              >
              <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
              <el-button link type="danger" :icon="Delete" @click="doDelete(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="!loading && tree.length === 0" class="empty-state">
          <el-icon><FolderOpened /></el-icon>
          <p>还没有分类，先创建一个顶级分类吧</p>
          <el-button type="primary" plain :icon="Plus" @click="openCreate()">新建分类</el-button>
        </div>
      </div>
    </div>

    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑分类' : '新增分类'" width="440px">
      <el-form :model="form" label-width="76px" class="edit-form">
        <el-form-item label="分类名称">
          <el-input
            v-model="form.name"
            placeholder="例如：数码、手机、服饰"
            maxlength="30"
            show-word-limit
          />
        </el-form-item>
        <el-form-item v-if="!form.id && form.parentId" label="上级分类">
          <el-tag type="primary" effect="light">ID: {{ form.parentId }}</el-tag>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="doSave">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import { Plus, Edit, Delete, FolderOpened, Files, InfoFilled } from '@element-plus/icons-vue'
import { api } from '../api'

const tree = ref<any[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const saving = ref(false)
const form = reactive<{ id?: number; name: string; parentId?: number }>({ name: '' })

const flatCount = computed(() => {
  const count = (nodes: any[]): number => nodes.reduce((n, x) => n + 1 + count(x.children || []), 0)
  return count(tree.value)
})

async function load() {
  loading.value = true
  try {
    tree.value = await api.get('/admin/categories/tree')
  } finally {
    loading.value = false
  }
}

function openCreate(parentId?: number) {
  form.id = undefined
  form.name = ''
  form.parentId = parentId
  dialogVisible.value = true
}

function openEdit(row: any) {
  form.id = row.id
  form.name = row.name
  form.parentId = undefined
  dialogVisible.value = true
}

async function doSave() {
  if (!form.name.trim()) return
  saving.value = true
  try {
    if (form.id) {
      await api.put('/admin/categories', { id: form.id, name: form.name })
    } else {
      await api.post('/admin/categories', { name: form.name, parentId: form.parentId || undefined })
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function doDelete(row: any) {
  await ElMessageBox.confirm(
    `确定删除分类「${row.name}」？若含子分类需先删除子分类。`,
    '删除确认',
    {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    },
  )
  await api.delete(`/admin/categories/${row.id}`)
  await load()
}

onMounted(load)
</script>

<style scoped>
.mini-stats {
  display: grid;
  grid-template-columns: 150px 150px 150px 1fr;
  gap: 14px;
  margin-bottom: 18px;
}
.mini-stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px 18px;
  background: #fff;
  border: 1px solid var(--yc-border);
  border-radius: 12px;
  box-shadow: var(--yc-shadow);
}
.mini-stat span {
  font-size: 11px;
  color: var(--yc-muted);
}
.mini-stat strong {
  font-size: 22px;
  font-weight: 700;
}
.mini-stat.tip {
  flex-direction: row;
  align-items: center;
  gap: 8px;
  color: #b45309;
  background: #fffbeb;
  border-color: #fde68a;
}
.mini-stat.tip .el-icon {
  font-size: 16px;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
}
.table-body {
  padding: 6px 20px 20px !important;
}
.cat-name {
  display: flex;
  align-items: center;
  gap: 10px;
}
.cat-icon {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: #eef2ff;
  color: #4f46e5;
  font-size: 15px;
  flex-shrink: 0;
}
.cat-icon.child {
  background: #f5f3ff;
  color: #8b5cf6;
}
.cat-title {
  font-weight: 600;
}
.state {
  display: inline-flex;
  align-items: center;
  font-size: 12px;
}
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 50px 0 30px;
  color: #9ca3af;
}
.empty-state .el-icon {
  font-size: 44px;
  color: #c7d2fe;
  margin-bottom: 12px;
}
.empty-state p {
  margin: 0 0 16px;
  font-size: 13px;
}
.edit-form {
  padding-top: 6px;
}
@media (max-width: 1100px) {
  .mini-stats {
    grid-template-columns: repeat(3, 1fr);
  }
  .mini-stat.tip {
    display: none;
  }
}
</style>
