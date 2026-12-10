<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>商品管理</h1>
        <p>管理商品信息与 SKU 规格，控制上架状态</p>
      </div>
      <el-button type="primary" :icon="Plus" @click="openCreate">新增商品</el-button>
    </div>

    <!-- 筛选栏 -->
    <div class="filter-bar yc-card">
      <div class="filter-field">
        <label>商品名称</label>
        <el-input
          v-model="query.name"
          placeholder="搜索商品名称"
          clearable
          :prefix-icon="Search"
          @keyup.enter="doSearch"
        />
      </div>
      <div class="filter-field">
        <label>所属分类</label>
        <el-cascader
          v-model="query.categoryPath"
          :options="categoryTree"
          :props="{ value: 'id', label: 'name', emitPath: false, checkStrictly: true }"
          placeholder="全部分类"
          clearable
        />
      </div>
      <div class="filter-actions">
        <el-button type="primary" :icon="Search" @click="doSearch">查询</el-button>
        <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
      </div>
      <div class="filter-total">
        共 <strong>{{ total }}</strong> 件商品
      </div>
    </div>

    <div class="yc-card table-card">
      <div class="yc-card-head">
        <h3>商品列表</h3>
        <span class="head-note">SKU 名称与价格为下单快照</span>
      </div>
      <div class="table-body">
        <el-table v-loading="loading" :data="records" row-key="id">
          <el-table-column prop="id" label="ID" width="70">
            <template #default="{ row }"
              ><span class="yc-mono">#{{ row.id }}</span></template
            >
          </el-table-column>
          <el-table-column label="商品" min-width="240">
            <template #default="{ row }">
              <div class="goods-cell">
                <span class="yc-avatar">{{ row.name?.slice(0, 1) }}</span>
                <span class="goods-text"
                  ><b>{{ row.name }}</b
                  ><small>{{ row.subTitle || '暂无副标题' }}</small></span
                >
              </div>
            </template>
          </el-table-column>
          <el-table-column label="分类" width="150">
            <template #default="{ row }"
              ><span class="cat-chip">{{
                categoryName(row.categoryId) || '未分类'
              }}</span></template
            >
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <span class="state-pill" :class="row.status === 1 ? 'on' : 'off'">
                <i class="yc-dot" :class="row.status === 1 ? 'green' : 'gray'" />{{
                  row.status === 1 ? '上架中' : '已下架'
                }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="180" align="right">
            <template #default="{ row }">
              <el-button link type="primary" :icon="View" @click="openDetail(row.id)"
                >详情</el-button
              >
              <el-button
                v-if="row.status !== 1"
                link
                type="success"
                :icon="Top"
                @click="setStatus(row, 1)"
                >上架</el-button
              >
              <el-button v-else link type="warning" :icon="Bottom" @click="setStatus(row, 0)"
                >下架</el-button
              >
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!loading && records.length === 0" class="empty-state">
          <el-icon><Box /></el-icon>
          <p>没有找到商品，换个条件试试或新建一个</p>
        </div>

        <div class="pager">
          <el-pagination
            v-model:current-page="query.pageNo"
            background
            layout="total, prev, pager, next"
            :total="total"
            :page-size="query.pageSize"
            @current-change="load"
          />
        </div>
      </div>
    </div>

    <!-- 新增商品 -->
    <el-dialog v-model="createVisible" title="新增商品" width="660px">
      <div class="dialog-section">
        <div class="section-title"><span class="section-index">1</span>基础信息</div>
        <el-form :model="createForm" label-width="86px">
          <el-form-item label="商品名称">
            <el-input
              v-model="createForm.name"
              placeholder="请输入商品名称"
              maxlength="40"
              show-word-limit
            />
          </el-form-item>
          <el-form-item label="所属分类">
            <el-cascader
              v-model="createForm.categoryPath"
              :options="categoryTree"
              :props="{ value: 'id', label: 'name', emitPath: false, checkStrictly: true }"
              placeholder="选择分类（建议选择叶子分类）"
              style="width: 100%"
            />
          </el-form-item>
          <el-form-item label="副标题">
            <el-input v-model="createForm.subTitle" placeholder="选填，一句话卖点" />
          </el-form-item>
          <el-form-item label="商品主图">
            <div class="image-uploader">
              <el-upload
                class="image-upload"
                :show-file-list="false"
                :http-request="uploadMainImage"
                accept="image/png,image/jpeg,image/gif,image/webp,image/svg+xml"
                :before-upload="beforeImageUpload"
              >
                <img
                  v-if="createForm.mainImage"
                  :src="createForm.mainImage"
                  class="image-preview"
                />
                <div v-else class="image-placeholder">
                  <el-icon><Plus /></el-icon>
                  <span>点击上传</span>
                </div>
              </el-upload>
              <div class="image-tip">
                <span v-if="uploading">上传中…</span>
                <span v-else-if="createForm.mainImage">
                  已上传，<el-button link type="primary" @click="createForm.mainImage = ''"
                    >移除</el-button
                  >
                </span>
                <span v-else>选填，PNG/JPG/GIF/WebP/SVG，≤5MB</span>
              </div>
            </div>
          </el-form-item>
        </el-form>
      </div>
      <div class="dialog-section">
        <div class="section-title">
          <span class="section-index">2</span>SKU 规格
          <el-button
            link
            type="primary"
            :icon="Plus"
            class="add-sku"
            @click="createForm.skus.push({ name: '', price: 0.01, stock: 1 })"
            >添加规格</el-button
          >
        </div>
        <div class="sku-head">
          <span>规格名称</span><span>售价（¥）</span><span>库存</span><span />
        </div>
        <div v-for="(sku, i) in createForm.skus" :key="i" class="sku-row">
          <el-input v-model="sku.name" placeholder="如：曜石黑 256G" />
          <el-input-number
            v-model="sku.price"
            :min="0.01"
            :precision="2"
            controls-position="right"
          />
          <el-input-number v-model="sku.stock" :min="1" :step="1" controls-position="right" />
          <el-button
            link
            type="danger"
            :icon="Delete"
            :disabled="createForm.skus.length <= 1"
            @click="createForm.skus.splice(i, 1)"
          />
        </div>
      </div>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="doCreate">创建商品</el-button>
      </template>
    </el-dialog>

    <!-- 商品详情 -->
    <el-dialog v-model="detailVisible" title="商品详情" width="680px" class="detail-dialog">
      <template v-if="detail">
        <div class="detail-banner">
          <span class="yc-avatar big">{{ detail.name?.slice(0, 1) }}</span>
          <div>
            <h2>{{ detail.name }}</h2>
            <p>{{ detail.subTitle || '暂无副标题' }}</p>
          </div>
          <span class="state-pill" :class="detail.status === 1 ? 'on' : 'off'">{{
            detail.status === 1 ? '上架中' : '已下架'
          }}</span>
        </div>
        <el-descriptions :column="2" border class="detail-desc">
          <el-descriptions-item label="商品 ID"
            ><span class="yc-mono">#{{ detail.id }}</span></el-descriptions-item
          >
          <el-descriptions-item label="所属分类">{{
            categoryName(detail.categoryId) || '未分类'
          }}</el-descriptions-item>
          <el-descriptions-item label="创建时间">{{
            detail.createdAt || '-'
          }}</el-descriptions-item>
          <el-descriptions-item label="SKU 数量">{{
            detail.skus?.length || 0
          }}</el-descriptions-item>
        </el-descriptions>
        <div class="section-title sku-title"><span class="section-index">SKU</span>规格与库存</div>
        <el-table :data="detail?.skus || []" size="small">
          <el-table-column prop="id" label="ID" width="70" />
          <el-table-column prop="name" label="规格名称" />
          <el-table-column label="售价(¥)" width="110">
            <template #default="{ row }"
              ><b>¥{{ row.price }}</b></template
            >
          </el-table-column>
          <el-table-column prop="stock" label="可用库存" width="100" />
          <el-table-column prop="lockedStock" label="锁定库存" width="100" />
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Plus, Delete, Search, RefreshLeft, View, Top, Bottom, Box } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const categoryTree = ref<any[]>([])
const query = reactive({
  pageNo: 1,
  pageSize: 10,
  name: '',
  categoryPath: undefined as number | undefined,
})

