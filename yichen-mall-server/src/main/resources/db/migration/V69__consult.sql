-- M94 商品咨询（买家问、商家答、答了会通知）
--
-- 三个建表决定：
-- 1) 一个咨询 = 一行，一问一答。不做会话表 + 消息流水：多轮对话要另做会话视角与未读定位，
--    属于另一个量级的功能，本版只解决「这商品合不合适」这类单次疑问。
-- 2) 不建带 deleted 的唯一键（同 M30/M31/M49/M62 的坑）。同一会员可以对同一商品反复提问
--    （回复之后再问很正常），唯一性只约束「同时只有一条待回复」，靠查询判定、不靠键。
-- 3) spu_name / member_name 是提交时的快照：商品改名、会员改昵称不回刷历史咨询；
--    不存价格与库存快照——价格会变，一句系统拼的「现价 99」被买家当成承诺最容易扯皮。

CREATE TABLE IF NOT EXISTS `pms_consult`
(
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`     BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID：0 平台自营',
    `spu_id`        BIGINT        NOT NULL COMMENT '商品ID：pms_spu.id',
    `sku_id`        BIGINT        DEFAULT NULL COMMENT '规格ID：可空（空即问整个商品）',
    `spu_name`      VARCHAR(128)  NOT NULL COMMENT '商品名快照（改名不回刷）',
    `member_id`     BIGINT        NOT NULL COMMENT '提问会员：ums_member.id',
    `member_name`   VARCHAR(64)   NOT NULL COMMENT '昵称快照（无昵称时为脱敏手机号）',
    `question`      VARCHAR(500)  NOT NULL COMMENT '问题正文（5~500 字）',
    `status`        TINYINT       NOT NULL DEFAULT 0 COMMENT '0 待回复 1 已回复 2 已关闭',
    `reply_content` VARCHAR(1000) DEFAULT NULL COMMENT '回复正文（1~1000 字，回复后不可改）',
    `replied_at`    DATETIME      DEFAULT NULL COMMENT '回复时间',
    `replied_by`    VARCHAR(64)   DEFAULT NULL COMMENT '回复人用户名快照',
    `closed_at`     DATETIME      DEFAULT NULL COMMENT '关闭时间',
    `created_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提问时间',
    `updated_at`    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`       TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_consult_spu` (`tenant_id`, `spu_id`, `status`, `created_at`),
    KEY `idx_consult_member` (`tenant_id`, `member_id`, `created_at`),
    KEY `idx_consult_status` (`tenant_id`, `status`, `created_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='商品咨询：买家提问一行，商家回复一次';
