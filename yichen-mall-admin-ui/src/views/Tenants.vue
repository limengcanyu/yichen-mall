<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>店铺管理</h1>
        <p>
          多店铺相互独立：商品、订单、会员、优惠与主数据都按店铺隔离，子店铺用店铺编码登录。
          新店建好后点「初始化」一键铺基础主数据；到期店铺会自动停用，临期可在下方一键续期
        </p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建店铺</el-button>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head tenant-head">
        <div class="legend">
          <span class="legend-item"><i class="dot total" />共 {{ rows.length }} 家</span>
          <span class="legend-item"><i class="dot on" />启用 {{ stats.enabled }}</span>
          <span class="legend-item"><i class="dot off" />停用 {{ stats.disabled }}</span>
          <span class="legend-item"><i class="dot warn" />待初始化 {{ stats.uninitialized }}</span>
          <span class="legend-item"
            ><i class="dot expiring" />即将到期 {{ stats.expiring }}</span
          >
        </div>
        <div class="head-right">
          <el-input
            v-model="keyword"
            class="search-input"
            placeholder="店铺编码 / 名称"
            clearable
            :prefix-icon="Search"
            @keyup.enter="load"
            @clear="load"
          />
          <el-select
            v-model="filterStatus"
            placeholder="全部状态"
            clearable
            class="mini-select"
            @change="load"
          >
            <el-option label="仅启用" :value="1" />
            <el-option label="仅停用" :value="0" />
          </el-select>
          <el-button
            class="expiring-toggle"
            :type="filterExpiring ? 'warning' : 'default'"
            :plain="filterExpiring"
            @click="toggleExpiring"
          >
            仅看即将到期
          </el-button>
        </div>
      </div>

      <div class="table-body">
        <el-table
          v-loading="loading"
          :data="rows"
          row-key="id"
          :empty-text="emptyText"
        >
          <el-table-column label="店铺" min-width="220">
            <template #default="{ row }">
              <div class="shop-cell">
                <span class="shop-name">{{ row.name }}</span>
                <span class="yc-mono shop-code">{{ row.code }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="联系人" min-width="144">
            <template #default="{ row }">
              <div class="contact-cell">
                <span :class="{ muted: !row.contact }">{{ row.contact || '未填写' }}</span>
                <span class="muted">{{ row.phone || '—' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="120">
            <template #default="{ row }">
              <el-tag size="small" :type="statusMeta(row).type" effect="light">
                {{ statusMeta(row).label }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="主数据" min-width="126">
            <template #default="{ row }">
              <div class="seed-cell">
                <el-tag v-if="row.initialized" size="small" type="success" effect="plain">
                  已初始化
                </el-tag>
                <el-tag v-else size="small" type="warning" effect="plain">待初始化</el-tag>
                <el-button
                  v-if="!row.initialized"
                  link
                  type="primary"
                  :loading="bootstrapping === row.id"
                  @click="bootstrap(row)"
                >
                  初始化
                </el-button>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="到期" width="196">
            <template #default="{ row }">
              <div class="expire-cell">
                <span v-if="row.expireAt" :class="{ 'expired-text': row.expired }">
                  {{ dt(row.expireAt) }}
                </span>
                <span v-else class="muted">长期有效</span>
                <span v-if="row.expireAt" class="expire-left" :class="`tone-${expireMeta(row).tone}`">
                  {{ expireMeta(row).text }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="创建时间" width="140">
            <template #default="{ row }">
              <span class="muted">{{ dt(row.createdAt).slice(0, 16) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="186" align="right" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
              <el-button v-if="!row.platform" link type="warning" @click="openRenew(row)">
                续期
              </el-button>
              <el-button
                v-if="!row.platform"
                link
                :type="row.status === 1 ? 'danger' : 'success'"
                :loading="toggling === row.id"
                @click="toggleStatus(row)"
              >
                {{ row.status === 1 ? '停用' : '启用' }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-drawer v-model="drawerVisible" :title="editing ? '编辑店铺资料' : '新建店铺'" size="480px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px" @submit.prevent>
        <el-form-item label="店铺编码" prop="code">
          <el-input
            v-model="form.code"
            :disabled="!!editing"
            placeholder="如 shop02，登录时填写"
            maxlength="32"
            show-word-limit
          />
          <p class="field-hint">
            {{
              editing
                ? '编码是登录凭据与数据归属标识，创建后不可修改'
                : '字母 / 数字 / 下划线 / 连字符，2~32 位，保存时转小写；创建后不可改'
            }}
          </p>
        </el-form-item>
        <el-form-item label="店铺名称" prop="name">
          <el-input
            v-model="form.name"
            placeholder="买家可见的店铺名，如 易宸优选店"
            maxlength="64"
            show-word-limit
          />
        </el-form-item>
        <el-form-item label="联系人" prop="contact">
          <el-input v-model="form.contact" placeholder="选填" maxlength="32" />
        </el-form-item>
        <el-form-item label="联系电话" prop="phone">
          <el-input v-model="form.phone" placeholder="选填" maxlength="20" />
        </el-form-item>
        <el-form-item label="到期时间">
          <el-date-picker
            v-model="form.expireAt"
            type="datetime"
            placeholder="留空为长期有效"
            value-format="YYYY-MM-DD[T]HH:mm:ss"
            class="full-width"
          />
          <p class="field-hint">
            到期后店铺会自动停用（登录与买家选店立即被拒）；提前续期请用列表里的「续期」
          </p>
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="2"
            placeholder="选填，如 内测店铺"
            maxlength="255"
            show-word-limit
          />
        </el-form-item>

        <template v-if="!editing">
          <div class="form-section">店铺管理员（登录该店后台的账号）</div>
          <el-form-item label="账号" prop="adminUsername">
            <el-input v-model="form.adminUsername" placeholder="缺省 admin" maxlength="32" />
            <p class="field-hint">账号在店铺内唯一，不同店铺可以同名</p>
          </el-form-item>
          <el-form-item label="初始密码" prop="adminPassword">
            <el-input
              v-model="form.adminPassword"
              type="password"
              show-password
              placeholder="缺省 yichen123"
              maxlength="32"
            />
            <p class="field-hint">6~32 位；建议店铺首次登录后立即修改</p>
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="drawerVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">
          {{ editing ? '保存' : '创建店铺' }}
        </el-button>
      </template>
    </el-drawer>

    <el-drawer v-model="renewVisible" title="续期店铺" size="420px">
      <div class="renew-box">
        <div class="renew-shop">
          <span class="renew-name">{{ renewing?.name }}</span>
          <span class="yc-mono shop-code">{{ renewing?.code }}</span>
        </div>
        <p class="renew-current">
          当前到期：{{ renewing?.expireAt ? dt(renewing.expireAt) : '长期有效' }}
          <span v-if="renewing" class="expire-left" :class="`tone-${expireTone(renewing)}`">
            {{ expireLeftText(renewing) }}
          </span>
        </p>

        <div class="renew-presets">
          <el-button
            v-for="preset in RENEW_PRESETS"
            :key="preset"
            size="small"
            :type="renewForm.days === preset ? 'primary' : 'default'"
            @click="renewForm.days = preset"
          >
            {{ preset }} 天
          </el-button>
        </div>
        <el-form label-width="72px" @submit.prevent>
          <el-form-item label="续期天数">
            <el-input-number v-model="renewForm.days" :min="1" :max="RENEW_MAX_DAYS" :step="1" />
            <p v-if="renewError" class="field-hint err">{{ renewError }}</p>
            <p v-else class="field-hint">提前续期从原到期时间顺延，已过期则从此刻起算</p>
          </el-form-item>
          <el-form-item label="顺带启用">
            <el-switch v-model="renewForm.enable" />
            <p class="field-hint">
              开启后续期立即恢复经营；关闭时只延长到期时间，已停用的店仍需手动启用
            </p>
          </el-form-item>
        </el-form>

        <div class="renew-preview">
          <span class="muted">续期后到期</span>
          <b>{{ renewPreviewText || '—' }}</b>
        </div>
      </div>
      <template #footer>
        <el-button @click="renewVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="renewingSubmitting"
          :disabled="!!renewError"
          @click="submitRenew"
        >
          确认续期
        </el-button>
      </template>
    </el-drawer>

    <el-dialog v-model="resultVisible" title="初始化完成" width="460px">
      <div class="result-box">
        <p class="result-title">「{{ resultTenantName }}」本次新建</p>
        <ul v-if="createdLines.length" class="result-list">
          <li v-for="line in createdLines" :key="line">{{ line }}</li>
        </ul>
        <p v-else class="result-empty">没有新建项，基础主数据已存在</p>
        <p v-if="skippedLine" class="result-skip">已存在并跳过：{{ skippedLine }}</p>
        <p class="result-foot">
          共新增 {{ createdTotal }} 项。商品、优惠券、轮播图不在初始化范围内，请按需自行维护
        </p>
      </div>
      <template #footer>
        <el-button type="primary" @click="resultVisible = false">知道了</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  adminBootstrapTenant,
  adminCreateTenant,
  adminRenewTenant,
  adminTenantStatus,
  adminTenants,
  adminUpdateTenant,
} from '../api'
import {
  bootstrapCreatedLines,
  bootstrapCreatedTotal,
  bootstrapSkippedLine,
  expireLeftText,
  expireTone,
  normalizeTenantCodeInput,
  renewConfirmText,
  renewDaysError,
  renewPreview,
  tenantStatusMeta,
  RENEW_MAX_DAYS,
  RENEW_PRESETS,
  type BootstrapResult,
  type TenantItem,
} from '../utils/tenant'

const route = useRoute()
const router = useRouter()
const rows = ref<TenantItem[]>([])
const loading = ref(false)
const keyword = ref('')
const filterStatus = ref<number | undefined>(undefined)
/** 只看即将到期：走后端 expiring=true（阈值在服务端，前后端同一口径） */
const filterExpiring = ref(false)

/** 空态文案跟着筛选走：临期视图下说「没有临期店铺」比「还没建店」准确 */
const emptyText = computed(() => {
  if (filterExpiring.value) return '没有即将到期的店铺'
  if (keyword.value.trim()) return '没有匹配的店铺，换个关键词试试'
  if (filterStatus.value !== undefined) return '当前状态下没有店铺'
  return '还没有其他店铺，点右上角新建'
})

const stats = computed(() => ({
  // 平台自营恒为启用，统计只算子店铺，避免「启用 3」把平台店也算进去
  enabled: rows.value.filter(r => !r.platform && r.status === 1).length,
  disabled: rows.value.filter(r => !r.platform && r.status === 0).length,
  uninitialized: rows.value.filter(r => !r.initialized).length,
  expiring: rows.value.filter(r => r.expiringSoon).length,
}))

const drawerVisible = ref(false)
const editing = ref<TenantItem | null>(null)
const saving = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({
  code: '',
  name: '',
  contact: '',
  phone: '',
  expireAt: '',
  remark: '',
  adminUsername: 'admin',
  adminPassword: '',
})

const rules: FormRules = {
  code: [
    { required: true, message: '请填写店铺编码', trigger: 'blur' },
    {
      pattern: /^[A-Za-z0-9_-]{2,32}$/,
      message: '只能包含字母、数字、下划线与连字符，2~32 位',
      trigger: 'blur',
    },
  ],
  name: [{ required: true, message: '请填写店铺名称', trigger: 'blur' }],
  adminPassword: [
    {
      validator: (_rule, value: string, callback) => {
        if (!value || (value.length >= 6 && value.length <= 32)) {
          callback()
          return
        }
        callback(new Error('管理员密码需 6~32 位'))
      },
      trigger: 'blur',
    },
  ],
}

const bootstrapping = ref<number | null>(null)
const toggling = ref<number | null>(null)
const resultVisible = ref(false)
const resultTenantName = ref('')
const bootstrapResult = ref<BootstrapResult | null>(null)

const createdLines = computed(() => bootstrapCreatedLines(bootstrapResult.value))
const createdTotal = computed(() => bootstrapCreatedTotal(bootstrapResult.value))
const skippedLine = computed(() => bootstrapSkippedLine(bootstrapResult.value))

// el-table 插槽给的是 DefaultRow，页面里按 TenantItem 用，函数统一收 any 避免逐处断言
function statusMeta(row: any) {
  return tenantStatusMeta(row)
}

function expireMeta(row: any): { text: string; tone: string } {
  return { text: expireLeftText(row), tone: expireTone(row) }
}

function dt(v: unknown) {
  if (!v) return '—'
  return String(v).replace('T', ' ')
}

async function load() {
  loading.value = true
  try {
    rows.value = await adminTenants({
      keyword: keyword.value.trim() || undefined,
      status: filterStatus.value,
      expiring: filterExpiring.value ? true : undefined,
    })
  } catch {
    // 错误提示由 api 拦截器统一弹出
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.code = ''
  form.name = ''
  form.contact = ''
  form.phone = ''
  form.expireAt = ''
  form.remark = ''
  form.adminUsername = 'admin'
  form.adminPassword = ''
}

function openCreate() {
  editing.value = null
  resetForm()
  drawerVisible.value = true
  formRef.value?.clearValidate()
}

function openEdit(row: any) {
  editing.value = row
  form.code = row.code
  form.name = row.name
  form.contact = row.contact || ''
  form.phone = row.phone || ''
  form.expireAt = row.expireAt ? String(row.expireAt).replace(' ', 'T') : ''
  form.remark = row.remark || ''
  drawerVisible.value = true
  formRef.value?.clearValidate()
}

async function submit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const base = {
      name: form.name.trim(),
      contact: form.contact.trim() || undefined,
      phone: form.phone.trim() || undefined,
      expireAt: form.expireAt || null,
      remark: form.remark.trim() || undefined,
    }
    if (editing.value) {
      await adminUpdateTenant(editing.value.id, base)
      ElMessage.success('店铺资料已更新')
    } else {
      const created = await adminCreateTenant({
        code: normalizeTenantCodeInput(form.code),
        ...base,
        adminUsername: form.adminUsername.trim() || undefined,
        adminPassword: form.adminPassword || undefined,
      })
      ElMessage.success(`店铺「${created.name}」已创建，建议立即初始化基础主数据`)
    }
    drawerVisible.value = false
    await load()
  } catch {
    // 错误提示由 api 拦截器统一弹出
  } finally {
    saving.value = false
  }
}

function toggleExpiring() {
  filterExpiring.value = !filterExpiring.value
  // 同步到地址栏，从店铺运营页跳过来时刷新不丢筛选
  router.replace({ query: { ...route.query, expiring: filterExpiring.value ? 'true' : undefined } })
  load()
}

const renewVisible = ref(false)
const renewing = ref<TenantItem | null>(null)
const renewingSubmitting = ref(false)
const renewForm = reactive({ days: 30, enable: false })
const renewError = computed(() => renewDaysError(renewForm.days))
const renewPreviewText = computed(() =>
  renewPreview(renewing.value?.expireAt, renewForm.days),
)

function openRenew(row: any) {
  renewing.value = row
  renewForm.days = 30
  // 已停用或已过期的店，续期目的通常是恢复经营，默认顺手勾上启用
  renewForm.enable = row.status !== 1 || row.expired === true
  renewVisible.value = true
}

async function submitRenew() {
  if (!renewing.value || renewError.value) return
  renewingSubmitting.value = true
  try {
    const updated = await adminRenewTenant(renewing.value.id, {
      days: renewForm.days,
      enable: renewForm.enable,
    })
    ElMessage.success(
      renewConfirmText(updated.name, renewForm.days, renewForm.enable).replace('将为', '已为'),
    )
    renewVisible.value = false
    await load()
  } catch {
    // 错误提示由 api 拦截器统一弹出
  } finally {
    renewingSubmitting.value = false
  }
}

async function bootstrap(row: any) {
  const confirmed = await ElMessageBox.confirm(
    `将为「${row.name}」播种商品分类、运费规则、会员等级、签到规则、评价奖励、售后原因与满减活动；已存在的类别自动跳过，可重复执行。`,
    '初始化店铺主数据',
    { type: 'info', confirmButtonText: '立即初始化', cancelButtonText: '取消' },
  )
    .then(() => true)
    .catch(() => false)
  if (!confirmed) return
  bootstrapping.value = row.id
  try {
    const result = await adminBootstrapTenant(row.id)
    bootstrapResult.value = result
    resultTenantName.value = row.name
    resultVisible.value = true
    await load()
  } catch {
    // 错误提示由 api 拦截器统一弹出
  } finally {
    bootstrapping.value = null
  }
}

async function toggleStatus(row: any) {
  const target = row.status === 1 ? 0 : 1
  if (target === 0) {
    const confirmed = await ElMessageBox.confirm(
      `停用「${row.name}」后该店无法再登录（已登录的令牌按 2 小时有效期自然过期），已有数据保留。`,
      '停用店铺',
      { type: 'warning', confirmButtonText: '停用', cancelButtonText: '取消' },
    )
      .then(() => true)
      .catch(() => false)
    if (!confirmed) return
  }
  toggling.value = row.id
  try {
    await adminTenantStatus(row.id, target)
    ElMessage.success(target === 1 ? '已启用' : '已停用')
    await load()
  } catch {
    // 错误提示由 api 拦截器统一弹出
  } finally {
    toggling.value = null
  }
}

onMounted(() => {
  // 店铺运营页「即将到期店铺」卡会带 ?expiring=true 直达，直接落到临期视图
  const q = route.query.expiring
  if (q === 'true' || q === '1') filterExpiring.value = true
  load()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
}
.tenant-head {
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
  flex-wrap: wrap;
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
.dot.total {
  background: #6366f1;
}
.dot.on {
  background: #10b981;
}
.dot.warn {
  background: #f59e0b;
}
.dot.expiring {
  background: #f97316;
}
.expiring-toggle {
  height: 32px;
}
.head-right {
  display: flex;
  gap: 10px;
}
.search-input {
  width: 220px;
}
.mini-select {
  width: 120px;
}
.table-body {
  padding: 4px 20px 20px;
}
.shop-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.shop-name {
  font-weight: 650;
  color: #111827;
}
.shop-code {
  font-size: 11px;
  color: #6b7280;
  background: #f3f4f6;
  border-radius: 5px;
  padding: 1px 6px;
}
.contact-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 13px;
}
.seed-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.expired-text {
  color: #d97706;
}
.expire-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 13px;
}
.expire-left {
  font-size: 11px;
}
.expire-left.tone-muted {
  color: #9ca3af;
}
.expire-left.tone-warn {
  color: #d97706;
  font-weight: 600;
}
.expire-left.tone-danger {
  color: #dc2626;
  font-weight: 600;
}
.renew-box {
  font-size: 13px;
}
.renew-shop {
  display: flex;
  align-items: center;
  gap: 8px;
}
.renew-name {
  font-size: 15px;
  font-weight: 700;
  color: #111827;
}
.renew-current {
  margin: 6px 0 16px;
  font-size: 12px;
  color: #6b7280;
}
.renew-presets {
  display: flex;
  gap: 8px;
  margin-bottom: 14px;
}
.renew-preview {
  margin-top: 8px;
  padding: 12px 14px;
  background: #f9fafb;
  border: 1px dashed #e5e7eb;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.field-hint.err {
  color: #dc2626;
}
.full-width {
  width: 100%;
}
.form-section {
  margin: 6px 0 14px;
  padding-top: 14px;
  border-top: 1px dashed #e5e7eb;
  font-size: 12px;
  font-weight: 650;
  color: #6b7280;
}
.field-hint {
  width: 100%;
  margin: 4px 0 0;
  font-size: 11px;
  line-height: 1.5;
  color: #9ca3af;
}
.result-box {
  font-size: 13px;
}
.result-title {
  margin: 0 0 10px;
  font-weight: 650;
  color: #111827;
}
.result-list {
  margin: 0 0 12px;
  padding-left: 18px;
  color: #374151;
  line-height: 1.9;
}
.result-empty {
  margin: 0 0 12px;
  color: #9ca3af;
}
.result-skip {
  margin: 0 0 10px;
  font-size: 12px;
  color: #6b7280;
}
.result-foot {
  margin: 0;
  padding-top: 10px;
  border-top: 1px dashed #e5e7eb;
  font-size: 12px;
  color: #9ca3af;
}
</style>
