# 规划与路线图

> 本文是立项规划的摘要。完整原文见 [docs/开源电商系统规划.md](https://github.com/limengcanyu/yichen-mall/blob/main/docs/开源电商系统规划.md)（v0.1，2026-12-04）。
> 规划书是立项时的快照；实际交付状态请以 [README 路线图](https://github.com/limengcanyu/yichen-mall#路线图roadmap) 和 [版本说明](/guide/releases) 为准。

## 定位与命名

- **易宸商城（YiChen Mall）**：易取《易经》三义——简易（开箱即用）、变易（业务灵活）、不易（核心稳定）；宸取「北辰居其所而众星共之」，暗合开源社区。
- 仓库 / 目录 / Maven 顶层 artifactId 为 `yichen-mall`，内部模块前缀 `yichen-mall-*`，Java 包根 `com.yichen.mall.*`；家族品牌 `yichen` / `com.yichen` 保留。
- 与 `yichen-erp`、`yichen-pay`、`yichen-mes` 保持姊妹项目命名风格。
- 业务定位：**单店 B2C 先行，架构预留多租户**；首版不做店铺体系与分账结算。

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

## 暂缓事项

- **微信 / 支付宝真实支付渠道**：需商户资质与密钥，当前保持 MOCK 闭环。
- **demo 云部署**：需云服务器或托管平台账号，当前仅 Docker Compose 本地部署。

> 规划书中「评价体系不做」等表述属于 v0.1 立项时的范围界定，评价体系及更多能力已在后续版本交付；以 README 与版本说明为准。
