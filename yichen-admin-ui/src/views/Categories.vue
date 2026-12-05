<template>
  <el-card>
    <template #header>
      <div style="display: flex; justify-content: space-between; align-items: center">
        <span>商品分类</span>
        <el-button type="primary" @click="openCreate()">新增顶级分类</el-button>
      </div>
    </template>

    <el-table :data="tree" row-key="id" :tree-props="{ children: 'children' }" v-loading="loading">
      <el-table-column prop="id" label="ID" width="80" />
      <el-table-column prop="name" label="分类名称" />
      <el-table-column label="操作" width="240">
        <template #default="{ row }">
          <el-button link type="primary" @click="openCreate(row.id)">加子分类</el-button>
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" @click="doDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑分类' : '新增分类'" width="420px">
      <el-form :model="form" label-width="80px">
        <el-form-item label="分类名称">
          <el-input v-model="form.name" placeholder="请输入分类名称" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="doSave">保存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import { api } from '../api'

const tree = ref<any[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const saving = ref(false)
const form = reactive<{ id?: number; name: string; parentId?: number }>({ name: '' })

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
      await api.post('/admin/categories', {
        name: form.name,
        parentId: form.parentId || undefined,
      })
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function doDelete(row: any) {
  await ElMessageBox.confirm(`确定删除分类「${row.name}」？`, '提示', { type: 'warning' })
  await api.delete(`/admin/categories/${row.id}`)
  await load()
}

onMounted(load)
</script>
