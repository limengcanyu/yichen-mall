// M10-1 下单链路压测（游客会话 → 加购 → 下单 → 查订单）
//
// 每个迭代都新建一个游客身份：购物车是 Redis Hash，按 userId 存，
// 复用同一个 token 会让 50 个 VU 互相覆盖购物车，测出来的是锁竞争而不是下单路径。
//
// 「库存不足」是合法业务响应（code=1000），计入业务拒绝计数，不算失败；
// 只有 5xx / 连接错误 / 超时算传输层失败。
import http from 'k6/http'
import { check } from 'k6'
import { Counter, Trend } from 'k6/metrics'

const BASE = __ENV.BASE || 'http://127.0.0.1:8092'
const VUS = Number(__ENV.VUS || 50)
// 稳态时长可由 -e HOLD=20s 覆盖，用于冒烟（默认 120s 才够让分位数稳定）
const HOLD = __ENV.HOLD || '120s'

const orderOk = new Counter('order_created')
const orderBizReject = new Counter('order_biz_reject')
const orderLatency = new Trend('order_total_latency', true)

export const options = {
  scenarios: {
    order: {
      executor: 'ramping-vus',
      exec: 'order',
      startVUs: 0,
      stages: [
        { duration: '30s', target: VUS },
        { duration: HOLD, target: VUS },
        { duration: '30s', target: 0 },
      ],
      gracefulStop: '10s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    // 整条下单链路（4 次请求）的端到端耗时
    order_total_latency: ['p(95)<1200'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

const JSON_HEADERS = { 'Content-Type': 'application/json' }

// setup：抓一批「有库存」的 SKU（详情接口带 stock），供各 VU 随机挑选
export function setup() {
  const skuIds = []
  const spuIds = []
  for (let p = 1; p <= 4; p++) {
    const list = http.get(`${BASE}/api/mall/spus?pageNo=${p}&pageSize=50&sort=sales`).json()
    for (const r of (list.data && list.data.records) || []) {
      spuIds.push(r.id)
    }
  }
  // 采集到 200 个有库存的 SKU：再少的池子会被压测的高速下单打成「库存不足」，
  // 那样测出来的就不是下单路径而是库存耗尽——业务拒绝虽合法，但会让样本变窄。
  for (const id of spuIds) {
    const detail = http.get(`${BASE}/api/mall/spus/${id}`).json()
    const skus = (detail.data && detail.data.skus) || []
    for (const s of skus) {
      if (s.stock > 50) {
        skuIds.push(s.id)
      }
    }
    if (skuIds.length >= 200) {
      break
    }
  }
  if (skuIds.length === 0) {
    throw new Error('setup 未找到有库存的 SKU，检查数据集')
  }
  return { skuIds }
}

export function order(data) {
  const start = Date.now()

  const guest = http.post(`${BASE}/api/mall/guest`, JSON.stringify({}), {
    headers: JSON_HEADERS,
    tags: { name: 'POST /api/mall/guest' },
  })
  const guestOk = check(guest, { '游客会话 code=0': (r) => r.status === 200 && r.json().code === 0 })
  if (!guestOk) {
    return
  }
  const token = guest.json().data.token
  const auth = { ...JSON_HEADERS, Authorization: `Bearer ${token}` }

  const skuId = data.skuIds[Math.floor(Math.random() * data.skuIds.length)]

  const cart = http.post(`${BASE}/api/cart/items`, JSON.stringify({ skuId, quantity: 1 }), {
    headers: auth,
    tags: { name: 'POST /api/cart/items' },
  })
  const cartOk = check(cart, { '加购 code=0': (r) => r.status === 200 && r.json().code === 0 })
  if (!cartOk) {
    return
  }

  const created = http.post(`${BASE}/api/orders`, JSON.stringify({ skuIds: [skuId] }), {
    headers: auth,
    tags: { name: 'POST /api/orders' },
  })
  const body = created.json()
  const success = created.status === 200 && body && body.code === 0
  const bizReject = created.status === 200 && body && body.code === 1000
  check(created, { '下单返回业务结果（成功或库存不足）': () => success || bizReject })
  if (success) {
    orderOk.add(1)
    const orderId = body.data.orderId
    const detail = http.get(`${BASE}/api/orders/${orderId}`, {
      headers: auth,
      tags: { name: 'GET /api/orders/{id}' },
    })
    check(detail, { '订单详情 code=0': (r) => r.status === 200 && r.json().code === 0 })
  } else if (bizReject) {
    orderBizReject.add(1)
  }

  orderLatency.add(Date.now() - start)
}
