<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>商品管理</h1>
        <p>管理商品信息与 SKU 规格，控制上架状态</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Download" :loading="exporting" @click="doExport">导出 CSV</el-button>
        <el-button :icon="Upload" @click="importVisible = true">批量导入</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新增商品</el-button>
      </div>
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
        <label>商品编码</label>
        <el-input
          v-model="query.spuNo"
          placeholder="如 SP000100"
          clearable
          class="code-input"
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
          <el-table-column label="编码" width="150">
            <template #default="{ row }">
              <span
                v-if="row.spuNo"
                class="yc-mono code-copy"
                title="点击复制商品编码"
                @click="copyCode(row.spuNo)"
                >{{ row.spuNo }}</span
              >
              <span v-else class="yc-muted">—</span>
            </template>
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
          <el-table-column prop="soldCount" label="销量" width="90">
            <template #default="{ row }">{{ row.soldCount || 0 }}</template>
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
              <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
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

    <!-- 新增 / 编辑商品 -->
    <el-dialog
      v-model="formVisible"
      :title="editingId ? `编辑商品 #${editingId}` : '新增商品'"
      width="840px"
    >
      <div class="dialog-section">
        <div class="section-title"><span class="section-index">1</span>基础信息</div>
        <el-form :model="form" label-width="86px">
          <el-form-item label="商品名称">
            <el-input
              v-model="form.name"
              placeholder="请输入商品名称"
              maxlength="40"
              show-word-limit
            />
          </el-form-item>
          <el-form-item label="所属分类">
            <el-cascader
              v-model="form.categoryPath"
              :options="categoryTree"
              :props="{ value: 'id', label: 'name', emitPath: false, checkStrictly: true }"
              placeholder="选择分类（建议选择叶子分类）"
              style="width: 100%"
            />
          </el-form-item>
          <el-form-item label="副标题">
            <el-input v-model="form.subTitle" placeholder="选填，一句话卖点" />
          </el-form-item>
          <el-form-item label="商品主图">
            <div class="image-uploader">
              <el-upload
                class="image-upload"
                :show-file-list="false"
                :http-request="uploadMainImage"
                accept="image/png,image/jpeg,image/gif,image/webp"
                :before-upload="beforeImageUpload"
              >
                <img v-if="form.mainImage" :src="form.mainImage" class="image-preview" />
                <div v-else class="image-placeholder">
                  <el-icon><Plus /></el-icon>
                  <span>点击上传</span>
                </div>
              </el-upload>
              <div class="image-tip">
                <span v-if="uploading">上传中…</span>
                <span v-else-if="form.mainImage">
                  已上传，<el-button link type="primary" @click="form.mainImage = ''"
                    >移除</el-button
                  >
                </span>
                <span v-else>选填，PNG/JPG/GIF/WebP，≤5MB</span>
              </div>
            </div>
          </el-form-item>
          <el-form-item label="商品相册">
            <div class="album-block">
              <div class="image-grid">
                <div v-for="(url, index) in form.images" :key="url + index" class="image-cell">
                  <img
                    v-if="!brokenThumbs[url]"
                    :src="url"
                    class="image-cell-img"
                    @error="brokenThumbs[url] = true"
                  />
                  <div v-else class="image-cell-img image-cell-broken">取不到图</div>
                  <span v-if="index === 0" class="image-cell-badge">封面</span>
                  <div class="image-cell-ops">
                    <el-button link :disabled="index === 0" @click="onMove('images', index, -1)"
                      >←</el-button
                    >
                    <el-button
                      link
                      :disabled="index === form.images.length - 1"
                      @click="onMove('images', index, 1)"
                      >→</el-button
                    >
                    <el-button link type="danger" @click="onRemove('images', index)">×</el-button>
                  </div>
                </div>
                <el-upload
                  v-if="canAdd('album', form.images)"
                  class="image-upload image-cell-add"
                  :show-file-list="false"
                  :http-request="uploadAlbumImage"
                  accept="image/png,image/jpeg,image/gif,image/webp"
                  :before-upload="beforeImageUpload"
                >
                  <div class="image-cell-add-inner">
                    <el-icon><Plus /></el-icon>
                    <span>{{ uploadingAlbum ? '上传中…' : '添加' }}</span>
                  </div>
                </el-upload>
              </div>
              <div class="image-tip">{{ uploadTip('album', form.images) }}，← → 调整顺序</div>
            </div>
          </el-form-item>
          <el-form-item label="图文详情">
            <div class="album-block">
              <div class="image-grid">
                <div
                  v-for="(url, index) in form.detailImages"
                  :key="url + index"
                  class="image-cell image-cell-detail"
                >
                  <img
                    v-if="!brokenThumbs[url]"
                    :src="url"
                    class="image-cell-img"
                    @error="brokenThumbs[url] = true"
                  />
                  <div v-else class="image-cell-img image-cell-broken">取不到图</div>
                  <div class="image-cell-ops">
                    <el-button
                      link
                      :disabled="index === 0"
                      @click="onMove('detailImages', index, -1)"
                      >←</el-button
                    >
                    <el-button
                      link
                      :disabled="index === form.detailImages.length - 1"
                      @click="onMove('detailImages', index, 1)"
                      >→</el-button
                    >
                    <el-button link type="danger" @click="onRemove('detailImages', index)"
                      >×</el-button
                    >
                  </div>
                </div>
                <el-upload
                  v-if="canAdd('detail', form.detailImages)"
                  class="image-upload image-cell-add"
                  :show-file-list="false"
                  :http-request="uploadDetailImage"
                  accept="image/png,image/jpeg,image/gif,image/webp"
                  :before-upload="beforeImageUpload"
                >
                  <div class="image-cell-add-inner">
                    <el-icon><Plus /></el-icon>
                    <span>{{ uploadingDetail ? '上传中…' : '添加' }}</span>
                  </div>
                </el-upload>
              </div>
              <div class="image-tip">{{ uploadTip('detail', form.detailImages) }}，长图建议同宽</div>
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
            @click="
              form.skus.push({ name: '', price: 0.01, costPrice: null, stock: 1, supplierId: null })
            "
            >添加规格</el-button
          >
        </div>
        <div class="sku-head">
          <span>规格名称</span><span>售价（¥）</span><span>成本价（¥）</span>
          <span>库存 / 状态</span><span>主供应商</span><span />
        </div>
        <div v-for="(sku, i) in form.skus" :key="sku.id ?? `new-${i}`" class="sku-row">
          <el-input v-model="sku.name" placeholder="如：曜石黑 256G" />
          <el-input-number
            v-model="sku.price"
            :min="0.01"
            :precision="2"
            controls-position="right"
          />
          <el-input-number
            v-model="sku.costPrice"
            :min="0"
            :max="MAX_COST_PRICE"
            :precision="2"
            controls-position="right"
            placeholder="未维护"
          />
          <div class="sku-stock">
            <el-input-number
              v-if="!sku.id"
              v-model="sku.stock"
              :min="0"
              :step="1"
              controls-position="right"
            />
            <template v-else>
              <span class="sku-stock-text">可用 {{ sku.stock }}</span>
              <el-button link type="primary" size="small" @click="openStock(sku)">调库存</el-button>
              <el-button link size="small" @click="openStockLogs(sku.id)">流水</el-button>
            </template>
          </div>
          <el-select
            v-model="sku.supplierId"
            placeholder="未指定"
            clearable
            filterable
            size="default"
          >
            <el-option
              v-for="opt in supplierOptions"
              :key="opt.id"
              :label="supplierSelectLabel(opt)"
              :value="opt.id"
            >
              <span class="yc-mono muted">{{ opt.code }}</span>
              <span class="option-name">{{ opt.name }}</span>
            </el-option>
          </el-select>
          <div class="sku-ops">
            <el-switch
              v-if="sku.id"
              v-model="sku.status"
              :active-value="1"
              :inactive-value="0"
              inline-prompt
              active-text="启用"
              inactive-text="停用"
              style="--el-switch-on-color: var(--el-color-success)"
            />
            <el-button
              link
              type="danger"
              :icon="Delete"
              :disabled="form.skus.length <= 1"
              @click="form.skus.splice(i, 1)"
            />
          </div>
        </div>
        <p v-if="editingId" class="sku-tip">
          已有 SKU 的库存请用「调库存」修改，避免覆盖期间的下单/取消变动；有订单记录的 SKU
          不能删除，可改为停用。
        </p>
      </div>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="doSave">{{
          editingId ? '保存修改' : '创建商品'
        }}</el-button>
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
          <el-descriptions-item label="商品编码">
            <span class="yc-mono code-copy" @click="copyCode(detail.spuNo)">{{
              detail.spuNo || '—'
            }}</span>
          </el-descriptions-item>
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
          <el-table-column label="规格编码" width="150">
            <template #default="{ row }"
              ><span class="yc-mono code-copy" @click="copyCode(row.skuNo)">{{
                row.skuNo || '—'
              }}</span></template
            >
          </el-table-column>
          <el-table-column prop="name" label="规格名称" />
          <el-table-column label="售价(¥)" width="110">
            <template #default="{ row }"
              ><b>¥{{ row.price }}</b></template
            >
          </el-table-column>
          <el-table-column label="成本价(¥)" width="110">
            <template #default="{ row }">
              <span :class="{ muted: row.costPrice == null }">{{ formatMoney(row.costPrice) }}</span>
              <span v-if="row.costPrice == null" class="cost-tip">未维护</span>
            </template>
          </el-table-column>
          <el-table-column prop="stock" label="可用库存" width="100" />
          <el-table-column prop="lockedStock" label="锁定库存" width="100" />
          <el-table-column label="主供应商" min-width="130">
            <template #default="{ row }">
              <span :class="{ muted: !row.supplierName }">{{
                supplierLabel(row.supplierName)
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openStock(row)">调库存</el-button>
              <el-button link @click="openStockLogs(row.id)">流水</el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </el-dialog>

    <!-- 调库存 -->
    <el-dialog v-model="stockVisible" title="调整可用库存" width="420px">
      <div v-if="stockTarget" class="stock-dialog">
        <p class="stock-sku">
          <b>{{ stockTarget.name }}</b>
          <span class="yc-mono">#{{ stockTarget.id }}</span>
        </p>
        <el-radio-group v-model="stockForm.mode">
          <el-radio-button value="DELTA">增减</el-radio-button>
          <el-radio-button value="SET">设为</el-radio-button>
        </el-radio-group>
        <el-input-number
          v-model="stockForm.value"
          :step="1"
          :precision="0"
          controls-position="right"
          style="width: 100%; margin-top: 12px"
        />
        <p class="stock-hint">
          {{
            stockForm.mode === 'DELTA'
              ? '补货填正数，纠错填负数；结果不能小于 0'
              : '盘点式覆盖为新的可用库存，锁定中的库存不受影响'
          }}
        </p>
      </div>
      <template #footer>
        <el-button @click="stockVisible = false">取消</el-button>
        <el-button type="primary" :loading="stockSaving" @click="doAdjustStock">确定</el-button>
      </template>
    </el-dialog>

    <ProductImportDrawer v-model="importVisible" @imported="load" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  Plus,
  Delete,
  Edit,
  Search,
  RefreshLeft,
  View,
  Top,
  Bottom,
  Box,
  Download,
  Upload,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import axios from 'axios'
import { addImage, canAdd, moveImage, removeImage, uploadTip } from '../utils/spuImages'
import { adminSuppliers, api, TOKEN_KEY, type SupplierRow } from '../api'
import ProductImportDrawer from '../components/ProductImportDrawer.vue'
import { fallbackExportName, fileNameFromDisposition, saveBlob } from '../utils/csvExport'
import { supplierLabel, supplierSelectLabel } from '../utils/supplier'
import { MAX_COST_PRICE, formatMoney } from '../utils/purchaseAmount'

const router = useRouter()
const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const categoryTree = ref<any[]>([])
const query = reactive({
  pageNo: 1,
  pageSize: 10,
  name: '',
  spuNo: '',
  categoryPath: undefined as number | undefined,
})

interface SkuForm {
  id?: number
  name: string
  price: number
  /** 成本价（M61）：null = 未维护；提交时与主供应商同一套三态，null 转 0 表示清空 */
  costPrice: number | null
  stock: number
  status?: number
  /** 主供应商（M57）：null = 未指定；提交时统一转 0 表示「清空」 */
  supplierId?: number | null
}

const formVisible = ref(false)
const saving = ref(false)
const uploading = ref(false)
const editingId = ref<number | null>(null)
const emptySkus = (): SkuForm[] => [
  { name: '', price: 0.01, costPrice: null, stock: 1, supplierId: null },
]
/** 主供应商下拉选项（启用 + 停用都给，停用带「（已停用）」，历史关系要能保留） */
const supplierOptions = ref<SupplierRow[]>([])
const form = reactive({
  name: '',
  subTitle: '',
  mainImage: '',
  /** 商品相册（M49）：顺序即 H5 轮播顺序，第一张当封面 */
  images: [] as string[],
  /** 图文详情（M49）：顺序即 H5 竖向铺图顺序 */
  detailImages: [] as string[],
  categoryPath: undefined as number | undefined,
  skus: emptySkus(),
})

const uploadingAlbum = ref(false)
const uploadingDetail = ref(false)
/** 按 URL 记忆取不到的图（演示商品的 /goods/*.svg 在管理端站点不存在），命中切文字占位 */
const brokenThumbs = ref<Record<string, boolean>>({})

function onRemove(field: 'images' | 'detailImages', index: number) {
  form[field] = removeImage(form[field], index)
}

function onMove(field: 'images' | 'detailImages', index: number, delta: -1 | 1) {
  form[field] = moveImage(form[field], index, delta)
}

async function uploadInto(field: 'images' | 'detailImages', option: any) {
  const kind = field === 'images' ? 'album' : 'detail'
  const body = new FormData()
  body.append('file', option.file)
  body.append('subDir', 'goods')
  const result: any = await api.post('/admin/files/upload', body)
  const added = addImage(kind, form[field], result.url)
  if (added.error) {
    ElMessage.warning(added.error)
    return
  }
  form[field] = added.list
}

async function uploadAlbumImage(option: any) {
  uploadingAlbum.value = true
  try {
    await uploadInto('images', option)
  } finally {
    uploadingAlbum.value = false
  }
}

async function uploadDetailImage(option: any) {
  uploadingDetail.value = true
  try {
    await uploadInto('detailImages', option)
  } finally {
    uploadingDetail.value = false
  }
}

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
    const body = new FormData()
    body.append('file', option.file)
    body.append('subDir', 'goods')
    const result: any = await api.post('/admin/files/upload', body)
    // 注意：这里的 body 不能叫 form，否则会遮蔽上面的 reactive(form)，主图永远写不进去
    form.mainImage = result.url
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
        spuNo: query.spuNo.trim() || undefined,
        categoryId: query.categoryPath || undefined,
      },
    })
    records.value = data.records
    total.value = Number(data.total)
  } finally {
    loading.value = false
  }
}

