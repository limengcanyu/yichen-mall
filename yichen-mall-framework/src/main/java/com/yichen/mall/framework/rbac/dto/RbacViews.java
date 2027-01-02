package com.yichen.mall.framework.rbac.dto;

import java.util.List;

/**
 * 权限与角色的返回结构（M91）。全部用 record：只读视图不做 DTO 校验，字段语义由页面决定。
 */
public final class RbacViews {

    private RbacViews() {
    }

    /** 一个权限点。 */
    public record PermissionView(String code, String name) {
    }

    /** 一个分组（前端勾选树的一级节点）。 */
    public record PermissionGroupView(String group, List<PermissionView> perms) {
    }

    /** 角色列表行。{@code userCount} / {@code permCount} 现算，不落冗余计数列。 */
    public record RoleView(Long id, String code, String name, String remark, boolean builtIn,
                           int sortNo, int status, long userCount, long permCount) {
    }

    /** 管理员引用（角色详情里「谁绑了这个角色」）。 */
    public record AdminRef(Long id, String username, String nickname) {
    }

    /** 角色详情：基本信息 + 权限点 + 已绑管理员。 */
    public record RoleDetail(RoleView role, List<String> perms, List<AdminRef> users) {
    }

    /** 角色引用（管理员列表里「他有哪些角色」）。 */
    public record RoleRef(Long id, String code, String name) {
    }

    /** 管理员列表行。{@code superAdmin=true} 时 {@code roles} 恒为空（超管不落角色）。 */
    public record AdminUserView(Long id, String username, String nickname, boolean superAdmin,
                                int status, List<RoleRef> roles) {
    }

    /** 我的权限：前端据此过滤菜单与按钮。 */
    public record MyPermissions(boolean superAdmin, List<String> perms, List<RoleRef> roles) {
    }
}
