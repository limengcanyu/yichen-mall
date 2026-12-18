<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api, orderCommentState } from '../api'
import { formatPrice } from '../utils/money'
import { canApplyRefund, orderStatusMeta } from '../utils/orderStatus'
import { REFUND_REASONS, canCancelRefund, refundStatusMeta } from '../utils/refund'

const route = useRoute()
const router = useRouter()
const order = ref<any>(null)
const failedIds = ref<Set<number>>(new Set())
const commentStates = ref<any[]>([])

const steps = ['提交订单', '支付成功', '商家发货', '确认收货']
const refund = ref<any>(null)
const refundVisible = ref(false)
const refundReason = ref(REFUND_REASONS[0])
const refundDesc = ref('')
const submitting = ref(false)

async function load() {
  order.value = await api.get(`/orders/${route.params.id}`)
  refund.value = await api.get(`/orders/${route.params.id}/refund`)
  // 已完成订单额外查一次评价状态，用于把按钮切成「已评价」
  commentStates.value =
    order.value?.status === 3 ? await orderCommentState(route.params.id as string) : []
}

const allCommented = computed(
  () => commentStates.value.length > 0 && commentStates.value.every((s: any) => s.commented),
)

function stepActive(status: number): number {
  if (status === 0) return 0
  if (status === 1) return 1
  if (status === 2) return 2
  if (status === 3) return 3
  return 0
}

async function cancel() {
  await showConfirmDialog({ message: '确定取消该订单？' })
  await api.put(`/orders/${route.params.id}/cancel`)
  showToast('已取消')
  load()
}
async function confirmReceive() {
  await showConfirmDialog({ message: '确认已收到商品？' })
  await api.put(`/orders/${route.params.id}/confirm`)
  showToast('已确认收货')
  load()
}

function openRefund() {
  refundReason.value = REFUND_REASONS[0]
  refundDesc.value = ''
  refundVisible.value = true
}

async function submitRefund() {
  if (submitting.value) return
  submitting.value = true
  try {
    await api.post(`/orders/${route.params.id}/refund`, {
      reason: refundReason.value,
      description: refundDesc.value || undefined,
    })
    refundVisible.value = false
    showToast('退款申请已提交')
    await load()
  } finally {
    submitting.value = false
  }
}

async function cancelRefund() {
  await showConfirmDialog({ message: '撤销后订单将回到申请前的状态，确定撤销？' })
  await api.put(`/refunds/${refund.value.id}/cancel`)
  showToast('已撤销退款申请')
  await load()
}

onMounted(async () => {
  await load()
  // 从订单列表点「申请退款」带 ?refund=1 过来时直接弹表单
  if (route.query.refund === '1' && canApplyRefund(order.value?.status)) openRefund()
})
</script>

