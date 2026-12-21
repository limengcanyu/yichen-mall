# PROJECT.md — 项目背景与进度

## 项目是什么

易宸商城（YiChen Mall）——单店 B2C 开源电商系统，Java 后端底座。

- **名字寓意**：易＝《易经》三义——简易（开箱即用）、变易（业务灵活可扩展）、不易（核心稳定）；宸＝北辰之居、"居其所而众星共之"，暗合开源社区众星拱月之意。用户明确要求永久沿用此名字，不要改名。
- **口号**：易宸商城 · 易用的电商底座
- **业务模式**：先单店 B2C，架构预留多租户（多商家）扩展能力；首版不实现店铺体系与分账结算。
- **目标用户**：自建电商能力的中小商家、需要可二次开发电商底座的企业开发者。
- **差异化**：模块化单体（比微服务版 mall 易部署、比 litemall 规范）、Docker 一键部署、完善的二次开发文档。
- **许可证**：Apache-2.0。

## 功能清单

### 已实现（M1）

- 统一响应/异常体系（R、PageResult、ResultCode、BizException、全局异常处理）
- 管理端登录鉴权：账密登录 + JWT，初始管理员自动创建
- 商品分类：创建/更新/逻辑删除/树形查询（删除时校验子分类）
- 商品管理：SPU + SKU 一次性创建、分页查询（按分类/名称筛选）、详情、上下架

### 开发中规划

