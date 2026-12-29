-- M74 账户间转账与资金调拨：1 张转账单 + 4 条索引，不新增其他列。
--
-- 三条约定（与 V49 / V50 同源，别在实现里另立一套）：
--   1. **一张单覆盖双边**：转出账户减、转入账户增，落库只有一行；余额派生表按
--      from_account_id / to_account_id 分别聚合，所以 Σ转入 = Σ转出，**全店余额合计不因搬钱而变**。
--   2. **余额不落列**：M74 扩为六来源
--      balance = opening_balance + Σ回款净额 − Σ有效付款 − Σ有效费用 + Σ有效转入 − Σ有效转出。
--   3. **账户名称是快照**（from_account_name / to_account_name），改账户名不回刷历史；
--      **不建带 deleted 的唯一键**：transfer_no 唯一性只在 Service 现查（同 V49 / V50）。
CREATE TABLE IF NOT EXISTS `pms_cash_transfer`
(
    `id`                BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `transfer_no`       VARCHAR(32)    NOT NULL COMMENT '转账单号：ZZ+yyyyMMdd+6 位',
    `from_account_id`   BIGINT         NOT NULL COMMENT '转出账户ID（pms_payment_account.id）',
    `from_account_name` VARCHAR(64)    DEFAULT NULL COMMENT '转出账户名称快照（改名不回刷）',
    `to_account_id`     BIGINT         NOT NULL COMMENT '转入账户ID（pms_payment_account.id）',
    `to_account_name`   VARCHAR(64)    DEFAULT NULL COMMENT '转入账户名称快照（改名不回刷）',
    `amount`            DECIMAL(14, 2) NOT NULL COMMENT '转账金额（> 0）',
    `transfer_date`     DATE           NOT NULL COMMENT '转账日期（业务日，日记账与区间按此归集）',
    `handler`           VARCHAR(32)    DEFAULT NULL COMMENT '经办人',
    `status`            TINYINT        NOT NULL DEFAULT 0 COMMENT '0 有效 1 已撤销',
    `void_reason`       VARCHAR(100)   DEFAULT NULL COMMENT '撤销原因',
    `voided_at`         DATETIME       DEFAULT NULL COMMENT '撤销时间',
    `remark`            VARCHAR(200)   DEFAULT NULL COMMENT '备注',
    `tenant_id`         BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`        DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`        DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_transfer_date` (`tenant_id`, `transfer_date`, `id`),
    KEY `idx_transfer_from` (`tenant_id`, `from_account_id`, `transfer_date`),
    KEY `idx_transfer_to` (`tenant_id`, `to_account_id`, `transfer_date`),
    KEY `idx_transfer_no` (`tenant_id`, `transfer_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '账户间转账（M74）';
