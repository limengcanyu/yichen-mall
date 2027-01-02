package com.yichen.mall.framework.rbac.service;

import com.yichen.mall.common.api.ResultCode;
import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.rbac.dto.RbacRequests;
import com.yichen.mall.framework.rbac.entity.AdminUserRow;
import com.yichen.mall.framework.rbac.entity.SysRole;
import com.yichen.mall.framework.rbac.mapper.RbacAdminUserMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRoleMapper;
import com.yichen.mall.framework.rbac.mapper.RbacRolePermissionMapper;
import com.yichen.mall.framework.rbac.mapper.RbacUserRoleMapper;
import com.yichen.mall.framework.security.LoginContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色写侧（M91）：编码校验、内置与绑定不可删、整组覆盖、四条保护规则。
 */
class RbacRoleServiceTest {

    private RbacRoleMapper roleMapper;

    private RbacRolePermissionMapper rolePermissionMapper;

    private RbacUserRoleMapper userRoleMapper;

    private RbacAdminUserMapper adminUserMapper;

    private RbacService rbacService;

    private RbacRoleService service;

    @BeforeEach
    void setUp() {
        roleMapper = mock(RbacRoleMapper.class);
        rolePermissionMapper = mock(RbacRolePermissionMapper.class);
        userRoleMapper = mock(RbacUserRoleMapper.class);
        adminUserMapper = mock(RbacAdminUserMapper.class);
        rbacService = mock(RbacService.class);
        service = new RbacRoleService(roleMapper, rolePermissionMapper, userRoleMapper,
                adminUserMapper, rbacService);
        LoginContext.set(new LoginContext.LoginUser(1L, "admin", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    private static SysRole role(long id, int builtIn) {
        SysRole role = new SysRole();
        role.setId(id);
        role.setCode("wh" + id);
        role.setName("仓储" + id);
        role.setBuiltIn(builtIn);
        role.setSortNo(10);
        role.setStatus(1);
        return role;
    }

    private static AdminUserRow user(long id, int superAdmin) {
        AdminUserRow row = new AdminUserRow();
        row.setId(id);
        row.setUsername("u" + id);
        row.setSuperAdmin(superAdmin);
        row.setStatus(1);
        return row;
    }

    @Test
    void createRejectsBadCode() {
        BizException e = assertThrows(BizException.class,
                () -> service.create(new RbacRequests.RoleSave("Ops!", "运营", null, null, null)));
        assertTrue(e.getMessage().contains("角色编码"));
        verify(roleMapper, never()).insert(any(SysRole.class));
    }

    @Test
    void createRejectsDuplicateCode() {
        when(roleMapper.selectCount(any())).thenReturn(1L);
        BizException e = assertThrows(BizException.class,
                () -> service.create(new RbacRequests.RoleSave("ops", "运营", null, null, null)));
        assertTrue(e.getMessage().contains("已存在"));
    }

    @Test
    void createRejectsBlankName() {
        BizException e = assertThrows(BizException.class,
                () -> service.create(new RbacRequests.RoleSave("ops", " ", null, null, null)));
        assertTrue(e.getMessage().contains("名称"));
    }

    @Test
    void createLowersCodeAndPersists() {
        when(roleMapper.selectCount(any())).thenReturn(0L);
        // MyBatis-Plus 插入后回填自增 id，mock 里显式补上，否则 create 末尾取详情会拿到 null
        when(roleMapper.insert(any(SysRole.class))).thenAnswer(invocation -> {
            SysRole inserted = invocation.getArgument(0);
            inserted.setId(5L);
            return 1;
        });
        when(roleMapper.selectById(anyLong())).thenReturn(role(5L, 0));
        service.create(new RbacRequests.RoleSave("OPS-A", "运营", "备注", 20, 1));
        ArgumentCaptor<SysRole> captor = ArgumentCaptor.forClass(SysRole.class);
        verify(roleMapper).insert(captor.capture());
        assertEquals("ops-a", captor.getValue().getCode());
        assertEquals(0, captor.getValue().getBuiltIn());
        verify(rbacService).invalidate();
    }

    @Test
    void deleteRejectsBuiltIn() {
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 1));
        BizException e = assertThrows(BizException.class, () -> service.delete(5L));
        assertTrue(e.getMessage().contains("内置角色不可删除"));
        verify(rolePermissionMapper, never()).deleteByRole(anyLong());
    }

    @Test
    void deleteRejectsRoleInUse() {
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 0));
        when(userRoleMapper.countUsersOfRole(5L)).thenReturn(2L);
        BizException e = assertThrows(BizException.class, () -> service.delete(5L));
        assertTrue(e.getMessage().contains("2 个管理员"));
    }

    @Test
    void deletePurgesPermsThenRole() {
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 0));
        service.delete(5L);
        verify(rolePermissionMapper).deleteByRole(5L);
        verify(roleMapper).deleteById(5L);
        verify(rbacService).invalidate();
    }

    @Test
    void savePermissionsRejectsUnknownCode() {
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 0));
        BizException e = assertThrows(BizException.class,
                () -> service.savePermissions(5L, new RbacRequests.PermSave(List.of("order:flying"))));
        assertTrue(e.getMessage().contains("未知权限点"));
        verify(rolePermissionMapper, never()).deleteByRole(anyLong());
        verify(rolePermissionMapper, never()).insertOne(anyLong(), anyLong(), anyString());
    }

    @Test
    void savePermissionsOverwritesWholeSet() {
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 0));
        service.savePermissions(5L, new RbacRequests.PermSave(List.of("order:view", "order:ship",
                "order:view", " ")));
        verify(rolePermissionMapper).deleteByRole(5L);
        verify(rolePermissionMapper, times(2)).insertOne(anyLong(), eq(5L), anyString());
        verify(rbacService).invalidate();
    }

    @Test
    void savePermissionsAllowsEmptyListToClear() {
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 0));
        service.savePermissions(5L, new RbacRequests.PermSave(List.of()));
        verify(rolePermissionMapper).deleteByRole(5L);
        verify(rolePermissionMapper, never()).insertOne(anyLong(), anyLong(), anyString());
    }

    @Test
    void cannotChangeOwnRoles() {
        BizException e = assertThrows(BizException.class,
                () -> service.saveUserRoles(1L, new RbacRequests.RoleAssign(List.of(5L))));
        assertTrue(e.getMessage().contains("不能修改自己的角色"));
        verify(userRoleMapper, never()).deleteByUser(anyLong());
    }

    @Test
    void cannotAssignRolesToSuperAdmin() {
        when(adminUserMapper.basicOf(2L)).thenReturn(user(2L, 1));
        BizException e = assertThrows(BizException.class,
                () -> service.saveUserRoles(2L, new RbacRequests.RoleAssign(List.of(5L))));
        assertTrue(e.getMessage().contains("超级管理员"));
    }

    @Test
    void cannotRemoveLastRbacManager() {
        when(adminUserMapper.basicOf(2L)).thenReturn(user(2L, 0));
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 0));
        when(rbacService.permsOf(2L)).thenReturn(Set.of("rbac:manage"));
        when(rolePermissionMapper.codesOfRole(5L)).thenReturn(List.of("order:view"));
        when(rbacService.hasOtherRbacHolder(2L)).thenReturn(false);
        BizException e = assertThrows(BizException.class,
                () -> service.saveUserRoles(2L, new RbacRequests.RoleAssign(List.of(5L))));
        assertTrue(e.getMessage().contains("至少保留 1 名"));
        verify(userRoleMapper, never()).deleteByUser(anyLong());
    }

    @Test
    void assignRolesOverwritesAndDedupes() {
        when(adminUserMapper.basicOf(2L)).thenReturn(user(2L, 0));
        when(roleMapper.selectById(5L)).thenReturn(role(5L, 0));
        when(rbacService.permsOf(2L)).thenReturn(Set.of("order:view"));
        when(adminUserMapper.listAll()).thenReturn(List.of(user(2L, 0)));
        when(rbacService.rolesOf(2L)).thenReturn(List.of());
        service.saveUserRoles(2L, new RbacRequests.RoleAssign(List.of(5L, 5L)));
        verify(userRoleMapper).deleteByUser(2L);
        verify(userRoleMapper, times(1)).insertOne(anyLong(), eq(2L), eq(5L));
        verify(rbacService).invalidate();
    }

    @Test
    void unknownRoleIsRejected() {
        when(adminUserMapper.basicOf(2L)).thenReturn(user(2L, 0));
        when(roleMapper.selectById(99L)).thenReturn(null);
        BizException e = assertThrows(BizException.class,
                () -> service.saveUserRoles(2L, new RbacRequests.RoleAssign(List.of(99L))));
        assertEquals(ResultCode.NOT_FOUND.getCode(), e.getCode());
    }
}
