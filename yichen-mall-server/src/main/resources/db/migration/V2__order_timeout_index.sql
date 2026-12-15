-- 易宸商城 · V2 超时关单扫描索引
--
-- 背景：OrderTimeoutTask 每分钟按 status + created_at 扫描待支付超时订单；
-- V1 只有 uk_order_no 与 (user_id, status)，单查 status 用不上索引，
-- 订单量上来后该扫描会退化为全表扫描。
-- 新增 (status, created_at) 联合索引，覆盖「指定状态 + 时间范围」的扫描。

ALTER TABLE `oms_order`
    ADD KEY `idx_status_created` (`status`, `created_at`);
