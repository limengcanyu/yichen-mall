<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api } from '../api'
import { formatPrice } from '../utils/money'
import { canApplyRefund, orderStatusMeta } from '../utils/orderStatus'
import { refundStatusMeta } from '../utils/refund'

const router = useRouter()
const active = ref(0)
const orders = ref<any[]>([])
const loading = ref(false)

interface OrderTab {
  name: string
  status?: number
  afterSale?: boolean
}

const tabs: OrderTab[] = [
  { name: '全部', status: undefined },
  { name: '待支付', status: 0 },
  { name: '待发货', status: 1 },
  { name: '待收货', status: 2 },
  { name: '已完成', status: 3 },
  // 售后页签按「有售后记录」过滤，不按订单状态：部分退款不改订单状态，仍在这张单上
  { name: '售后', afterSale: true },
]

async function load() {
  loading.value = true
  const tab = tabs[active.value]
  try {
    const data: any = await api.get('/orders', {
      params: {
        pageNo: 1,
        pageSize: 50,
        status: tab.afterSale ? undefined : tab.status,
        afterSale: tab.afterSale ? 1 : undefined,
      },
    })
    orders.value = data?.records || []
  } finally {
    loading.value = false
  }
}

function statusMeta(o: any) {
  // 售后页签展示最近一条售后单的状态，其他页签展示订单状态
  return tabs[active.value].afterSale && o.afterSaleStatus != null
    ? refundStatusMeta(o.afterSaleStatus)
    : orderStatusMeta(o.status)
}

async function cancel(o: any) {
  await showConfirmDialog({ message: '确定取消该订单？库存将回补。' })
  await api.put(`/orders/${o.id}/cancel`)
  showToast('订单已取消')
  load()
}

async function confirmReceive(o: any) {
  await showConfirmDialog({ message: '确认已收到商品？' })
  await api.put(`/orders/${o.id}/confirm`)
  showToast('已确认收货')
  load()
}

function changeTab(i: number) {
  active.value = i
  load()
}

onMounted(load)
</script>

<template>
  <div class="page orders">
    <van-nav-bar title="我的订单" left-arrow @click-left="router.push('/mine')" />
    <van-tabs
      v-model:active="active"
      sticky
      color="#4f46e5"
      title-active-color="#4f46e5"
      @change="changeTab"
    >
      <van-tab v-for="(t, i) in tabs" :key="i" :title="t.name" />
    </van-tabs>

    <van-loading v-if="loading" size="20px" style="display: block; margin: 40px auto" />
    <div v-else-if="orders.length" class="order-list">
      <div
        v-for="o in orders"
        :key="o.id"
        class="order-card"
        @click="router.push(`/order/${o.id}`)"
      >
        <div class="order-head">
          <span class="order-no">订单号 {{ o.orderNo }}</span>
          <span class="order-status" :style="{ color: statusMeta(o).color }">{{
            statusMeta(o).label
          }}</span>
        </div>
        <div class="order-body">
          <div class="order-amount">
            <span v-if="o.afterSaleInProgress" class="as-tag">售后中</span>
            <span class="price" style="font-size: 18px">¥{{ formatPrice(o.payAmount) }}</span>
          </div>
          <span class="muted" style="font-size: 12px">{{ o.createdAt?.replace('T', ' ') }}</span>
        </div>
        <div class="order-actions">
          <van-button
            v-if="o.status === 0"
            size="small"
            plain
            round
            type="default"
            @click.stop="cancel(o)"
            >取消订单</van-button
          >
          <van-button
            v-if="o.status === 0"
            size="small"
            round
            type="primary"
            @click.stop="router.push(`/pay/${o.id}`)"
            >去支付</van-button
          >
          <van-button
            v-if="o.status === 2"
            size="small"
            round
            type="primary"
            @click.stop="confirmReceive(o)"
            >确认收货</van-button
          >
          <van-button
            v-if="o.status === 3"
            size="small"
            round
            plain
            type="primary"
            @click.stop="router.push(`/comment/${o.id}`)"
            >评价</van-button
          >
          <van-button
            v-if="canApplyRefund(o.status) && !o.afterSaleInProgress"
            size="small"
            round
            plain
            type="default"
            @click.stop="router.push(`/order/${o.id}?refund=1`)"
            >申请售后</van-button
          >
          <van-button
            v-if="o.status === 4"
            size="small"
            round
            plain
            type="danger"
            @click.stop="router.push('/home')"
            >再来一单</van-button
          >
        </div>
      </div>
    </div>
    <div v-else class="empty-tip">
      <van-icon name="orders-o" size="46" color="#d8dbe6" />
      <div style="margin-top: 12px">暂无相关订单</div>
    </div>
  </div>
</template>

<style scoped>
.order-list {
  padding: 12px;
}
.order-card {
  background: #fff;
  border-radius: 12px;
  padding: 14px;
  margin-bottom: 10px;
}
.order-head {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
}
.order-no {
  color: var(--muted);
}
.order-status {
  font-weight: 700;
}
.as-tag {
  font-size: 11px;
  color: #8b5cf6;
  background: #f5f3ff;
  border-radius: 6px;
  padding: 2px 6px;
  margin-right: 8px;
  vertical-align: middle;
}
.order-body {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  margin: 12px 0;
}
.order-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  border-top: 1px solid var(--line);
  padding-top: 10px;
}
</style>
