# AGENTS.md

> 本文件供 AI 编码工具（Claude Code / Cursor / Codex 等）自动读取。改动项目结构、技术栈或约定后请同步更新本文件。

## 项目是什么

易宸（YiChen）——单店 B2C 开源电商系统，模块化单体架构，预留多租户扩展能力。口号「易宸 · 易用的电商底座」。许可证 Apache-2.0。名字寓意：易＝《易经》三义（简易/变易/不易）；宸＝北辰之居、众星共之。

## 技术栈

- Java 17（编译目标 17，`maven.compiler.release=17`）+ Spring Boot 3.5.x
- MyBatis-Plus 3.5.12（分页需单独依赖 `mybatis-plus-jsqlparser`，3.5.9+ 已拆分）
- MySQL 8.4（库名 `yichen_mall`，utf8mb4）+ Redis 7
- 不使用 Lombok（本机 JDK 25 兼容性考虑，getter/setter 手写）
- 前端规划 Vue 3 + TS（尚未开工）
- 前缀约定：Maven 模块 `yichen-*`，Java 包 `com.yichen.*`

## 模块结构

```
yichen-parent
├── yichen-common    # 纯 Java：统一响应 R/PageResult、ResultCode、BizException（零依赖）
├── yichen-framework # 技术组件：JWT/登录拦截器、MyBatis-Plus 配置、全局异常处理
├── yichen-system    # 用户、角色、权限（M1：登录鉴权）
├── yichen-product   # 商品、分类、SKU（M1：分类树 + SPU/SKU CRUD）
├── yichen-trade     # 购物车、订单状态机、库存（M2 待开发）
├── yichen-payment   # 支付抽象层 + 模拟/微信/支付宝（M3 待开发）
└── yichen-server    # 启动模块，application.yml 在这里
```

## 常用命令

```bash
mvn -B clean verify                     # 全量构建 + 测试（改 pom 后必须 clean）
mvn spring-boot:run -pl yichen-server   # 启动（端口 8081）
curl http://localhost:8081/api/ping     # 探活
```

## 本地环境

- 应用端口固定 **8081**（8080 被另一个项目 yichen-erp-admin 占用，勿动它，也勿动其容器 yichen-postgres / yichen-redis / 库 yichen_erp）
- 易宸专属容器：`yichen-mall-mysql`（127.0.0.1:3306，本地联调 root 空密码）+ `yichen-mall-redis`（127.0.0.1:6380）
- 初始库表：`docker/mysql/init/01_schema.sql`
- 初始管理员：admin / yichen123（仅本地开发，生产必须修改）

## 代码约定

- 所有对外接口返回 `R<T>`；业务错误抛 `BizException`，由 `GlobalExceptionHandler` 统一转换
- 错误码段位：0 成功；4xx 客户端错误；5xx 系统错误；1000+ 业务错误
- 实体：`@TableName` + `@TableId(type = IdType.AUTO)` + `@TableLogic` 逻辑删除（字段 `deleted`）
- 所有业务表必须带 `tenant_id`（默认 0 = 平台自营），为多租户预留
- 鉴权：`AuthInterceptor` 拦 `/api/**`，公开接口需在 `WebMvcConfig` 的 excludePathPatterns 中放行
- 当前用户从 `LoginContext` 获取
- 提交信息用 Conventional Commits（feat/fix/docs/chore…）

## 已踩过的坑

1. MyBatis-Plus 3.5.9+ 分页插件在 `mybatis-plus-jsqlparser` 模块，须单独引入
2. 自定义 parent（非 spring-boot-starter-parent）需在 compiler 插件开 `<parameters>true</parameters>`，否则 @PathVariable/@RequestParam 反射拿不到参数名报 500；改 pom 后须 `mvn clean` 才生效

## 当前进度与下一步

- [x] M0 工程骨架（commit 15ab88c）
- [x] M1 用户鉴权 + 商品域（commit 7d24fa2）
- [ ] M2 交易域：购物车（Redis，Hash 存购物项）、订单状态机（待支付→已支付→已发货→已完成/已取消）、库存锁定/扣减/回补、超时自动取消
- [ ] M3 支付（支付抽象接口 + 模拟支付）
- [ ] M4 前端联调 + Docker 一键部署
- [ ] M5 开源发布 v0.1.0

完整规划见仓库外工作区 `docs/开源电商系统规划.md`（M0~M5 里程碑、MVP 范围、不做清单）。

## MVP 范围内明确不做

优惠券/营销、分销、评价体系、多商家、完善售后、国际化——全部放 v2，不要擅自扩大范围。
