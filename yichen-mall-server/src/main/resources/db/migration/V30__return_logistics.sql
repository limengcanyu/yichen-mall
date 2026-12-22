-- M38 退货物流跟踪：退货包裹级同步时间 + 节点缓存表。
-- 节点唯一键 (refund_id, node_time, status_code)：重复同步幂等，不重复落库、不覆盖历史文案。
-- 与 oms_ship_trace 物理隔离：发货轨迹按包裹（package_id）组织，退货轨迹按售后单（refund_id）组织。

ALTER TABLE oms_refund
  ADD COLUMN return_trace_synced_at DATETIME NULL COMMENT '退货轨迹最近一次同步时间（空 = 从未同步）';

CREATE TABLE oms_return_trace (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  tenant_id   BIGINT       NOT NULL DEFAULT 0,
  refund_id   BIGINT       NOT NULL COMMENT 'oms_refund.id',
  refund_no   VARCHAR(64)  NOT NULL COMMENT '冗余售后单号，便于排查',
  node_time   DATETIME     NOT NULL COMMENT '节点时间',
  status_code VARCHAR(16)  NOT NULL COMMENT 'PICKED 已揽收 / TRANSIT 运输中 / DELIVERING 派送中 / SIGNED 已签收 / EXCEPTION 异常',
  description VARCHAR(128) NOT NULL COMMENT '节点文案',
  location    VARCHAR(64)  NULL COMMENT '节点地点',
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted     TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_return_trace_node (refund_id, node_time, status_code),
  KEY idx_return_trace_refund (refund_id, node_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '退货物流轨迹节点';
