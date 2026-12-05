<template>
  <el-card>
    <template #header>
      <div style="display: flex; justify-content: space-between; align-items: center">
        <div style="display: flex; gap: 12px">
          <el-input v-model="query.name" placeholder="商品名称" clearable style="width: 200px" @keyup.enter="load" />
          <el-cascader
            v-model="query.categoryPath"
            :options="categoryTree"
            :props="{ value: 'id', label: 'name', emitPath: false, checkStrictly: true }"
            placeholder="按分类筛选"
            clearable
            style="width: 220px"
          />
          <el-button type="primary" @click="load">查询</el-button>
        </div>
        <el-button type="primary" @click="openCreate">新增商品</el-button>
      </div>
    </template>

    <el-table :data="records" v-loading="loading">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="name" label="商品名称" />
      <el-table-column prop="subTitle" label="副标题" />
      <el-table-column label="分类">
        <template #default="{ row }">{{ categoryName(row.categoryId) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'">
            {{ row.status === 1 ? '上架' : '下架' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="220">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row.id)">详情</el-button>
          <el-button v-if="row.status !== 1" link type="success" @click="setStatus(row, 1)">上架</el-button>
          <el-button v-else link type="warning" @click="setStatus(row, 0)">下架</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      style="margin-top: 16px; justify-content: flex-end"
      background
      layout="total, prev, pager, next"
      :total="total"
      :page-size="query.pageSize"
      v-model:current-page="query.pageNo"
      @current-change="load"
    />

    <!-- 新增商品 -->
    <el-dialog v-model="createVisible" title="新增商品" width="640px">
      <el-form :model="createForm" label-width="90px">
        <el-form-item label="商品名称">
          <el-input v-model="createForm.name" placeholder="请输入商品名称" />
        </el-form-item>
        <el-form-item label="分类">
          <el-cascader
            v-model="createForm.categoryPath"
            :options="categoryTree"
            :props="{ value: 'id', label: 'name', emitPath: false, checkStrictly: true }"
            placeholder="选择分类（叶子分类）"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="副标题">
          <el-input v-model="createForm.subTitle" placeholder="选填" />
        </el-form-item>
        <el-form-item v-for="(sku, i) in createForm.skus" :key="i" :label="`SKU ${i + 1}`">
          <div style="display: flex; gap: 8px; width: 100%">
            <el-input v-model="sku.name" placeholder="规格名称" style="flex: 2" />
            <el-input-number v-model="sku.price" :min="0.01" :precision="2" placeholder="价格" style="flex: 1" />
            <el-input-number v-model="sku.stock" :min="1" :step="1" placeholder="库存" style="flex: 1" />
            <el-button link type="danger" :disabled="createForm.skus.length <= 1" @click="createForm.skus.splice(i, 1)">
              删除
            </el-button>
          </div>
        </el-form-item>
        <el-form-item>
          <el-button link type="primary" @click="createForm.skus.push({ name: '', price: 0.01, stock: 1 })">
            + 添加 SKU
          </el-button>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="doCreate">保存</el-button>
      </template>
    </el-dialog>

    <!-- 商品详情 -->
    <el-dialog v-model="detailVisible" title="商品详情" width="640px">
      <el-descriptions :column="2" border v-if="detail">
        <el-descriptions-item label="ID">{{ detail.id }}</el-descriptions-item>
        <el-descriptions-item label="名称">{{ detail.name }}</el-descriptions-item>
        <el-descriptions-item label="副标题">{{ detail.subTitle || '-' }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ detail.status === 1 ? '上架' : '下架' }}</el-descriptions-item>
      </el-descriptions>
      <el-table :data="detail?.skus || []" style="margin-top: 12px">
        <el-table-column prop="id" label="SKU ID" width="80" />
        <el-table-column prop="name" label="规格" />
        <el-table-column prop="price" label="价格(¥)" />
        <el-table-column prop="stock" label="可用库存" />
      </el-table>
    </el-dialog>
  </el-card>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { api } from '../api'

const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const categoryTree = ref<any[]>([])
const query = reactive({ pageNo: 1, pageSize: 10, name: '', categoryPath: undefined as number | undefined })

const createVisible = ref(false)
const creating = ref(false)
const createForm = reactive({
  name: '',
  subTitle: '',
  categoryPath: undefined as number | undefined,
  skus: [{ name: '', price: 0.01, stock: 1 } as { name: string; price: number; stock: number }],
})

const detailVisible = ref(false)
const detail = ref<any>(null)

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/spus', {
      params: {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        name: query.name || undefined,
        categoryId: query.categoryPath || undefined,
      },
    })
    records.value = data.records
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

async function loadCategories() {
  categoryTree.value = await api.get('/admin/categories/tree')
}

function categoryName(id: number): string {
  const find = (nodes: any[]): string => {
    for (const n of nodes) {
      if (n.id === id) return n.name
      const child = find(n.children || [])
      if (child) return child
    }
    return ''
  }
  return find(categoryTree.value)
}

function openCreate() {
  createForm.name = ''
  createForm.subTitle = ''
  createForm.categoryPath = undefined
  createForm.skus = [{ name: '', price: 0.01, stock: 1 }]
  createVisible.value = true
}

async function doCreate() {
  if (!createForm.name.trim() || !createForm.categoryPath) return
  const skus = createForm.skus.filter(s => s.name.trim())
  if (!skus.length) return
  creating.value = true
  try {
    await api.post('/admin/spus', {
      name: createForm.name,
      subTitle: createForm.subTitle || undefined,
      categoryId: createForm.categoryPath,
      skus,
    })
    createVisible.value = false
    await load()
  } finally {
    creating.value = false
  }
}

async function setStatus(row: any, status: number) {
  await api.put(`/admin/spus/${row.id}/status`, { status })
  await load()
}

async function openDetail(id: number) {
  detail.value = await api.get(`/admin/spus/${id}`)
  detailVisible.value = true
}

onMounted(() => {
  loadCategories()
  load()
})
</script>
