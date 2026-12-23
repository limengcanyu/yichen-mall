package com.yichen.mall.framework.security;

import com.yichen.mall.common.exception.BizException;
import com.yichen.mall.framework.tenant.TenantContext;
import com.yichen.mall.framework.tenant.TenantDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 公开接口可选登录拦截器单测：有令牌解析身份、无令牌/坏令牌放行且不留身份。
 */
class OptionalAuthInterceptorTest {

    private static final String SECRET = "yichen-dev-secret-change-me-1234567890abcdefghij";

    private JwtUtil jwtUtil;
    private TenantDirectory tenantDirectory;
    private OptionalAuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        jwtUtil = new JwtUtil(properties);
        tenantDirectory = mock(TenantDirectory.class);
        interceptor = new OptionalAuthInterceptor(jwtUtil, tenantDirectory);
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
        TenantContext.clear();
    }

    private MockHttpServletRequest request(String authHeader) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/mall/coupons");
        if (authHeader != null) {
            request.addHeader("Authorization", authHeader);
        }
        return request;
    }

    @Test
    void memberTokenPopulatesLoginContext() throws Exception {
        String token = jwtUtil.create(7L, "13800000000", "MEMBER");

        boolean pass = interceptor.preHandle(request("Bearer " + token),
                new MockHttpServletResponse(), new Object());

        assertTrue(pass);
        assertNotNull(LoginContext.get());
        assertEquals(7L, LoginContext.getUserId());
        assertEquals("MEMBER", LoginContext.getRole());
    }

    @Test
    void missingHeaderPassesWithoutIdentity() throws Exception {
        boolean pass = interceptor.preHandle(request(null), new MockHttpServletResponse(), new Object());

        assertTrue(pass);
        assertNull(LoginContext.get());
    }

    @Test
    void malformedTokenPassesWithoutIdentity() throws Exception {
        boolean pass = interceptor.preHandle(request("Bearer not-a-jwt"),
                new MockHttpServletResponse(), new Object());

        assertTrue(pass);
        assertNull(LoginContext.get());
    }

    @Test
    void tenantHeaderSelectsShopWhenNoToken() throws Exception {
        when(tenantDirectory.requireEnabled("Shop03"))
                .thenReturn(new TenantDirectory.TenantInfo(2L, "shop03", "三号店", 1, null));
        MockHttpServletRequest request = request(null);
        request.addHeader(OptionalAuthInterceptor.TENANT_HEADER, "Shop03");

        boolean pass = interceptor.preHandle(request, new MockHttpServletResponse(), new Object());

        assertTrue(pass);
        assertEquals(2L, TenantContext.getTenantId());
        assertNull(LoginContext.get());
    }

    @Test
    void tenantHeaderRejectsDisabledShop() throws Exception {
        when(tenantDirectory.requireEnabled("shop02"))
                .thenThrow(new BizException("店铺不存在或已停用"));
        MockHttpServletRequest request = request(null);
        request.addHeader(OptionalAuthInterceptor.TENANT_HEADER, "shop02");

        assertThrows(BizException.class,
                () -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void tokenTenantWinsOverHeader() throws Exception {
        String token = jwtUtil.create(7L, "13800000000", "MEMBER", 2L);
        MockHttpServletRequest request = request("Bearer " + token);
        request.addHeader(OptionalAuthInterceptor.TENANT_HEADER, "plat");

        interceptor.preHandle(request, new MockHttpServletResponse(), new Object());

        assertEquals(2L, TenantContext.getTenantId());
        verify(tenantDirectory, never()).requireEnabled("plat");
    }

    @Test
    void blankOrPlatformHeaderKeepsPlatform() throws Exception {
        MockHttpServletRequest blank = request(null);
        blank.addHeader(OptionalAuthInterceptor.TENANT_HEADER, "  ");
        interceptor.preHandle(blank, new MockHttpServletResponse(), new Object());
        assertEquals(0L, TenantContext.getTenantId());

        TenantContext.clear();
        MockHttpServletRequest plat = request(null);
        plat.addHeader(OptionalAuthInterceptor.TENANT_HEADER, "PLAT");
        interceptor.preHandle(plat, new MockHttpServletResponse(), new Object());
        assertEquals(0L, TenantContext.getTenantId());
        verify(tenantDirectory, never()).requireEnabled("PLAT");
    }

    @Test
    void completionAlwaysClearsContext() throws Exception {
        interceptor.preHandle(request("Bearer " + jwtUtil.create(7L, "u", "MEMBER")),
                new MockHttpServletResponse(), new Object());

        interceptor.afterCompletion(request(null), new MockHttpServletResponse(), new Object(), null);

        assertNull(LoginContext.get());
    }
}
