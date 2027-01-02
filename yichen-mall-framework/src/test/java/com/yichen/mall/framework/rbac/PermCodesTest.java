package com.yichen.mall.framework.rbac;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 权限点定义（M91）：数量、命名、分组、查表。
 *
 * <p>数量断言是刻意的：加/删权限点必须同步改设计文档与前端勾选树，这里红了就是在提醒。
 */
class PermCodesTest {

    @Test
    void codesAreUnique() {
        List<String> codes = PermCodes.codes();
        assertEquals(codes.size(), new HashSet<>(codes).size(), "权限点编码不得重复");
    }

    @Test
    void totalIsTwentySix() {
        assertEquals(26, PermCodes.codes().size());
    }

    @Test
    void codeFollowsModuleActionNaming() {
        for (PermCodes perm : PermCodes.all()) {
            assertTrue(perm.code().matches("^[a-z]+:[a-z-]+$"), "命名不合法：" + perm.code());
            assertFalse(perm.title().isBlank(), "中文名不得为空：" + perm.code());
            assertFalse(perm.group().isBlank(), "分组不得为空：" + perm.code());
        }
    }

    @Test
    void groupsCoverAllPermsInFixedOrder() {
        Map<String, List<PermCodes>> groups = PermCodes.groups();
        assertEquals(11, groups.size());
        int total = 0;
        for (List<PermCodes> perms : groups.values()) {
            total += perms.size();
        }
        assertEquals(PermCodes.codes().size(), total);
        assertEquals("工作台", groups.keySet().iterator().next());
    }

    @Test
    void byCodeAndContains() {
        assertEquals(PermCodes.ORDER_SHIP, PermCodes.byCode("order:ship"));
        assertTrue(PermCodes.contains("finance:edit"));
        assertFalse(PermCodes.contains("order:flying"));
        assertNull(PermCodes.byCode("order:flying"));
    }

    @Test
    void nameOfUnknownCodeFallsBackToCode() {
        assertEquals("订单发货", PermCodes.nameOf("order:ship"));
        assertEquals("order:flying", PermCodes.nameOf("order:flying"));
        assertEquals("null", PermCodes.nameOf(null));
    }

    @Test
    void builtInRolePermsAllExist() {
        Set<String> warehouse = Set.of("dashboard:view", "catalog:view", "stock:view", "stock:adjust",
                "stocktake:view", "stocktake:manage", "order:view", "order:ship", "purchase:view",
                "purchase:edit");
        for (String code : warehouse) {
            assertTrue(PermCodes.contains(code), "内置仓储角色引用了不存在的权限点：" + code);
        }
    }
}
