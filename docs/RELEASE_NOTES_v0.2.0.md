# 易宸商城 YiChen Mall v0.2.0

发布日期：2026-12-13

## 在线资源

- 📖 文档站：https://limengcanyu.github.io/yichen-mall/
- 💻 源码：https://github.com/limengcanyu/yichen-mall
- 🏷️ Tag：`v0.2.0`
- 📜 完整变更：https://github.com/limengcanyu/yichen-mall/blob/main/CHANGELOG.md

## 本版主题

v0.1.0 交付了完整业务闭环，v0.2.0 聚焦「**可持续演进 + 质量护城河**」：数据库不再靠清库升级，
每次 push 都能自动验证单测、全链路和前端构建，运行态与依赖风险也能看见。

## 主要变更

### 数据库版本迁移（Flyway）

- 表结构改由 `yichen-mall-server/src/main/resources/db/migration/V1__init_schema.sql` 管理，
  应用启动时自动执行；旧的 `docker/mysql/init/01~05` 与 compose initdb 挂载已删除
- **老库自动 baseline 到 V1**：从 v0.1.0 升级上来的库不会重复建表，已有数据完整保留，
  以后加字段只需新增 `V2__xxx.sql` 再 `rebuild app`
- 演示数据从建表脚本中解耦为 seed：商品表为空时 `dev.sh start` 自动播种，
  `dev.sh demo` 随时复位；`dev.sh status` 打印当前 schema 版本

### 质量门禁升级

- 端到端回归接入 CI：`E2E regression` job 每次 push / PR 自动跑商城 19 项、会员 24 项、
  评价 40 项、支付并发 14 项，共 97 项断言
- 新增 `frontend` job：管理后台、买家前台 H5、文档站三个工程各自 `npm ci` →
  生产依赖审计 → `npm run build`
- `build` job 不再手动导建表 SQL，由测试上下文启动时的 Flyway 建表；单测增至 48 项
- 新增 `.github/dependabot.yml`：每周检查 Maven、3 个 npm 工程、GitHub Actions 的依赖更新

### 可观测性与接口文档

- Spring Boot Actuator：`/actuator/health`、`/actuator/info`、`/actuator/metrics`，
  `build-info` 自动写入版本与构建时间；`dev.sh status` 探活 health
- OpenAPI 3 + Swagger UI：`/swagger-ui.html`，按 `admin` / `mall` 分组的
  `/v3/api-docs/admin` 与 `/v3/api-docs/mall`，支持 Bearer 令牌在线调试

### 文档与一致性

- 文档站新增 Flyway 升级说明、CI 门禁说明、数据库变更 FAQ；修复部署页残留的旧版初始化描述
- 前后台版本号、`/api/ping` 返回值、Swagger 版本统一为 v0.2.0

## 兼容性说明

- 技术栈不变：Java 17 / Spring Boot 3.5.7 / MyBatis-Plus / MySQL 8 / Redis 7 / Vue 3 + TS
- **无破坏性 API 变更**；唯一可观察差异是 `/api/ping` 的 `data` 从
  `pong @ yichen-mall v0.1.0` 变为 `pong @ yichen-mall v0.2.0`
- 端口不变：API 8081 / 管理后台 8082 / H5 8083 / MySQL 13306 / Redis 16380 / S3 9000-9001
- 初始管理员账号不变：`admin / yichen123`（本地 demo，生产务必通过环境变量覆盖密钥与密码）
- 支付仍是 MOCK 渠道，微信/支付宝真实渠道暂缓；demo 云部署暂缓

## 从 v0.1.0 升级

```bash
git pull origin main
./scripts/dev.sh rebuild app     # Flyway 自动迁移，无需清库
./scripts/dev.sh status          # 确认 schema 版本与健康检查
```

如果只有演示数据被改乱，用 `./scripts/dev.sh demo` 复位即可，不需要动数据卷。

## 验证结果

- `mvn verify`：48/48 单测通过，Spotless / Checkstyle 通过
- 端到端：商城 19/19、会员 24/24、评价 40/40、支付并发 14/14
- CI run：build、E2E regression、3 个 Frontend 矩阵实例全部 success
- 文档站构建通过，线上地址 HTTP 200

## 暂缓事项（后续版本）

- 微信 / 支付宝真实支付渠道：需商户资质与密钥，当前保持 MOCK 支付闭环
- demo 云部署：需云服务器或托管平台账号，当前仅 Docker Compose 本地部署

---

许可证：Apache-2.0 · 易宸商城 · 易用的电商底座
