<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>优惠券</h1>
        <p>维护满减与折扣券模板，控制发放总量、有效期与上下架；买家在领券中心自助领取</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建优惠券</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head coupon-head">
        <div class="filter-line">
          <el-radio-group v-model="query.status" @change="doSearch">
            <el-radio-button :value="-1">全部</el-radio-button>
            <el-radio-button :value="1">启用中</el-radio-button>
            <el-radio-button :value="0">已停用</el-radio-button>
          </el-radio-group>
          <el-input
            v-model="query.keyword"
            placeholder="按券名称搜索"
            clearable
            :prefix-icon="Search"
            class="coupon-search"
            @keyup.enter="doSearch"
            @clear="doSearch"
          />
          <el-button :icon="Search" @click="doSearch">查询</el-button>
        </div>
        <span class="head-note">共 {{ total }} 张模板</span>
      </div>

      <div class="table-body">
        <el-table v-loading="loading" :data="records" row-key="id" empty-text="还没有优惠券">
          <el-table-column label="优惠券" min-width="260">
            <template #default="{ row }">
              <div class="coupon-cell">
                <div class="coupon-face" :class="{ rate: row.type === 2 }">
                  <strong>{{ faceOf(row as CouponRow) }}</strong>
                  <small>{{ ruleOf(row as CouponRow) }}</small>
                </div>
                <div class="coupon-text">
                  <strong>{{ row.name }}</strong>
                  <small>
                    {{ row.type === 2 ? '折扣券' : '满减券' }}
                    <template v-if="row.type === 2 && row.discountCap">
                      · 最高减 ¥{{ trimNumber(row.discountCap) }}
                    </template>
                    <template v-else-if="row.type === 1">· 减 ¥{{ trimNumber(row.discountAmount) }}</template>
                  </small>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="发放进度" min-width="190">
            <template #default="{ row }">
              <div class="progress-cell">
                <el-progress
                  :percentage="claimedPercent(row.issuedCount, row.totalCount)"
                  :stroke-width="8"
                  :show-text="false"
                  :color="row.issuedCount >= row.totalCount ? '#f59e0b' : '#4f46e5'"
                />
                <small>
                  已领 <b class="yc-mono">{{ row.issuedCount }}</b> / {{ row.totalCount }}
                  <span v-if="row.remaining === 0" class="sold-out">已领完</span>
                </small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="有效期" min-width="230">
            <template #default="{ row }">
              <div class="period-cell">
                <span class="yc-mono">{{ periodText(row.startTime, row.endTime) }}</span>
                <el-tag v-if="row.status !== 1" size="small" type="info" effect="light"
                  >已停用</el-tag
                >
                <el-tag
                  v-else
                  size="small"
                  :type="periodTagType(periodState(row.startTime, row.endTime))"
                  effect="light"
                  >{{ periodState(row.startTime, row.endTime) }}</el-tag
                >
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100" align="center">
            <template #default="{ row }">
              <el-switch
                :model-value="row.status === 1"
                :loading="togglingId === row.id"
                @change="val => toggleStatus(row as CouponRow, val === true || val === 1)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row as CouponRow)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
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

    <el-drawer
      v-model="drawerVisible"
      :title="editingId ? '编辑优惠券' : '新建优惠券'"
      size="480px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item label="券名称" prop="name">
          <el-input v-model="form.name" maxlength="32" show-word-limit placeholder="如：双十二满减券" />
        </el-form-item>

        <el-form-item label="券类型">
          <el-radio-group v-model="form.type" :disabled="!!editingId" @change="onTypeChange">
            <el-radio-button :value="1">满减券</el-radio-button>
            <el-radio-button :value="2">折扣券</el-radio-button>
          </el-radio-group>
          <div v-if="editingId" class="form-hint">已发放的券类型不可修改</div>
        </el-form-item>

        <el-form-item label="使用门槛（商品总额，0 表示无门槛）">
          <el-input-number v-model="form.thresholdAmount" :min="0" :precision="2" :step="10" />
        </el-form-item>

        <el-form-item v-if="form.type === 1" label="满减金额">
          <el-input-number v-model="form.discountAmount" :min="0.01" :precision="2" :step="5" />
        </el-form-item>

        <template v-else>
          <el-form-item label="折扣率（0.85 表示 85 折）">
            <el-input-number
              v-model="form.discountRate"
              :min="0.01"
              :max="0.99"
              :precision="2"
              :step="0.05"
            />
          </el-form-item>
          <el-form-item label="最高减免（留 0 表示不封顶）">
            <el-input-number v-model="form.discountCap" :min="0" :precision="2" :step="10" />
          </el-form-item>
        </template>

        <el-form-item label="发放总量">
          <el-input-number v-model="form.totalCount" :min="1" :max="100000" :step="100" />
          <div v-if="editingId" class="form-hint">不能小于已领取数量</div>
        </el-form-item>

        <el-form-item label="有效期开始">
          <el-date-picker
            v-model="form.startTime"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择开始时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="有效期结束（最晚使用时间）">
          <el-date-picker
            v-model="form.endTime"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择结束时间"
            style="width: 100%"
          />
        </el-form-item>

        <div class="preview-box">
          <span class="preview-label">买家看到的样子</span>
          <div class="coupon-face lg">
            <strong>{{ previewFace }}</strong>
            <small>{{ previewRule }}</small>
          </div>
          <span class="preview-name">{{ form.name || '未命名优惠券' }}</span>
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
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { api } from '../api'
import {
  claimedPercent,
  faceOf,
  periodState,
  periodTagType,
  periodText,
  ruleOf,
  trimNumber,
  validDiscountRate,
  type CouponRowLike,
} from '../utils/couponAdmin'

