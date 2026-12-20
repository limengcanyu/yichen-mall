# AGENTS.md — 易宸商城（YiChen Mall）

> AI 编码工具（Claude Code / Cursor / Codex 等）自动读取的入口文件。**修改项目结构、技术栈、约定或接口后，必须同步更新本文件和 `docs/ai/` 下对应文档。**

## 项目速览

易宸商城——单店 B2C 开源电商系统，模块化单体，预留多租户。口号「易宸商城 · 易用的电商底座」。Apache-2.0。仓库/目录名 `yichen-mall`，与 `yichen-erp`、`yichen-pay`、`yichen-mes` 保持家族命名；此名字用户已定，不要改回。

- 技术栈：Java 17 / Spring Boot 3.5.x / MyBatis-Plus 3.5.19 / MySQL 8.4（yichen_mall）/ Redis 7；不用 Lombok；前端 Vue 3 + TS（管理后台 Element Plus、买家前台 H5 用 Vant 4）
- 应用端口 **8081**（8080 被另一项目占用）；**启停统一走 Docker Compose**（`./scripts/dev.sh start|stop|status|logs|demo|clean|reset`，无宿主机 java/vite 第二套流程）；MySQL 127.0.0.1:13306、Redis 127.0.0.1:16380、S3 9000/9001、管理后台 8082、H5 8083
- 构建：`mvn -B clean verify` 共 371 单测（改 pom 后必须 clean；两个 `@SpringBootTest` 要连库，先 `./scripts/dev.sh start`，单测走 `test` profile 指向 13306/16380）；起服务：`./scripts/dev.sh start`，改代码后 `./scripts/dev.sh rebuild app`
- e2e：`bash scripts/ci-e2e.sh` 一键跑商城/会员/评价/支付并发/售后退款/售后 v2 六套回归（自管启停与清卷，CI 的 `e2e` job 同款；跑完需重新 `dev.sh start` 才能继续开发）
- 压测：`bash scripts/load/run.sh`（隔离环境：独立库 `yichen_mall_perf` + Redis db 5 + `perf-app:8092`，不碰演示数据；约 15 分钟，`--keep` 保留现场，`--skip-build` 跳过重建）；脚本在 `scripts/load/`（`gen_dataset.py` / `k6/` / `explain.sql`），基线见 `docs/性能基线_2026-12-18.md`
- CI 三个并行 job：`build`（单测）、`E2E regression`（六套回归）、`frontend`（3 个前端 npm ci + 生产依赖审计 + lint + vitest + build，管理端 build 内置 `vue-tsc --noEmit`）；`.github/dependabot.yml` 每周跟进 Maven/npm/Actions 依赖
- 可观测性：Actuator 走**独立管理端口 8091**（compose 不发布，只能 `docker compose exec app curl 127.0.0.1:8091/actuator/health`），业务端口 /actuator 一律 404；`dev.sh status` 用 exec 探活。Swagger UI / OpenAPI 默认开在 8081（`http://localhost:8081/swagger-ui.html`），生产设 `SWAGGER_ENABLED=false` 关闭；nginx 对 `/actuator|/v3/api-docs|/swagger-ui` 直接 404
- 核心约定：售后按订单明细选件（`type` 1 仅退款 / 2 退货退款 / 3 换货），金额服务端按单价×件数重算；额度用 `oms_order.refunded_amount` 条件累加占用、拒绝/撤销释放，部分退款不改订单状态，本次申请覆盖剩余全部件数才进「退款中(5)」；同订单同时只允许一张进行中售后单（状态 0/4/5/6）；退货退款只走 `0 → 4 待买家退货 → 5 待商家收货 → 1`，商家确认收货才退款、按明细回补 `stock` 并写 `pms_stock_log(5)`；换货走 `0 → 4 → 5 → 6 待商家补发 → 7 换货完成`，金额恒 0、不占额度、不改订单状态，收货回补 `pms_stock_log(6)`、补发扣减 `pms_stock_log(7)`，换货完成件数同样占用可售后名额；换货支持换规格（`items[].exchangeSkuId`，仅 type=3 生效，校验同 SPU / 在售 / 非原 SKU，同价直接换、更便宜退差价、更贵先补差价），收货按**原 SKU** 回补、补发按**目标 SKU** 扣减，明细行 `exchange_sku_id/name/price` 落快照、换货单返回 `exchangeSummary`；差价方向 `diff_direction`（1 退 / 2 收）同一单只允许一种，补收走 `5→8 待买家补款→6`、补款单落 `oms_refund_pay`（`payNo={refundNo}P`，0→1 条件更新幂等，不改订单状态、不占额度）；订单「退款中(5) → 申请前状态」的回退目标只认退款单 `order_status_before`，销量不回退；支付回调走渠道验签 + 金额一致 + 时间戳窗口 + nonce 去重（`MockPaymentChannel`/`NotifyReplayGuard`），回调只能驱动 `transitStatus`；Controller 一律返回 `R<T>`；业务错误抛 `BizException`；金额用 BigDecimal；所有业务表必须带 tenant_id（默认0，MyBatis-Plus 租户插件自动追加条件，新表漏加会直接报未知列）与 deleted 逻辑删除；库存每次变动（下单锁定 / 支付扣减 / 取消回补 / 后台调库存）都要写 `pms_stock_log`（旁路，写失败只 warn 不阻断）；商品销量 `pms_spu.sold_count` 口径是「已付款件数」，取消/超时不回退；新免登录接口在 WebMvcConfig 放行；游客身份 = 服务端签名 clientId（浏览器不得自行生成），登录失败 5 次锁 15 分钟；发货时间 `oms_order.ship_time` 由 `OrderMapper.shipOrder` 与状态同一 UPDATE 原子写；拆包裹发货：一单可多次发货，`oms_order_package.package_no` 形如 `{orderNo}-P{seq}`、`seq` 从 1 自增（上限 20），累计已发件数按 `oms_order_package_item` 求和现算（不落冗余计数列，超发由服务端拒绝）；`oms_order.ship_company/ship_no` 只保留为首包裹摘要，追加包裹不改订单状态与 `ship_time`；自动确认收货由 `AutoConfirmTask` 轮询、`OrderMapper.autoConfirm` 条件更新（`status=2` 且 `COALESCE(ship_time, updated_at) <= now-N 天`）抢流转权，命中才写 `finish_time`，默认 10 天、`yichen.mall.order.auto-confirm-days<=0` 关闭；售后期限以 `oms_order.finish_time`（确认收货时间）为锚点，只约束「已完成」订单、由 `AfterSaleWindow` 统一判定（截止日含当天，`<=0` 不限制，空值放行），禁止在 Controller 或前端另算一套；订单状态流转必须走 `OrderMapper.transitStatus` 条件更新，禁止 `updateById` 整行覆盖（并发会丢失状态、重复回补库存）
- OpenAPI 注解（增量补齐，不搞一次性大扫）：新增或修改接口必须带 `@Tag`（Controller 级中文名 + 说明）与 `@Operation`（`summary` 一句话 + `description` 写口径、边界、副作用），参数用 `@Parameter`，请求/响应 DTO 的关键字段用 `@Schema`（`example`、`allowableValues`）；参考实现见 `StockLogController`、`SkuController`、`SkuStockRequest`。注解依赖由父 pom 以 `provided` 引入 `swagger-annotations-jakarta`，业务模块无需再声明
- 搜索与筛选：买家列表价格一律按「该 SPU 最低 SKU 价」口径（列表 `price`、`minPrice/maxPrice` 过滤、`priceAsc/priceDesc` 排序共用同一子查询表达式，禁止另算一套）；`keyword` 同时匹配名称与副标题、≤32 字；`sort` 未知值回落默认不报错；排序键必须带 `id DESC` 兜底，保证同价/同销量翻页稳定
- 鉴权分区：`/api/auth/login`、`/api/ping`、`/api/payments/notify/**`、`/api/mall/**`（公开浏览+游客会话）、`/api/member/auth/{register,login}` 免鉴权；`/api/admin/**` 仅 ADMIN、`/api/member/**` 仅 MEMBER；购物车/订单/支付/评价三角色按 userId 隔离；JWT claim 带 `role`（ADMIN/MEMBER/GUEST）
- 进度：M0~M10 全部完成 ✅（M0 骨架 / M1 鉴权+商品域 / M2 交易域 / M3 支付域 / M4 联调部署 / M5 开源发布 / M6 买家前台 H5 / M7 会员体系 / M8 商品评价 + 对象存储 / M9 体验与运营增强，v0.3.0 / M10 工程效率：性能基线、依赖升级、管理端包体瘦身，已随 v0.4.0 发布）；M11 售后与退款最小闭环已完成 ✅（只做整单退款：`oms_refund` + 订单状态 5 退款中 / 6 已退款 + `/api/orders/{id}/refund`、`/api/refunds/{id}/cancel`、`/api/admin/refunds`；买家 H5「售后」页签与申请/撤销，管理端 `/refunds` 审核页；v0.4.0 已发布）；M12 售后 v2 已完成 ✅（单品退款 + 退货物流：`V7` 加 `oms_refund_item`、`oms_refund` 扩类型/退货物流/收货字段、`oms_order.refunded_amount`；`/api/orders/{id}/refunds`、`/api/refunds/{id}/return`、`/api/admin/refunds/{id}/receive`；买家 H5 多售后卡与明细选择/退货物流弹层，管理端「售后与退款」页；`scripts/refund_v2_e2e.py` 65 项；v0.5.0 发布）；M13 售后期限已完成 ✅（`V8` 加 `oms_order.finish_time`，确认收货原子写时间；已完成订单「确认收货 + N 天」内可申请，默认 15 天、`yichen.mall.after-sale.window-days<=0` 不限制，已发货在途不设限，`finish_time` 为空放行；详情返回 `finishTime/afterSaleWindowDays/afterSaleDeadline/afterSaleDaysLeft/afterSaleExpired`；买家 H5 超期隐藏入口，`scripts/refund_v2_e2e.py` 扩到 77 项；v0.6.0 发布）；M14 自动确认收货已完成 ✅（`V9` 加 `oms_order.ship_time`，发货原子写时间并回填历史已发货订单；`AutoConfirmTask` 每 60s 轮询，发货满 10 天仍未确认的订单自动转「已完成」并写 `finish_time`，售后期限从自动确认起算；`<=0` 关闭；详情返回 `shipTime/autoConfirmDays/autoConfirmAt`；买家 H5 待收货提示预计自动确认日期，管理端列表/详情补发货时间；`scripts/refund_v2_e2e.py` 扩到 86 项；v0.7.0 发布）；M15 换货已完成 ✅（`V10` 加补发物流三列，`refund_type=3`、状态 6/7；申请金额恒 0 且不占额度不改订单，收货回补流水 6、`POST /api/admin/refunds/{id}/reship` 补发扣减流水 7 并转换货完成；买家 H5 三型售后与六步时间线，管理端待补发/换货完成页签与补发弹层；`V11` 统一 4 张表排序规则修 `Illegal mix of collations`；`scripts/refund_v2_e2e.py` 扩到 109 项；v0.8.0 发布）；M16 换规格换货已完成 ✅（`V12` 给 `oms_refund_item` 加目标 SKU 三列；`exchangeSkuId` 仅换货生效，同 SPU/在售/非原规格/等价四道校验；收货回补原 SKU、补发扣减目标 SKU；H5 规格弹层与「原 → 新」展示，管理端「换为」列与补发清单；`scripts/refund_v2_e2e.py` 扩到 131 项；v0.9.0 发布）；M17 换规格退差价已完成 ✅（`V13` 给 `oms_refund` 加 `diff_amount/diff_refund_no/diff_refund_time`；差价逐行 `(成交单价 − 目标现价) × 件数` 汇总，不占退款额度；补发完成时按 `{refundNo}D` 幂等原路退回，失败整单回滚；H5/管理端展示差价与凭证；`scripts/refund_v2_e2e.py` 扩到 143 项；v0.10.0 发布）；M18 换规格补收差价已完成 ✅（`V14` 给 `oms_refund` 加 `diff_direction/diff_pay_time` 并建 `oms_refund_pay` 补款单表；状态加 `8 待买家补款`，换货收货按方向分流 `5→8` / `5→6`，补款到账才 `8→6` 补发；补款接口 `GET/POST /api/refunds/{id}/diff-pay`、`POST /api/refunds/{id}/diff-pay/{payNo}/confirm`、`POST /api/payments/notify/diff/{channel}`、`POST /api/admin/refunds/{id}/diff-pay/offline`；H5 贵规格可选与立即补款，管理端待补款页签与线下收款；`scripts/refund_v2_e2e.py` 扩到 167 项；v0.11.0 发布）；M19 订单发货物流已完成 ✅（`V15` 给 `oms_order` 加 `ship_company/ship_no`（可空、历史不回填）；`PUT /api/admin/orders/{id}/ship` body 改必填 `{company, trackingNo}`，状态/`ship_time`/承运商/单号同一条 `shipOrder` 条件 UPDATE 原子写；运单号去空白转大写、4–64 位仅 `[A-Z0-9-]`；买卖双方订单详情与列表返回 `shipCompany/shipNo`；H5 物流卡带复制、管理端「发货信息」列 + 发货弹层；`scripts/refund_v2_e2e.py` 扩到 179 项；v0.12.0 发布）；M20 拆包裹发货已完成 ✅（`V16` 建 `oms_order_package` / `oms_order_package_item`；`PUT /api/admin/orders/{id}/ship` 加可选 `items:[{orderItemId,quantity}]`，省略=剩余全部，首包裹在一条 `shipOrder` UPDATE 里写状态 `1→2`、`ship_time` 与订单级摘要，追加包裹只插包裹行、不改状态与 `ship_time`；累计已发按包裹明细求和、超发拒绝、重复明细合并、包裹上限 20；买卖详情加 `packages/allShipped/shippedItemCount`，历史单合成 `legacy` 包裹，管理端列表加 `packageCount/shippedItemCount/itemCount/allShipped`；H5 包裹列表与未发完提示、管理端按明细发货弹层与包裹分组；`scripts/refund_v2_e2e.py` 扩到 200 项；v0.13.0 发布）；M21 搜索与筛选已完成 ✅（`GET /api/mall/spus` 新增 `minPrice/maxPrice`，`keyword` 同时匹配 `name` 与 `sub_title`（trim、≤32 字），`sort` 扩为 `newest`（默认）/`sales`/`priceAsc`/`priceDesc`（未知值回落默认）；价格区间按每个 SPU 的最低 SKU 价过滤，与列表展示价同一口径，倒挂/负价报中文业务错误；H5 新增 `CatalogFilter` 筛选条与价格弹层、搜索页上拉加载、分类页「加载更多」，`utils/catalog.ts` 纯函数 + 单测；`scripts/mall_e2e.py` 扩到 64 项；v0.14.0 发布）。文档站已上线 https://limengcanyu.github.io/yichen-mall/ 。**暂缓事项（当前不排期）**：微信/支付宝真实渠道接入（需商户资质/密钥，现为 MOCK）、demo 云部署（需用户提供云服务器或托管平台账号）
- 一键启动：`./scripts/dev.sh start`（= `docker compose up -d --build`）→ 买家前台 http://localhost:8083、管理后台 http://localhost:8082（nginx 代理 /api 到 app:8081）、MySQL 13306、Redis 16380、S3 9000/9001（均绑 127.0.0.1，demo 无密码）；表结构由 Flyway 启动时迁移（`yichen-mall-server/src/main/resources/db/migration/V*.sql`，老库自动 baseline 到 V1），商品表为空时自动播种演示数据
- 买家身份：游客 clientId（localStorage 持久化）→ 稳定负数 userId 映射，交易域（购物车/订单/支付/评价）复用同一套接口；注册/登录后游客资产自动迁移到会员 ID
- 不做清单：营销、分销、多商家、国际化 → 全部 v2（评价已完成）；售后只提前了「整单退款 + 单品退款/退货物流 + 售后期限 + 自动确认 + 换货（含换规格、退差价 M17、补收差价 M18）」，退货物流跟踪仍留 v2；订单自动确认已做（M14），物流签收、发货提醒仍留 v2

