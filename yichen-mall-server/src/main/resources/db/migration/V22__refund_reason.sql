-- M28 售后原因字典化：字典是主数据，单据落快照
CREATE TABLE oms_refund_reason (
  id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户 ID',
  code        VARCHAR(32)  NOT NULL COMMENT '原因编码（大写字母/数字/下划线）',
  name        VARCHAR(50)  NOT NULL COMMENT '原因名称（买家可见文案）',
  type_scope  TINYINT      NOT NULL DEFAULT 7 COMMENT '适用售后类型位掩码：1 仅退款 2 退货退款 4 换货',
  sort_no     INT          NOT NULL DEFAULT 999 COMMENT '排序，越小越前',
  enabled     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  deleted     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_refund_reason_code (tenant_id, code, deleted),
  KEY idx_refund_reason_enabled (enabled, deleted, sort_no)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='售后原因字典';

INSERT INTO oms_refund_reason (tenant_id, code, name, type_scope, sort_no) VALUES
  (0, 'NO_LONGER_NEEDED',   '不想要了',              7,  10),
  (0, 'WRONG_ITEM',         '拍错了 / 信息填错',      7,  20),
  (0, 'NOT_AS_DESCRIBED',   '商品与描述不符',         7,  30),
  (0, 'OUT_OF_STOCK',       '缺货 / 迟迟未发货',      1,  40),
  (0, 'QUALITY_ISSUE',      '质量问题（破损 / 瑕疵）', 6,  50),
  (0, 'DAMAGED_IN_TRANSIT', '运输破损',              6,  60),
  (0, 'MISSING_PARTS',      '少件 / 发错货',          6,  70),
  (0, 'SIZE_NOT_FIT',       '尺寸 / 规格不合适',      6,  80),
  (0, 'AGREED_WITH_SELLER', '协商一致退款',           7,  90),
  (0, 'OTHER',              '其他原因',              7, 999);

ALTER TABLE oms_refund
  ADD COLUMN reason_code VARCHAR(32) NULL COMMENT '售后原因字典编码，历史单为空' AFTER reason,
  ADD KEY idx_refund_reason_code (reason_code);