interface CouponRow extends CouponRowLike {
  id: number
  name: string
  type: number
  totalCount: number
  issuedCount: number
  remaining: number
  status: number
  startTime: string
  endTime: string
}

const records = ref<CouponRow[]>([])
const total = ref(0)
const loading = ref(false)
const togglingId = ref<number | null>(null)

const query = reactive({ pageNo: 1, pageSize: 10, status: -1, keyword: '' })

const drawerVisible = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const formRef = ref<FormInstance>()

const form = reactive({
  name: '',
  type: 1,
  thresholdAmount: 0,
  discountAmount: 10,
  discountRate: 0.85,
  discountCap: 100,
  totalCount: 100,
  startTime: '',
  endTime: '',
})

const rules: FormRules = {
  name: [
    { required: true, message: '请填写券名称', trigger: 'blur' },
    { min: 1, max: 32, message: '券名称 1–32 个字', trigger: 'blur' },
  ],
}

const previewFace = computed(() =>
  form.type === 2 ? `${trimNumber(form.discountRate * 10)}折` : `¥${trimNumber(form.discountAmount)}`,
)
const previewRule = computed(() =>
  form.thresholdAmount > 0 ? `满 ¥${trimNumber(form.thresholdAmount)} 可用` : '无门槛',
)

async function load() {
  loading.value = true
  try {
    const page: any = await api.get('/admin/coupons', {
      params: {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        status: query.status === -1 ? undefined : query.status,
        keyword: query.keyword || undefined,
      },
    })
    records.value = page?.records || []
    total.value = page?.total || 0
  } finally {
    loading.value = false
  }
}

function doSearch() {
  query.pageNo = 1
  load()
}

