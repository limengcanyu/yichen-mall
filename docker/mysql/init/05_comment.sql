SET NAMES utf8mb4;

-- 易宸商城 · 商品评价域
-- 设计要点：
--   1) 一条订单明细只允许一条评价（uk_order_item），从库层杜绝重复刷评；
--   2) 只有「已完成」订单的明细可评价，且必须归属下单人，校验在 CommentService；
--   3) 评价图片存 URL 逗号串，最多 3 张，走与商品图相同的对象存储；
--   4) 昵称与商品信息均存快照，历史评价不随会员改昵称或商品改名而变；
--   5) 审核采用「提交即显示、后台可隐藏」，status=2 的记录前台与聚合统计都不计入。

CREATE TABLE IF NOT EXISTS `pms_comment` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `spu_id`          BIGINT       NOT NULL COMMENT '商品 SPU',
    `sku_id`          BIGINT       DEFAULT NULL COMMENT 'SKU（记录买的是哪个规格）',
    `order_id`        BIGINT       NOT NULL COMMENT '订单ID',
    `order_item_id`   BIGINT       NOT NULL COMMENT '订单明细ID，唯一',
    `member_id`       BIGINT       NOT NULL COMMENT '评价人（会员为正数，游客订单为负数）',
    `member_nickname` VARCHAR(64)  DEFAULT NULL COMMENT '昵称快照（已脱敏）',
    `score`           TINYINT      NOT NULL COMMENT '评分 1~5',
    `content`         VARCHAR(500) DEFAULT NULL COMMENT '评价内容',
    `images`          VARCHAR(1000) DEFAULT NULL COMMENT '图片URL，逗号分隔，最多 3 张',
    `is_anonymous`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否匿名：1 是 0 否',
    `status`          TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 显示 2 隐藏',
    `reply`           VARCHAR(500) DEFAULT NULL COMMENT '商家回复',
    `reply_at`        DATETIME     DEFAULT NULL COMMENT '回复时间',
    `tenant_id`       BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_item` (`order_item_id`),
    KEY `idx_spu_status` (`spu_id`, `status`, `id`),
    KEY `idx_member` (`member_id`),
    KEY `idx_order` (`order_id`)
) ENGINE = InnoDB COMMENT = '商品评价';
