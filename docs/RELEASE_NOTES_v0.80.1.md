# v0.80.1 · 支付单号同秒撞号修复（收口补丁）

> v0.80.0 收口时 CI 的 E2E 连续两次红，一次是 e2e 脚本的时钟基准，一次是**真缺陷**：支付单号在同一秒内撞号会让下单支付直接 500。本补丁只收敛这两件事，功能面与 v0.80.0 完全一致（schema 仍停在 **V59**，零 DDL）。

## 一、修了什么

1. **支付单号同秒撞号（真缺陷，M2 起就存在）**：`PaymentService.generatePayNo()` 的单号形如 `P + yyyyMMddHHmmss + 4 位随机`，末 4 位取 `Random(10000)`。同一秒内 N 张单的撞号概率约 `1 − e^(−N²/2/10000)`（9 张就有 0.4%），`oms_pay_record.uk_pay_no` 是**跨租户的全局唯一键**，拦下后接口回「系统繁忙，请稍后再试」——第 43 套 e2e 造 9 个会员连续下单时在 CI 撞上（`Duplicate entry 'P202612310827320229' for key 'oms_pay_record.uk_pay_no'`）。现改为**秒内自增序号**（单实例必不撞），并保留**只对 `uk_pay_no` 的 `DuplicateKeyException` 重新取号**的兜底（上限 5 次，多实例/重启后同秒可能撞；其他唯一键冲突照常抛出，不吞错）。
2. **第 48 套 e2e 的时钟基准（假红）**：`payable_account_e2e.py` 的 `stamp()` / `today` 原取 runner 本机时钟，CI runner 是 UTC、容器 `TZ=Asia/Shanghai`，在北京时间 08:00~08:30 这段跨日窗口里 `stamp(30)` 落到容器里的「昨天」，`流水区间只看昨天 0 行` 查到 2 笔付款。改为 `select date_format(now() - interval N minute, …)` 与 `select curdate()` 取 DB 时钟。

## 二、验收证据

- **`mvn clean verify` 全过**：后端 **2065** 单测（`PaymentFlowTest` 8 → **12** 例：同秒 300 单无重复 / 撞号换号成功 / 达上限抛出 / 非 `uk_pay_no` 不重试）、JaCoCo 行 **86.9%** / 分支 **74.8%**、checkstyle + spotless 通过。
- **第 48 套反证**：`TZ=UTC` 复跑 **101/101**；把旧代码 `git stash` 回去同刻跑 **100/101**（同一条断言红），证明 UTC 时区就是 CI 的触发条件。
- **本地全量 58 套 e2e**：`EXIT=0`、`[e2e] 全部回归通过 ✅`（第 58 套 GR/IR **77/77**，会员分群 62/62）。
- **CI run 52872623605 全绿**：`build` ✅ / `E2E regression` ✅ / 三个 `Frontend` ✅。

## 三、口径与不做

- 单号格式、长度（19 位）与 `P` 前缀**不变**，对账（M54）与既有数据无需迁移。
- 「秒内自增」是进程内序号；跨实例仍可能撞，靠 DB 唯一键 + 重取号兜底，不引入 Redis 序列或独立发号表（单店单实例足够）。
- 不做：`pay_no` 全局序列化改造、历史单号重排、按秒分片。