function defaultRange() {
  const now = new Date()
  const start = new Date(now.getTime() + 60 * 1000)
  const end = new Date(now.getTime() + 30 * 24 * 60 * 60 * 1000)
  const fmt = (d: Date) => {
    const pad = (n: number) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(
      d.getMinutes(),
    )}:${pad(d.getSeconds())}`
  }
  return { start: fmt(start), end: fmt(end) }
}

function resetForm() {
  const range = defaultRange()
  form.name = ''
  form.type = 1
  form.thresholdAmount = 0
  form.discountAmount = 10
  form.discountRate = 0.85
  form.discountCap = 100
  form.totalCount = 100
  form.startTime = range.start
  form.endTime = range.end
}

function openCreate() {
  editingId.value = null
  resetForm()
  drawerVisible.value = true
}

function openEdit(row: CouponRow) {
  editingId.value = row.id
  form.name = row.name
  form.type = row.type
  form.thresholdAmount = Number(row.thresholdAmount || 0)
  form.discountAmount = Number(row.discountAmount || 10)
  form.discountRate = Number(row.discountRate || 0.85)
  form.discountCap = Number(row.discountCap || 0)
  form.totalCount = row.totalCount
  form.startTime = (row.startTime || '').slice(0, 19)
  form.endTime = (row.endTime || '').slice(0, 19)
  drawerVisible.value = true
}

function onTypeChange() {
  if (form.type === 1 && (!form.discountAmount || form.discountAmount <= 0)) form.discountAmount = 10
  if (form.type === 2 && !validDiscountRate(form.discountRate)) form.discountRate = 0.85
}

function payload() {
  const common = {
    name: form.name.trim(),
    thresholdAmount: form.thresholdAmount,
    totalCount: form.totalCount,
    startTime: form.startTime,
    endTime: form.endTime,
  }
  if (form.type === 2) {
    return {
      ...common,
      type: 2,
      discountRate: form.discountRate,
      discountCap: form.discountCap > 0 ? form.discountCap : null,
      discountAmount: null,
    }
  }
  return { ...common, type: 1, discountAmount: form.discountAmount, discountRate: null, discountCap: null }
}

function checkForm(): boolean {
  if (!form.startTime || !form.endTime) {
    ElMessage.warning('请选择有效期')
    return false
  }
  if (new Date(form.endTime) <= new Date(form.startTime)) {
    ElMessage.warning('结束时间必须晚于开始时间')
    return false
  }
  if (form.type === 1 && form.discountAmount <= 0) {
    ElMessage.warning('满减金额必须大于 0')
    return false
  }
  if (form.type === 1 && form.thresholdAmount > 0 && form.discountAmount > form.thresholdAmount) {
    ElMessage.warning('满减金额不能高于使用门槛')
    return false
  }
  if (form.type === 2 && !validDiscountRate(form.discountRate)) {
    ElMessage.warning('折扣率需在 0 到 1 之间（0.85 表示 85 折）')
    return false
  }
  return true
}

async function save() {
  await formRef.value?.validate()
  if (!checkForm()) return
  saving.value = true
  try {
    if (editingId.value) {
      await api.put(`/admin/coupons/${editingId.value}`, payload())
    } else {
      await api.post('/admin/coupons', payload())
    }
    ElMessage.success('已保存')
    drawerVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: CouponRow, on: boolean) {
  togglingId.value = row.id
  try {
    await api.put(`/admin/coupons/${row.id}/status`, { status: on ? 1 : 0 })
    row.status = on ? 1 : 0
    ElMessage.success(on ? '已启用，买家可领取' : '已停用，已领取的券仍可用')
  } finally {
    togglingId.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.coupon-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.filter-line {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.coupon-search {
  width: 220px;
}
.coupon-cell {
  display: flex;
  align-items: center;
  gap: 12px;
}
.coupon-face {
  width: 92px;
  flex-shrink: 0;
  border-radius: 10px;
  padding: 8px 6px;
  text-align: center;
  background: linear-gradient(135deg, #eef2ff, #e0e7ff);
  color: #3730a3;
  border: 1px dashed #c7d2fe;
}
.coupon-face.rate {
  background: linear-gradient(135deg, #fff7ed, #ffedd5);
  color: #9a3412;
  border-color: #fed7aa;
}
.coupon-face strong {
  display: block;
  font-size: 17px;
  font-weight: 800;
  line-height: 1.2;
}
.coupon-face small {
  font-size: 10px;
  opacity: 0.8;
}
.coupon-text strong {
  display: block;
  font-size: 13px;
}
.coupon-text small {
  color: var(--yc-muted, #8a90a3);
  font-size: 11px;
}
.progress-cell small {
  display: block;
  margin-top: 6px;
  color: var(--yc-muted, #8a90a3);
  font-size: 11px;
}
.sold-out {
  margin-left: 6px;
  color: #f59e0b;
  font-weight: 600;
}
.period-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: flex-start;
  font-size: 12px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding: 12px 16px 16px;
}
.form-hint {
  display: block;
  width: 100%;
  font-size: 11px;
  color: var(--yc-muted, #8a90a3);
  margin-top: 4px;
  line-height: 1.4;
}
.preview-box {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 6px;
  padding: 14px;
  border-radius: 12px;
  background: #f7f8fc;
}
.preview-label {
  font-size: 12px;
  color: var(--yc-muted, #8a90a3);
}
.coupon-face.lg {
  width: 110px;
  padding: 10px 8px;
}
.coupon-face.lg strong {
  font-size: 20px;
}
.preview-name {
  font-size: 13px;
  font-weight: 600;
}
.drawer-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
