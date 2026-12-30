-- M79 见票付款（付款登记与采购发票联动，v0.76.0）
--
-- 只加一列：开关挂在供应商主数据上，而不是全局配置。
-- 理由：见票付款是「这家能不能赊」的商务条件，不同供应商不同；
-- 由管理端维护，e2e 也能真切换，而不是靠重启换 yml。
--
-- 默认 0 ⇒ 存量供应商行为完全不变（付款仍只校验「应付 − 已付」）。
-- 打开后：任一到货单「已付累计 + 本次 ≤ 有效票已开额」，判定只认 status=1 的有效票，
-- 金额取 pms_purchase_invoice_item.invoice_amount（不含税，与应付同一口径）。
--
-- 不新增表、不改付款单结构：票维度全部派生（作废票后立刻回正，不存第二份真相）。

ALTER TABLE `pms_supplier`
    ADD COLUMN `pay_requires_invoice` TINYINT NOT NULL DEFAULT 0
        COMMENT '见票付款（M79）：1=付款登记必须已被有效采购发票覆盖' AFTER `payment_days`;
