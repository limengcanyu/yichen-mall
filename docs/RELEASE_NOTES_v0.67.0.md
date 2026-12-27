# 易宸商城 YiChen Mall v0.67.0 · 供应商质量分级（合格 / 让步 / 拒收三分 + A/B/C）

> **纯读 · 零 DDL**（schema 停在 V47）。M69 回答了「谁按时、谁拖、拖多久」，本版回答
> 它的另一半：**这批货到底有多少是合格的、多少是将就收下的、多少被退回，这家供应商该不该继续压量。**
> 3 个只读端点 + 管理端「质量分级」页；不做权重打分、不做准入审批、不做导出。

## 一、做了什么

- **`GET /api/admin/supplier-quality/summary?days=`** —— 按供应商汇总：到货 / 合格 / 让步 / 拒收 / 入库 / 已退 / 待退件数，合格率 / 让步率 / 拒收率 / 入库率 / 退货率 / 待退率，入库金额与缺价行数，A/B/C 评级、上期对照、拒收率趋势、评级变化、关注标记；含全店合计行（比率按合计重算）。
- **`GET /api/admin/supplier-quality/detail?supplierId=&days=`** —— 单供应商：同一套指标 + 分月序列（`yyyy-MM` 升序，含该月三分件数与两率 + 已退件数）+ 到货明细行（拒收件倒序，最多 100 条，超出给 `rowsTruncated`）。
- **`GET /api/admin/supplier-quality/worst?days=&limit=`** —— 质量最差的到货行（跨供应商），按拒收件数倒序、到货时间升序、补货单号兜底；`limit` 默认 10、只认 1~20。
- **管理端「质量分级」页**（`views/SupplierQuality.vue`，`#/supplier-quality`，菜单挂在「采购」下）：30 / 90 / 180 三档 + 4 张 KPI（合格率 / 让步率 / 拒收率 / 待整改家数）+ 三分构成条 + 11 列供应商排行 + 质量最差行 5/10/20 三档 + 页尾五段口径；点行开 **1200px** 明细抽屉（三分构成条 + 12 项指标 + 分月双柱 + 到货行清单，拒收行淡红、让步行淡黄）；`utils/supplierQuality.ts` 约 30 个纯函数 + 22 例。

## 二、口径（这一版全部争议都在这里）

- **统计主体是「到货明细行」**：`arrivedQty = qualifiedQty + concededQty + rejectedQty` 只在行上成立（M58 硬不变量），供应商级是行的累加，不是按单数；窗口锚点仍是**到货时间** `pms_replenish_receipt.created_at`，与 M60 / M69 同一时间锚。
- **让步率单列**，这是与 M69 的唯一口径差异：M69 的 `receiveRate = (合格 + 让步) / 到货`，本版把让步拆出来单给 `concedeRate`，同时保留 `receiveRate` 便于两页对照；`qualifiedRate + concedeRate + rejectRate = 100.00`，分母为 0 时三率同为 `null`。
- **评级写死常量，不做配置**：样本（到货件数）`< 100` 一律 `grade = null`（「不知道」必须与「A 稳定」区分开）→ 拒收率 `≥ 5.00%` 或退货率 `> 50%` 判 **C** → 拒收率 `≤ 2.00%` 且退货率 `≤ 20%` 判 **A** → 其余 **B**；判定顺序 **C → A → B**（先判最坏的，避免「拒收 6% 但退货 0%」被 A 档的前半句骗过）。
- **趋势带宽 0.50 个百分点**：`|本期拒收率 − 上期拒收率| ≤ 0.50` 记 `0` 持平，变小记 `1` 改善、变大记 `2` 恶化；上期无数据为 `null`。
- **环比用「紧邻等长窗口」**：同一个 mapper 方法调两次（本期 `[from, to]`、上期 `[from − days, from − 1]`），不写第二条 SQL 口径。
- **退货率 = 已退 / 拒收**、**待退率 = 待退 / 拒收**，无拒收时为 `null`（不是 0）；「已退」含**已建单未确认**的额度占用，所以 `已退 + 待退 = 拒收` 恒成立（M59 口径）。
- **金额是 M61 口径**：只累加有成本价的入库行，缺价行只计 `missingCostRows`；全缺价时 `receivedAmount = null`，不写 0。
- **排序**：未指定供应商恒最后 → C → B → A → 拒收率 desc → 到货件 desc → id asc；`supplierId = 0` = 未指定供应商组。
- **与 M69 的对账不变量**：同窗口下两页的 `arrivedQty / receivedQty / rejectedQty / returnedQty / pendingReturnQty / receivedAmount / missingCostRows` 七项必须相等（第 46 套 e2e 逐项断言）。
- **不做**：加权总分与权重可配置、缺陷项 / 不良分类 / AQL 抽样、准入淘汰审批流、整改单 / 8D、账期付款表现、价格竞争力、导出 CSV、跨租户、落表快照、阈值告警、按 SKU 维度质量、读缓存。

## 三、顺手修掉的既有问题

- **`days` / `limit` 传字符串返回 500**：`GET /api/admin/supplier-quality/summary?days=abc` 原来会因 `Integer` 绑定失败兜底成 **HTTP 200 + `code 500`「系统繁忙」**。现在两个 Controller 都收 `String`、由 `parseDays` / `parseLimit` 归一：`days` 空或非数字回落 90，`limit` 非数字与超范围统一报「条数只能是 1~20 条」。
- **M69 三个端点同病一并修**：`/api/admin/supplier-eval/{summary,detail,late}` 同样改成 `String` 收参（`SupplierEvalService.parseDays/parseLimit`），行为由 500 变为回落 / 业务错误。

## 四、测试与验收

- 后端 1621 → **1655** 单测（`SupplierQualityServiceTest` 32 例、`SupplierEvalServiceTest` 补 2 例到 27 例），九个模块 JaCoCo 门槛与 `checkstyle` / `spotless` 全过。
- 管理端 vitest 593 → **615** 例（46 文件全绿）、`vue-tsc --noEmit` 无错、eslint 干净、生产构建通过。
- e2e **第 46 套 `scripts/supplier_quality_e2e.py` 82 项**并入 `scripts/ci-e2e.sh`（累计 **46 套 · 3096 项**）：A 档 `100 = 95 + 4 + 1`、C 档上期拒收 8 / 本期 6 且退 2 件（`trend = 1`、`returnRate 33.33%`）、B 档上期全合格 / 本期拒收 3（`trend = 2`、`gradeChange = 2`）、样本不足 50 件 `grade = null`、未指定组按基线做差；顺带守三端点纯读（库存与 `pms_stock_log` 全库条数不变）。连跑两次 82/82，反向验证恰红 1 条。
- 管理端页面实拍：`docs/screenshots/admin-supplier-quality.png`、`docs/screenshots/admin-supplier-quality-detail.png`。
