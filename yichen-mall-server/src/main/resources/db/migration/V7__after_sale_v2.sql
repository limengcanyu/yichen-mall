-- 售后 v2：单品退款与退货物流（M12-1）
--
-- 1) 订单新增 refunded_amount：在「申请」时按金额占用（条件累加，超上限即失败），
--    拒绝/撤销时释放。用它而不是实时 SUM(oms_refund.amount) 判上限，
--    是因为并发两次申请会各自读到旧值、重复退同一笔钱。
-- 2) 退款单新增类型、件数与退货物流字段；状态码只追加 4/5，不动 0~3。
-- 3) 新增 oms_refund_item：一张退款单对多条订单明细，一行一个 SKU + 退款数量。
ALTER TABLE oms_order
    ADD COLUMN refunded_amount DECIMAL(10, 2) NOT NULL DEFAULT 0
        COMMENT '已占用退款金额（含进行中售后单，拒绝/撤销时释放）' AFTER pay_amount;

ALTER TABLE oms_refund
    MODIFY COLUMN status TINYINT NOT NULL DEFAULT 0
        COMMENT '0待审核 1已退款 2已拒绝 3已撤销 4待买家退货 5待商家收货',
    MODIFY COLUMN amount DECIMAL(12, 2) NOT NULL
        COMMENT '本次售后金额（明细单价×数量求和；整单退款时等于订单实付）',
    ADD COLUMN refund_type TINYINT NOT NULL DEFAULT 1 COMMENT '1仅退款 2退货退款' AFTER user_id,
    ADD COLUMN item_count INT NOT NULL DEFAULT 0 COMMENT '明细行数' AFTER refund_type,
    ADD COLUMN quantity_total INT NOT NULL DEFAULT 0 COMMENT '退款件数' AFTER item_count,
    ADD COLUMN return_company VARCHAR(64) DEFAULT NULL COMMENT '退货物流公司' AFTER refund_time,
    ADD COLUMN return_tracking_no VARCHAR(64) DEFAULT NULL COMMENT '退货运单号' AFTER return_company,
    ADD COLUMN return_time DATETIME DEFAULT NULL COMMENT '买家填写退货物流时间' AFTER return_tracking_no,
    ADD COLUMN receive_time DATETIME DEFAULT NULL COMMENT '商家确认收货时间' AFTER return_time,
    ADD COLUMN receive_operator VARCHAR(64) DEFAULT NULL COMMENT '收货确认人' AFTER receive_time;

CREATE TABLE oms_refund_item
(
    id            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id     BIGINT        NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    refund_id     BIGINT        NOT NULL COMMENT '退款单 ID',
    order_item_id BIGINT        NOT NULL COMMENT '订单明细 ID',
    sku_id        BIGINT        NOT NULL COMMENT 'SKU ID',
    spu_id        BIGINT        NOT NULL COMMENT 'SPU ID',
    sku_name      VARCHAR(128)  NOT NULL COMMENT '下单时 SKU 名称快照',
    sku_price     DECIMAL(10, 2) NOT NULL COMMENT '成交单价快照',
    quantity      INT           NOT NULL COMMENT '本次退款数量',
    amount        DECIMAL(10, 2) NOT NULL COMMENT '本行退款金额 = 单价 × 数量',
    created_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_refund_item (refund_id, order_item_id),
    KEY idx_refund_item_order_item (order_item_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='退款单明细';
