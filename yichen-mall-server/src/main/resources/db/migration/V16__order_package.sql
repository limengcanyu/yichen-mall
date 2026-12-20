-- M20 拆包裹发货：一单多包裹。
-- 订单级 oms_order.ship_company / ship_no 保留为「首个包裹摘要」，
-- 历史订单不回填本表；包裹只增不改，明细数量用于计算剩余未发件数。

CREATE TABLE oms_order_package (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  tenant_id   BIGINT      NOT NULL DEFAULT 0,
  order_id    BIGINT      NOT NULL,
  order_no    VARCHAR(32) NOT NULL,
  package_no  VARCHAR(40) NOT NULL COMMENT '订单号-P{n}，序号从 1 递增',
  seq         INT         NOT NULL COMMENT '包裹序号，用于排序与展示',
  company     VARCHAR(32) NOT NULL,
  tracking_no VARCHAR(64) NOT NULL,
  item_count  INT         NOT NULL COMMENT '本包裹件数合计，便于列表展示',
  remark      VARCHAR(100) NULL,
  ship_time   DATETIME    NOT NULL,
  operator    VARCHAR(32) NULL,
  created_at  DATETIME    NOT NULL,
  updated_at  DATETIME    NOT NULL,
  deleted     TINYINT     NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_package_no (package_no),
  KEY idx_order (order_id, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE oms_order_package_item (
  id            BIGINT   NOT NULL AUTO_INCREMENT,
  tenant_id     BIGINT   NOT NULL DEFAULT 0,
  package_id    BIGINT   NOT NULL,
  order_id      BIGINT   NOT NULL,
  order_item_id BIGINT   NOT NULL,
  sku_id        BIGINT   NOT NULL,
  quantity      INT      NOT NULL,
  created_at    DATETIME NOT NULL,
  updated_at    DATETIME NOT NULL,
  deleted       TINYINT  NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_package (package_id),
  KEY idx_order_item (order_item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
