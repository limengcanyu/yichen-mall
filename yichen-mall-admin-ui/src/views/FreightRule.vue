<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>运费规则</h1>
        <p>单店一条生效规则：商品额满门槛包邮，未满收基础运费；下单即快照，改规则不影响历史订单</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Check" :loading="saving" @click="save">保存规则</el-button>
      </div>
    </div>

    <div class="freight-grid">
      <div class="yc-card">
        <div class="yc-card-head">
          <h3>规则配置</h3>
          <span class="head-note">{{ enabledText(rule?.enabled) }}</span>
        </div>
        <div class="form-body">
          <el-form ref="formRef" :model="form" :rules="rules" label-width="112px">
            <el-form-item label="规则名称" prop="name">
              <el-input v-model="form.name" maxlength="32" show-word-limit placeholder="默认运费" />
              <p class="hint">仅后台可见，用于区分不同时期的运费口径</p>
            </el-form-item>
            <el-form-item label="包邮门槛" prop="freeThreshold">
              <el-input-number
                v-model="form.freeThreshold"
                :min="0"
                :max="99999"
                :precision="2"
                :step="10"
                controls-position="right"
                style="width: 220px"
              />
              <span class="unit">元</span>
              <p class="hint">商品金额（不含优惠、不含运费）达到该值免运费；填 0 表示永久包邮</p>
            </el-form-item>
            <el-form-item label="基础运费" prop="baseFee">
              <el-input-number
                v-model="form.baseFee"
                :min="0"
                :max="999.99"
                :precision="2"
                :step="1"
                controls-position="right"
                style="width: 220px"
              />
              <span class="unit">元</span>
              <p class="hint">未达门槛时收取；填 0 表示全店免运费</p>
            </el-form-item>
            <el-form-item label="启用规则">
              <div class="switch-line">
                <el-switch v-model="form.enabled" />
                <span class="switch-state" :class="{ off: !form.enabled }">{{
                  form.enabled ? '启用中' : '已停用'
                }}</span>
              </div>
              <p class="hint">停用后全店免运费（不会退回成「收原价」），随时可重新启用</p>
            </el-form-item>
          </el-form>
        </div>
      </div>

      <div class="yc-card preview-card">
        <div class="yc-card-head">
          <h3>买家看到的样子</h3>
          <span class="head-note">结算页与订单详情的口径</span>
        </div>
        <div class="preview-body">
          <div class="preview-text" :class="{ off: !form.enabled }">
            <el-icon><Van /></el-icon>
            <strong>{{ previewTextOf(form) }}</strong>
          </div>
          <el-table :data="sampleRows(form)" class="sample-table" size="small">
            <el-table-column label="商品金额" width="120">
              <template #default="{ row }">¥{{ formatAmount(row.amount) }}</template>
            </el-table-column>
            <el-table-column label="运费" width="110">
              <template #default="{ row }">
                <span class="yc-mono">¥{{ formatAmount(row.freight) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="结算提示">
              <template #default="{ row }">
                <span class="tag-pill" :class="{ free: row.free }">{{ row.tag }}</span>
              </template>
            </el-table-column>
          </el-table>
          <div class="preview-note">
            <p>· 优惠券门槛按商品金额判定，运费不参与，也不会被折扣券折掉</p>
            <p>· 部分退款、退货退款与换货都不退运费；整单退款时运费随货一并退回</p>
            <p>· 保存只影响之后的新订单，已下单的运费是下单快照</p>
          </div>
        </div>
      </div>
    </div>

    <div v-if="rule" class="yc-card meta-card">
      <div class="yc-card-head">
        <h3>当前规则</h3>
        <span class="head-note">最近更新 {{ rule.updatedAt || '-' }}</span>
      </div>
      <el-descriptions :column="4" border>
        <el-descriptions-item label="名称">{{ rule.name }}</el-descriptions-item>
        <el-descriptions-item label="包邮门槛">
          {{ rule.permanentFree ? '永久包邮' : `¥${formatAmount(rule.freeThreshold)}` }}
        </el-descriptions-item>
        <el-descriptions-item label="基础运费">¥{{ formatAmount(rule.baseFee) }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ enabledText(rule.enabled) }}</el-descriptions-item>
      </el-descriptions>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Check, Refresh, Van } from '@element-plus/icons-vue'
import { api } from '../api'
import { formatAmount } from '../utils/money'
import {
  enabledText,
  formFromRule,
  previewTextOf,
  sampleRows,
  toPayload,
  type FreightForm,
  type FreightRule,
} from '../utils/freight'

const loading = ref(false)
const saving = ref(false)
const rule = ref<FreightRule | null>(null)
const formRef = ref<FormInstance>()
const form = reactive<FreightForm>(formFromRule(null))

const rules: FormRules = {
  name: [
    { required: true, message: '请填写规则名称', trigger: 'blur' },
    { max: 32, message: '规则名称最多 32 字', trigger: 'blur' },
  ],
  freeThreshold: [{ required: true, message: '请填写包邮门槛', trigger: 'change' }],
  baseFee: [{ required: true, message: '请填写基础运费', trigger: 'change' }],
}

async function load() {
  loading.value = true
  try {
    const data = (await api.get('/admin/freight-rule')) as unknown as FreightRule | null
    rule.value = data
    Object.assign(form, formFromRule(data))
  } finally {
    loading.value = false
  }
}

async function save() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  const payload = toPayload(form)
  const confirmed = await ElMessageBox.confirm(
    `保存后新订单按「${previewTextOf(form)}」计运费，已下单订单的运费不变。确认保存？`,
    '保存运费规则',
    { confirmButtonText: '确认保存', cancelButtonText: '再看看' },
  )
    .then(() => true)
    .catch(() => false)
  if (!confirmed) return
  saving.value = true
  try {
    const data = (await api.put('/admin/freight-rule', payload)) as unknown as FreightRule
    rule.value = data
    Object.assign(form, formFromRule(data))
    ElMessage.success('运费规则已保存')
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.freight-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr);
  gap: 16px;
  margin-bottom: 16px;
}

@media (max-width: 1100px) {
  .freight-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.form-body {
  padding: 20px 22px 6px;
}

.hint {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--yc-text-muted, #909399);
  line-height: 1.6;
}

.unit {
  margin-left: 8px;
  color: var(--yc-text-muted, #909399);
}

.switch-line {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
}

.switch-state {
  font-size: 13px;
  color: #6d28d9;
  font-weight: 600;
}

.switch-state.off {
  color: #909399;
  font-weight: 500;
}

.preview-body {
  padding: 18px 20px 20px;
}

.preview-text {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 14px 16px;
  border-radius: 10px;
  background: linear-gradient(135deg, rgba(109, 40, 217, 0.08), rgba(109, 40, 217, 0.02));
  border: 1px solid rgba(109, 40, 217, 0.18);
  color: #4c1d95;
  margin-bottom: 14px;
}

.preview-text.off {
  background: #f5f5f5;
  border-color: #e4e7ed;
  color: #909399;
}

.sample-table {
  margin-bottom: 12px;
}

.tag-pill {
  display: inline-block;
  padding: 1px 10px;
  border-radius: 999px;
  font-size: 12px;
  background: rgba(245, 158, 11, 0.12);
  color: #b45309;
}

.tag-pill.free {
  background: rgba(16, 185, 129, 0.12);
  color: #047857;
}

.preview-note p {
  margin: 4px 0;
  font-size: 12px;
  color: var(--yc-text-muted, #909399);
  line-height: 1.7;
}

.meta-card {
  padding-bottom: 16px;
}
</style>
