-- M31 限时折扣（单品促销价）：活动 + 明细 + 订单明细原价快照
CREATE TABLE mkt_flash_sale (
  id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id   BIGINT      NOT NULL DEFAULT 0 COMMENT '租户 ID',
  name        VARCHAR(32) NOT NULL COMMENT '活动名称（下单快照会存一份）',
  start_time  DATETIME    NOT NULL COMMENT '开始时间（含）',
  end_time    DATETIME    NOT NULL COMMENT '结束时间（不含）',
  enabled     TINYINT     NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  sort_no     INT         NOT NULL DEFAULT 10 COMMENT '排序，越小越优先',
  deleted     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_flash_sale_active (tenant_id, enabled, start_time, end_time),
  KEY idx_flash_sale_sort (tenant_id, sort_no, id)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='限时折扣活动（单店，同一 SKU 同时只允许一条生效）';

CREATE TABLE mkt_flash_sale_item (
  id          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id   BIGINT        NOT NULL DEFAULT 0 COMMENT '租户 ID',
  sale_id     BIGINT        NOT NULL COMMENT '所属活动',
  sku_id      BIGINT        NOT NULL COMMENT '参与折扣的 SKU',
  promo_price DECIMAL(10,2) NOT NULL COMMENT '促销价（低于 SKU 原价），成交价取 MIN(促销价, 原价)',
  sort_no     INT           NOT NULL DEFAULT 10 COMMENT '明细排序，编辑时整组覆盖',
  deleted     TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_flash_item_sale (tenant_id, sale_id, deleted),
  KEY idx_flash_item_sku (tenant_id, sku_id, deleted)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='限时折扣明细（1~50 条，同活动 SKU 不可重复）';

-- 演示活动默认停用：升级后所有既有订单实付金额与列表价都不变，运营在管理端打开才有折扣。
INSERT INTO mkt_flash_sale (tenant_id, name, start_time, end_time, enabled, sort_no) VALUES
  (0, '演示限时折扣', '2026-01-01 00:00:00', '2099-12-31 23:59:59', 0, 10);

-- 新表自增从 1 起，上面那条活动就是 id=1；明细挂演示商品 SPU 101「星辰 A3 青春版」的 1499 元规格
INSERT INTO mkt_flash_sale_item (tenant_id, sale_id, sku_id, promo_price, sort_no) VALUES
  (0, 1, 1002, 1299.00, 10);

ALTER TABLE oms_order_item
  ADD COLUMN origin_price DECIMAL(10,2) NOT NULL DEFAULT 0
    COMMENT '原单价快照（未命中活动时等于 sku_price），用于展示划线价与「限时折扣已省」' AFTER sku_price,
  ADD COLUMN flash_sale_id BIGINT NULL COMMENT '命中的限时折扣活动 ID（未命中为空）' AFTER origin_price,
  ADD COLUMN flash_sale_name VARCHAR(32) NULL COMMENT '限时折扣活动名快照（改名不回刷历史单）' AFTER flash_sale_id;

-- 历史订单明细：原价即成交价（当时没有折扣域）
UPDATE oms_order_item SET origin_price = sku_price WHERE origin_price = 0;