## 详细文档（按需加载）

| 文档 | 何时读 |
|------|--------|
| [docs/ai/PROJECT.md](docs/ai/PROJECT.md) | 了解项目背景、功能清单、里程碑进度、暂缓事项与后续要点 |
| [docs/ai/ARCHITECTURE.md](docs/ai/ARCHITECTURE.md) | 改动架构、模块依赖、库表、鉴权设计前 |
| [docs/ai/DEVELOPMENT.md](docs/ai/DEVELOPMENT.md) | 写代码前（代码规范、测试规范、**踩坑记录**、Git 约定） |
| [docs/ai/API.md](docs/ai/API.md) | 涉及已有接口或新增接口时（清单+示例+错误码） |

完整规划（M0~M5、MVP 范围）在项目内 `docs/开源电商系统规划.md`。

## 代码规范工具链（提交前必看）

仓库已接入自动化规范检查，**提交时 pre-commit 会自动运行**：

- **后端**：`mvn verify` 绑定 Spotless（validate 阶段，格式化空白/换行）与 Checkstyle（verify 阶段，静态检查，规则见 `config/checkstyle/checkstyle.xml`）。手写 getter/setter、无 Lombok、常量全大写（`log`/`logger` 例外）。
- **前端**：管理端 Element Plus **按需引入**（`unplugin-vue-components` + `ElementPlusResolver`，模板里 `<el-*>` 与 `v-loading` 自动注册并注入样式，不要再 `app.use(ElementPlus)` 或引全量 CSS；新增组件直接写标签即可，`src/components.d.ts` 为自动生成、需入库；`ElMessage`/`ElMessageBox` 这类函数式 API 的样式在 `main.ts` 显式引入）。两个 UI 各有 ESLint 10 flat config + Prettier（无分号、单引号、2 空格）。运行 `npm run lint` / `npm run format` / `npm run test`（vitest，只测 `src/utils/*.ts` 纯函数，`*.spec.ts` 与被测文件同目录；页面逻辑尽量抽到 utils 再测，不引 jsdom/组件测试）。管理端 `npm run build` = `vue-tsc --noEmit && vite build`，**类型错误会直接挡住构建**（曾靠它发现 `Products.vue` 里 `const form = new FormData()` 遮蔽 `reactive(form)` 导致主图写不进去的 bug）
- **pre-commit**：根目录 husky + lint-staged，暂存文件自动跑 prettier/eslint --fix 与 Spotless。新克隆后先 `npm install`（触发 husky 安装钩子）。
- **注意**：`semi: false` 下 Vue 模板内联事件不要写多语句（用方法封装），否则 Prettier 拆行会丢分号导致编译失败。

## 高频踩坑（先看这里）

1. MP 3.5.9+ 分页插件需单独引入 `mybatis-plus-jsqlparser`
2. 自定义 parent 必须开 compiler `<parameters>true</parameters>`，且改 pom 后要 `mvn clean` 才生效
3. 不用 Lombok（JDK 25 兼容性），getter/setter 手写
4. 8080 端口与 yichen-postgres/yichen-redis 容器属于另一项目 yichen-erp-admin，勿动
5. app 容器入口是 `docker/entrypoint.sh`（chown uploads 卷 → `gosu mall` 降权，进程 uid 10001）；改 `Dockerfile` 时别把 ENTRYPOINT 改回直连云 java，否则又变 root 运行
6. 状态机校验必须用订单**实际状态** `OrderStatus.of(order.getStatus()).checkTransitTo(target)`，不能写死枚举常量（M2 踩过：写死 UNPAID 导致已支付订单可被取消）
