-- M91 管理端细粒度权限（角色—权限点）
--
-- 三条建表决定：
-- 1) sys_role 不建带 deleted 的唯一键（删了同名角色会撞键，同 M30/M31/M49 的坑），
--    code 唯一性由 RbacRoleService 现查校验。
-- 2) sys_role_permission / sys_user_role 是「整组覆盖」关系表，只物理删、不做逻辑删，
--    因此唯一键不带 deleted；删除必须走 Mapper 的 @Delete 注解方法（全局 logic-delete-field
--    会把 delete(wrapper) 改写成 UPDATE deleted=1，行留在表里还会撞唯一键，见 M90 踩坑记录）。
-- 3) 存量管理员一律置 super_admin=1：升级瞬间不应把任何人锁在门外。

ALTER TABLE `sys_user`
    ADD COLUMN `super_admin` TINYINT NOT NULL DEFAULT 0
        COMMENT '超管标记：1 跳过权限点校验' AFTER `status`;

UPDATE `sys_user` SET `super_admin` = 1;

CREATE TABLE IF NOT EXISTS `sys_role`
(
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`  BIGINT       NOT NULL DEFAULT 0 COMMENT '租户ID：0 平台自营',
    `code`       VARCHAR(32)  NOT NULL COMMENT '角色编码，创建后不可改',
    `name`       VARCHAR(64)  NOT NULL COMMENT '角色名称',
    `remark`     VARCHAR(255) DEFAULT NULL COMMENT '备注',
    `built_in`   TINYINT      NOT NULL DEFAULT 0 COMMENT '1 内置角色：不可删、不可改编码',
    `sort_no`    INT          NOT NULL DEFAULT 10 COMMENT '排序号，小的在前',
    `status`     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用（停用即不参与权限并集）',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`    TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_role_tenant_sort` (`tenant_id`, `sort_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='管理端角色';

CREATE TABLE IF NOT EXISTS `sys_role_permission`
(
    `id`         BIGINT      NOT NULL AUTO_INCREMENT,
    `tenant_id`  BIGINT      NOT NULL DEFAULT 0,
    `role_id`    BIGINT      NOT NULL COMMENT '角色ID',
    `perm_code`  VARCHAR(64) NOT NULL COMMENT '权限点编码，见 PermCodes',
    `created_at` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_role_perm` (`tenant_id`, `role_id`, `perm_code`),
    KEY `idx_role_perm_role` (`role_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='角色—权限点（整组覆盖，物理删）';

CREATE TABLE IF NOT EXISTS `sys_user_role`
(
    `id`         BIGINT   NOT NULL AUTO_INCREMENT,
    `tenant_id`  BIGINT   NOT NULL DEFAULT 0,
    `user_id`    BIGINT   NOT NULL COMMENT '管理员ID（sys_user.id）',
    `role_id`    BIGINT   NOT NULL COMMENT '角色ID',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_role` (`tenant_id`, `user_id`, `role_id`),
    KEY `idx_user_role_user` (`user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='管理员—角色（整组覆盖，物理删）';
