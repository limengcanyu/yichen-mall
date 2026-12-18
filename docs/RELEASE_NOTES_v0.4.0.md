# 易宸商城 YiChen Mall v0.4.0 发布说明

发布日期：2026-12-18 · Tag：`v0.4.0`

本版主题：**售后闭环 + 工程效率**。补齐「买完不满意怎么办」这一环（整单退款），同时把性能、依赖、前端包体三件事收拾干净，让 v0.4 成为可对外演示的完整购物闭环。

## 亮点一：售后整单退款（M11）

- **买家端 H5**：订单列表新增「售后」页签（合并退款中 / 已退款）；待发货、待收货、已完成订单卡片出「申请退款」，进入订单详情可选 6 条原因 + 200 字补充说明提交；订单详情新增退款信息卡（退款单号、状态、金额、原因、申请与到账时间、拒绝理由），待审核期间可撤销。
- **管理端**：新增「退款审核」页 `/refunds`，按待审 / 已退 / 已拒 / 已撤销分桶，支持订单号过滤、详情抽屉、同意二次确认、拒绝必填理由（≤200 字）；订单管理补退款中 / 已退款筛选与退款专用时间线，工作台状态分布扩到 7 个状态并提示待审退款数。
- **后端**：新增 `oms_refund`（`V6__after_sale.sql`），订单状态机补 `5 退款中` / `6 已退款`。退款金额恒等订单实付（整单口径），可申请状态限定 1 已支付 / 2 已发货 / 3 已完成。
- **安全与并发**：申请时锁订单行并查待审单，杜绝重复申请；所有状态流转走条件更新，抢不到流转权直接提示「订单状态已变更」；拒绝 / 撤销的回退目标只认退款单快照 `order_status_before`，不会把已发货订单退回待支付。
- **一致性与留痕**：同意退款顺序为「先抢退款单状态 → 调渠道退款 → 回写退款号 → 回补库存并写 `pms_stock_log(change_type=5)` → 订单终态」，渠道失败整笔回滚、退款单仍待审核可重试；商品销量（已付款件数口径）不回退。
- **架构**：trade 只声明 `RefundGateway` 接口，payment 提供实现，避免 payment → trade 反向依赖；当前走 MOCK 渠道（退款号 `MRF + 支付单号`，天然幂等）。

## 亮点二：性能与容量基线（M10-1）

- 新增隔离压测环境 `docker-compose.perf.yml`（`perf` profile：独立库 `yichen_mall_perf` + Redis db 5 + `:8092` 独立容器，不碰演示数据），`scripts/load/` 提供数据集生成、k6 四场景脚本（分类树 / 热销列表 / 商品详情 / 下单链路）与一键编排 `run.sh`。
- 实测：分类树 1415 QPS、商品详情 1819 QPS、下单 122 单每秒；热销列表补 `V5` 复合索引后 QPS +67%、P95 −39%。完整口径见 `docs/性能基线_2026-12-18.md`。

## 亮点三：依赖与工具链跟进（M10-2）

- 后端：MyBatis-Plus 3.5.19、jjwt 0.13.0、maven-compiler-plugin 3.16、JaCoCo 0.8.16、Spotless 3.12。
- 前端：Vite 8、vitest 5、ESLint 10、eslint-plugin-vue 10、vue-tsc 3；GitHub Actions 升 checkout v7 / setup-java v6 / upload-artifact v7 / setup-node v5 / pages 系列。
- 明确不升并留档：Spring Boot 4.x、springdoc 3.x、vue-router 5.x、checkstyle 14.x、minio 9.x（理由见 `docs/设计_M10-2_依赖升级专项.md`）。

## 亮点四：管理端包体瘦身（M10-3）

- Element Plus 从全量注册改为按需引入（`unplugin-vue-components` + `ElementPlusResolver`），中文 locale 改由 `<el-config-provider>` 下发。
- 首屏 `index` chunk 1,092.83 kB → 251.17 kB（gzip 355 → 92），CSS 366.07 kB → 52.78 kB，构建 `>500 kB` 告警消失；顺带修掉 `Products.vue` 表单变量遮蔽导致主图写不进去的 bug。

## 兼容性与升级

- 表结构由 Flyway 自动迁移：新增 `V6__after_sale.sql`（`oms_refund`），老库无需清库，启动即升级。
- 无破坏性 API 变更；新增接口：`POST /api/orders/{id}/refund`、`GET /api/orders/{id}/refund`、`PUT /api/refunds/{id}/cancel`、`GET /api/admin/refunds`、`POST /api/admin/refunds/{id}/approve|reject`；`GET /api/admin/orders` 增 `orderNo` 参数；`GET /api/admin/dashboard` 的 `statusCounts` 扩到 0..6 并新增 `pendingRefund`。
- `/api/ping` 返回 `v0.4.0`；OpenAPI 版本号同步；管理端侧栏与 H5「我的」页版本角标同步。

## 验证结果

- 后端单测 **272** 项（34 类）全绿，Checkstyle 10 模块 0 违规。
- 前端 vitest：管理端 24、H5 34，合计 58；两端 lint、类型检查、生产构建通过。
- 端到端回归 **5 套 / 178 项断言**（商城 51 / 会员 24 / 评价 40 / 支付并发 23 / 售后退款 40），全部并入 CI 的 `E2E regression` job。
- GitHub Actions 三个 job（build / e2e / frontend）在 `5b5aa0f` 上均 success。

## 已知限制

- 售后仅整单退款：单品退款、退货物流、换货、售后期限仍在 v2。
- 支付与退款渠道均为 MOCK，微信 / 支付宝真实渠道需商户资质，保持占位。
