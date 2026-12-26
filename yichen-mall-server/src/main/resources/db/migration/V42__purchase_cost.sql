-- M61：采购成本价与采购金额
--
-- 只加三列，不建表、不建唯一键、不加索引（金额不参与 where，成本价只按 SKU 主键读）：
--   1) pms_sku.cost_price            SKU 当前采购成本价（可空；空 = 未维护，不等于 0）
--   2) pms_replenish_order_item.cost_price  生成补货单时的成本价快照（之后改 SKU 价不回刷历史单）
--   3) pms_replenish_order.total_amount     建议采购金额快照（Σ 行金额；有行缺价时为 NULL）
--
-- 金额一律「件数 × 快照价」现算（到货 / 退货 / 对账层不落金额列），
-- 精度：件数 ≤ 99999、单价 ≤ 99999999.99 → 行金额最大约 1.0e13，
-- 单头合计按 DECIMAL(14,2) 定（12 位整数位），行金额在 Java 用 BigDecimal 算不落列。

ALTER TABLE `pms_sku`
    ADD COLUMN `cost_price` DECIMAL(10, 2) DEFAULT NULL COMMENT '采购成本价（元，可空；空=未维护）' AFTER `price`;

ALTER TABLE `pms_replenish_order_item`
    ADD COLUMN `cost_price` DECIMAL(10, 2) DEFAULT NULL COMMENT '生成时快照的成本价（可空）' AFTER `suggest_qty`;

ALTER TABLE `pms_replenish_order`
    ADD COLUMN `total_amount` DECIMAL(14, 2) DEFAULT NULL COMMENT '建议采购金额快照（Σ 行金额；有 SKU 未维护成本价时为 NULL）' AFTER `total_qty`;
