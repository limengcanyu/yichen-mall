SET NAMES utf8mb4;

-- 易宸商城 · M1 初始库表（MySQL 8，utf8mb4）
USE yichen_mall;

-- 管理端用户
CREATE TABLE IF NOT EXISTS `sys_user` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `username`    VARCHAR(64)  NOT NULL COMMENT '用户名',
    `password`    VARCHAR(100) NOT NULL COMMENT '密码（BCrypt）',
    `nickname`    VARCHAR(64)  DEFAULT NULL COMMENT '昵称',
    `status`      TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 启用 0 禁用',
    `tenant_id`   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID：0 平台自营',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`, `tenant_id`)
) ENGINE = InnoDB COMMENT = '管理端用户';

-- 商品分类
CREATE TABLE IF NOT EXISTS `pms_category` (
    `id`         BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `parent_id`  BIGINT      NOT NULL DEFAULT 0 COMMENT '父分类ID：0 顶级',
    `name`       VARCHAR(64) NOT NULL COMMENT '分类名称',
    `sort`       INT         NOT NULL DEFAULT 0 COMMENT '排序',
    `status`     TINYINT     NOT NULL DEFAULT 1 COMMENT '状态：1 启用 0 禁用',
    `tenant_id`  BIGINT      NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`    TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_parent` (`parent_id`)
) ENGINE = InnoDB COMMENT = '商品分类';

-- 商品 SPU
CREATE TABLE IF NOT EXISTS `pms_spu` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `category_id` BIGINT       NOT NULL COMMENT '分类ID',
    `name`        VARCHAR(128) NOT NULL COMMENT '商品名称',
    `sub_title`   VARCHAR(256) DEFAULT NULL COMMENT '副标题',
    `main_image`  VARCHAR(512) DEFAULT NULL COMMENT '主图URL',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：1 上架 0 下架',
    `score`       DECIMAL(2,1) NOT NULL DEFAULT 0.0 COMMENT '评价均分（0~5，由评价审核结果回写）',
    `comment_count` INT        NOT NULL DEFAULT 0 COMMENT '已显示的评价条数（冗余，避免列表页聚合）',
    `tenant_id`   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_category` (`category_id`)
) ENGINE = InnoDB COMMENT = '商品 SPU';

-- 商品 SKU
CREATE TABLE IF NOT EXISTS `pms_sku` (
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `spu_id`      BIGINT        NOT NULL COMMENT 'SPU ID',
    `name`        VARCHAR(128)  NOT NULL COMMENT 'SKU 名称',
    `price`       DECIMAL(10,2) NOT NULL COMMENT '售价（元）',
    `stock`       INT           NOT NULL DEFAULT 0 COMMENT '库存',
    `attributes`  VARCHAR(512)  DEFAULT NULL COMMENT '销售属性，JSON',
    `status`      TINYINT       NOT NULL DEFAULT 1 COMMENT '状态：1 启用 0 禁用',
    `tenant_id`   BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_spu` (`spu_id`)
) ENGINE = InnoDB COMMENT = '商品 SKU';
