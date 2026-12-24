-- M49：商品相册与图文详情
--
-- pms_spu.main_image 只够列表卡片与订单缩略图；详情页需要「相册（多图轮播）」与「详情图（长图竖排）」。
-- 单独建表而不是在 pms_spu 上加 JSON 列：图片要单独排序、单独增删，以后要按张审核/替换/统计。
--
-- 不建「带 deleted 的唯一键」（同 M30/M31 的坑）：(spu_id, type, sort_no) 若做唯一键，
-- 删掉两张再插新图就会撞键；sort_no 的连续性由 SpuImageService.replace 按数组下标保证。
CREATE TABLE IF NOT EXISTS `pms_spu_image`
(
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `spu_id`     BIGINT       NOT NULL COMMENT '商品 SPU ID',
    `url`        VARCHAR(512) NOT NULL COMMENT '图片地址（http(s):// 或站内相对路径 /）',
    `type`       TINYINT      NOT NULL DEFAULT 1 COMMENT '类型：1 相册 2 详情图',
    `sort_no`    INT          NOT NULL DEFAULT 0 COMMENT '同类型内排序，从 0 开始（数组顺序即展示顺序）',
    `tenant_id`  BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`    TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_spu_type_sort` (`spu_id`, `type`, `sort_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '商品图片（相册与详情图）';
