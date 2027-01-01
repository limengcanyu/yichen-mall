-- M87 售后退款归因（原因 × SKU × 主供应商）：纯读视图，只补一条索引。
--
-- SKU 排行与「原因 × SKU」导出都按 tenant_id + sku_id 归集到 oms_refund_item，
-- 而这张表现有索引只有 PRIMARY(id)、uk_refund_item(refund_id, order_item_id)、
-- idx_refund_item_order_item(order_item_id)——没有一个能支撑按 SKU 分组，
-- 窗口一大就退化成全表扫。
--
-- 复合索引前缀放 tenant_id：租户插件（TenantLineInnerInterceptor）会给每条业务 SQL
-- 追加 tenant_id = ?，前缀不带它就用不上（M39/M43）。
--
-- 不建表、不加列、不给 oms_refund.apply_time 加索引（本版只做一条，等慢查询证据再说）。
ALTER TABLE `oms_refund_item`
    ADD KEY `idx_refund_item_sku` (`tenant_id`, `sku_id`);
