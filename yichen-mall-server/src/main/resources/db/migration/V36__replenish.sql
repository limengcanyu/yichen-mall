-- M55：库存预警与补货建议
--
-- 三张表：补货参数（一 SKU 一条）、补货单（快照）、补货单明细（快照）。
-- 补货单只记录「采购意向」，绝不改写 pms_sku.stock —— 库存的唯一写路径仍是
-- SkuStockService.adjust（并写 pms_stock_log），避免两个地方都能改库存。
--
-- 不建「带 deleted 的唯一键」（同 M30/M31/M49/M51/M54 的坑）：一 SKU 一条规则
-- 与「同 SKU 同时只有一张待下单补货单」都由 ReplenishService 现查保证。
CREATE TABLE IF NOT EXISTS `pms_replenish_rule`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `sku_id`        BIGINT       NOT NULL COMMENT 'SKU ID',
    `safety_stock`  INT          NOT NULL DEFAULT 5 COMMENT '安全库存（>=0）',
    `cover_days`    INT          NOT NULL DEFAULT 15 COMMENT '补货覆盖天数（1~90）',
    `min_order_qty` INT          NOT NULL DEFAULT 1 COMMENT '起订量（1~9999），建议量按它向上取整',
    `enabled`       TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
    `remark`        VARCHAR(200) DEFAULT NULL COMMENT '备注',
    `tenant_id`     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_replenish_rule_sku` (`tenant_id`, `sku_id`),
    KEY `idx_replenish_rule_enabled` (`tenant_id`, `enabled`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = 'SKU 补货参数';

CREATE TABLE IF NOT EXISTS `pms_replenish_order`
(
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `replenish_no` VARCHAR(32)  NOT NULL COMMENT '补货单号：RP+yyyyMMdd+6 位序号',
    `item_count`   INT          NOT NULL DEFAULT 0 COMMENT '明细行数（快照）',
    `total_qty`    INT          NOT NULL DEFAULT 0 COMMENT '建议补货总量（快照）',
    `status`       TINYINT      NOT NULL DEFAULT 0 COMMENT '0 待下单 1 已下单 2 已取消',
    `sales_days`   INT          NOT NULL DEFAULT 30 COMMENT '生成时使用的销售窗口（快照）',
    `created_by`   VARCHAR(64)  DEFAULT NULL COMMENT '生成人',
    `ordered_by`   VARCHAR(64)  DEFAULT NULL COMMENT '标记已下单的人',
    `ordered_at`   DATETIME     DEFAULT NULL COMMENT '标记已下单的时间',
    `remark`       VARCHAR(200) DEFAULT NULL COMMENT '备注',
    `tenant_id`    BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_replenish_order_status` (`tenant_id`, `status`),
    KEY `idx_replenish_order_no` (`tenant_id`, `replenish_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '补货单';

CREATE TABLE IF NOT EXISTS `pms_replenish_order_item`
(
    `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_id`        BIGINT        NOT NULL COMMENT '补货单ID',
    `sku_id`          BIGINT        NOT NULL COMMENT 'SKU ID',
    `sku_no`          VARCHAR(32)   DEFAULT NULL COMMENT 'SKU 编码（快照）',
    `sku_name`        VARCHAR(128)  NOT NULL COMMENT 'SKU 名称（快照）',
    `spu_name`        VARCHAR(128)  DEFAULT NULL COMMENT '商品名称（快照）',
    `available_stock` INT           NOT NULL DEFAULT 0 COMMENT '生成时可售 = stock - locked_stock（快照）',
    `daily_sales`     DECIMAL(10, 2) NOT NULL DEFAULT 0.00 COMMENT '日均销量（快照）',
    `cover_days`      INT           NOT NULL DEFAULT 15 COMMENT '覆盖天数（快照）',
    `safety_stock`    INT           NOT NULL DEFAULT 5 COMMENT '安全库存（快照）',
    `min_order_qty`   INT           NOT NULL DEFAULT 1 COMMENT '起订量（快照）',
    `suggest_qty`     INT           NOT NULL DEFAULT 0 COMMENT '建议补货量（已按起订量取整，快照）',
    `tenant_id`       BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_replenish_item_order` (`order_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '补货单明细（快照）';
