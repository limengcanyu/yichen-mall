package com.yichen.mall.framework.rbac.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.rbac.dto.RbacRequests;
import com.yichen.mall.framework.rbac.dto.RbacViews;
import com.yichen.mall.framework.rbac.service.RbacRoleService;
import com.yichen.mall.framework.rbac.service.RbacService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端角色与权限点（M91）。
 *
 * <p>权限点来自代码里的 {@code PermCodes}（唯一真源），这里只负责下发与保存「角色勾了哪些」。
 * {@code /me/permissions} 与 {@code /permissions} 在白名单里——登录后前端要立刻知道能看什么，
 * 不能因为没权限就看不到权限清单。
 */
@RestController
@RequestMapping("/api/admin")
@Tag(name = "管理端-角色权限", description = "角色的增删改查、权限点勾选与我的权限（仅 ADMIN）")
public class RbacController {

    private final RbacRoleService roleService;
    private final RbacService rbacService;

    public RbacController(RbacRoleService roleService, RbacService rbacService) {
        this.roleService = roleService;
        this.rbacService = rbacService;
    }

    @GetMapping("/me/permissions")
    @Operation(summary = "我的权限",
            description = "返回当前登录管理员的超管标记、权限点明细与角色名。超管 perms 为全部权限点。"
                    + "白名单接口，登录即可访问。")
    public R<Object> mine() {
        RbacViews.MyPermissions view = rbacService.mine();
        return R.ok(view);
    }

    @GetMapping("/permissions")
    @Operation(summary = "权限点清单",
            description = "按 11 个分组返回全部权限点（code + 中文名），供角色权限勾选树。白名单接口。")
    public R<List<RbacViews.PermissionGroupView>> permissionGroups() {
        return R.ok(roleService.permGroups());
    }

    @GetMapping("/roles")
    @Operation(summary = "角色列表",
            description = "按排序号升序，带用户数与权限点数（现算，不落冗余列）。需要 rbac:manage。")
    public R<List<RbacViews.RoleView>> roles() {
        return R.ok(roleService.list());
    }

    @PostMapping("/roles")
    @Operation(summary = "新建角色",
            description = "编码 2–32 位、小写字母开头、本店唯一且创建后不可改；名称必填 ≤64 字。"
                    + "需要 rbac:manage。")
    public R<RbacViews.RoleDetail> create(@RequestBody RbacRequests.RoleSave request) {
        return R.ok(roleService.create(request));
    }

    @GetMapping("/roles/{id}")
    @Operation(summary = "角色详情",
            description = "基本信息 + 已勾选的权限点 + 已绑定的管理员。需要 rbac:manage。")
    public R<RbacViews.RoleDetail> detail(
            @Parameter(description = "角色 ID", example = "1") @PathVariable Long id) {
        return R.ok(roleService.detail(id));
    }

    @PutMapping("/roles/{id}")
    @Operation(summary = "编辑角色",
            description = "改名称/备注/排序/状态；编码忽略（不可改）。需要 rbac:manage。")
    public R<RbacViews.RoleDetail> update(
            @Parameter(description = "角色 ID", example = "1") @PathVariable Long id,
            @RequestBody RbacRequests.RoleSave request) {
        return R.ok(roleService.update(id, request));
    }

    @DeleteMapping("/roles/{id}")
    @Operation(summary = "删除角色",
            description = "内置角色不可删；有管理员绑定时不可删（先解除绑定）。权限点一并物理清除。"
                    + "需要 rbac:manage。")
    public R<Void> delete(@Parameter(description = "角色 ID", example = "1") @PathVariable Long id) {
        roleService.delete(id);
        return R.ok();
    }

    @PutMapping("/roles/{id}/permissions")
    @Operation(summary = "设置角色权限",
            description = "整组覆盖：传什么就是什么，传空数组即清空。未知权限点整单拒绝。"
                    + "保存后立即失效权限缓存，无需重新登录。需要 rbac:manage。")
    public R<RbacViews.RoleDetail> savePermissions(
            @Parameter(description = "角色 ID", example = "1") @PathVariable Long id,
            @RequestBody RbacRequests.PermSave request) {
        return R.ok(roleService.savePermissions(id, request));
    }
}
