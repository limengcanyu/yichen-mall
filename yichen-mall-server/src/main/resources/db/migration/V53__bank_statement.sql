-- M76 银行对账单与余额调节（v0.73.0）
--
-- 两表：对账批次 + 逐行银行流水。批次只保存「外部数据的一份拷贝 + 勾对结果」，
-- 不参与任何余额算式（余额永远是 M73 的六来源现算）。
-- 不建带 deleted 的唯一键（同 M30/M31/M49/M74/M75）：
-- 「同批次 bank_txn_no 不重复」「同一账内流水全局只被勾一次」都由 Service 现查保证，
-- 约束对象是集合内的唯一性，逻辑删后再插会撞键。

CREATE TABLE IF NOT EXISTS `pms_bank_statement`
(
    `id`                BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_no`          VARCHAR(32)    NOT NULL COMMENT '批次号 BD+yyyyMMdd+6 位当日序号（撞号现查顺延）',
    `account_id`        BIGINT         NOT NULL COMMENT '对账账户 ID',
    `account_code`      VARCHAR(32)             DEFAULT NULL COMMENT '账户编码快照（改名不改码）',
    `account_name`      VARCHAR(64)    NOT NULL COMMENT '账户名称快照（改名不回刷）',
    `period_from`       DATE           NOT NULL COMMENT '对账单区间起（含）= 最早一笔流水日期',
    `period_to`         DATE           NOT NULL COMMENT '对账单区间止（含）= 最晚一笔流水日期',
    `line_count`        INT            NOT NULL DEFAULT 0 COMMENT '行数（导入时一次写定，之后不变）',
    `statement_balance` DECIMAL(14, 2)          DEFAULT NULL COMMENT '银行期末余额，取 CSV 末行余额，可空',
    `status`            TINYINT        NOT NULL DEFAULT 1 COMMENT '1 对账中 / 2 已定稿',
    `created_by`        VARCHAR(32)             DEFAULT NULL COMMENT '导入人',
    `created_at`        DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `settled_by`        VARCHAR(32)             DEFAULT NULL COMMENT '定稿人',
    `settled_at`        DATETIME                DEFAULT NULL,
    `remark`            VARCHAR(255)            DEFAULT NULL,
    `tenant_id`         BIGINT         NOT NULL DEFAULT 0,
    `deleted`           TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_statement_no` (`batch_no`),
    KEY `idx_statement_account` (`tenant_id`, `account_id`, `period_to`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '银行对账单批次（M76）';

CREATE TABLE IF NOT EXISTS `pms_bank_statement_line`
(
    `id`            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `statement_id`  BIGINT         NOT NULL COMMENT '所属批次',
    `txn_date`      DATE           NOT NULL COMMENT '银行流水日期',
    `direction`     TINYINT        NOT NULL COMMENT '1 收入 / 2 支出',
    `amount`        DECIMAL(14, 2) NOT NULL COMMENT '金额（恒为正，方向看 direction）',
    `balance_after` DECIMAL(14, 2)          DEFAULT NULL COMMENT '银行给的当日余额，可空',
    `counterparty`  VARCHAR(64)             DEFAULT NULL COMMENT '对方户名',
    `summary`       VARCHAR(128)            DEFAULT NULL COMMENT '摘要 / 用途',
    `bank_txn_no`   VARCHAR(64)             DEFAULT NULL COMMENT '银行流水号，同批次内不得重复',
    `match_source`  TINYINT                 DEFAULT NULL COMMENT '勾到的账内来源 1 回款 / 2 采购付款 / 3 费用 / 4 转账',
    `match_ref_id`  BIGINT                  DEFAULT NULL COMMENT '勾到的来源单据 ID',
    `match_type`    TINYINT                 DEFAULT NULL COMMENT '1 自动 / 2 手工',
    `matched_at`    DATETIME                DEFAULT NULL,
    `matched_by`    VARCHAR(32)             DEFAULT NULL,
    `tenant_id`     BIGINT         NOT NULL DEFAULT 0,
    `deleted`       TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_line_statement` (`statement_id`, `match_source`),
    KEY `idx_line_bankno` (`tenant_id`, `bank_txn_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '银行对账单逐行（M76）';