const importVisible = ref(false)
const exporting = ref(false)

/** 导出当前筛选结果的 CSV（商品编码/名称/分类与列表同一套参数口径）。 */
async function doExport() {
  exporting.value = true
  try {
    // 下载走裸 axios：api 实例按 R<T> 解包，二进制响应会被当成业务错误
    const resp = await axios.get('/api/admin/spus/export', {
      params: {
        spuNo: query.spuNo.trim() || undefined,
        keyword: query.name.trim() || undefined,
        categoryId: query.categoryPath || undefined,
      },
      headers: { Authorization: `Bearer ${localStorage.getItem(TOKEN_KEY) || ''}` },
      responseType: 'blob',
    })
    const name = fileNameFromDisposition(resp.headers['content-disposition']) || fallbackExportName()
    saveBlob(resp.data, name)
    ElMessage.success(`已导出 ${name}`)
  } catch {
    ElMessage.error('导出失败，请稍后再试')
  } finally {
    exporting.value = false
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
  query.spuNo = ''
  query.categoryPath = undefined
  doSearch()
}

/** 复制商品/规格编码：编码是导入对表与供应商对账的锚点，点一下就能贴到 Excel 里 */
async function copyCode(code?: string) {
  if (!code) return
  try {
    await navigator.clipboard.writeText(code)
    ElMessage.success('已复制 ' + code)
  } catch {
    ElMessage.warning('复制失败，请手动选择：' + code)
  }
}

function openCreate() {
  editingId.value = null
  form.name = ''
  form.subTitle = ''
  form.mainImage = ''
  form.images = []
  form.detailImages = []
  form.categoryPath = undefined
  form.skus = emptySkus()
  formVisible.value = true
}

async function openEdit(row: any) {
  const data: any = await api.get(`/admin/spus/${row.id}`)
  editingId.value = row.id
  form.name = data.name || ''
  form.subTitle = data.subTitle || ''
  form.mainImage = data.mainImage || ''
  form.images = [...(data.images || [])]
  form.detailImages = [...(data.detailImages || [])]
  form.categoryPath = data.categoryId
  form.skus = (data.skus || []).map((sku: any) => ({
    id: sku.id,
    name: sku.name,
    price: Number(sku.price),
    costPrice: sku.costPrice == null ? null : Number(sku.costPrice),
    stock: sku.stock ?? 0,
    status: sku.status ?? 1,
    supplierId: sku.supplierId ?? null,
  }))
  if (!form.skus.length) form.skus = emptySkus()
  formVisible.value = true
}

async function doSave() {
  if (!form.name.trim() || !form.categoryPath) {
    ElMessage.warning('请填写商品名称并选择分类')
    return
  }
  const skus = form.skus.filter(s => s.name.trim())
  if (!skus.length) {
    ElMessage.warning('至少需要一个 SKU')
    return
  }
  saving.value = true
  try {
    const payload = {
      name: form.name,
      subTitle: form.subTitle || undefined,
      mainImage: form.mainImage || undefined,
      // 相册与图文详情（M49）：管理端表单是完整状态，**总是传数组**——删到空也要能保存
      images: form.images,
      detailImages: form.detailImages,
      categoryId: form.categoryPath,
      skus: skus.map(s => ({
        id: s.id,
        name: s.name,
        price: s.price,
        // M61 三态：null 转 0 才是「清空」，不传=不动
        costPrice: s.costPrice ?? 0,
        stock: s.stock,
        status: s.status,
        // M57 三态：新建不传=未指定；编辑时 null 转 0 才是「清空」
        supplierId: s.supplierId ?? 0,
      })),
    }
    if (editingId.value) {
      await api.put(`/admin/spus/${editingId.value}`, payload)
      ElMessage.success('商品已更新')
    } else {
      await api.post('/admin/spus', payload)
      ElMessage.success('商品已创建')
    }
    formVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

const stockVisible = ref(false)
const stockSaving = ref(false)
const stockTarget = ref<any>(null)
const stockForm = reactive({ mode: 'DELTA', value: 10 })

function openStockLogs(skuId: number) {
  router.push({ path: '/stock-logs', query: { skuId: String(skuId) } })
}

function openStock(sku: any) {
  stockTarget.value = sku
  stockForm.mode = 'DELTA'
  stockForm.value = 10
  stockVisible.value = true
}

async function doAdjustStock() {
  if (!stockTarget.value) return
  stockSaving.value = true
  try {
    const result: any = await api.put(`/admin/skus/${stockTarget.value.id}/stock`, {
      mode: stockForm.mode,
      value: stockForm.value,
    })
    stockTarget.value.stock = result.stock
    stockTarget.value.lockedStock = result.lockedStock
    const row = form.skus.find(s => s.id === stockTarget.value.id)
    if (row) row.stock = result.stock
    ElMessage.success('库存已更新')
    stockVisible.value = false
  } finally {
    stockSaving.value = false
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

async function loadSupplierOptions() {
  try {
    const data = await adminSuppliers({ pageSize: 100 })
    supplierOptions.value = data.records || []
  } catch {
    // 供应商拉不到不该挡住商品管理，下拉留空即可
    supplierOptions.value = []
  }
}

onMounted(() => {
  loadCategories()
  loadSupplierOptions()
  load()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.code-copy {
  cursor: pointer;
  border-bottom: 1px dashed transparent;
}
.code-copy:hover {
  color: var(--yc-primary, #409eff);
  border-bottom-color: currentColor;
}
.code-input {
  width: 180px;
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

.album-block {
  width: 100%;
}
.image-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.image-cell {
  position: relative;
  width: 96px;
  border: 1px solid var(--el-border-color);
  border-radius: 10px;
  overflow: hidden;
  background: #fafafa;
}
.image-cell-detail {
  width: 72px;
}
.image-cell-img {
  width: 100%;
  height: 96px;
  display: block;
  object-fit: cover;
}
.image-cell-detail .image-cell-img {
  height: 108px;
}
.image-cell-broken {
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  color: var(--yc-muted);
  background: repeating-linear-gradient(45deg, #f5f5f5, #f5f5f5 6px, #ececec 6px, #ececec 12px);
}
.image-cell-badge {
  position: absolute;
  top: 4px;
  left: 4px;
  padding: 1px 6px;
  border-radius: 6px;
  font-size: 10px;
  color: #fff;
  background: rgba(64, 158, 255, 0.9);
}
.image-cell-ops {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 2px;
  border-top: 1px solid var(--el-border-color-lighter);
  background: #fff;
}
.image-cell-ops .el-button {
  margin: 0;
  padding: 2px 6px;
  font-size: 12px;
}
.image-cell-add :deep(.el-upload) {
  width: 96px;
  height: 120px;
}
.image-cell-add-inner {
  width: 96px;
  height: 120px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: var(--yc-muted);
  font-size: 12px;
}
.image-cell-add-inner .el-icon {
  font-size: 20px;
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
.option-name {
  margin-left: 6px;
}
.sku-stock {
  display: flex;
  align-items: center;
  gap: 6px;
}
.sku-stock-text {
  font-size: 13px;
  color: var(--el-text-color-regular);
  white-space: nowrap;
}
.sku-ops {
  display: flex;
  align-items: center;
  gap: 8px;
  justify-content: flex-end;
}
.sku-tip {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.6;
}
.stock-sku {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 0 12px;
}
.stock-hint {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.6;
}
.sku-head,
.sku-row {
  display: grid;
  grid-template-columns: 1.2fr 0.72fr 0.72fr 1fr 1fr 32px;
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
.cost-tip {
  margin-left: 6px;
  font-size: 11px;
  color: var(--el-color-warning);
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
