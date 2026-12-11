SET NAMES utf8mb4;

-- 易宸商城 · M2 交易域表结构（在 01_schema.sql 之后执行）
USE yichen_mall;

-- SKU 增加锁定库存（下单锁定 → 支付确认扣减 → 取消/超时回补）
ALTER TABLE `pms_sku`
    ADD COLUMN `locked_stock` INT NOT NULL DEFAULT 0 COMMENT '锁定库存' AFTER `stock`;

-- 订单主表
CREATE TABLE IF NOT EXISTS `oms_order` (
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_no`     VARCHAR(32)   NOT NULL COMMENT '订单号',
    `user_id`      BIGINT        NOT NULL COMMENT '下单用户ID',
    `total_amount` DECIMAL(10,2) NOT NULL COMMENT '订单总额',
    `pay_amount`   DECIMAL(10,2) NOT NULL COMMENT '实付金额',
    `receiver_name`    VARCHAR(32)  DEFAULT NULL COMMENT '收货人快照',
    `receiver_phone`   VARCHAR(20)  DEFAULT NULL COMMENT '收货电话快照',
    `receiver_address` VARCHAR(255) DEFAULT NULL COMMENT '收货地址快照',
    `status`       TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0待支付 1已支付 2已发货 3已完成 4已取消',
    `remark`       VARCHAR(256)  DEFAULT NULL COMMENT '订单备注',
    `pay_time`     DATETIME      DEFAULT NULL COMMENT '支付时间',
    `cancel_time`  DATETIME      DEFAULT NULL COMMENT '取消时间',
    `tenant_id`    BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_no` (`order_no`),
    KEY `idx_user_status` (`user_id`, `status`)
) ENGINE = InnoDB COMMENT = '订单主表';

-- 订单明细
CREATE TABLE IF NOT EXISTS `oms_order_item` (
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_id`     BIGINT        NOT NULL COMMENT '订单ID',
    `sku_id`       BIGINT        NOT NULL COMMENT 'SKU ID',
    `spu_id`       BIGINT        NOT NULL COMMENT 'SPU ID',
    `sku_name`     VARCHAR(128)  NOT NULL COMMENT 'SKU 名称快照',
    `sku_price`    DECIMAL(10,2) NOT NULL COMMENT '成交单价快照',
    `quantity`     INT           NOT NULL COMMENT '购买数量',
    `total_amount` DECIMAL(10,2) NOT NULL COMMENT '小计金额',
    `tenant_id`    BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`      TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_order` (`order_id`)
) ENGINE = InnoDB COMMENT = '订单明细';
