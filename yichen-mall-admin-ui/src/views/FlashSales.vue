<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>限时折扣</h1>
        <p>单品促销价：活动时间窗内该规格按促销价成交（不高于原价），商品额按成交价计入满减与包邮门槛</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建活动</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head flash-head">
        <div class="filter-line">
          <el-radio-group v-model="query.state" @change="load">
            <el-radio-button value="">全部</el-radio-button>
            <el-radio-button value="running">进行中</el-radio-button>
            <el-radio-button value="upcoming">未开始</el-radio-button>
            <el-radio-button value="ended">已结束</el-radio-button>
            <el-radio-button value="disabled">已停用</el-radio-button>
          </el-radio-group>
        </div>
        <span class="head-note">共 {{ records.length }} 条活动</span>
      </div>

      <div class="table-body">
        <el-table v-loading="loading" :data="records" row-key="id" empty-text="还没有限时折扣活动">
          <el-table-column label="活动" min-width="280">
            <template #default="{ row }">
              <div class="flash-cell">
                <strong>{{ row.name }}</strong>
                <small class="yc-mono">{{ summaryOf(row as FlashSaleRow) }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="商品明细" min-width="260">
            <template #default="{ row }">
              <div class="item-tags">
                <span v-for="item in (row.items || []).slice(0, 3)" :key="item.skuId" class="item-tag">
                  {{ item.spuName || item.skuName }}
                  <b>¥{{ trimNumber(item.promoPrice) }}</b>
                </span>
                <span v-if="(row.items || []).length > 3" class="item-more">
                  +{{ row.items.length - 3 }} 个
                </span>
                <span v-if="!(row.items || []).length" class="item-empty">未配置商品</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="时间窗" min-width="230">
            <template #default="{ row }">
              <div class="period-cell">
                <span class="yc-mono">{{ periodText(row.startTime, row.endTime) }}</span>
                <el-tag size="small" :type="promotionTagType(promotionState(row))" effect="light">
                  {{ row.stateText || promotionStateText(promotionState(row)) }}
                </el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100" align="center">
            <template #default="{ row }">
              <el-switch
                :model-value="row.enabled === 1"
                :loading="togglingId === row.id"
                @change="val => toggleStatus(row as FlashSaleRow, val === true || val === 1)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row as FlashSaleRow)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer
      v-model="drawerVisible"
      :title="editingId ? '编辑限时折扣' : '新建限时折扣'"
      size="680px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item label="活动名称" prop="name">
          <el-input v-model="form.name" maxlength="32" show-word-limit placeholder="如：周末数码闪促" />
        </el-form-item>

        <el-form-item label="开始时间（含）">
          <el-date-picker
            v-model="form.startTime"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择开始时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="结束时间（不含）">
          <el-date-picker
            v-model="form.endTime"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择结束时间"
            style="width: 100%"
          />
        </el-form-item>

        <el-form-item label="立即启用">
          <el-switch v-model="form.enabled" />
          <div class="form-hint">停用时不参与取价；开启时若与进行中的活动规格时间重叠会被拒绝</div>
        </el-form-item>

        <el-form-item label="添加商品规格（可跨多个商品，最多 50 个）">
          <div class="picker-box">
            <el-select
              v-model="pickingSpuId"
              filterable
              remote
              clearable
              reserve-keyword
              :remote-method="searchSpus"
              :loading="spuLoading"
              placeholder="搜索商品名称，选中后勾选规格"
              class="spu-select"
              @change="onSpuChange"
            >
              <el-option
                v-for="spu in spuOptions"
                :key="spu.id"
                :label="spu.name"
                :value="spu.id"
              >
                <span>{{ spu.name }}</span>
                <span class="option-price">¥{{ trimNumber(spu.price) }} 起</span>
              </el-option>
            </el-select>
            <div v-if="currentSpu" class="sku-picker">
              <div class="sku-picker-head">
                <strong>{{ currentSpu.name }}</strong>
                <small>{{ currentSpu.skus.length }} 个在售规格</small>
              </div>
              <div
                v-for="sku in currentSpu.skus"
                :key="sku.id"
                class="sku-row"
                :class="{ picked: isPicked(sku.id) }"
              >
                <el-checkbox
                  :model-value="isPicked(sku.id)"
                  @change="val => toggleSku(sku, val)"
                />
                <span class="sku-name">{{ sku.name }}</span>
                <span class="sku-price yc-mono">¥{{ trimNumber(sku.price) }}</span>
              </div>
              <div v-if="!currentSpu.skus.length" class="sku-empty">该商品没有在售规格</div>
            </div>
            <div v-else class="picker-hint">搜索并选中商品后，可勾选要参加折扣的规格</div>
          </div>
        </el-form-item>

        <el-form-item label="已选规格与促销价">
          <div class="picked-box">
            <div v-if="!form.items.length" class="picker-hint">还没有选择规格</div>
            <div v-for="(item, index) in form.items" :key="item.skuId" class="picked-item">
              <div class="picked-row">
                <div class="picked-main">
                  <span class="picked-name">{{ item.spuName }} · {{ item.skuName }}</span>
                  <span class="picked-origin">原价 ¥{{ trimNumber(item.originPrice) }}</span>
                </div>
                <el-input-number
                  v-model="item.promoPrice"
                  :min="0.01"
                  :precision="2"
                  :step="10"
                  controls-position="right"
                  class="promo-input"
                />
                <span class="picked-saving">{{ savingTextOf(item.promoPrice, item.originPrice) }}</span>
                <el-button link type="danger" @click="removeItem(index)">删除</el-button>
              </div>
              <span v-if="rowError(item)" class="picked-error">{{ rowError(item) }}</span>
            </div>
            <div v-if="itemsError" class="tier-error">{{ itemsError }}</div>
          </div>
        </el-form-item>

        <div class="preview-box">
          <span class="preview-label">买家看到的样子</span>
          <div class="preview-card">
            <strong>{{ form.name || '未命名活动' }}</strong>
            <small>{{ previewTextOf(form.items) }}</small>
            <small class="preview-countdown">{{ countdownText }}</small>
          </div>
          <span class="preview-hint">成交价取「促销价与原价中更低者」；商品额按成交价计入满减与包邮门槛，售后额度随之扣减</span>
        </div>
      </el-form>

      <template #footer>
        <div class="drawer-foot">
          <el-button @click="drawerVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="save">保存</el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { api } from '../api'
import { promotionState, promotionStateText, promotionTagType } from '../utils/promotion'
import {
  MAX_ITEMS,
  itemsErrorOf,
  promoErrorOf,
  previewTextOf,
  savingTextOf,
  suggestedPromoPrice,
  summaryOf,
  toPayload,
  trimNumber,
  type DraftItem,
  type FlashItemLike,
  type FlashSaleRowLike,
} from '../utils/flashSale'

interface FlashSaleRow extends FlashSaleRowLike {
  id: number
  name: string
  enabled: number
  items: FlashItemLike[]
}

interface SpuOption {
  id: number
  name: string
  price: number
}

interface SkuOption {
  id: number
  name: string
  price: number
}

interface CurrentSpu {
  id: number
  name: string
  skus: SkuOption[]
}

const records = ref<FlashSaleRow[]>([])
const loading = ref(false)
const togglingId = ref<number | null>(null)

const query = reactive({ state: '' })

const drawerVisible = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const formRef = ref<FormInstance>()

const spuOptions = ref<SpuOption[]>([])
const spuLoading = ref(false)
const pickingSpuId = ref<number | null>(null)
const currentSpu = ref<CurrentSpu | null>(null)

const form = reactive({
  name: '',
  startTime: '',
  endTime: '',
  enabled: true,
  items: [] as DraftItem[],
})

const rules: FormRules = {
  name: [
    { required: true, message: '请填写活动名称', trigger: 'blur' },
    { min: 1, max: 32, message: '活动名称 1–32 个字', trigger: 'blur' },
  ],
}

const itemsError = computed(() => itemsErrorOf(form.items))

/** 预览用倒计时：按结束时间粗算到天/小时，仅作文案提示。 */
const countdownText = computed(() => {
  if (!form.endTime) return '结束时间未设置'
  const end = new Date(form.endTime.replace(' ', 'T')).getTime()
  const diff = end - Date.now()
  if (!Number.isFinite(diff) || diff <= 0) return '结束时间需晚于当前时间'
  const hours = Math.floor(diff / 3600000)
  if (hours >= 24) return `距结束 ${Math.floor(hours / 24)} 天 ${hours % 24} 小时`
  return `距结束 ${Math.max(1, hours)} 小时`
})

async function load() {
  loading.value = true
  try {
    const list: any = await api.get('/admin/flash-sales', {
      params: { state: query.state || undefined },
    })
    records.value = Array.isArray(list) ? list : []
  } finally {
    loading.value = false
  }
}

function periodText(start?: string, end?: string) {
  const fmt = (value?: string) => (value ? value.slice(0, 16).replace('T', ' ') : '-')
  return `${fmt(start)} ~ ${fmt(end)}`
}

function defaultRange() {
  const now = new Date()
  const start = new Date(now.getTime())
  start.setSeconds(0, 0)
  const end = new Date(start.getTime() + 7 * 24 * 60 * 60 * 1000)
  const fmt = (d: Date, second: number) => {
    const pad = (n: number) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(
      d.getMinutes(),
    )}:${pad(second)}`
  }
  return { start: fmt(start, 0), end: fmt(end, 59) }
}

function rowError(item: DraftItem) {
  return promoErrorOf(item.promoPrice, item.originPrice)
}

function isPicked(skuId: number) {
  return form.items.some(item => item.skuId === skuId)
}

async function searchSpus(keyword: string) {
  spuLoading.value = true
  try {
    const page: any = await api.get('/admin/spus', {
      params: { pageNo: 1, pageSize: 20, name: keyword || undefined },
    })
    spuOptions.value = (page?.records || []).map((row: any) => ({
      id: Number(row.id),
      name: row.name,
      price: Number(row.price ?? 0),
    }))
  } finally {
    spuLoading.value = false
  }
}

async function onSpuChange(spuId: number | null) {
  pickingSpuId.value = spuId
  if (!spuId) {
    currentSpu.value = null
    return
  }
  const detail: any = await api.get(`/admin/spus/${spuId}`)
  currentSpu.value = {
    id: Number(detail.id),
    name: detail.name,
    skus: (detail.skus || []).map((sku: any) => ({
      id: Number(sku.id),
      name: sku.name,
      price: Number(sku.price ?? 0),
    })),
  }
}

function toggleSku(sku: SkuOption, checked: unknown) {
  const on = checked === true
  if (on) {
    if (form.items.length >= MAX_ITEMS) {
      ElMessage.warning(`一条活动最多 ${MAX_ITEMS} 个商品规格`)
      return
    }
    if (isPicked(sku.id)) return
    form.items.push({
      skuId: sku.id,
      skuName: sku.name,
      spuId: currentSpu.value?.id || 0,
      spuName: currentSpu.value?.name || '',
      originPrice: sku.price,
      promoPrice: suggestedPromoPrice(sku.price),
    })
    return
  }
  form.items = form.items.filter(item => item.skuId !== sku.id)
}

function removeItem(index: number) {
  form.items.splice(index, 1)
}

function openCreate() {
  editingId.value = null
  const range = defaultRange()
  form.name = ''
  form.startTime = range.start
  form.endTime = range.end
  form.enabled = true
  form.items = []
  pickingSpuId.value = null
  currentSpu.value = null
  drawerVisible.value = true
  searchSpus('')
}

function openEdit(row: FlashSaleRow) {
  editingId.value = row.id
  form.name = row.name
  form.startTime = (row.startTime || '').slice(0, 19)
  form.endTime = (row.endTime || '').slice(0, 19)
  form.enabled = row.enabled === 1
  form.items = (row.items || []).map(item => ({
    skuId: Number(item.skuId),
    skuName: item.skuName || '商品规格',
    spuId: Number(item.spuId || 0),
    spuName: item.spuName || '',
    originPrice: Number(item.price ?? item.originPrice ?? 0),
    promoPrice: Number(item.promoPrice ?? 0),
  }))
  pickingSpuId.value = null
  currentSpu.value = null
  drawerVisible.value = true
  searchSpus('')
}

function checkForm(): boolean {
  if (!form.startTime || !form.endTime) {
    ElMessage.warning('请选择活动时间窗')
    return false
  }
  if (new Date(form.endTime) <= new Date(form.startTime)) {
    ElMessage.warning('结束时间必须晚于开始时间')
    return false
  }
  if (new Date(form.endTime) <= new Date()) {
    ElMessage.warning('结束时间必须晚于当前时间')
    return false
  }
  if (itemsError.value) {
    ElMessage.warning(itemsError.value)
    return false
  }
  return true
}

async function save() {
  await formRef.value?.validate()
  if (!checkForm()) return
  saving.value = true
  try {
    const payload = toPayload(form)
    if (editingId.value) {
      await api.put(`/admin/flash-sales/${editingId.value}`, payload)
    } else {
      await api.post('/admin/flash-sales', payload)
    }
    ElMessage.success('已保存')
    drawerVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: FlashSaleRow, on: boolean) {
  togglingId.value = row.id
  try {
    await api.put(`/admin/flash-sales/${row.id}/status`, { enabled: on ? 1 : 0 })
    row.enabled = on ? 1 : 0
    ElMessage.success(on ? '已启用，活动时间窗内立即生效' : '已停用，恢复原价')
  } finally {
    togglingId.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.flash-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.head-note {
  color: var(--yc-text-muted);
  font-size: 13px;
}

.flash-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.flash-cell small {
  color: var(--yc-text-muted);
}

.item-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.item-tag {
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(109, 40, 217, 0.08);
  color: #6d28d9;
  font-size: 12px;
}

.item-tag b {
  margin-left: 4px;
  font-weight: 700;
}

.item-more,
.item-empty {
  color: var(--yc-text-muted);
  font-size: 12px;
  align-self: center;
}

.period-cell {
  display: flex;
  flex-direction: column;
  gap: 6px;
  align-items: flex-start;
}

.picker-box {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.spu-select {
  width: 100%;
}

.option-price {
  float: right;
  color: var(--yc-text-muted);
  font-size: 12px;
}

.sku-picker {
  border: 1px solid var(--el-border-color);
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 220px;
  overflow-y: auto;
}

.sku-picker-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 8px;
}

.sku-picker-head small {
  color: var(--yc-text-muted);
  font-size: 12px;
}

.sku-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 8px;
  border-radius: 8px;
}

.sku-row.picked {
  background: rgba(109, 40, 217, 0.06);
}

.sku-name {
  flex: 1;
  font-size: 13px;
}

.sku-price {
  color: var(--yc-text-muted);
  font-size: 12px;
}

.sku-empty,
.picker-hint {
  color: var(--yc-text-muted);
  font-size: 12px;
}

.picked-box {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.picked-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.picked-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: nowrap;
  padding: 8px 10px;
  border-radius: 10px;
  background: var(--el-fill-color-lighter);
}

.picked-main {
  flex: 1;
  min-width: 200px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.picked-name {
  font-size: 13px;
  font-weight: 600;
}

.picked-origin {
  color: var(--yc-text-muted);
  font-size: 12px;
}

.promo-input {
  width: 140px;
}

.picked-saving {
  color: #047857;
  font-size: 12px;
  min-width: 70px;
}

.picked-error {
  padding-left: 10px;
  color: var(--el-color-danger);
  font-size: 12px;
}

.tier-error {
  color: var(--el-color-danger);
  font-size: 12px;
}

.form-hint {
  margin-top: 4px;
  flex-basis: 100%;
  color: var(--yc-text-muted);
  font-size: 12px;
  line-height: 1.5;
}

.preview-box {
  margin-top: 8px;
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(135deg, rgba(109, 40, 217, 0.08), rgba(79, 70, 229, 0.04));
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.preview-label {
  font-size: 12px;
  color: var(--yc-text-muted);
  letter-spacing: 0.04em;
}

.preview-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 14px;
  border-radius: 10px;
  background: #6d28d9;
  color: #fff;
}

.preview-card small {
  opacity: 0.85;
  font-size: 12px;
}

.preview-countdown {
  opacity: 0.7;
}

.preview-hint {
  font-size: 12px;
  color: var(--yc-text-muted);
  line-height: 1.5;
}

.drawer-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
