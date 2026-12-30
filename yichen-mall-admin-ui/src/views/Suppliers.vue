<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>供应商</h1>
        <p>
          只做「向谁买」的主数据：一个 SKU 挂一个主供应商，生成补货单时按供应商自动拆单。
          供应商只启停不删除，历史补货单保留生成时的名称快照
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新增供应商</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head supplier-head">
        <div class="legend">
          <span class="legend-item"><i class="dot on" />启用 {{ enabledCount }} 家</span>
          <span class="legend-item"><i class="dot off" />停用 {{ total - enabledCount }} 家</span>
        </div>
        <div class="head-right">
          <el-select
            v-model="filterStatus"
            placeholder="全部状态"
            clearable
            class="mini-select"
            @change="reload"
          >
            <el-option label="仅启用" :value="1" />
            <el-option label="仅停用" :value="0" />
          </el-select>
          <el-input
            v-model="keyword"
            placeholder="编码 / 名称 / 联系人"
            clearable
            class="search-input"
            @keyup.enter="reload"
            @clear="reload"
          >
            <template #append>
              <el-button :icon="Search" @click="reload" />
            </template>
          </el-input>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="id"
          empty-text="还没有供应商，点右上角新增"
        >
          <el-table-column label="编码" width="104">
            <template #default="{ row }"
              ><span class="yc-mono strong">{{ row.code || '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="供应商名称" min-width="132">
            <template #default="{ row }">
              <span class="strong">{{ row.name }}</span>
              <div v-if="row.remark" class="sub-line muted">{{ row.remark }}</div>
            </template>
          </el-table-column>
          <el-table-column label="联系人 · 电话" min-width="124">
            <template #default="{ row }">
              <div>{{ row.contact || '—' }}</div>
              <div v-if="row.phone" class="sub-line muted yc-mono">{{ row.phone }}</div>
            </template>
          </el-table-column>
          <el-table-column label="地址" min-width="128" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="muted">{{ row.address || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="账期" width="80">
            <template #default="{ row }">
              <span :class="{ muted: !row.paymentDays }">{{
                row.paymentDays === 0 ? '现结' : `${row.paymentDays ?? 30} 天`
              }}</span>
            </template>
          </el-table-column>
          <el-table-column label="见票付款" width="92">
            <template #default="{ row }">
              <el-tag
                size="small"
                :type="row.payRequiresInvoice ? 'warning' : 'info'"
                effect="plain"
              >
                {{ row.payRequiresInvoice ? '开启' : '关闭' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="关联 SKU" width="86" align="right">
            <template #default="{ row }">
              <button
                v-if="row.skuCount"
                type="button"
                class="link"
                @click="gotoProducts(row as SupplierRow)"
              >
                {{ row.skuCount }} 个
              </button>
              <span v-else class="muted">0 个</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="84">
            <template #default="{ row }">
              <el-switch
                :model-value="row.status === 1"
                :loading="toggling === row.id"
                @change="toggle(row as SupplierRow)"
              />
            </template>
          </el-table-column>
          <el-table-column label="更新时间" width="112">
            <template #default="{ row }"
              ><span class="muted">{{ dt(row.updatedAt) }}</span></template
            >
          </el-table-column>
          <el-table-column label="操作" width="84" align="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row as SupplierRow)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="pager">
          <el-pagination
            v-model:current-page="pageNo"
            :page-size="PAGE_SIZE"
            :total="total"
            layout="prev, pager, next, total"
            background
            @current-change="load"
          />
        </div>
      </div>
    </div>

    <el-drawer v-model="drawerVisible" :title="editing ? '编辑供应商' : '新增供应商'" size="460px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px" @submit.prevent>
        <el-form-item label="编码" prop="code">
          <el-input
            v-model="form.code"
            :disabled="!!editing"
            placeholder="留空自动生成 SUP0001"
            maxlength="32"
            show-word-limit
          />
          <p class="field-hint">
            {{
              editing
                ? '编码创建后不可修改（订单、补货单都靠它认人）'
                : '留空由系统生成 SUP+编号；手填 2~32 位字母/数字/下划线/中划线，不能占 SUP+数字 号段'
            }}
          </p>
        </el-form-item>
        <el-form-item label="名称" prop="name">
          <el-input
            v-model="form.name"
            placeholder="如 华东数码供应链"
            maxlength="64"
            show-word-limit
          />
          <p class="field-hint">同店不可重名；停用后仍显示在历史补货单上</p>
        </el-form-item>
        <el-form-item label="联系人" prop="contact">
          <el-input v-model="form.contact" placeholder="选填" maxlength="32" />
        </el-form-item>
        <el-form-item label="电话" prop="phone">
          <el-input v-model="form.phone" placeholder="选填，如 021-60000000" maxlength="20" />
        </el-form-item>
        <el-form-item label="地址" prop="address">
          <el-input v-model="form.address" placeholder="选填" maxlength="256" show-word-limit />
        </el-form-item>
        <el-form-item label="账期" prop="paymentDays">
          <el-input-number
            v-model="form.paymentDays"
            :min="0"
            :max="365"
            :step="1"
            :precision="0"
          />
          <span class="form-tip">天；0 = 现结。到货时快照进到货单，之后改这里不回刷历史到货单</span>
        </el-form-item>
        <el-form-item label="见票付款" prop="payRequiresInvoice">
          <el-switch v-model="form.payRequiresInvoice" />
          <span class="form-tip">
            开启后，付款登记只能冲销已开票（不含税）的金额；票没到就付不出去
          </span>
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="2"
            placeholder="选填，如 结账周期、起订门槛"
            maxlength="200"
            show-word-limit
          />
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
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  adminSupplierCreate,
  adminSupplierStatus,
  adminSupplierUpdate,
  adminSuppliers,
  type SupplierRow,
} from '../api'
import { normalizeSupplierCode, validateSupplierCode } from '../utils/supplier'

const PAGE_SIZE = 10
const router = useRouter()

const rows = ref<SupplierRow[]>([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const toggling = ref(0)
const drawerVisible = ref(false)
const editing = ref<SupplierRow | null>(null)
const formRef = ref<FormInstance>()
const keyword = ref('')
const filterStatus = ref<number | undefined>()
const pageNo = ref(1)

const form = reactive({
  code: '',
  name: '',
  contact: '',
  phone: '',
  address: '',
  /** 账期天数（M71）：0 = 现结，不填按 30 天 */
  paymentDays: 30 as number | undefined,
  /** 见票付款（M79）：开启后付款登记只能冲销已开票金额 */
  payRequiresInvoice: false,
  remark: '',
})

const rules: FormRules = {
  code: [
    {
      validator: (_rule, value: string, callback) => {
        const message = validateSupplierCode(value)
        if (message) callback(new Error(message))
        else callback()
      },
      trigger: 'blur',
    },
  ],
  name: [{ required: true, message: '请填写供应商名称', trigger: 'blur' }],
  phone: [
    {
      pattern: /^[0-9+\- ]{5,20}$/,
      message: '只能是 5~20 位数字、+、中划线或空格',
      trigger: 'blur',
    },
  ],
}

const enabledCount = computed(() => rows.value.filter(r => r.status === 1).length)

function dt(v: unknown) {
  if (!v) return '—'
  return String(v).replace('T', ' ')
}

async function load() {
  loading.value = true
  try {
    const data = await adminSuppliers({
      keyword: keyword.value.trim() || undefined,
      status: filterStatus.value,
      pageNo: pageNo.value,
      pageSize: PAGE_SIZE,
    })
    rows.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function reload() {
  pageNo.value = 1
  return load()
}

function openCreate() {
  editing.value = null
  form.code = ''
  form.name = ''
  form.contact = ''
  form.phone = ''
  form.address = ''
  form.paymentDays = 30
  form.payRequiresInvoice = false
  form.remark = ''
  drawerVisible.value = true
}

function openEdit(row: SupplierRow) {
  editing.value = row
  form.code = row.code || ''
  form.name = row.name
  form.contact = row.contact || ''
  form.phone = row.phone || ''
  form.address = row.address || ''
  form.paymentDays = row.paymentDays ?? 30
  form.payRequiresInvoice = row.payRequiresInvoice === true
  form.remark = row.remark || ''
  drawerVisible.value = true
}

async function submit() {
  if (saving.value) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const body = {
      name: form.name.trim(),
      contact: form.contact.trim() || undefined,
      phone: form.phone.trim() || undefined,
      address: form.address.trim() || undefined,
      paymentDays:
        form.paymentDays === undefined || form.paymentDays === null ? undefined : form.paymentDays,
      payRequiresInvoice: form.payRequiresInvoice,
      remark: form.remark.trim() || undefined,
    }
    if (editing.value) {
      await adminSupplierUpdate(editing.value.id, body)
      ElMessage.success('已保存；历史补货单仍显示生成时的名称')
    } else {
      await adminSupplierCreate({ ...body, code: normalizeSupplierCode(form.code) || undefined })
      ElMessage.success('已新增')
    }
    drawerVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggle(row: SupplierRow) {
  const target = row.status === 1 ? 0 : 1
  if (target === 0) {
    await ElMessageBox.confirm(
      `停用「${row.name}」后不会再出现在商品的主供应商下拉首选里，已挂的 ${row.skuCount} 个 SKU 与历史补货单不受影响，补货仍会照常生成。`,
      '停用供应商',
      { type: 'warning', confirmButtonText: '停用', cancelButtonText: '取消' },
    )
  }
  toggling.value = row.id
  try {
    await adminSupplierStatus(row.id, target)
    row.status = target
    ElMessage.success(target === 1 ? '已启用' : '已停用')
  } finally {
    toggling.value = 0
  }
}

/** 关联 SKU 数点进去就是商品页按编码搜不到，只能按 id 找；这里给个提示更稳。 */
function gotoProducts(row: SupplierRow) {
  ElMessage.info(`「${row.name}」关联 ${row.skuCount} 个 SKU，可到「商品管理」按主供应商核对`)
  router.push({ path: '/products' })
}

onMounted(load)
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
}
.supplier-head {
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
.search-input {
  width: 240px;
}
.table-body {
  padding: 4px 20px 20px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 14px;
}
.strong {
  font-weight: 650;
  color: #111827;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.sub-line {
  font-size: 12px;
  line-height: 1.5;
}
.link {
  border: none;
  background: none;
  padding: 0;
  color: var(--el-color-primary);
  cursor: pointer;
  font-size: 12px;
}
.field-hint {
  width: 100%;
  margin: 4px 0 0;
  font-size: 11px;
  line-height: 1.5;
  color: #9ca3af;
}
.form-tip {
  margin-left: 8px;
  font-size: 12px;
  color: #94a3b8;
}
</style>
