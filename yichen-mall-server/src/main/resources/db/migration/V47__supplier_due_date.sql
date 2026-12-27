-- M69 供应商交付绩效：准时率的分母是「约定好的到货日」，而 pms_replenish_order 之前只有
-- ordered_at（下单时间），算不出「晚没晚」。这里补一列承诺到货日。
--
-- 三条约定：
--   1. 可空：历史单不回填（NULL = 未约定交期 → 不进准时率分母）。回填一个假交期比留空更糟，
--      会把「没约定」伪装成「约定了且准时」。
--   2. 落库后不可改：改交期会让已经算出来的历史准时率悄悄变化，绩效数据必须可回溯，
--      要改交期请新建单（同 M31 origin_price / M57 supplier_name 的快照语义）。
--   3. 不建索引：准时率按补货单逐单判（一单一行），窗口过滤走 M60 的 idx_receipt_created，
--      补货单侧走 M57 的 idx_replenish_order_supplier，现有索引足够。
ALTER TABLE `pms_replenish_order`
    ADD COLUMN `expected_date` DATE DEFAULT NULL COMMENT '承诺到货日（可空；空=未约定交期，不参与准时率）' AFTER `ordered_at`;
