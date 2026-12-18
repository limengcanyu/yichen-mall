// M10-1 读场景压测（分类树 / 首页热销列表 / 商品详情）
//
// 一次只压一个场景，通过 -e SCENARIO=tree|list|detail 选择：
// 分开跑是为了让每个场景的 P95 不受另外两个接口的 CPU 争抢污染。
//
//   docker run --rm -i --network host -v "$PWD/scripts/load/k6:/scripts" \
//     -v "$PWD/.perf-out:/out" grafana/k6 run /scripts/browse.js \
//     -e BASE=http://127.0.0.1:8092 -e SCENARIO=list --summary-export=/out/list-summary.json
import http from 'k6/http'
import { check } from 'k6'

const BASE = __ENV.BASE || 'http://127.0.0.1:8092'
const SCENARIO = __ENV.SCENARIO || 'list'
const VUS = Number(__ENV.VUS || 50)
// 稳态时长可由 -e HOLD=20s 覆盖，用于冒烟（默认 120s 才够让分位数稳定）
const HOLD = __ENV.HOLD || '120s'

// 阶段：30s 爬坡 → HOLD 稳态 → 30s 收尾。
// 稳态取 120s 是为了让 MySQL 的 buffer pool 与 JIT 都进入稳定态，再取分位数。
const stages = [
  { duration: '30s', target: VUS },
  { duration: HOLD, target: VUS },
  { duration: '30s', target: 0 },
]

const execMap = { tree: 'tree', list: 'list', detail: 'detail' }

export const options = {
  scenarios: {
    [SCENARIO]: {
      executor: 'ramping-vus',
      exec: execMap[SCENARIO],
      startVUs: 0,
      stages,
      gracefulStop: '5s',
    },
  },
  thresholds: {
    // 只把「HTTP 层失败」（5xx / 连接错误 / 超时）当失败；
    // 业务码由各场景的 check 单独断言，避免把业务拒绝混进传输层指标。
    http_req_failed: ['rate<0.01'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

// setup 在压测前跑一次：拿到真实存在的上架商品 ID，避免详情场景 404 污染数据。
export function setup() {
  const ids = []
  for (let p = 1; p <= 8; p++) {
    const res = http.get(`${BASE}/api/mall/spus?pageNo=${p}&pageSize=25&sort=sales`)
    const body = res.json()
    if (body && body.data && body.data.records) {
      for (const r of body.data.records) {
        ids.push(r.id)
      }
    }
  }
  if (ids.length === 0) {
    throw new Error('setup 未取到商品 ID，检查 BASE 与数据集是否已灌入')
  }
  return { ids }
}

function ok(res) {
  const b = res.json()
  return res.status === 200 && b && b.code === 0
}

export function tree() {
  const res = http.get(`${BASE}/api/mall/categories`, {
    tags: { name: 'GET /api/mall/categories' },
  })
  check(res, { '分类树 code=0': () => ok(res) })
}

export function list() {
  // 首页「热销推荐」是下拉加载：80% 第一页、20% 第二/三页，贴近真实浏览深度。
  // 深分页（page 200 级）的代价单独在报告里实测，不混进首页指标——混进来测的是
  // MySQL 对 OFFSET 的退化，而不是首页体验。固定第一页又会全部命中 buffer pool 最热页，
  // 所以保留 20% 的二三页作为缓冲池外样本。
  const r = Math.random()
  const pageNo = r < 0.8 ? 1 : r < 0.9 ? 2 : 3
  const res = http.get(`${BASE}/api/mall/spus?pageNo=${pageNo}&pageSize=20&sort=sales`, {
    tags: { name: 'GET /api/mall/spus(sort=sales)' },
  })
  check(res, { '热销列表 code=0': () => ok(res) })
}

export function detail(data) {
  const id = data.ids[Math.floor(Math.random() * data.ids.length)]
  const res = http.get(`${BASE}/api/mall/spus/${id}`, {
    tags: { name: 'GET /api/mall/spus/{id}' },
  })
  check(res, { '商品详情 code=0': () => ok(res) })
}
