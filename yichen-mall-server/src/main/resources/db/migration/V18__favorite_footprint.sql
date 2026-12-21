-- M24 收藏与浏览足迹：只服务登录会员，游客不落库。
-- 唯一键带 deleted：逻辑删除后同一 SPU 可以重新收藏/重新访问（新行），历史行保留可追溯。

CREATE TABLE pms_favorite (
  id         BIGINT   NOT NULL AUTO_INCREMENT,
  tenant_id  BIGINT   NOT NULL DEFAULT 0,
  user_id    BIGINT   NOT NULL COMMENT '会员 ID（MEMBER）',
  spu_id     BIGINT   NOT NULL COMMENT '商品 SPU ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间',
  deleted    TINYINT  NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_favorite_user_spu (user_id, spu_id, deleted),
  KEY idx_favorite_user_created (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '商品收藏';


CREATE TABLE pms_footprint (
  id         BIGINT   NOT NULL AUTO_INCREMENT,
  tenant_id  BIGINT   NOT NULL DEFAULT 0,
  user_id    BIGINT   NOT NULL COMMENT '会员 ID（MEMBER）',
  spu_id     BIGINT   NOT NULL COMMENT '商品 SPU ID',
  viewed_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最近一次浏览时间',
  view_count INT      NOT NULL DEFAULT 1 COMMENT '累计浏览次数（重复访问累加）',
  deleted    TINYINT  NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_footprint_user_spu (user_id, spu_id, deleted),
  KEY idx_footprint_user_viewed (user_id, viewed_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '商品浏览足迹';
