-- M63：盘点差异趋势与商品差异排行（纯读视图）
--
-- 三份视图（月度趋势 / 商品差异排行 / 单 SKU 差异历史）全部从 M62 的
-- pms_stocktake(_item) 现算，零建表、零加列：
--   1) 差异 = counted_qty - book_qty 现算（M62 不落 diff 列，落列就有第二套真相）；
--   2) 时间锚点 = finished_at（与 M62 summary 的「本月盘盈盘亏」同一锚点，不看 started_at）；
--   3) 只统计 status = 3（已完成）且 counted_qty IS NOT NULL 的行，未盘行不参与；
--   4) 明细侧不需要新索引：idx_stocktake_item(stocktake_id, id) 已覆盖按单关联。
--
-- 为什么需要这条索引：三个查询的驱动条件都是
--   WHERE tenant_id = ? AND status = 3 AND finished_at >= ? AND finished_at < ?
-- 现有 idx_stocktake_status(tenant_id, status, id) 只能定位到 status，
-- finished_at 仍要回表逐行过滤；补上 finished_at 后区间直接走索引范围扫描。

CREATE INDEX `idx_stocktake_finished` ON `pms_stocktake` (`tenant_id`, `status`, `finished_at`);
