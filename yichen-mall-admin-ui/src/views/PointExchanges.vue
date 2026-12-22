<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>积分兑券</h1>
        <p>给攒下的积分一个出口：配置「多少分换哪张券」，买家在「我的积分 → 积分兑券」自助兑换</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建兑换</el-button>
      </div>
    </div>

    <div class="rule-strip">
      <el-icon><InfoFilled /></el-icon>
      <span>
        兑换与领券中心共享「每人每券 1 张」；同一张券只能有一条配置，编辑不允许换券。
        券的面额、门槛、有效期与发放量由「优惠券」页维护，本页只决定所需积分。
      </span>
    </div>

    <div class="yc-card">
      <div class="yc-card-head">
        <span class="head-note">共 {{ records.length }} 条配置（含停用）</span>
      </div>

      <div class="table-body">
        <el-table v-loading="loading" :data="records" row-key="id" empty-text="还没有兑换配置">
          <el-table-column label="优惠券" min-width="300">
            <template #default="{ row }">
              <div class="coupon-cell">
                <div class="coupon-face" :class="{ rate: row.type === 2 }">
                  <strong>{{ faceOf(row as ExchangeRow) }}</strong>
                  <small>{{ ruleOf(row as ExchangeRow) }}</small>
                </div>
                <div class="coupon-text">
                  <strong>{{ nameOf(row as ExchangeRow) }}</strong>
                  <small>
                    <el-tag v-if="row.type === 2" size="small" type="warning" effect="light">折扣券</el-tag>
                    <el-tag v-else size="small" effect="light">满减券</el-tag>
                    <span class="expire">{{ expireText(row as ExchangeRow) }}</span>
                  </small>
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="所需积分" width="130" align="right">
            <template #default="{ row }">
              <span class="points-value">{{ pointsText(row.points) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="发放进度" min-width="180">
            <template #default="{ row }">
              <div class="progress-cell">
                <el-progress
                  :percentage="issuedPercent(row.issuedCount, row.totalCount)"
                  :stroke-width="8"
                  :show-text="false"
                  :color="row.remaining === 0 ? '#f59e0b' : '#4f46e5'"
                />
                <small>
                  {{ stockText(row as ExchangeRow) }}
                  <span class="remain">{{ remainingText(row as ExchangeRow) }}</span>
                </small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="120" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="stateOf(row as ExchangeRow).tone" effect="light">
                {{ stateOf(row as ExchangeRow).text }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="启用" width="90" align="center">
            <template #default="{ row }">
              <el-switch
                :model-value="row.enabled === 1"
                :loading="togglingId === row.id"
                @change="val => toggleStatus(row as ExchangeRow, val === true)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="100" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row as ExchangeRow)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer
      v-model="drawerVisible"
      :title="editingId ? '编辑兑换配置' : '新建兑换配置'"
      size="460px"
      destroy-on-close
    >
      <el-form label-position="top">
        <el-form-item label="优惠券">
          <el-select
            v-if="!editingId"
            v-model="form.couponId"
            placeholder="选择一张启用的券"
            filterable
            style="width: 100%"
            @change="syncCoupon"
          >
            <el-option
              v-for="c in couponOptions"
              :key="c.id"
              :value="c.id"
              :label="couponOptionText(c)"
            />
          </el-select>
          <div v-else class="locked-coupon">
            <div class="coupon-face lg" :class="{ rate: editingRow?.type === 2 }">
              <strong>{{ form.faceText }}</strong>
              <small>{{ form.ruleText }}</small>
            </div>
            <div class="locked-text">
              <strong>{{ form.couponName }}</strong>
              <small>券已锁定：换券请删除后重新创建</small>
            </div>
          </div>
          <div v-if="!editingId && couponOptions.length === 0" class="form-hint">
            没有可配置的券：先去「优惠券」页新建，或该券已有兑换配置
          </div>
        </el-form-item>

        <el-form-item label="所需积分">
          <el-input-number v-model="form.points" :min="1" :max="100000" :step="100" style="width: 200px" />
          <div class="form-hint">扣的是可用积分，下单冻结中的积分不会被扣；100 分 = 1 元仅作参考</div>
        </el-form-item>

        <el-form-item label="排序（越小越靠前）">
          <el-input-number v-model="form.sortNo" :min="0" :max="9999" style="width: 200px" />
        </el-form-item>

        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
          <div class="form-hint">停用后买家列表不展示，也不能兑换；已兑换的券照常使用</div>
        </el-form-item>

        <div class="preview-box">
          <span class="preview-label">买家看到的样子</span>
          <div class="preview-body">
            <div class="coupon-face lg" :class="{ rate: editingRow?.type === 2 }">
              <strong>{{ form.faceText || '—' }}</strong>
              <small>{{ form.ruleText || '待选券' }}</small>
            </div>
            <div class="preview-text">
              <strong>{{ previewText(form.points, form.couponName) }}</strong>
              <small>{{ previewSub }}</small>
            </div>
          </div>
        </div>

        <div v-if="errors.length" class="error-line">
          <el-icon><WarningFilled /></el-icon>
          <span>{{ errors[0] }}</span>
        </div>
      </el-form>

      <template #footer>
        <div class="drawer-foot">
          <el-button @click="drawerVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" :disabled="errors.length > 0" @click="save">
            保存
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { InfoFilled, Plus, Refresh, WarningFilled } from '@element-plus/icons-vue'
import { api } from '../api'
import {
  couponOptionText,
  emptyForm,
  expireText,
  faceOf,
  formErrors,
  formOf,
  nameOf,
  payloadOf,
  pointsText,
  previewText,
  remainingText,
  ruleOf,
  selectableCoupons,
  stateOf,
  stockText,
  type CouponOption,
  type PointExchangeRowLike,
} from '../utils/pointExchange'

interface ExchangeRow extends PointExchangeRowLike {
  id: number
  couponId: number
  type?: number
  totalCount?: number
  issuedCount?: number
  remaining?: number
}

const records = ref<ExchangeRow[]>([])
const coupons = ref<CouponOption[]>([])
const loading = ref(false)
const togglingId = ref<number | null>(null)

const drawerVisible = ref(false)
const editingId = ref<number | null>(null)
const editingRow = ref<ExchangeRow | null>(null)
const saving = ref(false)

const base = emptyForm()
const form = reactive({
  couponId: base.couponId as number | null,
  points: base.points,
  sortNo: base.sortNo,
  enabled: base.enabled,
  couponName: '',
  faceText: '',
  ruleText: '',
})

const previewSub = computed(() =>
  [form.ruleText, expireText(editingRow.value || {})].filter(t => t && t !== '—').join(' · ') || '有效期跟随券模板',
)

const errors = computed(() => formErrors(
  { couponId: form.couponId, points: form.points, sortNo: form.sortNo, enabled: form.enabled },
  !editingId.value,
))

const couponOptions = computed(() =>
  selectableCoupons(coupons.value, records.value, editingId.value ? form.couponId : null),
)

function issuedPercent(issued: number, total: number): number {
  if (!total || total <= 0) return 0
  return Math.min(100, Math.round((Number(issued || 0) / Number(total)) * 100))
}

async function load() {
  loading.value = true
  try {
    const list: any = await api.get('/admin/point-exchanges')
    records.value = Array.isArray(list) ? list : []
  } finally {
    loading.value = false
  }
}

async function loadCoupons() {
  const page: any = await api.get('/admin/coupons', { params: { pageNo: 1, pageSize: 200 } })
  coupons.value = page?.records || []
}

function resetForm() {
  form.couponId = null
  form.points = 500
  form.sortNo = 10
  form.enabled = true
  form.couponName = ''
  form.faceText = ''
  form.ruleText = ''
}

async function openCreate() {
  editingId.value = null
  editingRow.value = null
  resetForm()
  await loadCoupons()
  drawerVisible.value = true
}

function openEdit(row: ExchangeRow) {
  editingId.value = row.id
  editingRow.value = row
  const parsed = formOf(row)
  form.couponId = parsed.couponId
  form.points = parsed.points
  form.sortNo = parsed.sortNo
  form.enabled = parsed.enabled
  form.couponName = nameOf(row)
  form.faceText = faceOf(row)
  form.ruleText = ruleOf(row)
  drawerVisible.value = true
}

function onCouponChange(id: number) {
  const coupon = coupons.value.find(c => c.id === id)
  form.couponName = coupon?.name || ''
  form.faceText = coupon?.faceText || ''
  form.ruleText = coupon?.ruleText || ''
}

async function save() {
  if (errors.value.length) return
  saving.value = true
  try {
    const body = payloadOf(
      { couponId: form.couponId, points: form.points, sortNo: form.sortNo, enabled: form.enabled },
      !editingId.value,
    )
    if (editingId.value) {
      await api.put(`/admin/point-exchanges/${editingId.value}`, body)
    } else {
      await api.post('/admin/point-exchanges', body)
    }
    ElMessage.success(editingId.value ? '已保存' : '已创建，买家可在积分兑券页看到')
    drawerVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: ExchangeRow, on: boolean) {
  togglingId.value = row.id
  try {
    await api.put(`/admin/point-exchanges/${row.id}/status`, { enabled: on ? 1 : 0 })
    row.enabled = on ? 1 : 0
    ElMessage.success(on ? '已启用' : '已停用，买家列表不再展示')
  } finally {
    togglingId.value = null
  }
}

onMounted(async () => {
  await load()
})

// el-select 的 change 桥接：选券后同步券面与门槛文案，保证预览与列表口径一致
function syncCoupon(id: number | null | undefined) {
  if (typeof id === 'number') onCouponChange(id)
}
</script>

<style scoped>
.rule-strip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 14px;
  padding: 10px 14px;
  border-radius: 10px;
  background: #eef2ff;
  color: #3730a3;
  font-size: 12px;
  line-height: 1.6;
}
.rule-strip .el-icon {
  margin-top: 2px;
  flex-shrink: 0;
}
.head-note {
  font-size: 12px;
  color: var(--yc-muted, #8a90a3);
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
.coupon-face.lg {
  width: 110px;
  padding: 10px 8px;
}
.coupon-face.lg strong {
  font-size: 20px;
}
.coupon-text strong {
  display: block;
  font-size: 13px;
}
.coupon-text small {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--yc-muted, #8a90a3);
  font-size: 11px;
}
.expire {
  margin-left: 2px;
}
.points-value {
  font-weight: 700;
  color: #4f46e5;
}
.progress-cell small {
  display: block;
  margin-top: 6px;
  color: var(--yc-muted, #8a90a3);
  font-size: 11px;
}
.remain {
  margin-left: 6px;
}
.locked-coupon {
  display: flex;
  align-items: center;
  gap: 12px;
}
.locked-text strong {
  display: block;
  font-size: 13px;
}
.locked-text small {
  color: var(--yc-muted, #8a90a3);
  font-size: 11px;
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
  margin-top: 6px;
  padding: 14px;
  border-radius: 12px;
  background: #f7f8fc;
}
.preview-label {
  display: block;
  font-size: 12px;
  color: var(--yc-muted, #8a90a3);
  margin-bottom: 10px;
}
.preview-body {
  display: flex;
  align-items: center;
  gap: 14px;
}
.preview-text strong {
  display: block;
  font-size: 13px;
}
.preview-text small {
  color: var(--yc-muted, #8a90a3);
  font-size: 11px;
}
.error-line {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 10px;
  color: #dc2626;
  font-size: 12px;
}
.drawer-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
