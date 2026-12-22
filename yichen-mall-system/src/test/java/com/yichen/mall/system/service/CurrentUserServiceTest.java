package com.yichen.mall.system.service;

import com.yichen.mall.framework.security.LoginContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 当前登录用户：薄壳只读登录上下文，不申请请求作用域。
 */
class CurrentUserServiceTest {

    private final CurrentUserService service = new CurrentUserService();

    @AfterEach
    void tearDown() {
        LoginContext.clear();
    }

    @Test
    void returnsUserIdFromContext() {
        LoginContext.set(new LoginContext.LoginUser(3L, "admin", "ADMIN"));

        assertEquals(3L, service.userId());
    }

    @Test
    void returnsNullOutsideRequest() {
        assertNull(service.userId());
        assertNull(service.currentUser());
    }

    @Test
    void currentUserCarriesRole() {
        LoginContext.set(new LoginContext.LoginUser(3L, "admin", "ADMIN"));

        assertEquals("ADMIN", service.currentUser().role());
    }
}
