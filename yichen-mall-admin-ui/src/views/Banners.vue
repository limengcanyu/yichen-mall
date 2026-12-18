<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>首页运营位</h1>
        <p>维护买家首页轮播的文案、配图与点击去向，保存后前台刷新即生效</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新增运营位</el-button>
      </div>
    </div>

    <!-- 前台效果预览 -->
    <div class="preview-strip">
      <div
        v-for="(item, index) in items"
        :key="item.id"
        class="preview-card"
        :style="{ background: item.imageUrl ? undefined : previewBg(index) }"
      >
        <img v-if="item.imageUrl" :src="item.imageUrl" :alt="item.title" />
        <div class="preview-text" :class="{ over: !!item.imageUrl }">
          <strong>{{ item.title }}</strong>
          <span v-if="item.subtitle">{{ item.subtitle }}</span>
        </div>
        <span v-if="item.status === 0" class="preview-off">已下架</span>
      </div>
      <div v-if="!items.length" class="preview-empty">还没有运营位，前台会显示默认三条文案</div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head">
        <h3>运营位列表</h3>
        <span class="head-note">按排序值升序，前台同序展示 · 共 {{ items.length }} 条</span>
      </div>
      <div class="table-body">
        <el-table v-loading="loading" :data="items" row-key="id" empty-text="暂无运营位">
          <el-table-column label="预览" width="120">
            <template #default="{ row, $index }">
              <div
                class="thumb"
                :style="{ background: row.imageUrl ? undefined : previewBg($index) }"
              >
                <img v-if="row.imageUrl" :src="row.imageUrl" :alt="row.title" />
                <span v-else class="thumb-text">{{ row.title.slice(0, 2) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="文案" min-width="220">
            <template #default="{ row }">
              <div class="text-cell">
                <strong>{{ row.title }}</strong>
                <small>{{ row.subtitle || '—' }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="点击去向" min-width="160">
            <template #default="{ row }">
              <span class="link-pill" :class="row.linkType.toLowerCase()">{{
                linkLabel(row as BannerRow)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="排序" width="90" align="center">
            <template #default="{ row }"
              ><span class="yc-mono">{{ row.sort }}</span></template
            >
          </el-table-column>
          <el-table-column label="状态" width="100" align="center">
            <template #default="{ row }">
              <el-switch
                :model-value="row.status === 1"
                :loading="togglingId === row.id"
                @change="val => toggleStatus(row as BannerRow, val === true || val === 1)"
              />
            </template>
          </el-table-column>
          <el-table-column label="更新时间" min-width="160">
            <template #default="{ row }"
              ><span class="muted">{{ row.updatedAt || '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row as BannerRow)">编辑</el-button>
              <el-button link type="danger" @click="remove(row as BannerRow)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer
      v-model="drawerVisible"
      :title="editingId ? '编辑运营位' : '新增运营位'"
      size="460px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item label="主标题" prop="title">
          <el-input
            v-model="form.title"
            maxlength="50"
            show-word-limit
            placeholder="如：新品上架"
          />
        </el-form-item>
        <el-form-item label="副标题" prop="subtitle">
          <el-input
            v-model="form.subtitle"
            maxlength="80"
            show-word-limit
            placeholder="选填，一句话补充"
          />
        </el-form-item>
        <el-form-item label="配图">
          <div class="image-uploader">
            <el-upload
              class="image-upload"
              :show-file-list="false"
              :http-request="uploadImage"
              accept="image/png,image/jpeg,image/gif,image/webp"
              :before-upload="beforeUpload"
            >
              <img v-if="form.imageUrl" :src="form.imageUrl" class="image-preview" />
              <div v-else class="image-placeholder">
                <el-icon><Plus /></el-icon>
                <span>点击上传</span>
              </div>
            </el-upload>
            <div class="image-tip">
              <span v-if="uploading">上传中…</span>
              <span v-else-if="form.imageUrl">
                已上传，<el-button link type="primary" @click="form.imageUrl = ''">移除</el-button>
              </span>
              <span v-else>选填，建议 3:1；不上传则前台用渐变色</span>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="点击去向">
          <el-radio-group v-model="form.linkType" @change="onLinkTypeChange">
            <el-radio-button value="NONE">不跳转</el-radio-button>
            <el-radio-button value="PRODUCT">商品</el-radio-button>
            <el-radio-button value="CATEGORY">分类</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="form.linkType === 'PRODUCT'" label="选择商品" prop="linkTarget">
          <el-select
            v-model="form.linkTarget"
            filterable
            placeholder="搜索商品名称或 ID"
            style="width: 100%"
          >
            <el-option
              v-for="spu in productOptions"
              :key="spu.id"
              :label="`#${spu.id} ${spu.name}`"
              :value="spu.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.linkType === 'CATEGORY'" label="选择分类" prop="linkTarget">
          <el-select
            v-model="form.linkTarget"
            filterable
            placeholder="选择分类"
            style="width: 100%"
          >
            <el-option
              v-for="cat in categoryOptions"
              :key="cat.id"
              :label="cat.label"
              :value="cat.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="999" />
          <span class="form-hint">数字小的排前面</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0" />
          <span class="form-hint">{{
            form.status === 1 ? '上架，前台可见' : '下架，前台不展示'
          }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="drawerVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { api } from '../api'
import { previewBg as gradientAt } from '../utils/bannerPreview'

interface BannerRow {
  id: number
  title: string
  subtitle?: string
  imageUrl?: string
  linkType: 'NONE' | 'PRODUCT' | 'CATEGORY'
  linkTarget?: number
  sort: number
  status: number
  updatedAt?: string
}

const items = ref<BannerRow[]>([])
const loading = ref(false)
const togglingId = ref<number | null>(null)

const drawerVisible = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const uploading = ref(false)
const formRef = ref<FormInstance>()

const form = reactive({
  title: '',
  subtitle: '',
  imageUrl: '',
  linkType: 'NONE' as BannerRow['linkType'],
  linkTarget: undefined as number | undefined,
  sort: 0,
  status: 1,
})

const productOptions = ref<{ id: number; name: string }[]>([])
const categoryTree = ref<any[]>([])

const categoryOptions = computed(() => {
  const out: { id: number; label: string }[] = []
  const walk = (nodes: any[], depth: number) => {
    for (const node of nodes) {
      out.push({ id: node.id, label: `${'　'.repeat(depth)}${node.name}` })
      if (node.children?.length) walk(node.children, depth + 1)
    }
  }
  walk(categoryTree.value, 0)
  return out
})

const rules: FormRules = {
  title: [{ required: true, message: '请填写主标题', trigger: 'blur' }],
  linkTarget: [
    {
      validator: (_rule, value, callback) => {
        if (form.linkType === 'NONE') return callback()
        if (!value) return callback(new Error('请选择跳转目标'))
        callback()
      },
      trigger: 'change',
    },
  ],
}

function previewBg(index: number): string {
  return gradientAt(index)
}

function linkLabel(row: BannerRow): string {
  if (row.linkType === 'PRODUCT') return `商品 #${row.linkTarget}`
  if (row.linkType === 'CATEGORY') {
    const cat = categoryOptions.value.find(c => c.id === row.linkTarget)
    return `分类 · ${cat ? cat.label.trim() : `#${row.linkTarget}`}`
  }
  return '不跳转'
}

async function load() {
  loading.value = true
  try {
    items.value = (await api.get('/admin/banners')) || []
  } finally {
    loading.value = false
  }
}

async function loadOptions() {
  const [spus, tree]: any = await Promise.all([
    api.get('/admin/spus', { params: { pageNo: 1, pageSize: 100 } }),
    api.get('/admin/categories/tree'),
  ])
  productOptions.value = (spus?.records || []).map((s: any) => ({ id: s.id, name: s.name }))
  categoryTree.value = tree || []
}

function resetForm() {
  form.title = ''
  form.subtitle = ''
  form.imageUrl = ''
  form.linkType = 'NONE'
  form.linkTarget = undefined
  form.sort = items.value.length + 1
  form.status = 1
}

function openCreate() {
  editingId.value = null
  resetForm()
  drawerVisible.value = true
}

function openEdit(row: BannerRow) {
  editingId.value = row.id
  form.title = row.title
  form.subtitle = row.subtitle || ''
  form.imageUrl = row.imageUrl || ''
  form.linkType = row.linkType
  form.linkTarget = row.linkTarget
  form.sort = row.sort
  form.status = row.status
  drawerVisible.value = true
}

function onLinkTypeChange() {
  if (form.linkType === 'NONE') form.linkTarget = undefined
}

function beforeUpload(file: File): boolean {
  if (!file.type.startsWith('image/')) {
    ElMessage.warning('只能上传图片')
    return false
  }
  if (file.size > 5 * 1024 * 1024) {
    ElMessage.warning('图片不能超过 5MB')
    return false
  }
  return true
}

async function uploadImage(option: any) {
  uploading.value = true
  try {
    const body = new FormData()
    body.append('file', option.file)
    body.append('subDir', 'banner')
    const result: any = await api.post('/admin/files/upload', body)
    form.imageUrl = result.url
    ElMessage.success('图片上传成功')
  } finally {
    uploading.value = false
  }
}

function payload() {
  return {
    title: form.title,
    subtitle: form.subtitle || undefined,
    imageUrl: form.imageUrl || undefined,
    linkType: form.linkType,
    linkTarget: form.linkType === 'NONE' ? undefined : form.linkTarget,
    sort: form.sort,
    status: form.status,
  }
}

async function save() {
  await formRef.value?.validate()
  saving.value = true
  try {
    if (editingId.value) {
      await api.put(`/admin/banners/${editingId.value}`, payload())
    } else {
      await api.post('/admin/banners', payload())
    }
    ElMessage.success('已保存')
    drawerVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: BannerRow, on: boolean) {
  togglingId.value = row.id
  try {
    await api.put(`/admin/banners/${row.id}`, {
      title: row.title,
      subtitle: row.subtitle || undefined,
      imageUrl: row.imageUrl || undefined,
      linkType: row.linkType,
      linkTarget: row.linkTarget,
      sort: row.sort,
      status: on ? 1 : 0,
    })
    row.status = on ? 1 : 0
    ElMessage.success(on ? '已上架' : '已下架')
  } finally {
    togglingId.value = null
  }
}

async function remove(row: BannerRow) {
  await ElMessageBox.confirm(`删除后前台立即不再展示「${row.title}」，确定删除？`, '删除运营位', {
    type: 'warning',
    confirmButtonText: '删除',
  })
  await api.delete(`/admin/banners/${row.id}`)
  ElMessage.success('已删除')
  await load()
}

onMounted(() => {
  load()
  loadOptions()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
}
.preview-strip {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: 14px;
  margin-bottom: 18px;
}
.preview-card {
  position: relative;
  height: 100px;
  border-radius: 12px;
  overflow: hidden;
  display: flex;
  align-items: center;
  padding: 0 18px;
  box-shadow: var(--yc-shadow);
}
.preview-card img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.preview-text {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 4px;
  color: #fff;
}
.preview-text.over {
  text-shadow: 0 1px 6px rgba(0, 0, 0, 0.45);
}
.preview-text strong {
  font-size: 16px;
  font-weight: 700;
}
.preview-text span {
  font-size: 12px;
  opacity: 0.85;
}
.preview-off {
  position: absolute;
  top: 8px;
  right: 10px;
  padding: 2px 8px;
  border-radius: 8px;
  background: rgba(17, 24, 39, 0.6);
  color: #fff;
  font-size: 11px;
}
.preview-empty {
  grid-column: 1 / -1;
  padding: 18px;
  border: 1px dashed var(--yc-border);
  border-radius: 12px;
  color: var(--yc-muted);
  font-size: 13px;
  text-align: center;
}
.thumb {
  width: 76px;
  height: 40px;
  border-radius: 8px;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
}
.thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.thumb-text {
  color: #fff;
  font-size: 12px;
  font-weight: 650;
}
.text-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.text-cell strong {
  font-size: 13px;
  font-weight: 600;
}
.text-cell small {
  color: var(--yc-muted);
  font-size: 12px;
}
.link-pill {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  background: #f3f4f6;
  color: #4b5563;
}
.link-pill.product {
  background: #eef2ff;
  color: #4338ca;
}
.link-pill.category {
  background: #ecfdf5;
  color: #047857;
}
.muted {
  color: var(--yc-muted);
  font-size: 12px;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
}
.table-body {
  padding: 6px 12px 12px;
}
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
  width: 132px;
  height: 48px;
  display: block;
  object-fit: cover;
}
.image-placeholder {
  width: 132px;
  height: 48px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  color: var(--yc-muted);
  font-size: 11px;
}
.image-tip {
  font-size: 12px;
  color: var(--yc-muted);
}
.form-hint {
  margin-left: 10px;
  font-size: 12px;
  color: var(--yc-muted);
}
</style>
