SET NAMES utf8mb4;

-- 易宸 M3：支付域表结构
USE yichen_mall;

-- 支付记录表：一次支付请求一条记录
CREATE TABLE IF NOT EXISTS oms_pay_record (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    pay_no        VARCHAR(32)    NOT NULL COMMENT '支付单号',
    order_id      BIGINT         NOT NULL COMMENT '订单ID',
    order_no      VARCHAR(32)    NOT NULL COMMENT '订单号',
    user_id       BIGINT         NOT NULL COMMENT '支付用户',
    channel       VARCHAR(16)    NOT NULL COMMENT '支付渠道：mock/wechat/alipay',
    amount        DECIMAL(10, 2) NOT NULL COMMENT '支付金额',
    status        TINYINT        NOT NULL DEFAULT 0 COMMENT '0待支付 1成功 2失败 3已关闭',
    pay_time      DATETIME       NULL COMMENT '支付成功时间',
    callback_body VARCHAR(512)   NULL COMMENT '渠道回调报文（排查用）',
    tenant_id     BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID（多租户预留）',
    created_at    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted       TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    UNIQUE KEY uk_pay_no (pay_no),
    KEY idx_order_id (order_id),
    KEY idx_user_id (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '支付记录表';