const createVisible = ref(false)
const creating = ref(false)
const uploading = ref(false)
const createForm = reactive({
  name: '',
  subTitle: '',
  mainImage: '',
  categoryPath: undefined as number | undefined,
  skus: [{ name: '', price: 0.01, stock: 1 } as { name: string; price: number; stock: number }],
})

function beforeImageUpload(file: File): boolean {
  if (file.size > 5 * 1024 * 1024) {
    ElMessage.error('图片大小不能超过 5MB')
    return false
  }
  return true
}

async function uploadMainImage(option: any) {
  uploading.value = true
  try {
    const form = new FormData()
    form.append('file', option.file)
    form.append('subDir', 'goods')
    const result: any = await api.post('/admin/files/upload', form)
    createForm.mainImage = result.url
    ElMessage.success('图片上传成功')
  } finally {
    uploading.value = false
  }
}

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

function doSearch() {
  query.pageNo = 1
  load()
}
function resetQuery() {
  query.name = ''
  query.categoryPath = undefined
  doSearch()
}

function openCreate() {
  createForm.name = ''
  createForm.subTitle = ''
  createForm.mainImage = ''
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
      mainImage: createForm.mainImage || undefined,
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

<style scoped>
.image-uploader {
  display: flex;
  align-items: center;
  gap: 14px;
}
.image-upload :deep(.el-upload) {
  border: 1px dashed var(--el-border-color);
  border-radius: 10px;
  cursor: pointer;
  overflow: hidden;
  transition: border-color 0.2s;
}
.image-upload :deep(.el-upload:hover) {
  border-color: var(--el-color-primary);
}
.image-preview {
  width: 96px;
  height: 96px;
  display: block;
  object-fit: cover;
}
.image-placeholder {
  width: 96px;
  height: 96px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: var(--yc-muted);
  font-size: 12px;
}
.image-placeholder .el-icon {
  font-size: 22px;
}
.image-tip {
  font-size: 11px;
  color: #9ca3af;
  line-height: 1.6;
}

.filter-bar {
  display: flex;
  align-items: flex-end;
  gap: 18px;
  padding: 18px 20px;
  margin-bottom: 18px;
}
.filter-field {
  min-width: 210px;
}
.filter-field label {
  display: block;
  margin-bottom: 7px;
  font-size: 11px;
  font-weight: 600;
  color: var(--yc-muted);
}
.filter-field :deep(.el-input__wrapper),
.filter-field :deep(.el-cascader) {
  width: 100%;
}
.filter-actions {
  display: flex;
  gap: 8px;
}
.filter-total {
  margin-left: auto;
  font-size: 12px;
  color: #9ca3af;
}
.filter-total strong {
  color: #4f46e5;
  font-size: 15px;
}
.table-card .table-body {
  padding: 4px 20px 20px !important;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
}

.goods-cell {
  display: flex;
  align-items: center;
  gap: 11px;
}
.goods-text {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.goods-text b {
  font-size: 13px;
  font-weight: 620;
}
.goods-text small {
  font-size: 11px;
  color: #9ca3af;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cat-chip {
  display: inline-block;
  padding: 4px 9px;
  border-radius: 6px;
  background: #f5f6fa;
  color: #6b7280;
  font-size: 11px;
}
.state-pill {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 4px 9px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
}
.state-pill.on {
  background: #ecfdf5;
  color: #047857;
}
.state-pill.off {
  background: #f3f4f6;
  color: #6b7280;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 18px;
}
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 46px 0 20px;
  color: #9ca3af;
}
.empty-state .el-icon {
  font-size: 42px;
  color: #c7d2fe;
  margin-bottom: 10px;
}
.empty-state p {
  font-size: 13px;
  margin: 0;
}

.dialog-section {
  margin-bottom: 24px;
}
.section-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  font-weight: 650;
  margin-bottom: 16px;
}
.section-index {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 7px;
  background: #eef2ff;
  color: #4f46e5;
  font-size: 11px;
}
.add-sku {
  margin-left: auto;
}
.sku-head,
.sku-row {
  display: grid;
  grid-template-columns: 1.6fr 1fr 1fr 32px;
  gap: 10px;
  align-items: center;
}
.sku-head {
  font-size: 11px;
  color: #9ca3af;
  padding: 0 2px 8px;
}
.sku-row {
  margin-bottom: 10px;
}

.detail-banner {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 20px;
  margin: -22px -24px 20px;
  background: linear-gradient(120deg, #eef2ff, #faf5ff);
}
.yc-avatar.big {
  width: 54px;
  height: 54px;
  font-size: 24px;
  border-radius: 14px;
}
.detail-banner h2 {
  margin: 0 0 5px;
  font-size: 18px;
}
.detail-banner p {
  margin: 0;
  font-size: 12px;
  color: var(--yc-muted);
}
.detail-banner .state-pill {
  margin-left: auto;
}
.detail-desc {
  margin-bottom: 22px;
}
.sku-title {
  margin-bottom: 12px;
}

@media (max-width: 1100px) {
  .filter-bar {
    flex-wrap: wrap;
  }
  .filter-total {
    margin-left: 0;
  }
}
</style>
