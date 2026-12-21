-- M29 运费与包邮规则：单店一条生效规则 + 订单运费快照
CREATE TABLE mkt_freight_rule (
  id             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id      BIGINT        NOT NULL DEFAULT 0 COMMENT '租户 ID',
  name           VARCHAR(32)   NOT NULL COMMENT '规则名称（仅后台可见）',
  free_threshold DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '满额包邮门槛（元），0 表示永久包邮',
  base_fee       DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '未达门槛时收取的运费（元），0 表示免运费',
  sort_no        INT           NOT NULL DEFAULT 10 COMMENT '排序，越小越优先生效',
  enabled        TINYINT       NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  deleted        TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_freight_rule_name (tenant_id, name, deleted),
  KEY idx_freight_rule_enabled (enabled, deleted, sort_no)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='运费规则（单店取 sort_no 最小的启用行）';

-- 默认「免运费」：新装/历史环境不会因为升级突然加价，也不会让既有回归的实付金额变化。
-- 运营要收运费，在管理端「运费规则」把基础运费改成 8 元（满 99 包邮）保存即可。
INSERT INTO mkt_freight_rule (tenant_id, name, free_threshold, base_fee, sort_no) VALUES
  (0, '默认运费', 99.00, 0.00, 10);

ALTER TABLE oms_order
  ADD COLUMN freight_amount DECIMAL(10,2) NOT NULL DEFAULT 0
    COMMENT '运费（下单快照，改规则不影响历史单）' AFTER coupon_amount,
  ADD COLUMN refunded_freight DECIMAL(10,2) NOT NULL DEFAULT 0
    COMMENT '已退运费：整单退款时一次性写入，不占售后额度' AFTER refunded_amount;
