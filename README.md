<div align="center">

# 易宸商城 · YiChen Mall

**易宸家族的开源电商系统** —— 简易之易，众星之宸

[![CI](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml/badge.svg)](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml)
[![Docs](https://img.shields.io/badge/docs-在线文档-blueviolet.svg)](https://limengcanyu.github.io/yichen-mall/)
[![Tests](https://img.shields.io/badge/tests-926%20passing-brightgreen.svg)](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml)
[![Coverage](https://img.shields.io/badge/coverage-87.1%25-yellowgreen.svg)](https://github.com/limengcanyu/yichen-mall/actions)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17-orange.svg)](https://openjdk.org/projects/jdk/17/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.x-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![Release](https://img.shields.io/badge/release-v0.36.0-green.svg)](https://github.com/limengcanyu/yichen-mall/releases/tag/v0.36.0)

单店 B2C 开源电商系统 · 模块化单体 · 一套部署可开多家店 · Apache-2.0

`Java 17` `Spring Boot 3.x` `MyBatis-Plus` `MySQL 8` `Redis 7` `RustFS / S3` `Vue 3 + TypeScript`

</div>

---

## 为什么叫「易宸商城」

- **商城（Mall）**：与 `yichen-erp`、`yichen-pay`、`yichen-mes` 一样，用业务后缀明确项目职责，仓库目录统一为 `yichen-mall`。
- **易**，《易经》三义：**简易**——开箱即用，Docker 一键部署；**变易**——模块边界清晰，业务灵活可扩展；**不易**——订单状态机与库存一致性，核心稳定可靠。
- **宸**，北辰之居、众星共之——北极星安居其位，众星环绕。愿每一位贡献者都是环绕易宸的星辰。

## 特性

- **完整交易闭环**：分类 → 商品（SPU/SKU）→ 购物车 → 下单 → 支付 → 发货 → 确认收货
- **库存三段式**：下单锁定 / 支付扣减 / 取消回补，原子条件更新防超卖
- **订单状态机**：显式枚举流转校验，拒绝非法状态跳变；超时订单自动关闭
- **支付抽象层**：`PaymentChannel` 策略接口，模拟支付开箱可用；微信/支付宝按同一接口接入（真实渠道暂缓）
- **幂等支付确认**：重复回调不重复扣账，取消订单自动关闭支付单
- **统一响应/异常体系**：`R<T>` + 全局异常处理 + 业务错误码段位
- **一键部署**：`docker compose up -d --build` 六服务全栈启动（含 RustFS 对象存储，可切 MinIO）
- **买家前台 H5**：Vue 3 + Vant 4 移动端商城，首页 / 分类 / 商品详情 / 购物车 / 结算 / 支付 / 订单 / 售后全链路
- **游客免注册购物**：浏览器即身份（稳定 clientId → 隔离 userId），令牌失效自动续期，无需注册即可完成下单支付
- **会员体系**：手机号注册/登录（BCrypt + JWT），登录/注册时自动把游客购物车与历史订单归并到会员名下，购物车和订单不再因换设备而丢失；收货地址簿（增删改查 + 默认地址唯一）；订单保存收货信息快照
- **管理后台**：Vue 3 + Element Plus，品牌化界面 + 数据看板工作台，分类/商品/订单/评价/退款开箱管理，库存流水可追溯（按 SKU 或订单号查每次锁定、扣减、回补、盘点、退款回补），首页运营位可视化维护（文案/配图/点击去向/排序/上下架）
- **售后退款 v2**：按订单明细分件申请「仅退款 / 退货退款」，金额由服务端按单价×件数重算；部分退款不改订单状态，退完全部件数才转「退款中」，额度用 `refunded_amount` 条件占用与释放；退货退款走「待买家退货 → 待商家收货」，运营验货确认收货后才原路退款并按明细回补库存；买家 H5 多售后卡与物流填写，管理端「售后与退款」页含 6 概览卡、7 状态页签与明细抽屉，退款单与库存流水全程留痕，商品销量不回退
- **售后期限**：确认收货时间落库（`oms_order.finish_time`），已完成订单在「确认收货 + 15 天」内可申请售后，超期后端拒绝且买家 H5 隐藏入口；已发货在途不设限，窗口天数可用 `AFTER_SALE_WINDOW_DAYS` 配置（<=0 不限制）
- **换货**：售后第三种类型，买家寄回后商家收货回补库存、补发再扣减库存（流水 6/7），全程不退款、不改订单状态；换货完成件数计入已售后数量，不能再退再换
- **换规格**：同款同价可换尺码/颜色——申请时选目标 SKU，收货回补**原 SKU**、补发扣减**目标 SKU**，两笔流水各归各位；异价规格引导走退货退款
- **运费与包邮规则**：单条规则（包邮门槛 + 基础运费 + 启停）按**商品额**判定，算法只在服务端一处；默认全店免运费，管理端「运费规则」页可改（含买家视角三档试算预览）。结算页金额四行（商品金额 / 优惠券 / 运费 / 实付）由 `POST /api/orders/estimate` 试算，未达门槛提示「再买 ¥60 可包邮」，达门槛显示「已包邮」；运费不进优惠券门槛、不占售后额度，部分退款/换货不退运费，整单退款时随货退回并记 `refunded_freight`
- **自动确认收货**：发货时间 `ship_time` 落库，发货满 10 天仍未确认的订单由定时任务自动转「已完成」并写入确认收货时间，售后期限从自动确认起算；买家 H5 提示预计自动确认日期，管理端列表与详情展示发货/预计自动确认，窗口天数可用 `AUTO_CONFIRM_DAYS` 配置（<=0 关闭）
- **商品图片上传**：管理后台新增商品可直接上传主图（PNG/JPG/GIF/WebP，≤5MB，已移除 SVG），存储抽象层支持 **S3 兼容对象存储**（默认 RustFS，自动建桶+公共读；可切 MinIO/OSS/COS）与本地磁盘双实现，一键切换；文件类型魔数校验 + UUID 重命名防覆盖
- **三角色隔离**：ADMIN / MEMBER / GUEST 三类令牌边界清晰，`/api/admin/**` 与 `/api/member/**` 严格鉴权，游客访问会员接口返回 403
- **店铺体系（多租户）**：一套部署服务多家店——业务表统一 `tenant_id` 由 MyBatis-Plus 租户插件自动隔离，令牌带 `tid`、登录填店铺编码，平台超管统一建店/初始化主数据/启停，各店商品订单会员互不可见
- **三重 CI 保障**：926 项后端单测 + 512 项前端单测（vitest，管理端 234 / H5 278）+ 25 套端到端回归（1497 项断言）在 GitHub Actions 并行执行，3 个前端工程各自做依赖审计 + lint + 单测 + 构建；Dependabot 每周跟进 Maven/npm/Actions 依赖更新
- **可观测性**：Actuator 暴露 `health` / `info` / `metrics`（独立管理端口 8091，不对公网发布），构建版本随 jar 自动写入
- **性能基线可复现**：`scripts/load/run.sh` 一条命令起隔离压测环境（独立库 + 独立容器，不碰演示数据），k6 压分类树/热销列表/详情/下单四场景，并自动导出慢 SQL 与 EXPLAIN（见 [性能基线](docs/性能基线_2026-12-18.md)）

## 界面预览

**管理后台**（数据看板 / 商品管理 / 订单管理 / 库存流水 / 首页运营位）

| 工作台 | 商品管理 |
|:---:|:---:|
| ![工作台](docs/screenshots/admin-dashboard.png) | ![商品管理](docs/screenshots/admin-products.png) |

订单管理

![订单管理](docs/screenshots/admin-orders.png)

| 库存流水 | 首页运营位 |
|:---:|:---:|
| ![库存流水](docs/screenshots/admin-stock-logs.png) | ![首页运营位](docs/screenshots/admin-banners.png) |

新增商品（含图片上传）

![新增商品](docs/screenshots/admin-products-upload.png)

**买家前台 H5**（首页 / 商品详情）

| 首页 | 商品详情 |
|:---:|:---:|
| ![H5 首页](docs/screenshots/h5-home.png) | ![商品详情](docs/screenshots/h5-product.png) |

**交互式 API 文档**（Swagger UI，按管理端/买家端分组，可在线调试）

![Swagger UI](docs/screenshots/api-swagger.png)

## 快速开始

```bash
git clone https://github.com/limengcanyu/yichen-mall.git
cd yichen-mall
./scripts/dev.sh start     # 构建并启动全套服务（首次约 3~8 分钟）
```

启动后访问：

- **买家前台 H5**：http://localhost:8083 （移动端商城，桌面浏览器自动居中手机框，免注册直接逛）
- **管理后台**：http://localhost:8082 （初始账号 `admin / yichen123`，登录后可在右上角头像菜单「修改密码」，生产必须改）
- **后端 API**：http://localhost:8081 （探活 `GET /api/ping`）

📖 **在线文档**：https://limengcanyu.github.io/yichen-mall/ （快速开始 / 部署 / 架构 / FAQ）
本地开发、功能回归等详见 [开发文档](docs-site/guide/quick-start.md)。

### 启动与停止

项目只有一套启停方式——Docker Compose。`scripts/dev.sh` 是它的薄封装：

```bash
./scripts/dev.sh start     # 构建并启动全部服务（docker compose up -d --build）
./scripts/dev.sh status    # 容器状态 + 各端口探活
./scripts/dev.sh logs app  # 跟随后端日志（web / app-ui / mysql / redis / s3 同理）
./scripts/dev.sh rebuild app  # 改完后端代码后重建镜像并重启该服务
./scripts/dev.sh stop      # 停止容器，数据保留；再 start 秒级恢复
./scripts/dev.sh down      # 移除容器与网络，数据卷保留
./scripts/dev.sh clean     # 只删数据卷，不启动（清空数据，需输入 yes 确认）
./scripts/dev.sh reset     # 清空数据卷并重新初始化（数据库彻底重来，会丢数据）
./scripts/dev.sh demo      # 复位演示数据（回归跑完留下的测试商品会被下架）
```

> 表结构由 **Flyway** 在应用启动时自动迁移，脚本在 `yichen-mall-server/src/main/resources/db/migration/`。
> 改表只需新增 `V2__xxx.sql` 再 `./scripts/dev.sh rebuild app`，**不需要清库**，已有数据完好保留。
> `scripts/demo_data.sql` 只是演示数据：商品表为空时 `start` 会自动播种，想强制复位用 `demo`。

后端自带 Actuator（本机 `http://localhost:8081/actuator/`）：`/health` 存活状态、`/info` 构建版本、
`/metrics` JVM 与 HikariCP 指标；`dev.sh status` 也会探活 `/actuator/health`。
demo 环境未对这些端点鉴权，生产部署请限制在内网或加认证。

统一端口：买家前台 8083 / 管理后台 8082 / API 8081 / MySQL 13306 / Redis 16380 / S3 9000（控制台 9001）。

## 性能表现

单实例、MySQL 同机的实测基线（Intel i9-9880H / 16 核 / 32 GB，50 VU，数据集 5000 SPU + 15000 SKU）：

| 场景 | QPS | P95 | 说明 |
|------|-----|-----|------|
| 分类树 `GET /api/mall/categories` | 1415 | 79 ms | 每次请求全量加载分类后内存建树 |
| 首页热销 `GET /api/mall/spus?sort=sales` | 753 | 112 ms | 补 `V5` 复合索引后 QPS +67%、P95 −39% |
| 商品详情 `GET /api/mall/spus/{id}` | 1819 | 51 ms | SPU 主键 + SKU 按 spu_id |
| 下单链路（会话→加购→下单→查单） | 122 单/秒 | 416 ms（端到端） | 零 5xx，库存不足为合法业务返回 |

口径提醒：压测端与被测端同机、CPU 饱和，数字用于横向对比与量级判断，不是生产容量承诺。完整数据、EXPLAIN 证据与已知限制见 `docs/性能基线_2026-12-18.md`，复现用 `bash scripts/load/run.sh`。

## 模块结构

| 模块 | 说明 |
|------|------|
| yichen-mall-common | 通用工具、统一响应/异常体系 |
| yichen-mall-framework | 技术组件封装（安全、缓存、多租户隔离） |
| yichen-mall-system | 管理端用户、角色、权限、字典 |
| yichen-mall-member | 买家会员、注册登录、收货地址簿 |
| yichen-mall-product | 商品、分类、品牌、SKU |
| yichen-mall-trade | 购物车、订单状态机、库存 |
| yichen-mall-payment | 支付抽象层与渠道实现（mock 已实现，微信/支付宝占位） |
| yichen-mall-comment | 商品评价：提交/审核/回复、评分汇总、星级分布 |
| yichen-mall-server | 启动与聚合模块 |
| yichen-mall-admin-ui | 管理后台前端（Vue 3 + TS + Element Plus） |
| yichen-mall-app-ui | 买家前台 H5（Vue 3 + TS + Vant 4） |

## 文档

**在线文档站**：https://limengcanyu.github.io/yichen-mall/

**指南**

- [快速开始](docs-site/guide/quick-start.md)：环境准备、本地开发、功能回归
- [部署指南](docs-site/guide/deployment.md)：Docker Compose 与生产注意事项
- [架构说明](docs-site/guide/architecture.md)：模块依赖、订单状态机、库存模型、支付设计
- [常见问题](docs-site/guide/faq.md)

**项目资料**（在线文档站内可直接阅读）

- [规划与路线图](https://limengcanyu.github.io/yichen-mall/guide/plan.html)：立项定位、技术选型、里程碑与暂缓事项（[规划书原文](docs/开源电商系统规划.md)）
- [接口清单](https://limengcanyu.github.io/yichen-mall/guide/api.html)：分组速查 + Swagger 入口（[接口清单原文](docs/ai/API.md)）
- [版本说明](https://limengcanyu.github.io/yichen-mall/guide/releases.html)：v0.1.0 / v0.2.0 / v0.2.1 发布说明与升级步骤
- [全量体检报告](https://limengcanyu.github.io/yichen-mall/guide/audit.html)：质量体检结论与 P2/P3 修复记录（[报告原文](docs/全量体检报告_2026-12-13.md)）

**交互式 API 文档（Swagger UI）**：后端启动后访问 http://localhost:8081/swagger-ui.html ，
提供全部接口的在线调试（右上角 Authorize 填入登录 token 即可调用鉴权接口）；
OpenAPI JSON 在 http://localhost:8081/v3/api-docs 。接口按「管理端 / 买家端」分组，文档无需额外配置；生产部署请设 `SWAGGER_ENABLED=false` 关闭文档，Actuator 已在独立管理端口 8091（不对外发布）。

## 路线图（Roadmap）

- [x] M0 工程骨架：多模块 + 统一响应/异常 + CI
- [x] M1 用户与商品域：登录鉴权（JWT）+ 分类树 + SPU/SKU 管理
- [x] M2 交易域：购物车（Redis）/ 订单状态机 / 库存锁定-扣减-回补 / 超时自动关闭
- [x] M3 支付：支付单 + 渠道策略抽象（模拟支付闭环，微信/支付宝占位）
- [x] M4 联调部署：管理后台前端 + Docker Compose 一键部署
- [x] M5 开源发布：文档站 + 社区配套 + Release v0.1.0
- [x] M6 买家前台：H5 商城 + 游客免注册购物 + 公开商品接口 + 角色隔离
- [x] M7 会员体系：手机号注册登录 + 游客资产迁移 + 收货地址簿 + 三角色隔离
- [x] 商品评价：订单完成后评价、评分汇总、审核/回复
- [x] 商品图片上传与管理
- [x] M9 体验与运营：库存流水页 / 下单前库存预校验 / 购物车失效区 / 首页运营位 / 热销推荐（v0.3.0）
- [x] M10 性能与容量基线：隔离压测环境 + k6 四场景 + 慢查询复核 + 索引优化（V5）
- [x] M11 售后与退款最小闭环：整单退款申请/撤销、运营审核、库存回补与流水
- [x] M12 售后 v2：单品/多品退款、退货物流与确认收货、额度与库存流水、六套 e2e 回归
- [x] M13 售后期限：确认收货时间、15 天申请窗口、超期拦截与前端展示
- [x] M14 自动确认收货：发货时间落库、发货满 10 天自动完成与两端展示
- [x] M15 换货：寄回 → 收货回补 → 补发扣减，金额恒 0、不改订单状态，两端闭环
- [x] M16 换规格：同款同价换到目标 SKU，收货回补原 SKU、补发扣减目标 SKU，两端闭环
- [x] M17 换规格退差价：目标更便宜时补发完成自动原路退回差价，`{refundNo}D` 幂等，两端展示凭证
- [x] M18~M28：换规格补收差价、物流轨迹、运营看板、评价运营、售后原因字典（v0.11.0 ~ v0.21.0）
- [x] M29 运费与包邮规则：单条规则按商品额判定、结算试算与四行金额、运费不占售后额度、整单退款退运费（v0.22.0）
- [x] M30 阶梯满减活动：店铺级满 X 减 Y（1~5 档、无需领取）、一单只命中一条活动的最高档、与券「先活动后券」叠加、订单活动快照（v0.23.0）
- [x] M31 限时折扣：单品促销价（活动时间窗 + 规格明细）、成交价取「促销价与原价更低者」、原价划线 + 倒计时 + 已省、与满减及券三层叠加、订单行快照（v0.24.0）
- [x] M32 会员等级与积分：成长值自动升档、等级倍率发积分、下单积分抵现（冻结 → 扣减 → 发放 → 退款回滚）、等级模板与会员积分页、结算开关与订单积分行（v0.25.0）
- [x] M33 评价激励：评价即得积分（文字奖励 + 带图额外、不看星级）、只发会员、规则后台一处可改与启停、评价快照 `reward_points`、流水「评价奖励」与三端展示（v0.26.0）
- [x] M34 会员签到：每日签到与连签进度（`mkt_sign_in_rule` + 每人每天一行的 `ums_member_sign_in`）、第 N 天周期额外奖励、只加积分不加成长值、东八区自然日、规则后台一处可改与启停、H5 签到页与本月日历、流水「签到奖励」（v0.27.0）
- [x] M35 积分兑换优惠券：`mkt_point_exchange` 只配「多少分换哪张券」、券仍由 `mkt_coupon` 管、兑换「先校验 → 发券 → 扣分」同事务失败全回滚、与领券中心共享每人每券 1 张、只扣可用积分、管理端积分兑券页与买家 H5 兑换页（券卡 + 我的积分入口 + 我的券来源角标）（v0.28.0）
- [x] M36 性能与依赖收口：H5 按需引入 Vant（首屏 CSS −60.6%、JS −49.1%）、nginx gzip 与 `assets` 强缓存（H5 首屏裸传 −81%）、依赖补到 Boot 3.5.16 / element-plus 2.14 / vant 4.10 / vite 8.4.5、支付单状态改条件更新、两端 404 兜底、Hikari 显式配置、OpenAPI 143/143（100%）、压测重跑留新基线（v0.29.0）
- [x] M37 测试覆盖率补齐：不加功能只补测试，后端单测 623 → 818、整体行覆盖 75.9% → 86.6%（分支 70.7%）、九模块全部达标，并把「行 ≥70% / 分支 ≥55%」写进 `mvn verify` 的 JaCoCo `check`（不达标直接构建失败，排除 entity/dto/enums 载体）（v0.30.0）
- [x] M38 退货物流跟踪：退货寄出后可查退货轨迹（`oms_return_trace` + 懒同步 + 10 分钟节流），终态取商家确认收货、退货语境文案单独一套、管理端可强制刷新、H5 售后卡时间线（v0.31.0）
- [x] M39 多租户底座：一套部署开多家店（`sys_tenant` + JWT `tid` + 20 个服务改按上下文取租户 + 定时任务逐租户）、登录填店铺编码、店铺管理页（建店/建店长/初始化 7 类主数据/启停/到期）、子店权限隔离与菜单守卫（v0.32.0）
- [x] M40 H5 多店铺入口：买家在 H5 选店（首次弹一次、跳过即落平台自营）、公开店铺列表、选店头 `X-Tenant-Code`（令牌 `tid` 优先、停用立即 400）、游客购物车按店隔离与老 key 一次性迁移、会员切店弹确认登出、店铺停用兜底重弹（v0.33.0）
- [x] M42 店铺生命周期治理：把 M39 的 `sys_tenant.expire_at` 用起来——判定下沉 `TenantDirectory.active(now)`（**缓存事实不缓存结论**，到期当刻即拒绝登录/选店）、`TenantExpireTask` 只把 `status` 写实、`POST /api/admin/tenants/{id}/renew {days(1~3650), enable?}` 起算 `max(now, 原到期)` 且默认不改状态、`?expiring=true` 临期筛选 + 管理端「临期」标签/续期抽屉/看板第 5 卡（v0.35.0）
- [x] M43 店铺数据隔离审计：不加功能只做守门——五条硬契约 R1~R5 写进 `docs/ai/ARCHITECTURE.md`（租户条件只由插件追加 / 上下文生命周期成对 / 公开接口只读 / 平台级表极小化 / 唯一键分同店与全局）；用 MySQL general log 实测确认租户插件会改写相关子查询与 JOIN，据此删掉 `SpuService` 手拼的 `tenant_id`（M39 的「子查询不在改写范围」是误判）；新增 `TenantIsolationRulesTest` 4 条静态门禁（禁手写 `eq(*::getTenantId)`、禁 `DEFAULT_TENANT_ID`、禁 `@InterceptorIgnore`、建表必须含 `tenant_id`，白名单集中在测试内）；第 26 套 e2e `tenant_isolation_e2e.py` 80 项（甲乙两店在商品/买家/购物车/订单/售后/券/满减/运费/签到/评价奖励/售后原因/等级 12 个域各做一遍再用另一家令牌去取）（v0.36.0）
- [x] M41 平台超管跨店运营看板：一个接口 `GET /api/admin/dashboard/shops`（仅 `tid=0`）+ 管理端「店铺运营」页，全平台汇总 4 卡 + 每家店一行排行（GMV/净 GMV/退款率/付款单/客单价/会员/在售商品/待办，表头可本地重排）；**不写跨店 SQL**，逐店 `TenantContext.call` 复用单店看板同一套聚合，汇总比率按汇总值重算；停用店照常返回数字（v0.34.0）
- [ ] 微信/支付宝真实渠道接入（**暂缓**：需商户资质/密钥，当前仅 MOCK 支付闭环）
- [ ] demo 云部署（**暂缓**：需用户提供云服务器或托管平台账号，当前仅 Docker Compose 本地部署）

> 以上两项为明确暂缓事项，不属于当前版本待办；启动前需先补齐对应资质或账号。

## 参与贡献

欢迎 Issue 与 PR！请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 与
[行为准则](CODE_OF_CONDUCT.md)；发现安全问题请按 [SECURITY.md](SECURITY.md) 私下反馈。
小项目有大梦想，每一颗星都算数。

## 许可证

[Apache License 2.0](LICENSE)
