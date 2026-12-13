# 版本说明

- [v0.2.0 发布说明](https://github.com/limengcanyu/yichen-mall/blob/main/docs/RELEASE_NOTES_v0.2.0.md)（2026-12-13）
- [v0.1.0 发布说明](https://github.com/limengcanyu/yichen-mall/blob/main/docs/RELEASE_NOTES_v0.1.0.md)（首个正式版）
- [完整变更日志 CHANGELOG.md](https://github.com/limengcanyu/yichen-mall/blob/main/CHANGELOG.md)

## v0.2.0 · 可持续演进 + 质量护城河

发布日期：2026-12-13 · Tag：`v0.2.0`

- **Flyway 数据库迁移**：表结构由 `V1__init_schema.sql` 管理，老库自动 baseline 到 V1，不再需要清库升级；演示数据与建表脚本解耦，`dev.sh demo` 可随时复位。
- **质量门禁升级**：4 套端到端回归接入 CI（商城 19 / 会员 24 / 评价 40 / 支付并发 14，共 97 项断言）；新增前端矩阵 job 与 Dependabot 周检。
- **可观测性与接口文档**：Actuator 暴露 `health` / `info` / `metrics`；OpenAPI 3 + Swagger UI 按 `admin` / `mall` 分组。
- **文档一致性**：版本号统一为 v0.2.0，补齐 Flyway 升级、CI 门禁、数据库变更 FAQ。

验证结果：单测 48/48（发布快照）；P3 修复后新增 404 状态码测试，当前主线为 **49/49**。四套 e2e 全绿，CI 各 job success。

## v0.1.0 · 首个正式开源版本

- 单店 B2C、模块化单体、预留多租户，Apache-2.0 许可。
- 完整交易闭环、库存三段式、订单状态机、支付抽象层与模拟支付。
- 会员体系、商品评价、三角色隔离、双前端（管理后台 + 买家 H5）。
- 对象存储（S3 兼容，默认 RustFS）、Docker Compose 六服务一键部署。

> 发布当时的质量记录：单测 46/46，端到端商城 19 / 会员 24 / 评价 40 / 支付并发 14。

## 从 v0.1.0 升级到 v0.2.0

```bash
git pull origin main
./scripts/dev.sh rebuild app     # Flyway 自动迁移，无需清库
./scripts/dev.sh status          # 确认 schema 版本与健康检查
```

演示数据被改乱时执行 `./scripts/dev.sh demo`，不需要动数据卷。

## 暂缓事项

- 微信 / 支付宝真实支付渠道：需商户资质与密钥，当前保持 MOCK 闭环。
- demo 云部署：需云服务器或托管平台账号，当前仅 Docker Compose 本地部署。
