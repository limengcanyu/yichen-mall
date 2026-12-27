# 易宸商城 YiChen Mall v0.66.0 · 供应商交付绩效（OTIF：谁按时、谁拖、拖多久）

> 一列 DDL（`pms_replenish_order.expected_date`，schema 到 V47）。回答采购最关心、
> 但此前没有任何页面回答的问题：**这家供应商到底有没有按说好的日子到货、拖了几天、到货质量如何。**
> 3 个只读端点 + 管理端「交付绩效」页；不做评分模型与权重配置、不做分级准入、不做导出。

## 一、做了什么

- **`GET /api/admin/supplier-eval/summary?days=&supplierId=`** —— 按供应商汇总：到货单数、在途单数、约定交期单数、准时 / 超期单数、准时率、交期覆盖率、平均与最长超期天数、交付周期 P50/P90、到货 / 入库 / 拒收 / 已退 / 待退件数、拒收率、入库率、退货率、入库金额、缺价行数、关注标记；含全店合计行。
- **`GET /api/admin/supplier-eval/detail?supplierId=&days=`** —— 单供应商：同一套指标 + 分月序列（`yyyy-MM` 升序）+ 单据清单（最多 50 条，超出给 `ordersTruncated`）。
- **`GET /api/admin/supplier-eval/late?days=&limit=`** —— 超期最严重的单（跨供应商），按 `lateDays desc → replenishNo asc`，`limit` 默认 10、只认 1~20。
- **交期录入（唯一一列 DDL）**：`POST /api/admin/replenish/orders` 与 `PUT /{id}/markOrdered` 收可选 `expectedDate`；**创建后不可改**（已有交期再传不同值报「承诺到货日创建后不可改（当前：…）」）。
- **管理端「交付绩效」页**（`#/supplier-eval`，菜单挂在「采购」下）：30 / 90 / 180 三档 + 6 张 KPI + 全店合计条 + 供应商准时率表 10 列 + 超期排行 5/10/20 + 页尾四行口径；点行开 **1120px** 明细抽屉（四列指标 + 分月柱 + 单据 8 列）；「补货单」页的「标记已下单」由 `askRemark` 改成弹层（备注 + 承诺到货日，已有交期时置灰）；`utils/supplierEval.ts` 20 纯函数 20 例。

## 二、口径（这一版全部争议都在这里）

- **窗口**：`days` 只认 30 / 90 / 180，其它值（含 `abc`）回落 90；`to = 今天`、`from = to − (days−1)`，查询区间 `[from 00:00, to+1 00:00)`（`end` 下发 `to`，闭区间最后一天，避开 M68 的分钟截断坑）。
- **参与条件的单**：`deleted = 0 AND status IN (1,3,4) AND ordered_at IS NOT NULL`，且**首到货时间落在窗口内**。首到货 = 该单**全量**到货记录里 `MIN(created_at)`（不受窗口截断：分两次到货、首批在窗口外也算）。
- **准时** = 首到货日期 `<= expected_date`，**当天到货算准时**；`withDueOrders`（约定了交期的单）是准时率分母，`coverRate = withDueOrders / deliveredOrders` 显式暴露「只有 N/M 单有交期」。
- **超期天数** `DATEDIFF(首到货, expected_date)`，只统计超期单；`lateOrders = 0` 时 `avgLateDays` / `maxLateDays` 为 `null`（不是 0）。
- **交付周期** `DATEDIFF(首到货, ordered_at)` 的 P50 / P90，Java 端 nearest-rank 现算（`rank = ceil(p/100 × n)`，空集 `null`），不引窗口函数。
- **件数与金额全部复用 M60 / M61**：`reconcileMapper.summarize` 给到货 / 入库 / 拒收 / 已退 / 待退与入库金额，`rejectRate = 拒收 / 到货`、`receiveRate = 入库 / 到货`（二者之和恒 100），`returnRate = 已退 / 拒收`（无拒收为 `null` —— 写 0 会被读成「拒收全都退了」）。
- **在途单** `pendingOrders`：`status IN (1,3)` 且**无任何到货记录**，不受区间限制（回答「现在压着多少单没到」），不进准时率分母。
- **关注标记**：`watch = lateOrders > 0 || (rejectRate > 5.00 && arrivedQty >= 100)`，阈值写死在 `SupplierEvalService`，**不做配置项**（配置化会滑向评分模型）。
- **排序**：未指定供应商恒最后 → 超期单数 desc → 拒收率 desc（null 最后）→ 入库金额 desc（null 最后）→ id asc。合计行由各行 Java 累加，比率按合计值重算（禁止对行比率求平均）。
- **`supplierId = 0` 是「未指定供应商」的过滤值**（0 非合法 id，同 M60），summary / detail / late 都支持；该组单独成行、`code` 留空、`name` 为「未指定供应商」。
- **空 ≠ 0**：分母为 0 的比率一律 `null`；缺价行不让整行金额变 `NULL`（与 M61 单头不同），但给 `missingCostRows` 计数。

