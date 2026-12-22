-- M33 评价激励：评价奖励规则 + 评价奖励快照
CREATE TABLE mkt_comment_reward_rule (
  id           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id    BIGINT      NOT NULL DEFAULT 0 COMMENT '租户 ID',
  name         VARCHAR(32) NOT NULL COMMENT '规则名称（仅后台可见）',
  base_points  INT         NOT NULL DEFAULT 0 COMMENT '文字评价奖励积分（无图也发）',
  image_points INT         NOT NULL DEFAULT 0 COMMENT '带图额外奖励积分（与 base_points 相加）',
  sort_no      INT         NOT NULL DEFAULT 10 COMMENT '排序：多规则时取最小者生效',
  enabled      TINYINT     NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  deleted      TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_comment_reward_sort (tenant_id, enabled, sort_no, id)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评价奖励规则（单条生效，不建带 deleted 的唯一键）';

INSERT INTO mkt_comment_reward_rule (tenant_id, name, base_points, image_points, sort_no, enabled)
VALUES (0, '评价有礼', 10, 20, 10, 1);

ALTER TABLE pms_comment
  ADD COLUMN reward_points INT NOT NULL DEFAULT 0 COMMENT '评价奖励积分快照（0 表示未奖励）' AFTER status;
