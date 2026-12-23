<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { showConfirmDialog, showToast } from 'vant'
import { api } from '../api'
import { formatPrice } from '../utils/money'
import { canApplyRefund, orderStatusMeta } from '../utils/orderStatus'
import {
  countdownExpired,
  countdownFrom,
  countdownText,
  countdownUrgent,
  deadlineFromRemain,
  keywordValid,
  normalizeKeyword,
  orderGoodsSummary,
  reorderSummary,
  skippedLines,
} from '../utils/orderCenter'
import { refundStatusMeta } from '../utils/refund'

const router = useRouter()
const active = ref(0)
const orders = ref<any[]>([])
const loading = ref(false)
/** 搜索框输入值；appliedKeyword 才是这一页真正生效的关键词（清空即恢复全部） */
const keyword = ref('')
const appliedKeyword = ref('')
/** 倒计时基准：加载时刻与每秒刷新的 now，二者都取自本地时钟，不受服务端时区影响 */
const loadedAt = ref(Date.now())
const now = ref(Date.now())
let ticker: number | undefined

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
        keyword: appliedKeyword.value || undefined,
      },
    })
    loadedAt.value = Date.now()
    now.value = loadedAt.value
    orders.value = (data?.records || []).map((o: any) => ({
      ...o,
      // 待支付单折算成本地截止时间戳，避免每秒回后端算剩余
      deadlineMs:
        o.payRemainSeconds == null ? null : deadlineFromRemain(o.payRemainSeconds, loadedAt.value),
    }))
  } finally {
    loading.value = false
  }
}

/** 待支付剩余秒数（本地换算，按状态与后端是否给过倒计时为准） */
function payRemain(o: any): number {
  return o?.deadlineMs ? countdownFrom(o.deadlineMs, now.value) : 0
}

function onSearch(value: string) {
  const kw = normalizeKeyword(value)
  if (kw && !keywordValid(kw)) {
    showToast('搜索关键词最多 32 字')
    return
  }
  keyword.value = kw
  appliedKeyword.value = kw
  load()
}

function onClearSearch() {
  keyword.value = ''
  appliedKeyword.value = ''
  load()
}

async function reorder(o: any) {
  const result: any = await api.post(`/orders/${o.id}/reorder`)
  const summary = reorderSummary(result)
  const skipped = skippedLines(result)
  if (Number(result?.added) > 0) {
    try {
      await showConfirmDialog({
        title: '已加入购物车',
        message: skipped.length ? `${summary}\n${skipped.join('\n')}` : summary,
        confirmButtonText: '去购物车',
        cancelButtonText: '继续看看',
      })
      router.push('/cart')
    } catch {
      // 选择「继续看看」：留在列表
    }
  } else {
    showToast(summary)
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

onMounted(() => {
  load()
  ticker = window.setInterval(() => {
    now.value = Date.now()
  }, 1000)
})

onUnmounted(() => {
  if (ticker) window.clearInterval(ticker)
})
</script>

<template>
  <div class="page orders">
    <van-nav-bar title="我的订单" left-arrow @click-left="router.push('/mine')" />
    <van-search
      v-model="keyword"
      placeholder="搜订单号 / 商品名"
      background="#f6f7fb"
      @search="onSearch"
      @clear="onClearSearch"
    />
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
        <div v-if="o.items?.length" class="order-goods">
          <div v-for="it in o.items" :key="`${it.skuId}-${it.skuName}`" class="goods-line">
            <img v-if="it.mainImage" :src="it.mainImage" class="goods-img" alt="" />
            <div v-else class="goods-img goods-img-empty">
              <van-icon name="photo-o" size="16" color="#c8ccd8" />
            </div>
            <div class="goods-name">{{ it.skuName }}</div>
            <div class="goods-qty">×{{ it.quantity }}</div>
          </div>
          <div v-if="orderGoodsSummary(o)" class="goods-summary">{{ orderGoodsSummary(o) }}</div>
        </div>
        <div
          v-if="o.status === 0 && o.deadlineMs"
          class="countdown"
          :class="{ urgent: countdownExpired(payRemain(o)) || countdownUrgent(payRemain(o)) }"
        >
          <template v-if="countdownExpired(payRemain(o))">
            订单已自动关闭，<span class="countdown-link" @click.stop="load">刷新</span>
          </template>
          <template v-else>
            剩余 <b>{{ countdownText(payRemain(o)) }}</b> 自动关闭，请尽快支付
          </template>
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
          <van-button size="small" round plain type="default" @click.stop="reorder(o)"
            >再来一单</van-button
          >
        </div>
      </div>
    </div>
    <div v-else class="empty-tip">
      <van-icon name="orders-o" size="46" color="#d8dbe6" />
      <div style="margin-top: 12px">
        {{ appliedKeyword ? '没有匹配的订单，换个关键词试试' : '暂无相关订单' }}
      </div>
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
.order-goods {
  background: #f8f9fc;
  border-radius: 10px;
  padding: 8px 10px;
  margin-bottom: 10px;
}
.goods-line {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 3px 0;
}
.goods-img {
  width: 40px;
  height: 40px;
  border-radius: 8px;
  object-fit: cover;
  flex-shrink: 0;
  background: #fff;
}
.goods-img-empty {
  display: flex;
  align-items: center;
  justify-content: center;
}
.goods-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  color: #23283d;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.goods-qty {
  font-size: 12px;
  color: var(--muted);
  flex-shrink: 0;
}
.goods-summary {
  font-size: 11px;
  color: var(--muted);
  text-align: right;
  padding-top: 2px;
}
.countdown {
  font-size: 12px;
  color: #ff8f1f;
  background: #fff7ed;
  border-radius: 8px;
  padding: 6px 10px;
  margin-bottom: 10px;
}
.countdown.urgent {
  color: #e5484d;
  background: #fef2f2;
}
.countdown-link {
  color: var(--brand);
  text-decoration: underline;
}
.order-actions {
  flex-wrap: wrap;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  border-top: 1px solid var(--line);
  padding-top: 10px;
}
</style>
