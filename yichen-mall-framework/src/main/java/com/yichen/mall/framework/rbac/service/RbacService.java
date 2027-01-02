package com.yichen.mall.framework.rbac.service;

import com.yichen.mall.framework.cache.LocalTtlCache;
import com.yichen.mall.framework.rbac.PermCodes;
import com.yichen.mall.framework.rbac.RbacProperties;
import com.yichen.mall.framework.rbac.dto.RbacViews;
import com.yichen.mall.framework.rbac.entity.AdminUserRow;
import com.yichen.mall.framework.rbac.entity.SysRole;
import com.yichen.mall.framework.rbac.mapper.RbacAdminUserMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRoleMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRolePermissionMapper;
import com.yichen.mall.framework.rbac.mapper.RbacUserRoleMapper;
import com.yichen.mall.framework.security.LoginContext;
import com.yichen.mall.framework.tenant.TenantContext;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 权限判定与聚合的唯一实现（M91）：权限点校验、缓存、我的权限。
 *
 * <p><b>超管不进缓存</b>：{@code sys_user.super_admin=1} 每次直判标记，避免「取消了超管标记却还在
 * 缓存里放行」。普通管理员的 {@code 用户 → 权限点} 走 {@link LocalTtlCache}（本仓只有这一份本地缓存，
 * M48-4 纪律），所有 RBAC 写路径必须 {@link #invalidate()}。
 *
 * <p><b>租户隔离</b>：三张表都带 {@code tenant_id}，由租户插件自动追加条件，这里不写租户条件。
 */
@Service
public class RbacService {

    /** 超管标记位（{@link #permsOf} 的返回里出现即视为全权）。 */
    public static final String ALL = "*";

    /** 权限点缓存上限：一个店铺的管理员远小于这个数，超限说明有人在刷，整体清空即可。 */
    private static final int CACHE_MAX_SIZE = 512;

    private final RbacAdminUserMapper adminUserMapper;
    private final RbacRoleMapper roleMapper;
    private final RbacRolePermissionMapper rolePermissionMapper;
    private final RbacUserRoleMapper userRoleMapper;
    private final LocalTtlCache<Long, Set<String>> permCache;

    public RbacService(RbacAdminUserMapper adminUserMapper, RbacRoleMapper roleMapper,
            RbacRolePermissionMapper rolePermissionMapper, RbacUserRoleMapper userRoleMapper,
            RbacProperties properties) {
        this.adminUserMapper = adminUserMapper;
        this.roleMapper = roleMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.userRoleMapper = userRoleMapper;
        this.permCache = new LocalTtlCache<>(properties.getCacheSeconds(), CACHE_MAX_SIZE,
                System::currentTimeMillis);
    }

    /** 该管理员是否超管（不存在的账号按非超管处理）。 */
    public boolean isSuper(Long userId) {
        if (userId == null) {
            return false;
        }
        AdminUserRow row = adminUserMapper.basicOf(userId);
        return row != null && row.isActive() && row.isSuper();
    }

    /**
     * 该管理员的权限点集合。
     *
     * <ul>
     *   <li>账号不存在或已禁用 → 空集（禁用账号即便拿着未过期令牌也进不来）</li>
     *   <li>超管 → 含 {@link #ALL} 的单元素集合</li>
     *   <li>否则 → 所绑「启用」角色的权限点并集</li>
     * </ul>
     */
    public Set<String> permsOf(Long userId) {
        if (userId == null) {
            return Set.of();
        }
        AdminUserRow row = adminUserMapper.basicOf(userId);
        if (row == null || !row.isActive()) {
            return Set.of();
        }
        if (row.isSuper()) {
            return Set.of(ALL);
        }
        return permCache.get(userId, () -> loadPerms(userId));
    }

    /** 是否允许执行某权限点。 */
    public boolean allowed(Long userId, String permCode) {
        if (permCode == null) {
            return true;
        }
        Set<String> perms = permsOf(userId);
        return perms.contains(ALL) || perms.contains(permCode);
    }

    /** 当前登录者的权限视图（{@code /api/admin/me/permissions}）。 */
    public RbacViews.MyPermissions mine() {
        Long userId = LoginContext.getUserId();
        if (userId == null) {
            return new RbacViews.MyPermissions(false, List.of(), List.of());
        }
        Set<String> perms = permsOf(userId);
        boolean isSuper = perms.contains(ALL);
        List<RbacViews.RoleRef> roles = isSuper ? List.of() : rolesOf(userId);
        List<String> codes = isSuper ? PermCodes.codes() : new ArrayList<>(perms);
        return new RbacViews.MyPermissions(isSuper, codes, roles);
    }

    /** 该管理员绑定的「启用」角色——与 {@link #permsOf} 的并集口径一致，停用角色不下发给前端。 */
    public List<RbacViews.RoleRef> rolesOf(Long userId) {
        List<Long> roleIds = userRoleMapper.roleIdsOf(userId);
        if (roleIds.isEmpty()) {
            return List.of();
        }
        List<SysRole> roles = roleMapper.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers
                .<SysRole>lambdaQuery().in(SysRole::getId, roleIds).orderByAsc(SysRole::getSortNo));
        List<RbacViews.RoleRef> views = new ArrayList<>();
        for (SysRole role : roles) {
            if (role.getStatus() == null || role.getStatus() != 1) {
                continue;
            }
            views.add(new RbacViews.RoleRef(role.getId(), role.getCode(), role.getName()));
        }
        return views;
    }

    /** 写路径全量失效：RBAC 写操作稀少，全失效最不容易错。 */
    public void invalidate() {
        permCache.invalidate();
    }

    private Set<String> loadPerms(Long userId) {
        List<Long> roleIds = userRoleMapper.roleIdsOf(userId);
        if (roleIds.isEmpty()) {
            return Set.of();
        }
        List<SysRole> roles = roleMapper.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers
                .<SysRole>lambdaQuery()
                .in(SysRole::getId, roleIds)
                .eq(SysRole::getStatus, 1));
        Set<String> perms = new LinkedHashSet<>();
        for (SysRole role : roles) {
            perms.addAll(rolePermissionMapper.codesOfRole(role.getId()));
        }
        return new HashSet<>(perms);
    }

    /** 本租户当前是否还有「除排除者之外」能管权限的启用管理员（最后一个 rbac:manage 保护用）。 */
    public boolean hasOtherRbacHolder(Long excludeUserId) {
        for (AdminUserRow row : adminUserMapper.listAll()) {
            if (!row.isActive() || row.getId().equals(excludeUserId)) {
                continue;
            }
            if (row.isSuper() || permsOf(row.getId()).contains(PermCodes.RBAC_MANAGE.code())) {
                return true;
            }
        }
        return false;
    }

    /** 当前登录租户号（供 Service 显式写入新行，禁止手写常量）。 */
    public static Long currentTenantId() {
        return TenantContext.getTenantId();
    }
}
