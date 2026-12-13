# 全量体检报告

> 摘要页。完整原文见 [docs/全量体检报告_2026-12-13.md](https://github.com/limengcanyu/yichen-mall/blob/main/docs/全量体检报告_2026-12-13.md)。
> 体检日期：2026-12-13 · 基准：v0.2.0（commit `cdc6205`）· 性质：只读体检，未改功能代码。
> P3 三项修复已在 **v0.2.1** 发布；P2 两项也已修复，待随下一补丁版本发布。

## 总体结论

项目处于健康、可交付状态。9 个后端模块 + 3 个前端工程；`mvn verify` 全绿，Spotless / Checkstyle 零违规，四套 e2e（19 / 24 / 40 / 18）、三个前端构建、CI 各 job 均通过。

| 级别 | 数量 | 说明 |
|------|------|------|
| P0 致命 | 0 | 无数据泄露、无远程代码执行、无越权篡改他人资产 |
| P1 高危 | 0 | — |
| P2 中等 | 2 | 支付确认越权、回调无验签，均已修复待发布 |
| P3 低危 | 3 | 均已修复并随 v0.2.1 发布，见下方修复记录 |

## P2 · 已修复（待随下一补丁版本发布）

- **P2-1 支付确认未校验归属** ✅：`PaymentService` 拆分为 `confirmByUser`（校验 JWT 用户与支付单归属）与 `handleNotify`（渠道验签后确认）两条路径；他人确认返回业务错误且不改任何状态。
- **P2-2 回调 webhook 放行且 MOCK 渠道不验签** ✅：`MockPaymentChannel` 校验 HMAC-SHA256 签名，`prepay` 返回 `notifySign`，密钥由 `MOCK_PAY_SIGN_SECRET` 配置、`MOCK_PAY_VERIFY_SIGN` 可临时关闭验签。接入微信 V3 / 支付宝 RSA2 时仍需各自实现平台验签。

> 真实渠道接入与 demo 云部署仍按所有者决定暂缓，本次只修 MOCK 路径的安全缺陷。

## P3 · 已修复

| 项 | 修复方式 |
|----|----------|
| P3-1 README 测试徽章数字过期 | 徽章随单测数同步（当前 58，待发布时同步） |
| P3-2 全局异常把 404/405 包装成 200 | 新增 `NoHandlerFoundException` 等处理，返回真实 HTTP 状态码；新增集成测试 |
| P3-3 缺 `SECURITY.md` / `CODE_OF_CONDUCT.md` | 新增安全披露渠道与 Contributor Covenant 1.4 中文版行为准则，README 加入口 |

修复后单测由 48 → 49 → **58**（新增 404 状态码测试 1 项 + 支付安全测试 9 项），Spotless / Checkstyle 零违规。`CHANGELOG.md` 与 v0.2.0 / v0.2.1 发布说明中的数字是发布当时的快照，保持历史原样。

## 做得好的地方

越权防护（用户 ID 均来自 JWT 上下文）、角色隔离清晰、无吞异常 / 无 TODO、SQL 注入风险低、文件上传魔数校验、敏感信息未泄露、依赖干净、工程化完备（Flyway / CI / Dependabot / OpenAPI / 文档站）。

## 建议项（择机优化）

源码 SPDX 许可证头、app 容器 healthcheck 改用 `/actuator/health`、后端 Maven 依赖漏洞扫描、评估是否保留 `CLAUDE.md` 兼容别名。JWT / S3 的 dev 默认密钥已有环境变量覆盖机制，真实上线务必替换。
