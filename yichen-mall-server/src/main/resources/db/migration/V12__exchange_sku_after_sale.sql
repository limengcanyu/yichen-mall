-- M16：换规格换货（同 SPU 同价）
-- 换货明细可指定「换到哪个 SKU」，为此在明细行落目标 SKU 快照。
-- 三列均可空：NULL 表示原样换，与 M15 行为完全一致，存量数据无需回填。
ALTER TABLE `oms_refund_item`
    ADD COLUMN `exchange_sku_id` BIGINT DEFAULT NULL COMMENT '换货目标 SKU；NULL 表示原样换' AFTER `amount`,
    ADD COLUMN `exchange_sku_name` VARCHAR(120) DEFAULT NULL COMMENT '换货目标 SKU 名称快照'
        AFTER `exchange_sku_id`,
    ADD COLUMN `exchange_sku_price` DECIMAL(10, 2) DEFAULT NULL COMMENT '换货目标 SKU 价格快照'
        AFTER `exchange_sku_name`;
