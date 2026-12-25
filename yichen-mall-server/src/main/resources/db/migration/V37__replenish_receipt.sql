-- M56：采购到货回填
--
-- 补货单走到「已下单」后，货到了要能登记：登记的每一件真入库（pms_sku.stock += n）、
-- 写 pms_stock_log(change_type=8 采购入库)、留一张到货单痕。支持多次部分到货。
--
-- 与 M55 的分界：补货单本身仍不改库存（意向单），只有到货登记写库存，且只加不减。
-- 不建「带 deleted 的唯一键」（同 M30/M31/M49/M51/M54/M55 的坑）：到货单号唯一性由
-- ReplenishReceiptService 现查撞号顺延。

ALTER TABLE `pms_replenish_order`
    MODIFY COLUMN `status` TINYINT NOT NULL DEFAULT 0 COMMENT '0 待下单 1 已下单 2 已取消 3 部分到货 4 已到货',
    ADD COLUMN `arrived_qty` INT NOT NULL DEFAULT 0 COMMENT '累计已到件数（Σ 明细到货）' AFTER `status`,
    ADD COLUMN `received_at` DATETIME DEFAULT NULL COMMENT '首次全部到齐的时间' AFTER `arrived_qty`;

ALTER TABLE `pms_replenish_order_item`
    ADD COLUMN `arrived_qty` INT NOT NULL DEFAULT 0 COMMENT '该行累计已到件数（<= suggest_qty）' AFTER `suggest_qty`;

CREATE TABLE IF NOT EXISTS `pms_replenish_receipt`
(
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `receipt_no`   VARCHAR(32)  NOT NULL COMMENT '到货单号：RR+yyyyMMdd+6 位序号',
    `order_id`     BIGINT       NOT NULL COMMENT '所属补货单ID',
    `replenish_no` VARCHAR(32)  NOT NULL COMMENT '补货单号（快照）',
    `arrived_qty`  INT          NOT NULL DEFAULT 0 COMMENT '本次到货件数（Σ 明细）',
    `remark`       VARCHAR(200) DEFAULT NULL COMMENT '备注',
    `created_by`   VARCHAR(64)  DEFAULT NULL COMMENT '登记人',
    `tenant_id`    BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_replenish_receipt_order` (`order_id`),
    KEY `idx_replenish_receipt_no` (`tenant_id`, `receipt_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '补货到货单';

CREATE TABLE IF NOT EXISTS `pms_replenish_receipt_item`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `receipt_id`    BIGINT       NOT NULL COMMENT '到货单ID',
    `order_item_id` BIGINT       NOT NULL COMMENT '补货明细行ID',
    `sku_id`        BIGINT       NOT NULL COMMENT 'SKU ID',
    `sku_no`        VARCHAR(32)  DEFAULT NULL COMMENT 'SKU 编码（快照）',
    `sku_name`      VARCHAR(128) NOT NULL COMMENT 'SKU 名称（快照）',
    `arrived_qty`   INT          NOT NULL DEFAULT 0 COMMENT '本次该行到货件数',
    `tenant_id`     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_replenish_receipt_item_receipt` (`receipt_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '补货到货明细';
