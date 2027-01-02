package com.yichen.mall.framework.rbac.service;

import com.yichen.mall.framework.rbac.RbacProperties;
import com.yichen.mall.framework.rbac.entity.AdminUserRow;
import com.yichen.mall.framework.rbac.entity.SysRole;
import com.yichen.mall.framework.rbac.mapper.RbacAdminUserMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRoleMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRolePermissionMapper;
import com.yichen.mall.framework.rbac.mapper.RbacUserRoleMapper;
import com.yichen.mall.framework.security.LoginContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 权限聚合（M91）：超管直放、禁用即零权、多角色并集、停用角色不计、缓存失效。
 */
class RbacServiceTest {

    private RbacAdminUserMapper adminUserMapper;

    private RbacRoleMapper roleMapper;

    private RbacRolePermissionMapper rolePermissionMapper;

    private RbacUserRoleMapper userRoleMapper;

    private RbacProperties properties;

    private RbacService service;

    @BeforeEach
    void setUp() {
        adminUserMapper = mock(RbacAdminUserMapper.class);
        roleMapper = mock(RbacRoleMapper.class);
        rolePermissionMapper = mock(RbacRolePermissionMapper.class);
        userRoleMapper = mock(RbacUserRoleMapper.class);
        properties = new RbacProperties();
        service = new RbacService(adminUserMapper, roleMapper, rolePermissionMapper, userRoleMapper,
                properties);
    }

    private static AdminUserRow user(long id, int superAdmin, int status) {
        AdminUserRow row = new AdminUserRow();
        row.setId(id);
        row.setUsername("u" + id);
        row.setSuperAdmin(superAdmin);
        row.setStatus(status);
        return row;
    }

    private static SysRole role(long id, int status) {
        SysRole role = new SysRole();
        role.setId(id);
        role.setCode("r" + id);
        role.setName("角色" + id);
        role.setStatus(status);
        role.setSortNo(10);
        return role;
    }

    @Test
    void unknownUserHasNoPerm() {
        when(adminUserMapper.basicOf(9L)).thenReturn(null);
        assertTrue(service.permsOf(9L).isEmpty());
        assertFalse(service.allowed(9L, "order:view"));
    }

    @Test
    void disabledUserHasNoPerm() {
        when(adminUserMapper.basicOf(9L)).thenReturn(user(9L, 0, 0));
        assertTrue(service.permsOf(9L).isEmpty());
    }

    @Test
    void nullUserHasNoPerm() {
        assertTrue(service.permsOf(null).isEmpty());
        assertFalse(service.isSuper(null));
    }

    @Test
    void superAdminGetsAll() {
        when(adminUserMapper.basicOf(1L)).thenReturn(user(1L, 1, 1));
        assertEquals(Set.of(RbacService.ALL), service.permsOf(1L));
        assertTrue(service.allowed(1L, "finance:edit"));
        assertTrue(service.isSuper(1L));
    }

    @Test
    void noRoleMeansEmptyPerms() {
        when(adminUserMapper.basicOf(9L)).thenReturn(user(9L, 0, 1));
        when(userRoleMapper.roleIdsOf(9L)).thenReturn(List.of());
        assertTrue(service.permsOf(9L).isEmpty());
    }

    @Test
    void permsAreUnionOfEnabledRoles() {
        when(adminUserMapper.basicOf(9L)).thenReturn(user(9L, 0, 1));
        when(userRoleMapper.roleIdsOf(9L)).thenReturn(List.of(1L, 2L, 3L));
        // 角色 3 停用：它的权限点不参与并集
        when(roleMapper.selectList(any())).thenReturn(List.of(role(1L, 1), role(2L, 1)));
        when(rolePermissionMapper.codesOfRole(1L)).thenReturn(List.of("order:view", "order:ship"));
        when(rolePermissionMapper.codesOfRole(2L)).thenReturn(List.of("finance:view"));
        assertEquals(Set.of("order:view", "order:ship", "finance:view"), service.permsOf(9L));
        assertTrue(service.allowed(9L, "order:ship"));
        assertFalse(service.allowed(9L, "refund:audit"));
    }

    @Test
    void rolesOfOnlyReturnsEnabledRoles() {
        when(userRoleMapper.roleIdsOf(9L)).thenReturn(List.of(1L, 3L));
        when(roleMapper.selectList(any())).thenReturn(List.of(role(1L, 1), role(3L, 0)));
        List<com.yichen.mall.framework.rbac.dto.RbacViews.RoleRef> roles = service.rolesOf(9L);
        assertEquals(1, roles.size());
        assertEquals("r1", roles.get(0).code());
        assertEquals("角色1", roles.get(0).name());
    }

    @Test
    void cacheHitsAndInvalidateReloads() {
        properties.setCacheSeconds(60);
        service = new RbacService(adminUserMapper, roleMapper, rolePermissionMapper, userRoleMapper,
                properties);
        when(adminUserMapper.basicOf(9L)).thenReturn(user(9L, 0, 1));
        when(userRoleMapper.roleIdsOf(9L)).thenReturn(List.of(1L));
        when(roleMapper.selectList(any())).thenReturn(List.of(role(1L, 1)));
        when(rolePermissionMapper.codesOfRole(1L)).thenReturn(List.of("order:view"));

        service.permsOf(9L);
        service.permsOf(9L);
        verify(userRoleMapper, times(1)).roleIdsOf(9L);

        service.invalidate();
        service.permsOf(9L);
        verify(userRoleMapper, times(2)).roleIdsOf(9L);
    }

    @Test
    void mineForSuperAdminReturnsAllCodes() {
        LoginContext.set(new LoginContext.LoginUser(1L, "admin", "ADMIN"));
        try {
            when(adminUserMapper.basicOf(1L)).thenReturn(user(1L, 1, 1));
            com.yichen.mall.framework.rbac.dto.RbacViews.MyPermissions mine = service.mine();
            assertTrue(mine.superAdmin());
            assertEquals(com.yichen.mall.framework.rbac.PermCodes.codes().size(), mine.perms().size());
            assertTrue(mine.roles().isEmpty());
        } finally {
            LoginContext.clear();
        }
    }

    @Test
    void hasOtherRbacHolderCountsSuperAndHolders() {
        AdminUserRow holder = user(2L, 0, 1);
        when(adminUserMapper.listAll()).thenReturn(List.of(holder, user(3L, 1, 1)));
        assertTrue(service.hasOtherRbacHolder(9L), "存在其它超管即视为还有管权限的人");

        when(adminUserMapper.listAll()).thenReturn(List.of(holder));
        when(adminUserMapper.basicOf(2L)).thenReturn(holder);
        when(userRoleMapper.roleIdsOf(2L)).thenReturn(List.of(1L));
        when(roleMapper.selectList(any())).thenReturn(List.of(role(1L, 1)));
        when(rolePermissionMapper.codesOfRole(1L)).thenReturn(List.of("rbac:manage"));
        assertTrue(service.hasOtherRbacHolder(9L));

        when(rolePermissionMapper.codesOfRole(1L)).thenReturn(List.of("order:view"));
        service.invalidate();
        assertFalse(service.hasOtherRbacHolder(9L));
    }

    @Test
    void otherHoldersExceptSelfAreIgnored() {
        AdminUserRow onlyMe = user(9L, 0, 1);
        when(adminUserMapper.listAll()).thenReturn(List.of(onlyMe));
        assertFalse(service.hasOtherRbacHolder(9L));
        verify(rolePermissionMapper, times(0)).codesOfRole(anyLong());
    }
}
