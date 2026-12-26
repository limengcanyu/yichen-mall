<div align="center">

# 易宸商城 · YiChen Mall

**易用的电商底座** —— 简易之易，众星之宸

[![CI](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml/badge.svg)](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml)
[![Docs](https://img.shields.io/badge/docs-在线文档-blueviolet.svg)](https://limengcanyu.github.io/yichen-mall/)
[![Tests](https://img.shields.io/badge/tests-1330%20passing-brightgreen.svg)](https://github.com/limengcanyu/yichen-mall/actions/workflows/ci.yml)
[![Coverage](https://img.shields.io/badge/coverage-85.6%25-yellowgreen.svg)](https://github.com/limengcanyu/yichen-mall/actions)
[![E2E](https://img.shields.io/badge/e2e-34%20suites%20%C2%B7%202280%20asserts-informational.svg)](scripts/ci-e2e.sh)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17-orange.svg)](https://openjdk.org/projects/jdk/17/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![Release](https://img.shields.io/badge/release-v0.57.0-green.svg)](https://github.com/limengcanyu/yichen-mall/releases/tag/v0.57.0)

单店 B2C 起家 · 一套部署开多家店 · 模块化单体 · Apache-2.0

`Java 17` `Spring Boot 3.5` `MyBatis-Plus` `MySQL 8.4` `Redis 7` `RustFS / S3` `Vue 3 + TypeScript`

</div>

---

## 一眼看懂

| 买家 H5（Vant 4） | 管理后台（Element Plus） |
|:---:|:---:|
| ![买家 H5 首页](docs/screenshots/h5-home.png) | ![管理后台工作台](docs/screenshots/admin-dashboard.png) |

- **交易闭环**：分类 → 商品（SPU/SKU）→ 购物车 → 下单（成交价 − 满减 − 券 − 积分 + 运费五层算价）→ 支付 → 拆包裹发货 → 自动确认收货
- **售后闭环**：按明细分件申请「仅退款 / 退货退款 / 换货」，换货可换规格、可退差价、可补收差价；额度、库存、积分、券全程留痕
- **会员运营**：等级按成长值现算、积分冻结→扣减→发放→退款回滚、每日签到、评价即得积分、积分兑券
- **一套部署多店**：业务表 `tenant_id` 由 MyBatis-Plus 插件强制隔离，平台超管建店 + 一键初始化主数据 + 跨店运营看板，子店数据互不可见
- **批量作业**：商品/库存/改价 CSV 导入导出、售后批量审核、订单批量发货，都是「部分成功 + 逐行原因 + 可重试」
- **能对账的账**：店铺结算单靠看板同一套聚合、支付对账逐笔比渠道账单、供应商对账把到货 / 入库 / 拒收 / 已退 / 待退按月汇总并导出 CSV
- **可复现的质量**：1372 后端单测（行覆盖 85.5%）+ 756 前端单测 + 36 套 e2e（2416 项断言），CI 三 job 并行

## 为什么叫「易宸商城」

- **商城（Mall）**：与 `yichen-erp`、`yichen-pay`、`yichen-mes` 一致，用业务后缀明确职责，仓库目录统一为 `yichen-mall`。
- **易**，《易经》三义：**简易**——开箱即用，Docker 一键部署；**变易**——模块边界清晰，业务灵活可扩展；**不易**——订单状态机与库存一致性，核心稳定可靠。
- **宸**，北辰之居，众星共之——北极星安居其位，众星环绕。愿每一位贡献者都是环绕易宸的星辰。

## 特性

**交易与商品**

- 库存三段式：下单锁定 / 支付扣减 / 取消回补，全部条件 UPDATE 防超卖；每次变动写 `pms_stock_log`（锁定 / 扣减 / 回补 / 盘点 / 退款回补 / 换货回补 / 补发扣减）
- 订单状态机：显式枚举流转校验 + 条件更新抢流转权，超时订单自动关闭，发货满 N 天自动确认收货
- 金额链路唯一实现：`pay = 商品额（成交价）− 满减 − 券 − 积分 + 运费`；满减与包邮门槛按成交额、券门槛按原始商品额，售后额度 `goodsPayable = pay − 运费`
- 搜索与筛选：关键词同时匹配名称与副标题；价格区间与价格排序统一按「该 SPU 最低 SKU 价」，排序带 `id DESC` 兜底保证翻页稳定
- 商品编码：`SP000123` / `SP000123-0001` 自动生成后不可改，手填编码不得占用自动号段；批量导入导出的行锚点就建在编码上

**售后（M11 ~ M18、M38、M45）**

- 按订单明细分件申请，金额服务端按「单价 × 件数」重算；同单同时只允许一张进行中售后单
- 仅退款：同意即退款；退货退款：`待买家退货 → 待商家收货 → 已退款`，收货才退款并回补库存；换货：`收货回补原 SKU → 补发扣减目标 SKU`，金额恒 0
- 换规格：同 SPU 同价可换尺码/颜色，异价自动走「退差价」或「买家先补差价」
- 售后期限以确认收货时间为锚点（默认 15 天，可配），超期后端拒绝且 H5 隐藏入口
- 退货物流轨迹懒同步（10 分钟节流、`INSERT IGNORE` 幂等），管理端可强制刷新
- 批量审核：同意 / 拒绝 / 收货三个动作各自「部分成功」，逐单独立事务与结果码

**营销与会员（M22、M29 ~ M35）**

- 优惠券：满减与折扣两种、每人每模板 1 张、领取固化到期、未使用懒过期；整单退款才退券
- 阶梯满减：店铺级 1~5 档、无需领取、一单只命中一条活动的一档（多档不累加），与券「先活动后券」叠加
- 限时折扣：单品促销价，成交价取「促销价与原价更低者」，原价划线 + 倒计时 + 已省；与满减、券三层叠加
- 运费与包邮：单条规则（门槛 + 基础运费），算法只在服务端一处；结算页四行金额由 `POST /api/orders/estimate` 试算
- 会员等级：4 档现算（不改历史单），积分倍率随等级；100 积分抵 1 元，抵扣有上限、实付恒 ≥ 0.01
- 签到与评价奖励：连签周期额外奖励、只加积分不加成长值；评价即得积分（带图额外，不看星级），规则后台一处可改

**多店铺与运营（M26、M27、M39 ~ M43、M55）**

- 租户隔离五条硬契约 + 4 条静态门禁测试（禁手写租户条件、禁绕过插件、建表必须带 `tenant_id`）
- 买家 H5 可选店（令牌 `tid` 优先，防跨店越权），购物车按店隔离，会员切店弹确认登出
- 店铺生命周期：到期即停用（判定下沉目录服务、缓存事实不缓存结论），续期起算 `max(now, 原到期)`
- 运营看板：区间 KPI / 环比 / 趋势 / 热销 / 低库存 / 6 类待办；跨店看板逐店复用同一套聚合，不写跨店 SQL
- 评价运营：口碑汇总、6 维筛选、待回复直达；售后原因字典化并统计原因分布
- 库存预警与补货：每个 SKU 一条规则（安全库存 / 覆盖天数 / 起订量），按「窗口内已付款件数 ÷ 天数」算日均、目标水位 = 日均×覆盖 + 安全库存，缺口按起订量向上取整；补货单只是意向单，全程不改库存

**工程与质量**

- 一键部署：`./scripts/dev.sh start` 起六服务全栈（含 S3 兼容对象存储），Flyway 启动即迁移，改表不用清库
- 可观测：Actuator 走独立管理端口 8091（不对外发布），业务端口 `/actuator` 一律 404；全部接口带 OpenAPI 注解（`@Tag` / `@Operation` / `@Schema`），Swagger UI 在线可调试
- 质量门禁：`mvn verify` 带 JaCoCo `check`（逐模块行 ≥70% / 分支 ≥55%，不达标构建直接失败）
- 守门测试：状态流转只走条件更新、批量层不碰 Mapper、租户条件不手写……改错直接红

## 界面预览

**管理后台**（工作台 / 商品管理 / 订单管理）

| 工作台 | 商品管理 |
|:---:|:---:|
| ![工作台](docs/screenshots/admin-dashboard.png) | ![商品管理](docs/screenshots/admin-products.png) |

订单管理（含批量发货入口）

![订单管理](docs/screenshots/admin-orders.png)

**售后与营销**

| 售后与退款（原因分布 + 8 状态页签） | 满减活动 |
|:---:|:---:|
| ![售后与退款](docs/screenshots/admin-refunds.png) | ![满减活动](docs/screenshots/admin-promotions.png) |

| 限时折扣 | 会员（含签到规则卡） |
|:---:|:---:|
| ![限时折扣](docs/screenshots/admin-flash-sales.png) | ![会员](docs/screenshots/admin-members.png) |

**多店铺**

| 店铺管理 | 店铺运营（跨店排行） |
|:---:|:---:|
| ![店铺管理](docs/screenshots/admin-tenants.png) | ![店铺运营](docs/screenshots/admin-shops.png) |

**买家前台 H5**（首页 / 商品详情 / 每日签到 / 我的积分 / 我的）

| 首页 | 商品详情 |
|:---:|:---:|
| ![H5 首页](docs/screenshots/h5-home.png) | ![商品详情](docs/screenshots/h5-product.png) |

| 我的订单（商品明细 + 倒计时） | 每日签到 |
|:---:|:---:|
| ![我的订单](docs/screenshots/h5-orders.png) | ![每日签到](docs/screenshots/h5-sign-in.png) |

| 我的积分 | 我的 |
|:---:|:---:|
| ![我的积分](docs/screenshots/h5-points.png) | ![我的](docs/screenshots/h5-mine.png) |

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
- **管理后台**：http://localhost:8082 （初始账号 `admin / yichen123`，登录后右上角头像菜单可改密码，生产必须改）
- **后端 API**：http://localhost:8081 （探活 `GET /api/ping`，Swagger UI `http://localhost:8081/swagger-ui.html`）

📖 **在线文档**：https://limengcanyu.github.io/yichen-mall/ （快速开始 / 部署 / 架构 / FAQ）

### 启动与停止

项目只有一套启停方式——Docker Compose，`scripts/dev.sh` 是它的薄封装：

```bash
./scripts/dev.sh start        # 构建并启动全部服务（docker compose up -d --build）
./scripts/dev.sh status       # 容器状态 + 各端口探活
./scripts/dev.sh logs app     # 跟随后端日志（web / app-ui / mysql / redis / s3 同理）
./scripts/dev.sh rebuild app  # 改完后端代码后重建镜像并重启该服务
./scripts/dev.sh stop         # 停止容器，数据保留；再 start 秒级恢复
./scripts/dev.sh down         # 移除容器与网络，数据卷保留
./scripts/dev.sh demo         # 复位商品种子（分类/商品/SKU/轮播/评价/券）
./scripts/demo-seed.sh        # 演示态一键播种：再补会员/地址/订单/售后/评价/券/收藏/签到/子店
./scripts/dev.sh clean        # 只删数据卷，不启动（清空数据，需输入 yes 确认）
./scripts/dev.sh reset        # 清空数据卷并重新初始化（数据库彻底重来，会丢数据）
```

> 表结构由 **Flyway** 在应用启动时自动迁移（`yichen-mall-server/src/main/resources/db/migration/`）。
> 改表只需新增 `V3x__xxx.sql` 再 `./scripts/dev.sh rebuild app`，**不需要清库**。
> `reset` / `demo` 导入的演示商品要等应用重启才补上商品编码（`SP000123`），必要时 `docker compose restart app` 触发一次（`demo-seed.sh` 已内置）。
> `demo-seed.sh` 走真实接口造数（下单/支付/发货/收货/售后审核都由状态机推进），按订单状态**幂等补齐**，重复执行不会把订单越堆越多；`demo` 只灌商品种子，不造业务数据。

统一端口：买家前台 8083 / 管理后台 8082 / API 8081 / MySQL 13306 / Redis 16380 / S3 9000（控制台 9001）。

## 性能表现

单实例、MySQL 同机的实测基线（Intel i9-9880H / 16 核 / 32 GB，50 VU，数据集 5000 SPU + 15000 SKU）：

| 场景 | 吞吐 | P95 | 说明 |
|------|-----|-----|------|
| 分类树 `GET /api/mall/categories` | 11927 次/秒 | 6.9 ms | 60 秒分类缓存（v0.43.0）+ 内存建树 |
| 商品列表 `GET /api/mall/spus?sort=sales` | 1948 次/秒 | 38.1 ms | 最低价子查询 + 30 秒计数缓存（v0.41.0）+ 30 秒活动缓存（v0.42.0） |
| 商品详情 `GET /api/mall/spus/{id}` | 2519 次/秒 | 32.3 ms | SPU 主键 + SKU 按 `spu_id` 批量取 + 30 秒活动缓存（v0.42.0） |
| 下单链路（会话 → 加购 → 下单 → 查单） | 173.7 单/秒 | 173.6 ms | 零 5xx，库存不足是合法业务返回 |

口径提醒：压测端与被测端同机、CPU 饱和，数字用于横向对比与量级判断，不是生产容量承诺。
本次复测（2026-12-24，v0.40.0）宿主机上还有其它项目容器并行，分类树与详情这两个短请求比 2026-12-22 那轮低 20%~28%——同代码同数据集重跑一轮就浮动 19%，列表与下单与上轮持平（±1.5%），归因边界见基线文档第 4 节。
**列表的 885 → 1269 次/秒（+43.3%）来自 v0.41.0 的 M48-1**：分页 `COUNT(*)` 从「每次请求都算」改成「同一筛选条件 30 秒本地缓存」并让计数与排序解耦，那条累计 1093 秒的头号慢 SQL 降到 0.27 秒、MySQL CPU 峰值 690% → 424%（见基线文档 §7）。
**列表再 1269 → 1948（+53.5%）、详情 1522 → 2519（+65.5%）来自 v0.42.0 的 M48-2**：促销价取价链路上每次请求一次的 `mkt_flash_sale` 查询改成「启用活动集合 30 秒本地缓存 + 时间窗内存判定」，该 SQL 从 22.9 万次 / 119 秒降到 49 次 / 0.023 秒，价格口径一位未变（见基线文档 §8）。

**分类树 3642 → 11927 次/秒（+227.5%）来自 v0.43.0 的 M48-3**：`pms_category` 从「每请求一次全表」改成「当前租户全部分类 60 秒本地缓存 + 买家树内存过滤 + 写路径主动失效」，该 SQL 从 65.8 万次 / 302 秒降到 50 次 / 0.026 秒，MySQL CPU 峰值只剩 36.9%（见基线文档 §9）。

**v0.45.0 的 M48-4** 不改取价与计数口径，只把三个缓存收敛成一份 `LocalTtlCache` 并加上同 key single-flight：TTL 到期瞬间 50 个并发原本各查一次库（上表里那「50 / 49 / 50 次」就是 VU 数），现在每窗口只查 1 次——50 线程压 75 秒打到 12.7 万次请求，`pms_category` 只查了 2 次（见基线文档 §10）。它对均值影响很小，省的是**每次到期放给 MySQL 的那一波尖刺**。
完整数据、EXPLAIN 证据与已知限制见 `docs/性能基线_2026-12-24.md`（上一版 `docs/性能基线_2026-12-22.md` 保留作对比），复现用 `bash scripts/load/run.sh`（支持 `--only list` 单场景验收）。

## 模块结构

| 模块 | 说明 |
|------|------|
| yichen-mall-common | 通用工具、统一响应 `R<T>` / 异常体系 |
| yichen-mall-framework | 技术组件封装（安全、缓存、多租户隔离） |
| yichen-mall-system | 管理端用户、角色、权限、字典 |
| yichen-mall-member | 买家会员、等级积分、签到、地址簿 |
| yichen-mall-product | 商品、分类、品牌、SKU、限时折扣、收藏足迹 |
| yichen-mall-trade | 购物车、订单状态机、库存、售后、优惠券、满减、运费 |
| yichen-mall-payment | 支付抽象层与渠道实现（mock 已实现，微信/支付宝占位） |
| yichen-mall-comment | 商品评价：提交、审核、回复、评分汇总、评价奖励 |
| yichen-mall-server | 启动、聚合、看板与租户管理 |
| yichen-mall-admin-ui | 管理后台前端（Vue 3 + TS + Element Plus） |
| yichen-mall-app-ui | 买家前台 H5（Vue 3 + TS + Vant 4） |

## 文档

**在线文档站**：https://limengcanyu.github.io/yichen-mall/

**指南**

- [快速开始](docs-site/guide/quick-start.md)：环境准备、本地开发、功能回归
- [演示导览](https://limengcanyu.github.io/yichen-mall/guide/demo.html)：20 分钟走完下单 → 售后 → 批量发货 → 商品批量 → 多店铺
- [部署指南](docs-site/guide/deployment.md)：Docker Compose 与生产注意事项
- [架构说明](docs-site/guide/architecture.md)：模块依赖、订单状态机、库存模型、支付设计
- [常见问题](docs-site/guide/faq.md)

**项目资料**

- [规划与路线图](https://limengcanyu.github.io/yichen-mall/guide/plan.html)：立项定位、技术选型、里程碑与暂缓事项
- [接口清单](https://limengcanyu.github.io/yichen-mall/guide/api.html)：分组速查 + Swagger 入口
- [版本说明](https://limengcanyu.github.io/yichen-mall/guide/releases.html)：逐版发布说明与升级步骤
- [全量体检报告](https://limengcanyu.github.io/yichen-mall/guide/audit.html)：质量体检结论与修复记录

OpenAPI JSON 在 `http://localhost:8081/v3/api-docs`；生产部署请设 `SWAGGER_ENABLED=false` 关闭文档。

## 路线图（Roadmap）

早期（M0 ~ M17）按依赖顺序逐层落地，M18 之后按业务域成组推进，每个里程碑都以「设计文档 → 后端 → 前端 → e2e → 版本收口」交付。

- [x] M0 工程骨架：多模块 + 统一响应/异常 + CI
- [x] M1 用户与商品域：JWT 鉴权 + 分类树 + SPU/SKU 管理
- [x] M2 交易域：购物车（Redis）/ 订单状态机 / 库存锁定-扣减-回补 / 超时关闭
- [x] M3 支付：支付单 + 渠道策略抽象（模拟支付闭环，微信/支付宝占位）
- [x] M4 联调部署：管理后台 + Docker Compose 一键部署
- [x] M5 开源发布：文档站 + 社区配套 + v0.1.0
- [x] M6 买家前台：H5 商城 + 游客免注册购物 + 三角色隔离
- [x] M7 会员体系：手机号注册登录 + 游客资产迁移 + 地址簿
- [x] M8 评价与对象存储：订单完成后评价、评分汇总、审核/回复、S3 图片上传
- [x] M9 体验与运营：库存流水 / 库存预校验 / 首页运营位 / 热销推荐（v0.3.0）
- [x] M10 性能与容量基线：隔离压测环境 + k6 四场景 + 索引优化（v0.4.0）
- [x] M11 售后与退款最小闭环：整单退款申请/撤销、运营审核、库存回补（v0.4.0）
- [x] M12 售后 v2：单品/多品退款、退货物流与确认收货、额度与库存流水（v0.5.0）
- [x] M13 售后期限：确认收货时间落库、15 天申请窗口、超期拦截（v0.6.0）
- [x] M14 自动确认收货：发货时间落库、发货满 10 天自动完成（v0.7.0）
- [x] M15 换货：寄回 → 收货回补 → 补发扣减，金额恒 0、不改订单状态（v0.8.0）
- [x] M16 换规格：收货回补原 SKU、补发扣减目标 SKU（v0.9.0）
- [x] M17 换规格退差价：目标更便宜时补发完成自动原路退回，`{refundNo}D` 幂等（v0.10.0）
- [x] M18 ~ M28：换规格补收差价、订单发货物流、拆包裹发货、搜索筛选、优惠券、订单中心增强、收藏足迹、物流轨迹、运营看板、评价运营、售后原因字典（v0.11.0 ~ v0.21.0）
- [x] M29 运费与包邮规则：单条规则按商品额判定、结算试算与四行金额、运费不占售后额度（v0.22.0）
- [x] M30 阶梯满减：店铺级 1~5 档、无需领取、一单只命中一条活动的一档、与券「先活动后券」（v0.23.0）
- [x] M31 限时折扣：单品促销价、成交价取低者、原价划线 + 倒计时、与满减及券三层叠加（v0.24.0）
- [x] M32 会员等级与积分：成长值自动升档、等级倍率发积分、下单积分抵现与退款回滚（v0.25.0）
- [x] M33 评价激励：评价即得积分（带图额外、不看星级）、规则后台一处可改与启停（v0.26.0）
- [x] M34 会员签到：每日签到与连签进度、第 N 天周期额外奖励、只加积分不加成长值（v0.27.0）
- [x] M35 积分兑券：兑换「先校验 → 发券 → 扣分」同事务、只扣可用积分、与领券中心共享每人每券 1 张（v0.28.0）
- [x] M36 性能与依赖收口：Vant 按需引入（首屏 CSS −60.6% / JS −49.1%）、gzip 与强缓存（H5 首屏裸传 −81%）、依赖全量升级（v0.29.0）
- [x] M37 测试覆盖率补齐：后端单测 623 → 818、整体行覆盖 75.9% → 86.6%，并把覆盖率门槛写进 `mvn verify`（v0.30.0）
- [x] M38 退货物流跟踪：退货寄出后可查轨迹、懒同步 + 节流、终态取商家确认收货（v0.31.0）
- [x] M39 多租户底座：一套部署开多家店（`sys_tenant` + JWT `tid` + 服务按上下文取租户）、建店/初始化/启停/到期（v0.32.0）
- [x] M40 H5 多店铺入口：买家选店、`X-Tenant-Code`（令牌 `tid` 优先）、购物车按店隔离、停用兜底（v0.33.0）
- [x] M41 平台超管跨店运营看板：一个接口 + 逐店复用单店聚合、汇总比率按汇总值重算（v0.34.0）
- [x] M42 店铺生命周期治理：到期即停用（缓存事实不缓存结论）、续期起算 `max(now, 原到期)`、临期筛选与看板卡（v0.35.0）
- [x] M43 店铺数据隔离审计：五条硬契约 + 4 条静态门禁测试，用 MySQL general log 实测确认插件改写范围（v0.36.0）
- [x] M44 商品批量维护：`spu_no` / `sku_no` 可读编码（先插后回写、建后不可改）、CSV 导入导出（任一行有错整批回滚）、库存批量调整（v0.37.0）
- [x] M45 售后批量处理：同意 / 拒绝 / 收货三个动作部分成功、六类副作用只在 `RefundService` 一份、管理端勾选批量（v0.38.0）
- [x] M46 订单批量发货：CSV 三列（订单号/承运商/运单号）、预览只校验不落库、执行逐单部分成功、只做整单发完（v0.39.0）
- [x] M47-0 订单列表商品明细：列表下发前 3 行商品快照与件数、H5 订单卡片带缩略图、不改表结构（v0.40.0）
- [x] M47-1 管理端订单列表明细：与买家列表共用一份明细装饰、包裹件数优先复用 `itemCount`（v0.44.0）
- [x] M48-1 列表计数缓存：同一筛选条件 30 秒本地缓存、计数与排序解耦、`total` 兜底不下于已返回序号（v0.41.0）
- [x] M48-2 促销价读缓存：缓存「启用活动集合」、时间窗用请求时刻现算，列表 1948 / 详情 2519 次/秒（v0.42.0）
- [x] M48-3 分类树读缓存：全租户分类 60 秒缓存 + 买家树内存过滤 + 写路径失效，分类树 3642 → 11927 次/秒（v0.43.0）
- [x] M48-4 缓存统一与防击穿：一份 `LocalTtlCache` + per-key 锁，到期时查库次数从「等于并发数」降到「等于窗口数」（v0.45.0）
- [x] M49 商品相册与图文详情：新建 `pms_spu_image`、管理端加图/排序/删图、H5 轮播与竖排长图、老商品回退主图（v0.46.0）
- [x] M50 SKU 批量改价：CSV 两列 `skuNo,price`、预览逐行当前→目标价、超两位小数直接拒绝、涨/降/未变分开计数（v0.47.0）
- [x] M51 店铺结算对账：按区间把已付款订单与已完成退款聚成快照单、生成后只能确认/作废、净 GMV 与看板同一套聚合（v0.48.0）
- [x] M52 数据导出中心：下载通道收敛到 `CsvDownload`、订单流水 17 列与结算单 15 列按筛选条件导 CSV（带 BOM）、超 5000 行直接拒绝（v0.49.0）
- [x] M53 订单明细导出：一行一条商品明细 19 列、同一单明细相邻、退款件数只算已完成售后、skuNo 取主数据 / skuName 取快照（v0.50.0）
- [x] M54 支付对账中心：按渠道 + 账期把渠道账单与库内成功支付单逐笔比对、三类差异（渠道独有 / 库内独有 / 金额不符）带符号差额、CSV 导入账单、差异导出 11 列，只标差异不回写支付单（v0.51.0）
- [x] M55 库存预警与补货建议：每个 SKU 一条规则（安全库存 / 覆盖天数 / 起订量），按最近 N 天真实销量算建议量、按起订量取整，一键生成补货单；补货单不改库存，同 SKU 只允许一张待下单（v0.52.0）
- [x] M56 采购到货回填：补货单标记已下单后按明细行登记到件数，每次登记真实增加库存并写「采购入库」流水，支持部分到货（1 → 3）与全部到齐（→ 4）；超收整单拒绝、错数走批量调库存（v0.53.0）
- [x] M57 供应商主数据与补货拆单：一家供应商一行、SKU 挂一个主供应商（三态赋值：缺省不动 / 0 清空 / 正数设置），生成补货单按供应商自动拆成多张并给 `splitHint`，未指定供应商单独成单；供应商只启停不删除，停用不阻断补货（v0.54.0）
- [x] M58 采购到货质检与让步接收：按 SKU 开关需检，需检时一次登记填「合格 / 让步 / 拒收」三个数，和必须等于实到；入库只加合格 + 让步，拒收只留痕不写流水，全拒收的单照样能进「已到货」；四种结论（全合格 / 含让步 / 部分拒收 / 全拒收）现算不落库（v0.55.0）
- [x] M59 采购退货（拒收件退供应商）：退货额度锚在到货明细行（可退 = 拒收 − 已退），从补货单详情挑拒收行建单、件数可少于可退，建单占额度、取消释放额度，确认已退或取消；退货是纯单据流——不动库存、不写库存流水、不改补货单状态（拒收件从未入库）（v0.56.0）
- [x] M60 供应商对账（拒收/退货口径汇总 + 月结导出）：零建表零加列，按到货时间把某区间内每个供应商的到货 / 入库 / 拒收 / 已退 / 待退一次算清（已退含已建单未确认的占用，所以「已退 + 待退 = 拒收」恒成立）；「未指定供应商」单独成行计入合计、恒定排最后；汇总表可下钻到明细、导出 12 列 CSV（超 20000 行直接拒绝），5 张 KPI 直观看拒收率（v0.57.0）
- [ ] 微信/支付宝真实渠道接入（**暂缓**：需商户资质与密钥，当前仅 MOCK 支付闭环）
- [ ] demo 云部署（**暂缓**：需云服务器或托管平台账号，当前仅 Docker Compose 本地部署）

> 以上两项为明确暂缓事项，不属于当前版本待办；启动前需先补齐对应资质或账号。

## 参与贡献

欢迎 Issue 与 PR！请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 与
[行为准则](CODE_OF_CONDUCT.md)；发现安全问题请按 [SECURITY.md](SECURITY.md) 私下反馈。
小项目有大梦想，每一颗星都算数。

## 许可证

[Apache License 2.0](LICENSE)
