package com.yichen.mall.system.service;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.framework.security.LoginAttemptLimiter;
import com.yichen.mall.system.dto.LoginRequest;
import com.yichen.mall.system.dto.LoginResponse;
import com.yichen.mall.system.entity.SysUser;
import com.yichen.mall.system.mapper.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理端改密：原密码校验、同密码拒绝、成功落库为 BCrypt。
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Long USER_ID = 1L;
    private static final String OLD_PASSWORD = "yichen123";

    @Mock
    private SysUserMapper userMapper;
    @Mock
    private JwtUtil jwtUtil;
    @Mock
    private LoginAttemptLimiter loginAttemptLimiter;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Test
    void loginIssuesTokenAndClearsFailureCounter() {
        when(userMapper.selectOne(any())).thenReturn(user(OLD_PASSWORD));
        when(jwtUtil.create(USER_ID, "admin")).thenReturn("jwt-token");
        when(jwtUtil.getExpireMinutes()).thenReturn(120L);

        LoginResponse response = service().login(request("admin", OLD_PASSWORD), "127.0.0.1");

        assertEquals("jwt-token", response.getAccessToken());
        assertEquals(120L, response.getExpireMinutes());
        verify(loginAttemptLimiter).checkAllowed("admin", "admin", "127.0.0.1");
        verify(loginAttemptLimiter).onSuccess("admin", "admin", "127.0.0.1");
    }

    @Test
    void loginWithWrongPasswordCountsFailure() {
        when(userMapper.selectOne(any())).thenReturn(user(OLD_PASSWORD));

        BizException ex = assertThrows(BizException.class,
                () -> service().login(request("admin", "bad-pass"), "127.0.0.1"));

        assertTrue(ex.getMessage().contains("用户名或密码错误"));
        verify(loginAttemptLimiter).onFailure("admin", "admin", "127.0.0.1");
        verify(jwtUtil, never()).create(any(Long.class), any(String.class));
    }

    @Test
    void loginUnknownUserCountsFailure() {
        when(userMapper.selectOne(any())).thenReturn(null);

        assertThrows(BizException.class, () -> service().login(request("ghost", "whatever"), "127.0.0.1"));

        verify(loginAttemptLimiter).onFailure("admin", "ghost", "127.0.0.1");
    }

    @Test
    void loginDisabledAccountCountsFailure() {
        SysUser disabled = user(OLD_PASSWORD);
        disabled.setStatus(0);
        when(userMapper.selectOne(any())).thenReturn(disabled);

        assertThrows(BizException.class,
                () -> service().login(request("admin", OLD_PASSWORD), "127.0.0.1"));

        verify(loginAttemptLimiter).onFailure("admin", "admin", "127.0.0.1");
    }

    @Test
    void loginBlockedByLimiterSkipsDatabase() {
        org.mockito.Mockito.doThrow(new BizException(429, "登录失败次数过多，请 15 分钟后再试"))
                .when(loginAttemptLimiter).checkAllowed("admin", "admin", "127.0.0.1");

        assertThrows(BizException.class,
                () -> service().login(request("admin", OLD_PASSWORD), "127.0.0.1"));

        verify(userMapper, never()).selectOne(any());
    }

    @Test
    void changePasswordStoresNewHash() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(OLD_PASSWORD));

        service().changePassword(USER_ID, OLD_PASSWORD, "newpass123");

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).updateById(captor.capture());
        SysUser update = captor.getValue();
        assertTrue(encoder.matches("newpass123", update.getPassword()));
        assertFalse(encoder.matches(OLD_PASSWORD, update.getPassword()));
    }

    @Test
    void changePasswordRejectsWrongOldPassword() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(OLD_PASSWORD));

        BizException ex = assertThrows(BizException.class,
                () -> service().changePassword(USER_ID, "wrong-old", "newpass123"));

        assertTrue(ex.getMessage().contains("原密码不正确"));
        verify(userMapper, never()).updateById(any(SysUser.class));
    }

    @Test
    void changePasswordRejectsSamePassword() {
        when(userMapper.selectById(USER_ID)).thenReturn(user(OLD_PASSWORD));

        BizException ex = assertThrows(BizException.class,
                () -> service().changePassword(USER_ID, OLD_PASSWORD, OLD_PASSWORD));

        assertTrue(ex.getMessage().contains("不能与原密码相同"));
        verify(userMapper, never()).updateById(any(SysUser.class));
    }

    @Test
    void changePasswordRejectsMissingAccount() {
        when(userMapper.selectById(USER_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class,
                () -> service().changePassword(USER_ID, OLD_PASSWORD, "newpass123"));

        assertTrue(ex.getMessage().contains("账号不存在"));
        verify(userMapper, never()).updateById(any(SysUser.class));
    }

    private static LoginRequest request(String username, String password) {
        LoginRequest request = new LoginRequest();
        request.setUsername(username);
        request.setPassword(password);
        return request;
    }

    private AuthService service() {
        return new AuthService(userMapper, jwtUtil, loginAttemptLimiter);
    }

    private SysUser user(String rawPassword) {
        SysUser user = new SysUser();
        user.setId(USER_ID);
        user.setUsername("admin");
        user.setPassword(encoder.encode(rawPassword));
        user.setStatus(1);
        return user;
    }

    @Test
    void encodePasswordProducesVerifiableHash() {
        String hash = service().encodePassword("yichen123");

        assertFalse("yichen123".equals(hash));
        assertTrue(encoder.matches("yichen123", hash));
    }
}
