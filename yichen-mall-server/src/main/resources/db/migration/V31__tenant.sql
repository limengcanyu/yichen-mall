-- M39 多租户底座：租户（店铺）主数据。
-- id = 0 是平台自营租户，与既有全部数据的 tenant_id 默认值 0 对齐，存量零迁移。
-- sys_tenant 本身不属于任何租户：MyBatis-Plus 租户插件把它放在忽略表里（见 MybatisPlusConfig）。
-- code 全表唯一、服务层统一转小写，登录用它而不是店铺名。
--
-- 坑：MySQL 默认 sql_mode 不含 NO_AUTO_VALUE_ON_ZERO，向 AUTO_INCREMENT 列插 0 会被当成
-- 「自动生成新 id」。这里临时打开该选项，保证平台租户真的落在 id = 0 上。

CREATE TABLE IF NOT EXISTS `sys_tenant` (
  `id`         BIGINT       NOT NULL AUTO_INCREMENT,
  `code`       VARCHAR(32)  NOT NULL COMMENT '店铺编码，登录时使用，如 plat / demo2',
  `name`       VARCHAR(64)  NOT NULL COMMENT '店铺名称',
  `contact`    VARCHAR(32)  DEFAULT NULL COMMENT '联系人',
  `phone`      VARCHAR(20)  DEFAULT NULL COMMENT '联系电话',
  `status`     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用',
  `expire_at`  DATETIME     DEFAULT NULL COMMENT '到期时间，NULL 为长期',
  `remark`     VARCHAR(255) DEFAULT NULL,
  `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`    TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户（店铺）';

SET @OLD_SQL_MODE = @@SESSION.sql_mode;
SET SESSION sql_mode = CONCAT(@@SESSION.sql_mode, ',NO_AUTO_VALUE_ON_ZERO');

INSERT INTO `sys_tenant` (`id`, `code`, `name`, `status`, `remark`)
SELECT 0, 'plat', '易宸商城（平台自营）', 1, '默认租户，存量数据全部归属'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `sys_tenant` WHERE `id` = 0);

SET SESSION sql_mode = @OLD_SQL_MODE;
