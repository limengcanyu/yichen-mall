-- M34 会员签到：签到规则 + 每人每天一条签到记录
CREATE TABLE mkt_sign_in_rule (
  id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id   BIGINT      NOT NULL DEFAULT 0 COMMENT '租户 ID',
  name        VARCHAR(32) NOT NULL COMMENT '规则名称（仅后台可见）',
  base_points INT         NOT NULL DEFAULT 0 COMMENT '每日基础积分',
  cycle_days  INT         NOT NULL DEFAULT 7 COMMENT '连签周期（天）：满周期当天额外奖励',
  cycle_bonus INT         NOT NULL DEFAULT 0 COMMENT '满一个周期的额外积分',
  sort_no     INT         NOT NULL DEFAULT 10 COMMENT '排序：多规则时取最小者生效',
  enabled     TINYINT     NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
  deleted     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_sign_in_sort (tenant_id, enabled, sort_no, id)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会员签到规则（单条生效，不建带 deleted 的唯一键）';

INSERT INTO mkt_sign_in_rule (tenant_id, name, base_points, cycle_days, cycle_bonus, sort_no, enabled)
VALUES (0, '每日签到', 5, 7, 20, 10, 1);

CREATE TABLE ums_member_sign_in (
  id              BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
  tenant_id       BIGINT   NOT NULL DEFAULT 0 COMMENT '租户 ID',
  member_id       BIGINT   NOT NULL COMMENT '会员 ID',
  sign_date       DATE     NOT NULL COMMENT '签到自然日（Asia/Shanghai）',
  continuous_days INT      NOT NULL DEFAULT 1 COMMENT '当次签到后的连续天数快照',
  base_points     INT      NOT NULL DEFAULT 0 COMMENT '当次基础积分快照',
  bonus_points    INT      NOT NULL DEFAULT 0 COMMENT '当次周期额外积分快照',
  reward_points   INT      NOT NULL DEFAULT 0 COMMENT '当次实际发放积分快照（0 表示未发放）',
  deleted         TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sign_in_member_date (tenant_id, member_id, sign_date),
  KEY idx_sign_in_month (tenant_id, member_id, sign_date)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会员签到记录（每人每天一行，只增不删）';
