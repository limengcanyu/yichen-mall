-- M65：盘点点差解释的读路径索引（纯读，零建表、零加列）
--
-- 「点差解释」= 把一张盘点单从生成快照（pms_stocktake_item.book_qty）到此刻之间
-- 该 SKU 的库存流水按 change_type 汇总，摊开恒等式 current = book + Σchange + 差额。
--
-- 数据全在 pms_stock_log（change_type / change_qty / locked_qty / created_at），
-- 但查询的驱动条件是
--   WHERE tenant_id = ? AND sku_id IN (...) AND created_at >= ? AND created_at < ?
-- 现有 idx_stock_log_sku(sku_id, id) 只能定位到 SKU，还要扫该 SKU 的全部历史流水
-- （热销 SKU 上千条很常见）；created_at 不进索引，区间过滤全在回表后做。
--
-- 列顺序 (tenant_id, sku_id, created_at)：租户插件追加的 tenant_id 是等值、sku_id 是等值、
-- created_at 是范围，三段依次用上；created_at 必须放最后才能吃掉区间。
-- 不建唯一键（流水天然可重复），保留 idx_stock_log_sku（仍服务「按 id 取最近 N 条」）。

ALTER TABLE `pms_stock_log`
    ADD KEY `idx_stock_log_sku_time` (`tenant_id`, `sku_id`, `created_at`);
