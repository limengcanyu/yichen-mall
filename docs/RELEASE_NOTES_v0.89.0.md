# v0.89.0 · 数据一致性巡检（15 项跨表不变量的只读体检）

> 易宸商城 v0.89.0 · 2027-01-02

## 一句话

交易链路有一批**跨表不变量**——售后额度、库存锁定、积分余额与流水、券发放计数、到货三数、预付冲抵、包裹件数——它们平时全靠业务代码「顺手维护」，可一旦某个分支漏了半边（少写一条流水、少做一次条件更新），数据就会**静默失效**：接口照常返回 200，页面看不出任何异常，几周后对账才发现。本版把 15 项不变量写成 15 条只读 SQL，一页跑完，每项给出**违规条数、前 5 条样本、出了事该去哪页修**。

## 为什么做

- M88 的任务台账回答了「任务跑没跑、影响几单」，但它回答不了**「业务数据本身还对不对」**——任务成功地跑完，也可能是在维护一份已经错了的数据。
- 已经踩过的坑都是同一类：M58 的 `arrived_qty = received_qty + rejected_qty`（拆三次写会留「到了没入库」的坏数据）、M68 的 `SUM(...)` 空集返 `NULL` 让整页 500、M20 的包裹超发、M32 的积分冻结没释放。每一处都有单测和条件 UPDATE 守着，但**没有一处能被「事后巡检」发现**。
- 巡检不写代码就能扩展：新增一项 = 在 `ConsistencyChecks` 里 `add(new Check(...))` 两个 SELECT，页面与定时任务自动带上。

## 怎么用

1. **管理端**「一致性巡检」页（菜单在「系统」组，权限点 `system:view`）：页头「立即巡检」跑一次，六格统计条给执行项数 / 通过 / 发现异常 / 没跑成功 / 耗时 / 上次巡检。
2. **结果按域分组**（订单与售后 / 库存 / 积分与券 / 营销 / 采购 / 财务 / 系统），每张卡带级别 tag（高 / 中 / 低）、结果 tag、编码、口径说明、处理指引；违规卡自动排到域内首位并展开**样本表**（最多 5 条，超出显示「共 N 条，这里只列前 5 条」）。
3. **接口**：`GET /api/admin/consistency/items`（15 项清单，先渲染骨架）、`POST /api/admin/consistency/run`（body 可省；`{"codes":[...]}` 只跑指定项，未知编码整单拒绝 `未知检查项：X`）。只读，不落库。
4. **定时任务**：`CONSISTENCY_CHECK`（中文名「一致性巡检」）默认**每 6 小时**逐启用店铺跑一遍，结果进 M88 的任务台账（「定时任务」页第五张卡）；影响数 = 发现异常的项目数，摘要写「发现 N 项异常（明细见「一致性巡检」页）」，全通则「15 项全部通过」。

## 15 项检查

| 编码 | 域 | 级别 | 判据（一句话） |
| --- | --- | --- | --- |
| `ORDER_REFUND_OVER` | 订单与售后 | 高 | 已退金额 ≤ 实付 − 运费（运费不退） |
| `REFUND_AMOUNT_MISMATCH` | 订单与售后 | 高 | `oms_order.refunded_amount` = 计入状态售后单金额之和 |
| `REFUND_IN_PROGRESS_DUP` | 订单与售后 | 中 | 同一订单同时只允许 1 张进行中售后单（0/4/5/6/8） |
| `STOCK_NEGATIVE` | 库存 | 高 | `stock` 与 `locked_stock` 都不为负 |
| `STOCK_LOCK_OVER` | 库存 | 高 | `locked_stock ≤ stock` |
| `STOCKTAKE_DIFF_NO_LOG` | 库存 | 中 | 盘点确认（status=3）有差异的 SKU 必须有 `change_type=9` 流水 |
| `POINT_BALANCE_MISMATCH` | 积分与券 | 高 | 积分余额 = 该会员流水合计（流水带符号） |
| `POINT_LOCKED_MISMATCH` | 积分与券 | 中 | 冻结积分 = 待支付订单 `points_used` 之和 |
| `COUPON_ISSUED_MISMATCH` | 营销 | 中 | 券模板 `issued_count` = 实际领取行数 |
| `ORDER_SHIP_NO_TIME` | 订单与售后 | 中 | 已发货 / 已完成订单必须有 `ship_time` |
| `ORDER_TIMEOUT_LEAK` | 订单与售后 | 中 | 待支付不得超过「关单阈值 × 倍数」（默认 30×2=60 分钟） |
| `PACKAGE_OVER_SHIP` | 订单与售后 | 高 | 包裹累计件数 ≤ 明细件数 |
| `REPLENISH_QTY_MISMATCH` | 采购 | 中 | `arrived_qty = received_qty + rejected_qty` |
| `PREPAY_OVER_USED` | 财务 | 高 | 冲抵 + 退回 ≤ 预付金额 |
| `IDEMPOTENCY_STUCK` | 系统 | 低 | 幂等占位（status=0）不得超过 60 分钟 |

