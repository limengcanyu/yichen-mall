-- M73 资金日记账与收支对账：账户绑收款渠道 1 列 + 支付单归户 2 列 + 费用支出 1 张表 + 3 条读路径索引。
--
-- 四条约定（与 V49 同源，别在实现里另立一套）：
--   1. 余额仍**不落列**：M73 扩为
--      balance = opening_balance + Σ回款净额 − Σ有效付款 − Σ有效费用，三处聚合各自 COALESCE(...,0)。
--   2. 回款**不单独建流水表**：钱进哪由 oms_pay_record.account_id 记录（支付成功时按渠道解析账户写入），
--      回款净额 = GREATEST(pay_record.amount − oms_order.refunded_amount, 0)，只算 status = 1 的成功单。
--      历史支付单**不回填** account_id（回填等于伪造资金去向，同 V49 的 pms_payment.account_id）。
--   3. 账户名称是**快照**（pms_expense.account_name / oms_pay_record.account_name），改账户名不回刷历史。
--   4. 两张表都**不建带 deleted 的唯一键**：expense_no / 渠道唯一性只在 Service 现查（同 V49 / M30 / M49）。
ALTER TABLE `pms_payment_account`
    ADD COLUMN `channel_code` VARCHAR(16) DEFAULT NULL
        COMMENT '绑定收款渠道：mock/wechat/alipay（空 = 不接收回款；同租户一渠道最多一个账户）'
        AFTER `account_no`,
    ADD KEY `idx_account_channel` (`tenant_id`, `channel_code`, `status`);

ALTER TABLE `oms_pay_record`
    ADD COLUMN `account_id` BIGINT DEFAULT NULL
        COMMENT '归户账户ID（pms_payment_account.id，空 = 未归户，历史支付单不回填）' AFTER `pay_time`,
    ADD COLUMN `account_name` VARCHAR(64) DEFAULT NULL
        COMMENT '账户名称快照（改名不回刷）' AFTER `account_id`,
    ADD KEY `idx_pay_record_account` (`tenant_id`, `account_id`, `pay_time`);

CREATE TABLE IF NOT EXISTS `pms_expense`
(
    `id`           BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `expense_no`   VARCHAR(32)    NOT NULL COMMENT '费用单号：FX+yyyyMMdd+6 位',
    `category`     TINYINT        NOT NULL DEFAULT 9 COMMENT '科目：1 房租 2 水电 3 工资 4 物流 5 办公 6 营销 9 其他',
    `amount`       DECIMAL(14, 2) NOT NULL COMMENT '支出金额（> 0）',
    `account_id`   BIGINT         NOT NULL COMMENT '支出账户ID（pms_payment_account.id）',
    `account_name` VARCHAR(64)    DEFAULT NULL COMMENT '账户名称快照（改名不回刷）',
    `expense_date` DATE           NOT NULL COMMENT '费用发生日期',
    `handler`      VARCHAR(32)    DEFAULT NULL COMMENT '经办人',
    `status`       TINYINT        NOT NULL DEFAULT 0 COMMENT '0 有效 1 已撤销',
    `void_reason`  VARCHAR(100)   DEFAULT NULL COMMENT '撤销原因',
    `voided_at`    DATETIME       DEFAULT NULL COMMENT '撤销时间',
    `remark`       VARCHAR(200)   DEFAULT NULL COMMENT '备注',
    `tenant_id`    BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_expense_date` (`tenant_id`, `expense_date`, `id`),
    KEY `idx_expense_account` (`tenant_id`, `account_id`, `expense_date`),
    KEY `idx_expense_no` (`tenant_id`, `expense_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '费用支出（M73）';

-- 演示账户绑渠道：第三方账户接支付宝、银行基本户接微信，现金账户不接回款（留空）。
UPDATE `pms_payment_account` SET `channel_code` = 'alipay'
WHERE `code` = 'AC0003' AND `deleted` = 0 AND `channel_code` IS NULL;

UPDATE `pms_payment_account` SET `channel_code` = 'wechat'
WHERE `code` = 'AC0001' AND `deleted` = 0 AND `channel_code` IS NULL;
