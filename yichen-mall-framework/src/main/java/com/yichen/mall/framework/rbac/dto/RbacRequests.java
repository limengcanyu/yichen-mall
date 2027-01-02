package com.yichen.mall.framework.rbac.dto;

import java.util.List;

/**
 * 权限与角色的请求体（M91）。校验在 Service 里做（报中文业务错误），DTO 只承载字段。
 */
public final class RbacRequests {

    private RbacRequests() {
    }

    /** 新建 / 编辑角色。编辑时 {@code code} 被忽略（角色编码创建后不可改）。 */
    public record RoleSave(String code, String name, String remark, Integer sortNo, Integer status) {
    }

    /** 整组覆盖角色的权限点。 */
    public record PermSave(List<String> perms) {
    }

    /** 整组覆盖某管理员的角色。 */
    public record RoleAssign(List<Long> roleIds) {
    }
}