两条与配置相关的判据（`ORDER_TIMEOUT_LEAK` / `IDEMPOTENCY_STUCK`）把**当前判定线**拼进描述尾巴，页面不用自己解释「多久算超时」。

## 实现

- **零迁移**：不建表、不加列、不改任何业务表（schema 仍到 `V67`），15 条 SQL 全是 `SELECT`，不写 `tenant_id`（走租户插件），显式 `deleted = 0`，`count` 无 `LIMIT`、`sample` 带 `LIMIT 5`。
- `ConsistencyChecks`（record `Check` + 15 项常量）是**唯一来源**：页面、定时任务、端点、文档同序；`ConsistencyMapper` + `ConsistencySqlProvider` 按编码取常量（放在 `consistency/mapper` 包以命中 `@MapperScan("com.yichen.mall.**.mapper")`）。
- `ConsistencyService`：**逐项 try/catch**（某项 SQL 抛错只把该项标 `error`、`count` 留空，其余 14 项照常出结果）、未知编码整单拒绝、阈值随配置注入。
- 定时任务 `ConsistencyCheckTask implements JobDefinition`（`scope = TENANT`）：手动只跑当前店铺、定时逐启用店铺；影响数是**违规项数**而不是违规行数。
- 权限：`PermissionRules.MODULES` 增 `consistency → system`（GET 走 `system:view`、POST 走 `system:manage`），未新增权限点。
- 配置 `yichen.mall.consistency.*`：`enabled`（默认 `true`，关掉后定时任务空跑、端点仍可手动跑）、`interval-ms`（默认 6 小时）、`timeout-factor`（默认 2）、`stuck-minutes`（默认 60）。

## 验收

- 后端单测 **2327**（M92 新增 25 例：`ConsistencyChecksTest` 9 / `ConsistencyServiceTest` 10 / `ConsistencyCheckTaskTest` 6），`mvn -o clean verify` 全绿，覆盖率行 **86.95%**（19738/22700）、分支 **74.79%**（7397/9891），门槛通过。
- 管理端 63 文件 **952 例**（新增 `utils/consistency.spec.ts` 11 例）+ lint + `vue-tsc --noEmit` + `build` 四项全过；H5 26 文件 314 例三项全过；docs-site build 3.31s。
- **第 66 套 e2e `scripts/consistency_e2e.py` 91 项**：鉴权三态、清单 15 项固定序与七域级别、两条阈值项文案、单码/多码（大小写与去重、结果仍按清单序）/空数组/未知编码，**一次造齐 13 类违规让 15 项全部命中**（逐项与基线做差断言 +1，证明每条 SQL 判定方向正确、不是恒 0 也不是全表命中）；样本 ≤5 条且带 `overflow`/`over_locked` 派生列、按 id 倒序；手动执行写台账（`affectedCount` = 违规项数、概览第五张卡）；清场后 15 项回基线、摘要「15 项全部通过」。全量回归 `ci-e2e.sh` 共 **66 套**。
- 真机验收截图（`docs/screenshots/`，1280×960）：`admin-consistency.png`（全通过 15/15/0/0）、`admin-consistency-violated.png`（造 2 类违规后红色告警条 + 13 通过 / 2 异常）、`admin-consistency-samples.png`（`STOCK_LOCK_OVER` 卡内样本表）。

## 不做（记在案）

自动修复（巡检**只读**，发现问题必须由人按 hint 去对应页面处理）、不落巡检结果表（历史看任务台账）、不做趋势图 / 按项定时策略、不做跨店汇总（子店各跑各的）、不新增权限点、检查项不做运行时开关（要关就关整个任务）。

## 升级注意

- **零迁移、零数据改写**：本版不动任何表结构，升级只需替换应用包。
- **定时任务默认开**：`CONSISTENCY_CHECK` 每 6 小时跑一轮，首轮在启动后即进入调度。数据量大的库若担心扫表开销，先设 `CONSISTENCY_ENABLED=false` 关掉定时、用页面手动跑；`ORDER_TIMEOUT_LEAK` 扫描 `status=0` 走既有索引。
- 「发现异常」不等于「服务不可用」：巡检结果只描述数据现状，不阻断任何交易链路；判据阈值（60 分钟 / 6 小时）都可用环境变量改。
