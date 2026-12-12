<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api, orderCommentState } from '../api'

const route = useRoute()
const router = useRouter()
const order = ref<any>(null)
const failedIds = ref<Set<number>>(new Set())
const commentStates = ref<any[]>([])

const statusMeta: Record<number, { label: string; color: string; tip: string }> = {
  0: { label: '待支付', color: '#ff8f1f', tip: '请尽快完成支付，超时订单将自动关闭' },
  1: { label: '待发货', color: '#4f46e5', tip: '商家正在准备发货' },
  2: { label: '待收货', color: '#0ea5e9', tip: '商品已发出，请注意查收' },
  3: { label: '已完成', color: '#12b76a', tip: '交易完成，感谢购买' },
  4: { label: '已取消', color: '#9aa0b4', tip: '订单已取消' },
}

const steps = ['提交订单', '支付成功', '商家发货', '确认收货']

async function load() {
  order.value = await api.get(`/orders/${route.params.id}`)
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

onMounted(load)
</script>

<template>
  <div v-if="order" class="page order-detail">
    <van-nav-bar title="订单详情" left-arrow @click-left="router.push('/orders')" />
    <div class="status-hero" :style="{ background: statusMeta[order.status]?.color }">
      <div class="status-label">{{ statusMeta[order.status]?.label }}</div>
      <div class="status-tip">{{ statusMeta[order.status]?.tip }}</div>
    </div>

    <div v-if="order.status !== 4" class="steps-card">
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
            <span class="price">¥{{ Number(it.skuPrice).toFixed(2) }}</span>
            <span class="muted">× {{ it.quantity }}</span>
          </div>
        </div>
      </div>
      <div class="amount-row">
        <span>实付金额</span>
        <span class="price" style="font-size: 18px"
          >¥{{ Number(order.payAmount || 0).toFixed(2) }}</span
        >
      </div>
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
      <van-button v-else-if="order.status === 2" round type="primary" @click="confirmReceive"
        >确认收货</van-button
      >
      <template v-else-if="order.status === 3">
        <van-button
          round
          plain
          type="default"
          :disabled="allCommented"
          @click="router.push(`/comment/${order.id}`)"
          >{{ allCommented ? '已评价' : '评价商品' }}</van-button
        >
        <van-button round type="primary" @click="router.push('/home')">继续逛逛</van-button>
      </template>
      <van-button v-else round plain type="default" @click="router.push('/home')"
        >继续逛逛</van-button
      >
    </div>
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
</style>
