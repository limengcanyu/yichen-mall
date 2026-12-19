-- M15：换货（售后第三种类型）
-- 换货在商家收货后需要补发，补发物流此前没有字段可落。
ALTER TABLE `oms_refund`
    ADD COLUMN `reship_company` VARCHAR(64) DEFAULT NULL COMMENT '换货补发快递公司' AFTER `receive_operator`,
    ADD COLUMN `reship_tracking_no` VARCHAR(64) DEFAULT NULL COMMENT '换货补发运单号' AFTER `reship_company`,
    ADD COLUMN `reship_time` DATETIME DEFAULT NULL COMMENT '换货补发时间' AFTER `reship_tracking_no`;

-- 类型语义扩为 1仅退款 / 2退货退款 / 3换货；状态追加 6待商家补发 / 7换货完成。
-- 仅改注释，历史数据不需要回填。
ALTER TABLE `oms_refund`
    MODIFY COLUMN `refund_type` TINYINT NOT NULL DEFAULT 1 COMMENT '1仅退款 2退货退款 3换货';
