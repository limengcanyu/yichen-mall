-- M51：店铺结算对账
--
-- 一期只做「按闭开区间 + 一个佣金率」生成一张结算单快照：gmv、退款、净额、佣金、应结。
-- 单子生成后金额不再变（快照语义），只能确认或作废，不能改数——这正是结算的意义。
--
-- 不建「带 deleted 的唯一键」（同 M30/M31/M49 的坑）：(tenant_id, period_start, period_end)
-- 若做唯一键，作废后重新生成同一区间就会撞键；唯一性由 SettlementService 现查
-- 「同租户非作废且区间相交」拒绝，并报出冲突单号。
CREATE TABLE IF NOT EXISTS `mkt_settlement`
(
    `id`                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `settle_no`         VARCHAR(32)   NOT NULL COMMENT '结算单号：ST+yyyyMMdd+6 位序号',
    `period_start`      DATE          NOT NULL COMMENT '结算区间开始（含）',
    `period_end`        DATE          NOT NULL COMMENT '结算区间结束（不含，存的是最后一天的次日）',
    `order_count`       INT           NOT NULL DEFAULT 0 COMMENT '区间内已付款订单数（快照）',
    `gmv`               DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内实付金额之和（按 pay_time 归集）',
    `refund_count`      INT           NOT NULL DEFAULT 0 COMMENT '区间内已完成退款单数（快照）',
    `refund_amount`     DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '区间内已退款金额之和（按 refund_time 归集）',
    `net_gmv`           DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '净 GMV = max(gmv - refund_amount, 0)',
    `commission_rate`   DECIMAL(6, 4) NOT NULL DEFAULT 0.0000 COMMENT '佣金率快照（0.0000 ~ 0.9999）',
    `commission_amount` DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '佣金 = net_gmv × commission_rate',
    `settle_amount`     DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '应结金额 = net_gmv - commission_amount',
    `status`            TINYINT       NOT NULL DEFAULT 0 COMMENT '0 待确认 1 已确认 2 已作废',
    `settled_by`        VARCHAR(64)   DEFAULT NULL COMMENT '确认人或作废操作人',
    `settled_at`        DATETIME      DEFAULT NULL COMMENT '确认或作废时间',
    `remark`            VARCHAR(200)  DEFAULT NULL COMMENT '备注',
    `tenant_id`         BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_settlement_period` (`tenant_id`, `period_start`),
    KEY `idx_settlement_status` (`tenant_id`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '店铺结算单';
