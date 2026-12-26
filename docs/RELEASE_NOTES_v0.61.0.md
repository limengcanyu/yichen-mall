# 易宸商城 YiChen Mall v0.61.0 · 盘点差异归因（原因字典 · 逐行归类 · 归因汇总）

> M63 能看出「谁总在少」，但答不出「为什么少」：趋势上是这个 SKU 月月盘亏 5 件，
> 究竟是拣货错发、货位串了、还是入库漏记——只能靠盘点人微信里问一圈。
> 本版给每条差异行补一个**归因**：建一份原因字典（盘盈/盘亏/通用分方向），
> 逐行选一个原因，再按区间统计「哪种原因吃掉了多少件」。

## 新增

- **`V45__stocktake_reason.sql`** —— 建 `pms_stocktake_reason`（`code` / `name` /
  `direction` 1 盘盈 · 2 盘亏 · 3 通用 / `sort_no` / `enabled` / `tenant_id` / `deleted`），
  给 `pms_stocktake_item` 加可空 `reason_code`，加 `idx_stocktake_reason_status` 与
  `idx_stocktake_item_reason` 两条索引，并**幂等种子 8 条**：拣货错发、丢失/短少、破损报废、
  入库漏记、退货未入账、货位串货、盘错更正、其他。
- **原因字典 4 个管理端端点** —— `GET /api/admin/stocktake-reasons`（含停用项，可按方向过滤）/
  `POST`（新建）/ `PUT /{id}`（编辑，**编码不可改**）/ `PUT /{id}/status`（只启停，**不提供删除**）。
  编码 `^[A-Z][A-Z0-9_]{1,31}$`、名称 2~16 字、`sortNo` 0~9999，编码与名称同店唯一。
- **`PUT /api/admin/stocktakes/{id}/reasons`** —— 批量归因：body 是
  `items[{itemId, reasonCode}]`，1~500 行、同一明细不许出现两次、整批一个事务。
  `reasonCode` 传空串**表示清空该项归因**（不做字典校验）。
- **`GET /api/admin/stocktakes/reasons?months=&direction=loss|gain`** —— 归因汇总：返回
  `buckets[{reasonCode, name, lines, qty}]` 与 `unclassified{lines, qty}`，按件数降序、
  **未归因恒定排最后**；`months` 非法回落 6、`direction` 非法回落 `loss`。
- **管理端原因字典抽屉**（`Stocktakes.vue` 页头「原因字典」入口，560px）：启用/停用计数图例 +
  6 列表格 + 行内启停二次确认 + 底部内联新增表单；`utils/stocktakeReason.ts` 15 个纯函数 + 15 例单测。
- **管理端盘点单详情「归因」列**（抽屉 1200 → 1320px）：按行方向过滤后的下拉（盘亏行只出
  盘亏 + 通用项，盘盈行只出盘盈 + 通用项），原「差异原因」列改名「差异原因（备注）」，
  footer 加「保存归因（N 行）」——**归因单独保存**，与实盘数量解耦。
- **差异分析抽屉「原因分布」块**：盘亏/盘盈局部切换、未归因灰色恒末位、盘盈条走绿色渐变，
  条宽收到 `minmax(0, 420px)` 不再撑爆抽屉。

## 变更

- **归因只写一列**：不碰 `book_qty` / `counted_qty`、不动 `pms_sku.stock`、不写 `pms_stock_log`、
  不改单据状态。**没有状态机**——归因 ≠ 流程，不加指派 / 复核 / 审批。
- **已完成单允许后补**（归因常在入账一周后才查清），`4 已取消` 一律拒绝；只有「已盘且有差异」
  的行可归因，零差异行与未盘行拒绝并带上 SKU 编码，整批任一行不合法即回滚。
- **字典校验三道顺序不可换**：存在 → 启用 → 方向匹配（先报不存在再报停用，否则刚停用的项
  会被误报成「不存在」）。
- **明细只存 code、不落名称快照**（与 M28 售后原因相反）：归因是统计口径，字典改名要立刻反映
  到历史统计；靠「禁止删除 + 停用项仍返回 name」防悬空。
- **汇总与 M63 `trend` 完全同口径**：`status=3` + `counted_qty IS NOT NULL` + 差异现算 +
  `finished_at` 区间——e2e 用「同区间 loss 合计 ≡ trend 逐月 lossQty 之和」交叉硬断言。
- **踩坑（写进 `StocktakeItemMapper` 与设计 7.5）**：`COUNT(*) AS lines` 在真机直接 1064 ——
  `LINES` 是 MySQL 关键字，SQL 别名与 record 字段都必须是 `lineCount`（JSON 侧仍出 `lines`）。
  编译期与单测都发现不了，只有真机会报 1064。
- **不做**：归因处置状态 / 指派 / 复核 / 归因变更审计、原因 × SKU 交叉表、归因导出、
  归因金额、归因缓存。

## 测试

- 后端 1473 → **1511** 单测，行覆盖 **85.79%** / 分支 **73.21%**，九个模块门槛与
  `spotless:check` 全过。
- 管理端 508 → **523** 例 / **40** 个文件（`stocktakeReason.spec.ts` 15 例）；
  lint / `vue-tsc --noEmit` / build 全绿。H5 291 不变（买家侧不涉及盘点）。
- 新增第 40 套 `scripts/stocktake_reason_e2e.py` **66 项**：字典 CRUD 与四类校验、方向过滤、
  逐行归因（含清空与整批回滚）、汇总与 trend 交叉、权限、清场；
  反向验证：把「loss 增量 2 行 5 件」改成错值 → 退出码 1、只红那一条。
  e2e 合计 39 套 2619 项 → **40 套 2685 项**。
- schema 到 **V45**。
