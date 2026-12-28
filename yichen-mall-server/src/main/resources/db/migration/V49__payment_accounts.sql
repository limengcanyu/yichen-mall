-- M72 付款账户与资金流水：账户主数据 1 张表 + 付款单挂账户 2 列 + 1 条读路径索引。
--
-- 四条约定：
--   1. 账户余额**不落列**：balance = opening_balance − Σ(该账户 status=0 的付款金额)，现算（同 M62 差异现算）。
--   2. pms_payment.account_id **可空**：M71 已产生的付款单不回填——回填一个假账户等于伪造资金去向，
--      读时显示「未指定账户」，全店已付与账户已付的差额由页面核对。
--   3. 账户名称是**快照**（pms_payment.account_name），改账户名不回刷历史付款单（同 M57 supplier_name）。
--   4. 表不建带 deleted 的唯一键：code / name 唯一性只在 PaymentAccountService 现查（同 M30/M38/M49/M54/M55/M71）。
CREATE TABLE IF NOT EXISTS `pms_payment_account`
(
    `id`              BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `code`            VARCHAR(32)    DEFAULT NULL COMMENT '账户编码：AC+4 位自增（先插后回写），建后不可改',
    `name`            VARCHAR(64)    NOT NULL COMMENT '账户名称（同租户内唯一，现查）',
    `type`            TINYINT        NOT NULL DEFAULT 1 COMMENT '1 银行 2 现金 3 第三方',
    `bank_name`       VARCHAR(64)    DEFAULT NULL COMMENT '开户行（type=1 填）',
    `account_no`      VARCHAR(64)    DEFAULT NULL COMMENT '账号/卡号（明文存，接口只回末四位）',
    `opening_balance` DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '期初余额',
    `opening_date`    DATE           DEFAULT NULL COMMENT '期初日期（流水区间默认左界）',
    `status`          TINYINT        NOT NULL DEFAULT 1 COMMENT '1 启用 2 停用（停用不影响历史付款与余额）',
    `sort_no`         INT            NOT NULL DEFAULT 0 COMMENT '排序',
    `remark`          VARCHAR(200)   DEFAULT NULL COMMENT '备注',
    `tenant_id`       BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`      DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`      DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_account_status` (`tenant_id`, `status`, `sort_no`),
    KEY `idx_account_code` (`tenant_id`, `code`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '付款账户（M72）';

ALTER TABLE `pms_payment`
    ADD COLUMN `account_id` BIGINT DEFAULT NULL
        COMMENT '付款账户ID（pms_payment_account.id，空 = 未指定账户，历史单不回填）' AFTER `method`,
    ADD COLUMN `account_name` VARCHAR(64) DEFAULT NULL
        COMMENT '账户名称快照（改名不回刷）' AFTER `account_id`,
    ADD KEY `idx_payment_account` (`tenant_id`, `account_id`, `paid_at`);

-- 平台自营演示账户：3 个（银行 / 现金 / 第三方）。期初日期取固定日，避免种子随部署日期漂移。
INSERT INTO `pms_payment_account` (`code`, `name`, `type`, `bank_name`, `account_no`, `opening_balance`,
                                   `opening_date`, `status`, `sort_no`, `remark`, `tenant_id`)
SELECT 'AC0001', '招商银行基本户', 1, '招商银行上海分行', '6225880012345678', 50000.00,
       '2026-01-01', 1, 10, '演示账户：对公基本户', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_payment_account` WHERE `code` = 'AC0001' AND `deleted` = 0);

INSERT INTO `pms_payment_account` (`code`, `name`, `type`, `bank_name`, `account_no`, `opening_balance`,
                                   `opening_date`, `status`, `sort_no`, `remark`, `tenant_id`)
SELECT 'AC0002', '现金备用金', 2, NULL, NULL, 2000.00,
       '2026-01-01', 1, 20, '演示账户：库存现金', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_payment_account` WHERE `code` = 'AC0002' AND `deleted` = 0);

INSERT INTO `pms_payment_account` (`code`, `name`, `type`, `bank_name`, `account_no`, `opening_balance`,
                                   `opening_date`, `status`, `sort_no`, `remark`, `tenant_id`)
SELECT 'AC0003', '支付宝企业号', 3, NULL, NULL, 5000.00,
       '2026-01-01', 1, 30, '演示账户：第三方支付', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `pms_payment_account` WHERE `code` = 'AC0003' AND `deleted` = 0);
