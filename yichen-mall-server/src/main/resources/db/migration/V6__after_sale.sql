-- 售后与退款最小闭环（M11-1）
--
-- 范围：整单退款（金额恒等于订单 pay_amount），买家申请 → 商家审核 → 退款到账。
-- 不做：单品/部分金额退款、退货物流、换货、售后期限（均留 v2）。
--
-- 退款流水直接落本表（refund_no / channel / channel_refund_no / refund_time），
-- 不写 oms_pay_record：支付记录表达「钱进来」，退款记录表达「钱出去」，
-- 两者混表会让支付回调链路的幂等与对账口径变复杂。
--
-- 订单可用状态（PAID/SHIPPED/COMPLETED）在迁移时不需要改数据：
-- 存量订单状态仍是 0~4，新状态 5（退款中）/6（已退款）由业务写入。
CREATE TABLE oms_refund
(
    id                  BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id           BIGINT        NOT NULL DEFAULT 0 COMMENT '租户 ID（0=平台自营）',
    refund_no           VARCHAR(32)   NOT NULL COMMENT '退款单号',
    order_id            BIGINT        NOT NULL COMMENT '订单 ID',
    order_no            VARCHAR(32)   NOT NULL COMMENT '订单号（冗余，客服按号查）',
    user_id             BIGINT        NOT NULL COMMENT '申请人 userId（游客为负数）',
    amount              DECIMAL(12, 2) NOT NULL COMMENT '退款金额，服务端取订单 pay_amount',
    reason              VARCHAR(100)  NOT NULL COMMENT '退款原因',
    description         VARCHAR(500)  DEFAULT NULL COMMENT '补充说明',
    status              TINYINT       NOT NULL DEFAULT 0 COMMENT '0 待审核 1 已退款 2 已拒绝 3 已撤销',
    order_status_before TINYINT       NOT NULL COMMENT '申请时订单状态，拒绝/撤销时回退目标',
    reject_reason       VARCHAR(255)  DEFAULT NULL COMMENT '拒绝理由',
    channel             VARCHAR(16)   DEFAULT NULL COMMENT '退款渠道：mock/wechat/alipay',
    channel_refund_no   VARCHAR(64)   DEFAULT NULL COMMENT '渠道退款单号',
    apply_time          DATETIME      NOT NULL COMMENT '申请时间',
    audit_time          DATETIME      DEFAULT NULL COMMENT '审核时间',
    refund_time         DATETIME      DEFAULT NULL COMMENT '退款到账时间',
    operator            VARCHAR(64)   DEFAULT NULL COMMENT '审核人',
    created_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted             TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_refund_no (refund_no),
    KEY idx_refund_order (order_id),
    KEY idx_refund_user_status (user_id, status, id),
    KEY idx_refund_status_id (status, id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='退款单';

-- 库存流水新增「退款回补」类型说明同步到列注释（取值 5，由 Java 侧 StockLogType 写入）
ALTER TABLE pms_stock_log
    MODIFY COLUMN change_type TINYINT NOT NULL COMMENT '1 下单锁定 2 支付扣减 3 取消回补 4 人工调整 5 退款回补';
