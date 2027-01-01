-- M86 售后超时自动关闭：只给 oms_refund 加「关闭原因 / 关闭时间」两列，零新建表。
--
-- 三条约定：
--   1. 新增终态 status = 9「已超时关闭」，只在**4 待买家退货**超时未寄回时进入。
--      不借用 3 已撤销（买家意志）与 2 已拒绝（商家意志）——三者审计语义不同。
--   2. 关闭不伪造业务事实：不建退款单、不退券、不返积分、不动库存、不写 pms_stock_log。
--      4 阶段的货可能在买家手里（只是没填单号），系统不假设。
--   3. 不加索引：扫描条件是 status = 4，真实店铺该态数十条级，既有
--      idx_refund_status_id(status, id) 已能按 status 定界；再加复合索引收益为零、写成本常驻。
ALTER TABLE `oms_refund`
    ADD COLUMN `close_reason` VARCHAR(100) DEFAULT NULL COMMENT '关闭原因（超时关闭时写，其它状态为空）' AFTER `reject_reason`,
    ADD COLUMN `close_time`   DATETIME     DEFAULT NULL COMMENT '关闭时间' AFTER `close_reason`;
