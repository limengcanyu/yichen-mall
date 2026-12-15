package com.yichen.mall.framework.tenant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 租户上下文默认值与线程隔离。
 */
class TenantContextTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void defaultsToPlatformTenant() {
        assertEquals(0L, TenantContext.getTenantId());
    }

    @Test
    void keepsValueWithinRequestScope() {
        TenantContext.setTenantId(7L);
        assertEquals(7L, TenantContext.getTenantId());
    }

    @Test
    void clearRestoresDefault() {
        TenantContext.setTenantId(9L);
        TenantContext.clear();

        assertEquals(0L, TenantContext.getTenantId());
    }
}
