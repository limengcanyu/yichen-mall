-- 统一排序规则：MySQL 8.4 默认 utf8mb4_0900_ai_ci，早期表显式用了 utf8mb4_unicode_ci，
-- 后续新增表（oms_refund / oms_refund_item / pms_stock_log / sys_banner）漏写 COLLATE，
-- 导致跨表比较（如 pms_stock_log.order_no = oms_order.order_no）报
-- Illegal mix of collations。这里把偏离的 4 张表收敛到 utf8mb4_unicode_ci。
ALTER TABLE oms_refund CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE oms_refund_item CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE pms_stock_log CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE sys_banner CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
