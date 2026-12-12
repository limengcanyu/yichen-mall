# 常见问题

## 访问 8082 打不开？

1. 确认容器状态：`docker compose ps`，四个服务都应 Up
2. 查看日志：`docker compose logs -f web` / `docker compose logs -f app`
3. 首次构建镜像 + 下载 Maven 依赖约需几分钟，请耐心等待 app 服务 ready
4. 端口被占用时修改 `docker-compose.yml` 中宿主机端口映射

## API 返回 401 未登录？

- 管理后台登录后才可访问业务接口；token 有效期默认 120 分钟，过期后重新登录
- 手动调用接口需在请求头带 `Authorization: Bearer <accessToken>`
- 例外公开接口：`/api/auth/login`、`/api/ping`、`/api/payments/notify/**`

## 登录失败？

初始账号是 `admin / yichen123`，仅用于本地开发。若你已修改密码或数据库是旧卷，
请使用自己的密码；数据库卷可用 `docker compose down -v` 清空重建（数据会丢失）。

## 下单提示「库存不足」？

用管理后台确认 SKU 的可用库存（`stock`），注意还有一部分可能处于 `locked_stock`
（被待支付订单锁定）。超过 30 分钟未支付的订单会被定时任务自动关闭并回补库存，
也可以手动取消订单立即回补。

## 支付渠道怎么接真实微信/支付宝？

当前真实渠道接入**暂缓**（需商户资质与密钥），仅 MOCK 支付闭环可用。若后续具备条件，
`PaymentChannel` 接口定义了 `prepay` 与 `parseNotify` 两个方法。
新建渠道实现类（`@Component`，`getType()` 返回 `wechat`/`alipay`），
在 `prepay` 中调用渠道下单 API 返回唤起支付参数，在 `parseNotify` 中验签并解析回调报文，
支付主流程和其他代码无需改动。

## 8080 端口能用吗？

项目固定使用 **8081**（8080 常被其他本地服务占用）。如需改端口，
修改 `application.yml` 的 `server.port` 及前端 Vite/Nginx 代理目标。

## 为什么不用 Lombok / 微服务？

- **不用 Lombok**：本机 JDK 25 与 Lombok 兼容性有风险，且开源项目依赖越少越好；getter/setter 手写
- **不用微服务**：部署门槛低是开源项目冷启动的关键；模块边界清晰即可支撑后期拆分

## 如何给项目提 Issue / PR？

先读 [CONTRIBUTING.md](https://github.com/limengcanyu/yichen-mall/blob/main/CONTRIBUTING.md)，使用仓库提供的 Issue 模板，
写清复现步骤或场景。PR 请附验证方式并确保构建与回归脚本通过。
