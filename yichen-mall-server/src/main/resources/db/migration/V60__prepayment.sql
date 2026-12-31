-- M84 供应商预付与付款冲抵：预付单一张表 + 冲抵明细一张表 + 付款单两列。
--
-- 四条约定：
--   1. 预付是**资产**不是费用：登记时钱已经出账，所以它进账户余额的第七来源
--      （见 PaymentAccountMapper 的 PREPAID_JOIN），不进 pms_expense。
--   2. 付款冲抵预付只平移挂账、**不再动账户余额**：付款的现金支出 = amount - prepaid_amount，
--      所以六来源里的付款合计从 SUM(amount) 改成 SUM(amount - prepaid_amount)。
--      prepaid_amount 默认 0.00 → M84 之前的所有付款单口径一分不差，不需要回填。
--   3. used_amount 是**计数列**（并发冲抵靠 used_amount + ? <= amount 的条件 UPDATE 守额度），
--      balance = amount - used_amount 现算不落列：不落列就不会出现「改 amount 忘改 balance」。
--   4. 两张表都不建带 deleted 的唯一键：prepay_no 唯一性由 PrepaymentService 现查保证
--      （同 M30/M31/M49/M54/M55/M71 的坑）。
CREATE TABLE IF NOT EXISTS `pms_prepayment`
(
    `id`            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `prepay_no`     VARCHAR(32)    NOT NULL COMMENT '预付单号：PP+yyyyMMdd+6 位当日序号',
    `supplier_id`   BIGINT         NOT NULL COMMENT '供应商ID',
    `supplier_name` VARCHAR(64)    DEFAULT NULL COMMENT '供应商名称（快照，改名不回刷）',
    `amount`        DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '预付总额',
    `used_amount`   DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '已冲抵合计（条件 UPDATE 自增）',
    `pay_date`      DATE           NOT NULL COMMENT '付款业务日期（不晚于登记当天）',
    `account_id`    BIGINT         DEFAULT NULL COMMENT '资金账户ID（可空 = 未归户，不计入任何账户余额）',
    `account_name`  VARCHAR(64)    DEFAULT NULL COMMENT '账户名称快照',
    `method`        TINYINT        NOT NULL DEFAULT 1 COMMENT '1 银行转账 2 现金 3 其它',
    `status`        TINYINT        NOT NULL DEFAULT 1 COMMENT '1 有效 2 已用完 3 已作废',
    `voided_at`     DATETIME       DEFAULT NULL COMMENT '作废时间',
    `void_reason`   VARCHAR(100)   DEFAULT NULL COMMENT '作废原因',
    `remark`        VARCHAR(200)   DEFAULT NULL COMMENT '备注',
    `created_by`    VARCHAR(64)    DEFAULT NULL COMMENT '登记人',
    `tenant_id`     BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_prepay_no` (`tenant_id`, `prepay_no`),
    KEY `idx_prepay_supplier` (`tenant_id`, `supplier_id`, `pay_date`),
    KEY `idx_prepay_status` (`tenant_id`, `status`, `pay_date`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '供应商预付单（M84）';

CREATE TABLE IF NOT EXISTS `pms_prepayment_apply`
(
    `id`            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `prepayment_id` BIGINT         NOT NULL COMMENT '预付单ID',
    `payment_id`    BIGINT         NOT NULL COMMENT '付款单ID',
    `payment_no`    VARCHAR(32)    DEFAULT NULL COMMENT '付款单号（快照，少一次 join）',
    `amount`        DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '本次冲抵额',
    `applied_at`    DATETIME       NOT NULL COMMENT '冲抵时间（= 付款时间）',
    `tenant_id`     BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_prepay_apply_prepay` (`prepayment_id`),
    KEY `idx_prepay_apply_payment` (`payment_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '预付冲抵明细（M84）';

-- 付款单两列：用了哪张预付单、冲抵了多少。amount 语义不变（仍是本单冲销的应付金额），
-- 现金支出由 amount - prepaid_amount 现算，不落冗余列。
ALTER TABLE `pms_payment`
    ADD COLUMN `prepayment_id` BIGINT DEFAULT NULL COMMENT '使用的预付单ID（M84，可空）' AFTER `account_name`;

ALTER TABLE `pms_payment`
    ADD COLUMN `prepaid_amount` DECIMAL(14, 2) NOT NULL DEFAULT 0.00
        COMMENT '本次用预付冲抵的金额（M84）' AFTER `prepayment_id`;

-- 结账快照的分项必须覆盖所有来源（M75 的「分项 = 期末」不变量）：加预付支一列。
-- 历史快照不回填 0 也是对的（那些期本来就还没有预付），默认 0.00 即真实值。
ALTER TABLE `pms_account_close_item`
    ADD COLUMN `prepaid_amount` DECIMAL(14, 2) NOT NULL DEFAULT 0.00
        COMMENT '区间内预付支出（M84）' AFTER `transfer_out`;
