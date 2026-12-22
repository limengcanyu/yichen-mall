-- M35 积分兑换优惠券：兑换配置表 + 券记录来源快照。
-- 同一张券模板只允许一条有效配置，唯一性由 Service 校验（与 M30 同款取舍：不建带 deleted 的唯一键）。
-- 不预置配置：升级不改变存量行为，兑换位由运营在管理端自行开启。

CREATE TABLE mkt_point_exchange (
  id         BIGINT      NOT NULL AUTO_INCREMENT,
  tenant_id  BIGINT      NOT NULL DEFAULT 0,
  coupon_id  BIGINT      NOT NULL COMMENT '关联 mkt_coupon.id',
  points     INT         NOT NULL COMMENT '兑换所需积分（可用积分，不含冻结）',
  sort_no    INT         NOT NULL DEFAULT 10,
  enabled    TINYINT     NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted    TINYINT     NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_point_exchange_sort (tenant_id, enabled, sort_no, id),
  KEY idx_point_exchange_coupon (tenant_id, coupon_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='积分兑换优惠券配置';

ALTER TABLE mkt_user_coupon
  ADD COLUMN source          TINYINT NOT NULL DEFAULT 1 COMMENT '1 领取 2 积分兑换' AFTER status,
  ADD COLUMN exchange_points INT     NOT NULL DEFAULT 0 COMMENT '兑换消耗积分快照（source=2）' AFTER source;
