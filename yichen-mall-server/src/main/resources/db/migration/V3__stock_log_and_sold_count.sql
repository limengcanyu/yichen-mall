-- 库存流水 + 商品销量
-- sold_count：支付成功时按 SPU 累加，取消不回退（口径 = 已付款件数）
ALTER TABLE pms_spu
    ADD COLUMN sold_count INT NOT NULL DEFAULT 0 COMMENT '累计销量（支付成功累加）' AFTER comment_count;

CREATE TABLE pms_stock_log
(
    id                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id           BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    sku_id              BIGINT       NOT NULL COMMENT 'SKU ID',
    spu_id              BIGINT       DEFAULT NULL COMMENT 'SPU ID',
    change_type         TINYINT      NOT NULL COMMENT '1 下单锁定 2 支付扣减 3 取消回补 4 人工调整',
    change_qty          INT          NOT NULL COMMENT '可用库存增量（有符号）',
    locked_qty          INT          NOT NULL DEFAULT 0 COMMENT '锁定库存增量（有符号）',
    stock_after         INT          DEFAULT NULL COMMENT '变更后可用库存',
    locked_stock_after  INT          DEFAULT NULL COMMENT '变更后锁定库存',
    order_no            VARCHAR(32)  DEFAULT NULL COMMENT '关联订单号',
    operator            VARCHAR(64)  DEFAULT NULL COMMENT '操作人：userId / system:timeout / 管理员',
    remark              VARCHAR(200) DEFAULT NULL COMMENT '备注',
    created_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted             TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_stock_log_sku (sku_id, id),
    KEY idx_stock_log_order (order_no)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='库存流水';
