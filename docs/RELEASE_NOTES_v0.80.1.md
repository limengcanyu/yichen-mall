# v0.80.1 · 支付单号同秒撞号修复（收口补丁）

> v0.80.0 收口时 CI 的 E2E 连续两次红，一次是 e2e 脚本的时钟基准，一次是**真缺陷**：支付单号在同一秒内撞号会让下单支付直接 500。本补丁只收敛这两件事，功能面与 v0.80.0 完全一致（schema 仍停在 **V59**，零 DDL）。

## 一、修了什么

1. **支付单号同秒撞号（真缺陷，M2 起就存在）**：`PaymentService.generatePayNo()` 的单号形如 `P + yyyyMMddHHmmss + 4 位随机`，末 4 位取 `Random(10000)`。同一秒内 N 张单的撞号概率约 `1 − e^(−N²/2/10000)`（9 张就有 0.4%），`oms_pay_record.uk_pay_no` 是**跨租户的全局唯一键**，拦下后接口回「系统繁忙，请稍后再试」——第 43 套 e2e 造 9 个会员连续下单时在 CI 撞上（`Duplicate entry 'P202612310827320229' for key 'oms_pay_record.uk_pay_no'`）。现改为**秒内自增序号**（单实例必不撞），并保留**只对 `uk_pay_no` 的 `DuplicateKeyException` 重新取号**的兜底（上限 5 次，多实例/重启后同秒可能撞；其他唯一键冲突照常抛出，不吞错）。
2. **第 48 套 e2e 的时钟基准（假红）**：`payable_account_e2e.py` 的 `stamp()` / `today` 原取 runner 本机时钟，CI runner 是 UTC、容器 `TZ=Asia/Shanghai`，在北京时间 08:00~08:30 这段跨日窗口里 `stamp(30)` 落到容器里的「昨天」，`流水区间只看昨天 0 行` 查到 2 笔付款。改为 `select date_format(now() - interval N minute, …)` 与 `select curdate()` 取 DB 时钟。
3. **同类时钟隐患一次收口（17 套）**：同一个「脚本取本机时钟、容器取 +08」的假红模式还潜伏在 16 套里，只在 UTC 16:00 之后（北京次日 00:00~08:00）推送才触发，属于「半夜提交才会炸」的坑，本轮一并改掉 —— 涉及「接口回显日期做等值断言」与「拼单号日期段」两类：`dashboard_e2e`（`range.endDate`/趋势末日）、`cash_journal_e2e`（费用单号 `FX+日期`）、`cash_transfer_e2e`/`account_close_e2e`/`bank_statement_e2e`（`today()` 函数体）、`recon_e2e`（对账默认日）、`gr_ir_trace_e2e`/`purchase_invoice_e2e`/`purchase_invoice_red_e2e`/`pay_requires_invoice_e2e`（`invoiceDate` 默认值）、`purchase_amount_e2e`/`supplier_reconcile_e2e`/`supplier_quality_e2e`/`supplier_eval_e2e`（账期与统计窗口）、`replenish_e2e`/`replenish_receipt_e2e`（`RP`/`RR` 单号日期）、`payable_e2e` 与 `pay_requires_invoice_e2e` 的 `stamp()`。统一走 `server_today()`（`select curdate()`，DB 不可用时回退本机）与 `date_format(now() - interval N minute, …)`；`flash_sale`/`promotion`/`coupon`/`point_exchange` 用相对窗口造活动时间、`sign_in_e2e` 取接口返回的 `today` 优先，本来就与 runner 时区无关，不改。

## 二、验收证据

- **`mvn clean verify` 全过**：后端 **2065** 单测（`PaymentFlowTest` 8 → **12** 例：同秒 300 单无重复 / 撞号换号成功 / 达上限抛出 / 非 `uk_pay_no` 不重试）、JaCoCo 行 **86.9%** / 分支 **74.8%**、checkstyle + spotless 通过。
- **第 48 套反证**：`TZ=UTC` 复跑 **101/101**；把旧代码 `git stash` 回去同刻跑 **100/101**（同一条断言红），证明 UTC 时区就是 CI 的触发条件。
- **17 套时钟收口反证**：把本机时区设成 `TZ=Etc/GMT+12`（本机日期比容器早一天，等价跨日窗口），17 套定向回归全绿（`cash_journal` 113/113、`cash_transfer` 127/127、`account_close` 159/159、`bank_statement` 90/90、`pay_requires_invoice` 80/80、`purchase_invoice` 89/89、`purchase_invoice_red` 64/64、`gr_ir_trace` 77/77、`dashboard` 103/103，其余各套 `exit=0`）；把脚本改动 `git stash` 回去同 TZ 下 `dashboard_e2e` 红 **4** 条、`cash_journal_e2e` 红 **5** 条。
- **本地全量 58 套 e2e**：`EXIT=0`、`[e2e] 全部回归通过 ✅`（第 58 套 GR/IR **77/77**，会员分群 62/62）。
- **CI run 52872623605 全绿**：`build` ✅ / `E2E regression` ✅ / 三个 `Frontend` ✅。

## 三、口径与不做

- 单号格式、长度（19 位）与 `P` 前缀**不变**，对账（M54）与既有数据无需迁移。
- 「秒内自增」是进程内序号；跨实例仍可能撞，靠 DB 唯一键 + 重取号兜底，不引入 Redis 序列或独立发号表（单店单实例足够）。
- 不做：`pay_no` 全局序列化改造、历史单号重排、按秒分片。
