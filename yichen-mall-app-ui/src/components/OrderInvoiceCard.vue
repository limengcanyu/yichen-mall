<template>
  <div class="card invoice-card">
    <div class="card-title-row">
      <span class="card-title">发票</span>
      <van-tag v-if="invoice" :type="tagType" plain>{{ invoice.statusLabel }}</van-tag>
    </div>

    <template v-if="mode === 'issued' && invoice">
      <div class="kv"><span>发票号</span><span class="mono">{{ invoice.invoiceNo || '—' }}</span></div>
      <div class="kv"><span>开票日期</span><span>{{ invoice.issuedAt || '—' }}</span></div>
      <div class="kv"><span>发票类型</span><span>{{ invoice.invoiceTypeLabel }}</span></div>
      <div class="kv"><span>金额</span><span>¥{{ price(invoice.amount) }}</span></div>
      <div class="kv"><span>接收邮箱</span><span class="ellipsis">{{ invoice.email }}</span></div>
      <div v-if="redAmount > 0" class="kv">
        <span>已红冲</span>
        <span>¥{{ price(redAmount) }}</span>
      </div>
      <div v-if="redRemain > 0" class="kv">
        <span>待红冲</span>
        <span>¥{{ price(redRemain) }}</span>
      </div>
      <p v-if="redRemain === 0 && redAmount > 0" class="tip">
        该发票已按订单退款全额红冲，红字发票由商家另行开具。
      </p>
      <p v-else-if="redRemain > 0" class="tip">
        订单发生过退款，其中 ¥{{ price(redRemain) }} 待红冲，商家登记后会显示在这里。
      </p>
      <p v-if="invoice.invoiceUrl" class="tip">
        电子发票已开具，可在
        <a :href="invoice.invoiceUrl" target="_blank" rel="noreferrer">这里查看</a>
        下载；也可到邮箱查收。
      </p>
      <p v-else class="tip">电子发票已开具，将发送到 {{ invoice.email }}，请留意邮箱。</p>
    </template>

    <template v-else-if="mode === 'pending' && invoice">
      <div class="kv"><span>申请金额</span><span>¥{{ price(invoice.amount) }}</span></div>
      <div class="kv"><span>抬头</span><span class="ellipsis">{{ invoice.title }}</span></div>
      <div class="kv"><span>接收邮箱</span><span class="ellipsis">{{ invoice.email }}</span></div>
      <p class="tip">已提交，商家开具后会在这里显示发票号与下载链接。</p>
      <div class="invoice-actions">
        <van-button size="small" round plain type="danger" @click="cancel">撤销申请</van-button>
      </div>
    </template>

    <template v-else-if="mode === 'rejected' && invoice">
      <p class="tip warning">{{ rejectedText(invoice.rejectReason) }}</p>
      <div v-if="eligible" class="invoice-actions">
        <van-button size="small" round type="primary" @click="openForm">重新申请</van-button>
      </div>
      <p v-else class="tip">当前订单状态不支持重新申请开票。</p>
    </template>

    <template v-else-if="mode === 'canceled'">
      <p class="tip">上一张申请已撤销{{ eligible ? '，可以按当前金额重新申请。' : '。' }}</p>
      <div v-if="eligible" class="invoice-actions">
        <van-button size="small" round type="primary" @click="openForm">重新申请</van-button>
      </div>
    </template>

    <template v-else>
      <p v-if="eligible" class="tip">
        可开票金额 <b>¥{{ price(payable) }}</b>（实付含运费，已扣退款）。电子发票发到邮箱，申请后商家开具。
      </p>
      <p v-else class="tip">订单完成支付后才可申请发票；当前订单暂不支持开票。</p>
      <div v-if="eligible" class="invoice-actions">
        <van-button size="small" round type="primary" @click="openForm">申请发票</van-button>
      </div>
    </template>

    <van-popup v-model:show="formVisible" position="bottom" round :style="{ maxHeight: '86%' }">
      <div class="form-sheet">
        <div class="form-head">
          <span>申请发票</span>
          <van-icon name="cross" @click="formVisible = false" />
        </div>

        <van-form @submit="submit">
          <van-cell-group inset>
            <van-field label="抬头类型" required>
              <template #input>
                <van-radio-group v-model="draft.titleType" direction="horizontal">
                  <van-radio :name="TITLE_TYPE_PERSONAL">个人</van-radio>
                  <van-radio :name="TITLE_TYPE_COMPANY">企业</van-radio>
                </van-radio-group>
              </template>
            </van-field>
            <van-field
              v-model="draft.title"
              label="发票抬头"
              placeholder="个人填姓名，企业填公司全称"
              maxlength="64"
              required
            />
            <van-field
              v-if="draft.titleType === TITLE_TYPE_COMPANY"
              v-model="draft.taxNo"
              label="税号"
              placeholder="15~20 位大写字母或数字"
              maxlength="20"
              required
            />
            <van-field
              v-model="draft.email"
              label="接收邮箱"
              placeholder="用于接收电子发票"
              maxlength="128"
              required
            />
            <van-field label="发票类型">
              <template #input>
                <van-radio-group v-model="draft.invoiceType" direction="horizontal">
                  <van-radio :name="INVOICE_TYPE_NORMAL">电子普票</van-radio>
                  <van-radio :name="INVOICE_TYPE_SPECIAL" :disabled="draft.titleType === TITLE_TYPE_PERSONAL">
                    增值税专票
                  </van-radio>
                </van-radio-group>
              </template>
            </van-field>
            <van-field
              v-model="draft.remark"
              label="备注"
              type="textarea"
              rows="2"
              maxlength="200"
              show-word-limit
              placeholder="选填，例如订单号后四位"
            />
          </van-cell-group>

          <p class="amount-line">本次申请金额 <b>¥{{ price(payable) }}</b>（服务端按实付净额重算）</p>
          <p v-if="blocked !== ''" class="blocked">{{ blocked }}</p>

          <div class="form-actions">
            <van-button round block plain type="default" @click="formVisible = false">取消</van-button>
            <van-button round block type="primary" native-type="submit" :loading="saving" :disabled="blocked !== ''">
              提交申请
            </van-button>
          </div>
        </van-form>
      </div>
    </van-popup>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { showConfirmDialog, showToast } from 'vant'
