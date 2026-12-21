-- M25 物流轨迹：包裹级同步时间 + 节点缓存表。
-- 节点唯一键 (package_id, node_time, status_code)：重复同步幂等，不重复落库、不覆盖历史文案。

ALTER TABLE oms_order_package
  ADD COLUMN trace_synced_at DATETIME NULL COMMENT '最近一次轨迹同步时间（空 = 从未同步）';

CREATE TABLE oms_ship_trace (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  tenant_id   BIGINT       NOT NULL DEFAULT 0,
  package_id  BIGINT       NOT NULL COMMENT 'oms_order_package.id',
  package_no  VARCHAR(64)  NOT NULL COMMENT '冗余包裹号，便于排查',
  node_time   DATETIME     NOT NULL COMMENT '节点时间',
  status_code VARCHAR(16)  NOT NULL COMMENT 'PICKED 已揽收 / TRANSIT 运输中 / DELIVERING 派送中 / SIGNED 已签收 / EXCEPTION 异常',
  description VARCHAR(128) NOT NULL COMMENT '节点文案',
  location    VARCHAR(64)  NULL COMMENT '节点地点',
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted     TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_trace_node (package_id, node_time, status_code),
  KEY idx_trace_package (package_id, node_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '包裹物流轨迹节点';
