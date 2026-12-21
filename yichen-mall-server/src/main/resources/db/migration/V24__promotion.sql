-- M30 满减促销活动：活动 + 阶梯档位 + 订单活动快照
CREATE TABLE mkt_promotion (
  id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id   BIGINT      NOT NULL DEFAULT 0 COMMENT '租户 ID',
  name        VARCHAR(32) NOT NULL COMMENT '活动名称（下单快照会存一份）',
  start_time  DATETIME    NOT NULL COMMENT '开始时间（含）',
  end_time    DATETIME    NOT NULL COMMENT '结束时间（不含）',
  enabled     TINYINT     NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  sort_no     INT         NOT NULL DEFAULT 10 COMMENT '排序，越小越优先（减免额相同时用它兜底）',
  deleted     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_promotion_active (tenant_id, enabled, start_time, end_time),
  KEY idx_promotion_sort (tenant_id, sort_no, id)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='满减活动（单店，一单最多命中一条活动的一档）';

CREATE TABLE mkt_promotion_tier (
  id               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id        BIGINT        NOT NULL DEFAULT 0 COMMENT '租户 ID',
  promotion_id     BIGINT        NOT NULL COMMENT '所属活动',
  threshold_amount DECIMAL(10,2) NOT NULL COMMENT '档位门槛（商品额满该值命中）',
  discount_amount  DECIMAL(10,2) NOT NULL COMMENT '减免额（元）',
  sort_no          INT           NOT NULL DEFAULT 10 COMMENT '档位排序，编辑时整组覆盖',
  deleted          TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_tier_promotion (tenant_id, promotion_id, deleted)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='满减活动档位（1~5 档，门槛不可重复）';

-- 演示活动默认停用：升级后所有既有订单实付金额不变，运营在管理端打开才有优惠。
INSERT INTO mkt_promotion (tenant_id, name, start_time, end_time, enabled, sort_no) VALUES
  (0, '演示满减', '2026-01-01 00:00:00', '2099-12-31 23:59:59', 0, 10);

-- 新表自增从 1 起，上面那条活动就是 id=1
INSERT INTO mkt_promotion_tier (tenant_id, promotion_id, threshold_amount, discount_amount, sort_no) VALUES
  (0, 1, 200.00, 30.00, 10),
  (0, 1, 500.00, 80.00, 20);

ALTER TABLE oms_order
  ADD COLUMN promotion_id BIGINT NULL COMMENT '命中的活动 ID（未命中为空）' AFTER freight_amount,
  ADD COLUMN promotion_name VARCHAR(32) NULL COMMENT '活动名称快照（改名/停用不回刷历史单）' AFTER promotion_id,
  ADD COLUMN promotion_amount DECIMAL(10,2) NOT NULL DEFAULT 0
    COMMENT '活动减免额：pay_amount = total_amount - promotion_amount - coupon_amount + freight_amount'
    AFTER promotion_name;
