-- M14：自动确认收货（发货时间锚点）
-- 订单此前只有支付/取消/完成时间，缺发货时间：自动确认与后台展示都需要它。
ALTER TABLE `oms_order`
    ADD COLUMN `ship_time` DATETIME DEFAULT NULL COMMENT '发货时间' AFTER `finish_time`;

-- 历史「已发货」订单用最后更新时间近似回填，避免老订单永远不进入自动确认；
-- 已完成/已退款订单不回填：发货时间对它们只剩展示价值，updated_at 也已不是发货时刻。
UPDATE `oms_order` SET `ship_time` = `updated_at` WHERE `status` = 2 AND `ship_time` IS NULL;