## 三、为什么这么设计

- **只加一列，其余全复用**：M57 的供应商、M58 的到货质检（`arrived = received + rejected`）、M59 的退货额度、M60 的件数聚合、M61 的入库金额 —— 绩效只是换了个「按单 + 按交期」的视角重排这些既有列，所以不建新表、不落快照。
- **交期锁定在「创建后不可改」**：改交期会让历史准时率变化。代价是填错只能新建单，比「历史绩效被追溯改写」更可接受。
- **准时率必须与覆盖率并排**：只有 2/3 单填了交期时，「准时率 50%」是两张单的结论。所以 `coverRate` 与 KPI 卡小字一起下发，页面提示条也写清样本数。
- **不做评分模型 / 分级淘汰 / 质量 AQL**：一旦引入权重就要配置、版本化、回溯与解释，属另一个量级；本版只给原始指标 + 一个写死口径的关注标记。

## 四、测试

- 后端 1596 → **1621** 单测（`SupplierEvalServiceTest` 25 例 + `ReplenishServiceTest` 51 例补新参数），九个模块 JaCoCo 门槛与 `spotless:check`（含 checkstyle）全过。
- 管理端 **593** 例 / 45 文件（含 `supplierEval.spec.ts` 20 例）+ `lint` + `vue-tsc --noEmit` + `build` 四项全绿；H5 **291** 例（本版不碰 H5）。
- **第 45 套 e2e `scripts/supplier_eval_e2e.py` 75 项**：自建供应商 + 把演示 SKU 临时挂过去（绩效行本套独享）→ 4 张单覆盖「准时 / 超期 2 天 / 未约定交期 / 未指定供应商」→ 在途单与「交期创建后不可改」→ 逐项断言准时率 50.00、覆盖率 66.67、平均超期 2.00、P50 6 / P90 20、到货 24 / 入库 22 / 拒收 2、入库金额 275.00、未指定组按差量、超期排行顺序与 `limit` 边界、`detail` 首到货取全量 MIN 与分月合单数、`detail(0)` 是未指定组、参数回落与中文报错、匿名 401 / 会员 403、三端点纯读（库存与流水条数不变）；清场按本套单号精确删除并断言 summary 与基线深度相等。**连跑两次仍 75/75、无残留**；把期望值改成 51.00 的反向验证恰好 1 条红（74/75、退出码 1）。
- 全量回归 **45 套 3014 项**；CI 三 job（build / E2E regression / frontend）并行。

e2e 实测（自建供应商行，90 天窗口）：到货单 3、约定交期 2、准时 1 / 超期 1、准时率 50.00%、覆盖率 66.67%、平均超期 2.00 天、P50 6 天 / P90 20 天、到货 24 / 入库 22 / 拒收 2、拒收率 8.33%、待退 2 件、退货率 0.00%、入库金额 ¥275.00（22 × 12.50）、`watch = true`；「与对账同源」用「昨天 + 今天两窗合计 = 绩效全量件数」验证。

## 五、踩坑

- **`detail` 的 `supplierId = 0` 没归一**：summary 在聚合 key 上判空，detail 却把入参直接拿去查 `id = 0`，于是「未指定供应商」组查出来是空组、名字还是兜底的「供应商 0」。第 45 套 e2e 第一次跑就抓到（`supplierId=0 的明细是未指定供应商组` 红），修法是 `detail` 先把 `0` 归一成 `null` 再查，并补单测 `detailTreatsZeroAsUnspecifiedSupplier`。
- **免检规则的到货不能传三数**：M58 的口径是「免检只传实到件数」，脚本第一版对免检 SKU 也传 `qualifiedQty / rejectedQty`，被后端拒（「未开启到货质检，请勿填写合格 / 让步 / 拒收件数」），连带四张单的到货全部没落库、5 条断言连锁红。
- **对账与绩效不是同一口径**：对账按**到货时间**归集件数，绩效按**单**给全量件数（首批在窗口外也算）。第一版脚本直接拿「今天的对账行」比绩效全量，必然不等；改成「昨天 + 今天两窗合计 = 绩效全量」才是真同源断言。
