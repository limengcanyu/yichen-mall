# 易宸 · YiChen

> 易宸 · 易用的电商底座 —— 简易之易，众星之宸

单店 B2C 开源电商系统，模块化单体架构，预留多租户扩展能力。

## 快速开始

```bash
# 克隆并构建
git clone https://github.com/your-org/yichen.git
cd yichen
mvn -B verify

# 启动（JDK 17+）
cd yichen-server
mvn spring-boot:run

# 验证
curl http://localhost:8080/api/ping
```

## 模块结构

| 模块 | 说明 |
|------|------|
| yichen-common | 通用工具、统一响应/异常体系 |
| yichen-framework | 技术组件封装（安全、缓存、多租户预留） |
| yichen-system | 用户、角色、权限、字典 |
| yichen-product | 商品、分类、品牌、SKU |
| yichen-trade | 购物车、订单状态机、库存 |
| yichen-payment | 支付抽象层与渠道实现 |
| yichen-server | 启动与聚合模块 |

## 技术栈

Java 17 · Spring Boot 3.x · MyBatis-Plus · MySQL 8 · Redis 7 · Vue 3 + TypeScript

## 路线图（Roadmap）

- [x] M0 工程骨架：多模块 + 统一响应/异常 + CI
- [x] M1 用户与商品域：登录鉴权（JWT）+ 分类树 + SPU/SKU 管理
- [ ] M2 交易域（购物车 / 订单 / 库存）
- [ ] M3 支付
- [ ] M4 前端联调 + Docker 一键部署
- [ ] M5 开源发布 v0.1.0

## 许可证

[Apache License 2.0](LICENSE)
