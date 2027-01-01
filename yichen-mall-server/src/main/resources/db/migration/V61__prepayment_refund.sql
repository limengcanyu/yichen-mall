-- M85 预付款退回：退回单一张表 + 预付单加「已退回」计数列 + 结账快照加「预付退回」分项。
--
-- 四条约定：
--   1. 退回是**真实资金回流**：钱从供应商回到我方账户，所以它是账户余额的第八来源
--      （见 PaymentAccountMapper 的 REFUND_JOIN），并单独出一条流水 source = 7「预付退回」。
--      撤销退回只置 status，余额自然回落——不写反向流水、不做负数红冲。
--   2. 额度只有 refunded_amount 一个计数列，可退余额 = amount - used_amount - refunded_amount
--      现算不落列；占用走条件 UPDATE（used_amount + refunded_amount + ? <= amount），0 行即被人抢了。
--   3. 退回**不动 used_amount、不动付款单、不动应付、不动库存**：已冲抵过付款的预付单照样能退剩下的钱
--      （这正是 M84「作废要求 used_amount = 0」走不通的那条路）。
--   4. 表不建带 deleted 的唯一键：refund_no 唯一性由 PrepaymentService 现查保证
--      （同 M30/M31/M49/M54/M55/M71/M84 的坑）。
CREATE TABLE IF NOT EXISTS `pms_prepayment_refund`
(
    `id`             BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `refund_no`      VARCHAR(32)    NOT NULL COMMENT '退回单号：PR+yyyyMMdd+6 位当日序号',
    `prepayment_id`  BIGINT         NOT NULL COMMENT '预付单ID',
    `prepay_no`      VARCHAR(32)    DEFAULT NULL COMMENT '预付单号（快照，少一次 join）',
    `supplier_id`    BIGINT         NOT NULL COMMENT '供应商ID',
    `supplier_name`  VARCHAR(64)    DEFAULT NULL COMMENT '供应商名称（快照，改名不回刷）',
    `amount`         DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '本次退回金额',
    `refund_date`    DATE           NOT NULL COMMENT '退回业务日期（不晚于今天、不早于预付日期）',
    `account_id`     BIGINT         DEFAULT NULL COMMENT '退回入账的资金账户ID（可空 = 未归户）',
    `account_name`   VARCHAR(64)    DEFAULT NULL COMMENT '账户名称快照',
    `method`         TINYINT        NOT NULL DEFAULT 1 COMMENT '1 银行转账 2 现金 3 其它',
    `status`         TINYINT        NOT NULL DEFAULT 0 COMMENT '0 有效 1 已撤销',
    `voided_at`      DATETIME       DEFAULT NULL COMMENT '撤销时间',
    `void_reason`    VARCHAR(100)   DEFAULT NULL COMMENT '撤销原因',
    `remark`         VARCHAR(200)   DEFAULT NULL COMMENT '备注',
    `created_by`     VARCHAR(64)    DEFAULT NULL COMMENT '登记人',
    `tenant_id`      BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`        TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_prepay_refund_no` (`tenant_id`, `refund_no`),
    KEY `idx_prepay_refund_prepay` (`tenant_id`, `prepayment_id`, `refund_date`),
    KEY `idx_prepay_refund_date` (`tenant_id`, `refund_date`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '供应商预付退回单（M85）';

-- 已退回累计：额度占用的唯一计数列（并发靠 refunded_amount + ? <= amount - used_amount 的条件 UPDATE 守）。
-- 历史行默认 0.00 即真实值，不需要回填。
ALTER TABLE `pms_prepayment`
    ADD COLUMN `refunded_amount` DECIMAL(14, 2) NOT NULL DEFAULT 0.00
        COMMENT '已退回合计（M85，条件 UPDATE 自增）' AFTER `used_amount`;

-- 结账快照的分项必须覆盖所有来源（M75 的「分项 = 期末」不变量）：加预付退回一列（**流入方向**）。
-- 历史快照不回填 0 也是对的（那些期本来就还没有预付），默认 0.00 即真实值。
ALTER TABLE `pms_account_close_item`
    ADD COLUMN `prepaid_refund_amount` DECIMAL(14, 2) NOT NULL DEFAULT 0.00
        COMMENT '区间内预付退回（M85，流入）' AFTER `prepaid_amount`;
