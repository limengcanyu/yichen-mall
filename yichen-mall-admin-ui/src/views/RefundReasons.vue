<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>售后原因</h1>
        <p>
          买家申请售后时的下拉项。字典只启停不删除：历史单据保留申请当时的名称快照，
          改名不影响已经提交的售后单
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新增原因</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head reason-head">
        <div class="legend">
          <span class="legend-item"><i class="dot on" />启用 {{ enabledCount }} 项</span>
          <span class="legend-item"
            ><i class="dot off" />停用 {{ rows.length - enabledCount }} 项</span
          >
        </div>
        <div class="head-right">
          <el-select v-model="filterEnabled" placeholder="全部状态" clearable class="mini-select">
            <el-option label="仅启用" :value="1" />
            <el-option label="仅停用" :value="0" />
          </el-select>
          <el-select v-model="filterType" placeholder="全部适用类型" clearable class="type-select">
            <el-option label="仅退款" :value="1" />
            <el-option label="退货退款" :value="2" />
            <el-option label="换货" :value="3" />
          </el-select>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="code"
          empty-text="还没有售后原因，点右上角新增"
        >
          <el-table-column label="编码" width="190">
            <template #default="{ row }"
              ><span class="yc-mono strong">{{ row.code }}</span></template
            >
          </el-table-column>
          <el-table-column prop="name" label="名称（买家可见）" min-width="200" />
          <el-table-column label="适用范围" min-width="190">
            <template #default="{ row }">
              <div class="scope-tags">
                <el-tag
                  v-for="label in scopeLabels(row.typeScope)"
                  :key="label"
                  size="small"
                  effect="plain"
                  :type="tagTypeOf(label)"
                  >{{ label }}</el-tag
                >
              </div>
            </template>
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
          <el-table-column label="更新时间" width="160">
            <template #default="{ row }"
              ><span class="muted">{{ dt(row.updatedAt) }}</span></template
            >
          </el-table-column>
          <el-table-column label="操作" width="90" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer
      v-model="drawerVisible"
      :title="editing ? '编辑售后原因' : '新增售后原因'"
      size="460px"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px" @submit.prevent>
        <el-form-item label="编码" prop="code">
          <el-input
            v-model="form.code"
            placeholder="如 QUALITY_ISSUE，保存时统一转大写"
            maxlength="32"
            show-word-limit
          />
          <p class="field-hint">大写字母 / 数字 / 下划线，2~32 位；买家端不展示</p>
        </el-form-item>
        <el-form-item label="名称" prop="name">
          <el-input
            v-model="form.name"
            placeholder="买家看到的原因，如 质量问题（破损 / 瑕疵）"
            maxlength="50"
            show-word-limit
          />
        </el-form-item>
        <el-form-item label="适用范围" prop="scopes">
          <el-checkbox-group v-model="form.scopes">
            <el-checkbox :value="1">仅退款</el-checkbox>
            <el-checkbox :value="2">退货退款</el-checkbox>
            <el-checkbox :value="4">换货</el-checkbox>
          </el-checkbox-group>
          <p class="field-hint">至少选一项；未发货只能仅退款，质量问题类通常只给退货退款 / 换货</p>
        </el-form-item>
        <el-form-item label="排序" prop="sortNo">
          <el-input-number
            v-model="form.sortNo"
            :min="0"
            :max="999"
            :step="10"
            controls-position="right"
          />
          <p class="field-hint">越小越靠前，默认 999 排在最后</p>
        </el-form-item>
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
import { scopeLabels } from '../utils/refundReason'

const rows = ref<any[]>([])
const loading = ref(false)
const saving = ref(false)
const toggling = ref('')
const drawerVisible = ref(false)
const editing = ref<any>(null)
const formRef = ref<FormInstance>()
const filterEnabled = ref<number | undefined>()
const filterType = ref<number | undefined>()

const form = reactive({
  code: '',
  name: '',
  scopes: [1] as number[],
  sortNo: 999,
})

const rules: FormRules = {
  code: [
    { required: true, message: '请填写编码', trigger: 'blur' },
    {
      pattern: /^[A-Za-z0-9_]{2,32}$/,
      message: '只能是 2~32 位字母、数字或下划线',
      trigger: 'blur',
    },
  ],
  name: [{ required: true, message: '请填写名称', trigger: 'blur' }],
  scopes: [
    {
      validator: (_rule, value: number[], callback) => {
        if (!Array.isArray(value) || value.length === 0) {
          callback(new Error('至少选一项适用范围'))
          return
        }
        callback()
      },
      trigger: 'change',
    },
  ],
}

const enabledCount = computed(() => rows.value.filter(r => r.enabled === 1).length)

function tagTypeOf(label: string) {
  if (label === '仅退款') return 'info'
  if (label === '退货退款') return 'warning'
  return 'success'
}

function dt(v: unknown) {
  if (!v) return '—'
  return String(v).replace('T', ' ')
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/refund-reasons', {
      params: { enabled: filterEnabled.value, type: filterType.value },
    })
    rows.value = Array.isArray(data) ? data : []
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  form.code = ''
  form.name = ''
  form.scopes = [1]
  form.sortNo = 999
  drawerVisible.value = true
}

function openEdit(row: any) {
  editing.value = row
  form.code = row.code
  form.name = row.name
  form.scopes = [1, 2, 4].filter(bit => (Number(row.typeScope) & bit) !== 0)
  form.sortNo = Number(row.sortNo ?? 999)
  drawerVisible.value = true
}

async function submit() {
  if (saving.value) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const body = {
      code: form.code.trim(),
      name: form.name.trim(),
      typeScope: form.scopes.reduce((sum, bit) => sum + bit, 0),
      sortNo: form.sortNo,
    }
    if (editing.value) {
      await api.put(`/admin/refund-reasons/${editing.value.id}`, body)
      ElMessage.success('已保存；历史售后单仍显示申请当时的名称')
    } else {
      await api.post('/admin/refund-reasons', body)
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
      `停用「${row.name}」后买家申请售后时看不到它，历史售后单不受影响。`,
      '停用售后原因',
      { type: 'warning', confirmButtonText: '停用', cancelButtonText: '取消' },
    )
  }
  toggling.value = row.code
  try {
    await api.put(`/admin/refund-reasons/${row.id}/status`, { enabled: target })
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
.reason-head {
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
.head-right {
  display: flex;
  gap: 10px;
}
.mini-select {
  width: 120px;
}
.type-select {
  width: 150px;
}
.table-body {
  padding: 4px 20px 20px;
}
.scope-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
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
</style>
