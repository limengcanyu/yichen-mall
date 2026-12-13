# 易宸商城 YiChen Mall v0.2.1

发布日期：2026-12-13

## 在线资源

- 📖 文档站：https://limengcanyu.github.io/yichen-mall/
- 💻 源码：https://github.com/limengcanyu/yichen-mall
- 🏷️ Tag：`v0.2.1`
- 📜 完整变更：https://github.com/limengcanyu/yichen-mall/blob/main/CHANGELOG.md

## 本版主题

v0.2.0 交付了 Flyway、CI 门禁、Actuator 与 OpenAPI；v0.2.1 是紧随其后的**补丁版**，收口全量体检发现的 P3 问题，并把散落在仓库里的项目资料接入文档站，保证「代码状态、文档状态、发布标签」三者一致。

## 主要变更

### 修复体检 P3 三项

- **HTTP 状态码**：框架级 404/405 不再被全局异常兜底成 `200 + code 500`；新增 `NoHandlerFoundException` / `NoResourceFoundException` / `HttpRequestMethodNotSupportedException` 处理，返回真实 HTTP 状态码。新增 `unknownPathReturnsReal404` 集成测试，单测 48 → 49。
- **README 徽章**：测试徽章数字与实际单测数同步为 49。
- **社区门面**：新增 `SECURITY.md`（漏洞披露渠道 + 默认凭据提醒 + 安全设计说明）与 `CODE_OF_CONDUCT.md`（Contributor Covenant 1.4 中文版），README「参与贡献」加入口。

### 文档站补齐资料入口

- 新增四页：`规划与路线图`、`接口清单`、`版本说明`、`全量体检报告`，均以「摘要 + GitHub 原文链接」形式接入，避免与 `docs/` 重复维护正文。
- VitePress 导航与侧边栏新增「项目资料」分组；README「文档」区改为「指南 + 项目资料」两组。
- 修正文档站陈旧数字：首页 40 项断言 → 49 单测 + 97 项端到端断言；快速开始区分 `functest.py` 手工回归与 CI 四套 e2e；FAQ「四个服务」→ 六服务。

### 版本号统一

- Maven 父 POM 与全部子模块、`package.json` / `package-lock.json`（根、admin-ui、app-ui、docs-site）、管理后台与 H5 页面角标、`/api/ping`、OpenAPI 版本、单测断言、README 徽章统一为 **v0.2.1**。

## 兼容性说明

- 技术栈不变：Java 17 / Spring Boot 3.5.7 / MyBatis-Plus / MySQL 8 / Redis 7 / Vue 3 + TS。
- **无破坏性 API 变更**；唯一可观察差异是 `/api/ping` 的 `data` 从 `pong @ yichen-mall v0.2.0` 变为 `pong @ yichen-mall v0.2.1`。
- 端口不变：API 8081 / 管理后台 8082 / H5 8083 / MySQL 13306 / Redis 16380 / S3 9000-9001。
- 初始管理员账号不变：`admin / yichen123`（本地 demo，生产务必通过环境变量覆盖）。
- 支付仍是 MOCK 渠道，微信/支付宝真实渠道暂缓；demo 云部署暂缓。

## 从 v0.2.0 升级

```bash
git pull origin main
./scripts/dev.sh rebuild app     # 版本号与异常处理器变更，重建后端镜像
./scripts/dev.sh status          # 确认 schema 版本与健康检查
```

Flyway 自动迁移，无需清库；演示数据被改乱时用 `./scripts/dev.sh demo` 复位即可。

## 验证结果

- `mvn verify`：49/49 单测通过，Spotless / Checkstyle 零违规
- 端到端：商城 19/19、会员 24/24、评价 40/40、支付并发 14/14
- CI：build、E2E regression、3 个 Frontend 矩阵实例、Docs、Release 全部 success
- 文档站构建通过，新增四页 HTTP 200

## 暂缓事项（后续版本）

- 微信 / 支付宝真实支付渠道：需商户资质与密钥，当前保持 MOCK 支付闭环
- demo 云部署：需云服务器或托管平台账号，当前仅 Docker Compose 本地部署
- 体检 P2 两项（支付确认越权、回调无验签）：真实支付接入前必须处理，当前仅记录

---

许可证：Apache-2.0 · 易宸商城 · 易用的电商底座
