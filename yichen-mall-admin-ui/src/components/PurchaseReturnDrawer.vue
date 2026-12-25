<template>
  <el-drawer
    v-model="visible"
    title="申请退货（拒收件退供应商）"
    size="560px"
    destroy-on-close
    @closed="reset"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="created">
        <div class="result-card">
          <div class="result-icon">✓</div>
          <div class="result-main">
            <div class="result-title">退货单已建立</div>
            <div class="result-no yc-mono">{{ created.returnNo }}</div>
            <div class="result-sub">
              共 {{ created.totalQty }} 件 · {{ created.statusLabel }}。
              去「采购退货」页点「确认已退」把它收尾；<strong>退货不冲减库存、不写库存流水</strong>。
            </div>
          </div>
        </div>
      </template>

      <template v-else>
        <p class="drawer-tip">
          只有<strong>拒收件</strong>能退供应商（拒收件从未入库，所以退货也不动库存、不写库存流水）。
          额度按<strong>到货批次</strong>算：可退 = 该批拒收 − 已退。勾选即按可退填满，可再往下改。
        </p>
        <div v-if="replenishNo" class="order-line">
          <span class="yc-mono">{{ replenishNo }}</span>
          <span class="muted">可退 {{ lines.length }} 行 · 共 {{ totalReturnable }} 件</span>
        </div>

        <el-empty
          v-if="!loading && !lines.length"
          description="这张补货单没有可退的拒收件"
          :image-size="64"
        />
        <el-table
          v-else
          ref="tableRef"
          :data="lines"
          row-key="receiptItemId"
          size="small"
          @selection-change="onSelectionChange"
        >
          <el-table-column type="selection" width="42" />
          <el-table-column label="到货批次 · SKU" min-width="208">
            <template #default="{ row }">
              <div class="sku-main">
                <span class="yc-mono">{{ row.skuNo }}</span>
              </div>
              <div class="sub-line muted">
                {{ row.receiptNo || '—' }} · {{ row.skuName || '—' }}
              </div>
            </template>
          </el-table-column>
          <el-table-column label="拒收" width="48" align="right" prop="rejectedQty" />
          <el-table-column label="已退" width="48" align="right">
            <template #default="{ row }">{{ Number(row.returnedQty ?? 0) }}</template>
          </el-table-column>
          <el-table-column label="可退" width="48" align="right">
            <template #default="{ row }"
              ><strong>{{ lineReturnable(row as ReturnableLine) }}</strong></template
            >
          </el-table-column>
          <el-table-column label="本次退" width="104" align="right">
            <template #default="{ row }">
              <el-input-number
                v-if="draft[row.receiptItemId] !== undefined"
                v-model="draft[row.receiptItemId]"
                size="small"
                :min="1"
                :max="lineReturnable(row as ReturnableLine)"
                :step="1"
                step-strictly
                controls-position="right"
                class="qty-input"
              />
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
        </el-table>

        <el-form label-width="88px" class="draft-form" @submit.prevent>
          <el-form-item label="退货原因" required>
            <el-input
              v-model="reason"
              maxlength="100"
              show-word-limit
              placeholder="来料异常，如外观划痕、尺寸不符"
            />
          </el-form-item>
          <el-form-item label="备注">
            <el-input
              v-model="remark"
              type="textarea"
              :rows="2"
              maxlength="255"
              show-word-limit
              placeholder="供应商沟通情况、退货运单号等，可留空"
            />
          </el-form-item>
        </el-form>

        <p v-if="hint" class="hint-line" :class="{ error: hintError }">{{ hint }}</p>
      </template>
    </div>
    <template #footer>
      <div class="drawer-footer">
        <template v-if="created">
          <el-button @click="visible = false">关闭</el-button>
          <el-button type="primary" @click="goList">去采购退货页</el-button>
        </template>
        <template v-else>
          <el-button @click="visible = false">取消</el-button>
          <el-button type="primary" :loading="saving" :disabled="!submittable" @click="submit">
            提交退货单（{{ pickedCount }} 行 / {{ sumQty }} 件）
          </el-button>
        </template>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  adminPurchaseReturnCreate,
  adminPurchaseReturnable,
  type PurchaseReturnCreated,
} from '../api'
import {
  REMARK_MAX,
  REASON_MAX,
  defaultQty,
  draftItems,
  lineReturnable,
  pickedLineCount,
  sumReturnQty,
  tooLong,
  validateDraft,
  type DraftLine,
  type ReturnableLine,
} from '../utils/purchaseReturn'

const props = defineProps<{
  modelValue: boolean
  orderId: number | null
  replenishNo?: string | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'created', created: PurchaseReturnCreated): void
}>()

const router = useRouter()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value),
})

const lines = ref<ReturnableLine[]>([])
const draft = ref<Record<number, number>>({})
const reason = ref('')
const remark = ref('')
const loading = ref(false)
const saving = ref(false)
const created = ref<PurchaseReturnCreated | null>(null)
const tableRef = ref<any>(null)

