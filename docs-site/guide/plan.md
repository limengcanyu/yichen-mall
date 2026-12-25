# 规划与路线图

> 本文是立项规划的摘要。完整原文见 [docs/开源电商系统规划.md](https://github.com/limengcanyu/yichen-mall/blob/main/docs/开源电商系统规划.md)（v0.1，2026-12-04）。
> 规划书是立项时的快照；实际交付状态请以 [README 路线图](https://github.com/limengcanyu/yichen-mall#路线图roadmap) 和 [版本说明](/guide/releases) 为准。

## 定位与命名

- **易宸商城（YiChen Mall）**：易取《易经》三义——简易（开箱即用）、变易（业务灵活）、不易（核心稳定）；宸取「北辰居其所而众星共之」，暗合开源社区。
- 仓库 / 目录 / Maven 顶层 artifactId 为 `yichen-mall`，内部模块前缀 `yichen-mall-*`，Java 包根 `com.yichen.mall.*`；家族品牌 `yichen` / `com.yichen` 保留。
- 与 `yichen-erp`、`yichen-pay`、`yichen-mes` 保持姊妹项目命名风格。
- 业务定位：**单店 B2C 起步，M39 已落地店铺体系**（一套部署多家店、数据按 `tenant_id` 隔离）；分账结算、按店拆库/拆部署仍属 v2。

## 技术选型

| 层次 | 选型 |
|------|------|
| 语言 / JDK | Java 17（LTS） |
| 后端 | Spring Boot 3.x + Spring Security |
| ORM | MyBatis-Plus |
| 数据库 / 缓存 | MySQL 8 + Redis 7 |
| 管理后台 | Vue 3 + TypeScript + Element Plus |
| 买家前台 | Vue 3 + TypeScript + Vant 4（H5） |
| 对象存储 | S3 兼容（默认 RustFS，可切 MinIO） |
| 部署 | Docker Compose + Nginx |
| 许可证 | Apache-2.0 |

关键决策：**模块化单体（Modular Monolith）而非微服务**——初期让用户能快速跑起来，模块边界划清后再按需拆分。

## 里程碑

| 阶段 | 内容 | 状态 |
|------|------|------|
| M0 | 工程骨架、统一响应/异常、CI | 已完成 |
| M1 | 登录鉴权、分类、SPU/SKU 管理 | 已完成 |
| M2 | 购物车、订单状态机、库存三段式 | 已完成 |
| M3 | 支付抽象层 + 模拟支付闭环 | 已完成 |
| M4 | 管理后台 + H5 联调 + Docker Compose 一键部署 | 已完成 |
| M5 | 文档站、社区配套、Release v0.1.0 | 已完成 |
| M6 | 买家前台 H5、游客免注册购物 | 已完成 |
| M7 | 会员体系、地址簿、游客资产迁移 | 已完成 |
| M8 | 商品评价、图片上传、Flyway、Actuator、OpenAPI | 已完成 |
| M9 | 库存流水、运营位、热销推荐（v0.3.0） | 已完成 |
| M10 | 压测基线、依赖升级、管理端包体瘦身 | 已完成 |
| M11 | 售后整单退款（申请/审核/库存回补）；v0.4.0 发布 | 已完成 |
| M12 | 售后 v2：单品退款、退货物流与确认收货；v0.5.0 发布 | 已完成 |
| M13 | 售后期限：确认收货时间、15 天申请窗口与超期拦截；v0.6.0 发布 | 已完成 |
| M14 | 自动确认收货：发货时间落库、发货满 10 天自动完成；v0.7.0 发布 | 已完成 |
| M15 | 换货：寄回后补发同款同数量、库存两笔流水；v0.8.0 发布 | 已完成 |
| M16 | 换规格：同款同价换到目标 SKU，收货回补原 SKU、补发扣减目标 SKU；v0.9.0 发布 | 已完成 |
| M17 | 换规格退差价：目标更便宜时补发完成原路退回，`{refundNo}D` 幂等；v0.10.0 发布 | 已完成 |
| M18 | 换规格补收差价：更贵先补款（状态 8 + `oms_refund_pay`），到账再补发；v0.11.0 发布 | 已完成 |
| M19 | 订单发货物流：`oms_order.ship_company/ship_no`，发货必填承运商与运单号，H5 物流卡可复制；v0.12.0 发布 | 已完成 |
| M20 | 拆包裹发货：`oms_order_package`/`oms_order_package_item`，按明细多次发货、H5 包裹列表、管理端追加发货；v0.13.0 发布 | 已完成 |
| M21 | 搜索与筛选：关键词同时匹配名称与副标题、按最低 SKU 价的价格区间、上新/销量/价格升降四种排序，H5 筛选条与价格弹层；v0.14.0 发布 | 已完成 |
| M22 | 优惠券：满减券与折扣券、每人每模板 1 张、领券中心与我的券、结算选券试算、下单锁券、取消/整单退款退券、管理端模板与上下架；v0.15.0 发布 | 已完成 |
| M23 | 订单中心增强：待付款倒计时（与自动关单同口径）、订单号/商品名关键词搜索、再来一单（可用库存封顶、跳过回报）；v0.16.0 发布 | 已完成 |
| M24 | 收藏与浏览足迹：收藏幂等（唯一键带 deleted，可取消后重收）、足迹一人一商品一行并累加次数、每人 200 条写时裁剪、列表价走最低 SKU 价、下架保留置灰；v0.17.0 发布 | 已完成 |
| M25 | 物流轨迹：按包裹节点时间线、`LogisticsChannel` + Mock 渠道、读时懒同步 10 分钟节流、已签收终态不拉、节点幂等落库、legacy 占位、H5/管理端弹层与刷新；v0.18.0 发布 | 已完成 |
| M28 | 售后原因字典化：`oms_refund_reason` 字典（code 唯一、适用范围位掩码、启停不删除）+ `oms_refund.reason_code` 快照；公开下拉与管理端字典接口、申请走 `reasonCode` 三道校验、区间汇总与原因筛选、管理端字典页与原因分布面板、H5 字典驱动下拉；v0.21.0 发布 | 已完成 |
| M29 | 运费与包邮规则：单条规则（包邮门槛 + 基础运费 + 启停）按商品额判定、默认全店免运费；`POST /api/orders/estimate` 只读试算、管理端规则页与三档预览、H5 结算页金额四行与包邮提示、运费不占售后额度、整单退款退运费（`refunded_freight` 幂等）；后端 482 单测 / 管理端 106 / H5 172 / 14 套 e2e 784 项；v0.22.0 发布 | 已完成 |
| M30 | 阶梯满减活动：`mkt_promotion` / `mkt_promotion_tier` 1~5 档、按商品额自动命中（一单只命中一条活动的一档、取减免最大）、公开活动列表与管理端活动页/启停、与券「先活动后券」叠加且券额封顶扣活动、订单活动快照；后端 499 单测 / 管理端 118 / H5 180 / 15 套 e2e 844 项；v0.23.0 发布 | 已完成 |
| M31 | 限时折扣（单品促销价）：`mkt_flash_sale` / `mkt_flash_sale_item`、成交价 = MIN(促销价, 原价) 唯一入口、列表/筛选/排序/购物车/试算/下单同一口径、与满减及券三层叠加、原价划线 + 倒计时 + 已省、订单行快照 `origin_price/flash_sale_name`；后端 517 单测 / 管理端 140 / H5 196 / 16 套 e2e 901 项；v0.24.0 发布 | 已完成 |
| M32 | 会员等级与积分：`ums_member_level` / `ums_point_account` / `ums_point_log`、等级按成长值现算不落库、积分在满减与券之后抵现（100 分 = 1 元、整数倍、上限 `min(base−0.01, 可用)`）、下单冻结 → 支付扣减与按倍率发放 → 取消释放 → 整单退款退回并扣回、管理端等级页与会员页、H5 我的积分页与结算开关；后端 552 单测 / 管理端 154 / H5 206 / 17 套 e2e 974 项；v0.25.0 发布 | 已完成 |
| M33 | 评价激励：`mkt_comment_reward_rule` 单表 + `pms_comment.reward_points` 快照、奖励 = 文字奖励 + 带图额外（只看有无图不看星级）、只发会员、一明细一次幂等、只加余额不加成长值、隐藏/删除/整单退款不回收、规则后台启停与三形态文案、管理端评价页规则卡与列表奖励列、H5 提示条与「评价奖励」流水筛选；后端 578 单测 / 管理端 172 / H5 214 / 18 套 e2e 1035 项；v0.26.0 发布 | 已完成 |
| M34 | 会员签到：`mkt_sign_in_rule` 单表（基础/周期天数 1~30/周期奖励）+ `ums_member_sign_in` 每人每天一行（唯一键兜底重复签到、连续天数与积分快照）、奖励 = 基础 + 满一轮额外、只加余额不加成长值、按 `Asia/Shanghai` 自然日、规则后台启停与三形态文案、管理端会员页规则卡、H5 签到页（连签进度格 + 本月日历）与我的页入口、「签到奖励」流水筛选；后端 595 单测 / 管理端 193 / H5 238 / 19 套 e2e 1113 项；v0.27.0 发布 | 已完成 |
| M35 | 积分兑换优惠券：`mkt_point_exchange` 单表（券 + 所需积分 + 排序 + 启停）只回答「多少分换哪张券」，券的面额/门槛/有效期/发行量仍由 `mkt_coupon` 管；`mkt_user_coupon` 加 `source`（1 领取 / 2 兑换）与 `exchange_points` 快照；兑换「先校验 → 发券 → 扣分」同事务、失败整单回滚、与领券中心共享每人每券 1 张、只扣可用积分不侵占下单冻结、券用掉或过期不退分；公开列表只出启用且在发放期内的券、领完置 `soldOut`、登录带 `owned`；管理端积分兑券页（进度 + 启停 + 抽屉预览 + 不允许换券）、H5 兑换页与我的积分入口、我的券来源角标与「积分兑换」流水筛选；后端 620 单测 / 管理端 214 / H5 256 / 20 套 e2e 1197 项；v0.28.0 发布 | 已完成 |
| M36 | 性能与依赖收口（不加功能）：H5 Vant 全量改按需（首屏 CSS −60.6%、JS −49.1%、gzip 合计 −42.7%）、nginx gzip 与 `/assets/` 强缓存（H5 首屏裸传 −81%）、依赖升级 Boot 3.5.16 / element-plus 2.14 / vant 4.10 / vite 8.4.5、支付单状态改条件更新（0 行回查幂等）、两端路由 catch-all 兜底、Hikari 显式配置、OpenAPI 143/143（100%）、压测重跑留新基线；后端 623 单测 / 管理端 214 / H5 256 / 20 套 e2e 1197 项；无数据库变更；v0.29.0 发布 | 已完成 |
| M37 | 测试覆盖率补齐（不加功能）：逐模块补测到行 ≥70% / 分支 ≥55%，排除 entity/dto/enums 数据载体；新增 28 个测试文件 + 扩展 5 个（MockMvc standalone 覆盖 Controller、`ApplicationContextRunner` 覆盖配置装配）；父 pom 加 JaCoCo `check`（verify 阶段、`haltOnFailure=true`），CI 自动继承；后端单测 623 → 818、整体行 75.9% → 86.6%（分支 70.7%）、九模块全部达标；顺带修上传漏传文件 NPE 与 storage.type 空串启动失败；无数据库变更；v0.30.0 发布 | 已完成 |
| M38 | 退货物流跟踪：`V30` 加 `oms_refund.return_trace_synced_at` 并建 `oms_return_trace`（`uk_return_trace_node(refund_id,node_time,status_code)`、`idx_return_trace_refund`），不复用绑 `package_id` 的 `oms_ship_trace`；`ReturnTraceService` 读时懒同步 + 10 分钟节流 + `INSERT IGNORE` 幂等 + 渠道异常沿用缓存；终态取商家确认收货而非 SIGNED 节点；可查条件 = 退货类售后 + 单号与寄出时间均非空，不可查时给四类兜底文案；退货语境文案单独一套（PICKED→买家已寄出、SIGNED→商家已签收）；3 接口 + 管理端售后轨迹弹层（可刷新）+ H5 售后退货物流弹层；后端 830 单测 / 管理端 214 / H5 268 / 21 套 e2e 1243 项；v0.31.0 发布 | 已完成 |
| M39 | 多租户底座：`V31` 建 `sys_tenant`（预置 `plat` 平台自营）、`TenantContext.call/run`、JWT `tid`、20 个服务类改按上下文取租户、定时任务逐启用租户跑；登录加店铺编码、店铺管理 6 口（仅平台超管）+ 幂等 bootstrap 7 类主数据、管理端店铺管理页与子店视角（菜单/路由守卫）；后端 869 单测 / 管理端 220 / H5 268 / 22 套 e2e 1331 项；v0.32.0 发布 | 已完成 |
| M40 | H5 多店铺入口：公开 `GET /api/mall/tenants`、选店头 `X-Tenant-Code`（令牌 `tid` 优先、停用立即 400）、`TenantDirectory` 60s 缓存与失效、购物车 key 加租户并迁移老 key、H5 选店弹层与店铺 chip/店铺条、会员切店确认登出、停用店铺兜底重弹；后端 887 单测 / 管理端 220 / H5 278 / 23 套 e2e 1394 项；v0.33.0 发布 | 已完成 |
| M41 | 平台超管跨店运营看板：`GET /api/admin/dashboard/shops?days=1|7|30`（仅 `tid=0`，子店 403）、`range/total/shops[]`、每店 11 指标 + 四项待办、排序 `GMV desc → 净 GMV desc → ID asc`；**不写跨店 SQL**（逐店 `TenantContext.call` 复用单店聚合）、`DashboardRange` 统一区间算术、汇总比率按汇总值重算、停用店照常显示数字；管理端「店铺运营」页（三档区间 + 4 张汇总卡 + 排行表 + 表头本地重排 + `platformOnly` 守卫）；后端 897 单测 / 管理端 227 / H5 278 / 24 套 e2e 1441 项；无库表变更；v0.34.0 发布 | 已完成 |
| M42 | 店铺生命周期治理：把 M39 的 `sys_tenant.expire_at` 真正用起来——`TenantDirectory.TenantInfo` 加 `expireAt` + `active(now)`，**缓存事实不缓存结论**（`enabledShops()` 返回前用当前时钟过滤、`requireEnabled` 现算），到期当刻即拒绝登录/选店/公开列表；`TenantExpireTask`（默认 10 分钟）条件更新 `status 1→0` 只把事实写实；续期 `POST /api/admin/tenants/{id}/renew {days(1~3650), enable?}` 起算 `max(now, 原到期)`、默认不自动启用、平台自营拒绝；`?expiring=true` 临期筛选 + `expireDaysLeft/expiringSoon`；公开 `GET /api/mall/tenant` 收敛为 `{code,name,platform}` 并改走 `requireEnabled`；管理端店铺页临期标签/续期抽屉、店铺运营页第 5 卡「即将到期店铺」；后端 926 单测 / 管理端 234 / H5 278 / 25 套 e2e 1497 项；无库表变更；v0.35.0 发布 | 已完成 |
| M43 | 店铺数据隔离审计：把隔离从约定变成会失败的测试——五条硬契约 R1~R5（插件追加租户条件 / 上下文成对 / 公开接口只读 / 平台级表极小化 / 唯一键分同店与全局）；general log 实测确认插件会改写相关子查询与 JOIN，删掉 `SpuService` 手拼 `tenant_id`；`TenantIsolationRulesTest` 4 条静态门禁（白名单集中在测试内，加白名单必须改测试）；第 26 套 e2e `tenant_isolation_e2e.py` 80 项（甲乙两店 12 个域各做一遍再用另一家令牌去取）；后端 930 单测 / 管理端 234 / H5 278 / 26 套 1577 项；无库表变更；v0.36.0 发布 | 已完成 |
| M44 | 商品编码与批量维护：让商品和库存能被表格改——`V32` 加 `spu_no`/`sku_no` 可空列 + 非唯一索引（唯一性只在 `SpuNoService` 现查），自动编码「先插后回写」`SP{id:06d}` / `{spuNo}-{skuId:04d}`，手填转大写且不得占用 `SP+数字` 号段、SKU 必须以 `{spuNo}-` 开头、创建后不可改码，启动任务补齐历史空码；商品批量 CSV 一行一个 SKU（商品级字段只在首行）+ 4 端点（导出/模板/预览/执行），导入不动已有 SKU 库存、任一行有错整批回滚、「将新建/更新」只统计整组无错；库存批量 CSV `skuNo,mode,value`（SET 覆盖 / DELTA 增减），预览逐行「当前 → 目标」、无效行不给目标值，执行逐行走 `SkuStockService.adjust` 同事务并写盘点流水；第 27 套 e2e `product_bulk_e2e.py` 76 项；后端 996 单测 / 管理端 267 / H5 278 / 27 套 1654 项；schema 停在 V32；v0.37.0 发布 | 已完成 |
| M45 | 售后批量处理：把「逐单点同意」变成「框选 → 预览 → 执行」——3 个管理端端点（批量同意 / 批量拒绝 / 批量确认收货），状态机与单笔语义零改动，批量层只做「状态预检 + 逐单调 `RefundService` + 汇总结果」；**逐单独立事务、部分成功**（与 M44 的整批回滚相反，售后每单是独立业务）；上限 50 单、id 去重保序、重复提交全部 `SKIPPED`（幂等）；管理端多选列 + 批量操作条 + 拒绝填原因 + 结果弹层；第 28 套 e2e 63 项；后端 1020 单测 / 管理端 276 / H5 278 / 28 套 1717 项；无库表变更（schema 停在 V32）；v0.38.0 | 已完成（M45-0~M45-3，v0.38.0） |
| M46 | 订单批量发货：把「一单一次弹层」变成「一张表发一屏」——CSV 三列 `orderNo,company,trackingNo`（表头必须含、≤2MB、≤500 行、文件内 orderNo 与 trackingNo 均不得重复），3 个管理端端点（模板下载 / 预览只校验不落库 / 执行逐单独立事务、部分成功），返回结构与 M45 的批量结果同构（`SUCCESS`/`SKIPPED`/`FAILED`）；只做「整单发完」，拆包裹追加件数仍走单笔弹层；承运商与运单号归一提到 `ShipRules` 公开纯函数，`ShipImportService` 只注入 `OrderService`、不碰 Mapper；管理端 `ShipImportDrawer.vue` 三步（下载模板 → 预览 4 卡 + 逐行结论 → 执行 + 三分结果）；第 29 套 e2e 68 项；后端 1051 单测 / 管理端 295 / H5 278 / 29 套 1785 项；无库表变更（schema 停在 V32）；v0.39.0 | 已完成（M46-0~M46-3，v0.39.0） |
| M47-0 | 订单列表商品明细：`GET /api/orders` 每条加 `items`（最多 3 行快照）/`itemCount`/`lineCount`，`decorateItemsBrief` 一次批量查询不 N+1、空页不发 SQL；H5 订单卡片加商品区（缩略图 + 名称 + `×N`），`orderGoodsSummary` 只在截断时提示「共 N 件 · 等 M 种商品」；`order_center_e2e.py` 36→42 项；后端 1055 单测、行 85.04%、管理端 295、H5 282、29 套 1791 项；无库表变更（schema 停在 V32）；v0.40.0 发布 | 已完成 |
| M49 | 商品相册与图文详情：商品从「一张主图」变成「相册多图轮播 + 竖排图文详情」——`V33` 建 `pms_spu_image`（不建带 `deleted` 的唯一键、也不给 `pms_spu` 加 JSON 列），`SpuImageService` 是唯一实现；契约是**整组覆盖**（`null` 不动、`[]` 清空、数组整组替换），两个详情接口下发、列表不下发；五类边界（9/20 张、`http(s)://` 或 `/` 开头、单条 ≤512、组内不重复）失败整单不落库；管理端抽屉加相册/详情图网格（封面徽标 + 箭头排序 + 满额隐藏上传位），H5 详情页改 `van-swipe` 轮播与竖排长图、老商品回退主图；`mall_e2e.py` 75→89 项；后端 1126 单测、行 85.1%、管理端 317、H5 291、29 套 1823 项；schema 到 V33；v0.46.0 发布 | 已完成 |
| M50 | SKU 批量改价：价格此前只能走「编辑整个商品」，而 `PUT /api/admin/spus/{id}` 是「缺失即删除」的 diff 语义，拿它批量改价等于把增删规格的权力一起交出去——`V33` 之后不动 schema（`pms_sku.price` 早已是 `DECIMAL(10,2)`），服务端唯一实现 `SkuPriceService.change`（select → `normalize` → `updatePrice` 条件 UPDATE，覆盖语义、不写价格流水）；4 个端点全挂 `SkuController`（单条 `PUT /{id}/price`、模板、预览只校验不落库、执行逐条 `change` 同事务、任一行无效整批拒绝），**导出复用 `/api/admin/skus/export`**（列含 `price`）不新增端点；CSV 两列 `skuNo,price`、≤2MB、≤500 行、文件内 skuNo 不重复；价格 `>0`、**超两位小数直接拒绝不四舍五入**（价格是唯一目的，静默改数财务对不上）、`≤99999999.99`，`priceAfter == priceBefore` 算有效并计入 `unchanged`；管理端「库存流水」页头第三个按钮「批量改价」+ `PriceImportDrawer.vue` 三态（预览涨红↑/降绿↓），`utils/priceImport.ts` 10 单测；`product_bulk_e2e.py` 76 → 98 项；后端 1155 单测、行 85.5%、管理端 327、H5 291、29 套 1845 项；schema 停在 V33；v0.47.0 发布 | 已完成 |
| M51 | 店铺结算对账：看板只答「卖了多少」，结算单答「这期该给店主结多少」——`V34` 建 `mkt_settlement`（`settle_no/period_*/order_count/gmv/refund_count/refund_amount/net_gmv/commission_rate/commission_amount/settle_amount/status/settled_by/settled_at/remark` + 两条读路径索引），**不建唯一键**（作废后重生成同区间会撞键，M30/M31/M49 踩过三次），唯一性由 Service 现查「同租户 status ≠ 2 且区间相交」并报冲突单号；金额**不写第二份聚合 SQL**：`gmv` 走 `OrderMapper.sumPayAmountBetween`、退款走 `RefundMapper.sumRefundedBetween`、计数复用 `countPaidBetween` + 新增 `countRefundedBetween`，与看板同一套聚合，故同区间 `net_gmv` 必然等于看板净 GMV；`netGmv = max(gmv − refund, 0)`、`commission = netGmv × rate`、`settleAmount = netGmv − commission` 全 HALF_UP 两位，佣金率 `yichen.mall.settlement.commission-rate` 默认 0 且生成时快照；**单子是快照**，生成后只能确认 / 作废（`eq(status,0)` 条件更新，0 行回查报「请刷新后重试」）；区间 `[start, end)`、跨度 ≤366 天、`end ≤ today+1`、`partial = end > today`；单号 `ST+yyyyMMdd+6 位`；5 端点 `/api/admin/settlements`（列表 / 生成 / 详情 / 确认 / 作废，任何 ADMIN 看自己租户）；管理端「店铺结算」页 4 KPI + 9 列表格 + 生成抽屉（6 个完整月 chip + 结论句预览）+ 详情抽屉，`utils/settlement.ts` 13 纯函数 14 单测；`dashboard_e2e.py` 63 → 93 项（顺带修热销榜兜底把 `0.01` 当零的既有 bug）；后端 1174 单测、行 85.5%、管理端 341、H5 291、29 套 1875 项；schema 到 V34；v0.48.0 发布 | 已完成 |
| M52 | 数据导出中心：管理端能看 20 页订单却导不出一份 CSV——新增 `framework/web/CsvDownload`（`CSV` 常量 + `of()` + `stamped(prefix)`）收敛 3 处私有 `download` 方法与 2 套时间戳格式化；`ExportService`（trade）出订单流水 17 列 / 结算单 15 列，`LIMIT 5001` 先探超再取数、超 `MAX_ROWS=5000` 直接拒绝不截断；状态给「数字 + 中文」两列（中文只取 `OrderStatus.getLabel()` / `SettlementView.labelOf()`）、金额 2 位 HALF_UP、佣金率 4 位、UTF-8 BOM；两个端点 `GET /api/admin/orders/export` 与 `/api/admin/settlements/export`（`from`/`to` 左闭右开、单边可缺省）；**不导手机号与收货人**（管理端列表本就不下发，CSV 落盘即脱离权限）；管理端「数据导出」页两张报表卡联变筛选，下载走裸 `axios` + `isJsonBlob()` 判 `Content-Type`（业务错误是 HTTP 200 + JSON，不判会把错误存成 .csv）；`utils/exportCenter.ts` 11 纯函数 12 单测；后端 1190 单测、行 85.7%、管理端 353、H5 291、29 套 1895 项；无 DDL（schema 仍 V34）；v0.49.0 发布 | 已完成 |
| M53 | 订单明细导出：数据导出中心第 3 张报表，一行一条订单明细 19 列、排序 `o.id ASC, i.id ASC`（同一单明细相邻）；仍在 `ExportService` 作第 3 个方法，共用 `MAX_ROWS=5000` 探超与参数校验、共用 `CsvCodec` / `CsvDownload.stamped("order-items")`；join 走 `OrderItemMapper#exportItems` 原生 `@Select`（租户条件仍由插件追加）；`skuName`/`skuPrice` 取快照、`skuNo`/`spuName` 取主数据当前值（不带 `deleted = 0`，商品下线仍能读码）；`refundedQuantity` 只聚合 `oms_refund.status=1` 的件数；上限单位是明细行；管理端「数据导出」加第 3 张卡，元信息加 `dateLabel`、导出收敛为 `exportReportCsv(path, params)`；**踩坑**：MyBatis 映射 record 走位置自动映射不认别名，select 列顺序必须与 record 字段顺序逐列一致；后端 1194 单测、行 85.7%、管理端 355、H5 291、29 套 1907 项；无 DDL（schema 仍 V34）；v0.50.0 发布 | 已完成 |
| M54 | 支付对账中心：看板答「卖了多少」、结算单答「该给店主结多少」，但都建立在「库里支付单是真的」之上——只做逐笔核对、不做结算：`V35` 建 `oms_recon_batch` / `oms_recon_diff`（均不建带 `deleted` 的唯一键，「同渠道同账期只能有一份非作废批次」由 `ReconService` 现查）；`ReconChannel` 抽象 + `MockReconChannel`（默认全对，可注入 `channelOnly`/`localOnly`/`amountMismatch`），真实渠道未配账单下载直接报业务错误；三类差异 `1 渠道独有` / `2 库内独有` / `3 金额不符`，`diff_amount = 渠道 − 本地` 带符号、批次级取绝对值之和；**不变量 `matched + diffCount = 并集`，并集 = 本地 + 渠道 − 两边都有的商户单号数**（扣交集而非 matched）；`ReconService` 是唯一实现（run/importCsv/page/detail/diffs/handle/voidOne/exportDiffs + compare/parseBill），对 `oms_pay_record` **只读零 UPDATE**，批次是快照、要新数据就作废重跑；8 个管理端端点（执行 / 导入 / 列表 / 详情 / 差异 / 处理 / 作废 / 导出 11 列带 BOM），CSV 导入表头必须含 `outTradeNo,channelTradeNo,amount,paidAt`、≤2MB、≤5000 行；**踩坑**：MP 条件式 `eq(cond, col, normalizeChannel(x))` 会无条件求值，`channel=null` 直接抛错，必须先算 `channelFilter` 再判空；管理端「支付对账」页（4 KPI 排除已作废 + 执行/导入/详情三抽屉）；第 30 套 e2e `recon_e2e.py` 62 项；后端 1221 单测、行 85.5%、管理端 369、H5 291、30 套 1969 项；schema 到 V35；v0.51.0 发布 | 已完成 |
| M55 | 库存预警与补货建议：工作台能说「哪个 SKU 见底了」，但答不了「补多少」——`V36` 建 `pms_replenish_rule`（一 SKU 一条：`safety_stock` 默认 5 / `cover_days` 默认 15 / `min_order_qty` 默认 1 / `enabled` / `remark`）、`pms_replenish_order`（`replenish_no` = `RP` + `yyyyMMdd` + 6 位 / `item_count` / `total_qty` / `status` 0 待下单 1 已下单 2 已取消 / `sales_days` / `created_by` / `ordered_by` / `ordered_at` / `remark`）、`pms_replenish_order_item`（逐 SKU 快照 `available_stock/daily_sales/cover_days/safety_stock/min_order_qty/suggest_qty`），**三表均不建带 `deleted` 的唯一键**，「同 SKU 同时只允许一张待下单」由服务现查；**算法只有 `ReplenishService.suggestQty` 一份**：`dailySales = 窗口内已付款件数 ÷ salesDays`（2 位 HALF_UP，窗口 `pay_time ∈ [now−salesDays, now)`）→ `target = ceil(dailySales × coverDays) + safetyStock` → `raw = target − (stock − locked_stock)`，≤0 返回 0 → `ceil(raw / minOrderQty) × minOrderQty`，**预览与生成共用这段代码、前端传的数值不被采信**；**补货单任何状态都不改 `pms_sku.stock`、不写 `pms_stock_log`**（货还没到，改库存就是假账，真入库走 `SkuStockService.adjust` 写盘点流水 type=4）；11 个管理端端点 `/api/admin/replenish`（规则四口 / 预览 / 生成 / 列表 / 详情 / markOrdered / cancel / 导出 10 列 CSV 带 BOM），`skipped` 四类原因、`created = 0` 不落单；`preview.noRuleLowCount` 复用看板低库存阈值；管理端「补货建议」页 4 KPI + 参数条 + 可勾选建议表（行内试算）+ 补货单列表 + 规则抽屉 + 详情抽屉，`utils/replenish.ts` 14 纯函数 20 单测；第 31 套 e2e `replenish_e2e.py` 83 项；后端 1259 单测、行 85.3%、管理端 389、H5 291、31 套 2052 项；schema 到 V36；v0.52.0 发布 | 已完成 |
| M56 | 采购到货回填：M55 只算出「补多少」，货到了系统里没有落脚点——`V37` 给 `pms_replenish_order` 加 `arrived_qty`（默认 0）与 `received_at`（首次全齐写一次），`pms_replenish_order_item` 加 `arrived_qty`，新建 `pms_replenish_receipt`（`receipt_no` = `RR` + `yyyyMMdd` + 6 位）与 `pms_replenish_receipt_item`，**均不建带 `deleted` 的唯一键**；状态机 `0 待下单 → 1 已下单 → 3 部分到货 → 4 已到货`、`0 → 2 已取消`，**只有 1/3 可登记到货**；`SkuStockService.receive` 是采购入库唯一入口（加库存 + 「采购入库(8)」流水），`ReplenishReceiptService` 单事务逐行条件累加 `arrived_qty + n <= suggest_qty`，**超收一律拒、不做负到货冲销**（错数走批量调库存留「人工调整(4)」），已删除 SKU 拒、停用 SKU 放行；2 个端点 `POST/GET /api/admin/replenish/orders/{id}/receipts`；管理端补货单列表「已到 / 建议」列、状态 3/4 胶囊、详情「到货进度」+ 到货记录时间线、「登记采购到货」抽屉；第 32 套 e2e `replenish_receipt_e2e.py` 69 项；后端 1285 单测、行 85.4%、管理端 398、H5 291、32 套 2121 项；schema 到 V37；v0.53.0 发布 | 已完成 |
| M57 | 供应商主数据与补货拆单：M55/M56 答了「补多少、到了多少」，但补货单上没有「向谁买」——`V38` 建 `pms_supplier`（`code` 可空且建后不可改 / `status` 只启停不删除，**不建带 `deleted` 的唯一键**、编码与名称唯一性由服务层现查，种子 3 家），`pms_sku` 加 `supplier_id`（一 SKU 一个主供应商）、`pms_replenish_order` 加 `supplier_id/supplier_name` 快照；`SupplierNoService` 为编码唯一实现（留空 `SUP{id:04d}`、手填转大写入 `^[A-Z0-9][A-Z0-9_-]{1,31}$`、**禁占 `SUP+数字` 号段**）；4 个端点 `GET/POST /api/admin/suppliers`、`PUT /{id}`（无 code）、`PUT /{id}/status`，列表 keyword 同时匹配编码/名称/联系人 + `skuCount`；SKU 挂供应商走商品编辑 `skus[].supplierId` 三态（缺省不动 / `0` 清空 / 正数设置，不存在 id 整单回滚）；生成补货单按 `supplier_id` 分组拆单（升序、未指定最后），返回 `orderCount/orders[]/splitHint`，`created` 仍是明细总行数、单张时顶层回填；预览与单列表/详情下发 `supplierId/supplierName/supplierInactive`，停用不阻断补货、「同 SKU 只允许一张待下单」仍按 SKU 判定；第 33 套 e2e `supplier_e2e.py` 89 项；后端 1315 单测、行 85.55%、管理端 415、H5 291、33 套 2210 项；schema 到 V38；v0.54.0 发布 | 已完成 |
| M58 | 采购到货质检与让步接收：M56 的到货默认「到货即合格」，现实收货要检验——`V39` **只加列不建表**（`pms_replenish_rule.inspect_required` 默认 0 免检、`pms_replenish_receipt_item` 加 `qualified_qty/conceded_qty/rejected_qty`、`pms_replenish_order_item` 与 `pms_replenish_order` 各加 `received_qty/rejected_qty`，历史回填「全部合格」）；**不加待质检状态**，到货即检、结论与到货同一次提交；硬不变量 `arrived_qty = received_qty + rejected_qty`（到货含拒收），入库只加合格 + 让步、拒收只留痕不写流水，全拒收行不调 `receive` 但件数照样计入到货、整单可进「已到货(4)」；判定只有 `ReplenishReceiptService.inspectSplit` 一份（免检传三数报错 / 需检缺数报错 / 三数和不等于实到报错，负数由 DTO `@Min(0)` 先拦），累计走 `mapper.addArrived(id, arrived, received, rejected)` **一条条件 UPDATE 守三列**；结论现算不落库（1 全合格 / 2 含让步 / 3 部分拒收 / 4 全拒收），到货明细下发 `conclusion/conclusionLabel`；单表明细只落 `received_qty/rejected_qty`，三数快照留到货明细做审计；`preview` 行与订单明细行补 `inspectRequired` 下发，管理端规则抽屉「到货需质检」开关 + 预览「需检」胶囊 + 到货抽屉 780px 检验拆数列 + 详情 880px「已入库/已拒收」与结论胶囊；第 34 套 e2e `replenish_inspect_e2e.py` 70 项；后端 1330 单测、行 85.65%、管理端 425、H5 291、34 套 2280 项；schema 到 V39；v0.55.0 发布 | 已完成 |
| M59 | 采购退货（拒收件退供应商）：M58 能让收货拒收，但拒收件停在系统里没有出口——`V40` 建 `pms_purchase_return` / `pms_purchase_return_item`（`return_no` = `PT` + `yyyyMMdd` + 6 位，`idx_return_no` 只建普通索引、撞号现查顺延）并给 `pms_replenish_receipt_item` 加 `returned_qty`，三表**均不建带 `deleted` 的唯一键**；**额度锚在到货明细行**（可退 = 该批拒收 − 已退，同一补货明细可分多批到货、每批拒收是不同货，按补货行汇总会串批），可退清单只出 `可退 > 0` 的行，建单先逐行预检给可读文案再 `addReturned` 条件 UPDATE（`rejected_qty - returned_qty >= qty`）守额度、取消走 `releaseReturned` 释放；**退货是纯单据流**——不动 `pms_sku.stock`、不写 `pms_stock_log`、不改补货单状态（拒收件从未入库，扣库存就是假账）；状态机 `0 待退货 → 1 已退货`、`0 → 2 已取消`，已退货不可取消，确认/取消都是条件 UPDATE、重复调用幂等返回当前单；同一到货行只能填一次、一张单 ≤50 行、原因必填 ≤100、备注 ≤255、件数 1~99999；6 个管理端端点 `/api/admin/purchase-returns`（列表 / 详情 / 可退清单 / 建单 / 确认 / 取消）；管理端新页 `#/purchase-returns`（菜单在「补货建议」之后，**列表页不放新建退货**）+ 补货单详情 footer「申请退货（N 件）」+ 560px 抽屉（勾选即填满可退、原因必填）；第 35 套 e2e `purchase_return_e2e.py` 73 项；后端 1354 单测、行 85.46% / 分支 72.73%、管理端 445、H5 291、35 套 2353 项；schema 到 V40；v0.56.0 发布 | 已完成 |
| M27 | 评价运营闭环：店铺级汇总（均分/好评率/星级分布/待回复/近 7 天）、管理端六维筛选与待回复徽标、看板第 6 张待回复卡、H5 全部/有图/好评/差评筛选胶囊；全部现算不落冗余列；v0.20.0 发布 | 已完成 |
| M26 | 运营看板（工作台二期）：区间 KPI（GMV/净 GMV/客单价/转化率/退款率/新增会员）+ 环比 + 按天趋势 + 待办 5 项 + 热销 Top 5 + 低库存 Top 10，一次请求返回；聚合上移 server 层、`V20` 读路径索引、管理端整页重写；v0.19.0 发布 | 已完成 |

## 暂缓事项

- **微信 / 支付宝真实支付渠道**：需商户资质与密钥，当前保持 MOCK 闭环。
- **demo 云部署**：需云服务器或托管平台账号，当前仅 Docker Compose 本地部署。

> 规划书中「评价体系不做」等表述属于 v0.1 立项时的范围界定，评价体系及更多能力已在后续版本交付；以 README 与版本说明为准。
