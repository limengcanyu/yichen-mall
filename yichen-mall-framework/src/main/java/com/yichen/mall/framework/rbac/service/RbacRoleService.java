package com.yichen.mall.framework.rbac.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.audit.AuditAction;
import com.yichen.mall.framework.audit.AuditContext;
import com.yichen.mall.framework.audit.OperModules;
import com.yichen.mall.framework.rbac.PermCodes;
import com.yichen.mall.framework.rbac.dto.RbacRequests;
import com.yichen.mall.framework.rbac.dto.RbacViews;
import com.yichen.mall.framework.rbac.entity.AdminUserRow;
import com.yichen.mall.framework.rbac.entity.SysRole;
import com.yichen.mall.framework.rbac.mapper.RbacAdminUserMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRoleMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRolePermissionMapper;
import com.yichen.mall.framework.rbac.mapper.RbacUserRoleMapper;
import com.yichen.mall.framework.security.LoginContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 角色与「管理员—角色」的写侧唯一实现（M91）。
 *
 * <p>几条保护规则都在这里（不在 Controller）：不能改自己的角色、不能撤销最后一个
 * {@code rbac:manage}、内置角色不可删、有绑定不可删、超管不参与角色分配。
 *
 * <p><b>关系表只物理删</b>：整组覆盖前先调 Mapper 的 {@code @Delete}，不用 {@code delete(wrapper)}
 * （全局逻辑删会把它改写成 UPDATE，行留着还会撞唯一键，见 M90 踩坑）。
 */
@Service
public class RbacRoleService {

    private static final String CODE_PATTERN = "^[a-z][a-z0-9_-]{1,31}$";
    private static final int CODE_MAX = 32;
    private static final int NAME_MAX = 64;
    private static final int REMARK_MAX = 255;

    private final RbacRoleMapper roleMapper;
    private final RbacRolePermissionMapper rolePermissionMapper;
    private final RbacUserRoleMapper userRoleMapper;
    private final RbacAdminUserMapper adminUserMapper;
    private final RbacService rbacService;

    public RbacRoleService(RbacRoleMapper roleMapper,
            RbacRolePermissionMapper rolePermissionMapper, RbacUserRoleMapper userRoleMapper,
            RbacAdminUserMapper adminUserMapper, RbacService rbacService) {
        this.roleMapper = roleMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.userRoleMapper = userRoleMapper;
        this.adminUserMapper = adminUserMapper;
        this.rbacService = rbacService;
    }