const draftList = computed<DraftLine[]>(() =>
  lines.value
    .filter(line => draft.value[line.receiptItemId] !== undefined)
    .map(line => ({
      receiptItemId: line.receiptItemId,
      returnQty: draft.value[line.receiptItemId] ?? null,
    })),
)
const sumQty = computed(() => sumReturnQty(draftList.value))
const pickedCount = computed(() => pickedLineCount(draftList.value))
const totalReturnable = computed(() =>
  lines.value.reduce((sum, line) => sum + lineReturnable(line), 0),
)

const reasonMissing = computed(() => !reason.value.trim())
const hintError = computed(() => reasonMissing.value || hintOfDraft().ok === false)
const hint = computed(() => {
  if (!lines.value.length) return ''
  if (reasonMissing.value) return '退货原因必填'
  if (tooLong(reason.value, REASON_MAX)) return `退货原因最多 ${REASON_MAX} 字`
  if (tooLong(remark.value, REMARK_MAX)) return `备注最多 ${REMARK_MAX} 字`
  const result = hintOfDraft()
  return result.ok ? '' : result.message
})
const submittable = computed(
  () =>
    lines.value.length > 0 &&
    !reasonMissing.value &&
    !tooLong(reason.value, REASON_MAX) &&
    !tooLong(remark.value, REMARK_MAX) &&
    hintOfDraft().ok,
)

function hintOfDraft() {
  return validateDraft(draftList.value, lines.value)
}

function onSelectionChange(rows: ReturnableLine[]) {
  const next: Record<number, number> = {}
  for (const row of rows) {
    const id = row.receiptItemId
    // 已经填过的保持用户输入，新勾选的按可退填满
    next[id] = draft.value[id] ?? defaultQty(row)
  }
  draft.value = next
}

async function load() {
  if (!props.orderId) return
  loading.value = true
  draft.value = {}
  created.value = null
  reason.value = ''
  remark.value = ''
  try {
    const rows = await adminPurchaseReturnable(props.orderId)
    lines.value = Array.isArray(rows) ? rows : []
  } catch (e) {
    lines.value = []
    ElMessage.error(e instanceof Error ? e.message : '加载可退清单失败')
  } finally {
    loading.value = false
  }
}

async function submit() {
  if (!props.orderId || saving.value) return
  const check = validateDraft(draftList.value, lines.value)
  if (!check.ok) {
    ElMessage.warning(check.message)
    return
  }
  if (!reason.value.trim()) {
    ElMessage.warning('退货原因必填')
    return
  }
  saving.value = true
  try {
    const result = await adminPurchaseReturnCreate({
      orderId: props.orderId,
      reason: reason.value.trim(),
      remark: remark.value.trim() || undefined,
      items: draftItems(draftList.value),
    })
    created.value = result
    emit('created', result)
    ElMessage.success(`已建退货单 ${result.returnNo}，记得去「采购退货」页确认已退`)
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '建退货单失败')
  } finally {
    saving.value = false
  }
}

function goList() {
  visible.value = false
  router.push('/purchase-returns')
}

function reset() {
  lines.value = []
  draft.value = {}
  reason.value = ''
  remark.value = ''
  created.value = null
  tableRef.value?.clearSelection()
}

watch(
  () => props.modelValue,
  value => {
    if (value) load()
  },
)
</script>

<style scoped>
.drawer-body {
  padding: 0 4px;
}
.drawer-tip {
  margin: 0 0 14px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
  color: #6b7280;
  line-height: 1.6;
}
.order-line {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  padding: 8px 12px;
  border-radius: 10px;
  background: #f8fafc;
  font-size: 13px;
}
.sku-main {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
}
.sub-line {
  font-size: 11px;
  line-height: 1.5;
  margin-top: 2px;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.qty-input {
  width: 88px;
}
.draft-form {
  margin-top: 16px;
}
.hint-line {
  margin: 4px 0 0;
  font-size: 12px;
  color: #6b7280;
}
.hint-line.error {
  color: #dc2626;
}
.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.result-card {
  display: flex;
  gap: 14px;
  padding: 18px;
  border-radius: 14px;
  border: 1px solid rgba(16, 185, 129, 0.25);
  background: #f0fdf4;
}
.result-icon {
  width: 28px;
  height: 28px;
  flex: 0 0 28px;
  border-radius: 50%;
  background: #10b981;
  color: #fff;
  font-size: 16px;
  line-height: 28px;
  text-align: center;
}
.result-title {
  font-size: 14px;
  font-weight: 700;
  color: #065f46;
}
.result-no {
  margin: 6px 0;
  font-size: 18px;
  font-weight: 700;
  color: #047857;
}
.result-sub {
  font-size: 12px;
  line-height: 1.6;
  color: #4b5563;
}
</style>
