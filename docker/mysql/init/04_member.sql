SET NAMES utf8mb4;

-- 易宸商城 · 会员域（买家账号与收货地址）
-- 说明：买家身份与后台管理端 sys_user 完全分离，互不影响。
-- 订单表 oms_order.user_id 同时承载会员 ID（正数）与历史游客 ID（负数），
-- 会员注册/登录时由 trade 模块将游客订单归属迁移到会员 ID。

-- 买家会员
CREATE TABLE IF NOT EXISTS `ums_member` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键（即订单表 user_id）',
    `phone`       VARCHAR(20)  NOT NULL COMMENT '手机号（登录账号）',
    `password`    VARCHAR(100) NOT NULL COMMENT '密码（BCrypt）',
    `nickname`    VARCHAR(64)  DEFAULT NULL COMMENT '昵称',
    `avatar`      VARCHAR(255) DEFAULT NULL COMMENT '头像地址',
    `gender`      TINYINT      NOT NULL DEFAULT 0 COMMENT '性别：0 未知 1 男 2 女',
    `status`      TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 启用 0 禁用',
    `last_login_at` DATETIME   DEFAULT NULL COMMENT '最近登录时间',
    `tenant_id`   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID：0 平台自营',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_phone` (`phone`, `tenant_id`)
) ENGINE = InnoDB COMMENT = '买家会员';

-- 会员收货地址
CREATE TABLE IF NOT EXISTS `ums_member_address` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `member_id`      BIGINT       NOT NULL COMMENT '会员ID',
    `receiver_name`  VARCHAR(32)  NOT NULL COMMENT '收货人',
    `receiver_phone` VARCHAR(20)  NOT NULL COMMENT '收货手机号',
    `province`       VARCHAR(32)  NOT NULL COMMENT '省',
    `city`           VARCHAR(32)  NOT NULL COMMENT '市',
    `district`       VARCHAR(32)  NOT NULL COMMENT '区/县',
    `detail`         VARCHAR(200) NOT NULL COMMENT '详细地址',
    `is_default`     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否默认地址：1 是 0 否',
    `tenant_id`      BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_member_default` (`member_id`, `is_default`)
) ENGINE = InnoDB COMMENT = '会员收货地址';
