-- M26 运营看板：区间聚合读路径索引。
--
-- 看板每次打开都会按时间区间聚合 GMV / 退款 / 新增会员 / 收藏 / 足迹，
-- 改动前 oms_order 只有 idx_user_status、oms_refund 只有 status/order 维度的索引，
-- 按 pay_time / refund_time 过滤只能全表扫。
--
-- 设计原则与 V5 一致：只加真的有读路径收益的索引，列顺序按「等值 → 范围」排，
-- status 跟在时间列后作为覆盖列，避免回表再判断。

ALTER TABLE oms_order
    ADD KEY idx_pay_time (pay_time, status);

-- 退款金额查询是「status = 1 等值 + refund_time 范围」，等值列必须放最左，
-- 否则窗口外的退款也会被扫进来再过滤。
ALTER TABLE oms_refund
    ADD KEY idx_refund_status_time (status, refund_time);

ALTER TABLE ums_member
    ADD KEY idx_member_created (created_at);

ALTER TABLE pms_favorite
    ADD KEY idx_favorite_created (created_at, deleted);

ALTER TABLE pms_footprint
    ADD KEY idx_footprint_viewed (viewed_at, user_id);
