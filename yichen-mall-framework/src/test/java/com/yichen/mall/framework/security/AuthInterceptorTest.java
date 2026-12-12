package com.yichen.mall.framework.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 鉴权拦截器角色隔离单测（纯请求对象，不依赖容器与数据库）。
 */
class AuthInterceptorTest {

    private static final String SECRET = "yichen-dev-secret-change-me-1234567890abcdefghij";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));

    private JwtUtil jwtUtil;
    private AuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        jwtUtil = new JwtUtil(properties);
        interceptor = new AuthInterceptor(jwtUtil);
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    private MockHttpServletRequest request(String token, String uri) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRequestURI(uri);
        req.addHeader("Authorization", "Bearer " + token);
        return req;
    }

    /** 手工签发一个不含 role 声明的令牌，模拟远古令牌。 */
    private String tokenWithoutRole() {
        return Jwts.builder()
                .subject("1")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(KEY)
                .compact();
    }

    @Test
    void tokenWithoutRoleIsRejected() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        boolean pass = interceptor.preHandle(request(tokenWithoutRole(), "/api/admin/categories/tree"),
                resp, new Object());

        assertFalse(pass, "无 role 声明的令牌必须拒绝，不能降级为 ADMIN");
        assertEquals(401, resp.getStatus());
    }

    @Test
    void guestCannotAccessAdminApi() throws Exception {
        String guest = jwtUtil.create(-12345L, "guest", "GUEST");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        boolean pass = interceptor.preHandle(request(guest, "/api/admin/categories/tree"), resp, new Object());

        assertFalse(pass);
        assertEquals(403, resp.getStatus());
    }

    @Test
    void memberCannotAccessAdminApi() throws Exception {
        String member = jwtUtil.create(7L, "13800000000", "MEMBER");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        boolean pass = interceptor.preHandle(request(member, "/api/admin/categories/tree"), resp, new Object());

        assertFalse(pass);
        assertEquals(403, resp.getStatus());
    }

    @Test
    void adminCanAccessAdminApi() throws Exception {
        String admin = jwtUtil.create(1L, "admin", "ADMIN");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        boolean pass = interceptor.preHandle(request(admin, "/api/admin/categories/tree"), resp, new Object());

        assertTrue(pass);
        assertEquals("ADMIN", LoginContext.get().role());
    }

    @Test
    void memberCanAccessMemberApi() throws Exception {
        String member = jwtUtil.create(7L, "13800000000", "MEMBER");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        boolean pass = interceptor.preHandle(request(member, "/api/member/addresses"), resp, new Object());

        assertTrue(pass);
        assertEquals("MEMBER", LoginContext.get().role());
    }
}
