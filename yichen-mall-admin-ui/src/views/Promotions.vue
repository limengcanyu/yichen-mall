<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>满减活动</h1>
        <p>店铺级阶梯满减：商品额满门槛自动命中最高一档，与优惠券「先活动、后券」叠加；一单只命中一条活动</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建活动</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head promotion-head">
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
        <el-table v-loading="loading" :data="records" row-key="id" empty-text="还没有满减活动">
          <el-table-column label="活动" min-width="260">
            <template #default="{ row }">
              <div class="promo-cell">
                <strong>{{ row.name }}</strong>
                <small class="yc-mono">{{ summaryOf(row as PromotionRow) }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="档位" min-width="240">
            <template #default="{ row }">
              <div class="tier-tags">
                <span v-for="tier in row.tiers" :key="tier.thresholdAmount" class="tier-tag">
                  {{ tier.text || tierTextOf(tier.thresholdAmount, tier.discountAmount) }}
                </span>
                <span v-if="!row.tiers || row.tiers.length === 0" class="tier-empty">未配置档位</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="时间窗" min-width="230">
            <template #default="{ row }">
              <div class="period-cell">
                <span class="yc-mono">{{ periodText(row.startTime, row.endTime) }}</span>
                <el-tag size="small" :type="promotionTagType(promotionState(row as PromotionRow))" effect="light">
                  {{ row.stateText || promotionStateText(promotionState(row as PromotionRow)) }}
                </el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100" align="center">
            <template #default="{ row }">
              <el-switch
                :model-value="row.enabled === 1"
                :loading="togglingId === row.id"
                @change="val => toggleStatus(row as PromotionRow, val === true || val === 1)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row as PromotionRow)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer
      v-model="drawerVisible"
      :title="editingId ? '编辑满减活动' : '新建满减活动'"
      size="520px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item label="活动名称" prop="name">
          <el-input v-model="form.name" maxlength="32" show-word-limit placeholder="如：元旦满减" />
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
          <div class="form-hint">停用时活动不参与算价；时间窗内的活动才会被买家看到</div>
        </el-form-item>

        <el-form-item label="阶梯档位（1~5 档，减免需小于门槛）">
          <div class="tier-editor">
            <div v-for="(tier, index) in form.tiers" :key="index" class="tier-row">
              <span class="tier-index">第 {{ index + 1 }} 档</span>
              <el-input-number
                v-model="tier.thresholdAmount"
                :min="0.01"
                :precision="2"
                :step="50"
                controls-position="right"
                class="tier-input"
              />
              <span class="tier-sep">减</span>
              <el-input-number
                v-model="tier.discountAmount"
                :min="0.01"
                :precision="2"
                :step="5"
                controls-position="right"
                class="tier-input"
              />
              <el-button
                link
                type="danger"
                :disabled="form.tiers.length <= 1"
                @click="removeTier(index)"
                >删除</el-button
              >
            </div>
            <el-button link type="primary" :disabled="form.tiers.length >= MAX_TIERS" @click="addTier">
              + 添加档位
            </el-button>
            <div v-if="tierError" class="tier-error">{{ tierError }}</div>
          </div>
        </el-form-item>

        <div class="preview-box">
          <span class="preview-label">买家看到的样子</span>
          <div class="preview-card">
            <strong>{{ form.name || '未命名活动' }}</strong>
            <small>{{ previewTextOf(form.tiers) || '未配置档位' }}</small>
          </div>
          <span class="preview-hint">商品额按原始金额判定门槛；活动减免先算，优惠券再在剩下的金额上封顶</span>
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
import {
  MAX_TIERS,
  previewTextOf,
  promotionState,
  promotionStateText,
  promotionTagType,
  summaryOf,
  tierErrors,
  tierTextOf,
  toPayload,
  type PromotionRowLike,
  type TierLike,
} from '../utils/promotion'

interface PromotionRow extends PromotionRowLike {
  id: number
  name: string
  enabled: number
  tiers: TierLike[]
}

const records = ref<PromotionRow[]>([])
const loading = ref(false)
const togglingId = ref<number | null>(null)

const query = reactive({ state: '' })

const drawerVisible = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const formRef = ref<FormInstance>()

const form = reactive({
  name: '',
  startTime: '',
  endTime: '',
  enabled: true,
  tiers: [] as { thresholdAmount: number; discountAmount: number }[],
})

const rules: FormRules = {
  name: [
    { required: true, message: '请填写活动名称', trigger: 'blur' },
    { min: 1, max: 32, message: '活动名称 1–32 个字', trigger: 'blur' },
  ],
}

const tierError = computed(() => tierErrors(form.tiers))

async function load() {
  loading.value = true
  try {
    const list: any = await api.get('/admin/promotions', {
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

function openCreate() {
  editingId.value = null
  const range = defaultRange()
  form.name = ''
  form.startTime = range.start
  form.endTime = range.end
  form.enabled = true
  form.tiers = [
    { thresholdAmount: 200, discountAmount: 30 },
    { thresholdAmount: 500, discountAmount: 80 },
  ]
  drawerVisible.value = true
}

function openEdit(row: PromotionRow) {
  editingId.value = row.id
  form.name = row.name
  form.startTime = (row.startTime || '').slice(0, 19)
  form.endTime = (row.endTime || '').slice(0, 19)
  form.enabled = row.enabled === 1
  form.tiers = (row.tiers || []).map(t => ({
    thresholdAmount: Number(t.thresholdAmount || 0),
    discountAmount: Number(t.discountAmount || 0),
  }))
  if (form.tiers.length === 0) {
    form.tiers = [{ thresholdAmount: 200, discountAmount: 30 }]
  }
  drawerVisible.value = true
}

function addTier() {
  if (form.tiers.length >= MAX_TIERS) return
  const last = form.tiers[form.tiers.length - 1]
  form.tiers.push({
    thresholdAmount: last ? last.thresholdAmount + 300 : 200,
    discountAmount: last ? last.discountAmount + 50 : 30,
  })
}

function removeTier(index: number) {
  if (form.tiers.length <= 1) return
  form.tiers.splice(index, 1)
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
  if (tierError.value) {
    ElMessage.warning(tierError.value)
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
      await api.put(`/admin/promotions/${editingId.value}`, payload)
    } else {
      await api.post('/admin/promotions', payload)
    }
    ElMessage.success('已保存')
    drawerVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: PromotionRow, on: boolean) {
  togglingId.value = row.id
  try {
    await api.put(`/admin/promotions/${row.id}/status`, { enabled: on ? 1 : 0 })
    row.enabled = on ? 1 : 0
    ElMessage.success(on ? '已启用，立即参与算价' : '已停用，不再命中')
  } finally {
    togglingId.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.promotion-head {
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

.promo-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.promo-cell small {
  color: var(--yc-text-muted);
}

.tier-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.tier-tag {
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(109, 40, 217, 0.08);
  color: #6d28d9;
  font-size: 12px;
  font-weight: 600;
}

.tier-empty {
  color: var(--yc-text-muted);
  font-size: 12px;
}

.period-cell {
  display: flex;
  flex-direction: column;
  gap: 6px;
  align-items: flex-start;
}

.tier-editor {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
}

.tier-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.tier-index {
  width: 52px;
  color: var(--yc-text-muted);
  font-size: 12px;
}

.tier-input {
  width: 120px;
}

.tier-sep {
  color: var(--yc-text-muted);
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
