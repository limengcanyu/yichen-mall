# 全量体检报告

> 摘要页。完整原文见 [docs/全量体检报告_2026-12-13.md](https://github.com/limengcanyu/yichen-mall/blob/main/docs/全量体检报告_2026-12-13.md)。
> 体检日期：2026-12-13 · 基准：v0.2.0（commit `cdc6205`）· 性质：只读体检，未改功能代码。
> P3 三项修复已在 **v0.2.1** 发布；P2 两项因真实支付暂缓保持记录。

## 总体结论

项目处于健康、可交付状态。9 个后端模块 + 3 个前端工程；`mvn verify` 全绿，Spotless / Checkstyle 零违规，四套 e2e（19 / 24 / 40 / 14）、三个前端构建、CI 各 job 均通过。

| 级别 | 数量 | 说明 |
|------|------|------|
| P0 致命 | 0 | 无数据泄露、无远程代码执行、无越权篡改他人资产 |
| P1 高危 | 0 | — |
| P2 中等 | 2 | 支付确认越权、回调无验签（MOCK 阶段影响有限） |
| P3 低危 | 3 | 均已修复，见下方修复记录 |

## P2 · 接入真实支付前必须处理

- **P2-1 支付确认未校验归属**：`POST /api/payments/{payNo}/confirm` 只按 `payNo` 查记录，未比对当前登录用户，已登录用户理论上可确认他人待支付单。MOCK 阶段无真实资金流，风险受限。
- **P2-2 回调 webhook 放行且 MOCK 渠道不验签**：`/api/payments/notify/**` 放行鉴权，`MockPaymentChannel.parseNotify` 仅提取 `payNo`。接入微信 V3 / 支付宝 RSA2 时必须实现平台验签，并校验金额、订单号与本地记录一致。

> 因「微信 / 支付宝真实渠道暂缓」，这两项保持记录不动，不进入当前版本修复范围。

## P3 · 已修复

| 项 | 修复方式 |
|----|----------|
| P3-1 README 测试徽章数字过期 | 徽章随单测数同步至 49 |
| P3-2 全局异常把 404/405 包装成 200 | 新增 `NoHandlerFoundException` 等处理，返回真实 HTTP 状态码；新增集成测试 |
| P3-3 缺 `SECURITY.md` / `CODE_OF_CONDUCT.md` | 新增安全披露渠道与 Contributor Covenant 1.4 中文版行为准则，README 加入口 |

修复后单测由 48 增至 **49**，Spotless / Checkstyle 零违规。`CHANGELOG.md` 与 v0.2.0 发布说明中的 48 是发布当时的快照，保持历史原样。

## 做得好的地方

越权防护（用户 ID 均来自 JWT 上下文）、角色隔离清晰、无吞异常 / 无 TODO、SQL 注入风险低、文件上传魔数校验、敏感信息未泄露、依赖干净、工程化完备（Flyway / CI / Dependabot / OpenAPI / 文档站）。

## 建议项（择机优化）

源码 SPDX 许可证头、app 容器 healthcheck 改用 `/actuator/health`、后端 Maven 依赖漏洞扫描、评估是否保留 `CLAUDE.md` 兼容别名。JWT / S3 的 dev 默认密钥已有环境变量覆盖机制，真实上线务必替换。
