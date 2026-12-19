-- M13：售后期限（确认收货后可申请窗口）
-- 订单此前没有确认收货时间，期限缺少可信锚点：补一列并回填历史已完成订单。
ALTER TABLE `oms_order`
    ADD COLUMN `finish_time` DATETIME DEFAULT NULL COMMENT '确认收货时间' AFTER `cancel_time`;

-- 历史已完成订单用最后更新时间近似回填；仍为空时后端按「不限制」放行，不误伤用户。
UPDATE `oms_order` SET `finish_time` = `updated_at` WHERE `status` = 3 AND `finish_time` IS NULL;
