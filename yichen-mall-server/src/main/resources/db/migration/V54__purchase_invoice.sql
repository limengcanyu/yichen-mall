-- M77 采购发票登记与三单匹配（v0.74.0）
--
-- 两表：发票头 + 逐到货单明细。发票只回答「供应商开了多少票」，
-- 不参与应付金额算式（应付永远是 M61 的「入库件数 × 成本价」现算），
-- 也不改付款（M71 的付款仍按到货单冲销，发票是另一个维度）。
-- 不建带 deleted 的唯一键（同 M30/M31/M49/M74/M75/M76）：
-- 「同租户同供应商发票号唯一」「一张到货单可分多次开票」都由 Service 现查保证，
-- 逻辑删/作废后再登同号会撞键。

CREATE TABLE IF NOT EXISTS `pms_purchase_invoice`
(
    `id`            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `invoice_no`    VARCHAR(32)    NOT NULL COMMENT '供应商发票号（手填，同供应商内有效票不重复）',
    `supplier_id`   BIGINT                  DEFAULT NULL COMMENT '供应商 ID，可空=未指定',
    `supplier_name` VARCHAR(64)             DEFAULT NULL COMMENT '供应商名称快照（改名不回刷）',
    `invoice_date`  DATE           NOT NULL COMMENT '开票日期（不许未来）',
    `amount`        DECIMAL(14, 2) NOT NULL COMMENT '不含税金额 = Σ 明细开票金额（服务端重算）',
    `tax_rate`      DECIMAL(5, 2)  NOT NULL DEFAULT 0.00 COMMENT '税率百分数，只收 0/6/9/13',
    `tax_amount`    DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '税额 = 不含税金额 × 税率 / 100（2 位 HALF_UP）',
    `total_amount`  DECIMAL(14, 2) NOT NULL COMMENT '价税合计 = 不含税金额 + 税额',
    `item_count`    INT            NOT NULL DEFAULT 0 COMMENT '覆盖的到货单数（明细行数）',
    `status`        TINYINT        NOT NULL DEFAULT 1 COMMENT '1 有效 / 2 已作废',
    `created_by`    VARCHAR(32)             DEFAULT NULL COMMENT '登记人',
    `created_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `void_reason`   VARCHAR(100)            DEFAULT NULL COMMENT '作废原因（作废必填）',
    `voided_by`     VARCHAR(32)             DEFAULT NULL,
    `voided_at`     DATETIME                DEFAULT NULL,
    `remark`        VARCHAR(255)            DEFAULT NULL,
    `tenant_id`     BIGINT         NOT NULL DEFAULT 0,
    `deleted`       TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_invoice_no` (`invoice_no`),
    KEY `idx_invoice_supplier_date` (`tenant_id`, `supplier_id`, `invoice_date`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '采购发票（M77）';

CREATE TABLE IF NOT EXISTS `pms_purchase_invoice_item`
(
    `id`             BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `invoice_id`     BIGINT         NOT NULL COMMENT '所属发票',
    `receipt_id`     BIGINT         NOT NULL COMMENT '到货单 ID（M56/M58 的 pms_replenish_receipt）',
    `receipt_no`     VARCHAR(32)    NOT NULL COMMENT '到货单号快照',
    `invoice_amount` DECIMAL(14, 2) NOT NULL COMMENT '本次开票金额（不含税，> 0）',
    `sort_no`        INT            NOT NULL DEFAULT 0 COMMENT '行序（入参顺序，1 起）',
    `tenant_id`      BIGINT         NOT NULL DEFAULT 0,
    `deleted`        TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_invoice_item_invoice` (`invoice_id`, `sort_no`),
    KEY `idx_invoice_item_receipt` (`tenant_id`, `receipt_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '采购发票明细（M77，一行 = 一张到货单的本次开票额）';
