<template>
  <div class="yc-fade">
    <div class="yc-page-head">
      <div>
        <h1>订单管理</h1>
        <p>跟踪订单履约进度，处理支付、发货与取消</p>
      </div>
      <div class="head-actions">
        <el-button :icon="Upload" @click="shipImportVisible = true">批量发货</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <!-- 订单概览 -->
    <div class="stat-grid">
      <div
        v-for="s in overview"
        :key="s.label"
        class="stat-box"
        :style="{ '--c': s.color }"
        @click="setFilter(s.status)"
      >
        <div class="stat-box-icon">
          <el-icon><component :is="s.icon" /></el-icon>
        </div>
        <div>
          <span>{{ s.label }}</span><strong>{{ s.value }}</strong>
        </div>
      </div>
    </div>

    <div class="yc-card">
      <div class="yc-card-head order-head">
        <div class="status-tabs">
          <el-radio-group v-model="tabStatus" @change="onTabChange">
            <el-radio-button :value="-1">全部订单</el-radio-button>
            <el-radio-button :value="0">待支付</el-radio-button>
            <el-radio-button :value="1">待发货</el-radio-button>
            <el-radio-button :value="2">已发货</el-radio-button>
            <el-radio-button :value="3">已完成</el-radio-button>
            <el-radio-button :value="4">已取消</el-radio-button>
            <el-radio-button :value="5">退款中</el-radio-button>
            <el-radio-button :value="6">已退款</el-radio-button>
          </el-radio-group>
        </div>
        <div class="head-right">
          <el-input
            v-model="query.orderNo"
            placeholder="按订单号过滤"
            clearable
            :prefix-icon="Search"
            class="order-search"
            @keyup.enter="doSearch"
          />
          <span class="head-note">共 {{ total }} 单</span>
        </div>
      </div>
      <div class="table-body">
        <el-table v-loading="loading" :data="records">
          <el-table-column label="订单信息" min-width="262">
            <template #default="{ row }">
              <div class="order-cell">
                <span class="yc-mono order-no">{{ row.orderNo }}</span>
                <div v-if="row.items && row.items.length" class="order-goods">
                  <img
                    v-if="orderGoodsThumb(row) && !badThumbs[orderGoodsThumb(row)]"
                    :src="orderGoodsThumb(row)"
                    class="goods-thumb"
                    alt=""
                    @error="badThumbs[orderGoodsThumb(row)] = true"
                  />
                  <span v-else class="goods-thumb goods-thumb-empty">{{
                    orderGoodsTitle(row).slice(0, 1)
                  }}</span>
                  <span class="goods-text">
                    <span class="goods-name">{{ orderGoodsTitle(row) }}</span>
                    <small class="goods-count">{{ orderGoodsCount(row) }}</small>
                  </span>
                </div>
                <small>创建于 {{ row.createdAt || '-' }}</small>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="实付金额" width="130">
            <template #default="{ row }">
              <strong class="amount">¥{{ formatAmount(row.payAmount) }}</strong>
              <small v-if="Number(row.promotionAmount) > 0" class="freight-note promo-note">
                活动 −¥{{ formatAmount(row.promotionAmount) }}
              </small>
              <small v-if="Number(row.freightAmount) > 0" class="freight-note">
                含运费 ¥{{ formatAmount(row.freightAmount) }}
              </small>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span class="status-pill" :class="orderStatusDot(row.status)">
                <i class="yc-dot" :class="orderStatusDot(row.status)" />{{
                  orderStatusText(row.status)
                }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="售后" width="96">
            <template #default="{ row }">
              <el-tag
                v-if="row.afterSaleQuantity > 0"
                size="small"
                :type="row.afterSaleInProgress ? 'warning' : 'info'"
                effect="plain"
                class="after-sale-tag"
                @click="router.push({ path: '/refunds', query: { orderNo: row.orderNo } })"
              >
                售后 {{ row.afterSaleQuantity }} 件
              </el-tag>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="支付时间" width="158">
            <template #default="{ row }"
              ><span class="muted">{{ row.payTime || '—' }}</span></template
            >
          </el-table-column>
          <el-table-column label="发货信息" min-width="215">
            <template #default="{ row }">
              <template v-if="row.shipNo">
                <div class="ship-cell">
                  <span>{{ shipCellCompany(row.shipCompany, row.packageCount) }}</span>
                  <span class="yc-mono">{{ row.shipNo }}</span>
                </div>
                <span class="muted ship-time">
                  {{ row.shipTime || '—' }}
                  <template v-if="row.status === 2">
                    · {{ shipProgressText(row.shippedItemCount, row.itemCount) }}</template
                  >
                </span>
              </template>
              <span v-else class="muted">{{ row.shipTime || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="190" align="right">
            <template #default="{ row }">
              <el-button link type="primary" :icon="View" @click="openDetail(row.id)"
                >详情</el-button
              >
              <el-button
                v-if="row.status === 1 || (row.status === 2 && !row.allShipped)"
                link
                type="success"
                :icon="Van"
                @click="openShip(row)"
                >{{ row.status === 1 ? '发货' : '追加发货' }}</el-button
              >
              <el-button
                v-if="row.status === 0"
                link
                type="danger"
                :icon="CircleClose"
                @click="doCancel(row)"
                >取消</el-button
              >
            </template>
          </el-table-column>
        </el-table>

        <div v-if="!loading && records.length === 0" class="empty-state">
          <el-icon><Tickets /></el-icon>
          <p>该状态下暂无订单</p>
        </div>

        <div class="pager">
          <el-pagination
            v-model:current-page="query.pageNo"
            background
            layout="total, prev, pager, next"
            :total="total"
            :page-size="query.pageSize"
            @current-change="load"
          />
        </div>
      </div>
    </div>

    <!-- 订单详情 -->
    <el-dialog v-model="detailVisible" title="订单详情" width="720px">
      <template v-if="detail">
        <div class="detail-head">
          <div>
            <span class="yc-mono">{{ detail.orderNo }}</span>
            <p>创建于 {{ detail.createdAt }}</p>
          </div>
          <span class="status-pill" :class="orderStatusDot(detail.status)">{{
            orderStatusText(detail.status)
          }}</span>
        </div>
        <el-descriptions
          :column="detail.finishTime || detail.shipTime ? 2 : 3"
          border
          class="detail-desc"
        >
          <el-descriptions-item label="实付金额"
            ><strong>¥{{ formatAmount(detail.payAmount) }}</strong></el-descriptions-item
          >
          <el-descriptions-item label="运费">
            <span :class="{ 'freight-zero': !(Number(detail.freightAmount) > 0) }">
              {{
                Number(detail.freightAmount) > 0
                  ? `¥${formatAmount(detail.freightAmount)}`
                  : '包邮'
              }}
            </span>
            <small v-if="Number(detail.refundedFreight) > 0" class="freight-refunded">
              （已退 ¥{{ formatAmount(detail.refundedFreight) }}）
            </small>
          </el-descriptions-item>
          <el-descriptions-item v-if="Number(detail.discountAmount) > 0" label="限时折扣">
            <span class="promo-detail">−¥{{ formatAmount(detail.discountAmount) }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="Number(detail.promotionAmount) > 0" label="活动优惠">
            <span class="promo-detail">
              −¥{{ formatAmount(detail.promotionAmount) }}
              <small v-if="detail.promotionName">（{{ detail.promotionName }}）</small>
            </span>
          </el-descriptions-item>
          <el-descriptions-item v-if="Number(detail.pointsUsed) > 0" label="积分抵扣">
            <span class="promo-detail">
              −¥{{ formatAmount(detail.pointsAmount) }}
              <small>{{ detail.pointsUsed }} 积分</small>
            </span>
          </el-descriptions-item>
          <el-descriptions-item v-if="Number(detail.earnedPoints) > 0" label="本单获得积分">
            <span class="points-earned">+{{ detail.earnedPoints }}</span>
            <small class="muted">按倍率发放，退款扣回</small>
          </el-descriptions-item>
          <el-descriptions-item label="支付方式">{{
            detail.status === 0 ? '待支付' : '模拟支付'
          }}</el-descriptions-item>
          <el-descriptions-item label="支付时间">{{ detail.payTime || '-' }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.shipTime" label="发货时间">{{
            detail.shipTime
          }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.shipNo" label="承运商">{{
            detail.shipCompany
          }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.shipNo" label="运单号">
            <span class="yc-mono">{{ detail.shipNo }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.autoConfirmAt" label="预计自动确认">
            {{ detail.autoConfirmAt }}（发货后 {{ detail.autoConfirmDays }} 天）
          </el-descriptions-item>
          <el-descriptions-item v-if="detail.finishTime" label="确认收货">{{
            detail.finishTime
          }}</el-descriptions-item>
          <el-descriptions-item label="备注" :span="3">{{
            detail.remark || '无'
          }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.afterSaleCount" label="售后" :span="3">
            <router-link :to="{ path: '/refunds', query: { orderNo: detail.orderNo } }">
              共 {{ detail.afterSaleCount }} 条售后单、{{ detail.afterSaleQuantity }} 件商品{{
                detail.afterSaleInProgress ? '（处理中）' : ''
              }}，查看详情 →
            </router-link>
          </el-descriptions-item>
        </el-descriptions>

        <div class="section-title">履约进度</div>
        <el-timeline class="timeline">
          <el-timeline-item
            v-for="(step, i) in timeline(detail)"
            :key="i"
            :timestamp="step.time"
            :color="step.done ? '#4f46e5' : '#d1d5db'"
            :hollow="!step.done"
          >
            {{ step.text }}
          </el-timeline-item>
        </el-timeline>

        <div class="section-title">商品明细</div>
        <el-table :data="detail?.items || []" size="small">
          <el-table-column prop="skuName" label="商品规格" />
          <el-table-column label="单价(¥)" width="130">
            <template #default="{ row }">
              <span>¥{{ row.skuPrice }}</span>
              <small
                v-if="Number(row.originPrice) > Number(row.skuPrice)"
                class="flash-origin"
                >¥{{ row.originPrice }}</small
              >
            </template>
          </el-table-column>
          <el-table-column prop="quantity" label="数量" width="70" />
          <el-table-column label="小计(¥)" width="100"
            ><template #default="{ row }"
              ><b>¥{{ formatAmount(row.totalAmount) }}</b></template
            ></el-table-column
          >
        </el-table>

        <template v-if="detail.packages && detail.packages.length">
          <div class="section-title">
            包裹（{{ detail.packages.length }} 个·
            {{ shipProgressText(detail.shippedItemCount, packagesItemTotal(detail)) }}）
          </div>
          <div class="package-list">
            <div v-for="pack in detail.packages" :key="pack.seq" class="package-row">
              <div class="package-head">
                <span class="package-seq">包裹 {{ pack.seq }}</span>
                <span>{{ pack.company }}</span>
                <span class="yc-mono">{{ pack.trackingNo }}</span>
                <span class="muted">{{ pack.itemCount }} 件 · {{ pack.shipTime || '—' }}</span>
                <el-button link type="primary" size="small" @click="openTrace(pack.seq)"
                  >轨迹</el-button
                >
              </div>
              <div class="package-items">
                <span v-for="row in pack.items || []" :key="row.orderItemId" class="package-item">
                  {{ row.skuName || '商品' }} × {{ row.quantity }}
                </span>
              </div>
            </div>
          </div>
        </template>
      </template>
    </el-dialog>

    <!-- 物流轨迹 -->
    <el-dialog v-model="traceVisible" title="物流轨迹" width="520px" append-to-body>
      <div v-if="traceLoading" class="trace-loading">正在加载轨迹…</div>
      <template v-else-if="currentTrace">
        <div class="trace-head">
          <div class="trace-head-main">
            <span class="trace-company">{{ currentTrace.company }}</span>
            <span class="yc-mono">{{ currentTrace.trackingNo }}</span>
            <span class="muted">{{ traceOrderNo }}</span>
          </div>
          <div class="trace-head-actions">
            <span class="trace-pill" :class="currentTrace.statusCode?.toLowerCase()">{{
              currentTrace.statusText || '已发货'
            }}</span>
            <el-button
              size="small"
              :loading="traceSyncing"
              :disabled="currentTrace.signed || currentTrace.legacy"
              @click="syncTraces"
              >刷新轨迹</el-button
            >
          </div>
        </div>
        <div v-if="currentTrace.nodes && currentTrace.nodes.length" class="trace-timeline">
          <div
            v-for="(node, i) in currentTrace.nodes"
            :key="node.nodeTime + node.statusCode"
            class="trace-node"
            :class="{ latest: i === 0 }"
          >
            <span class="trace-dot"></span>
            <div class="trace-node-body">
              <div class="trace-node-desc">{{ node.description }}</div>
              <div class="trace-node-meta">
                <span>{{ traceTime(node.nodeTime) }}</span>
                <span v-if="node.location">{{ node.location }}</span>
              </div>
            </div>
          </div>
        </div>
        <p v-else class="trace-loading">
          {{ currentTrace.legacy ? '历史订单暂无轨迹记录' : '暂无轨迹，揽收后会自动更新' }}
        </p>
        <p class="trace-hint">
          {{
            currentTrace.signed
              ? '包裹已签收，轨迹不再更新'
              : '读轨迹会自动同步，10 分钟内不重复拉取渠道'
          }}
        </p>
      </template>
      <p v-else class="trace-loading">该订单还没有包裹</p>
    </el-dialog>

    <!-- 发货登记物流 -->
    <el-dialog
      v-model="shipVisible"
      :title="shipForm.append ? '订单追加发货' : '订单发货'"
      width="560px"
    >
      <p class="ship-tip">
        订单 <span class="yc-mono">{{ shipForm.orderNo }}</span> ·
        {{
          shipProgressText(shipForm.shipped, shipForm.total)
        }}；本次发出的商品会在买家订单详情生成独立包裹与单号。
      </p>
      <div class="ship-lines">
        <div
          v-for="line in shipForm.lines"
          :key="line.orderItemId"
          class="ship-line"
          :class="{ done: line.remaining === 0 }"
        >
          <div class="ship-line-main">
            <span class="ship-line-name">{{ line.skuName }}</span>
            <span class="muted">下单 {{ line.quantity }} · 已发 {{ line.shipped }}</span>
          </div>
          <el-input-number
            v-model="shipForm.sends[line.orderItemId]"
            :min="0"
            :max="line.remaining"
            :disabled="line.remaining === 0"
            size="small"
            controls-position="right"
          />
        </div>
      </div>
      <el-form label-width="80px" @submit.prevent>
        <el-form-item label="快递公司" required>
          <el-select
            v-model="shipForm.company"
            filterable
            allow-create
            default-first-option
            placeholder="选择或直接输入快递公司"
            class="ship-select"
          >
            <el-option v-for="c in SHIP_COMPANIES" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="运单号" required>
          <el-input
            v-model="shipForm.trackingNo"
            placeholder="4–64 位字母、数字或短横线"
            maxlength="64"
            clearable
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <span class="ship-total">本次共 {{ sendCount }} 件</span>
        <el-button @click="shipVisible = false">取消</el-button>
        <el-button type="primary" :loading="shipSubmitting" @click="submitShip">确认发货</el-button>
      </template>
    </el-dialog>

    <!-- CSV 批量发货：一行一单、整单发完 -->
    <ShipImportDrawer v-model="shipImportVisible" @imported="load" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Refresh,
  View,
  Van,
  Upload,
  CircleClose,
  Tickets,
  Files,
  Search,
  Wallet,
  CircleCheck,
  RefreshLeft,
} from '@element-plus/icons-vue'
import { api, adminOrderTraces, adminSyncOrderTraces } from '../api'
import { formatAmount } from '../utils/money'
import {
  SHIP_COMPANIES,
  buildSendItems,
  buildShipLines,
  defaultSends,
  sendTotal,
  shipCellCompany,
  shipProgressText,
  validateShipInput,
  type ShipLine,
} from '../utils/shipment'
import { orderStatusDot, orderStatusText } from '../utils/orderStatus'
import { orderGoodsCount, orderGoodsThumb, orderGoodsTitle } from '../utils/orderGoods'
import ShipImportDrawer from '../components/ShipImportDrawer.vue'

const route = useRoute()
const router = useRouter()
const records = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
/**
 * 商品缩略图坏图记忆（按 URL 记）。演示商品的图是 H5 容器内的 /goods/*.svg，
 * 管理端站点拿不到（catch-all 会回 index.html 导致 decode 失败），失败后退首字占位。
 */
const badThumbs = ref<Record<string, boolean>>({})
const query = reactive({
  pageNo: 1,
  pageSize: 10,
  status: undefined as number | undefined,
  orderNo: '',
})
const tabStatus = ref(-1)
const overview = ref<any[]>([])
const detailVisible = ref(false)
const detail = ref<any>(null)

/** 物流轨迹弹层：与买家端分开实现，管理端多一个「刷新轨迹」。 */
const traceVisible = ref(false)
const traceLoading = ref(false)
const traceSyncing = ref(false)
const tracePackages = ref<any[]>([])
const traceSeq = ref(1)
const traceOrderNo = ref('')
const currentTrace = computed<any>(() => {
  const list = tracePackages.value
  return list.find((p: any) => Number(p.seq) === Number(traceSeq.value)) ?? list[0] ?? null
})

const shipImportVisible = ref(false)
const shipVisible = ref(false)
const shipSubmitting = ref(false)
const shipForm = reactive({
  id: 0,
  orderNo: '',
  append: false,
  shipped: 0,
  total: 0,
  company: '顺丰速运',
  trackingNo: '',
  lines: [] as ShipLine[],
  sends: {} as Record<number, number>,
})

const sendCount = computed(() => sendTotal(buildSendItems(shipForm.lines, shipForm.sends)))

function setFilter(status: number | undefined) {
  tabStatus.value = status ?? -1
  query.status = status
  query.pageNo = 1
  load()
}

function onTabChange(v: string | number | boolean | undefined) {
  const status = Number(v ?? -1)
  query.status = status === -1 ? undefined : status
  query.pageNo = 1
  load()
}

async function load() {
  loading.value = true
  try {
    const data: any = await api.get('/admin/orders', {
      params: {
        pageNo: query.pageNo,
        pageSize: query.pageSize,
        status: query.status,
        orderNo: query.orderNo.trim() || undefined,
      },
    })
    records.value = data.records
    total.value = Number(data.total)

    const counts = await Promise.all(
      [0, 1, 2, 3, 4, 5, 6].map(async s => {
        const res: any = await api.get('/admin/orders', {
          params: { pageNo: 1, pageSize: 1, status: s },
        })
        return Number(res.total || 0)
      }),
    )
    overview.value = [
      {
        label: '全部订单',
        value: counts.reduce((a, b) => a + b, 0),
        color: '#4f46e5',
        icon: Files,
        status: undefined,
      },
      { label: '待支付', value: counts[0], color: '#f59e0b', icon: Wallet, status: 0 },
      { label: '待发货', value: counts[1], color: '#8b5cf6', icon: Van, status: 1 },
      { label: '已完成', value: counts[3], color: '#10b981', icon: CircleCheck, status: 3 },
      { label: '退款中', value: counts[5], color: '#f43f5e', icon: RefreshLeft, status: 5 },
    ]
  } finally {
    loading.value = false
  }
}

function timeline(d: any) {
  const s = d.status
  // 退款中/已退款：资金流程优先，不再展示发货与收货节点
  if (s === 5 || s === 6) {
    return [
      { text: '订单创建', time: d.createdAt || '-', done: true },
      { text: '买家完成支付', time: d.payTime || '-', done: true },
      { text: '买家申请退款', time: '—', done: true },
      { text: s === 6 ? '退款完成' : '等待商家审核', time: '—', done: s === 6 },
    ]
  }
  return [
    { text: '订单创建', time: d.createdAt || '-', done: true },
    { text: '买家完成支付', time: d.payTime || '-', done: s >= 1 && s !== 4 },
    {
      text: '商家发货',
      time: s >= 2 && s !== 4 ? d.shipTime || '—' : '-',
      done: s >= 2 && s !== 4,
    },
    { text: '交易完成', time: s === 3 ? d.finishTime || '—' : '-', done: s === 3 },
  ]
}

function traceTime(value?: string | null): string {
  if (!value) return ''
  const text = String(value).replace('T', ' ')
  const m = text.match(/^(\d{4})-(\d{2})-(\d{2})\s+(\d{2}):(\d{2})/)
  return m ? `${m[2]}-${m[3]} ${m[4]}:${m[5]}` : text
}

async function loadTraces(orderId: number) {
  traceLoading.value = true
  try {
    const data: any = await adminOrderTraces(orderId)
    tracePackages.value = data?.packages || []
    traceOrderNo.value = data?.orderNo || ''
  } finally {
    traceLoading.value = false
  }
}

async function openTrace(seq: number) {
  traceSeq.value = seq
  traceVisible.value = true
  await loadTraces(detail.value.id)
}

async function syncTraces() {
  if (!detail.value) return
  traceSyncing.value = true
  try {
    const data: any = await adminSyncOrderTraces(detail.value.id)
    tracePackages.value = data?.packages || []
    ElMessage.success(`已同步，新增 ${Number(data?.added) || 0} 个节点`)
  } finally {
    traceSyncing.value = false
  }
}

async function openDetail(id: number) {
  detail.value = await api.get(`/admin/orders/${id}`)
  detailVisible.value = true
}

function packagesItemTotal(d: any): number {
  return (d?.items || []).reduce((sum: number, it: any) => sum + Number(it.quantity || 0), 0)
}

async function openShip(row: any) {
  const d: any = await api.get(`/admin/orders/${row.id}`)
  const lines = buildShipLines(d.items || [], d.packages, !d.packages?.length && !!d.shipNo)
  shipForm.id = row.id
  shipForm.orderNo = row.orderNo
  shipForm.append = Number(d.status) === 2
  shipForm.total = lines.reduce((sum, line) => sum + line.quantity, 0)
  shipForm.shipped = lines.reduce((sum, line) => sum + line.shipped, 0)
  shipForm.company = d.shipCompany || '顺丰速运'
  shipForm.trackingNo = ''
  shipForm.lines = lines
  shipForm.sends = defaultSends(lines)
  shipVisible.value = true
}

async function submitShip() {
  const check = validateShipInput(shipForm.company, shipForm.trackingNo)
  if (!check.ok) {
    ElMessage.warning(check.message || '请检查发货信息')
    return
  }
  const items = buildSendItems(shipForm.lines, shipForm.sends)
  if (sendTotal(items) === 0) {
    ElMessage.warning('请填写本次发货数量')
    return
  }
  shipSubmitting.value = true
  try {
    await api.put(`/admin/orders/${shipForm.id}/ship`, {
      company: check.company,
      trackingNo: check.trackingNo,
      items,
    })
    ElMessage.success('已发货，买家可在订单详情查看本次包裹')
    shipVisible.value = false
    await load()
  } finally {
    shipSubmitting.value = false
  }
}

async function doCancel(row: any) {
  await ElMessageBox.confirm(`取消订单 ${row.orderNo}？锁定库存将回补。`, '取消确认', {
    type: 'warning',
    confirmButtonText: '确认取消',
    cancelButtonText: '返回',
  })
  await api.put(`/admin/orders/${row.id}/cancel`)
  await load()
}

function doSearch() {
  query.pageNo = 1
  load()
}

onMounted(() => {
  // 从退款审核页「查看订单」带订单号跳进来时，直接按单号过滤
  const orderNo = route.query.orderNo
  if (typeof orderNo === 'string') query.orderNo = orderNo
  load()
})
</script>

<style scoped>
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.freight-note {
  display: block;
  font-size: 11px;
  color: #909399;
  margin-top: 2px;
}

.promo-note,
.promo-detail {
  color: #6d28d9;
}

.promo-detail small {
  color: #909399;
}

.points-earned {
  color: #059669;
  font-weight: 600;
}

.points-earned + small {
  margin-left: 2px;
  color: #909399;
  font-size: 11px;
}

.freight-zero {
  color: #047857;
}

.freight-refunded {
  color: #909399;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 14px;
  margin-bottom: 18px;
}
.stat-box {
  display: flex;
  align-items: center;
  gap: 13px;
  padding: 15px 18px;
  cursor: pointer;
  background: #fff;
  border: 1px solid var(--yc-border);
  border-radius: 12px;
  box-shadow: var(--yc-shadow);
  transition:
    transform 0.18s ease,
    border-color 0.18s ease;
}
.stat-box:hover {
  transform: translateY(-2px);
  border-color: color-mix(in srgb, var(--c) 40%, white);
}
.stat-box-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 11px;
  background: color-mix(in srgb, var(--c) 12%, white);
  color: var(--c);
  font-size: 18px;
}
.stat-box div:last-child {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stat-box span {
  font-size: 11px;
  color: var(--yc-muted);
}
.stat-box strong {
  font-size: 21px;
  font-weight: 700;
}
.order-search {
  width: 220px;
}
.ship-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 12px;
}
.ship-cell .yc-mono {
  font-size: 11px;
  color: var(--yc-muted);
}
.ship-time {
  display: block;
  font-size: 11px;
  white-space: nowrap;
}
.ship-progress {
  display: inline-block;
  margin-top: 2px;
  padding: 1px 6px;
  font-size: 10px;
  color: #6d28d9;
  background: #f1edff;
  border-radius: 4px;
  white-space: nowrap;
}
.ship-tip {
  margin: 0 0 14px;
  font-size: 12px;
  color: var(--yc-muted);
}
.ship-select {
  width: 100%;
}
.order-head {
  flex-wrap: wrap;
  gap: 12px;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 12px;
}
.head-note {
  font-size: 11px;
  color: #9ca3af;
  white-space: nowrap;
}
.table-body {
  padding: 4px 20px 20px !important;
}
.order-cell {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.order-no {
  font-weight: 600;
  color: #374151;
}
.order-cell small {
  font-size: 11px;
  color: #9ca3af;
}
.order-goods {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.goods-thumb {
  width: 34px;
  height: 34px;
  border-radius: 8px;
  object-fit: cover;
  flex: none;
  background: #f3f4f6;
}
.goods-thumb-empty {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  font-weight: 600;
  color: #9ca3af;
}
.goods-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.goods-name {
  font-size: 12px;
  color: #374151;
  max-width: 176px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.goods-count {
  font-size: 11px;
  color: #9ca3af;
}
.amount {
  font-size: 14px;
  font-weight: 700;
}
.muted {
  color: #9ca3af;
  font-size: 12px;
}
.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 4px 10px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
}
.status-pill.amber {
  background: #fef3c7;
  color: #b45309;
}
.status-pill.blue {
  background: #dbeafe;
  color: #1d4ed8;
}
.status-pill.purple {
  background: #ede9fe;
  color: #6d28d9;
}
.status-pill.green {
  background: #d1fae5;
  color: #047857;
}
.status-pill.gray {
  background: #f3f4f6;
  color: #6b7280;
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 18px;
}
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 46px 0 20px;
  color: #9ca3af;
}
.empty-state .el-icon {
  font-size: 42px;
  color: #c7d2fe;
  margin-bottom: 10px;
}
.empty-state p {
  font-size: 13px;
  margin: 0;
}

.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 18px;
  margin: -22px -24px 20px;
  background: linear-gradient(120deg, #eef2ff, #faf5ff);
  border-radius: 4px;
}
.detail-head p {
  margin: 6px 0 0;
  font-size: 11px;
  color: var(--yc-muted);
}
.detail-desc {
  margin-bottom: 22px;
}
.section-title {
  font-size: 13px;
  font-weight: 650;
  margin: 20px 0 14px;
}
.timeline {
  padding-left: 4px;
}
.ship-lines {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 16px;
}
.ship-line {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  background: #f9fafb;
  border: 1px solid var(--yc-border);
  border-radius: 8px;
}
.ship-line.done {
  opacity: 0.55;
}
.ship-line-main {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.ship-line-name {
  font-size: 13px;
  font-weight: 600;
  color: #374151;
}
.ship-line .muted {
  font-size: 11px;
  white-space: nowrap;
}
.ship-total {
  margin-right: auto;
  font-size: 12px;
  color: var(--yc-muted);
}
.package-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.package-row {
  padding: 10px 12px;
  border: 1px dashed #d8d5f5;
  border-radius: 8px;
  background: #fafaff;
}
.package-head {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
}
.package-seq {
  padding: 2px 8px;
  border-radius: 999px;
  background: #ede9fe;
  color: #6d28d9;
  font-weight: 600;
}
.package-items {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
}
.package-item {
  font-size: 11px;
  color: #6b7280;
}
.trace-loading {
  padding: 20px 0;
  text-align: center;
  font-size: 12px;
  color: var(--yc-muted);
}
.trace-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid #e0e7ff;
  border-radius: 8px;
  background: #f8faff;
}
.trace-head-main,
.trace-head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.trace-company {
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
  color: #1e1b4b;
}
.trace-pill {
  flex: none;
  white-space: nowrap;
  padding: 2px 10px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4338ca;
  font-size: 11px;
  font-weight: 600;
}
.trace-pill.signed {
  background: #dcfce7;
  color: #15803d;
}
.trace-pill.delivering {
  background: #dbeafe;
  color: #1d4ed8;
}
.trace-pill.transit {
  background: #e0e7ff;
  color: #4338ca;
}
.trace-pill.picked,
.trace-pill.null,
.trace-pill.undefined {
  background: #f1f5f9;
  color: #64748b;
}
.trace-timeline {
  margin-top: 14px;
  max-height: 340px;
  overflow-y: auto;
}
.trace-node {
  position: relative;
  display: flex;
  gap: 10px;
  padding-bottom: 14px;
}
.trace-node::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 12px;
  bottom: 0;
  width: 1px;
  background: #e5e7eb;
}
.trace-node:last-child {
  padding-bottom: 0;
}
.trace-node:last-child::before {
  display: none;
}
.trace-dot {
  flex: none;
  width: 9px;
  height: 9px;
  margin-top: 4px;
  border-radius: 50%;
  background: #d1d5db;
}
.trace-node.latest .trace-dot {
  background: #6d28d9;
  box-shadow: 0 0 0 3px rgba(109, 40, 217, 0.14);
}
.trace-node-desc {
  font-size: 12px;
  color: #6b7280;
  line-height: 1.5;
}
.trace-node.latest .trace-node-desc {
  color: #1e1b4b;
  font-weight: 600;
}
.trace-node-meta {
  display: flex;
  gap: 10px;
  margin-top: 2px;
  font-size: 11px;
  color: var(--yc-muted);
}
.trace-hint {
  margin: 12px 0 0;
  padding-top: 10px;
  border-top: 1px dashed #e5e7eb;
  font-size: 11px;
  color: var(--yc-muted);
  text-align: center;
}
@media (max-width: 1100px) {
  .stat-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
.flash-origin {
  margin-left: 6px;
  color: var(--yc-text-muted);
  font-size: 12px;
  text-decoration: line-through;
}
</style>
