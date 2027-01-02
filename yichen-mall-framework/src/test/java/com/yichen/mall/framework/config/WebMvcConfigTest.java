package com.yichen.mall.framework.config;

import com.yichen.mall.framework.idempotency.IdempotencyInterceptor;
import com.yichen.mall.framework.idempotency.IdempotencyProperties;
import com.yichen.mall.framework.idempotency.IdempotencyService;
import com.yichen.mall.framework.security.AuthInterceptor;
import com.yichen.mall.framework.security.JwtProperties;
import com.yichen.mall.framework.security.JwtUtil;
import com.yichen.mall.framework.security.OptionalAuthInterceptor;
import com.yichen.mall.framework.rbac.PermissionInterceptor;
import com.yichen.mall.framework.rbac.RbacProperties;
import com.yichen.mall.framework.rbac.service.RbacService;
import com.yichen.mall.framework.tenant.TenantDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * MVC 装配：三个拦截器的顺序、受保护路径范围，以及「可选鉴权拦截器的入场路径
 * 必须与主拦截器的放行路径完全一致」这一契约（否则会出现公开接口反而要令牌）。
 *
 * <p>{@link InterceptorRegistry} 的读取方法在 Spring 6.2 是 protected，这里用反射读取
 * 注册表与注册项，属于测试专用手段，不影响生产代码。
 */
class WebMvcConfigTest {

    private final List<InterceptorRegistration> registrations;

    WebMvcConfigTest() {
        InterceptorRegistry registry = new InterceptorRegistry();
        JwtProperties properties = new JwtProperties();
        properties.setSecret("yichen-test-secret-0123456789abcdefghijklmn");
        new WebMvcConfig(new JwtUtil(properties), mock(TenantDirectory.class), new IdempotencyProperties(),
                mock(IdempotencyService.class), new com.fasterxml.jackson.databind.ObjectMapper(),
                new RbacProperties(), mock(RbacService.class))
                .addInterceptors(registry);
        registrations = registrationsOf(registry);
    }

    @Test
    void registersAuthThenOptionalAuthThenIdempotencyThenPermission() {
        assertEquals(4, registrations.size());
        assertInstanceOf(AuthInterceptor.class, interceptorOf(registrations.get(0)));
        assertInstanceOf(OptionalAuthInterceptor.class, interceptorOf(registrations.get(1)));
        // M90：幂等拦截器要在鉴权之后（后注册后执行，才能拿到 TenantContext / LoginContext）
        assertInstanceOf(IdempotencyInterceptor.class, interceptorOf(registrations.get(2)));
        // M91：权限点最后一道，排在鉴权之后（要先知道是谁，才谈得上有没有权限）
        assertInstanceOf(PermissionInterceptor.class, interceptorOf(registrations.get(3)));
    }

    @Test
    void authInterceptorCoversAllApiPaths() {
        assertEquals(List.of("/api/**"), patternsOf(registrations.get(0), "includePatterns"));
        assertEquals(List.of("/api/**"), patternsOf(registrations.get(2), "includePatterns"));
    }

    @Test
    void optionalAuthSitsExactlyOnThePublicPaths() {
        List<String> excluded = patternsOf(registrations.get(0), "excludePatterns");
        List<String> optionalIncluded = patternsOf(registrations.get(1), "includePatterns");

        assertEquals(excluded, optionalIncluded, "可选鉴权拦截器必须只跑在主拦截器放行的路径上");
    }

    @Test
    void publicPathsContainLoginPingAndNotify() {
        List<String> excluded = patternsOf(registrations.get(0), "excludePatterns");

        assertTrue(excluded.contains("/api/auth/login"));
        assertTrue(excluded.contains("/api/ping"));
        assertTrue(excluded.contains("/api/payments/notify/**"));
        assertTrue(excluded.contains("/api/member/auth/login"));
    }

    @Test
    void publicPathsCoverBuyerBrowsingEntrypoints() {
        List<String> excluded = patternsOf(registrations.get(0), "excludePatterns");

        assertTrue(excluded.contains("/api/mall/guest"), "游客会话签发必须放行");
        assertTrue(excluded.contains("/api/mall/spus"));
        assertTrue(excluded.contains("/api/mall/spus/**"));
        assertTrue(excluded.contains("/api/orders/estimate"), "结算试算游客也要看运费");
    }

    @Test
    void adminAndUserOrdersStayProtected() {
        List<String> excluded = patternsOf(registrations.get(0), "excludePatterns");

        assertFalse(excluded.contains("/api/admin/**"));
        assertFalse(excluded.contains("/api/orders"));
        assertFalse(excluded.contains("/api/files/upload"), "买家上传仍需登录（游客令牌即可）");
    }

    @SuppressWarnings("unchecked")
    private static List<InterceptorRegistration> registrationsOf(InterceptorRegistry registry) {
        return (List<InterceptorRegistration>) ReflectionTestUtils.getField(registry, "registrations");
    }

    private static Object interceptorOf(InterceptorRegistration registration) {
        return ReflectionTestUtils.getField(registration, "interceptor");
    }

    @SuppressWarnings("unchecked")
    private static List<String> patternsOf(InterceptorRegistration registration, String field) {
        return (List<String>) ReflectionTestUtils.getField(registration, field);
    }
}
