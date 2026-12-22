# 易宸商城 YiChen Mall v0.29.0

发布日期：2026-12-22 · Tag：`v0.29.0`

> 主题：**性能与依赖收口** —— 不加新功能，把「全量体检」列出的 4 个 P2 与 2 个 P3 一次清掉：H5 首屏瘦一半、nginx 开压缩与强缓存、依赖补到最新、支付单改成条件更新、两端补 404 兜底、连接池显式配置、OpenAPI 注解补齐到 100%，并重跑压测留下新基线。

## 亮点

### 1. H5 从「全量 Vant」改成按需引入

`unplugin-vue-components` + `VantResolver` 接管组件与样式，`main.ts` 去掉 `app.use(Vant)` 与 `vant/lib/index.css`，函数式 API（Toast / Dialog / ImagePreview）显式引各自样式。

| 指标 | 改造前 | 改造后 | 变化 |
|------|--------|--------|------|
| 首屏 CSS | 199.70 kB（gzip 53.73） | **78.68 kB**（gzip 35.85） | −60.6% |
| 首屏 JS | 384.34 kB（gzip 137.87） | **195.51 kB**（gzip 73.87） | −49.1% |
| gzip 合计 | 191.60 kB | **109.72 kB** | −42.7% |
| dist 体积 | 940 KB | 804 KB | −14% |

26 种 `van-*` 组件全部保留，逐页截图核对无样式缺失；未使用的组件类名（calendar / cascader / coupon-list / area / swipe-cell）在产物里为 0。

### 2. nginx：压缩 + 强缓存 + no-cache 分层

`docker/nginx.conf`（管理端与 H5 共用）新增：

- `gzip on`（level 6、min_length 1024、`gzip_vary`、`gzip_proxied any`，含 JS/CSS/JSON/SVG）；
- `location ^~ /assets/` → `Cache-Control: public, max-age=31536000, immutable`（Vite 文件名带 hash，可永久缓存）；
- `location = /index.html` → `no-cache`（发版立即生效，不用等缓存过期）。

实测 H5 首屏裸传 **584.0 KB → 108.9 KB（−81%）**；`/api/ping` 经 8082 代理正常，`/actuator/health`、`/uploads/` 仍 404 且带安全头。

### 3. 依赖升级

| 依赖 | 旧 | 新 |
|------|----|----|
| Spring Boot | 3.5.7 | **3.5.16** |
| springdoc-openapi | 2.10.1 | **2.10.2** |
| swagger-annotations-jakarta | 2.2.55 | **2.2.56** |
| axios | 1.7.9 | **1.22.0** |
| element-plus | 2.9.1 | **2.14.10** |
| vant | 4.9.20 | **4.10.2** |
| vue | 3.5.13 | **3.5.48** |
| vite | 8.4.4 | **8.4.5** |
| vue-tsc | 3.4.3 | **3.4.4** |

体积仅有 +2% 级别的小幅回升（管理端首屏 JS 256.17 → 261.74 kB，element-plus 2.14 带来），未抵消前两项收益。

### 4. 支付单状态改条件更新（并发正确性）

`oms_pay_record` 原来用 `updateById` 整行覆盖写状态。用户点「我已支付」、渠道回调、超时关单同时到达时，后写者可能把已终态的支付单改回旧状态。

现在只走两条条件更新：`PayRecordMapper.markSuccess`（`SET status=1, pay_time, callback_body WHERE id=? AND status=0 AND deleted=0`）与 `markClosed`（`status=3`）。**0 行时回查现值**：已经成功就幂等返回（不重复扣库存、不重复结算积分），其它状态抛非业务异常让订单状态一起回滚。语义与 `OrderMapper.transitStatus` 对齐。

### 5. 体验与稳定性小修

- **两端 404 兜底**：H5 未匹配路由 → `#/home`，管理端 → `#/dashboard`（未登录再被守卫送到 `#/login`）；手输错 hash 不再白屏。
- **连接池显式化**：`spring.datasource.hikari` → max 20 / min 5 / 建连 3s / 校验 2s / idle 10min / lifetime 30min。此前全默认（10 连接、30s 建连超时），并发 e2e 与压测会排队。核对口径：`actuator/metrics/hikaricp.connections.max` = 20。

### 6. OpenAPI 补齐到 100% + 新压测基线

- 16 个 Controller 补 `@Tag` / `@Operation`，覆盖率 **96/143（67.1%）→ 143/143（100%）**，`/v3/api-docs` 47 个 tag、143 个操作全部有 `summary`。`description` 统一写「鉴权要求 + 边界 + 副作用」，不复制代码注释。
- 压测重跑（`scripts/load/run.sh`）：分类树 **5081 次/秒**（P95 16.2 ms）、热销 **874**（P95 94.1 ms）、详情 **1894**（P95 50.8 ms）、下单 **175 单/秒**，四场景传输层失败率均 **0%**。相比 v0.3.0 基线：分类树 +259%、热销 +16%、详情 +4%、下单 +43%。新基线见 `docs/性能基线_2026-12-22.md`，含归因边界说明。

## 升级说明

无数据库迁移（schema 停在 **V29**），无接口破坏性变更（只加注解与 `description`）。

- 已部署环境要吃到 nginx 收益，需重建两个前端镜像：`./scripts/dev.sh rebuild web && ./scripts/dev.sh rebuild app-ui`。
- 连接池参数是对所有环境生效的默认值；如单机内存紧张可自行下调 `spring.datasource.hikari.maximum-pool-size`。

## 验证

| 层 | 结果 |
|----|------|
| 后端 | `mvn clean verify` BUILD SUCCESS，**623 单测**（v0.28.0 为 620，新增 3 条支付单 0 行分支用例） |
| e2e | `scripts/ci-e2e.sh` **20 套 1197 项全绿** |
| 管理端 | eslint 0 告警、`vue-tsc` 通过、vitest **214**、build 通过 |
| H5 | eslint 0 告警、`vue-tsc` 通过、vitest **256**、build 通过 |
| OpenAPI | `/v3/api-docs` 143/143 操作有 summary，缺 0 条 |
| 压测 | 四场景失败率 0%，资源与索引证据见基线文档 |

## 已知可优化项（本版不做）

- 分页 `COUNT(*)` 在 5000 SPU 上单次 6.99 ms、压测期被调 15.7 万次，是慢查询累计耗时第一；后续方向是列表总数缓存或近似总数。
- 三个低覆盖模块（member / framework / system）的覆盖率仍低于 60%，留给后续补测。
