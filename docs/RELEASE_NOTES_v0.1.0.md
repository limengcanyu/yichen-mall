# 易宸商城 YiChen Mall v0.1.0

> 易宸家族的开源电商系统 —— 易用的电商底座

首个正式开源版本。单店 B2C、模块化单体、预留多租户，Apache-2.0 许可。

## 在线资源

- 📖 文档站：https://limengcanyu.github.io/yichen-mall/
- 💻 源码：https://github.com/limengcanyu/yichen-mall
- 🏷️ Tag：`v0.1.0`

## 核心能力

- **完整交易闭环**：分类 → 商品（SPU/SKU）→ 购物车 → 下单 → 支付 → 发货 → 确认收货
- **库存三段式**：下单锁定 / 支付扣减 / 取消回补，原子条件更新防超卖；支付确认加行锁保证并发幂等
- **订单状态机**：显式枚举流转校验，拒绝非法跳变；超时订单自动关闭
- **会员体系**：手机号注册登录、游客资产（购物车 + 订单）自动迁移、收货地址簿
- **商品评价**：按订单明细评价、评分汇总实时回写商品、后台审核/回复、图片上传
- **三角色隔离**：ADMIN / MEMBER / GUEST 令牌边界清晰，鉴权防权限提升
- **双前端**：Vue 3 + Element Plus 管理后台、Vue 3 + Vant 4 买家 H5（游客免注册即逛即买）
- **对象存储**：S3 兼容（默认 RustFS，可切 MinIO），商品图/评价图上传，魔数校验 + 5MB 限制
- **一键部署**：Docker Compose 六服务全栈启动，含健康检查与启动顺序编排

## 技术栈

Java 17 · Spring Boot 3.5 · MyBatis-Plus · MySQL 8.4 · Redis 7 · RustFS/S3 · Vue 3 + TypeScript

## 快速开始

```bash
git clone https://github.com/limengcanyu/yichen-mall.git
cd yichen-mall
./scripts/dev.sh start
```

- 买家前台 H5：http://localhost:8083
- 管理后台：http://localhost:8082 （初始 `admin / yichen123`，生产务必修改）
- 后端 API：http://localhost:8081

完整指南见 [在线文档站](https://limengcanyu.github.io/yichen-mall/)。

## 质量保障

- 单元测试 **46/46** 通过（`mvn verify`）
- 端到端回归：商城 19 项、会员 24 项、评价 40 项、支付并发 14 项，全绿
- CI（GitHub Actions）：MySQL/Redis services + `mvn verify` + JaCoCo 覆盖率报告
- 文档站：GitHub Actions 自动部署到 Pages

## 暂缓事项（后续版本）

- 微信/支付宝真实渠道接入：当前为 MOCK 闭环；真实渠道需商户资质与密钥，暂缓排期。
- demo 云部署：当前仅 Docker Compose 本地部署；需用户提供云服务器或托管平台账号后另行安排。

## 变更明细

完整变更见仓库 [CHANGELOG.md](https://github.com/limengcanyu/yichen-mall/blob/main/CHANGELOG.md)。

## 许可

Apache-2.0
