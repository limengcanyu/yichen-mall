-- M81 销项发票红冲（退款后把已开的票冲掉，v0.78.0）
--
-- 单表：一张红冲单 = 一次红冲登记（金额 + 红字发票号 + 日期 + 原因）。
-- 为什么不给 oms_order_invoice 加一列：部分退款可以多次发生，多次部分红冲需要可审计的明细行，
-- 累计额由 SUM 现算（同 M59 到货明细行的额度做法），不在主表落冗余列。
-- 不建带 deleted 的唯一键（同 M30/M31/M49/M74/M75/M76/M77/M78）：
-- 「单号同日唯一」由 Service 现查，逻辑删两次同号会撞键。

CREATE TABLE IF NOT EXISTS `oms_order_invoice_red`
(
    `id`             BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `red_no`         VARCHAR(32)    NOT NULL COMMENT '红冲单号 RC+yyyyMMdd+6 位',
    `invoice_id`     BIGINT         NOT NULL COMMENT '关联 oms_order_invoice.id',
    `order_id`       BIGINT         NOT NULL COMMENT '订单 ID（快照，避免红冲还要回查发票）',
    `order_no`       VARCHAR(32)    NOT NULL COMMENT '订单号快照',
    `invoice_no`     VARCHAR(64)             DEFAULT NULL COMMENT '被冲蓝票号快照',
    `amount`         DECIMAL(14, 2) NOT NULL COMMENT '本次红冲金额（价税合计，不含税拆分不做）',
    `red_invoice_no` VARCHAR(64)    NOT NULL COMMENT '红字发票号（税控系统出具）',
    `red_date`       DATE           NOT NULL COMMENT '红冲日期（不晚于今天）',
    `reason`         VARCHAR(100)   NOT NULL COMMENT '红冲原因（2~100 字）',
    `created_by`     VARCHAR(32)             DEFAULT NULL COMMENT '登记人（管理端账号）',
    `tenant_id`      BIGINT         NOT NULL DEFAULT 0,
    `created_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`        TINYINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_invoice_red_invoice` (`tenant_id`, `invoice_id`, `created_at`),
    KEY `idx_invoice_red_no` (`tenant_id`, `red_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '销项发票红冲登记（M81）';
