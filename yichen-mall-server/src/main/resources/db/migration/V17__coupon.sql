-- M22 优惠券：券模板、用户领取记录、订单优惠字段。
-- 每人每模板限领 1 张，由 uk_user_coupon 唯一索引在并发下兜底。

CREATE TABLE mkt_coupon (
  id              BIGINT        NOT NULL AUTO_INCREMENT,
  tenant_id       BIGINT        NOT NULL DEFAULT 0,
  name            VARCHAR(64)   NOT NULL COMMENT '券名称',
  type            TINYINT       NOT NULL COMMENT '1 满减 2 折扣',
  threshold_amount DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '使用门槛（商品总额），0 表示无门槛',
  discount_amount DECIMAL(10,2) NULL COMMENT '满减金额（type=1）',
  discount_rate   DECIMAL(4,2)  NULL COMMENT '折扣率（type=2），0.85 = 85 折',
  discount_cap    DECIMAL(10,2) NULL COMMENT '折扣券最高减免，空表示不封顶',
  total_count     INT           NOT NULL COMMENT '发放总量',
  issued_count    INT           NOT NULL DEFAULT 0 COMMENT '已领取数',
  per_user_limit  INT           NOT NULL DEFAULT 1 COMMENT '每人限领（本期固定 1）',
  start_time      DATETIME      NOT NULL COMMENT '有效期开始',
  end_time        DATETIME      NOT NULL COMMENT '有效期结束',
  status          TINYINT       NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用（停用不影响已领取的券使用）',
  created_at      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted         TINYINT       NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_status_time (status, start_time, end_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='优惠券模板';

CREATE TABLE mkt_user_coupon (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  tenant_id   BIGINT      NOT NULL DEFAULT 0,
  coupon_id   BIGINT      NOT NULL,
  user_id     BIGINT      NOT NULL,
  status      TINYINT     NOT NULL DEFAULT 0 COMMENT '0 未使用 1 已使用 2 已过期',
  order_id    BIGINT      NULL COMMENT '使用该券的订单',
  expire_at   DATETIME    NOT NULL COMMENT '领取时固化的到期时间',
  received_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  used_at     DATETIME    NULL,
  created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted     TINYINT     NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_coupon (user_id, coupon_id),
  KEY idx_user_status (user_id, status),
  KEY idx_order (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户领取的优惠券';

ALTER TABLE oms_order
  ADD COLUMN coupon_id      BIGINT        NULL COMMENT '使用的券模板 ID' AFTER refunded_amount,
  ADD COLUMN user_coupon_id BIGINT        NULL COMMENT '使用的领取记录 ID' AFTER coupon_id,
  ADD COLUMN coupon_amount  DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '优惠金额，pay_amount = total_amount - coupon_amount' AFTER user_coupon_id;
