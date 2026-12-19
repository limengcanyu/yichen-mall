-- M17：换规格差价（只做退差价）
-- 目标 SKU 比订单成交价便宜时，补发完成后把差额原路退回买家。
-- 三列均可空：NULL 表示无差价（原样换或同价换），与 M16 行为完全一致，存量数据无需回填。
ALTER TABLE `oms_refund`
    ADD COLUMN `diff_amount` DECIMAL(10, 2) DEFAULT NULL COMMENT '换规格退差价金额；NULL 表示无差价'
        AFTER `reship_time`,
    ADD COLUMN `diff_refund_no` VARCHAR(64) DEFAULT NULL COMMENT '差价退款渠道单号'
        AFTER `diff_amount`,
    ADD COLUMN `diff_refund_time` DATETIME DEFAULT NULL COMMENT '差价退款完成时间'
        AFTER `diff_refund_no`;
