package com.yichen.mall.framework.tenant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void callRunsInGivenTenantAndRestoresPrevious() {
        TenantContext.setTenantId(5L);

        long inside = TenantContext.call(7L, TenantContext::getTenantId);

        assertEquals(7L, inside);
        assertEquals(5L, TenantContext.getTenantId());
    }

    @Test
    void runSupportsNestedTenants() {
        TenantContext.setTenantId(1L);
        StringBuilder trace = new StringBuilder();

        TenantContext.run(2L, () -> {
            trace.append(TenantContext.getTenantId());
            TenantContext.run(3L, () -> trace.append('-').append(TenantContext.getTenantId()));
            trace.append('-').append(TenantContext.getTenantId());
        });

        assertEquals("2-3-2", trace.toString());
        assertEquals(1L, TenantContext.getTenantId());
    }

    @Test
    void callRestoresPreviousEvenWhenActionFails() {
        TenantContext.setTenantId(4L);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> TenantContext.call(8L, () -> {
                    throw new IllegalStateException("boom");
                }));

        assertEquals("boom", ex.getMessage());
        assertEquals(4L, TenantContext.getTenantId());
    }

    @Test
    void callFromCleanThreadLeavesDefault() {
        long inside = TenantContext.call(6L, TenantContext::getTenantId);

        assertEquals(6L, inside);
        assertEquals(0L, TenantContext.getTenantId());
    }

    @Test
    void runExecutesSideEffect() {
        boolean[] flag = {false};

        TenantContext.run(9L, () -> flag[0] = true);

        assertTrue(flag[0]);
        assertEquals(0L, TenantContext.getTenantId());
    }
}
