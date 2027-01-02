package com.yichen.mall.system.init;

import com.yichen.mall.system.entity.SysUser;
import com.yichen.mall.system.mapper.SysUserMapper;
import com.yichen.mall.system.service.AuthService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 初始管理员：库里已有账号时不动，空库才创建 admin、密码交给 AuthService 加密、并打上超管标记。
 */
class AdminInitializerTest {

    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final AuthService authService = mock(AuthService.class);
    private final AdminInitializer initializer = new AdminInitializer(userMapper, authService);

    @Test
    void skipsWhenAnyUserExists() throws Exception {
        when(userMapper.selectCount(any())).thenReturn(3L);

        initializer.run(null);

        verify(userMapper, never()).insert(any(SysUser.class));
        verify(authService, never()).encodePassword(anyString());
    }

    @Test
    void createsAdminWithEncodedPasswordOnEmptyDatabase() throws Exception {
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(authService.encodePassword("yichen123")).thenReturn("HASHED");

        initializer.run(null);

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).insert(captor.capture());
        SysUser admin = captor.getValue();
        assertEquals("admin", admin.getUsername());
        assertEquals("HASHED", admin.getPassword());
        assertEquals("系统管理员", admin.getNickname());
        assertEquals(1, admin.getStatus());
        assertEquals(0L, admin.getTenantId());
        // 干净库上迁移先跑、本类后建号，必须显式置超管，否则新库得到零权限管理员
        assertEquals(1, admin.getSuperAdmin());
    }
}
