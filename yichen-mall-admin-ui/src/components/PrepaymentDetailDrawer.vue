<template>
  <el-drawer
    :model-value="modelValue"
    :size="880"
    title="预付单详情"
    destroy-on-close
    @update:model-value="emit('update:modelValue', $event)"
    @open="load"
  >
    <div v-loading="loading" class="drawer-body">
      <template v-if="row">
        <div class="head">
          <div>
            <div class="name-line">
              <span class="yc-mono strong">{{ row.prepayNo }}</span>
              <el-tag size="small" :type="statusTagTypeOf(row.status)" effect="light">
                {{ row.statusLabel }}
              </el-tag>
              <el-tag size="small" effect="plain">{{ row.methodLabel }}</el-tag>
            </div>
            <div class="meta muted">
              <span>{{ row.supplierName }}</span>
              <span>付款日期 {{ row.payDate }}</span>
              <span>账户 {{ row.accountName || '未归户' }}</span>
              <span>登记 {{ row.createdBy || '—' }} · {{ dateTimeText(row.createdAt) }}</span>
            </div>
          </div>
          <div class="head-money">
            <div class="money-label">可用余额</div>
            <div class="money-value">{{ balanceTextOf(row) }}</div>
            <div class="muted money-sub">
              总额 {{ moneyText(row.amount) }} − 已冲抵 {{ moneyText(row.usedAmount) }}
              − 已退回 {{ moneyText(row.refundedAmount) }}
            </div>
          </div>
        </div>

        <div class="money-grid">
          <div class="money-cell">
            <span class="muted">预付总额</span><b>{{ moneyText(row.amount) }}</b>
          </div>
          <div class="money-cell">
            <span class="muted">已冲抵</span><b class="used">{{ moneyText(row.usedAmount) }}</b>
          </div>
          <div class="money-cell">
            <span class="muted">已退回</span><b class="refunded">{{ moneyText(row.refundedAmount) }}</b>
          </div>
          <div class="money-cell">
            <span class="muted">可退余额</span><b class="balance">{{ moneyText(refundableOf(row)) }}</b>
          </div>
          <div class="money-cell">
            <span class="muted">冲抵笔数</span><b>{{ row.applyCount }} 笔</b>
          </div>
          <div class="money-cell">
            <span class="muted">退回笔数</span><b>{{ row.refundCount }} 笔</b>
          </div>
        </div>

        <el-progress
          :percentage="usedPercentOf(row)"
          :status="row.status === STATUS_USED_UP ? 'success' : undefined"
          :stroke-width="8"
          class="progress"
        />

        <div v-if="row.status === STATUS_REFUNDED" class="banner ok">
          已全部退回：这条预付挂在供应商那儿的钱已经收回账户，余额归零，不能再冲抵也不能再退回。
        </div>

        <div v-if="row.status === STATUS_VOIDED" class="banner warn">
          已作废（{{ dateTimeText(row.voidedAt) }}）：{{ row.voidReason || '未填原因' }}。
          这笔钱已经回到资金账户余额上，不能再用于冲抵。
        </div>

        <div class="block">
          <div class="block-head">
            <span class="block-title">冲抵明细（{{ detail?.applies.length ?? 0 }} 笔）</span>
            <span class="muted">被撤销的付款也列出来，但不计入已冲抵</span>
          </div>
          <el-table
            :data="detail?.applies ?? []"
            row-key="id"
            size="small"
            empty-text="还没有被付款冲抵过"
          >
            <el-table-column label="付款单号" min-width="150">
              <template #default="{ row: apply }">
                <span class="yc-mono">{{ apply.paymentNo }}</span>
                <div v-if="apply.paymentVoided" class="sub-line up">已撤销</div>
              </template>
            </el-table-column>
            <el-table-column label="冲抵额" width="120" align="right">
              <template #default="{ row: apply }">
                <span :class="{ 'voided-text': apply.paymentVoided }">
                  {{ moneyText(apply.amount) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="冲抵时间" width="140">
              <template #default="{ row: apply }">{{ dateTimeText(apply.appliedAt) }}</template>
            </el-table-column>
            <el-table-column label="付款状态" width="100">
              <template #default="{ row: apply }">
                <el-tag size="small" :type="apply.paymentVoided ? 'info' : 'success'" effect="light">
                  {{ apply.paymentVoided ? '已撤销' : '有效' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="撤销时间" width="140">
              <template #default="{ row: apply }">{{ dateTimeText(apply.paymentVoidedAt) }}</template>
            </el-table-column>
          </el-table>
        </div>

        <div class="block">
          <div class="block-head">
            <span class="block-title">退回记录（{{ detail?.refunds.length ?? 0 }} 笔）</span>
            <span class="muted">撤销的退回也列出来，但不计入已退回、也不进账户余额</span>
          </div>
          <el-table
            :data="detail?.refunds ?? []"
            row-key="id"
            size="small"
            empty-text="还没有登记过退回"
          >
            <el-table-column label="退回单号" min-width="150">
              <template #default="{ row: refund }">
                <span class="yc-mono">{{ refund.refundNo }}</span>
                <div v-if="refund.status === REFUND_STATUS_VOIDED" class="sub-line up">已撤销</div>
              </template>
            </el-table-column>
            <el-table-column label="退回金额" width="120" align="right">
              <template #default="{ row: refund }">
                <span :class="{ 'voided-text': refund.status === REFUND_STATUS_VOIDED }">
                  {{ moneyText(refund.amount) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="退回日期" width="104">
              <template #default="{ row: refund }">{{ dateText(refund.refundDate) }}</template>
            </el-table-column>
            <el-table-column label="账户" min-width="120">
              <template #default="{ row: refund }">{{ refund.accountName || '未归户' }}</template>
            </el-table-column>
            <el-table-column label="方式" width="90" prop="methodLabel" />
            <el-table-column label="状态" width="86">
              <template #default="{ row: refund }">
                <el-tag size="small" :type="refundStatusTagTypeOf(refund.status)" effect="light">
                  {{ refundStatusLabelOf(refund.status) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="76" align="right">
              <template #default="{ row: refund }">
                <el-tooltip
                  v-if="refund.status === REFUND_STATUS_VOIDED"
                  content="已撤销的退回不能重复撤销"
                  placement="top"
                >
                  <span class="disabled-link">撤销</span>
                </el-tooltip>
                <el-button
                  v-else
                  link
                  type="danger"
                  @click.stop="voidRefund(refund as PrepaymentRefund)"
                >
                  撤销
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div v-if="row.remark" class="block">
          <div class="block-head"><span class="block-title">备注</span></div>
          <div class="remark">{{ row.remark }}</div>
        </div>

        <div v-if="canVoidOf(row) && !voiding" class="block">
          <el-button type="danger" plain @click="voiding = true">作废这张预付单</el-button>
          <span class="muted hint">作废后钱回到账户余额上；已被冲抵过的单不能作废</span>
        </div>

        <div v-if="voiding" class="block void-box">
          <div class="block-head"><span class="block-title">作废原因（必填，≤100 字）</span></div>
          <el-input
            v-model="voidReason"
            type="textarea"
            :rows="2"
            maxlength="100"
            show-word-limit
            placeholder="例如 供应商退回预付款"
          />
          <div class="void-actions">
            <el-button size="small" @click="voiding = false">取消</el-button>
            <el-button size="small" type="danger" :loading="voidSaving" @click="doVoid">
              确认作废
            </el-button>
          </div>
        </div>

        <div class="footnote">
          <p>
            <strong>余额不落库</strong>：可用余额 = 总额 − 已冲抵，后端按这个算式现算，
            页面直接显示后端给的数，不在前端做减法（四舍五入会差一分）。
          </p>
          <p>
            <strong>冲抵不动账户余额</strong>：冲抵时钱早就付过了，账户余额只在「登记预付」那一刻减过，
            撤销付款会把冲抵额度还回这张单（状态从「已用完」回到「有效」）。
          </p>
        </div>
      </template>
      <div v-else-if="!loading" class="empty muted">预付单不存在或已删除</div>
    </div>

    <template #footer>
      <div class="footer">
        <span class="muted">单号生成后不可修改</span>
        <div class="footer-actions">
          <el-tooltip
            v-if="row && !canRefundOf(row)"
            :content="refundBlockReasonOf(row) || '不可退回'"
            placement="top"
          >
            <span class="disabled-btn">登记退回</span>
          </el-tooltip>
          <el-button v-else type="primary" plain :disabled="!row" @click="refunding = true">
            登记退回
          </el-button>
          <el-button @click="emit('update:modelValue', false)">关闭</el-button>
        </div>
      </div>
    </template>

  </el-drawer>

  <PrepaymentRefundDrawer v-model="refunding" :prepayment="row" @saved="onRefundSaved" />
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  adminPrepaymentDetail,
  adminPrepaymentRefundVoid,
  adminPrepaymentVoid,
  type PrepaymentDetail,
  type PrepaymentRefund,
} from '../api'
import { dateText, dateTimeText, moneyText } from '../utils/payable'
import {
  REFUND_STATUS_VOIDED,
  STATUS_REFUNDED,
  STATUS_USED_UP,
  STATUS_VOIDED,
  balanceTextOf,
  canRefundOf,
  canVoidOf,
  refundBlockReasonOf,
  refundStatusLabelOf,
  refundStatusTagTypeOf,
  refundableOf,
  usedPercentOf,
  statusTagTypeOf,
} from '../utils/prepayment'
import PrepaymentRefundDrawer from './PrepaymentRefundDrawer.vue'

const props = defineProps<{
  modelValue: boolean
  prepaymentId: number | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  changed: []
}>()

const loading = ref(false)
const detail = ref<PrepaymentDetail | null>(null)
const voiding = ref(false)
const voidReason = ref('')
const voidSaving = ref(false)
const refunding = ref(false)

const row = ref<PrepaymentDetail['prepayment'] | null>(null)

async function load() {
  if (props.prepaymentId === null) {
    return
  }
  loading.value = true
  voiding.value = false
  voidReason.value = ''
  refunding.value = false
  try {
    const data = await adminPrepaymentDetail(props.prepaymentId)
    detail.value = data
    row.value = data.prepayment
  } catch (e) {
    detail.value = null
    row.value = null
    ElMessage.error(e instanceof Error ? e.message : '预付单加载失败')
  } finally {
    loading.value = false
  }
}

async function doVoid() {
  if (!row.value) {
    return
  }
  const reason = voidReason.value.trim()
  if (!reason) {
    ElMessage.warning('请填写作废原因')
    return
  }
  voidSaving.value = true
  try {
    const updated = await adminPrepaymentVoid(row.value.id, reason)
    ElMessage.success(`已作废 ${updated.prepayNo}`)
    voiding.value = false
    voidReason.value = ''
    emit('changed')
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '作废失败')
  } finally {
    voidSaving.value = false
  }
}

/** 弹窗收撤销原因：取消返回 null（调用方直接退出，不提示）。 */
async function askVoidReason(refund: PrepaymentRefund): Promise<string | null> {
  try {
    const result = await ElMessageBox.prompt(
      `撤销 ${refund.refundNo}（${moneyText(refund.amount)}）后，这笔钱会重新挂回这张预付单上。`,
      '撤销退回',
      {
        confirmButtonText: '确认撤销',
        cancelButtonText: '取消',
        inputPlaceholder: '请填写撤销原因（≤100 字）',
        inputValidator: (value: string) => {
          const text = (value ?? '').trim()
          if (!text) {
            return '请填写撤销原因'
          }
          return text.length <= 100 ? true : '撤销原因最多 100 字'
        },
      },
    )
    return (result.value ?? '').trim()
  } catch {
    return null
  }
}

/** 撤销退回：必须填原因，撤销后余额与状态由后端回算，前端只重拉详情。 */
async function voidRefund(refund: PrepaymentRefund) {
  const reason = await askVoidReason(refund)
  if (reason === null) {
    return
  }
  try {
    await adminPrepaymentRefundVoid(refund.id, reason)
    ElMessage.success(`已撤销退回 ${refund.refundNo}`)
    emit('changed')
    await load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '撤销退回失败')
  }
}

function onRefundSaved() {
  emit('changed')
  void load()
}

defineExpose({ load })
</script>

<style scoped>
.drawer-body {
  padding: 4px 20px 20px;
}
.head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 12px;
  border-bottom: 1px solid rgba(17, 24, 39, 0.06);
}
.name-line {
  display: flex;
  align-items: center;
  gap: 8px;
}
.strong {
  font-weight: 600;
}
.meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 6px;
  font-size: 12px;
}
.head-money {
  text-align: right;
}
.money-label {
  font-size: 12px;
  color: #94a3b8;
}
.money-value {
  font-size: 22px;
  font-weight: 700;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.money-sub {
  margin-top: 2px;
  font-size: 11px;
}
.money-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin: 14px 0 10px;
}
.money-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border: 1px solid rgba(17, 24, 39, 0.06);
  border-radius: 10px;
  background: #f8fafc;
  font-size: 12px;
}
.money-cell b {
  font-size: 15px;
  color: #0f172a;
  font-variant-numeric: tabular-nums;
}
.money-cell b.used {
  color: #b45309;
}
.money-cell b.balance {
  color: #059669;
}
.money-cell b.refunded {
  color: #2563eb;
}
.progress {
  margin: 4px 0 14px;
}
.banner {
  padding: 10px 12px;
  border-radius: 10px;
  font-size: 12px;
  line-height: 1.6;
}
.banner.warn {
  background: #fffbeb;
  color: #b45309;
  border: 1px solid #fde68a;
}
.banner.ok {
  background: #eff6ff;
  color: #1d4ed8;
  border: 1px solid #bfdbfe;
}
.block {
  margin-top: 14px;
}
.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 4px 0 8px;
  font-size: 13px;
}
.block-title {
  font-weight: 600;
  color: #0f172a;
}
.remark {
  white-space: pre-wrap;
  font-size: 12px;
  color: #475569;
  line-height: 1.7;
}
.void-box {
  padding: 12px;
  border: 1px solid #fecaca;
  border-radius: 10px;
  background: #fef2f2;
}
.void-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 10px;
}
.hint {
  margin-left: 10px;
  font-size: 12px;
}
.muted {
  color: #94a3b8;
}
.up {
  color: #dc2626;
}
.sub-line {
  font-size: 11px;
  margin-top: 2px;
}
.voided-text {
  color: #94a3b8;
  text-decoration: line-through;
}
.empty {
  padding: 40px 0;
  text-align: center;
  font-size: 13px;
}
.footnote {
  margin-top: 16px;
  font-size: 12px;
  line-height: 1.8;
  color: #64748b;
}
.footnote p {
  margin: 4px 0;
}
.footnote strong {
  color: #334155;
}
.footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 12px;
}
.footer-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.disabled-btn {
  padding: 0 12px;
  color: #cbd5e1;
  font-size: 12px;
  cursor: not-allowed;
}
.disabled-link {
  color: #cbd5e1;
  font-size: 12px;
  cursor: not-allowed;
}
</style>
