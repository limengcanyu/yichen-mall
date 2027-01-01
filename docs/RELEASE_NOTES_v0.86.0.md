# v0.86.0 · 管理端操作审计（谁把成本价改了、谁把库存调了）

> 易宸商城 v0.86.0 ｜ 2027-01-01 ｜ M89

## 一句话

管理端「动钱、动物、动权限、动单据状态」的 12 个动作开始统一留痕，**成功也记、失败也记**，一页可查可筛可导出，只本店可见。

## 这个版本解决什么

管理端此前对写操作只有业务日志：Spring 的 `INFO` 打在容器 stdout 里，滚动即失。于是三类问题长期无解：

- **查不到人**——库存少了 5 件、成本价被改成 12.34、一张售后被拒，翻不到「谁在哪天几点做的」。
- **查不到前后值**——`oms_stock_log` 有库存流水，但成本价、优惠券状态、店铺启停这些改动一点痕迹都没有。
- **失败的操作反而更没有痕迹**——调库存因为「库存不足」被拒，业务回滚、日志一行 warn，事后完全看不出有人试过。

本版补的是**证据链**，不是新的业务能力：不改任何业务逻辑、不加新的审批流、不做字段级 diff。

## 一张表 + 注解，摘要由业务自己写

- `V65` 建 `sys_oper_log`：18 列（`module / action / action_name / operator_id / operator_name / role / target_type / target_id / target_no / summary / detail / request_uri / http_method / status / error_msg / cost_ms`），4 个索引全以 `tenant_id` 打头（否则租户插件追加的 `tenant_id = ?` 用不上索引）。
- `@AuditAction(module, action, name, targetType)` 标在 Service 方法上，`OperLogAspect` 的 `@Around` 计时、取请求上下文与操作人。
- **摘要不用 SpEL**：算出来的前后值只有业务知道（「把「SP000141-1023」库存从 600 调成 595（DELTA -5）」），SpEL 只能拼参数。业务在**校验通过之后**写 `AuditContext.summary/target/detail`，切面合并两边再落库。
- **独立事务 `REQUIRES_NEW` + 内部 try/catch 只 warn**：审计写失败绝不让业务回滚；也不用 `@Async`——异步线程拿不到 ThreadLocal 里的租户与登录人。

## 12 个动作（第一批）

| 模块 | 动作码 | 打点位置 |
| --- | --- | --- |
| 商品 | `sku.cost-price` | `SkuCostService.change`（含改前值，「未维护」代替 null） |
| 库存 | `stock.adjust` | `SkuStockService.adjust`（SET/DELTA + 前后库存） |
| 库存 | `stock.import` | `SkuStockImportService.execute`（**循环外层聚合，整批只 1 条**） |
| 库存 | `stocktake.confirm` | `StocktakeService.confirm`（含两个幂等分支） |
| 售后 | `refund.approve` / `refund.reject` / `refund.receive` | `RefundService` 三个方法 |
| 财务 | `cash.transfer` / `account.close` | 转账建单 / 期末结账 |
| 营销 | `coupon.status` | 优惠券上下架 |
| 店铺 | `tenant.status` | 店铺启停 |
| 任务 | `job.run-manual` | 手动执行定时任务 |

## 关键口径

| 项 | 口径 |
| --- | --- |
| 失败也记 | 方法体抛异常时先落 `status=0` + `error_msg`（`异常简名: message`）再把异常原样抛出 |
| 摘要退化 | 异常早于业务写 summary 时用注解上的 `name` 兜底（**已知边界**，e2e 直接断言「摘要 == 调库存」） |
| 快照 | `action_name` / `operator_name` / `role` 都是当时的值，改名不回刷历史 |
| 操作人 | `LoginContext` 用户名 + 角色；无上下文（定时任务）写 `system` / `SYSTEM` |
| 耗时 | `System.nanoTime()` 差值，不受时钟回拨影响 |
| 脱敏 | `detail` 按 `;` 分段，key 命中 `password/pwd/secret/token/passwd/credential` 即换 `key=***` |
| 可见范围 | 只本店可见（租户插件自动追加条件），**不做跨店视图**（守 R1） |
| 聚合抑制 | 批量接口在循环外层 `beginAggregate`，内层单条打点直接跳过，整批只 1 条 |

## 四个端点

- `GET /api/admin/oper-logs`：module / action / operator / targetType / targetNo / keyword / status / days / pageNo / pageSize，排序 `created_at desc, id desc`（列表与导出共用同一 wrapper）。
- `GET /api/admin/oper-logs/summary`：五数（区间 / 条数 / 其中失败 / 操作人数 / 今日新增）+ 模块分布 + 操作人前 5。
- `GET /api/admin/oper-logs/actions`：动作清单，按固定模块序 → 次数降序 → 动作码；**也是前端筛选下拉的数据源**（加打点时页面自动跟上），`days` 默认 30。
- `GET /api/admin/oper-logs/export`：12 列 CSV，UTF-8 + BOM，超 20000 行拒绝。

## 管理端

新页 `#/oper-logs`「操作留痕」：5 数汇总条 + 按模块分布（可点选筛选，失败段红色）+ 操作人排行 + 筛选条（区间 / 模块 / 动作联动 / 结果 / 关键词）+ 8 列表格（摘要列单行省略、失败行红字原因）+ 720px 详情抽屉（请求方法 + URI + 耗时 + 对象三件套 + 明细按 `;` 拆行 + 失败原因）。

## 验证

- 后端全量 `clean verify`：**2210 单测**、9 模块覆盖率门槛全过、spotless / checkstyle 通过。
- 管理端四项：lint 干净、`vue-tsc` 0 错、**930 单测**（61 文件）、build 成功（index 305.81 kB / gzip 108.13 kB）。
- 第 63 套 e2e `scripts/oper_log_e2e.py`：**129/129**，可重复执行（同库连跑两次都 129/129），已并入 `ci-e2e.sh`（六十三套）。
- 真机截图：`docs/screenshots/admin-oper-logs.png`（列表与分布）、`admin-oper-logs-detail.png`（详情抽屉）。

## 升级注意

- 升级会执行 `V65__oper_log.sql` 建表，**不改任何既有表**，回滚只需 `DROP TABLE sys_oper_log`。
- 审计是旁路：写失败只 warn，不影响业务；但反过来**删表也必须先停打点**（`yichen.mall.audit.enabled=false`），否则每次写操作都会打一条 warn。
- 历史操作**不回填**：本版之前的改动没有留痕，也无法补造。
