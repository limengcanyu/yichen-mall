-- M18：换规格补收差价
-- 目标 SKU 比订单成交价贵时，买家先补款，商家再补发。
-- diff_direction 表达方向：M17 存量行都是退差价，默认 1，无需回填业务值。
ALTER TABLE `oms_refund`
    ADD COLUMN `diff_direction` TINYINT NOT NULL DEFAULT 1
        COMMENT '差价方向：1 退差价（M17）/ 2 补收差价（M18）'
        AFTER `diff_amount`,
    ADD COLUMN `diff_pay_time` DATETIME DEFAULT NULL COMMENT '补款到账时间（支付成功或线下确认）'
        AFTER `diff_refund_time`;

-- 补款单：独立于 oms_pay_record，避免把订单支付状态机与库存扣减卷进售后
CREATE TABLE `oms_refund_pay` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT,
    `pay_no`        VARCHAR(64)   NOT NULL COMMENT '补款单号（{refundNo}P）',
    `refund_id`     BIGINT        NOT NULL,
    `refund_no`     VARCHAR(64)   NOT NULL,
    `order_id`      BIGINT        NOT NULL,
    `order_no`      VARCHAR(64)   NOT NULL,
    `user_id`       BIGINT        NOT NULL,
    `channel`       VARCHAR(16)   NOT NULL COMMENT 'mock/wechat/alipay/offline',
    `amount`        DECIMAL(10, 2) NOT NULL,
    `status`        TINYINT       NOT NULL DEFAULT 0 COMMENT '0 待支付 / 1 已支付 / 2 已关闭',
    `payer_note`    VARCHAR(200)  DEFAULT NULL COMMENT '线下收款备注',
    `pay_time`      DATETIME      DEFAULT NULL,
    `callback_body` TEXT          DEFAULT NULL,
    `tenant_id`     BIGINT        NOT NULL DEFAULT 0,
    `deleted`       TINYINT       NOT NULL DEFAULT 0,
    `created_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_refund_pay_no` (`pay_no`),
    KEY `idx_refund_pay_refund` (`refund_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='换货补款单';
