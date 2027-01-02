package com.yichen.mall.framework.rbac;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 请求 → 权限点映射（M91）：显式表覆盖各类形态，含三个特例。
 *
 * <p>「没有未登记的资源段」由 server 模块的 {@code PermissionCoverageTest} 扫源码守门，
 * 这里只锁判定语义。
 */
class PermissionRulesTest {

    private static void assertRead(String path, String expected) {
        assertEquals(expected, PermissionRules.of("GET", path), path);
        assertEquals(expected, PermissionRules.of("HEAD", path), path + " (HEAD)");
    }

    private static void assertWrite(String path, String expected) {
        assertEquals(expected, PermissionRules.of("PUT", path), path);
        assertEquals(expected, PermissionRules.of("POST", path), path + " (POST)");
        assertEquals(expected, PermissionRules.of("DELETE", path), path + " (DELETE)");
    }

    @Test
    void nonAdminPathsNeedNoPerm() {
        assertNull(PermissionRules.of("POST", "/api/orders"));
        assertNull(PermissionRules.of("GET", "/api/mall/spus"));
        assertNull(PermissionRules.of("GET", "/api/auth/me"));
        assertNull(PermissionRules.of("GET", null));
        assertNull(PermissionRules.of("GET", "/api/admin"));
        assertNull(PermissionRules.of("GET", "/api/admin/"));
    }

    @Test
    void whitelistNeedsNoPerm() {
        assertNull(PermissionRules.of("GET", "/api/admin/me/permissions"));
        assertNull(PermissionRules.of("GET", "/api/admin/permissions"));
        assertNull(PermissionRules.of("POST", "/api/admin/files"));
    }

    @Test
    void readUsesViewWriteUsesEdit() {
        assertRead("/api/admin/dashboard/summary", "dashboard:view");
        assertRead("/api/admin/orders", "order:view");
        assertRead("/api/admin/orders/12", "order:view");
        assertWrite("/api/admin/orders/12/cancel", "order:edit");
        assertRead("/api/admin/finance/nothing", "rbac:manage");
        assertRead("/api/admin/payables", "finance:view");
        assertWrite("/api/admin/payables/12/settle", "finance:edit");
        assertRead("/api/admin/comments", "comment:view");
        assertWrite("/api/admin/comments/12/hide", "comment:moderate");
        assertRead("/api/admin/consults", "comment:view");
        assertWrite("/api/admin/consults/12/reply", "comment:moderate");
    }

    @Test
    void shipSpecialCase() {
        assertWrite("/api/admin/orders/12/ship", "order:ship");
        assertRead("/api/admin/orders/ship/import-template", "order:ship");
        assertWrite("/api/admin/orders/ship/import", "order:ship");
        assertWrite("/api/admin/orders/ship/import/preview", "order:ship");
    }

    @Test
    void stockAdjustSpecialCase() {
        assertWrite("/api/admin/skus/12/stock", "stock:adjust");
        assertRead("/api/admin/skus/stock/import-template", "stock:adjust");
        assertWrite("/api/admin/skus/stock/import", "stock:adjust");
        assertWrite("/api/admin/skus/stock/import/preview", "stock:adjust");
        // 改价不是调库存，仍归商品维护
        assertWrite("/api/admin/skus/12/cost-price", "catalog:edit");
        assertRead("/api/admin/skus/export", "catalog:view");
    }

    @Test
    void stockLogWriteIsAdjust() {
        assertRead("/api/admin/stock-logs", "stock:view");
        assertWrite("/api/admin/stock-logs", "stock:adjust");
    }

    @Test
    void unknownSegmentFallsBackToStrictest() {
        assertEquals("rbac:manage", PermissionRules.of("GET", "/api/admin/whatever-new"));
        assertEquals("rbac:manage", PermissionRules.of("POST", "/api/admin/whatever-new"));
    }

    @Test
    void tenantManageAndRbac() {
        assertRead("/api/admin/tenants", "tenant:manage");
        assertWrite("/api/admin/tenants/3/renew", "tenant:manage");
        assertRead("/api/admin/roles", "rbac:manage");
        assertWrite("/api/admin/users/3/roles", "rbac:manage");
        assertRead("/api/admin/oper-logs", "system:view");
        assertWrite("/api/admin/job-runs/ORDER_TIMEOUT/run", "system:manage");
    }

    @Test
    void everyKnownSegmentResolvesToANonNullPerm() {
        for (String segment : PermissionRules.knownSegments()) {
            String read = PermissionRules.of("GET", "/api/admin/" + segment);
            String write = PermissionRules.of("POST", "/api/admin/" + segment);
            if (PermissionRules.whitelist().contains(segment)) {
                assertNull(read);
                assertNull(write);
                continue;
            }
            org.junit.jupiter.api.Assertions.assertNotNull(read, "读未归点：" + segment);
            org.junit.jupiter.api.Assertions.assertNotNull(write, "写未归点：" + segment);
        }
    }

    @Test
    void everyPermCodeIsReachableByAtLeastOneRule() {
        List<String> codes = PermCodes.codes();
        List<String> hit = new java.util.ArrayList<>();
        for (String segment : PermissionRules.knownSegments()) {
            String read = PermissionRules.of("GET", "/api/admin/" + segment);
            String write = PermissionRules.of("POST", "/api/admin/" + segment);
            if (read != null) {
                hit.add(read);
            }
            if (write != null) {
                hit.add(write);
            }
        }
        for (String code : codes) {
            boolean reachable = hit.contains(code)
                    || "order:ship".equals(code)
                    || "stock:view".equals(code)
                    || "stock:adjust".equals(code);
            org.junit.jupiter.api.Assertions.assertTrue(reachable,
                    "权限点在规则表里不可达（加规则或删点）：" + code);
        }
    }
}