<template>
  <div v-if="order" class="page order-detail">
    <van-nav-bar title="订单详情" left-arrow @click-left="router.push('/orders')" />
    <div class="status-hero" :style="{ background: orderStatusMeta(order.status).color }">
      <div class="status-label">{{ orderStatusMeta(order.status).label }}</div>
      <div class="status-tip">{{ orderStatusMeta(order.status).tip }}</div>
    </div>

    <div v-if="order.status <= 3" class="steps-card">
      <van-steps :active="stepActive(order.status)" active-color="#4f46e5">
        <van-step v-for="s in steps" :key="s">{{ s }}</van-step>
      </van-steps>
    </div>

    <div class="card">
      <div class="card-title">商品信息</div>
      <div v-for="it in order.items" :key="it.id" class="item">
        <div class="item-cover">
          <img
            v-if="it.mainImage && !failedIds.has(it.id)"
            :src="it.mainImage"
            :alt="it.skuName"
            @error="failedIds.add(it.id)"
          />
          <div v-else class="goods-img">{{ it.skuName?.slice(0, 1) }}</div>
        </div>
        <div class="item-info">
          <div class="item-name">{{ it.spuName || it.skuName }}</div>
          <div class="item-sku muted">{{ it.skuName }}</div>
          <div class="item-meta">
            <span class="price">¥{{ formatPrice(it.skuPrice) }}</span>
            <span class="muted">× {{ it.quantity }}</span>
          </div>
        </div>
      </div>
      <div class="amount-row">
        <span>实付金额</span>
        <span class="price" style="font-size: 18px">¥{{ formatPrice(order.payAmount) }}</span>
      </div>
    </div>

    <div v-if="refund" class="card">
      <div class="card-title">退款信息</div>
      <div class="kv">
        <span>退款状态</span>
        <span :style="{ color: refundStatusMeta(refund.status).color, fontWeight: 700 }">{{
          refundStatusMeta(refund.status).label
        }}</span>
      </div>
      <div class="kv">
        <span>退款单号</span><span>{{ refund.refundNo }}</span>
      </div>
      <div class="kv">
        <span>退款金额</span>
        <span class="price">¥{{ formatPrice(refund.amount) }}</span>
      </div>
      <div class="kv">
        <span>退款原因</span><span>{{ refund.reason }}</span>
      </div>
      <div v-if="refund.description" class="kv">
        <span>补充说明</span><span>{{ refund.description }}</span>
      </div>
      <div class="kv">
        <span>申请时间</span><span>{{ refund.applyTime?.replace('T', ' ') }}</span>
      </div>
      <div v-if="refund.refundTime" class="kv">
        <span>到账时间</span><span>{{ refund.refundTime?.replace('T', ' ') }}</span>
      </div>
      <div v-if="refund.rejectReason" class="kv">
        <span>拒绝理由</span><span>{{ refund.rejectReason }}</span>
      </div>
      <div class="refund-tip">{{ refundStatusMeta(refund.status).tip }}</div>
    </div>

    <div class="card">
      <div class="card-title">订单信息</div>
      <div class="kv">
        <span>订单编号</span><span>{{ order.orderNo }}</span>
      </div>
      <div class="kv">
        <span>下单时间</span><span>{{ order.createdAt?.replace('T', ' ') }}</span>
      </div>
      <div v-if="order.payTime" class="kv">
        <span>支付时间</span><span>{{ order.payTime?.replace('T', ' ') }}</span>
      </div>
      <div v-if="order.remark" class="kv">
        <span>备注</span><span>{{ order.remark }}</span>
      </div>
    </div>

    <div style="height: 70px"></div>
    <div class="action-bar">
      <template v-if="order.status === 0">
        <van-button round plain type="default" @click="cancel">取消订单</van-button>
        <van-button round type="primary" @click="router.push(`/pay/${order.id}`)"
          >去支付</van-button
        >
      </template>
      <template v-else-if="order.status === 2">
        <van-button round plain type="default" @click="openRefund">申请退款</van-button>
        <van-button round type="primary" @click="confirmReceive">确认收货</van-button>
      </template>
      <template v-else-if="order.status === 3">
        <van-button
          round
          plain
          type="default"
          :disabled="allCommented"
          @click="router.push(`/comment/${order.id}`)"
          >{{ allCommented ? '已评价' : '评价商品' }}</van-button
        >
        <van-button round plain type="default" @click="openRefund">申请退款</van-button>
        <van-button round type="primary" @click="router.push('/home')">继续逛逛</van-button>
      </template>
      <template v-else-if="order.status === 1">
        <van-button round plain type="default" @click="router.push('/orders')">返回订单</van-button>
        <van-button round type="primary" @click="openRefund">申请退款</van-button>
      </template>
      <template v-else-if="order.status === 5">
        <van-button round plain type="default" @click="router.push('/orders')">返回订单</van-button>
        <van-button
          v-if="canCancelRefund(refund?.status)"
          round
          type="danger"
          plain
          @click="cancelRefund"
          >撤销申请</van-button
        >
      </template>
      <van-button v-else round plain type="default" @click="router.push('/home')"
        >继续逛逛</van-button
      >
    </div>

    <van-popup
      v-model:show="refundVisible"
      position="bottom"
      round
      :style="{ padding: '18px 16px 24px' }"
    >
      <div class="refund-form-title">申请退款</div>
      <div class="refund-form-sub">
        整单退款 ¥{{ formatPrice(order.payAmount) }}，提交后等商家审核，通过即原路退回
      </div>
      <van-radio-group v-model="refundReason" class="refund-reasons">
        <van-cell-group inset>
          <van-cell
            v-for="r in REFUND_REASONS"
            :key="r"
            :title="r"
            clickable
            @click="refundReason = r"
          >
            <template #right-icon>
              <van-radio :name="r" />
            </template>
          </van-cell>
        </van-cell-group>
      </van-radio-group>
      <van-field
        v-model="refundDesc"
        type="textarea"
        rows="2"
        maxlength="200"
        show-word-limit
        placeholder="补充说明（选填），例如商品问题、沟通结果"
        style="margin-top: 12px; border-radius: 10px"
      />
      <van-button
        type="primary"
        block
        round
        :loading="submitting"
        style="margin-top: 16px"
        @click="submitRefund"
        >提交申请</van-button
      >
    </van-popup>
  </div>
</template>

<style scoped>
.status-hero {
  color: #fff;
  padding: 24px 20px;
}
.status-label {
  font-size: 22px;
  font-weight: 800;
}
.status-tip {
  font-size: 13px;
  opacity: 0.9;
  margin-top: 6px;
}
.steps-card {
  background: #fff;
  margin: 10px 12px 0;
  border-radius: 12px;
  padding: 14px 6px 4px;
}
.card {
  background: #fff;
  margin: 10px 12px 0;
  border-radius: 12px;
  padding: 14px;
}
.card-title {
  font-size: 14px;
  font-weight: 700;
  margin-bottom: 10px;
}
.item {
  display: flex;
  gap: 10px;
  padding: 8px 0;
}
.item-cover {
  width: 60px;
  height: 60px;
  border-radius: 8px;
  overflow: hidden;
  flex-shrink: 0;
}
.item-info {
  flex: 1;
}
.item-name {
  font-size: 13px;
  font-weight: 600;
}
.item-sku {
  font-size: 11px;
  margin-top: 2px;
}
.item-meta {
  display: flex;
  justify-content: space-between;
  margin-top: 8px;
  font-size: 13px;
}
.amount-row {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  align-items: baseline;
  border-top: 1px solid var(--line);
  padding-top: 12px;
  margin-top: 6px;
  font-size: 13px;
}
.kv {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  padding: 7px 0;
  color: #5a6072;
}
.kv span:first-child {
  color: var(--muted);
}
.action-bar {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  background: #fff;
  border-top: 1px solid var(--line);
  padding: 10px 14px;
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.action-bar :deep(.van-button--plain) {
  background: #fff;
}
.refund-tip {
  margin-top: 10px;
  font-size: 12px;
  color: var(--muted);
  background: #f6f7fb;
  border-radius: 8px;
  padding: 8px 10px;
}
.refund-form-title {
  font-size: 17px;
  font-weight: 700;
  color: #1b2033;
}
.refund-form-sub {
  margin-top: 6px;
  font-size: 12px;
  color: var(--muted);
}
.refund-reasons {
  display: block;
  margin: 14px -16px 0;
}
</style>
