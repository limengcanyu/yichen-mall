-- M60：供应商对账的读路径索引
--
-- 对账以「到货时间」为窗口条件（pms_replenish_receipt.created_at ∈ [from, to+1)），
-- 现有到货表只有 idx_replenish_receipt_order(order_id) 与 idx_replenish_receipt_no(tenant_id, receipt_no)，
-- 按时间过滤会走全表。供应商过滤复用 pms_replenish_order 的 idx_replenish_order_supplier（M57 已建）。
--
-- 本版不建表、不加业务列：五个件数（到货/入库/拒收/已退/待退）全部从既有列现算。

ALTER TABLE `pms_replenish_receipt`
    ADD KEY `idx_receipt_created` (`tenant_id`, `created_at`);
