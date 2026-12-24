-- M54：支付对账中心
--
-- 一张批次 + 一张差异明细，都是快照：对完不再变数，差异只标记处理/忽略，绝不回写 oms_pay_record。
-- 不建「带 deleted 的唯一键」（同 M30/M31/M49/M51 的坑）：作废后同渠道同账期要能重建，
-- 唯一性由 ReconService 现查「同租户同渠道同账期且非作废」拒绝，并报出已有单号。
CREATE TABLE IF NOT EXISTS `oms_recon_batch`
(
    `id`             BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `recon_no`       VARCHAR(32)    NOT NULL COMMENT '对账单号：RC+yyyyMMdd+6 位序号',
    `channel`        VARCHAR(16)    NOT NULL COMMENT '支付渠道：mock/wechat/alipay',
    `recon_date`     DATE           NOT NULL COMMENT '账期日（按 pay_time 归集）',
    `source`         TINYINT        NOT NULL DEFAULT 1 COMMENT '账单来源：1 模拟生成 2 CSV 导入',
    `local_count`    INT            NOT NULL DEFAULT 0 COMMENT '库内成功支付单笔数（快照）',
    `local_amount`   DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '库内成功支付金额之和（快照）',
    `channel_count`  INT            NOT NULL DEFAULT 0 COMMENT '渠道账单笔数（快照）',
    `channel_amount` DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '渠道账单金额之和（快照）',
    `matched_count`  INT            NOT NULL DEFAULT 0 COMMENT '两边都有且金额一致笔数',
    `diff_count`     INT            NOT NULL DEFAULT 0 COMMENT '差异笔数 = 并集 - 一致',
    `diff_amount`    DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '差异金额绝对值之和',
    `status`         TINYINT        NOT NULL DEFAULT 0 COMMENT '0 待处理 1 已平账 2 已处理完 9 已作废',
    `operated_by`    VARCHAR(64)    DEFAULT NULL COMMENT '对账执行人',
    `operated_at`    DATETIME       DEFAULT NULL COMMENT '对账执行时间',
    `voided_by`      VARCHAR(64)    DEFAULT NULL COMMENT '作废人',
    `voided_at`      DATETIME       DEFAULT NULL COMMENT '作废时间',
    `remark`         VARCHAR(200)   DEFAULT NULL COMMENT '备注',
    `tenant_id`      BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`        TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_recon_date` (`tenant_id`, `recon_date`),
    KEY `idx_recon_channel` (`tenant_id`, `channel`, `recon_date`),
    KEY `idx_recon_status` (`tenant_id`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '支付对账批次';

-- 差异明细：一笔差异一行，status 只由管理端处理动作推进，批次汇总不跟着变（快照语义）
CREATE TABLE IF NOT EXISTS `oms_recon_diff`
(
    `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `batch_id`         BIGINT        NOT NULL COMMENT '所属对账批次ID',
    `diff_type`        TINYINT       NOT NULL COMMENT '1 渠道独有 2 库内独有 3 金额不符',
    `pay_no`           VARCHAR(32)   DEFAULT NULL COMMENT '库内支付单号（渠道独有时为空）',
    `order_no`         VARCHAR(32)   DEFAULT NULL COMMENT '订单号（渠道独有时为空）',
    `channel_trade_no` VARCHAR(64)   DEFAULT NULL COMMENT '渠道流水号（库内独有时为空）',
    `local_amount`     DECIMAL(10, 2) NOT NULL DEFAULT 0.00 COMMENT '库内金额（缺失侧记 0）',
    `channel_amount`   DECIMAL(10, 2) NOT NULL DEFAULT 0.00 COMMENT '渠道金额（缺失侧记 0）',
    `diff_amount`      DECIMAL(10, 2) NOT NULL DEFAULT 0.00 COMMENT '差额 = 渠道 - 库内（带符号）',
    `status`           TINYINT       NOT NULL DEFAULT 0 COMMENT '0 待处理 1 已处理 2 已忽略',
    `handled_by`       VARCHAR(64)   DEFAULT NULL COMMENT '处理人',
    `handled_at`       DATETIME      DEFAULT NULL COMMENT '处理时间',
    `remark`           VARCHAR(200)  DEFAULT NULL COMMENT '处理备注',
    `tenant_id`        BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_recon_diff_batch` (`batch_id`),
    KEY `idx_recon_diff_type` (`batch_id`, `diff_type`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '支付对账差异明细';