import {
  applyOrderInvoice,
  cancelOrderInvoice,
  orderInvoiceCurrent,
  type OrderInvoice,
} from '../api'
import { formatPrice } from '../utils/money'
import {
  INVOICE_TYPE_NORMAL,
  INVOICE_TYPE_SPECIAL,
  TITLE_TYPE_COMPANY,
  TITLE_TYPE_PERSONAL,
  applyBlockedReason,
  applyBodyOf,
  canApplyInvoice,
  canCancelInvoice,
  cardModeOf,
  emptyDraft,
  invoiceTypeFor,
  payableOf,
  rejectedText,
} from '../utils/orderInvoice'

const props = defineProps<{
  orderId: number
  orderStatus: number
  payAmount: number
  refundedAmount: number
  refundedFreight: number
}>()

const invoice = ref<OrderInvoice | null>(null)
const loading = ref(false)
const saving = ref(false)
const formVisible = ref(false)
const draft = reactive(emptyDraft())

const payable = computed(() => payableOf(props.payAmount, props.refundedAmount, props.refundedFreight))
const redAmount = computed(() => invoice.value?.redAmount ?? 0)
const redRemain = computed(() => invoice.value?.redRemain ?? 0)
const mode = computed(() => cardModeOf(invoice.value?.status))
const eligible = computed(() => canApplyInvoice(props.orderStatus, payable.value))
const blocked = computed(() => (formVisible.value ? applyBlockedReason(draft) : ''))
const tagType = computed(() => {
  const status = invoice.value?.status
  if (status === 0) return 'warning'
  if (status === 1) return 'success'
  return 'danger'
})

function price(value: number | null | undefined): string {
  return formatPrice(value ?? 0)
}

onMounted(() => {
  void load()
})

watch(() => props.orderStatus, () => {
  void load()
})

/** 切换抬头类型时把专票拉回普票，避免「个人 + 专票」的非法组合。 */
watch(() => draft.titleType, (type) => {
  draft.invoiceType = invoiceTypeFor(type, draft.invoiceType)
})

async function load() {
  loading.value = true
  try {
    invoice.value = await orderInvoiceCurrent(props.orderId)
  } catch {
    invoice.value = null
  } finally {
    loading.value = false
  }
}

function openForm() {
  const fresh = emptyDraft()
  Object.assign(draft, fresh)
  formVisible.value = true
}

async function submit() {
  if (blocked.value !== '') {
    showToast(blocked.value)
    return
  }
  saving.value = true
  try {
    invoice.value = await applyOrderInvoice(props.orderId, applyBodyOf(draft))
    showToast('已提交开票申请')
    formVisible.value = false
  } catch (e) {
    showToast(e instanceof Error ? e.message : '申请失败')
  } finally {
    saving.value = false
  }
}

async function cancel() {
  if (!invoice.value || !canCancelInvoice(invoice.value.status)) return
  try {
    await showConfirmDialog({
      title: '撤销开票申请',
      message: '撤销后可按当前金额重新申请；商家已开具的发票不会因撤销而作废。',
      confirmButtonText: '撤销',
    })
  } catch {
    return
  }
  try {
    await cancelOrderInvoice(invoice.value.id)
    showToast('已撤销')
    await load()
  } catch (e) {
    showToast(e instanceof Error ? e.message : '撤销失败')
  }
}
</script>

<style scoped>
.invoice-card {
  padding: 12px 14px;
}
.card-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}
.card-title {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.kv {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 4px 0;
  font-size: 13px;
  color: #334155;
}
.kv > span:first-child {
  color: #94a3b8;
  flex-shrink: 0;
}
.ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.tip {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.7;
  color: #64748b;
}
.tip.warning {
  color: #b45309;
}
.tip a {
  color: #2563eb;
}
.invoice-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 10px;
}
.form-sheet {
  padding: 14px 0 20px;
}
.form-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 16px 10px;
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
}
.amount-line {
  margin: 12px 16px 0;
  font-size: 13px;
  color: #334155;
}
.blocked {
  margin: 6px 16px 0;
  font-size: 12px;
  color: #b91c1c;
}
.form-actions {
  display: flex;
  gap: 10px;
  padding: 14px 16px 0;
}
</style>
