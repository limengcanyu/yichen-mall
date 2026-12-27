-- M71 应付账期与付款计划：账期两列 + 付款两张表。
--
-- 三条约定：
--   1. 应付**不建表**：一条应付 = 一张到货单（pms_replenish_receipt），金额与 M61 同源现算
--      （pms_replenish_order_item.cost_price 是下单快照，改 SKU 价不回刷历史单，所以现算是稳定的）。
--   2. 账期只在**到货时快照**：之后改供应商账期不影响已到货单（同 M57 supplier_name / M61 cost_price 的快照语义）。
--      payment_days 可空：本列上线前的历史到货单为 NULL，读时按 30 天算（COALESCE），
--      不 UPDATE 回填——回填一个假账期会把「不知道」伪装成「约定了 30 天」。
--   3. 两张付款表都**不建带 deleted 的唯一键**：payment_no 唯一性由 PaymentService 现查保证
--      （同 M30/M31/M49/M54/M55 的坑）。
ALTER TABLE `pms_supplier`
    ADD COLUMN `payment_days` INT NOT NULL DEFAULT 30
        COMMENT '账期天数：0 现结，1~365 天；只影响之后新增的到货单' AFTER `status`;

ALTER TABLE `pms_replenish_receipt`
    ADD COLUMN `payment_days` INT DEFAULT NULL
        COMMENT '到货时快照的账期天数（空 = 本列上线前的历史单，按 30 天算）' AFTER `arrived_qty`;

CREATE TABLE IF NOT EXISTS `pms_payment`
(
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `payment_no`    VARCHAR(32)   NOT NULL COMMENT '付款单号：PM+yyyyMMdd+6 位当日序号',
    `supplier_id`   BIGINT        NOT NULL COMMENT '供应商ID（一张付款单只对一家供应商）',
    `supplier_name` VARCHAR(64)   DEFAULT NULL COMMENT '供应商名称（快照，改名不回刷）',
    `paid_at`       DATETIME      NOT NULL COMMENT '付款时间（业务时间，可回填过去，不得晚于今天）',
    `amount`        DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '付款总额（= Σ 冲销明细）',
    `method`        TINYINT       NOT NULL DEFAULT 1 COMMENT '1 银行转账 2 现金 3 其它',
    `remark`        VARCHAR(200)  DEFAULT NULL COMMENT '备注',
    `status`        TINYINT       NOT NULL DEFAULT 0 COMMENT '0 有效 1 已撤销',
    `voided_at`     DATETIME      DEFAULT NULL COMMENT '撤销时间',
    `void_reason`   VARCHAR(100)  DEFAULT NULL COMMENT '撤销原因',
    `created_by`    VARCHAR(64)   DEFAULT NULL COMMENT '登记人',
    `tenant_id`     BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_payment_no` (`tenant_id`, `payment_no`),
    KEY `idx_payment_supplier` (`tenant_id`, `supplier_id`, `paid_at`),
    KEY `idx_payment_paid_at` (`tenant_id`, `paid_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '付款单（M71）';

CREATE TABLE IF NOT EXISTS `pms_payment_item`
(
    `id`         BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `payment_id` BIGINT         NOT NULL COMMENT '付款单ID',
    `receipt_id` BIGINT         NOT NULL COMMENT '冲销的到货单ID（一条应付）',
    `receipt_no` VARCHAR(32)    DEFAULT NULL COMMENT '到货单号（快照，少一次 join）',
    `amount`     DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '本行冲销金额',
    `tenant_id`  BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at` DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at` DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`    TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_payment_item_payment` (`payment_id`),
    KEY `idx_payment_item_receipt` (`receipt_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '付款冲销明细（M71）';
