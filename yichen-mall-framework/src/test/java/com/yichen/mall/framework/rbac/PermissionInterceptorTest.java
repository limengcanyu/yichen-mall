package com.yichen.mall.framework.rbac;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yichen.mall.framework.rbac.service.RbacService;
import com.yichen.mall.framework.security.LoginContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 权限点拦截器（M91）：放行、403 文案、白名单、fail-open。
 */
class PermissionInterceptorTest {

    private RbacProperties properties;

    private RbacService rbacService;

    private PermissionInterceptor interceptor;

    private MockHttpServletRequest request;

    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        properties = new RbacProperties();
        rbacService = mock(RbacService.class);
        interceptor = new PermissionInterceptor(properties, rbacService, new ObjectMapper());
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        LoginContext.set(new LoginContext.LoginUser(7L, "wh1", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void disabledSwitchPassesEverything() throws Exception {
        properties.setEnabled(false);
        request.setMethod("GET");
        request.setRequestURI("/api/admin/payables");
        assertTrue(interceptor.preHandle(request, response, new Object()));
        verify(rbacService, never()).allowed(anyLong(), any());
    }

    @Test
    void whitelistNeverTouchesService() throws Exception {
        request.setMethod("GET");
        request.setRequestURI("/api/admin/me/permissions");
        assertTrue(interceptor.preHandle(request, response, new Object()));
        verify(rbacService, never()).allowed(anyLong(), any());
    }

    @Test
    void allowedRequestPasses() throws Exception {
        when(rbacService.allowed(7L, "order:ship")).thenReturn(true);
        request.setMethod("PUT");
        request.setRequestURI("/api/admin/orders/5/ship");
        assertTrue(interceptor.preHandle(request, response, new Object()));
        verify(rbacService).allowed(7L, "order:ship");
    }

    @Test
    void deniedRequestReturns403WithReadableMessage() throws Exception {
        when(rbacService.allowed(7L, "refund:audit")).thenReturn(false);
        request.setMethod("POST");
        request.setRequestURI("/api/admin/refunds/3/approve");
        assertFalse(interceptor.preHandle(request, response, new Object()));
        assertEquals(403, response.getStatus());
        String body = response.getContentAsString();
        assertTrue(body.contains("\"code\":403"), body);
        assertTrue(body.contains("审核售后"), body);
        assertTrue(body.contains("refund:audit"), body);
        assertTrue(body.contains("请联系店铺管理员分配权限"), body);
    }

    @Test
    void serviceFailureFailsOpen() throws Exception {
        when(rbacService.allowed(anyLong(), any())).thenThrow(new IllegalStateException("表挂了"));
        request.setMethod("GET");
        request.setRequestURI("/api/admin/payables");
        assertTrue(interceptor.preHandle(request, response, new Object()),
                "RBAC 表异常不应把管理端整体锁死");
    }

    @Test
    void missingLoginIsTreatedAsNoPerm() throws Exception {
        LoginContext.clear();
        when(rbacService.allowed(null, "finance:view")).thenReturn(false);
        request.setMethod("GET");
        request.setRequestURI("/api/admin/payables");
        assertFalse(interceptor.preHandle(request, response, new Object()));
        verify(rbacService).allowed(null, "finance:view");
    }

    @Test
    void readPathUsesViewCode() throws Exception {
        when(rbacService.allowed(eq(7L), any())).thenReturn(true);
        request.setMethod("GET");
        request.setRequestURI("/api/admin/orders");
        assertTrue(interceptor.preHandle(request, response, new Object()));
        verify(rbacService).allowed(7L, "order:view");
    }
}
