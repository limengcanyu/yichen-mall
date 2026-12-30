-- M80 票级付款核销（付款按发票付，v0.77.0）
--
-- 只加一列：付款明细记住「这笔钱冲的是哪张票」。
-- 可空 ⇒ 存量付款（M71/M79 那批按到货单冲销的）语义正好是「历史无票付款」，
-- 票维度看不见它们，付款上限仍由到货单级「min(应付, 已开票) − 已付」兜住，不会多付。
--
-- 写入规则由服务层保证，不建唯一键（同 M30/M31/M49/M74/M75/M76/M77）：
--   供应商开启见票付款 ⇒ 每行 invoice_id 必填；未开启 ⇒ 必须为空。
-- 「已付」永远现算（按 payment.status = 0 过滤），本表不存已付列，作废票/撤销付款自动回落。

ALTER TABLE `pms_payment_item`
    ADD COLUMN `invoice_id` BIGINT DEFAULT NULL
        COMMENT '冲销的采购发票 ID（M80）：见票付款时必填，未开启时恒为 NULL' AFTER `receipt_no`,
    ADD KEY `idx_payment_item_invoice` (`tenant_id`, `invoice_id`);
