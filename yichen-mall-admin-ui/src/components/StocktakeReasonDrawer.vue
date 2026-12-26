<template>
  <el-drawer
    :model-value="modelValue"
    title="差异原因字典"
    size="560px"
    destroy-on-close
    @update:model-value="onVisible"
  >
    <div v-loading="loading" class="drawer-body">
      <div class="dict-head">
        <div class="legend">
          <span class="legend-item"><i class="dot on" />启用 {{ enabledCount }} 项</span>
          <span class="legend-item"
            ><i class="dot off" />停用 {{ rows.length - enabledCount }} 项</span
          >
        </div>
        <el-button type="primary" size="small" :icon="Plus" @click="openCreate">新增原因</el-button>
      </div>

      <p class="dict-tip">
        盘点明细只存<strong>编码</strong>，名称取这里当前的值：改名会立刻反映到历史归因统计，
        所以字典<strong>只启停不删除</strong>；停用项不再出现在新归因的下拉里，历史行照旧按编码展示原名。
      </p>

      <el-table :data="rows" size="small" row-key="code" empty-text="还没有差异原因">
        <el-table-column label="编码" width="132">
          <template #default="{ row }">
            <span class="yc-mono strong">{{ row.code }}</span>
          </template>
        </el-table-column>
        <el-table-column label="名称" min-width="116">
          <template #default="{ row }">
            <div>{{ row.name }}</div>
            <div v-if="row.remark" class="sub-line muted">{{ row.remark }}</div>
          </template>
        </el-table-column>
        <el-table-column label="适用" width="72">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" :type="directionTagType(row.direction)">
              {{ row.directionLabel || directionLabelOf(row.direction) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="排序" width="58" align="center">
          <template #default="{ row }">
            <span class="muted">{{ row.sortNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="64">
          <template #default="{ row }">
            <el-switch
              :model-value="row.enabled === 1"
              :loading="toggling === row.id"
              @change="toggle(row as unknown as StocktakeReasonRow)"
            />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="60" align="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row as unknown as StocktakeReasonRow)"
              >编辑</el-button
            >
          </template>
        </el-table-column>
      </el-table>

      <div class="form-block">
        <div class="form-head">
          <h4>{{ editingId ? '编辑原因' : '新增原因' }}</h4>
          <span class="muted">
            {{ editingId ? '编码创建后不可改（改码等于历史统计换键）' : '保存时编码统一转大写' }}
          </span>
        </div>
        <el-form label-position="top" @submit.prevent>
          <div class="form-row">
            <el-form-item label="编码" class="grow">
              <el-input
                v-model="form.code"
                :disabled="!!editingId"
                maxlength="32"
                placeholder="如 LOST、PICK_ERROR"
              />
            </el-form-item>
            <el-form-item label="名称" class="grow">
              <el-input v-model="form.name" maxlength="16" placeholder="如 丢失/短少" />
            </el-form-item>
          </div>
          <el-form-item label="适用方向">
            <el-radio-group v-model="form.direction">
              <el-radio-button
                v-for="item in REASON_DIRECTIONS"
                :key="item.value"
                :value="item.value"
              >
                {{ item.label }}
              </el-radio-button>
            </el-radio-group>
            <div class="form-hint">{{ directionHint }}</div>
          </el-form-item>
          <div class="form-row">
            <el-form-item label="排序" class="narrow">
              <el-input-number
                v-model="form.sortNo"
                :min="0"
                :max="MAX_SORT_NO"
                :precision="0"
                :controls="false"
                placeholder="10"
                class="sort-input"
              />
            </el-form-item>
            <el-form-item label="备注" class="grow">
              <el-input v-model="form.remark" maxlength="255" placeholder="给运营看的说明，可空" />
            </el-form-item>
          </div>
        </el-form>
        <div class="form-actions">
          <el-button size="small" @click="resetForm">清空</el-button>
          <el-button size="small" type="primary" :loading="saving" @click="submit">
            {{ editingId ? '保存修改' : '新增' }}
          </el-button>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import {
  adminStocktakeReasonCreate,
  adminStocktakeReasonStatus,
  adminStocktakeReasonUpdate,
  adminStocktakeReasons,
  type StocktakeReasonRow,
} from '../api'
import {
  DIRECTION_BOTH,
  MAX_SORT_NO,
  REASON_DIRECTIONS,
  directionLabelOf,
  normalizeReasonCode,
  sortNoOrDefault,
  validateReasonCode,
  validateReasonName,
} from '../utils/stocktakeReason'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; changed: [] }>()

const rows = ref<StocktakeReasonRow[]>([])
const loading = ref(false)
const saving = ref(false)
const toggling = ref(0)
const editingId = ref(0)

const form = reactive({
  code: '',
  name: '',
  direction: DIRECTION_BOTH,
  sortNo: 10 as number,
  remark: '',
})

const enabledCount = computed(() => rows.value.filter(row => row.enabled === 1).length)
const directionHint = computed(
  () => REASON_DIRECTIONS.find(item => item.value === form.direction)?.hint ?? '',
)

function directionTagType(direction: number): 'success' | 'danger' | 'info' {
  if (direction === 1) return 'success'
  if (direction === 2) return 'danger'
  return 'info'
}

async function load() {
  loading.value = true
  try {
    rows.value = (await adminStocktakeReasons()) || []
  } catch (e) {
    rows.value = []
    ElMessage.error(e instanceof Error ? e.message : '加载原因字典失败')
  } finally {
    loading.value = false
  }
}

function resetForm() {
  editingId.value = 0
  form.code = ''
  form.name = ''
  form.direction = DIRECTION_BOTH
  form.sortNo = 10
  form.remark = ''
}

function openCreate() {
  resetForm()
}

function openEdit(row: StocktakeReasonRow) {
  editingId.value = row.id
  form.code = row.code
  form.name = row.name
  form.direction = row.direction || DIRECTION_BOTH
  form.sortNo = row.sortNo ?? 10
  form.remark = row.remark || ''
}

async function submit() {
  if (saving.value) return
  if (!editingId.value) {
    const codeError = validateReasonCode(form.code)
    if (codeError) {
      ElMessage.warning(codeError)
      return
    }
  }
  const nameError = validateReasonName(form.name)
  if (nameError) {
    ElMessage.warning(nameError)
    return
  }
  saving.value = true
  try {
    const body = {
      name: form.name.trim(),
      direction: form.direction,
      sortNo: sortNoOrDefault(form.sortNo),
      remark: form.remark.trim(),
    }
    if (editingId.value) {
      await adminStocktakeReasonUpdate(editingId.value, body)
      ElMessage.success('已保存，历史归因按新名称展示')
    } else {
      await adminStocktakeReasonCreate({ ...body, code: normalizeReasonCode(form.code) })
      ElMessage.success('已新增，启用后即可在归因下拉里选到')
    }
    await load()
    resetForm()
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggle(row: StocktakeReasonRow) {
  const next = row.enabled === 1 ? 0 : 1
  if (next === 0) {
    try {
      await ElMessageBox.confirm(
        `停用后新归因不能再选「${row.name}」，历史归因行仍按编码 ${row.code} 展示原名。`,
        '停用差异原因',
        { type: 'warning', confirmButtonText: '停用', cancelButtonText: '再想想' },
      )
    } catch {
      return
    }
  }
  toggling.value = row.id
  try {
    await adminStocktakeReasonStatus(row.id, next)
    await load()
    ElMessage.success(next === 1 ? `已启用「${row.name}」` : `已停用「${row.name}」`)
    emit('changed')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '启停失败')
  } finally {
    toggling.value = 0
  }
}

function onVisible(value: boolean) {
  emit('update:modelValue', value)
}

watch(
  () => props.modelValue,
  visible => {
    if (!visible) return
    resetForm()
    load()
  },
)
</script>

<style scoped>
.drawer-body {
  padding: 0 4px;
}
.dict-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.legend {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 12px;
  color: #6b7280;
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.legend .dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}
.dot.on {
  background: #059669;
}
.dot.off {
  background: #d1d5db;
}
.dict-tip {
  margin: 10px 0 12px;
  padding: 9px 11px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
  color: #6b7280;
  line-height: 1.6;
}
.sub-line {
  font-size: 11px;
  line-height: 1.5;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.form-block {
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed rgba(17, 24, 39, 0.1);
}
.form-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.form-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: #111827;
}
.form-row {
  display: flex;
  gap: 12px;
}
.grow {
  flex: 1;
  min-width: 0;
}
.narrow {
  width: 108px;
}
.sort-input {
  width: 100%;
}
.form-hint {
  font-size: 11px;
  color: #9ca3af;
  line-height: 1.5;
}
.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 4px;
}
</style>
