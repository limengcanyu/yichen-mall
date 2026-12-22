<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>会员等级</h1>
        <p>
          等级按成长值现算，不落库：会员的成长值落进哪一档区间，就是哪一档。
          改门槛或倍率立刻生效，历史订单的积分按支付当时的倍率结算，不回刷
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新增等级</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head level-head">
        <div class="legend">
          <span class="legend-item"><i class="dot on" />启用 {{ enabledCount }} 档</span>
          <span class="legend-item"
            ><i class="dot off" />停用 {{ rows.length - enabledCount }} 档</span
          >
        </div>
        <div class="ladder">
          <span
            v-for="step in ladder"
            :key="step.code"
            class="ladder-step"
            :class="{ off: step.enabled !== 1 }"
          >
            <strong>{{ step.name }}</strong>
            <small>{{ growthLabel(step.growthMin) }} · {{ rateLabel(step.pointRate) }}积分</small>
          </span>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="code"
          empty-text="还没有等级，点右上角新增"
        >
          <el-table-column label="等级" min-width="190">
            <template #default="{ row }">
              <div class="level-cell">
                <el-tag size="small" :type="levelTone(row.code)" effect="dark">{{
                  row.name
                }}</el-tag>
                <span class="yc-mono muted">{{ row.code }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="成长值门槛" width="140">
            <template #default="{ row }"
              ><span class="strong">{{ growthLabel(row.growthMin) }}</span></template
            >
          </el-table-column>
          <el-table-column label="档位区间" min-width="150">
            <template #default="{ row }"
              ><span class="muted">{{ rangeOf(row) }}</span></template
            >
          </el-table-column>
          <el-table-column label="积分倍率" width="120" align="center">
            <template #default="{ row }"
              ><span class="rate">{{ rateLabel(row.pointRate) }}</span></template
            >
          </el-table-column>
          <el-table-column label="排序" width="80" align="center">
            <template #default="{ row }"
              ><span class="muted">{{ row.sortNo }}</span></template
            >
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-switch
                :model-value="row.enabled === 1"
                :loading="toggling === row.code"
                @change="toggle(row)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer v-model="drawerVisible" :title="editing ? '编辑等级' : '新增等级'" size="480px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="104px" @submit.prevent>
        <el-form-item label="等级编码" prop="code">
          <el-input
            v-model="form.code"
            placeholder="如 GOLD，保存时统一转大写"
            maxlength="32"
            show-word-limit
            :disabled="!!editing"
          />
          <p class="field-hint">大写字母 / 数字 / 下划线，最多 32 位；买家端不展示</p>
        </el-form-item>
        <el-form-item label="等级名称" prop="name">
          <el-input v-model="form.name" placeholder="买家可见，如 金卡会员" maxlength="32" />
        </el-form-item>
        <el-form-item label="成长值门槛" prop="growthMin">
          <el-input-number
            v-model="form.growthMin"
            :min="0"
            :max="9999999"
            :step="500"
            controls-position="right"
          />
          <p class="field-hint">
            0 表示注册即得（默认档）；门槛不能与其它等级重复，会员落进「门槛 ≤ 成长值」的最高一档
          </p>
        </el-form-item>
        <el-form-item label="积分倍率" prop="pointRate">
          <el-input-number
            v-model="form.pointRate"
            :min="0.1"
            :max="10"
            :step="0.1"
            :precision="2"
            controls-position="right"
          />
          <p class="field-hint">
            支付成功按「实付商品额 × 倍率」发放积分，1 元同时记 1 成长值；倍率上限 10
          </p>
        </el-form-item>
        <el-form-item label="排序" prop="sortNo">
          <el-input-number
            v-model="form.sortNo"
            :min="0"
            :max="999"
            :step="10"
            controls-position="right"
          />
          <p class="field-hint">同门槛时按排序决定展示顺序，建议从 10 开始、每档 +10</p>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
          <p class="field-hint">停用后这一档不再参与等级计算，档内会员回落到下一档</p>
        </el-form-item>

        <div class="preview-card">
          <div class="preview-title">买家视角</div>
          <div class="preview-body">
            <el-tag size="small" :type="levelTone(form.code)" effect="dark">{{
              form.name || '未命名等级'
            }}</el-tag>
            <span>{{ previewText }}</span>
          </div>
          <p v-if="formErrors.length" class="preview-error">{{ formErrors[0] }}</p>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="drawerVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { api } from '../api'
import {
  formOfLevel,
  growthLabel,
  growthRangeText,
  levelFormErrors,
  levelPayload,
  levelTone,
  rateLabel,
  type LevelForm,
  type MemberLevel,
} from '../utils/memberLevel'

const rows = ref<MemberLevel[]>([])
const loading = ref(false)
const saving = ref(false)
const toggling = ref('')
const drawerVisible = ref(false)
const editing = ref<MemberLevel | null>(null)
const formRef = ref<FormInstance>()

const form = reactive<LevelForm>({
  code: '',
  name: '',
  growthMin: 0,
  pointRate: 1,
  sortNo: 10,
  enabled: true,
})

const rules: FormRules = {
  code: [
    { required: true, message: '请填写等级编码', trigger: 'blur' },
    {
      pattern: /^[A-Za-z0-9_]{1,32}$/,
      message: '只能是字母、数字或下划线，最多 32 位',
      trigger: 'blur',
    },
  ],
  name: [{ required: true, message: '请填写等级名称', trigger: 'blur' }],
}

const enabledCount = computed(() => rows.value.filter(r => r.enabled === 1).length)

/** 顶部等级阶梯：按门槛升序，停用档位置灰，运营一眼看清档位分布。 */
const ladder = computed(() =>
  rows.value.slice().sort((a, b) => Number(a.growthMin ?? 0) - Number(b.growthMin ?? 0)),
)

const formErrors = computed(() => {
  const siblings = rows.value.filter(r => !editing.value || r.id !== editing.value.id)
  return levelFormErrors(form, siblings)
})

const previewText = computed(() => {
  const min = Number(form.growthMin ?? 0)
  const rate = rateLabel(form.pointRate)
  return min <= 0
    ? `注册即可享受 · ${rate}积分`
    : `成长值满 ${min} · ${rate}积分`
})

/** 档位区间按「本档门槛 → 下一档门槛」右开计算，与会员页的等级筛选同一口径。 */
function rangeOf(row: any): string {
  const next = ladder.value.find(item => Number(item.growthMin ?? 0) > Number(row.growthMin ?? 0))
  return growthRangeText(row.growthMin, next ? Number(next.growthMin) : null)
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/member-levels')
    rows.value = Array.isArray(data) ? data : []
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  form.code = ''
  form.name = ''
  form.growthMin = 0
  form.pointRate = 1
  form.sortNo = (rows.value.length + 1) * 10
  form.enabled = true
  drawerVisible.value = true
}

function openEdit(row: any) {
  editing.value = row as MemberLevel
  Object.assign(form, formOfLevel(row as MemberLevel))
  drawerVisible.value = true
}

async function submit() {
  if (saving.value) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  if (formErrors.value.length) {
    ElMessage.warning(formErrors.value[0])
    return
  }
  saving.value = true
  try {
    const body = levelPayload(form)
    if (editing.value) {
      await api.put(`/admin/member-levels/${editing.value.id}`, body)
      // 启停走独立接口：抽屉里动了开关就补一次，否则只改了门槛/倍率
      if ((editing.value.enabled === 1) !== form.enabled) {
        await api.put(`/admin/member-levels/${editing.value.id}/status`, {
          enabled: form.enabled ? 1 : 0,
        })
      }
      ElMessage.success('已保存；会员的等级按新门槛重新计算')
    } else {
      const id: any = await api.post('/admin/member-levels', body)
      if (!form.enabled && id) {
        await api.put(`/admin/member-levels/${id}/status`, { enabled: 0 })
      }
      ElMessage.success('已新增')
    }
    drawerVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggle(row: any) {
  const target = row.enabled === 1 ? 0 : 1
  if (target === 0) {
    await ElMessageBox.confirm(
      `停用「${row.name}」后这一档不再参与等级计算，档内会员会回落到下一档；已发放的积分不受影响。`,
      '停用等级',
      { type: 'warning', confirmButtonText: '停用', cancelButtonText: '取消' },
    )
  }
  toggling.value = row.code
  try {
    await api.put(`/admin/member-levels/${row.id}/status`, { enabled: target })
    row.enabled = target
    ElMessage.success(target === 1 ? '已启用' : '已停用')
  } finally {
    toggling.value = ''
  }
}

onMounted(load)
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
}
.level-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.legend {
  display: flex;
  gap: 16px;
  font-size: 12px;
  color: var(--yc-muted);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #d1d5db;
}
.dot.on {
  background: #10b981;
}
.ladder {
  display: flex;
  align-items: stretch;
  gap: 8px;
  flex-wrap: wrap;
}
.ladder-step {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 6px 12px;
  border-radius: 8px;
  background: linear-gradient(180deg, #f5f3ff, #ffffff);
  border: 1px solid #ede9fe;
  min-width: 128px;
}
.ladder-step small {
  font-size: 11px;
  color: #7c3aed;
}
.ladder-step.off {
  background: #f9fafb;
  border-color: #e5e7eb;
}
.ladder-step.off small,
.ladder-step.off strong {
  color: #9ca3af;
}
.table-body {
  padding: 4px 20px 20px;
}
.level-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rate {
  font-weight: 650;
  color: #6d28d9;
}
.strong {
  font-weight: 650;
  color: #111827;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.field-hint {
  width: 100%;
  margin: 4px 0 0;
  font-size: 11px;
  line-height: 1.5;
  color: #9ca3af;
}
.preview-card {
  margin: 8px 0 0;
  padding: 12px 14px;
  border-radius: 10px;
  background: #f9fafb;
  border: 1px dashed #e5e7eb;
}
.preview-title {
  font-size: 11px;
  color: #9ca3af;
  margin-bottom: 6px;
}
.preview-body {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #374151;
}
.preview-error {
  margin: 8px 0 0;
  font-size: 12px;
  color: #dc2626;
}
</style>
