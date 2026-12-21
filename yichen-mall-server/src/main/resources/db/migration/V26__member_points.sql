-- M32 会员等级与积分：等级模板 + 积分账户 + 积分流水 + 订单积分快照
CREATE TABLE ums_member_level (
  id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID',
  code        VARCHAR(32)  NOT NULL COMMENT '等级编码（保存转大写，唯一性由 Service 校验）',
  name        VARCHAR(32)  NOT NULL COMMENT '等级名称',
  growth_min  BIGINT       NOT NULL DEFAULT 0 COMMENT '达到该等级所需的最小成长值',
  point_rate  DECIMAL(4,2) NOT NULL DEFAULT 1.00 COMMENT '积分倍率：1 元实付获得多少积分',
  sort_no     INT          NOT NULL DEFAULT 10 COMMENT '排序，越小越优先',
  enabled     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  deleted     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_member_level_sort (tenant_id, enabled, sort_no, id)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会员等级模板（等级按成长值现算，不落会员表）';

-- 积分账户：一人一行，首次产生积分时惰性创建
CREATE TABLE ums_point_account (
  id            BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id     BIGINT   NOT NULL DEFAULT 0 COMMENT '租户 ID',
  member_id     BIGINT   NOT NULL COMMENT '会员 ID（即订单 user_id）',
  points        BIGINT   NOT NULL DEFAULT 0 COMMENT '积分余额',
  locked_points BIGINT   NOT NULL DEFAULT 0 COMMENT '下单冻结积分（支付后转扣减，取消释放）',
  growth        BIGINT   NOT NULL DEFAULT 0 COMMENT '成长值（1 元实付 = 1，退款回扣）',
  deleted       TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_point_account_member (member_id)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会员积分账户';

-- 积分流水：所有加减都要落一条，balance_after 为变动后余额
CREATE TABLE ums_point_log (
  id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID',
  member_id     BIGINT       NOT NULL COMMENT '会员 ID',
  type          TINYINT      NOT NULL COMMENT '1 获取 2 抵扣 3 退回 4 扣回',
  points        BIGINT       NOT NULL COMMENT '变动积分（带符号）',
  balance_after BIGINT       NOT NULL COMMENT '变动后余额',
  order_no      VARCHAR(32)  DEFAULT NULL COMMENT '关联订单号',
  remark        VARCHAR(100) DEFAULT NULL COMMENT '说明（等级名/倍率等）',
  deleted       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_point_log_member (tenant_id, member_id, id),
  KEY idx_point_log_order (tenant_id, order_no)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会员积分流水';

-- 默认 4 档等级：升级后人人 0 成长值即「普通会员」，行为与 v0.24.0 完全一致
INSERT INTO ums_member_level (tenant_id, code, name, growth_min, point_rate, sort_no, enabled) VALUES
  (0, 'NORMAL',  '普通会员', 0,     1.00, 10, 1),
  (0, 'SILVER',  '银卡会员', 1000,  1.20, 20, 1),
  (0, 'GOLD',    '金卡会员', 5000,  1.50, 30, 1),
  (0, 'DIAMOND', '钻石会员', 20000, 2.00, 40, 1);

ALTER TABLE oms_order
  ADD COLUMN points_used   INT           NOT NULL DEFAULT 0 COMMENT '本单使用的积分数量（100 的整数倍）' AFTER coupon_amount,
  ADD COLUMN points_amount DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT '积分抵扣金额（points_used / 100）' AFTER points_used,
  ADD COLUMN earned_points INT           NOT NULL DEFAULT 0 COMMENT '本单获得的积分（支付成功时写入）' AFTER points_amount;
