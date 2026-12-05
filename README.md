# 易宸 · YiChen

> 易宸 · 易用的电商底座 —— 简易之易，众星之宸

单店 B2C 开源电商系统，模块化单体架构，预留多租户扩展能力。

## Docker 一键部署（推荐）

```bash
cd yichen
docker compose up -d --build
```

启动完成后：

| 服务 | 地址 | 说明 |
|------|------|------|
| 管理后台 | http://localhost:8082 | Vue 3 + Element Plus，初始账号 `admin / yichen123`（本地开发默认值，生产必须修改） |
| 后端 API | http://localhost:8081 | Spring Boot，探活 `GET /api/ping` |
| MySQL | 127.0.0.1:13306 | demo 模式无密码，仅绑定本机回环 |
| Redis | 127.0.0.1:16380 | 同上 |

## 本地开发

```bash
# 1. 启动依赖（或使用 docker compose 只起 mysql/redis）
docker run -d --name yichen-mall-mysql -p 127.0.0.1:3306:3306 \
  -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=yichen_mall \
  -v "$PWD/docker/mysql/init":/docker-entrypoint-initdb.d:ro mysql:8.4
docker run -d --name yichen-mall-redis -p 127.0.0.1:6380:6379 redis:7-alpine --appendonly yes

# 2. 后端（JDK 17+，端口 8081）
mvn -B verify
java -jar yichen-server/target/yichen-server-0.1.0-SNAPSHOT.jar

# 3. 管理后台前端（Node 18+）
cd yichen-admin-ui
npm install
npm run dev        # http://localhost:5174，已代理 /api 到 8081

# 4. 功能回归（40 项断言，覆盖 M0~M3）
export YICHEN_ADMIN_PASSWORD=yichen123
python3 scripts/functest.py
```

## 模块结构

| 模块 | 说明 |
|------|------|
| yichen-common | 通用工具、统一响应/异常体系 |
| yichen-framework | 技术组件封装（安全、缓存、多租户预留） |
| yichen-system | 用户、角色、权限、字典 |
| yichen-product | 商品、分类、品牌、SKU |
| yichen-trade | 购物车、订单状态机、库存 |
| yichen-payment | 支付抽象层与渠道实现（mock 已实现，微信/支付宝占位） |
| yichen-server | 启动与聚合模块 |
| yichen-admin-ui | 管理后台前端（Vue 3 + TS + Element Plus） |

## 技术栈

Java 17 · Spring Boot 3.x · MyBatis-Plus · MySQL 8 · Redis 7 · Vue 3 + TypeScript · Element Plus

## 路线图（Roadmap）

- [x] M0 工程骨架：多模块 + 统一响应/异常 + CI
- [x] M1 用户与商品域：登录鉴权（JWT）+ 分类树 + SPU/SKU 管理
- [x] M2 交易域：购物车（Redis）/ 订单状态机 / 库存锁定-扣减-回补 / 超时自动关闭
- [x] M3 支付：支付单 + 渠道策略抽象（模拟支付闭环，微信/支付宝占位）
- [x] M4 联调部署：管理后台前端 + Docker Compose 一键部署
- [ ] M5 开源发布 v0.1.0

## 许可证

[Apache License 2.0](LICENSE)
