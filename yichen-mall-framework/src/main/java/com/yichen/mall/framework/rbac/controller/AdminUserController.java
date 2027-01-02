package com.yichen.mall.framework.rbac.controller;

import com.yichen.mall.common.api.R;
import com.yichen.mall.framework.rbac.dto.RbacRequests;
import com.yichen.mall.framework.rbac.dto.RbacViews;
import com.yichen.mall.framework.rbac.service.RbacRoleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端账号与角色分配（M91）。
 *
 * <p>本期不做管理员增删（本仓没有这个需求，也没有建账号的入口）；超管标记不出现在任何 DTO 里，
 * 接口改不了它。
 */
@RestController
@RequestMapping("/api/admin/users")
@Tag(name = "管理端-管理员", description = "管理员列表与角色分配（需要 rbac:manage）")
public class AdminUserController {

    private final RbacRoleService roleService;

    public AdminUserController(RbacRoleService roleService) {
        this.roleService = roleService;
    }

    @GetMapping
    @Operation(summary = "管理员列表",
            description = "含超管标记与已绑角色；超管的 roles 恒为空。需要 rbac:manage。")
    public R<List<RbacViews.AdminUserView>> list() {
        return R.ok(roleService.adminUsers());
    }

    @PutMapping("/{id}/roles")
    @Operation(summary = "分配管理员角色",
            description = "整组覆盖该管理员的角色。不能改自己的角色；超管不参与分配；"
                    + "撤销后本店没有任何 rbac:manage 持有者时拒绝。需要 rbac:manage。")
    public R<RbacViews.AdminUserView> assign(
            @Parameter(description = "管理员 ID", example = "1") @PathVariable Long id,
            @RequestBody RbacRequests.RoleAssign request) {
        return R.ok(roleService.saveUserRoles(id, request));
    }
}
