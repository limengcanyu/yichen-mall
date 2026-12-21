package com.yichen.mall.framework.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 公开接口可选登录拦截器单测：有令牌解析身份、无令牌/坏令牌放行且不留身份。
 */
class OptionalAuthInterceptorTest {

    private static final String SECRET = "yichen-dev-secret-change-me-1234567890abcdefghij";

    private JwtUtil jwtUtil;
    private OptionalAuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        jwtUtil = new JwtUtil(properties);
        interceptor = new OptionalAuthInterceptor(jwtUtil);
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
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
    void completionAlwaysClearsContext() throws Exception {
        interceptor.preHandle(request("Bearer " + jwtUtil.create(7L, "u", "MEMBER")),
                new MockHttpServletResponse(), new Object());

        interceptor.afterCompletion(request(null), new MockHttpServletResponse(), new Object(), null);

        assertNull(LoginContext.get());
    }
}