    /** 角色列表：按 sortNo, id 升序，用户数与权限点数现算。 */
    public List<RbacViews.RoleView> list() {
        List<SysRole> roles = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                .orderByAsc(SysRole::getSortNo)
                .orderByAsc(SysRole::getId));
        List<RbacViews.RoleView> views = new ArrayList<>();
        for (SysRole role : roles) {
            views.add(toView(role));
        }
        return views;
    }

    /** 权限点清单：按 11 个分组，供前端勾选树。 */
    public List<RbacViews.PermissionGroupView> permGroups() {
        List<RbacViews.PermissionGroupView> groups = new ArrayList<>();
        PermCodes.groups().forEach((group, perms) -> {
            List<RbacViews.PermissionView> views = new ArrayList<>();
            for (PermCodes perm : perms) {
                views.add(new RbacViews.PermissionView(perm.code(), perm.title()));
            }
            groups.add(new RbacViews.PermissionGroupView(group, views));
        });
        return groups;
    }

    /** 新建角色：编码小写、2–32 位、本店唯一（含已删除的也算占用，避免历史编码复活）。 */
    @Transactional(rollbackFor = Exception.class)
    @AuditAction(module = OperModules.SHOP, action = "rbac.role.create", name = "新建角色",
            targetType = "role", summary = "新建角色")
    public RbacViews.RoleDetail create(RbacRequests.RoleSave request) {
        String code = trimToNull(request == null ? null : request.code());
        if (code == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "角色编码不能为空");
        }
        code = code.toLowerCase();
        if (code.length() > CODE_MAX || !code.matches(CODE_PATTERN)) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "角色编码须为 2–32 位小写字母开头，可含数字、下划线、短横线");
        }
        String name = requireName(request.name());
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > REMARK_MAX) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "备注不能超过 255 字");
        }
        Long exists = roleMapper.selectCount(Wrappers.<SysRole>lambdaQuery()
                .eq(SysRole::getCode, code));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "角色编码已存在");
        }
        SysRole role = new SysRole();
        role.setTenantId(RbacService.currentTenantId());
        role.setCode(code);
        role.setName(name);
        role.setRemark(remark);
        role.setBuiltIn(0);
        role.setSortNo(request.sortNo() == null ? 10 : request.sortNo());
        role.setStatus(request.status() == null ? 1 : request.status());
        roleMapper.insert(role);
        rbacService.invalidate();
        AuditContext.target(role.getId(), code);
        AuditContext.summary("新建角色「" + name + "」（" + code + "）");
        return detail(role.getId());
    }

    /** 编辑角色：编码不可改；名称/备注/排序/状态可改。 */
    @Transactional(rollbackFor = Exception.class)
    public RbacViews.RoleDetail update(Long id, RbacRequests.RoleSave request) {
        SysRole role = require(id);
        String name = requireName(request == null ? null : request.name());
        String remark = trimToNull(request.remark());
        if (remark != null && remark.length() > REMARK_MAX) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "备注不能超过 255 字");
        }
        role.setName(name);
        role.setRemark(remark);
        role.setSortNo(request.sortNo() == null ? role.getSortNo() : request.sortNo());
        role.setStatus(request.status() == null ? role.getStatus() : request.status());
        roleMapper.updateById(role);
        rbacService.invalidate();
        return detail(id);
    }

    /** 删除角色：内置角色与有绑定的角色不可删；权限点物理清掉。 */
    @Transactional(rollbackFor = Exception.class)
    @AuditAction(module = OperModules.SHOP, action = "rbac.role.delete", name = "删除角色",
            targetType = "role", summary = "删除角色")
    public void delete(Long id) {
        SysRole role = require(id);
        if (role.getBuiltIn() != null && role.getBuiltIn() == 1) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "内置角色不可删除");
        }
        long users = userRoleMapper.countUsersOfRole(id);
        if (users > 0) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "该角色下还有 " + users + " 个管理员，请先解除绑定再删除");
        }
        rolePermissionMapper.deleteByRole(id);
        roleMapper.deleteById(id);
        rbacService.invalidate();
        AuditContext.target(id, role.getCode());
        AuditContext.summary("删除角色「" + role.getName() + "」（" + role.getCode() + "）");
    }

    /** 角色详情：基本信息 + 权限点 + 已绑管理员（{@code userCount} 与列表口径一致）。 */
    public RbacViews.RoleDetail detail(Long id) {
        SysRole role = require(id);
        List<String> perms = rolePermissionMapper.codesOfRole(id);
        List<RbacViews.AdminRef> users = new ArrayList<>();
        for (Long userId : userRoleMapper.userIdsOfRole(id)) {
            AdminUserRow row = adminUserMapper.basicOf(userId);
            if (row != null) {
                users.add(new RbacViews.AdminRef(row.getId(), row.getUsername(), row.getNickname()));
            }
        }
        return new RbacViews.RoleDetail(toView(role), perms, users);
    }

    /** 整组覆盖角色的权限点：未知编码整单拒绝，去重保序。 */
    @Transactional(rollbackFor = Exception.class)
    @AuditAction(module = OperModules.SHOP, action = "rbac.role.permissions", name = "设置角色权限",
            targetType = "role", summary = "设置角色权限")
    public RbacViews.RoleDetail savePermissions(Long id, RbacRequests.PermSave request) {
        SysRole role = require(id);
        Set<String> perms = new LinkedHashSet<>();
        if (request != null && request.perms() != null) {
            for (String code : request.perms()) {
                String trimmed = trimToNull(code);
                if (trimmed == null) {
                    continue;
                }
                if (!PermCodes.contains(trimmed)) {
                    throw new BizException(ResultCode.PARAM_ERROR.getCode(), "未知权限点：" + trimmed);
                }
                perms.add(trimmed);
            }
        }
        rolePermissionMapper.deleteByRole(id);
        for (String code : perms) {
            rolePermissionMapper.insertOne(RbacService.currentTenantId(), id, code);
        }
        rbacService.invalidate();
        AuditContext.target(id, role.getCode());
        AuditContext.summary("角色「" + role.getName() + "」权限点改为 " + perms.size() + " 个");
        return detail(id);
    }

    /** 管理员列表：超管标注位，普通管理员带角色。 */
    public List<RbacViews.AdminUserView> adminUsers() {
        List<RbacViews.AdminUserView> views = new ArrayList<>();
        for (AdminUserRow row : adminUserMapper.listAll()) {
            boolean isSuper = row.isSuper();
            List<RbacViews.RoleRef> roles = isSuper ? List.of() : rbacService.rolesOf(row.getId());
            views.add(new RbacViews.AdminUserView(row.getId(), row.getUsername(), row.getNickname(),
                    isSuper, row.getStatus() == null ? 0 : row.getStatus(), roles));
        }
        return views;
    }

    /** 整组覆盖某管理员的角色（不能改自己、不能改超管、不能撤掉最后一个 rbac:manage）。 */
    @Transactional(rollbackFor = Exception.class)
    @AuditAction(module = OperModules.SHOP, action = "rbac.user.roles", name = "分配管理员角色",
            targetType = "admin", summary = "分配管理员角色")
    public RbacViews.AdminUserView saveUserRoles(Long userId, RbacRequests.RoleAssign request) {
        if (userId == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "管理员不能为空");
        }
        if (userId.equals(LoginContext.getUserId())) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "不能修改自己的角色，请让其他管理员操作");
        }
        AdminUserRow target = adminUserMapper.basicOf(userId);
        if (target == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "管理员不存在");
        }
        if (target.isSuper()) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                    "该账号是超级管理员，不参与角色分配");
        }
        Set<Long> roleIds = new LinkedHashSet<>();
        if (request != null && request.roleIds() != null) {
            for (Long roleId : request.roleIds()) {
                if (roleId == null) {
                    continue;
                }
                require(roleId);
                roleIds.add(roleId);
            }
        }
        boolean hadRbac = rbacService.permsOf(userId).contains(PermCodes.RBAC_MANAGE.code());
        if (hadRbac) {
            boolean stillHasRbac = roleIds.stream().anyMatch(roleId ->
                    rolePermissionMapper.codesOfRole(roleId).contains(PermCodes.RBAC_MANAGE.code()));
            if (!stillHasRbac && !rbacService.hasOtherRbacHolder(userId)) {
                throw new BizException(ResultCode.PARAM_ERROR.getCode(),
                        "本店需至少保留 1 名可管理权限的管理员");
            }
        }
        userRoleMapper.deleteByUser(userId);
        for (Long roleId : roleIds) {
            userRoleMapper.insertOne(RbacService.currentTenantId(), userId, roleId);
        }
        rbacService.invalidate();
        AuditContext.target(userId, target.getUsername());
        AuditContext.summary("管理员「" + target.getUsername() + "」角色改为 " + roleIds.size() + " 个");
        return adminUsers().stream()
                .filter(view -> view.id().equals(userId))
                .findFirst()
                .orElseThrow(() -> new BizException(ResultCode.NOT_FOUND.getCode(), "管理员不存在"));
    }

    private RbacViews.RoleView toView(SysRole role) {
        long permCount = rolePermissionMapper.countOfRole(role.getId());
        long userCount = userRoleMapper.countUsersOfRole(role.getId());
        return new RbacViews.RoleView(role.getId(), role.getCode(), role.getName(),
                role.getRemark(), role.getBuiltIn() != null && role.getBuiltIn() == 1,
                role.getSortNo() == null ? 10 : role.getSortNo(),
                role.getStatus() == null ? 0 : role.getStatus(), userCount, permCount);
    }

    private SysRole require(Long id) {
        if (id == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "角色不能为空");
        }
        SysRole role = roleMapper.selectById(id);
        if (role == null) {
            throw new BizException(ResultCode.NOT_FOUND.getCode(), "角色不存在");
        }
        return role;
    }

    private String requireName(String name) {
        String trimmed = trimToNull(name);
        if (trimmed == null) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "角色名称不能为空");
        }
        if (trimmed.length() > NAME_MAX) {
            throw new BizException(ResultCode.PARAM_ERROR.getCode(), "角色名称不能超过 64 字");
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
