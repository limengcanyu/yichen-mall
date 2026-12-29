-- M75 资金日结快照与结账锁定（v0.72.0）
--
-- 两表：结账批次 + 逐账户快照行。
-- 快照落「区间首日日初 / 区间内流入流出 / 区间末日日末」+ 五来源分项，
-- 结账后该账户在该区间内的手工记账一律被拦截，历史数字不再随当前状态漂移。
-- 不建带 deleted 的唯一键（同 M30/M31/M49/M74）：「同账户同日期不得被两批覆盖」
-- 由 Service 的区间重叠预检保证，因为约束的对象是范围而不是等值。

CREATE TABLE IF NOT EXISTS `pms_account_close`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `close_no`      VARCHAR(32)  NOT NULL COMMENT '结账单号 JS+yyyyMMdd+6 位当日序号（撞号现查顺延）',
    `period_from`   DATE         NOT NULL COMMENT '结账区间起（含）',
    `period_to`     DATE         NOT NULL COMMENT '结账区间止（含），不得晚于今天',
    `scope`         TINYINT      NOT NULL DEFAULT 2 COMMENT '1 单账户 / 2 全部账户',
    `account_count` INT          NOT NULL DEFAULT 0 COMMENT '本批账户数（列表直接显示，不去数明细）',
    `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 已结账 / 2 已重开',
    `created_by`    VARCHAR(32)           DEFAULT NULL COMMENT '结账人',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `reopened_by`   VARCHAR(32)           DEFAULT NULL COMMENT '反结账人',
    `reopened_at`   DATETIME              DEFAULT NULL,
    `reopen_reason` VARCHAR(100)          DEFAULT NULL COMMENT '反结账原因（必填项，落库留痕）',
    `remark`        VARCHAR(255)          DEFAULT NULL,
    `tenant_id`     BIGINT       NOT NULL DEFAULT 0,
    `deleted`       TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_close_no` (`close_no`),
    KEY `idx_close_period` (`tenant_id`, `period_to`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '资金结账批次（M75）';

CREATE TABLE IF NOT EXISTS `pms_account_close_item`
(
    `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `close_id`        BIGINT        NOT NULL COMMENT '批次 ID',
    `account_id`      BIGINT        NOT NULL COMMENT '账户 ID',
    `account_name`    VARCHAR(64)   NOT NULL COMMENT '账户名快照（改名不回刷）',
    `opening_balance` DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间首日日初',
    `inflow`          DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内流入合计（回款净额 + 转入）',
    `outflow`         DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内流出合计（付款 + 费用 + 转出）',
    `closing_balance` DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间末日日末（快照，永不回写）',
    `paid_amount`     DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内有效付款',
    `received_amount` DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内回款净额',
    `expense_amount`  DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内有效费用',
    `transfer_in`     DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内有效转入',
    `transfer_out`    DECIMAL(14, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内有效转出',
    `day_count`       INT           NOT NULL DEFAULT 0 COMMENT '区间天数（含两端）',
    `tenant_id`       BIGINT        NOT NULL DEFAULT 0,
    `deleted`         TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_item_close` (`close_id`),
    KEY `idx_item_account` (`tenant_id`, `account_id`, `close_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '资金结账逐账户快照（M75）';
