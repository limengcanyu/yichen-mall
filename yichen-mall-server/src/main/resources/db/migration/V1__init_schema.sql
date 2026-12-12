-- 易宸商城 · V1 初始库表（MySQL 8，utf8mb4）
--
-- 说明：
--   1) 本文件是 v0.1.0 全部表结构的最终态，由 Flyway 在应用启动时自动执行；
--   2) 历史版本用 docker/mysql/init/01~05 建过库的环境，启动时会被
--      baseline-on-migrate 标记为「已是 V1」，不会重复建表；
--   3) 后续任何表结构变更都新增 V2__xxx.sql、V3__xxx.sql，不要改本文件
--      （Flyway 会校验 checksum，改了会导致启动失败）；
--   4) 演示数据不在迁移里，由 scripts/demo_data.sql 单独播种。

-- ---------- 系统域 ----------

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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '管理端用户';

-- ---------- 商品域 ----------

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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '商品分类';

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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '商品 SPU';

-- 商品 SKU
-- locked_stock：下单锁定 → 支付确认扣减 → 取消/超时回补
CREATE TABLE IF NOT EXISTS `pms_sku` (
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `spu_id`      BIGINT        NOT NULL COMMENT 'SPU ID',
    `name`        VARCHAR(128)  NOT NULL COMMENT 'SKU 名称',
    `price`       DECIMAL(10,2) NOT NULL COMMENT '售价（元）',
    `stock`       INT           NOT NULL DEFAULT 0 COMMENT '库存',
    `locked_stock` INT          NOT NULL DEFAULT 0 COMMENT '锁定库存',
    `attributes`  VARCHAR(512)  DEFAULT NULL COMMENT '销售属性，JSON',
    `status`      TINYINT       NOT NULL DEFAULT 1 COMMENT '状态：1 启用 0 禁用',
    `tenant_id`   BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_spu` (`spu_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '商品 SKU';

-- ---------- 交易域 ----------

-- 订单主表
CREATE TABLE IF NOT EXISTS `oms_order` (
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_no`     VARCHAR(32)   NOT NULL COMMENT '订单号',
    `user_id`      BIGINT        NOT NULL COMMENT '下单用户ID',
    `total_amount` DECIMAL(10,2) NOT NULL COMMENT '订单总额',
    `pay_amount`   DECIMAL(10,2) NOT NULL COMMENT '实付金额',
    `receiver_name`    VARCHAR(32)  DEFAULT NULL COMMENT '收货人快照',
    `receiver_phone`   VARCHAR(20)  DEFAULT NULL COMMENT '收货电话快照',
    `receiver_address` VARCHAR(255) DEFAULT NULL COMMENT '收货地址快照',
    `status`       TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0待支付 1已支付 2已发货 3已完成 4已取消',
    `remark`       VARCHAR(256)  DEFAULT NULL COMMENT '订单备注',
    `pay_time`     DATETIME      DEFAULT NULL COMMENT '支付时间',
    `cancel_time`  DATETIME      DEFAULT NULL COMMENT '取消时间',
    `tenant_id`    BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_no` (`order_no`),
    KEY `idx_user_status` (`user_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '订单主表';

-- 订单明细
CREATE TABLE IF NOT EXISTS `oms_order_item` (
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `order_id`     BIGINT        NOT NULL COMMENT '订单ID',
    `sku_id`       BIGINT        NOT NULL COMMENT 'SKU ID',
    `spu_id`       BIGINT        NOT NULL COMMENT 'SPU ID',
    `sku_name`     VARCHAR(128)  NOT NULL COMMENT 'SKU 名称快照',
    `sku_price`    DECIMAL(10,2) NOT NULL COMMENT '成交单价快照',
    `quantity`     INT           NOT NULL COMMENT '购买数量',
    `total_amount` DECIMAL(10,2) NOT NULL COMMENT '小计金额',
    `tenant_id`    BIGINT        NOT NULL DEFAULT 0 COMMENT '租户ID',
    `created_at`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`      TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_order` (`order_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '订单明细';

-- ---------- 支付域 ----------

-- 支付记录表：一次支付请求一条记录
CREATE TABLE IF NOT EXISTS `oms_pay_record` (
    `id`            BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键',
    `pay_no`        VARCHAR(32)    NOT NULL COMMENT '支付单号',
    `order_id`      BIGINT         NOT NULL COMMENT '订单ID',
    `order_no`      VARCHAR(32)    NOT NULL COMMENT '订单号',
    `user_id`       BIGINT         NOT NULL COMMENT '支付用户',
    `channel`       VARCHAR(16)    NOT NULL COMMENT '支付渠道：mock/wechat/alipay',
    `amount`        DECIMAL(10,2)  NOT NULL COMMENT '支付金额',
    `status`        TINYINT        NOT NULL DEFAULT 0 COMMENT '0待支付 1成功 2失败 3已关闭',
    `pay_time`      DATETIME       NULL COMMENT '支付成功时间',
    `callback_body` VARCHAR(512)   NULL COMMENT '渠道回调报文（排查用）',
    `tenant_id`     BIGINT         NOT NULL DEFAULT 0 COMMENT '租户ID（多租户预留）',
    `created_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_pay_no` (`pay_no`),
    KEY `idx_order_id` (`order_id`),
    KEY `idx_user_id` (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '支付记录表';

-- ---------- 会员域 ----------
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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '买家会员';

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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会员收货地址';

-- ---------- 评价域 ----------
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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '商品评价';