| 里程碑 | 内容 | 状态 |
|--------|------|------|
| M0 工程骨架 | Maven 多模块、统一响应/异常、CI、LICENSE/README | ✅ 完成（15ab88c） |
| M1 用户与商品域 | 登录鉴权、分类树、SPU/SKU 管理 | ✅ 完成（7d24fa2） |
| M2 交易域 | 购物车（Redis Hash）、订单状态机（待支付→已支付→已发货→已完成/已取消）、库存锁定/扣减/回补、订单超时自动关闭 | ✅ 完成 |
| M3 支付 | 支付单/支付记录（oms_pay_record）、渠道策略抽象（PaymentChannel：mock 已实现，wechat/alipay 占位）、幂等确认、webhook 回调入口 | ✅ 完成 |
| M4 联调部署 | 管理后台前端（Vue3+TS+Element Plus：登录/分类/商品/订单）、Docker Compose 一键部署（app+web+mysql+redis，nginx 反代） | ✅ 完成 |
| M5 开源发布 | README 品牌故事、CHANGELOG、CONTRIBUTING、Issue/PR 模板、VitePress 文档站、Release v0.1.0（git tag） | ✅ 完成 |
| M6 买家前台 | H5 商城（Vue3+Vant4：首页/分类/详情/购物车/结算/支付/订单/我的）、游客免注册身份、公开商品接口（分类树/商品列表/详情，仅上架）、JWT 角色隔离（GUEST 不能访问 /api/admin/**）、演示数据与品牌化商品图 | ✅ 完成 |
| M7 会员体系 | 手机号注册登录、游客资产（Redis 购物车 + 负数 userId 订单）迁移到会员 ID、收货地址簿与下单快照、JWT 三角色（ADMIN/MEMBER/GUEST）隔离 | ✅ 完成 |
| M8 评价与存储 | 商品评价（提交/审核/回复/评分汇总/星级分布）、买家图片上传、对象存储（RustFS 默认 S3 兼容，保留 local 回退）、文档站上线 GitHub Pages | ✅ 完成 |
| M9 体验与运营增强 | 库存流水后台页面（`/stock-logs`）、下单前库存预校验、购物车失效商品区、首页运营位可配置（`sys_banner` + `/banners`）、首页热销推荐（`sort=sales`）；v0.3.0 发布 | ✅ 完成（10d4ef6 起，v0.3.0 收口） |
| M10-1 性能与容量基线 | 隔离压测环境（`docker-compose.perf.yml` + `scripts/load/`）、k6 四场景基线、慢 SQL 与 EXPLAIN 复核、`V5` 热销列表索引（QPS +67%、P95 −39%）；详见 `docs/性能基线_2026-12-18.md` | ✅ 完成（61ad924） |
| M10-2 依赖与工具链升级 | MyBatis-Plus 3.5.19 / jjwt 0.13 / Spotless 3.12、Vite 8 / vitest 5 / ESLint 10 / vue-tsc 3、Actions v7 系列；Spring Boot 4、springdoc 3、vue-router 5、checkstyle 14、minio 9 不升留档；详见 `docs/设计_M10-2_依赖升级专项.md` | ✅ 完成（1255123） |
| M10-3 管理端包体瘦身 | Element Plus 按需引入（`unplugin-vue-components`）+ `el-config-provider` 下发 locale；首屏 JS 1,092.83 → 251.17 kB、CSS 366.07 → 52.78 kB，告警消失；详见 `docs/设计_M10-3_管理端包体瘦身.md` | ✅ 完成（de139ad） |
| M11 售后与退款最小闭环 | 只做整单退款（金额取订单实付）：`oms_refund` + 接口、订单状态 5 退款中 / 6 已退款、退款渠道网关（trade 声明接口、payment 实现）、同意退款回补库存并写流水 `change_type=5`；买家 H5 申请/撤销/退款信息卡，管理端退款审核页（分桶 + 详情抽屉 + 同意/拒绝）、订单页与工作台补退款状态；`scripts/refund_e2e.py` 40 项并入 CI；详见 `docs/设计_M11-售后与退款最小闭环.md` | ✅ 完成（6fa44cc / 7549d9a / 24ae001 / 5b5aa0f）；v0.4.0 发布 |

| M12 售后 v2：单品退款 + 退货物流 | 按订单明细选件申请（`type` 1 仅退款 / 2 退货退款），金额服务端按单价×件数重算；`oms_refund` 扩 type/退货物流/收货字段，新表 `oms_refund_item`，`oms_order.refunded_amount` 条件累加额度；部分退款不改订单状态，覆盖剩余全部件数才进 5 退款中；退货退款走 `0 → 4 待买家退货 → 5 待商家收货 → 1`，确认收货才退款并回补库存；买家 H5 多售后卡/类型与明细选择/退货物流弹层，管理端「售后与退款」6 概览卡 + 7 状态页签 + 明细抽屉 + 确认收货/验货不符；`scripts/refund_v2_e2e.py` 65 项并入 CI；详见 `docs/设计_M12-售后v2_单品退款与退货物流.md` | ✅ 完成（ab771ec / e28a0a4 / c087712 / 6f3d1aa） |
| M13 售后期限：确认收货后 15 天 | `V8` 给 `oms_order` 加 `finish_time` 并回填历史已完成订单；确认收货原子写时间；只有已完成订单受期限约束，截止=确认收货+N 天（默认 15，含当天，`window-days<=0` 不限制），已发货在途不设限；整单/按明细申请统一拦截，详情返回 `finishTime/afterSaleWindowDays/afterSaleDeadline/afterSaleDaysLeft/afterSaleExpired`；买家 H5 剩余天数与超期隐藏入口，管理端详情补确认收货；`refund_v2_e2e.py` 扩到 77 项 | ✅ 完成（M13-1~M13-3） |
| M16 换规格换货：同款同价换到目标 SKU | `V12` 给 `oms_refund_item` 加 `exchange_sku_id / exchange_sku_name / exchange_sku_price`（可空，NULL = 原样换）；`items[].exchangeSkuId` 仅 `type=3` 生效，校验同 SPU / 在售 / 非原 SKU / 目标现价 == 成交价，异价引导退货退款；收货回补**原 SKU**（流水 6）、补发扣减**目标 SKU**（流水 7）；换货单返回 `exchangeSummary`；H5 规格弹层与「原 → 新」展示，管理端「换为」列与补发清单；`refund_v2_e2e.py` 扩到 131 项 | ✅ 完成（M16-1~M16-4，v0.9.0） |
| M17 换规格退差价：目标更便宜时补发完成退差价 | `V13` 给 `oms_refund` 加 `diff_amount / diff_refund_no / diff_refund_time`；差价逐行 `(成交单价 − 目标现价) × 件数` 汇总落单头，不占 `refunded_amount`；补发完成（6→7）时调 `RefundGateway` 原路退回，退款单号派生 `{refundNo}D` 幂等，失败整单回滚可重试；H5 规格弹层标「退差价 / 同价 / 更贵」，管理端差价列与凭证展示；`refund_v2_e2e.py` 扩到 143 项 | ✅ 完成（M17-1~M17-4，v0.10.0） |
| M20 拆包裹发货：一单多包裹 | `V16` 新建 `oms_order_package` + `oms_order_package_item`；`PUT /api/admin/orders/{id}/ship` 加可选 `items:[{orderItemId,quantity}]`，省略=剩余全部；首包裹原子写状态/`ship_time`/订单级摘要，追加只插包裹行、不改状态与 `ship_time`；累计已发按包裹明细求和、超发拒绝、重复明细合并、上限 20；详情加 `packages/allShipped/shippedItemCount`（历史单合成 `legacy` 包裹），管理端列表加 `packageCount/shippedItemCount/itemCount/allShipped`；H5 包裹列表与「已发 X/Y 件」提示，管理端按明细发货弹层、列表「等 N 个包裹」、「追加发货」、详情包裹分组；不做轨迹查询/包裹改单/部分签收/面单打印；`refund_v2_e2e.py` 扩到 200 项 | ✅ 完成（M20-0~M20-4，v0.13.0） |
| M21 搜索与筛选：关键词 + 价格区间 + 排序 | `GET /api/mall/spus` 新增 `minPrice/maxPrice`；`keyword` 同时匹配 `name` 与 `sub_title`（trim、≤32 字超长业务错误）；`sort` 扩为 `newest`（默认）/`sales`/`priceAsc`/`priceDesc`，未知值回落默认；价格区间按每个 SPU 的最低 SKU 价过滤（`MIN(pms_sku.price)` 关联 EXISTS，带 `tenant_id`），与列表展示价/价格排序同一表达式，倒挂与负价报中文错误；排序键统一 `id DESC` 兜底保证翻页稳定；H5 新增 `CatalogFilter` 筛选条 + 价格弹层 + 已选区间胶囊，搜索页上拉加载更多、分类页「加载更多」，`utils/catalog.ts` 纯函数 + 单测；不做分词/纠错/联想/搜索历史/ES/销量区间；`mall_e2e.py` 扩到 64 项 | ✅ 完成（M21-0~M21-3，v0.14.0） |
| M22 优惠券：满减 + 折扣、领取、用券与退券 | `V17` 建 `mkt_coupon` / `mkt_user_coupon`（唯一键 `uk_user_coupon(user_id,coupon_id)`、`idx_user_status`、`idx_order`），`oms_order` 加 `coupon_id/user_coupon_id/coupon_amount`；两种券（满减 `threshold_amount+discount_amount`、折扣 `discount_rate+discount_cap`），折扣额取整到分并封顶，最终收敛「实付 ≥ 0.01」；每人每模板 1 张（查 + 唯一键兜底），`issued_count` 条件自增防超发，`expire_at` 领取时固化为模板终点，未使用券查询时懒过期（`expire_unused`）；下单 `userCouponId` → `prepare` 校验归属/状态/有效期/门槛算优惠 → 订单落库后 `lockForOrder` 条件更新（0→1 绑 `order_id`），失败整单回滚；取消、超时关单、整单退款完成走 `releaseByOrder` 退券（已使用 → 未使用，过期置过期），部分退款与换货不退；领券中心公开只出启用且 `start_time<=now<end_time` 的模板（带 `claimed/remaining`），领取仅 MEMBER（游客提示先登录）；H5 领券中心/我的券（未使用角标）/结算选券弹层/订单详情优惠行，管理端优惠券页（券面卡 + 发放进度 + 有效期状态 + 启用开关 + 抽屉表单 + 买家端预览）；`WebMvcConfig` 抽 `PUBLIC_PATHS` + `OptionalAuthInterceptor`；不做多券叠加/转赠/定向发券/每人限 N 张/适用商品范围；`coupon_e2e.py` 71 项 | ✅ 完成（M22-0~M22-4，v0.15.0） |
| M23 订单中心增强：待付款倒计时 + 订单搜索 + 再来一单 | 不动状态机，只补订单中心的体验缺口。① 倒计时：`OrderService` 注入 `yichen.mall.order.timeout-minutes`（默认 30，与 `OrderTimeoutTask` 同一配置），待支付订单在列表与详情返回 `payDeadline = createdAt + timeoutMinutes` 与 `payRemainSeconds`（不为负），其他状态为 null，详情另带 `timeoutMinutes`；② 搜索：`GET /api/orders` 加 `keyword`，订单号 `like` 或 `EXISTS(SELECT 1 FROM oms_order_item i WHERE i.order_id = oms_order.id AND i.sku_name LIKE ...)`，trim、≤32 字超长报业务错误，与 `status/afterSale` AND 叠加；③ 再来一单：`POST /api/orders/{id}/reorder` 逐行加回购物车，可用库存（`stock - locked_stock`）封顶，下架/零库存跳过并返回 `skipped[{skuId,skuName,reason}]`，已取消已退款也放行，只写购物车不锁库存不建单；H5 订单列表加 `van-search`、卡片倒计时（≤5 分钟转红、归零提示刷新）、任意状态「再来一单」与成功弹层直达购物车，详情页待支付状态头内嵌倒计时横幅；`utils/orderCenter.ts` 纯函数 + 13 单测；不做改状态机、列表上拉分页、管理端改动、发票、物流轨迹、金额/时间区间搜索；后端 401 单测、H5 122、管理端 62，`order_center_e2e.py` 36 项并入 8 套回归（超时用 SQL 前移 `created_at`，不 sleep） | ✅ 完成（M23-0~M23-3，v0.16.0） |
| M25 物流轨迹：发货之后的可见性 | `V19` 给 `oms_order_package` 加 `trace_synced_at`，建 `oms_ship_trace`（唯一键 `uk_trace_node(package_id,node_time,status_code)`，`INSERT IGNORE` 幂等）；交易域声明 `LogisticsChannel`，`MockLogisticsChannel` 按 `ship_time` +0/6/18/30/36h 生成「已揽收/运输中/运输中/派送中/已签收」，只返回 `time <= now`，发货时间晚于时钟时夹到 now；`LogisticsTraceService` 读时懒同步（默认 10 分钟节流、`<=0` 关闭）、已签收终态不拉、渠道异常或空结果只 warn 且不写同步时间；`GET /api/orders/{id}/traces`、`GET /api/admin/orders/{id}/traces`、`POST /api/admin/orders/{id}/traces/sync`，节点倒序 + 同时间状态优先级兜底，历史单 `legacy=true` 空节点，列表不带轨迹；H5 包裹卡轨迹弹层（`utils/shipTrace.ts` 13 单测），管理端轨迹弹层与刷新按钮；不做推送、签收自动确认、面单、ETA、真实渠道；后端 433 单测、H5 149、管理端 62，`logistics_e2e.py` 35 项并入 10 套回归 | ✅ 完成（M25-0~M25-3，v0.18.0） |
| M28 售后原因字典化：售后原因从「写死」到「可运营」 | `V22__refund_reason.sql` 建 `oms_refund_reason`（`code` 唯一、`type_scope` 位掩码 1 仅退款 / 2 退货退款 / 4 换货、`sort_no`、`enabled`）并给 `oms_refund` 加可空 `reason_code` 与索引；种子 10 条（缺货只给仅退款，质量问题 / 破损 / 少件 / 尺寸只给退货与换货，其他 sortNo 999）；公开 `GET /api/mall/refund-reasons?type=`（只出启用项、字段仅 code/name/typeScope/sortNo、type 非法按 1、已入 `PUBLIC_PATHS`）、管理端 `GET/POST /api/admin/refund-reasons` + `PUT /{id}` + `PUT /{id}/status`（只启停不删除）；申请 `reasonCode` 可选，服务端按存在 / 启用 / 适用三道校验并落字典名快照，不传 code 时 `reason` 仍必填（老通道不变）；`GET /api/admin/refunds` 加 `reasonCode`（`UNCLASSIFIED` 筛无编码单）与 `GET /api/admin/refunds/summary?days=1|7|30` 区间汇总（byType 三项 + byReason Top10 + 未分类，份额按件数）；管理端字典页与售后页原因分布面板、H5 字典驱动下拉（失败退回本地话术）；后端 465 单测、管理端 97、H5 166，`refund_reason_e2e.py` 52 项并入 13 套回归 | ✅ 完成（M28-0~M28-4，v0.21.0） |
| M29 运费与包邮规则：运费从「前端不算」到「服务端唯一算」 | `V23__freight.sql` 建 `mkt_freight_rule`（`name/free_threshold/base_fee/sort_no/enabled` + `uk_freight_rule_name(tenant_id,name,deleted)` + `idx_freight_rule_enabled`）并给 `oms_order` 加 `freight_amount/refunded_freight`（默认 0、历史不回填）；种子「默认运费 / 99.00 / **0.00** / 10」——**默认全店免运费**，避免升级后存量环境突然加价、既有回归实付断言错位，要收运费由管理端把基础运费改 8 元；`FreightRuleService` 是唯一算法（`门槛<=0 || 商品额>=门槛 → 0，否则 baseFee`），`current()` 取启用项中 `sort_no,id` 最小、无启用规则即免运费，`described()` 给试算与详情共用文案，`adminSave()` 主数据式 upsert 且门槛 0 时基础运费归零；公开 `POST /api/orders/estimate`（需会话令牌，数量取购物车，只读：不锁库存/不落库/不锁券）、管理端 `GET/PUT /api/admin/freight-rule`；金额口径 `pay_amount = total_amount − coupon_amount + freight_amount`，运费不进券门槛、不占售后额度（额度 SQL 改 `refunded_amount + amount <= pay_amount - freight_amount`，`Order.goodsPayable()`），部分退款/退货退款/换货不退运费，覆盖剩余全部件数转「已退款」后 `markRefundedFreight` 条件更新记 `refunded_freight`（幂等）；管理端新增「运费规则」页（表单 + 买家视角三档试算 + 当前规则只读）与订单列表/详情运费，H5 结算页金额四行接 estimate（防抖 200ms、序号丢弃过期响应、失败退回保底）、详情运费行与「整单退款已退运费」；后端 465→482 单测、管理端 97→106、H5 166→172，新增 `scripts/freight_e2e.py` 45 项并入 14 套回归（784 项）；看板 GMV 仍按 `SUM(pay_amount)` 归集（因此含运费） | ✅ 完成（M29-0~M29-4，v0.22.0） |
| M30 阶梯满减活动：店铺级满 X 减 Y，一单只命中一条活动的最高档 | `V24__promotion.sql` 建 `mkt_promotion`（`name/start_time/end_time/enabled/sort_no` + `idx_promotion_active`）与 `mkt_promotion_tier`（`threshold_amount/discount_amount/sort_no`，1~5 档）并给 `oms_order` 加 `promotion_id/promotion_name/promotion_amount`（快照，历史单为空/0）；种子「演示满减」`200→30 / 500→80` 且 **`enabled=0`**（默认不参与算价，既有回归实付零变化）；`PromotionService.hit` 唯一算法：候选 = 启用且时间窗内，每条活动取门槛不超过商品额的最高档（多档不累加），**一单只命中一条活动的一档**取减免最大者、同额按 `sort_no,id`，减免以 `total−0.01` 封顶；公开 `GET /api/mall/promotions`（只出进行中）与管理端 `GET/POST /api/admin/promotions`、`PUT /{id}`、`PUT /{id}/status`（只启停不删除），名称与门槛唯一性由 Service 校验、不建带 `deleted` 的唯一键；金额 `pay = total − promotion − coupon + freight`，券门槛仍看原始商品额、券额封顶 `total − promotion − 0.01`，`goodsPayable = pay − freight` 天然扣活动故售后零新增逻辑；管理端「满减活动」页（5 档筛选 + 档位胶囊 + 抽屉 1~5 档 + 买家视角预览）与订单活动行，H5 结算活动行 + 「已享 / 再买 ¥X 可享「满 Y 减 Z」」提示 + 已省合计、订单详情活动行；后端 482→499 单测、管理端 106→118、H5 172→180，新增 `scripts/promotion_e2e.py` 60 项并入 15 套回归（844 项）；不做限时折扣/多件优惠/买赠/优惠码/范围限定 | ✅ 完成（M30-0~M30-4，v0.23.0） |
| M27 评价运营闭环：从「看评价」到「去处理」 | `V21__comment_ops_index.sql` 加 `idx_status_created (status, created_at)` 与 `idx_reply_status (reply(1), status)`；新增 `GET /api/admin/comments/summary` 店铺级汇总（总数/显示中/已隐藏/已回复/待回复/有图/均分/好评率/星级分布/近 7 天），均分与好评率只算显示中、总数与近 7 天含已隐藏、1 位小数 HALF_UP、全部现算不落冗余列；管理端列表改绑 `CommentQuery` 支持 status/spuId/keyword/score/replied/withImage/from/to，待回复=reply 为 NULL 或空串，日期倒挂与评分越界报中文业务错误；买家 `filter=all/image/positive/negative`，非法回落 all、旧 `withImage` 等价 image；看板 `Todos` 插第 6 卡 `pendingReplyComments`（待补差价之后、低库存之前）；管理端评价页 5 张口碑卡 + 6 维筛选条 + 待回复徽标 + `?replied=no` 直达，工作台待办 6 卡；H5 详情评价区筛选胶囊与分筛选空态；不做追评/提问/评价奖励/AI 分析/售后原因字典；后端 451 单测、管理端 87、H5 156，`comment_ops_e2e.py` 44 项并入 12 套回归 | ✅ 完成（M27-0~M27-4，v0.20.0） |
| M26 运营看板：工作台二期 | `GET /api/admin/dashboard?days=1|7|30` 一次返回区间 KPI、环比、按天趋势、热销 Top 5、低库存 Top 10 与全量待办；区间左闭右开、GMV 按 `pay_time` 归集且含后续退款单、净 GMV 扣区间已退款、退款率=退款额/GMV、转化率=付款单/下单数、环比上期为 0 返回 null；聚合整体放 `yichen-mall-server` 的 `com.yichen.mall.dashboard`（依赖 `member → trade → product` 不许反向），7 个 Mapper 区间聚合法，`V20__dashboard_index.sql` 5 条索引、退款走 `idx_refund_status_time`；低库存可售=`stock-locked` ≤ 阈值（默认 10，`<0` 关闭）；管理端工作台重写（待办 5 卡 + 资产行 + KPI 6 卡 + 趋势柱 + 状态分布 + 热销 + 低库存，区间记忆 localStorage）；后端 442 单测、管理端 73，`dashboard_e2e.py` 63 项并入 11 套回归 | ✅ 完成（M26-0~M26-3，v0.19.0） |
| M24 收藏与浏览足迹：复访链路 | `V18` 建 `pms_favorite` / `pms_footprint`，唯一键均带 `deleted`（取消后重新收藏、清空后重新访问走新行）；收藏加/取消/状态/列表 4 接口幂等（吞 `DuplicateKeyException`），每次返回 `favorited/favoriteCount`；足迹上报 `INSERT ... ON DUPLICATE KEY UPDATE viewed_at=NOW(), view_count=view_count+1` 一人一商品一行，只记上架商品（下架/不存在 `recorded=false` 不落库），每次上报后按每人 200 条写时裁剪（`id NOT IN` 派生表，不引定时任务）；列表 `price` 走 `SkuMapper.selectMinPrices` 的 `MIN(price) GROUP BY spu_id`，与 `SpuService.MIN_PRICE_SQL` 同口径，下架保留 `onSale=false`、SPU 被删返回「商品已失效」占位行；7 接口仅 MEMBER（游客 `code 1000`）；H5 详情页收藏心形按钮 + 静默足迹上报（操作栏 `absolute` 改 `fixed`）、新增「我的收藏」「浏览足迹」两页与我的页入口，`utils/favorite.ts` 纯函数 + 14 单测；不做降价/到货提醒、收藏分组分享、足迹筛选报表、管理端收藏页、游客本地收藏、跨设备合并、ES；后端 414 单测、H5 136、管理端 62，`favorite_e2e.py` 47 项并入 9 套回归 | ✅ 完成（M24-0~M24-3，v0.17.0） |
| M19 订单发货物流：发货必填承运商与运单号 | `V15` 给 `oms_order` 加 `ship_company VARCHAR(32) / ship_no VARCHAR(64)`（可空、历史不回填、无索引）；`PUT /api/admin/orders/{id}/ship` body 必填 `{company, trackingNo}`，承运商 1–32 字、运单号去空白转大写 4–64 位仅 `[A-Z0-9-]`；状态 `1→2`、`ship_time`、两字段仍由 `OrderMapper.shipOrder` 同一条条件 UPDATE 原子写；买家 H5 订单详情物流卡（承运商 + 等宽单号 + 复制 + 发货时间），管理端列表「发货信息」列、详情两行、发货弹层（9 家可选可自填）；不做轨迹查询/拆包裹/改物流；`refund_v2_e2e.py` 扩到 179 项 | ✅ 完成（M19-0~M19-4，v0.12.0） |
| M18 换规格补收差价：更贵先补款，到账再补发 | `V14` 给 `oms_refund` 加 `diff_direction/diff_pay_time` 并建 `oms_refund_pay`（`payNo={refundNo}P`，0 待支付/1 已支付/2 已关闭）；状态加 `8 待买家补款`，收货时补收方向 `5→8`、同价/退差价 `5→6`，补款到账 `8→6` 才可补发；同一售后单只允许一个差价方向，逐行 `(目标现价 − 成交单价) × 件数`，不改订单状态、不占额度；超时 72h 只提示不关单；H5 贵规格可选与立即补款，管理端待补款页签与线下收款；`refund_v2_e2e.py` 扩到 167 项 | ✅ 完成（M18-0~M18-4，v0.11.0） |
| M15 换货：寄回后补发同款同数量 | `V10` 加 `reship_company/reship_tracking_no/reship_time`，`refund_type` 扩 3 换货、状态加 `6 待商家补发 / 7 换货完成`；申请金额强制 0、不占 `refunded_amount`、不改订单状态；收货回补库存（流水 6），`POST /api/admin/refunds/{id}/reship` 补发扣减（流水 7）后完成；可售后件数扣除已换货完成件数；买家 H5 三型售后 + 六步时间线，管理端待补发/换货完成页签与补发弹层；`V11` 统一排序规则修 `Illegal mix of collations`；`refund_v2_e2e.py` 扩到 109 项 | ✅ 完成（M15-1~M15-4，v0.8.0） |
| M14 自动确认收货：发货后 10 天 | `V9` 给 `oms_order` 加 `ship_time` 并回填历史已发货订单；发货改 `shipOrder` 原子写状态+时间；`AutoConfirmTask` 复用轮询间隔，发货满 N 天（默认 10，`auto-confirm-days<=0` 关闭）仍未确认的订单经 `autoConfirm` 条件更新转「已完成」并写 `finish_time`，与手动确认并发只有一次生效；详情返回 `shipTime/autoConfirmDays/autoConfirmAt`；买家 H5 待收货提示预计自动确认，管理端列表/详情补发货时间与预计自动确认；`refund_v2_e2e.py` 扩到 86 项（等待一轮任务验证自动确认与未到阈值不提前确认） | ✅ 完成（M14-1~M14-4，v0.7.0） |
### 暂缓事项（当前不排期）

1. 微信/支付宝真实渠道接入：需商户资质与密钥；当前仅 MOCK 支付闭环，渠道策略接口已预留。
2. demo 云部署：需用户提供云服务器或托管平台账号；当前仅 Docker Compose 本地部署。

## MVP 明确不做（防止范围膨胀）

优惠券/营销活动、分销、多商家、国际化——全部放 v2（评价与会员体系已完成；售后 v2 仅提前了单品退款、退货物流与售后期限，换货、退货物流跟踪仍留 v2）。

## 竞品参考

mall（macrozheng，微服务版）、litemall（轻量）、yudao（多功能中台）；国外 Medusa / Saleor / Sylius。找它们的短板做差异化。
